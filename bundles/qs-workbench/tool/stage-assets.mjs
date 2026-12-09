import { copyFile, mkdir } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { labDir, workbenchDir } from './surfaces.mjs';

const sharedStyle = 'packages/qs-ui/assets/ui-base.css';
const surfaces = new Map([
  ['workbench', [workbenchDir, [
    ['bundles/qs-workbench/public/index.html', 'index.html'],
    ['bundles/qs-workbench/public/workbench.css', 'workbench.css'],
    [sharedStyle, 'ui-base.css'],
  ]]],
  ['lab', [labDir, [
    ['bundles/qs-lab/public/index.html', 'index.html'],
    ['bundles/qs-lab/public/lab/lab.css', 'lab/lab.css'],
    [sharedStyle, 'lab/ui-base.css'],
  ]]],
]);

const selected = process.argv.slice(2);
if (selected.length === 0 || selected.some((name) => !surfaces.has(name))) {
  throw new Error('Usage: node tool/stage-assets.mjs workbench|lab [workbench|lab]');
}

const root = new URL('../../../', import.meta.url);
for (const surface of selected) {
  const [output, assets] = surfaces.get(surface);
  for (const [source, relativePath] of assets) {
    const destination = join(output, relativePath);
    await mkdir(dirname(destination), { recursive: true });
    await copyFile(new URL(source, root), destination);
  }
}
