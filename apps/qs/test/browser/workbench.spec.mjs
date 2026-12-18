import { createHash } from 'node:crypto';
import { mkdtemp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { expect, test as base } from '@playwright/test';
import { parseEDNString } from 'edn-data';
import { start } from '../../boot.mjs';
import { workbenchDir } from '../../tool/surfaces.mjs';

const REPO = fileURLToPath(new URL('../../../../', import.meta.url));

const observedPath = 'Library/Observe # 한글.md';
const originalBytes = '\uFEFF# Observation\n\n이전 줄\n\nUnchanged tail.\n';
const notesObservation = '/v1/spaces/notes/file-observation';
const digest = (bytes) => `sha256:${createHash('sha256').update(bytes).digest('hex')}`;

async function startRuntimeServer(observeNotesFiles, revisionNotes) {
  const root = await mkdtemp(join(tmpdir(), 'qs-runtime-e2e-'));
  await mkdir(join(root, 'spaces/notes/Library'), { recursive: true });
  await mkdir(join(root, 'spaces/archive'), { recursive: true });
  await writeFile(join(root, 'spaces/notes/index.md'), '# Notes index\n\nWelcome.\n');
  await writeFile(join(root, 'spaces/notes/hello.md'), '# Notes hello\n\nHello from a page.\n');
  await writeFile(join(root, 'spaces/notes/save.md'), '# Save me\n\ninitial\n');
  await writeFile(join(root, 'spaces/notes/Library/PIM.md'), '# PIM fixture\n\n```edn\n{:pim/pack 2 :pim/types {:pim/capture {:required #{:body}} :pim/task {:required #{:title}}}}\n```\n');
  await writeFile(join(root, 'spaces/archive/old.md'), '# Archive\n\nOld page.\n');
  if (observeNotesFiles) {
    await writeFile(join(root, 'spaces/notes', observedPath), originalBytes);
  }
  await writeFile(join(root, 'spaces.json'), JSON.stringify({
    version: 1,
    spaces: [
      { name: 'notes', path: 'spaces/notes' },
      { name: 'archive', path: 'spaces/archive' },
    ],
  }));

  let handle;
  let lastError;
  for (let attempt = 0; attempt < 5 && !handle; attempt++) {
    const port = 20000 + Math.floor(Math.random() * 20000);
    try {
      handle = await start({
        host: '127.0.0.1',
        port,
        root,
        pluginsDir: join(REPO, 'plugins'),
        profile: 'workbench',
        clientDir: workbenchDir,
        ...(observeNotesFiles ? { fileObservationSpaces: ['notes'] } : {}),
        ...(revisionNotes ? { revisionSpaces: ['notes'] } : {}),
      });
    } catch (error) {
      lastError = error;
      if (!/EADDRINUSE|address already in use/i.test(String(error))) throw error;
    }
  }
  if (!handle) throw lastError ?? new Error('could not start runtime server');
  if (revisionNotes) {
    const init = await fetch(`http://127.0.0.1:${handle.port}/v1/spaces/notes/revisions/init`, {
      method: 'POST', headers: { 'content-type': 'application/edn' }, body: '{:mode :manual}',
    });
    expect(init.status).toBe(200);
    const snapshot = await fetch(`http://127.0.0.1:${handle.port}/v1/spaces/notes/revisions`, {
      method: 'POST', headers: { 'content-type': 'application/edn' },
      body: '{:operation-id "55555555-5555-4555-8555-555555555555" :message "fixture snapshot"}',
    });
    expect(snapshot.status).toBe(200);
  }
  return {
    root,
    url: `http://127.0.0.1:${handle.port}`,
    close: async () => {
      await handle.stop();
      await rm(root, { recursive: true, force: true });
    },
  };
}

function parseEdn (text) {
  return parseEDNString(text, { mapAs: 'object', keywordAs: 'string' });
}

async function seedJournalCapture (runtimeServer) {
  const url = runtimeServer.url;
  const response = await fetch(`${url}/v1/spaces/notes/previews`, {
    method: 'POST', headers: { 'content-type': 'application/edn' },
    body: '{:ops [{:op :record/create :temp-id "c1" :record {:type :pim/capture :fields {:pim/body "A journal capture" :pim/tags #{"role/journal"}}}}]}',
  });
  expect(response.status).toBe(201);
  const preview = parseEdn(await response.text());
  const commit = await fetch(`${url}/v1/spaces/notes/transactions/task-ui-fixture`, {
    method: 'PUT', headers: { 'content-type': 'application/edn' },
    body: `{:preview-id #uuid "${preview['preview-id']}" :preview-digest "${preview.digest}"}`,
  });
  expect(commit.status).toBe(201);
}

const test = base.extend({
  observeNotesFiles: [false, { scope: 'worker' }],
  revisionNotes: [false, { scope: 'worker' }],
  runtimeServer: [async ({ observeNotesFiles, revisionNotes }, use) => {
    const server = await startRuntimeServer(observeNotesFiles, revisionNotes);
    try {
      await use(server);
    } finally {
      await server.close();
    }
  }, { scope: 'worker' }],

  workbench: async ({ page, runtimeServer }, use) => {
    const errors = [];
    const requests = new Set();
    const assets = new Map();
    page.on('request', (request) => requests.add(new URL(request.url()).pathname));
    page.on('response', (response) => assets.set(new URL(response.url()).pathname, response.status()));
    page.on('pageerror', (error) => errors.push(error.message));
    page.on('console', (message) => {
      if (message.type() === 'error') errors.push(message.text());
    });
    const response = await page.goto(runtimeServer.url, { waitUntil: 'networkidle' });
    expect(response?.ok(), 'runtime index loads').toBe(true);
    await page.waitForSelector('.qs-wb');
    await expect(page.locator('[data-wb-kind="page"]').first()).toBeAttached();
    await use({ page, server: runtimeServer, requests, assets });
    expect(errors, 'uncaught runtime errors').toEqual([]);
  },
});

const pilot = test.extend({ observeNotesFiles: [true, { scope: 'worker' }] });
const revisionPilot = test.extend({ revisionNotes: [true, { scope: 'worker' }] });

export { expect, test };

test('loads only the product workbench artifact', async ({ workbench }) => {
  const { page, requests, assets } = workbench;
  expect(assets.get('/js/main.js')).toBe(200);
  expect(assets.get('/workbench.css')).toBe(200);
  expect(assets.get('/ui-base.css')).toBe(200);
  expect([...requests].filter((path) => path.startsWith('/lab/') || path === '/lab.css')).toEqual([]);
  expect(await page.evaluate(() => typeof window.qsRuntimeLab)).toBe('undefined');
  await expect.poll(() => page.locator('#qs-root').evaluate((root) =>
    getComputedStyle(root).getPropertyValue('--qs-color-bg').trim())).toBe('#151c29');
});

test('serves installable PWA metadata and registers the service worker', async ({ workbench }) => {
  const { page, server: runtimeServer } = workbench;
  const manifestResponse = await page.request.get(`${runtimeServer.url}/manifest.webmanifest`);
  expect(manifestResponse.status()).toBe(200);
  const manifest = await manifestResponse.json();
  expect(manifest.start_url).toBe('/');
  expect(manifest.scope).toBe('/');
  expect(manifest.display).toBe('standalone');
  expect(manifest.icons.some((icon) => icon.sizes === '192x192')).toBe(true);
  expect(manifest.icons.some((icon) => icon.sizes === '512x512' && icon.purpose.includes('maskable'))).toBe(true);
  expect((await page.request.get(`${runtimeServer.url}/sw.js`)).status()).toBe(200);
  expect(await page.locator('link[rel="manifest"]').getAttribute('href')).toBe('/manifest.webmanifest');
  expect(await page.locator('meta[name="theme-color"]').first().getAttribute('content')).toBe('#0C101B');
  const registration = await page.evaluate(async () => {
    if (!('serviceWorker' in navigator)) return null;
    const ready = await navigator.serviceWorker.ready;
    return { scope: ready.scope, active: Boolean(ready.active), script: ready.active?.scriptURL ?? null };
  });
  expect(registration).not.toBeNull();
  expect(registration.scope).toBe(`${runtimeServer.url}/`);
  expect(registration.active).toBe(true);
  expect(registration.script).toBe(`${runtimeServer.url}/sw.js`);
});

test('opens the command palette from the titlebar layout controls', async ({ workbench }) => {
  const { page } = workbench;
  const button = page.locator('[data-wb-command="palette/open"]');
  await expect(button).toHaveCount(1);
  await expect(button).toBeVisible();
  await button.click();
  await expect(page.locator('.qs-wb-palette')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.locator('.qs-wb-palette')).toBeHidden();
});

test('renders namespace command rows, runtime keys and the keybinding editor', async ({ workbench }) => {
  const { page } = workbench;
  const paletteButton = page.locator('[data-wb-command="palette/open"]');
  await paletteButton.hover();
  await expect(paletteButton.locator('.qs-wb-tooltip')).toBeVisible();
  await expect(paletteButton.locator('.qs-wb-tooltip-key')).toHaveText('Ctrl+/');
  await paletteButton.click();
  await expect(page.locator('.qs-wb-palette-item').first().locator('.qs-wb-palette-copy')).toContainText('developer: Inspect Quicksilver');
  await expect(page.locator('.qs-wb-palette-footer')).toContainText('Ctrl+Enter');
  await expect(page.locator('.qs-wb-palette-footer')).toContainText('Add keybinding');
  await expect(page.locator('.qs-wb-palette-item', { hasText: 'Command palette' }).locator('.qs-wb-palette-key')).toHaveText('Ctrl+/');
  await page.keyboard.press('Control+Enter');
  await expect(page.locator('[data-wb-keybinding-editor]')).toBeVisible();
  await page.keyboard.press('Control+K');
  await expect(page.locator('.qs-wb-keybinding-capture kbd')).toHaveText('Ctrl+K');
  await expect(page.locator('.qs-wb-keybinding-warning')).toContainText('picker/open');
  await expect(page.locator('.qs-wb-keybinding-actions button', { hasText: 'Save' })).toBeDisabled();
  await page.keyboard.press('Control+Alt+J');
  await page.locator('.qs-wb-keybinding-actions button', { hasText: 'Save' }).click();
  await page.keyboard.press('Control+/');
  await expect(page.locator('.qs-wb-palette-item').first().locator('.qs-wb-palette-key')).toHaveText('Ctrl+Alt+J');
  expect(await page.evaluate(() => localStorage.getItem('qs-runtime-keybindings'))).toContain('Ctrl-Alt-J');
  await page.locator('.qs-wb-palette-action').click();
  await expect(page.locator('[data-wb-keybinding-editor]')).toBeVisible();
  await page.getByRole('button', { name: 'Cancel' }).click();
});

test('derives and completes a managed task from a journal capture', async ({ page, runtimeServer }) => {
  await seedJournalCapture(runtimeServer);
  await page.addInitScript(() => localStorage.setItem('qs-runtime-layout', JSON.stringify({ 'right?': true })));
  const response = await page.goto(runtimeServer.url, { waitUntil: 'networkidle' });
  expect(response?.ok()).toBe(true);
  await page.getByRole('button', { name: 'Tasks and journal' }).click();
  await page.locator('#qs-task-capture').selectOption({ index: 1 });
  await page.locator('#qs-task-title').fill('Review capture');
  await page.getByRole('button', { name: 'Derive task' }).click();
  await expect(page.getByText('Task derived; source capture unchanged.')).toBeVisible();
  await page.locator('#qs-task-record').selectOption({ index: 1 });
  await page.getByRole('button', { name: 'Mark task done' }).click();
  await expect(page.getByText('Task completion confirmed.')).toBeVisible();
  await expect(page.locator('[data-qs-task-status]')).toHaveText('done');
});

test('loads the space, explorer tree and current page', async ({ workbench }) => {
  const { page } = workbench;
  await expect(page.locator('.qs-wb-space-select')).toHaveValue('notes');
  await expect(page.locator('[data-wb-kind="page"][data-wb-path="index.md"]')).toBeVisible();
  await expect(page.locator('.qs-wb-status-path')).toHaveText('index.md');
  await page.locator('[data-wb-kind="page"][data-wb-path="hello.md"]').click();
  await expect(page.locator('.qs-wb-status-path')).toHaveText('hello.md');
  await expect(page.locator('.qs-wb-textarea')).toHaveValue(/# Notes hello/);
  await expect(page.locator('.qs-wb-statusbar')).toContainText('QS');
  await expect(page.locator('.qs-wb-toolbar .qs-wb-icon')).toHaveCount(7);
  await expect(page.locator('.qs-wb-activity .qs-wb-icon')).toHaveCount(3);
});

test('switches spaces through the existing navigation command', async ({ workbench }) => {
  const { page } = workbench;
  await page.locator('.qs-wb-space-select').selectOption('archive');
  await expect(page.locator('.qs-wb-space-select')).toHaveValue('archive');
  await expect(page.locator('[data-wb-kind="page"][data-wb-path="old.md"]')).toBeVisible();
  await expect(page.locator('.qs-wb-status-path')).toHaveText('old.md');
  await expect(page.locator('.qs-wb-textarea')).toHaveValue(/# Archive/);
});

const inspectorToggle = (page) => page.getByRole('button', { name: 'Toggle right sidebar' });
const fileObservation = (page) => page.getByRole('region', { name: 'File observation' });
const openPage = (page, path) => page.locator(`[data-wb-kind="page"][data-wb-path="${path}"]`).click();
const returnFocus = (page) => page.evaluate(() => window.dispatchEvent(new Event('focus')));

test('keeps File observation out of the default Inspector', async ({ workbench }) => {
  const { page, requests } = workbench;
  await inspectorToggle(page).click();
  await expect(page.getByRole('complementary', { name: 'Inspector' })).toBeVisible();
  await expect(fileObservation(page)).toHaveCount(0);
  await expect(page.getByRole('region', { name: 'Revision history' })).toHaveCount(0);
  await returnFocus(page);
  expect([...requests]).not.toContain(notesObservation);
});

pilot.describe('File observation pilot', () => {
  pilot('compares explicit on-disk observations without changing the draft or navigation', async ({ workbench }) => {
    const { page, server, requests } = workbench;
    await openPage(page, observedPath);
    await expect(page.locator('.qs-wb-status-path')).toHaveText(observedPath);
    await inspectorToggle(page).click();
    const observation = fileObservation(page);
    const capture = observation.getByRole('button', { name: 'Capture baseline' });
    await expect(capture).toBeEnabled();
    await returnFocus(page);
    expect([...requests]).not.toContain(notesObservation);

    const baselineRead = page.waitForResponse((response) => new URL(response.url()).pathname === notesObservation);
    await capture.click();
    const response = await baselineRead;
    expect(response.ok()).toBe(true);
    expect(response.headers()['cache-control']).toBe('no-store');
    expect(response.request().method()).toBe('GET');
    const query = new URL(response.url()).searchParams;
    expect(query.get('path')).toBe(observedPath);
    expect(query.get('include')).toBe('preview');
    const baselineDigest = observation.getByText(digest(originalBytes), { exact: true });
    await expect(baselineDigest).toHaveCount(1);

    const editor = page.getByRole('textbox', { name: 'Page editor' });
    const loadedText = await editor.inputValue();
    const draft = `${loadedText}\nEditor-only draft.`;
    await editor.fill(draft);
    const route = page.url();
    const file = join(server.root, 'spaces/notes', observedPath);
    const externalBytes = originalBytes.replace('이전 줄', '새 줄').replaceAll('\n', '\r\n');
    await writeFile(file, externalBytes);

    await observation.getByRole('button', { name: 'Check again' }).click();
    await expect(observation.getByRole('status')).toHaveText('Bytes differ from the baseline.');
    await expect(observation.getByText(digest(externalBytes), { exact: true })).toBeVisible();
    await expect(baselineDigest).toHaveCount(1);
    await expect(observation.getByText('Markdown changed span')).toBeVisible();
    await expect(observation.getByText('Baseline line 3')).toBeVisible();
    await expect(observation.getByText('Latest line 3')).toBeVisible();
    await expect(observation.locator('pre')).toHaveText(['이전 줄', '새 줄']);
    await expect(editor).toHaveValue(draft);
    await expect(page.locator('.qs-wb-status-dirty')).toBeVisible();
    await expect(page).toHaveURL(route);
    expect(await readFile(file, 'utf8')).toBe(externalBytes);
    // Restoring the originally loaded editor text remains clean, independently of the observed bytes.
    await editor.fill(loadedText);
    await expect(page.locator('.qs-wb-status-dirty')).toHaveCount(0);
    await editor.fill(draft);

    await writeFile(file, originalBytes);
    await returnFocus(page);
    await expect(observation.getByRole('status')).toHaveText('The observed bytes match the baseline.');
    await expect(baselineDigest).toHaveCount(2);
    await expect(editor).toHaveValue(draft);
    await expect(page.locator('.qs-wb-status-dirty')).toBeVisible();
  });

  pilot('drops a late observation after leaving and returning to the same path', async ({ workbench }) => {
    const { page } = workbench;
    await inspectorToggle(page).click();
    const observation = fileObservation(page);
    const capture = observation.getByRole('button', { name: 'Capture baseline' });
    const release = Promise.withResolvers();
    const intercepted = Promise.withResolvers();
    await page.route((url) => url.pathname === notesObservation, async (route) => {
      try {
        const response = await route.fetch();
        intercepted.resolve(route.request());
        await release.promise;
        await route.fulfill({ response });
      } catch (error) {
        intercepted.reject(error);
        throw error;
      }
    }, { times: 1 });

    try {
      await capture.click();
      const stale = await intercepted.promise;
      await expect(capture).toBeDisabled();
      await openPage(page, 'hello.md');
      await expect(page.locator('.qs-wb-status-path')).toHaveText('hello.md');
      await openPage(page, 'index.md');
      await expect(page.locator('.qs-wb-status-path')).toHaveText('index.md');
      await expect(capture).toBeEnabled();

      const delivered = page.waitForResponse((response) => response.request() === stale);
      release.resolve();
      const response = await delivered;
      expect(response.ok()).toBe(true);
      await response.finished();
      // Allow the browser response callback and Workbench's animation-frame render to run.
      await page.evaluate(() => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve))));
      await expect(capture).toBeEnabled();
      await expect(observation.getByText('Baseline', { exact: true })).toHaveCount(0);

      await capture.click();
      await expect(observation.getByText('Baseline', { exact: true })).toBeVisible();
      await page.locator('.qs-wb-space-select').selectOption('archive');
      await expect(page.locator('.qs-wb-status-path')).toHaveText('old.md');
      await expect(fileObservation(page)).toHaveCount(0);
    } finally {
      release.resolve();
    }
  });

  pilot('compares binary digests and reports an unavailable file without a verdict', async ({ page, runtimeServer }) => {
    const file = join(runtimeServer.root, 'spaces/notes/observation.bin');
    const initial = Buffer.from([0, 255, 1]);
    const changed = Buffer.from([0, 254, 1]);
    await writeFile(file, initial);
    await page.goto(`${runtimeServer.url}/s/notes/observation.bin`, { waitUntil: 'networkidle' });
    await expect(page.locator('.qs-wb-status-path')).toHaveText('observation.bin');
    await inspectorToggle(page).click();
    const observation = fileObservation(page);
    await observation.getByRole('button', { name: 'Capture baseline' }).click();
    await expect(observation.getByText('Binary format; no Markdown text preview.')).toBeVisible();
    await expect(observation.getByText(digest(initial), { exact: true })).toBeVisible();

    await writeFile(file, changed);
    await observation.getByRole('button', { name: 'Check again' }).click();
    await expect(observation.getByRole('status')).toContainText('A Markdown comparison needs a text preview');
    await expect(observation.getByText(digest(changed), { exact: true })).toBeVisible();
    await expect(observation.locator('pre')).toHaveCount(0);

    await rm(file);
    await observation.getByRole('button', { name: 'Check again' }).click();
    await expect(observation.getByRole('status')).toContainText('HTTP 404, :not-found');
    await expect(observation.getByRole('status')).toContainText('No comparison was made.');
    await expect(observation.getByText(digest(changed), { exact: true })).toHaveCount(0);
  });
});

