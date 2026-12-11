package io.reader.markdown

import io.reader.core.CoreUtils
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.accept
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.ast.impl.ListCompositeNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.html.GeneratingProvider
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.html.InlineLinkGeneratingProvider
import org.intellij.markdown.html.LinkGeneratingProvider
import org.intellij.markdown.html.ReferenceLinksGeneratingProvider
import org.intellij.markdown.html.TransparentInlineHolderProvider
import org.intellij.markdown.html.entities.EntityConverter
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.LinkMap
import org.intellij.markdown.parser.MarkdownParser as JetBrainsParser

internal data class InlineRenderResult(val html: String, val plain: String)

internal object JetBrainsMarkdownFallback {
    private val flavour = GFMFlavourDescriptor(useSafeLinks = false, absolutizeAnchorLinks = false)

    private val BARE_UPPER_URL_REGEX = Regex(
        """(?<![A-Za-z0-9@/_-])(?:https?://|ftp://|www\.)(?:(?!&(?:lt|gt|quot|#0?39);)[^\s<>"'`])+""",
        RegexOption.IGNORE_CASE
    )
    private val EMAIL_RE = Regex("""^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+$""")

    private fun countNewlinesUpTo(text: String, endOffset: Int): Int {
        var count = 0
        val limit = minOf(endOffset, text.length)
        for (i in 0 until limit) {
            if (text[i] == '\n') count += 1
        }
        return count
    }

    private fun extractPlainText(node: ASTNode, text: String): String {
        val sb = StringBuilder()
        fun walk(n: ASTNode) {
            when (n.type) {
                MarkdownTokenTypes.ATX_HEADER,
                MarkdownTokenTypes.SETEXT_1,
                MarkdownTokenTypes.SETEXT_2,
                MarkdownTokenTypes.EMPH,
                MarkdownTokenTypes.BACKTICK,
                GFMTokenTypes.TILDE,
                MarkdownTokenTypes.LBRACKET,
                MarkdownTokenTypes.RBRACKET,
                MarkdownTokenTypes.LPAREN,
                MarkdownTokenTypes.RPAREN,
                MarkdownTokenTypes.EXCLAMATION_MARK -> return
                MarkdownElementTypes.LINK_DESTINATION,
                MarkdownElementTypes.LINK_TITLE,
                MarkdownElementTypes.LINK_LABEL -> return
                MarkdownElementTypes.CODE_SPAN -> {
                    val raw = n.getTextInNode(text).toString()
                    var tickCount = 0
                    while (tickCount < raw.length && raw[tickCount] == '`') tickCount += 1
                    val inner = if (raw.length >= tickCount * 2) {
                        raw.substring(tickCount, raw.length - tickCount)
                    } else raw
                    sb.append(inner.trim())
                    return
                }
                MarkdownElementTypes.IMAGE -> {
                    val labelNode = n.findChildOfType(MarkdownElementTypes.INLINE_LINK)
                        ?.findChildOfType(MarkdownElementTypes.LINK_TEXT)
                        ?: n.findChildOfType(MarkdownElementTypes.FULL_REFERENCE_LINK)
                            ?.findChildOfType(MarkdownElementTypes.LINK_TEXT)
                        ?: n.findChildOfType(MarkdownElementTypes.SHORT_REFERENCE_LINK)
                            ?.findChildOfType(MarkdownElementTypes.LINK_LABEL)
                    if (labelNode != null) {
                        val raw = labelNode.getTextInNode(text).toString()
                        sb.append(raw.removePrefix("[").removeSuffix("]"))
                    }
                    return
                }
            }
            if (n.children.isEmpty()) {
                val slice = n.getTextInNode(text).toString()
                if (n.type == MarkdownTokenTypes.EOL) sb.append('\n')
                else sb.append(EntityConverter.replaceEntities(slice, processEntities = true, processEscapes = true))
            } else {
                for (child in n.children) walk(child)
            }
        }
        walk(node)
        return sb.toString().trim()
    }

    private fun pickUnusedMarker(src: String, base: Char): String {
        var marker = base.toString()
        while (src.contains(marker)) {
            marker += base
        }
        return marker
    }

