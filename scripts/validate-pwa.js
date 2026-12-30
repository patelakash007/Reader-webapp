const fs = require('node:fs');
const path = require('node:path');

const rootDir = path.resolve(__dirname, '..');

function getLocalModuleImports(relativePath) {
  const source = fs.readFileSync(path.join(rootDir, relativePath), 'utf8');
  return [...source.matchAll(/(?:import|export)\s+(?:[^'";]+?\s+from\s+)?['"](\.{1,2}\/[^'"]+\.mjs)['"]/g)]
    .map(match => path.posix.normalize(path.posix.join(path.posix.dirname(relativePath), match[1])));
}

function getModuleGraph(entryPath) {
  const graph = new Set();
  const pending = [entryPath];
  while (pending.length) {
    const current = pending.pop();
    if (graph.has(current)) continue;
    graph.add(current);
    getLocalModuleImports(current).forEach(importPath => {
      if (!graph.has(importPath)) pending.push(importPath);
    });
  }
  return [...graph].sort();
}

function getCssGraph(entryPath) {
  const graph = new Set();
  const pending = [entryPath];
  while (pending.length) {
    const current = pending.pop();
    if (graph.has(current)) continue;
    graph.add(current);
    const source = fs.readFileSync(path.join(rootDir, current), 'utf8');
    const imports = [...source.matchAll(/@import\s+(?:url\(\s*)?['"](\.{1,2}\/[^'"]+\.css)['"]\s*\)?/g)]
      .map(match => path.posix.normalize(path.posix.join(path.posix.dirname(current), match[1])));
    imports.forEach(importPath => {
      if (!graph.has(importPath)) pending.push(importPath);
    });
  }
  return [...graph].sort();
}

function parseAppShellArray(swSource) {
  const match = swSource.match(/const\s+APP_SHELL\s*=\s*\[([\s\S]*?)\];/);
  if (!match) {
    console.error('Could not locate APP_SHELL array in sw.js.');
    process.exit(1);
  }
  return [...match[1].matchAll(/['"]([^'"]+)['"]/g)].map(m => m[1]);
}

const indexHtml = fs.readFileSync(path.join(rootDir, 'index.html'), 'utf8');
const scriptSource = fs.readFileSync(path.join(rootDir, 'script.js'), 'utf8');
if (!indexHtml.includes('styles/main.css')) {
  console.error('index.html does not reference styles/main.css.');
  process.exit(1);
}
if (!indexHtml.includes('script.js')) {
  console.error('index.html does not reference script.js.');
  process.exit(1);
}
if (!scriptSource.includes("import('./src/app.mjs')")) {
  console.error('script.js does not import ./src/app.mjs.');
  process.exit(1);
}
if (!indexHtml.includes('rel="manifest"') && !indexHtml.includes("rel='manifest'")) {
  console.error('index.html does not link to manifest.webmanifest.');
  process.exit(1);
}

const manifest = JSON.parse(fs.readFileSync(path.join(rootDir, 'manifest.webmanifest'), 'utf8'));
for (const field of ['name', 'short_name', 'start_url', 'display', 'icons', 'share_target', 'file_handlers']) {
  if (!manifest[field]) {
    console.error(`manifest.webmanifest is missing required field: ${field}`);
    process.exit(1);
  }
}
if (!Array.isArray(manifest.icons) || manifest.icons.length < 2) {
  console.error('manifest.webmanifest must define at least two icons.');
  process.exit(1);
}
const iconPaths = manifest.icons.map(icon => icon && icon.src).filter(Boolean);
const missingIcons = iconPaths.filter(src => !fs.existsSync(path.join(rootDir, src)));
if (missingIcons.length > 0) {
  console.error(`manifest.webmanifest references missing icons: ${missingIcons.join(', ')}`);
  process.exit(1);
}

const moduleGraph = getModuleGraph('src/app.mjs');
const cssGraph = getCssGraph('styles/main.css');
const requiredFiles = [
  'index.html',
  'script.js',
  'manifest.webmanifest',
  'vendor/marked.esm.mjs',
  ...iconPaths,
  ...cssGraph,
  ...moduleGraph
];

const missingFiles = requiredFiles.filter(rel => !fs.existsSync(path.join(rootDir, rel)));
if (missingFiles.length > 0) {
  console.error(`Missing required PWA files: ${missingFiles.join(', ')}`);
  process.exit(1);
}

// Parse APP_SHELL in sw.js and validate BOTH directions (no duplicates, no missing files, no stale entries)
const swSource = fs.readFileSync(path.join(rootDir, 'sw.js'), 'utf8');
const appShellEntries = parseAppShellArray(swSource);
const appShellSet = new Set(appShellEntries);
if (appShellSet.size !== appShellEntries.length) {
  console.error('sw.js APP_SHELL contains duplicate entries.');
  process.exit(1);
}

const missingFromShell = requiredFiles.filter(rel => !appShellSet.has(`./${rel}`));
if (missingFromShell.length > 0) {
  console.error(`sw.js APP_SHELL is missing files: ${missingFromShell.join(', ')}`);
  process.exit(1);
}

const staleShellEntries = appShellEntries
  .filter(entry => entry !== './')
  .filter(entry => !fs.existsSync(path.join(rootDir, entry.replace(/^\.\//, ''))));
if (staleShellEntries.length > 0) {
  console.error(`sw.js APP_SHELL contains non-existent file(s): ${staleShellEntries.join(', ')}`);
  process.exit(1);
}

console.log(`PWA validation passed: ${appShellEntries.length} APP_SHELL entries (${moduleGraph.length} JS + ${cssGraph.length} CSS) verified in both directions.`);
