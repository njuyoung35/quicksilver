import {
  content, decode, expect, expectDisclosure, flushBrowserFrames, ids, instance, instanceSelector,
  partSelector, setOpen, spec, test, trigger,
} from './lab.mjs';

const { explorer, controlled } = ids;

// UI runtime report §32: semantic actions work without UI input; the same Zag machine
// reconciles the EDN projection and the rendered disclosure.
test('inspects the seeded Zag disclosure and accepts alias and canonical EDN actions', async ({ lab }) => {
  await expect(lab.page.locator('#qs-root[data-qs-runtime]')).toBeVisible();
  await expect(lab.page.locator('html[data-qs-ui-mode="declarative"]')).toHaveCount(1);
  await expect(lab.page.locator('.qs-lab-footer [data-qs-ui-mode="declarative"]')).toHaveText('ui-runtime');
  await expectDisclosure(lab, explorer, true);
  await expect(content(lab.page, explorer)).toBeVisible();

  await lab.call('dispatch', `[:disclosure/close :${explorer}]`);
  await expectDisclosure(lab, explorer, false);
  await expect(content(lab.page, explorer)).toBeHidden();

  await setOpen(lab, explorer, true);
  await expectDisclosure(lab, explorer, true);
  await setOpen(lab, explorer, false);
  await expectDisclosure(lab, explorer, false);
});

// Report §33: pointer interaction is provided by the connected Zag handler.
test('mouse click toggles the intended disclosure only', async ({ lab }) => {
  await expectDisclosure(lab, explorer, true);
  await expectDisclosure(lab, controlled, false);
  await trigger(lab.page, explorer).click();
  await expectDisclosure(lab, explorer, false);
  await trigger(lab.page, explorer).click();
  await expectDisclosure(lab, explorer, true);
  await expectDisclosure(lab, controlled, false);
});

test('keyboard Tab reaches the trigger and Space and Enter activate it without losing focus', async ({ lab }) => {
  const { page } = lab;
  const button = trigger(page, explorer);
  await expectDisclosure(lab, explorer, true);
  await expect(button).toHaveRole('button');
  // The lab also has theme and command controls, so do not couple to their tab order.
  for (let tabs = 0; tabs < 24 && !await button.evaluate((element) => element.matches(':focus')); tabs++) {
    await page.keyboard.press('Tab');
  }
  await expect(button).toBeFocused();
  await page.keyboard.press('Space');
  await expectDisclosure(lab, explorer, false);
  await expect(button).toBeFocused();
  await page.keyboard.press('Enter');
  await expectDisclosure(lab, explorer, true);
  await expect(button).toBeFocused();
});

test('updates supported dynamic props on the existing generation', async ({ lab }) => {
  const id = 'demo/properties';
  await lab.call('create', spec(id, false));
  await expectDisclosure(lab, id, false);
  const { generation } = await lab.inspect(id);
  const button = trigger(lab.page, id);

  await lab.configure(id, '{:disabled true :dir "rtl"}');
  await expect(button).toBeDisabled();
  await expect(button).toHaveAttribute('dir', 'rtl');
  await button.click({ force: true });
  await flushBrowserFrames(lab.page);
  await expectDisclosure(lab, id, false);

  await lab.configure(id, '{:disabled false :dir "ltr"}');
  await expect(button).toBeEnabled();
  await expect(button).toHaveAttribute('dir', 'ltr');
  await button.click();
  await expectDisclosure(lab, id, true);
  expect((await lab.inspect(id)).generation).toBe(generation);
});

test('controlled desired state and the observed machine converge on dispatch and click', async ({ lab }) => {
  const assertAuthority = async (value) => {
    await expectDisclosure(lab, controlled, value);
    await expect.poll(() => lab.inspect(controlled)).toMatchObject({
      desired: { 'disclosure/open': value },
      observed: { 'disclosure/open': value },
    });
  };

  await assertAuthority(false);
  await setOpen(lab, controlled, true);
  await assertAuthority(true);
  await trigger(lab.page, controlled).click();
  await assertAuthority(false);
});

test('nested disclosures keep unique ARIA targets and independent state', async ({ lab }) => {
  const nested = 'demo/nested';
  const { page } = lab;
  await lab.call('create', spec(nested, true, explorer));
  await expectDisclosure(lab, explorer, true);
  await expectDisclosure(lab, nested, true);
  await expect(content(page, explorer).locator(instanceSelector(nested))).toHaveCount(1);

  const parentContentId = await content(page, explorer).getAttribute('id');
  const nestedContentId = await content(page, nested).getAttribute('id');
  expect(parentContentId).toBeTruthy();
  expect(nestedContentId).toBeTruthy();
  expect(nestedContentId).not.toBe(parentContentId);
  await expect(trigger(page, explorer)).toHaveAttribute('aria-controls', parentContentId);
  await expect(trigger(page, nested)).toHaveAttribute('aria-controls', nestedContentId);

  await trigger(page, nested).click();
  await expectDisclosure(lab, nested, false);
  await expectDisclosure(lab, explorer, true);
  await trigger(page, nested).click();
  await expectDisclosure(lab, nested, true);
  await trigger(page, explorer).click();
  await expectDisclosure(lab, explorer, false);
  await expect(trigger(page, nested)).toBeHidden();
  await trigger(page, explorer).click();
  await expectDisclosure(lab, explorer, true);
  await expectDisclosure(lab, nested, true);
});