    private fun stripInlineSentinel(text: String, sentinel: String): String {
        val stripped = when {
            text.startsWith("$sentinel ") -> text.substring(sentinel.length + 1)
            text.startsWith(sentinel) -> text.substring(sentinel.length)
            text.startsWith("<p>$sentinel ") -> "<p>${text.substring(3 + sentinel.length + 1)}"
            text.startsWith("<p>$sentinel") -> "<p>${text.substring(3 + sentinel.length)}"
            else -> text
        }
        return if (stripped.contains(sentinel)) stripped.replace(sentinel, "") else stripped
    }

    private fun isValidBareAutolinkCandidate(candidate: String): Boolean {
        if (candidate.startsWith("www.", ignoreCase = true)) {
            val rest = candidate.substring(4)
            var hostEnd = rest.length
            for (i in rest.indices) {
                val c = rest[i]
                if (c == '/' || c == '?' || c == '#') {
                    hostEnd = i
                    break
                }
            }
            val host = rest.substring(0, hostEnd)
            val dot = host.indexOf('.')
            return dot > 0 && dot < host.lastIndex && host[0].isLetterOrDigit()
        }
        val schemeSep = candidate.indexOf("://")
        if (schemeSep == -1) return false
        val afterScheme = candidate.substring(schemeSep + 3)
        return afterScheme.isNotEmpty() && (afterScheme[0].isLetterOrDigit() || afterScheme[0] == '[')
    }

    private fun backpedalAutolink(raw: String): String {
        var s = raw
        while (s.isNotEmpty()) {
            val last = s.last()
            if (last in "?!.,:*_~'\"") {
                s = s.dropLast(1)
                continue
            }
            if (last == ')') {
                val opens = s.count { it == '(' }
                val closes = s.count { it == ')' }
                if (closes > opens) {
                    s = s.dropLast(1)
                    continue
                }
            }
            if (last == ';') {
                val amp = s.lastIndexOf('&')
                if (amp != -1 && amp + 1 < s.length - 1 && s.substring(amp + 1, s.length - 1).all { it.isLetterOrDigit() }) {
                    s = s.substring(0, amp)
                    continue
                }
            }
            break
        }
        return s
    }

    private fun linkifyBareUrls(htmlEscapedText: String): String {
        if (htmlEscapedText.length < 4) return htmlEscapedText
        val matches = BARE_UPPER_URL_REGEX.findAll(htmlEscapedText).toList()
        if (matches.isEmpty()) return htmlEscapedText
        val sb = StringBuilder(htmlEscapedText.length + 32)
        var cursor = 0
        for (match in matches) {
            val start = match.range.first
            if (start < cursor) continue
            val candidate = backpedalAutolink(match.value)
            if (candidate.isEmpty() || !isValidBareAutolinkCandidate(candidate)) continue
            val rawHref = if (candidate.startsWith("www.", ignoreCase = true)) {
                "http://$candidate"
            } else {
                candidate
            }
            val safeHref = UrlSanitizer.normalizeSafeLinkHref(rawHref)
            if (safeHref != null) {
                sb.append(htmlEscapedText, cursor, start)
                sb.append("<a href=\"").append(safeHref).append("\" target=\"_blank\" rel=\"noopener noreferrer\">")
                sb.append(candidate).append("</a>")
                cursor = start + candidate.length
            }
        }
        if (cursor == 0) return htmlEscapedText
        sb.append(htmlEscapedText, cursor, htmlEscapedText.length)
        return sb.toString()
    }