revisionPilot.describe('Revision history pilot', () => {
  revisionPilot('exposes revision commands and loads history from the palette', async ({ workbench }) => {
    const { page, server } = workbench;
    await openPage(page, 'hello.md');
    const catalog = parseEdn(await (await page.request.get(`${server.url}/api/workbench?space=notes`)).text());
    const ids = catalog.commands.map((command) => command.id);
    expect(ids).toContain('revision/load-history');
    expect(ids).toContain('revision/show-working-diff');
    expect(ids).toContain('revision/enable-manual');
    expect(ids).toContain('revision/enable-managed');
    expect(ids).toContain('revision/snapshot');

    await page.locator('[data-wb-command="palette/open"]').click();
    await page.locator('.qs-wb-palette-input').fill('load page history');
    const item = page.locator('.qs-wb-palette-item', { hasText: 'Load page history' });
    await expect(item).toBeVisible();
    const historyResponse = page.waitForResponse((response) => {
      const url = new URL(response.url());
      return url.pathname === '/v1/spaces/notes/revisions' && url.searchParams.get('path') === 'hello.md';
    });
    await item.click();
    expect((await historyResponse).ok()).toBe(true);
    const section = page.getByRole('region', { name: 'Revision history' });
    await expect(section).toBeVisible();
    await expect(section.getByText('fixture snapshot')).toBeVisible();
  });

  revisionPilot('loads page history and shows the working diff', async ({ workbench }) => {
    const { page, server } = workbench;
    await openPage(page, 'hello.md');
    await inspectorToggle(page).click();
    const section = page.getByRole('region', { name: 'Revision history' });
    await expect(section).toBeVisible();
    const historyResponse = page.waitForResponse((response) => {
      const url = new URL(response.url());
      return url.pathname === '/v1/spaces/notes/revisions' && url.searchParams.get('path') === 'hello.md';
    });
    await section.getByRole('button', { name: 'Load history' }).click();
    expect((await historyResponse).ok()).toBe(true);
    await expect(section.getByText('fixture snapshot')).toBeVisible();
    await expect(section.getByText(/Head [0-9a-f]{10}/)).toBeVisible();

    await writeFile(join(server.root, 'spaces/notes/hello.md'), '# Notes hello\n\nExternal change.\n');
    await section.getByRole('button', { name: 'Refresh' }).click();
    await expect(section.getByText(/uncommitted 1/)).toBeVisible();
    const diffResponse = page.waitForResponse((response) => {
      const url = new URL(response.url());
      return url.pathname === '/v1/spaces/notes/revisions/diff'
        && url.searchParams.get('from') === 'HEAD'
        && url.searchParams.get('to') === 'WORKING';
    });
    await section.getByRole('button', { name: 'Show working diff' }).click();
    expect((await diffResponse).ok()).toBe(true);
    await expect(section.locator('.qs-wb-revision-diff')).toContainText('+External change.');
  });
});

