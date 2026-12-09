import assert from 'node:assert/strict';
import { readFile, readdir } from 'node:fs/promises';
import { join } from 'node:path';
import { labDir, workbenchDir } from './surfaces.mjs';

const [mode, ...rest] = process.argv.slice(2);
if (rest.length || (mode && mode !== '--workbench-only')) {
  throw new Error('Usage: node tool/check-bundle-boundary.mjs [--workbench-only]');
}

const labMarkers = ['widget/lab-controlled-disclosure', 'qsRuntimeLab'];

async function* assets(root, prefix = '') {
  for (const item of await readdir(join(root, prefix), { withFileTypes: true })) {
    const path = prefix ? `${prefix}/${item.name}` : item.name;
    if (item.isDirectory()) yield* assets(root, path);
    else {
      assert(item.isFile(), `Unexpected generated asset: ${path}`);
      yield path;
    }
  }
}

const required = new Set(['index.html', 'ui-base.css', 'workbench.css', 'js/main.js']);
for await (const path of assets(workbenchDir)) {
  assert(!path.startsWith('lab/') && path !== 'lab.css', `Lab asset in product: ${path}`);
  const content = await readFile(join(workbenchDir, path));
  if (required.delete(path)) assert(content.length > 0, `Empty product asset: ${path}`);
  for (const marker of labMarkers) {
    assert(!content.includes(marker), `Lab fixture marker ${marker} in product asset ${path}`);
  }
}
assert.equal(required.size, 0, `Missing product assets: ${[...required].join(', ')}`);
assert.match(await readFile(join(workbenchDir, 'js/main.js'), 'utf8'), /\/api\/spaces/,
  'Product JS does not contain the workbench API client');

if (mode !== '--workbench-only') {
  const lab = await readFile(join(labDir, 'lab/js/main.js'));
  for (const marker of labMarkers) {
    assert(lab.includes(marker), `Lab release does not contain expected fixture marker: ${marker}`);
  }
}

console.log(`Product artifacts contain no lab fixture markers${mode ? '' : '; markers verified in the lab release'}.`);