    private fun buildProviders(
        parsedTree: ASTNode,
        text: String,
        startLine: Int,
        allocator: HeadingIdAllocator,
        smartHeadings: Boolean,
        noLinkOpen: String,
        noLinkClose: String
    ): Map<IElementType, GeneratingProvider> {
        val linkMap = LinkMap.buildLinkMap(parsedTree, text)
        val baseProviders = flavour.createHtmlGeneratingProviders(linkMap, null).toMutableMap()
        var linkDepth = 0

        fun emitSafeAnchor(
            visitor: HtmlGenerator.HtmlGeneratingVisitor,
            rawHref: String?,
            renderBody: () -> Unit
        ) {
            if (linkDepth > 0) {
                // Prevent nested <a> tags (CommonMark forbids links inside links)
                renderBody()
                return
            }
            val safeHref = UrlSanitizer.normalizeSafeLinkHref(rawHref)
            if (safeHref == null) {
                renderBody()
                return
            }
            linkDepth += 1
            try {
                if (safeHref.startsWith("#")) {
                    visitor.consumeHtml("<a href=\"$safeHref\">")
                } else {
                    visitor.consumeHtml("<a href=\"$safeHref\" target=\"_blank\" rel=\"noopener noreferrer\">")
                }
                renderBody()
                visitor.consumeHtml("</a>")
            } finally {
                linkDepth -= 1
            }
        }

        fun makeSafeLinkProvider(delegate: LinkGeneratingProvider): GeneratingProvider =
            object : GeneratingProvider {
                override fun processNode(
                    visitor: HtmlGenerator.HtmlGeneratingVisitor,
                    text: String,
                    node: ASTNode
                ) {
                    val info = delegate.getRenderInfo(text, node)
                    if (info == null) {
                        LinkGeneratingProvider.fallbackProvider.processNode(visitor, text, node)
                        return
                    }
                    emitSafeAnchor(visitor, info.destination.toString()) {
                        LinkGeneratingProvider.labelProvider.processNode(visitor, text, info.label)
                    }
                }
            }

        // Root node: omit <body>...</body> wrapper
        baseProviders[MarkdownElementTypes.MARKDOWN_FILE] = TransparentInlineHolderProvider()

        // Escape raw HTML blocks and inline HTML tags completely
        val escapeRawHtml = object : GeneratingProvider {
            override fun processNode(
                visitor: HtmlGenerator.HtmlGeneratingVisitor,
                text: String,
                node: ASTNode
            ) {
                visitor.consumeHtml("$noLinkOpen${CoreUtils.escapeHtml(node.getTextInNode(text).toString())}$noLinkClose")
            }
        }
        baseProviders[MarkdownElementTypes.HTML_BLOCK] = escapeRawHtml
        baseProviders[MarkdownTokenTypes.HTML_TAG] = escapeRawHtml

        // Emit escaped text leaf nodes when traversed directly by custom providers (e.g. <del>, task lists)
        val baseTextProvider = baseProviders[MarkdownTokenTypes.TEXT]
        if (baseTextProvider == null) {
            baseProviders[MarkdownTokenTypes.TEXT] = object : GeneratingProvider {
                override fun processNode(
                    visitor: HtmlGenerator.HtmlGeneratingVisitor,
                    text: String,
                    node: ASTNode
                ) {
                    val raw = node.getTextInNode(text).toString()
                    visitor.consumeHtml(EntityConverter.replaceEntities(raw, processEntities = true, processEscapes = true))
                }
            }
        }

        // Safe inline & reference links
        val inlineDelegate = InlineLinkGeneratingProvider(null, resolveAnchors = false)
        val refDelegate = ReferenceLinksGeneratingProvider(linkMap, null, resolveAnchors = false)
        baseProviders[MarkdownElementTypes.INLINE_LINK] = makeSafeLinkProvider(inlineDelegate)
        baseProviders[MarkdownElementTypes.FULL_REFERENCE_LINK] = makeSafeLinkProvider(refDelegate)
        baseProviders[MarkdownElementTypes.SHORT_REFERENCE_LINK] = makeSafeLinkProvider(refDelegate)

        // Autolinks (<https://...>, <user@example.com>, GFM bare autolinks)
        baseProviders[MarkdownElementTypes.AUTOLINK] = object : GeneratingProvider {
            override fun processNode(
                visitor: HtmlGenerator.HtmlGeneratingVisitor,
                text: String,
                node: ASTNode
            ) {
                val raw = node.getTextInNode(text).toString()
                val inner = raw.removePrefix("<").removeSuffix(">")
                val isEmail = EMAIL_RE.matches(inner)
                val href = if (isEmail) "mailto:$inner" else inner
                if ((!isEmail && !UrlSanitizer.isAllowedUrlScheme(inner)) ||
                    UrlSanitizer.normalizeSafeLinkHref(href) == null
                ) {
                    visitor.consumeHtml("$noLinkOpen${CoreUtils.escapeHtml(raw)}$noLinkClose")
                    return
                }
                emitSafeAnchor(visitor, href) {
                    visitor.consumeHtml(CoreUtils.escapeHtml(inner))
                }
            }
        }
        baseProviders[MarkdownTokenTypes.EMAIL_AUTOLINK] = object : GeneratingProvider {
            override fun processNode(
                visitor: HtmlGenerator.HtmlGeneratingVisitor,
                text: String,
                node: ASTNode
            ) {
                val email = node.getTextInNode(text).toString()
                emitSafeAnchor(visitor, "mailto:$email") {
                    visitor.consumeHtml(CoreUtils.escapeHtml(email))
                }
            }
        }
        baseProviders[GFMTokenTypes.GFM_AUTOLINK] = object : GeneratingProvider {
            override fun processNode(
                visitor: HtmlGenerator.HtmlGeneratingVisitor,
                text: String,
                node: ASTNode
            ) {
                val raw = node.getTextInNode(text).toString()
                val isEmail = EMAIL_RE.matches(raw)
                if (!isEmail && !isValidBareAutolinkCandidate(raw)) {
                    visitor.consumeHtml(CoreUtils.escapeHtml(raw))
                    return
                }
                val href = when {
                    raw.startsWith("www.", ignoreCase = true) -> "http://$raw"
                    isEmail -> "mailto:$raw"
                    else -> raw
                }
                emitSafeAnchor(visitor, href) {
                    visitor.consumeHtml(CoreUtils.escapeHtml(raw))
                }
            }
        }

        // Images -> [Image: <alt>]
        baseProviders[MarkdownElementTypes.IMAGE] = object : GeneratingProvider {
            override fun processNode(
                visitor: HtmlGenerator.HtmlGeneratingVisitor,
                text: String,
                node: ASTNode
            ) {
                val alt = extractPlainText(node, text).ifEmpty { "image" }
                visitor.consumeHtml("$noLinkOpen[Image: ${CoreUtils.escapeHtml(alt)}]$noLinkClose")
            }
        }

        // Headings (ATX 1..6 and Setext 1..2) with reserved-safe deduplicated IDs
        fun makeHeadingProvider(depth: Int, contentType: IElementType): GeneratingProvider =
            object : GeneratingProvider {
                override fun processNode(
                    visitor: HtmlGenerator.HtmlGeneratingVisitor,
                    text: String,
                    node: ASTNode
                ) {
                    val contentNode = node.findChildOfType(contentType)
                    val plain = if (contentNode != null) extractPlainText(contentNode, text) else extractPlainText(node, text)
                    val lineIdx = startLine + countNewlinesUpTo(text, node.startOffset)
                    val id = CoreUtils.escapeHtml(allocator.allocate(plain, lineIdx))
                    visitor.consumeHtml("<h$depth id=\"$id\">")
                    if (contentNode != null) {
                        val children = contentNode.children
                        var startIdx = 0
                        var endIdx = children.size
                        while (startIdx < endIdx && children[startIdx].type == MarkdownTokenTypes.WHITE_SPACE) startIdx += 1
                        while (endIdx > startIdx && children[endIdx - 1].type == MarkdownTokenTypes.WHITE_SPACE) endIdx -= 1
                        for (i in startIdx until endIdx) {
                            children[i].accept(visitor)
                        }
                    }
                    visitor.consumeHtml("</h$depth>\n")
                }
            }

        baseProviders[MarkdownElementTypes.ATX_1] = makeHeadingProvider(1, MarkdownTokenTypes.ATX_CONTENT)
        baseProviders[MarkdownElementTypes.ATX_2] = makeHeadingProvider(2, MarkdownTokenTypes.ATX_CONTENT)
        baseProviders[MarkdownElementTypes.ATX_3] = makeHeadingProvider(3, MarkdownTokenTypes.ATX_CONTENT)
        baseProviders[MarkdownElementTypes.ATX_4] = makeHeadingProvider(4, MarkdownTokenTypes.ATX_CONTENT)
        baseProviders[MarkdownElementTypes.ATX_5] = makeHeadingProvider(5, MarkdownTokenTypes.ATX_CONTENT)
        baseProviders[MarkdownElementTypes.ATX_6] = makeHeadingProvider(6, MarkdownTokenTypes.ATX_CONTENT)
        baseProviders[MarkdownElementTypes.SETEXT_1] = makeHeadingProvider(1, MarkdownTokenTypes.SETEXT_CONTENT)
        baseProviders[MarkdownElementTypes.SETEXT_2] = makeHeadingProvider(2, MarkdownTokenTypes.SETEXT_CONTENT)

        // Paragraph: support top-level single-line Smart Headings when enabled
        val defaultParagraph = baseProviders[MarkdownElementTypes.PARAGRAPH]
        baseProviders[MarkdownElementTypes.PARAGRAPH] = object : GeneratingProvider {
            override fun processNode(
                visitor: HtmlGenerator.HtmlGeneratingVisitor,
                text: String,
                node: ASTNode
            ) {
                val isTopLevel = node.parent?.type == MarkdownElementTypes.MARKDOWN_FILE
                if (smartHeadings && isTopLevel) {
                    val raw = node.getTextInNode(text).toString()
                    val trimmed = raw.trim()
                    if (!trimmed.contains('\n') && !trimmed.contains('\r') && HeadingSlugifier.isSmartHeading(trimmed)) {
                        val plain = extractPlainText(node, text)
                        val lineIdx = startLine + countNewlinesUpTo(text, node.startOffset)
                        val id = CoreUtils.escapeHtml(allocator.allocate(plain, lineIdx))
                        visitor.consumeHtml("<h2 id=\"$id\">")
                        for (child in node.children) child.accept(visitor)
                        visitor.consumeHtml("</h2>\n")
                        return
                    }
                }
                if (defaultParagraph != null) {
                    defaultParagraph.processNode(visitor, text, node)
                } else {
                    visitor.consumeHtml("<p>")
                    for (child in node.children) child.accept(visitor)
                    visitor.consumeHtml("</p>\n")
                }
            }
        }

        // Tables: wrap in <div class="table-wrap">...</div> preserving align attributes
        val defaultTable = baseProviders[GFMElementTypes.TABLE]
        if (defaultTable != null) {
            baseProviders[GFMElementTypes.TABLE] = object : GeneratingProvider {
                override fun processNode(
                    visitor: HtmlGenerator.HtmlGeneratingVisitor,
                    text: String,
                    node: ASTNode
                ) {
                    visitor.consumeHtml("<div class=\"table-wrap\">")
                    defaultTable.processNode(visitor, text, node)
                    visitor.consumeHtml("</div>\n")
                }
            }
        }

        // GFM Task list checkboxes: normalize to <input checked="" disabled="" type="checkbox"> / <input disabled="" type="checkbox">
        val defaultListItem = baseProviders[MarkdownElementTypes.LIST_ITEM]
        if (defaultListItem != null) {
            baseProviders[MarkdownElementTypes.LIST_ITEM] = object : GeneratingProvider {
                override fun processNode(
                    visitor: HtmlGenerator.HtmlGeneratingVisitor,
                    text: String,
                    node: ASTNode
                ) {
                    val checkBox = node.findChildOfType(GFMTokenTypes.CHECK_BOX)
                    if (checkBox == null) {
                        defaultListItem.processNode(visitor, text, node)
                        return
                    }
                    val boxText = checkBox.getTextInNode(text).toString()
                    val checked = boxText.contains('x', ignoreCase = true)
                    val checkboxHtml = if (checked) {
                        "<input checked=\"\" disabled=\"\" type=\"checkbox\"> "
                    } else {
                        "<input disabled=\"\" type=\"checkbox\"> "
                    }
                    visitor.consumeHtml("<li>")
                    var emittedCheckbox = false
                    for (child in node.children) {
                        if (child.type == MarkdownTokenTypes.LIST_BULLET ||
                            child.type == MarkdownTokenTypes.LIST_NUMBER ||
                            child.type == GFMTokenTypes.CHECK_BOX
                        ) {
                            continue
                        }
                        if (!emittedCheckbox && child.type == MarkdownElementTypes.PARAGRAPH) {
                            emittedCheckbox = true
                            val isLoose = (node.parent as? ListCompositeNode)?.loose == true
                            if (isLoose) {
                                visitor.consumeHtml("<p>")
                                visitor.consumeHtml(checkboxHtml)
                                for (grand in child.children) grand.accept(visitor)
                                visitor.consumeHtml("</p>")
                            } else {
                                visitor.consumeHtml(checkboxHtml)
                                for (grand in child.children) grand.accept(visitor)
                            }
                            continue
                        }
                        if (!emittedCheckbox && child.type != MarkdownTokenTypes.WHITE_SPACE && child.type != MarkdownTokenTypes.EOL) {
                            emittedCheckbox = true
                            visitor.consumeHtml(checkboxHtml)
                        }
                        child.accept(visitor)
                    }
                    if (!emittedCheckbox) visitor.consumeHtml(checkboxHtml)
                    visitor.consumeHtml("</li>")
                }
            }
        }

        // Ordered list: preserve start attribute when first item number != 1
        baseProviders[MarkdownElementTypes.ORDERED_LIST] = object : GeneratingProvider {
            override fun processNode(
                visitor: HtmlGenerator.HtmlGeneratingVisitor,
                text: String,
                node: ASTNode
            ) {
                val firstItem = node.children.firstOrNull { it.type == MarkdownElementTypes.LIST_ITEM }
                val startNum = firstItem?.getTextInNode(text)?.toString()?.trimStart()
                    ?.takeWhile { it.isDigit() }
                    ?.takeIf { it.isNotEmpty() }
                    ?.toIntOrNull()
                val startAttr = if (startNum != null && startNum != 1) " start=\"$startNum\"" else ""
                visitor.consumeHtml("<ol$startAttr>")
                for (child in node.children) {
                    if (child.type == MarkdownElementTypes.LIST_ITEM) {
                        child.accept(visitor)
                    }
                }
                visitor.consumeHtml("</ol>\n")
            }
        }

        // GFM Strikethrough -> semantic <del>...</del> (GFMFlavourDescriptor defaults to <span class="user-del">)
        baseProviders[GFMElementTypes.STRIKETHROUGH] = object : GeneratingProvider {
            override fun processNode(
                visitor: HtmlGenerator.HtmlGeneratingVisitor,
                text: String,
                node: ASTNode
            ) {
                visitor.consumeHtml("<del>")
                for (child in node.children) {
                    if (child.type != GFMTokenTypes.TILDE) {
                        child.accept(visitor)
                    }
                }
                visitor.consumeHtml("</del>")
            }
        }

        // Horizontal rule -> <hr>\n
        baseProviders[MarkdownTokenTypes.HORIZONTAL_RULE] = object : GeneratingProvider {
            override fun processNode(
                visitor: HtmlGenerator.HtmlGeneratingVisitor,
                text: String,
                node: ASTNode
            ) {
                visitor.consumeHtml("<hr>\n")
            }
        }

        return baseProviders
    }