test('edits and saves a page through editor/save', async ({ workbench }) => {
  const { page, server } = workbench;
  await page.locator('[data-wb-kind="page"][data-wb-path="save.md"]').click();
  await expect(page.locator('.qs-wb-status-path')).toHaveText('save.md');
  await page.locator('.qs-wb-textarea').fill('# Save me\n\nchanged by e2e\n');
  await expect(page.locator('.qs-wb-status-dirty')).toBeVisible();
  await page.keyboard.press('Control+s');
  await expect(page.locator('.qs-wb-statusbar')).toContainText('saved');
  await expect.poll(() => readFile(join(server.root, 'spaces/notes/save.md'), 'utf8'))
    .toContain('changed by e2e');
});

test('palette toggles the panel and the layout survives reload', async ({ workbench }) => {
  const { page } = workbench;
  await expect(page.locator('.qs-wb-panel')).toHaveCount(1);
  await page.keyboard.press('Control+/');
  await expect(page.locator('.qs-wb-palette')).toBeVisible();
  await page.locator('.qs-wb-palette-input').fill('panel');
  await page.keyboard.press('Enter');
  await expect(page.locator('.qs-wb-panel')).toHaveCount(0);
  await page.reload({ waitUntil: 'networkidle' });
  await expect(page.locator('.qs-wb-space-select')).toHaveValue('notes');
  await expect(page.locator('.qs-wb-panel')).toHaveCount(0);
});

