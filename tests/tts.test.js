'use strict';

const assert = require('node:assert/strict');
const LOCAL_VOICE = { name: 'Local', lang: 'en-US', voiceURI: 'local', default: true, localService: true };

class FakeUtterance {
  constructor(text) {
    this.text = text;
    this.rate = 1;
    this.pitch = 1;
    this.voice = null;
    this.onstart = null;
    this.onboundary = null;
    this.onend = null;
    this.onerror = null;
  }
}

class FakeSynth {
  constructor() {
    this.speaking = false;
    this.paused = false;
    this.history = [];
    this.lastUtterance = null;
    this.onvoiceschanged = null;
  }
  speak(utterance) {
    this.speaking = true;
    this.paused = false;
    this.lastUtterance = utterance;
    this.history.push({ action: 'speak', text: utterance.text, rate: utterance.rate });
    if (utterance.onstart) utterance.onstart();
  }
  pause() { this.paused = true; this.history.push({ action: 'pause' }); }
  resume() { this.paused = false; this.history.push({ action: 'resume' }); }
  cancel() { this.speaking = false; this.paused = false; this.history.push({ action: 'cancel' }); }
  getVoices() { return [LOCAL_VOICE]; }
}

function classList() {
  const values = new Set();
  return {
    add(value) { values.add(value); },
    remove(value) { values.delete(value); },
    toggle(value, force) {
      if (force === undefined) values.has(value) ? values.delete(value) : values.add(value);
      else if (force) values.add(value);
      else values.delete(value);
    },
    contains(value) { return values.has(value); }
  };
}

class MockNode {
  constructor(nodeType, nodeValue = null, tagName = null) {
    this.nodeType = nodeType;
    this.nodeValue = nodeValue;
    this.tagName = tagName;
    this.childNodes = [];
    this.parentNode = null;
    this.attributes = {};
    this.classList = classList();
  }
  get parentElement() {
    return this.nodeType === 1 ? this : this.parentNode && this.parentNode.nodeType === 1 ? this.parentNode : null;
  }
  get previousSibling() {
    if (!this.parentNode) return null;
    const idx = this.parentNode.childNodes.indexOf(this);
    return idx > 0 ? this.parentNode.childNodes[idx - 1] : null;
  }
  appendChild(child) { child.parentNode = this; this.childNodes.push(child); return child; }
  replaceChild(newChild, oldChild) {
    const index = this.childNodes.indexOf(oldChild);
    if (index === -1) return;
    if (newChild.nodeType === 11) {
      const children = [...newChild.childNodes];
      children.forEach(child => { child.parentNode = this; });
      this.childNodes.splice(index, 1, ...children);
      newChild.childNodes = [];
    } else {
      newChild.parentNode = this;
      this.childNodes.splice(index, 1, newChild);
    }
  }
  setAttribute(name, value) { this.attributes[name] = value; }
  getAttribute(name) { return this.attributes[name] || null; }
  closest(selector) {
    const tags = selector.split(',').map(v => v.trim().toUpperCase());
    let cur = this;
    while (cur) {
      if (cur.tagName && tags.includes(cur.tagName.toUpperCase())) return cur;
      cur = cur.parentNode;
    }
    return null;
  }
  get textContent() { return this.nodeType === 3 ? this.nodeValue : this.childNodes.map(c => c.textContent).join(''); }
  set textContent(value) { this.childNodes = [new MockNode(3, value)]; this.childNodes[0].parentNode = this; }
}

class MockDocument {
  createTextNode(text) { return new MockNode(3, text); }
  createElement(tag) { return new MockNode(1, null, tag.toUpperCase()); }
  createDocumentFragment() { return new MockNode(11); }
  createTreeWalker(root, _showWhat, filter) {
    const nodes = [];
    const visit = node => {
      if (node.nodeType === 3) {
        const res = filter ? filter.acceptNode(node) : NodeFilter.FILTER_ACCEPT;
        if (res === NodeFilter.FILTER_ACCEPT) nodes.push(node);
        return;
      }
      node.childNodes.forEach(visit);
    };
    visit(root);
    let idx = -1;
    return {
      currentNode: null,
      nextNode() { idx += 1; this.currentNode = nodes[idx] || null; return Boolean(this.currentNode); }
    };
  }
}