    private fun linkifyHtmlOutsideAnchorsAndCode(
        html: String,
        noLinkOpen: String,
        noLinkClose: String
    ): String {
        val hasMarkers = html.contains(noLinkOpen) || html.contains(noLinkClose)
        val hasUrlCandidate = html.length >= 4 && (html.contains("://") || html.contains("www.", ignoreCase = true))
        if (!hasMarkers && !hasUrlCandidate) {
            return html
        }
        val sb = StringBuilder(html.length + 32)
        var i = 0
        val len = html.length
        var anchorDepth = 0
        var codeDepth = 0
        var preDepth = 0
        var noLinkDepth = 0
        var textStart = 0

        fun flushSegment(end: Int) {
            if (end <= textStart) return
            val seg = html.substring(textStart, end)
            if (hasUrlCandidate && anchorDepth == 0 && codeDepth == 0 && preDepth == 0 && noLinkDepth == 0) {
                sb.append(linkifyBareUrls(seg))
            } else {
                sb.append(seg)
            }
        }

        while (i < len) {
            if (hasMarkers && html.startsWith(noLinkOpen, i)) {
                flushSegment(i)
                noLinkDepth += 1
                i += noLinkOpen.length
                textStart = i
                continue
            }
            if (hasMarkers && html.startsWith(noLinkClose, i)) {
                flushSegment(i)
                if (noLinkDepth > 0) noLinkDepth -= 1
                i += noLinkClose.length
                textStart = i
                continue
            }
            if (html[i] == '<') {
                val close = html.indexOf('>', i + 1)
                if (close == -1) break
                flushSegment(i)
                val tag = html.substring(i, close + 1)
                sb.append(tag)
                val lower = tag.lowercase()
                when {
                    lower.startsWith("<a ") || lower == "<a>" -> anchorDepth += 1
                    lower == "</a>" -> if (anchorDepth > 0) anchorDepth -= 1
                    lower.startsWith("<code ") || lower == "<code>" -> codeDepth += 1
                    lower == "</code>" -> if (codeDepth > 0) codeDepth -= 1
                    lower.startsWith("<pre ") || lower == "<pre>" -> preDepth += 1
                    lower == "</pre>" -> if (preDepth > 0) preDepth -= 1
                }
                i = close + 1
                textStart = i
            } else {
                i += 1
            }
        }
        flushSegment(len)
        return sb.toString()
    }