test('history and reload restore the open page', async ({ workbench }) => {
  const { page } = workbench;
  await page.locator('[data-wb-kind="page"][data-wb-path="hello.md"]').click();
  await expect(page).toHaveURL(/\/s\/notes\/hello\.md$/);
  await page.reload({ waitUntil: 'networkidle' });
  await expect(page.locator('.qs-wb-space-select')).toHaveValue('notes');
  await expect(page.locator('.qs-wb-status-path')).toHaveText('hello.md');
  await expect(page.locator('.qs-wb-textarea')).toHaveValue(/# Notes hello/);
});

test('cancelling the dirty guard keeps the current page', async ({ workbench }) => {
  const { page } = workbench;
  await page.locator('[data-wb-kind="page"][data-wb-path="save.md"]').click();
  await expect(page.locator('.qs-wb-status-path')).toHaveText('save.md');
  await page.locator('.qs-wb-textarea').fill('# Save me\n\nunsaved\n');
  page.once('dialog', (dialog) => dialog.dismiss());
  await page.locator('[data-wb-kind="page"][data-wb-path="index.md"]').click();
  await expect(page.locator('.qs-wb-status-path')).toHaveText('save.md');
  await expect(page.locator('.qs-wb-status-dirty')).toBeVisible();
});

test('resizer changes and persists the explorer width', async ({ workbench }) => {
  const { page } = workbench;
  const width = () => page.locator('.qs-wb-ilhs').evaluate((element) => element.getBoundingClientRect().width);
  const before = await width();
  const box = await page.locator('[data-wb-resizer="ilhs"]').boundingBox();
  await page.mouse.move(box.x + 2, box.y + 40);
  await page.mouse.down();
  await page.mouse.move(box.x + 80, box.y + 40, { steps: 5 });
  await page.mouse.up();
  await expect.poll(width).toBeGreaterThan(before + 40);
  await page.reload({ waitUntil: 'networkidle' });
  await expect(page.locator('.qs-wb-space-select')).toHaveValue('notes');
  await expect.poll(width).toBeGreaterThan(before + 40);
});

test.describe('mobile', () => {
  test.use({ viewport: { width: 390, height: 844 } });

  const swipe = async (page, fromX, toX, y = 420) => {
    await page.mouse.move(fromX, y);
    await page.mouse.down();
    await page.mouse.move(toX, y, { steps: 8 });
    await page.mouse.up();
  };

  test('QS top-bar toggle opens the restructured drawer', async ({ workbench }) => {
    const { page } = workbench;
    await expect(page.locator('.qs-wb.is-mobile')).toHaveCount(1);
    await expect(page.locator('.qs-wb-titlebar .qs-wb-space-select')).toHaveCount(0);
    await expect(page.locator('.qs-wb-float-nav [data-wb-nav]')).toHaveCount(4);
    const drawer = page.locator('[data-wb-drawer="left"]');
    await expect(drawer).not.toHaveClass(/is-open/);
    await page.locator('[data-wb-top-nav]').click();
    await expect(drawer).toHaveClass(/is-open/);
    await expect(page.locator('.qs-wb-float-nav')).toHaveCount(0);
    await expect(page.locator('[data-wb-kind="page"]').first()).toBeVisible();
    await expect(page.locator('[data-wb-drawer="left"] .qs-wb-activity')).toHaveCount(0);
    await expect(page.locator('[data-wb-pane-tab]')).toHaveCount(3);
    await page.locator('[data-wb-drawer="left"] .qs-wb-drawer-close').click();
    await expect(drawer).not.toHaveClass(/is-open/);
    await expect(page.locator('.qs-wb-float-nav')).toHaveCount(1);
  });

  test('drawer footer switches space and opens separate Space/App settings', async ({ workbench }) => {
    const { page } = workbench;
    await page.locator('[data-wb-top-nav]').click();
    await page.locator('[data-wb-space-trigger]').click();
    await expect(page.locator('[data-wb-space-picker]')).toBeVisible();
    await expect(page.locator('[data-wb-space-picker] .qs-wb-space-option')).toContainText(['notes', 'archive']);
    await page.locator('[data-wb-space-picker] .qs-wb-space-option', { hasText: 'archive' }).click();
    await expect(page.locator('[data-wb-drawer="left"]')).not.toHaveClass(/is-open/);
    await expect(page.locator('.qs-wb-mobile-crumb')).toContainText('archive');
    await page.locator('[data-wb-top-nav]').click();
    await page.locator('[data-wb-space-trigger]').click();
    await page.locator('[data-wb-space-picker] .qs-wb-space-option', { hasText: 'notes' }).click();
    await expect.poll(() => page.url()).toContain('/s/notes/index.md');
    await page.locator('[data-wb-top-nav]').click();
    await page.locator('[data-wb-settings]').click();
    await expect(page.locator('[data-wb-settings-panel="space"]')).toBeVisible();
    await page.locator('[data-wb-settings-tab="app"]').click();
    await expect(page.locator('[data-wb-settings-panel="app"]')).toBeVisible();
    await expect(page.locator('[data-wb-settings-tab="app"]')).toHaveAttribute('aria-selected', 'true');
    await page.locator('[data-wb-match-mode="substring"]').click();
    await expect(page.locator('[data-wb-match-mode="substring"]')).toHaveClass(/is-active/);
    expect(await page.evaluate(() => localStorage.getItem('qs-runtime-palette-match'))).toContain(':substring');
    await page.locator('.qs-wb-sheet-close').click();
    await expect(page.locator('.qs-wb-sheet-layer')).toHaveCount(0);
  });

  test('floating command/create/more actions and editing state', async ({ workbench }) => {
    const { page } = workbench;
    await page.locator('[data-wb-nav="create"]').click();
    await expect(page.locator('.qs-wb-sheet-header h2')).toHaveText('Create');
    await page.locator('.qs-wb-sheet-close').click();
    await page.locator('[data-wb-nav="command"]').click();
    await expect(page.locator('.qs-wb-palette')).toBeVisible();
    await page.keyboard.press('Escape');
    await page.locator('[data-wb-nav="more"]').click();
    await expect(page.locator('.qs-wb-sheet-header h2')).toHaveText('More');
    await page.locator('.qs-wb-sheet-close').click();
    await page.locator('.qs-wb-textarea').click();
    await expect(page.locator('.qs-wb-float-nav')).toHaveCount(0);
    await expect(page.locator('.qs-wb-editor-bar')).toBeVisible();
    await page.getByRole('button', { name: 'Done' }).click();
    await expect(page.locator('.qs-wb-float-nav')).toHaveCount(1);
  });

  test('objects slot and page-level overflow open their sheets', async ({ workbench }) => {
    const { page } = workbench;
    await page.locator('[data-wb-nav="objects"]').click();
    await expect(page.locator('[data-wb-objects-inbox]')).toBeVisible();
    await page.locator('.qs-wb-sheet-close').click();
    await page.locator('[data-wb-page-menu]').click();
    await expect(page.locator('.qs-wb-sheet-header h2')).toHaveText('Page actions');
    await expect(page.locator('.qs-wb-sheet-action', { hasText: 'Rename' })).toBeVisible();
    await page.locator('.qs-wb-sheet-close').click();
  });

  test.describe('touch input', () => {
    test.use({ viewport: { width: 390, height: 844 }, hasTouch: true, isMobile: true });

    test('real touch edge swipe opens and closes the left drawer', async ({ workbench }) => {
      const { page } = workbench;
      const client = await page.context().newCDPSession(page);
      const touch = async (type, x, y) => client.send('Input.dispatchTouchEvent', {
        type,
        touchPoints: type === 'touchEnd' ? [] : [{ x, y, id: 1, radiusX: 2, radiusY: 2, force: 1 }],
      });
      const swipe = async (x1, y1, x2, y2) => {
        await touch('touchStart', x1, y1);
        for (let i = 1; i <= 8; i += 1) await touch('touchMove', x1 + ((x2 - x1) * i) / 8, y1 + ((y2 - y1) * i) / 8);
        await touch('touchEnd', x2, y2);
        await page.waitForTimeout(250);
      };
      const drawer = page.locator('[data-wb-drawer="left"]');
      await swipe(100, 420, 300, 420);
      await expect(drawer).not.toHaveClass(/is-open/);
      await swipe(5, 420, 210, 420);
      await expect(drawer).toHaveClass(/is-open/);
      await swipe(250, 420, 60, 420);
      await expect(drawer).not.toHaveClass(/is-open/);
    });
  });

  test('edge swipes open and close left and right drawers', async ({ workbench }) => {
    const { page } = workbench;
    await swipe(page, 100, 260);
    await expect(page.locator('[data-wb-drawer="left"]')).not.toHaveClass(/is-open/);
    await swipe(page, 5, 260);
    await expect(page.locator('[data-wb-drawer="left"]')).toHaveClass(/is-open/);
    await swipe(page, 250, 40);
    await expect(page.locator('[data-wb-drawer="left"]')).not.toHaveClass(/is-open/);
    await swipe(page, 385, 120);
    await expect(page.locator('[data-wb-drawer="right"]')).toHaveClass(/is-open/);
    await expect(page.locator('[data-wb-drawer="right"]')).toContainText('Inspector');
    await page.locator('[data-wb-drawer="right"] .qs-wb-drawer-close').click();
    await expect(page.locator('[data-wb-drawer="right"]')).not.toHaveClass(/is-open/);
  });
});
