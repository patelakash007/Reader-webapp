const fs = require('node:fs');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const rootDir = path.resolve(__dirname, '..');

function walkFiles(dir, ext) {
  if (!fs.existsSync(dir)) return [];
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const fullPath = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...walkFiles(fullPath, ext));
    } else if (entry.name.endsWith(ext)) {
      results.push(fullPath);
    }
  }
  return results.sort();
}

const srcFiles = walkFiles(path.join(rootDir, 'src'), '.mjs');
const scriptFiles = walkFiles(path.join(rootDir, 'scripts'), '.js');
const testFiles = walkFiles(path.join(rootDir, 'tests'), '.js');
const rootFiles = ['script.js', 'sw.js']
  .map(f => path.join(rootDir, f))
  .filter(f => fs.existsSync(f));

const allFiles = [...rootFiles, ...srcFiles, ...scriptFiles, ...testFiles];

// 1. JavaScript syntax validation on all files
for (const filePath of allFiles) {
  const result = spawnSync(process.execPath, ['--check', filePath], { encoding: 'utf8' });
  if (result.status !== 0) {
    process.stderr.write(result.stderr || `Syntax check failed for ${filePath}.\n`);
    process.exit(result.status || 1);
  }
}

// 2. ESM import integrity & dead-file check
(async () => {
  const importedFiles = new Set([path.join(rootDir, 'src', 'app.mjs')]);

  for (const filePath of srcFiles) {
    const content = fs.readFileSync(filePath, 'utf8');
    const importRegex = /(?:import|export)\s+\{([^}]+)\}\s+from\s+['"](\.[^'"]+)['"]/g;
    let match;
    while ((match = importRegex.exec(content)) !== null) {
      const importedNames = match[1].split(',').map(s => s.trim().split(/\s+as\s+/)[0]).filter(Boolean);
      const relativeModule = match[2];
      const targetPath = path.resolve(path.dirname(filePath), relativeModule);
      if (!fs.existsSync(targetPath)) {
        console.error(`Import target does not exist: ${relativeModule} in ${filePath}`);
        process.exit(1);
      }
      importedFiles.add(targetPath);
      try {
        const mod = await import(targetPath);
        for (const name of importedNames) {
          if (!(name in mod)) {
            console.error(`Missing export '${name}' from ${relativeModule} imported by ${filePath}`);
            process.exit(1);
          }
        }
      } catch (err) {
        console.error(`Failed to load module ${targetPath}:`, err);
        process.exit(1);
      }
    }
  }

  // Ensure no orphan .mjs files exist under src/
  const orphanFiles = srcFiles.filter(filePath => !importedFiles.has(filePath));
  if (orphanFiles.length > 0) {
    console.error(`Unreachable dead module(s) under src/: ${orphanFiles.map(f => path.relative(rootDir, f)).join(', ')}`);
    process.exit(1);
  }

  console.log(`JavaScript syntax and import validation passed for ${allFiles.length} files (${srcFiles.length} active modules).`);
})().catch(err => {
  console.error(err);
  process.exit(1);
});