    fun renderBlock(
        src: String,
        startLine: Int,
        allocator: HeadingIdAllocator,
        smartHeadings: Boolean
    ): String {
        if (src.isEmpty()) return ""
        val noLinkOpen = pickUnusedMarker(src, '\uE001')
        val noLinkClose = pickUnusedMarker(src, '\uE002')
        val tree = JetBrainsParser(flavour, true, CancellationToken.NonCancellable)
            .buildMarkdownTreeFromString(src as CharSequence)
        val providers = buildProviders(tree, src, startLine, allocator, smartHeadings, noLinkOpen, noLinkClose)
        val html = HtmlGenerator(src, tree, providers, includeSrcPositions = false).generateHtml()
        return linkifyHtmlOutsideAnchorsAndCode(html, noLinkOpen, noLinkClose)
    }

    fun renderInline(src: String, extractPlain: Boolean = false): InlineRenderResult {
        if (src.isEmpty()) return InlineRenderResult("", "")
        val sentinel = pickUnusedMarker(src, '\uE000')
        val noLinkOpen = pickUnusedMarker(src, '\uE001')
        val noLinkClose = pickUnusedMarker(src, '\uE002')
        val wrapped = "$sentinel $src"
        val tree = JetBrainsParser(flavour, true, CancellationToken.NonCancellable)
            .buildMarkdownTreeFromString(wrapped as CharSequence)
        val providers = buildProviders(tree, wrapped, 0, HeadingIdAllocator(), smartHeadings = false, noLinkOpen, noLinkClose)
        val rawHtml = HtmlGenerator(wrapped, tree, providers, includeSrcPositions = false).generateHtml().trim()
        val unwrapped = if (rawHtml.startsWith("<p>") && rawHtml.endsWith("</p>") &&
            rawHtml.indexOf("</p>") == rawHtml.length - 4
        ) {
            rawHtml.substring(3, rawHtml.length - 4)
        } else {
            rawHtml
        }
        val strippedHtml = stripInlineSentinel(unwrapped, sentinel)
        val plain = if (extractPlain) stripInlineSentinel(extractPlainText(tree, wrapped), sentinel).trim() else ""
        return InlineRenderResult(linkifyHtmlOutsideAnchorsAndCode(strippedHtml, noLinkOpen, noLinkClose), plain)
    }
}
