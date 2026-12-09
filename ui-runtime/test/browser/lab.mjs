import { expect, test as base } from '@playwright/test';
import { parseEDNString } from 'edn-data';
import { startStaticServer } from '../../tool/serve.mjs';

export function decode(edn) {
  expect(typeof edn).toBe('string');
  return parseEDNString(edn, { keywordAs: 'string', mapAs: 'object' });
}

export const test = base.extend({
  labServer: [async ({}, use) => {
    const server = await startStaticServer();
    try {
      await use(server.url);
    } finally {
      await server.close();
    }
  }, { scope: 'worker' }],

  lab: async ({ page, labServer }, use) => {
    const errors = [];
    const assets = new Map();
    page.on('response', (response) => assets.set(new URL(response.url()).pathname, response.status()));
    page.on('pageerror', (error) => errors.push(error.message));
    await page.addInitScript(() => window.addEventListener('error', (event) => {
      if (event.error) window.qsLabBootError = String(event.error);
    }));
    const response = await page.goto(`${labServer}/?surface=lab`);
    expect(response?.ok(), 'the static lab index loads').toBe(true);
    await page.waitForFunction(() => typeof window.qsRuntimeLab?.inspect === 'function' || window.qsLabBootError);
    expect(await page.evaluate(() => window.qsLabBootError ?? null), 'lab startup').toBeNull();
    expect(assets.get('/lab/js/main.js'), 'separate lab JS').toBe(200);
    expect(assets.get('/lab/ui-base.css'), 'shared base CSS in the lab tree').toBe(200);
    expect(assets.get('/lab/lab.css'), 'lab-only CSS').toBe(200);
    expect([...assets.keys()].filter((path) => path === '/js/main.js' || path.startsWith('/api/')),
      'standalone lab does not load the workbench or need API routes').toEqual([]);

    const call = async (method, ...args) => decode(await page.evaluate(
      ({ method, args }) => window.qsRuntimeLab[method](...args),
      { method, args },
    ));

    await use({
      page,
      call,
      inspect: (id) => call('inspect', `:${id}`),
      configure: (id, props) => call('configure', `:${id}`, props),
      dispose: (id) => call('dispose', `:${id}`),
      stats: () => call('stats'),
    });
    expect(errors, 'uncaught page errors').toEqual([]);
  },
});

export { expect };

export const ids = Object.freeze({
  explorer: 'widget/explorer-disclosure',
  controlled: 'widget/lab-controlled-disclosure',
});

export const instanceSelector = (id) => `[data-qs-instance="${id}"]`;

export function partSelector(id, part) {
  const instance = instanceSelector(id);
  // Limit the part to this logical instance even when another disclosure is nested inside it.
  return `${instance} [data-part="${part}"]:not(${instance} [data-qs-instance] *)`;
}

export const instance = (page, id) => page.locator(instanceSelector(id));
export const trigger = (page, id) => page.locator(partSelector(id, 'trigger'));
export const content = (page, id) => page.locator(partSelector(id, 'content'));
export const spec = (id, open, parent) =>
  `{:id :${id} :type :zag/collapsible :props {:defaultOpen ${open}}${parent ? ` :parent :${parent}` : ''}}`;
export const setOpen = (lab, id, open) => lab.call('dispatch', `[:op/disclosure-set :${id} {:value ${open}}]`);

export async function expectDisclosure(lab, id, open, visible = open) {
  await expect.poll(() => lab.inspect(id), { message: `EDN projection for :${id}` }).toMatchObject({
    id,
    type: 'zag/collapsible',
    status: 'running',
    observed: { 'disclosure/open': open, 'presentation/visible': visible },
  });
  await expect(trigger(lab.page, id)).toHaveAttribute('aria-expanded', String(visible));
  await expect(content(lab.page, id)).toHaveJSProperty('hidden', !visible);
}

export async function flushBrowserFrames(page) {
  await page.evaluate(() => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))));
}