test('disposal and same-turn remount reject work from the old generation', async ({ lab }) => {
  const id = 'demo/remount';
  const { page } = lab;
  const createSpec = spec(id, true);
  await lab.call('create', createSpec);
  await expectDisclosure(lab, id, true);
  const { generation } = await lab.inspect(id);
  const oldButton = await trigger(page, id).elementHandle();

  try {
    const { queued, disposed, afterDispose, created } = await page.evaluate(({ id, createSpec }) => {
      const runtime = window.qsRuntimeLab;
      // Enqueue a close on the old machine and replace it before yielding the JS turn.
      const queued = runtime.dispatch(`[:op/disclosure-set :${id} {:value false}]`);
      const disposed = runtime.dispose(`:${id}`);
      const afterDispose = runtime.inspect(`:${id}`);
      const created = runtime.create(createSpec);
      return { queued, disposed, afterDispose, created };
    }, { id, createSpec });
    expect(decode(queued)).toMatchObject({ status: 'dispatched', target: id });
    expect(decode(disposed)).toMatchObject({ status: 'disposed', id });
    expect(decode(afterDispose)).toBeNull();
    expect(decode(created)).toMatchObject({ status: 'created', id });
    await expect.poll(async () => (await lab.inspect(id))?.generation).toBeGreaterThan(generation);
    await expect.poll(() => oldButton.evaluate((element) => element.isConnected)).toBe(false);

    // Exercise a separately retained DOM reference after Replicant unmounted the old subtree.
    await oldButton.evaluate((element) => element.click());
    await flushBrowserFrames(page);
    await expectDisclosure(lab, id, true);
    await expect.poll(() => lab.stats()).toMatchObject({
      'retiring-machines': 0, 'pending-render?': false, diagnostics: [],
    });
  } finally {
    await oldButton.dispose();
  }
});

// Chromium's DevTools API counts the registrations actually installed on DOM targets,
// without instrumenting or changing Replicant or Zag in the browser under test.
async function eventTypes(session, expression) {
  const { result: { objectId } } = await session.send('Runtime.evaluate', { expression });
  expect(objectId, `DevTools reference for ${expression}`).toBeTruthy();
  try {
    const { listeners } = await session.send('DOMDebugger.getEventListeners', { objectId });
    return listeners.map(({ type, useCapture }) => `${type}:${useCapture}`).sort();
  } finally {
    await session.send('Runtime.releaseObject', { objectId });
  }
}

async function liveCounts(lab) {
  const { 'live-machines': live, 'retiring-machines': retiring, instances } = await lab.stats();
  return { live, retiring, instances };
}

test('rerender does not duplicate listeners and repeated unmount returns to the live baseline', async ({ lab }) => {
  const id = 'demo/lifecycle';
  const { page } = lab;
  await expectDisclosure(lab, explorer, true);
  await flushBrowserFrames(page);
  const baseline = await liveCounts(lab);
  expect(baseline.retiring).toBe(0);
  const session = await page.context().newCDPSession(page);
  const buttonExpression = `document.querySelector(${JSON.stringify(partSelector(id, 'trigger'))})`;

  try {
    const globals = await Promise.all(['window', 'document'].map((target) => eventTypes(session, target)));
    for (let cycle = 0; cycle < 4; cycle++) {
      await lab.call('create', spec(id, true));
      await expectDisclosure(lab, id, true);
      await expect.poll(() => liveCounts(lab)).toEqual({
        ...baseline, live: baseline.live + 1, instances: baseline.instances + 1,
      });
      const initialHandlers = await eventTypes(session, buttonExpression);
      expect(initialHandlers.filter((registration) => registration.startsWith('click:'))).toHaveLength(1);

      for (let i = 0; i < 3; i++) {
        const open = i % 2 !== 0;
        await setOpen(lab, id, open);
        await expectDisclosure(lab, id, open);
      }
      expect(await eventTypes(session, buttonExpression)).toEqual(initialHandlers);
      await trigger(page, id).click();
      await expectDisclosure(lab, id, true);

      await lab.dispose(id);
      await expect(instance(page, id)).toHaveCount(0);
      expect(await lab.inspect(id)).toBeNull();
      await expect.poll(() => liveCounts(lab)).toEqual(baseline);
    }
    await flushBrowserFrames(page);
    expect(await Promise.all(['window', 'document'].map((target) => eventTypes(session, target)))).toEqual(globals);
  } finally {
    await session.detach();
  }
});

test('theme controls change token values inside the lab without styling the outer document', async ({ lab }) => {
  const { page } = lab;
  const root = page.locator('#qs-root[data-qs-runtime]');
  const color = (locator) => locator.evaluate((element) =>
    getComputedStyle(element).getPropertyValue('--qs-color-bg').trim());
  const lightTheme = root.locator('[data-qs-theme="light"]');
  const darkTheme = root.locator('[data-qs-theme="dark"]');
  const labPart = trigger(page, explorer);

  await lightTheme.click();
  await expect.poll(() => color(labPart)).not.toBe('');
  const light = await color(labPart);
  await darkTheme.click();
  await expect.poll(() => color(labPart)).not.toBe(light);
  expect(await color(labPart)).not.toBe('');
  expect(await color(page.locator('html'))).toBe('');
  expect(await color(page.locator('body'))).toBe('');
  await lightTheme.click();
  await expect.poll(() => color(labPart)).toBe(light);
});
