const fs = require('node:fs');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { spawnSync } = require('node:child_process');

const rootDir = path.resolve(__dirname, '..');

function walkFiles(dir, ext) {
  if (!fs.existsSync(dir)) return [];
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const fullPath = path.join(dir, entry.name);
    if (entry.isDirectory()) results.push(...walkFiles(fullPath, ext));
    else if (entry.name.endsWith(ext)) results.push(fullPath);
  }
  return results.sort();
}

const srcFiles = walkFiles(path.join(rootDir, 'src'), '.mjs');
const cssFiles = walkFiles(path.join(rootDir, 'styles'), '.css');
const scriptFiles = walkFiles(path.join(rootDir, 'scripts'), '.js');
const testFiles = walkFiles(path.join(rootDir, 'tests'), '.js');
const rootFiles = ['script.js', 'sw.js']
  .map(f => path.join(rootDir, f))
  .filter(f => fs.existsSync(f));

const allJsFiles = [...rootFiles, ...srcFiles, ...scriptFiles, ...testFiles];

// 1. JavaScript syntax validation on all JS/MJS files
for (const filePath of allJsFiles) {
  const result = spawnSync(process.execPath, ['--check', filePath], { encoding: 'utf8' });
  if (result.status !== 0) {
    process.stderr.write(result.stderr || `Syntax check failed for ${filePath}.\n`);
    process.exit(result.status || 1);
  }
}

function getRelativeImports(filePath) {
  const content = fs.readFileSync(filePath, 'utf8');
  const edges = [];
  const importRegex = /(?:import|export)\s+(?:(\{[^}]*\})|[^'";]+)?\s*(?:from\s+)?['"](\.[^'"]+)['"]/g;
  let match;
  while ((match = importRegex.exec(content)) !== null) {
    const namedBlock = match[1] || '';
    const named = namedBlock
      ? namedBlock.slice(1, -1).split(',').map(s => s.trim().split(/\s+as\s+/)[0]).filter(Boolean)
      : [];
    const targetPath = path.resolve(path.dirname(filePath), match[2]);
    edges.push({ relative: match[2], targetPath, named });
  }
  return edges;
}

// 2. Trace reachability strictly from src/app.mjs and verify all imports & exports
(async () => {
  const entryFile = path.join(rootDir, 'src', 'app.mjs');
  const reachable = new Set();
  const queue = [entryFile];

  while (queue.length) {
    const current = queue.pop();
    if (reachable.has(current)) continue;
    reachable.add(current);
    for (const edge of getRelativeImports(current)) {
      if (!fs.existsSync(edge.targetPath)) {
        console.error(`Import target does not exist: ${edge.relative} in ${path.relative(rootDir, current)}`);
        process.exit(1);
      }
      if (edge.named.length) {
        const mod = await import(pathToFileURL(edge.targetPath).href);
        for (const name of edge.named) {
          if (!(name in mod)) {
            console.error(`Missing export '${name}' from ${edge.relative} imported by ${path.relative(rootDir, current)}`);
            process.exit(1);
          }
        }
      }
      if (edge.targetPath.startsWith(path.join(rootDir, 'src')) && !reachable.has(edge.targetPath)) {
        queue.push(edge.targetPath);
      }
    }
  }

  const deadModules = srcFiles.filter(f => !reachable.has(f));
  if (deadModules.length > 0) {
    console.error(`Unreachable dead JS module(s): ${deadModules.map(f => path.relative(rootDir, f)).join(', ')}`);
    process.exit(1);
  }

  // 3. Trace CSS reachability from styles/main.css
  const cssEntry = path.join(rootDir, 'styles', 'main.css');
  const reachableCss = new Set();
  const cssQueue = [cssEntry];
  while (cssQueue.length) {
    const current = cssQueue.pop();
    if (reachableCss.has(current)) continue;
    reachableCss.add(current);
    const cssSource = fs.readFileSync(current, 'utf8');
    const cssImportRegex = /@import\s+(?:url\(\s*)?['"](\.[^'"]+\.css)['"]\s*\)?/g;
    let m;
    while ((m = cssImportRegex.exec(cssSource)) !== null) {
      const target = path.resolve(path.dirname(current), m[1]);
      if (!fs.existsSync(target)) {
        console.error(`Missing CSS import: ${m[1]} in ${path.relative(rootDir, current)}`);
        process.exit(1);
      }
      if (!reachableCss.has(target)) cssQueue.push(target);
    }
  }

  const deadCss = cssFiles.filter(f => !reachableCss.has(f));
  if (deadCss.length > 0) {
    console.error(`Unreachable dead CSS file(s): ${deadCss.map(f => path.relative(rootDir, f)).join(', ')}`);
    process.exit(1);
  }

  console.log(`Syntax, import, and reachability check passed (${allJsFiles.length} JS files, ${srcFiles.length} active modules, ${cssFiles.length} active CSS files).`);
})().catch(err => {
  console.error(err);
  process.exit(1);
});