(async () => {
  global.SpeechSynthesisUtterance = FakeUtterance;
  global.NodeFilter = { SHOW_TEXT: 4, FILTER_ACCEPT: 1, FILTER_REJECT: 2, FILTER_SKIP: 3 };
  global.document = {
    hidden: false,
    addEventListener() {},
    createElement() { return { value: '', textContent: '', selected: false, dataset: {} }; }
  };

  const { createAppContext } = await import('../src/core/state.mjs');
  const tts = await import('../src/tts/index.mjs');

  // 1. Chunking & voice helpers
  const short = 'This is a short sample sentence.';
  assert.deepEqual(tts.chunkText(short), [{ text: short, start: 0, end: short.length }]);
  const longText = 'The quick brown fox jumps over the lazy dog repeatedly to test long character chunking in our reading app. Every sentence splits cleanly on word boundaries so browsers never drop audio mid-paragraph.';
  const chunks = tts.chunkText(longText, 100, 190);
  assert(chunks.length > 1);
  chunks.forEach(c => {
    assert(c.text.length <= 190);
    assert(c.start >= 100);
    assert.equal(c.end, c.start + c.text.length);
  });
  assert.deepEqual(tts.chunkText('A'.repeat(250)).map(c => c.text.length), [190, 60]);

  const sortedVoices = tts.deduplicateAndSortVoices([
    { name: 'Google US English', lang: 'en-US', voiceURI: 'g1', default: false },
    { name: 'Google US English', lang: 'en-US', voiceURI: 'g2', default: false },
    { name: 'Alex', lang: 'en-US', voiceURI: 'alex', default: true },
    { name: 'Anna', lang: 'de-DE', voiceURI: 'anna', default: false }
  ]);
  assert.equal(sortedVoices.length, 3);
  assert.equal(sortedVoices[0].name, 'Alex');
  assert.equal(tts.resolveVoiceIndex(sortedVoices, 'anna', 'en-US'), sortedVoices.findIndex(v => v.voiceURI === 'anna'));
  console.log('✓ TTS chunking and voice sorting passed.');

  // 2. DOM word tokenization (and script/style rejection)
  const doc = new MockDocument();
  const article = doc.createElement('article');
  const h1 = doc.createElement('h1');
  h1.appendChild(doc.createTextNode('Chapter One'));
  article.appendChild(h1);
  const scriptNode = doc.createElement('script');
  scriptNode.appendChild(doc.createTextNode('ignoredCode()'));
  article.appendChild(scriptNode);
  const p = doc.createElement('p');
  p.appendChild(doc.createTextNode('This is '));
  const strong = doc.createElement('strong');
  strong.appendChild(doc.createTextNode('bold text'));
  p.appendChild(strong);
  p.appendChild(doc.createTextNode(', '));
  const em = doc.createElement('em');
  em.appendChild(doc.createTextNode('un'));
  p.appendChild(em);
  p.appendChild(doc.createTextNode('believable'));
  p.appendChild(doc.createElement('br'));
  p.appendChild(doc.createTextNode('NextLine'));
  article.appendChild(p);
  const table = doc.createElement('table');
  const tr = doc.createElement('tr');
  const td1 = doc.createElement('td');
  td1.appendChild(doc.createTextNode('CellA'));
  const td2 = doc.createElement('td');
  td2.appendChild(doc.createTextNode('CellB'));
  tr.appendChild(td1);
  tr.appendChild(td2);
  table.appendChild(tr);
  article.appendChild(table);

  const tokenized = tts.tokenizeReaderDOM(article, doc);
  assert.equal(tokenized.spans.length, tokenized.meta.length);
  assert(!tokenized.text.includes('ignoredCode'), 'Script nodes must be rejected from spoken text');
  assert(tokenized.text.includes('bold text, unbelievable\nNextLine'), 'Inline punctuation/splits must not gain spurious spaces, and <br> must separate lines');
  assert(tokenized.text.includes('CellA\n\nCellB'), 'Table cells must be cleanly separated');
  tokenized.meta.forEach(word => {
    assert.equal(tokenized.text.slice(word.start, word.end), word.text);
    assert.equal(word.element.getAttribute('data-word-idx'), String(word.index));
  });
  assert.equal(tokenized.spans.find(s => s.textContent === 'bold').parentNode.tagName, 'STRONG');
  const inlineParagraph = doc.createElement('p');
  const firstInline = doc.createElement('strong');
  firstInline.appendChild(doc.createTextNode('first'));
  inlineParagraph.appendChild(firstInline);
  inlineParagraph.appendChild(doc.createTextNode(' '));
  const secondInline = doc.createElement('em');
  secondInline.appendChild(doc.createTextNode('second'));
  inlineParagraph.appendChild(secondInline);
  const inlineResult = tts.tokenizeReaderDOM(inlineParagraph, doc);
  assert.equal(inlineResult.text, 'first second', 'Standalone inline whitespace must separate spoken words');
  inlineResult.meta.forEach(word => assert.equal(inlineResult.text.slice(word.start, word.end), word.text));
  console.log('✓ DOM word tokenization passed.');

  // 3. Playback state machine, boundary highlight, external interrupt pause, & speed chip sync
  function createFixture(isMobile) {
    const synth = new FakeSynth();
    const statuses = [];
    const announcements = [];
    const spans = Array.from({ length: 9 }, () => ({ classList: classList(), scrollIntoView() {} }));
    const context = createAppContext({
      readerContent: { querySelectorAll: () => [], contains: () => true },
      voiceSelect: { value: '', innerHTML: '', appendChild() {} },
      voiceRateInput: { value: '1.0' }
    });
    const session = context.runtime.tts;
    session.supported = true;
    session.synth = synth;
    session.isMobile = isMobile;
    session.wordSpans = spans;
    session.wordMeta = [
      { index: 0, text: 'The', start: 0, end: 3, element: spans[0] },
      { index: 1, text: 'quick', start: 4, end: 9, element: spans[1] },
      { index: 2, text: 'brown', start: 10, end: 15, element: spans[2] },
      { index: 3, text: 'fox', start: 16, end: 19, element: spans[3] },
      { index: 4, text: 'jumps', start: 20, end: 25, element: spans[4] },
      { index: 5, text: 'over', start: 26, end: 30, element: spans[5] },
      { index: 6, text: 'the', start: 31, end: 34, element: spans[6] },
      { index: 7, text: 'lazy', start: 35, end: 39, element: spans[7] },
      { index: 8, text: 'dog', start: 40, end: 43, element: spans[8] }
    ];
    session.fullSpokenText = 'The quick brown fox jumps over the lazy dog';
    const controller = tts.createTTS(context, { ui: {
      showStatus: message => statuses.push(message),
      announceLive: message => announcements.push(message)
    } });
    controller.populateVoices();
    return { controller, session, synth, context, statuses, announcements };
  }

  const desktop = createFixture(false);
  desktop.controller.startSpeech(0);
  assert.equal(desktop.session.state, 'playing');
  assert(desktop.session.keepAliveTimer);
  // Word boundary updates highlight cleanly
  desktop.synth.lastUtterance.onboundary({ name: 'word', charIndex: 10 });
  assert.equal(desktop.session.currentWordIndex, 2);
  // External interrupt pauses instead of skipping ahead
  desktop.synth.lastUtterance.onerror({ error: 'interrupted' });
  assert.equal(desktop.session.state, 'paused', 'External interruption must pause cleanly');
  desktop.controller.resumeSpeech();
  assert.equal(desktop.session.state, 'playing');
  desktop.controller.pauseSpeech();
  assert.equal(desktop.session.state, 'paused');
  assert.equal(desktop.synth.history.at(-1).action, 'pause');
  desktop.controller.resumeSpeech();
  assert.equal(desktop.session.state, 'playing');
  assert.equal(desktop.synth.history.at(-1).action, 'resume');
  desktop.controller.stopTTS();
  assert.equal(desktop.session.state, 'idle');

  const longPause = createFixture(false);
  longPause.controller.startSpeech(0);
  longPause.controller.pauseSpeech();
  longPause.session.pausedAt = Date.now() - 20000;
  longPause.controller.resumeSpeech();
  const recent = longPause.synth.history.slice(-2).map(h => h.action);
  assert(recent.includes('cancel') && recent.includes('speak') && !recent.includes('resume'));
  longPause.controller.stopTTS();

  const mobile = createFixture(true);
  mobile.controller.startSpeech(2);
  assert.equal(mobile.session.keepAliveTimer, null);
  mobile.controller.pauseSpeech();
  assert.equal(mobile.synth.history.at(-1).action, 'cancel');
  mobile.controller.resumeSpeech();
  assert(mobile.synth.history.filter(e => e.action === 'speak').at(-1).text.startsWith('brown'));
  mobile.controller.stopTTS();

  // Idle announcement guard
  const announcements = [];
  const annCtx = createAppContext({ readerContent: { querySelectorAll: () => [], contains: () => true }, voiceRateInput: { value: '1.0' }, voiceSelect: { value: '', innerHTML: '', appendChild() {} } });
  annCtx.runtime.tts.supported = true;
  annCtx.runtime.tts.synth = new FakeSynth();
  annCtx.runtime.tts.wordSpans = [{ classList: classList(), scrollIntoView() {} }];
  annCtx.runtime.tts.wordMeta = [{ index: 0, text: 'Hello', start: 0, end: 5 }];
  annCtx.runtime.tts.fullSpokenText = 'Hello';
  const annCtrl = tts.createTTS(annCtx, { ui: { showStatus() {}, announceLive: m => announcements.push(m) } });
  annCtrl.populateVoices();
  annCtrl.invalidateTokenization();
  assert.equal(announcements.length, 0);
  annCtx.runtime.tts.wordSpans = [{ classList: classList(), scrollIntoView() {} }];
  annCtx.runtime.tts.wordMeta = [{ index: 0, text: 'Hello', start: 0, end: 5 }];
  annCtx.runtime.tts.fullSpokenText = 'Hello';
  annCtrl.startSpeech(0);
  annCtrl.stopTTS();
  annCtrl.stopTTS();
  assert.equal(announcements.filter(a => a === 'Text-to-speech stopped.').length, 1);

  // Voice select churn guard + audioSpeedBtn / speedChips exact synchronization
  let innerHtmlWrites = 0;
  const voiceSelect = { value: '', _h: '', set innerHTML(v) { innerHtmlWrites++; this._h = v; }, get innerHTML() { return this._h; }, appendChild() {} };
  const voiceSynth = new FakeSynth();
  voiceSynth.getVoices = () => [
    { name: 'Alex', lang: 'en-US', voiceURI: 'alex-uri', default: true, localService: true },
    { name: 'Samantha', lang: 'en-US', voiceURI: 'sam-uri', default: false, localService: true }
  ];
  const makeChip = speed => ({
    attrs: { 'data-speed': String(speed) },
    classList: classList(),
    getAttribute(k) { return this.attrs[k]; },
    setAttribute(k, v) { this.attrs[k] = v; }
  });
  const speedChips = [0.8, 1.0, 1.5, 2.0].map(makeChip);
  const voiceCtx = createAppContext({
    voiceSelect,
    voiceRateInput: { value: '0.8' },
    voiceRateVal: { textContent: '0.8x' },
    audioSpeedBtn: { textContent: '0.8x' },
    speedChips
  });
  voiceCtx.runtime.tts.supported = true;
  voiceCtx.runtime.tts.synth = voiceSynth;
  const voiceCtrl = tts.createTTS(voiceCtx, { ui: { showStatus() {}, announceLive() {} } });
  voiceCtrl.populateVoices();
  voiceCtrl.populateVoices();
  assert.equal(innerHtmlWrites, 1);

  // Cycling from 0.8 -> 1.0 must immediately activate the 1.0x speed chip (not stay on 0.8x)
  voiceCtrl.cycleVoiceSpeed();
  assert.equal(voiceCtx.els.voiceRateInput.value, 1.0);
  assert.equal(speedChips[0].classList.contains('active'), false);
  assert.equal(speedChips[1].classList.contains('active'), true);
  voiceCtx.els.voiceRateInput.value = '2.0';
  voiceCtrl.cycleVoiceSpeed();
  assert.equal(voiceCtx.els.voiceRateInput.value, 0.8);
  assert.equal(speedChips[0].classList.contains('active'), true);

  // Fallback estimate timer, invalid charIndex guard, non-boundary resume, & paused speed/voice change
  const estSynth = new FakeSynth();
  let estUtt = null;
  estSynth.speak = u => { estUtt = u; estSynth.history.push({ action: 'speak', text: u.text, rate: u.rate }); };
  const estCtx = createAppContext({ voiceRateInput: { value: '1.0' }, readerContent: { querySelectorAll: () => [], contains: () => true }, voiceSelect: { value: '', innerHTML: '', appendChild() {} } });
  estCtx.runtime.tts.supported = true;
  estCtx.runtime.tts.synth = estSynth;
  estCtx.runtime.tts.isMobile = false;
  estCtx.runtime.tts.wordMeta = [
    { index: 0, text: 'First', start: 0, end: 5 },
    { index: 1, text: 'Second', start: 6, end: 12 },
    { index: 2, text: 'Third', start: 13, end: 18 }
  ];
  estCtx.runtime.tts.wordSpans = [
    { classList: classList(), scrollIntoView() {} },
    { classList: classList(), scrollIntoView() {} },
    { classList: classList(), scrollIntoView() {} }
  ];
  estCtx.runtime.tts.fullSpokenText = 'First Second Third';
  const estCtrl = tts.createTTS(estCtx, { ui: { showStatus() {}, announceLive() {} } });
  estCtrl.populateVoices();
  estCtrl.startSpeech(0);
  estUtt.onstart();
  // Invalid/missing charIndex must not disable estimateTimer
  estUtt.onboundary({ name: 'word', charIndex: undefined });
  assert.equal(estCtx.runtime.tts.chunkHasBoundary, false);
  assert(estCtx.runtime.tts.estimateTimer, 'Invalid charIndex must keep estimateTimer running');
  await new Promise(resolve => setTimeout(resolve, 120));
  assert(estCtx.runtime.tts.currentWordIndex >= 0);

  // Short desktop pause + resume without boundary must restart estimateTimer
  estCtrl.pauseSpeech();
  assert.equal(estCtx.runtime.tts.estimateTimer, null);
  estCtrl.resumeSpeech();
  assert(estCtx.runtime.tts.estimateTimer, 'Resuming non-boundary desktop speech must restart estimateTimer');

  // Changing speed while paused must restart utterance on resume with new speed
  estCtrl.pauseSpeech();
  estCtrl.setVoiceSpeed(1.5, { restart: true });
  assert.equal(estCtx.runtime.tts.needsRestartOnResume, true);
  estCtrl.resumeSpeech();
  assert.equal(estSynth.history.at(-1).action, 'speak', 'Resuming after speed change while paused must restart utterance');
  assert.equal(estSynth.history.at(-1).rate, 1.5);
  estCtrl.stopTTS();

  // initializeVoices keeps onvoiceschanged active so late-loading voices populate
  let voicePool = [LOCAL_VOICE];
  const lateVoiceSynth = new FakeSynth();
  lateVoiceSynth.getVoices = () => voicePool;
  const lateVoiceSelect = { value: '', innerHTML: '', options: [], appendChild(opt) { this.options.push(opt); } };
  const lateCtx = createAppContext({ voiceSelect: lateVoiceSelect });
  lateCtx.runtime.tts.supported = true;
  lateCtx.runtime.tts.synth = lateVoiceSynth;
  const lateCtrl = tts.createTTS(lateCtx, { ui: { showStatus() {}, announceLive() {} } });
  lateCtrl.initializeVoices();
  assert.equal(lateCtx.runtime.tts.voices.length, 1);
  assert.equal(typeof lateVoiceSynth.onvoiceschanged, 'function', 'onvoiceschanged must remain registered for late-loading voices');
  const remoteVoice = { ...LOCAL_VOICE, voiceURI: 'remote', localService: false };
  voicePool = [remoteVoice, ...voicePool, { ...LOCAL_VOICE, name: 'Local HD', voiceURI: 'local-hd', default: false }];
  lateVoiceSynth.onvoiceschanged();
  assert.equal(lateCtx.runtime.tts.voices.length, 2, 'Late-loading local voices must populate when voiceschanged fires');
  assert(lateCtx.runtime.tts.voices.every(voice => voice.localService === true));

  // Remote defaults must never win over an available local voice, even with the same name.
  const localOnly = createFixture(true);
  localOnly.synth.getVoices = () => [remoteVoice, { ...LOCAL_VOICE, default: false }];
  localOnly.controller.populateVoices();
  localOnly.controller.startSpeech();
  assert.equal(localOnly.synth.lastUtterance.voice.localService, true);
  assert.equal(localOnly.synth.lastUtterance.voice.voiceURI, 'local');
  localOnly.controller.stopTTS();

  // Empty, remote-only, or unclassified voice lists must not invoke the browser default.
  for (const pool of [[], [remoteVoice], [{ name: 'Unknown', lang: 'en-US', voiceURI: 'unknown' }]]) {
    const blocked = createFixture(true);
    blocked.synth.getVoices = () => pool;
    blocked.controller.populateVoices();
    blocked.controller.startSpeech();
    assert.equal(blocked.session.voices.length, 0);
    assert.equal(blocked.synth.lastUtterance, null);
    assert.equal(blocked.session.state, 'idle');
    assert.equal(blocked.session.currentWordIndex, -1);
    assert(blocked.statuses.some(message => /local.*voice/i.test(message)));
    assert(!blocked.announcements.includes('Text-to-speech started.'));
  }

  // Losing the local voice between chunks must stop playback instead of falling back.
  const removed = createFixture(true);
  removed.session.fullSpokenText = longText;
  removed.controller.startSpeech();
  assert(removed.session.chunks.length > 1);
  const firstUtterance = removed.synth.lastUtterance;
  removed.synth.getVoices = () => [remoteVoice];
  removed.controller.populateVoices();
  firstUtterance.onend();
  assert.equal(removed.synth.history.filter(event => event.action === 'speak').length, 1);
  assert.equal(removed.session.state, 'idle');

  const rejected = createFixture(true);
  global.SpeechSynthesisUtterance = class extends FakeUtterance {
    set voice(value) { if (value) throw new Error('Voice unavailable'); }
    get voice() { return null; }
  };
  try {
    rejected.controller.startSpeech();
    assert.equal(rejected.synth.lastUtterance, null, 'A rejected local voice must not fall back to the default');
    assert.equal(rejected.session.state, 'idle');
    assert.equal(rejected.session.currentWordIndex, -1);
    assert(!rejected.announcements.includes('Text-to-speech started.'));
  } finally {
    global.SpeechSynthesisUtterance = FakeUtterance;
  }

  console.log('✓ Local-only TTS, playback state machine, external interrupt pause, and speed chip sync passed.');
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
