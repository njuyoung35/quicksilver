/**
 * Server smoke: boots the real qs server on an ephemeral port and checks the
 * workbench payload, command effects/history and PWA routes.
 */
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises'
import { createHash, randomUUID } from 'node:crypto'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { parseEDNString } from 'edn-data'
import { start } from '../../bundles/qs-server/boot.mjs'

const REPO = fileURLToPath(new URL('../../', import.meta.url))
const root = await mkdtemp(join(tmpdir(), 'qs-smoke-'))
const spacesFile = join(root, 'spaces.edn')
// Exercise manifest resolution/default selection without loading deployment paths.
await mkdir(join(root, 'spaces/docs'), { recursive: true })
await mkdir(join(root, 'spaces/monospace'), { recursive: true })
await writeFile(join(root, 'spaces/docs/index.md'), '# Synthetic Docs\n')
await writeFile(join(root, 'spaces/docs/adr.md'), '# Synthetic ADR\n\n**Rendered by the browser host**\n')
await writeFile(join(root, 'server.edn'), '{:config {:explorer {:show-empty-folders false}}}')
await writeFile(join(root, 'spaces/docs/space.edn'), '{:config {:explorer {:show-empty-folders true}}}')
await writeFile(spacesFile, `{:version 1 :default "monospace"
 :spaces [{:name "docs" :path "spaces/docs" :kind "docs"}
          {:name "monospace" :path "spaces/monospace"}]}`)
// v1 loopback authorization is the contract under test, not the operator's token.
delete process.env.QS_API_TOKEN
let handle
for (let attempt = 0; attempt < 5 && !handle; attempt += 1) {
  const port = 20000 + Math.floor(Math.random() * 20000)
  try {
    handle = await start({
      host: '127.0.0.1',
      port,
      root,
      pluginsDir: join(REPO, 'plugins'),
      registryFile: join(REPO, 'registry/index.json'),
      spacesFile,
      profile: 'workbench',
      clientDir: join(REPO, 'bundles/qs-workbench/public'),
    })
  } catch (error) {
    if (!/EADDRINUSE|address already in use/i.test(String(error))) throw error
  }
}
if (!handle) throw new Error('could not bind a smoke-test port')
const base = `http://127.0.0.1:${handle.port}`
const checks = []
const check = (label, passed) => checks.push([label, passed])
const objectsPatch = (result) =>
  (result?.effects ?? []).find((effect) => effect.effect === 'store/patch' && effect.value?.objects)?.value?.objects
const pagePatch = (result) =>
  (result?.effects ?? []).find((effect) => effect.effect === 'store/patch' && effect.value?.currentPath)?.value

const post = async (id, args = {}, context = {}) => {
  const response = await fetch(`${base}/api/commands`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ id, args, context }),
  })
  return response.json()
}

try {
  const workbenchResponse = await fetch(`${base}/api/workbench?space=docs`)
  const workbench = parseEDNString(await workbenchResponse.text(), { mapAs: 'object', keywordAs: 'string' })
  check('workbench is EDN', workbenchResponse.headers.get('content-type')?.startsWith('application/edn'))
  check('no diagnostics', Array.isArray(workbench.diagnostics) && workbench.diagnostics.length === 0)
  const commandIds = (workbench.commands ?? []).map((command) => command.id)
  check('command catalog', commandIds.includes('palette/open') && commandIds.includes('editor/save') && commandIds.includes('view:toggle-left-sidebar') && commandIds.includes('developer:toggle-devtools') && commandIds.includes('developer:open-browser-devtools'))
  check('palette shortcut', (workbench.commands ?? []).find((command) => command.id === 'palette/open')?.key === 'Ctrl-/')
  check('input prefix module', (workbench['input-prefixes'] ?? []).some((prefix) => prefix.prefix === '/' && prefix.mode === 'namespace'))
  check('command namespaces payload', (workbench['command-namespaces'] ?? []).some((entry) => entry.name === 'file' && entry.count >= 5))
  const saveCommand = (workbench.commands ?? []).find((command) => command.id === 'editor/save')
  check('argument descriptors normalized', saveCommand?.args?.space?.type === 'string' && saveCommand.args.space.required === true)
  check('object command catalog', ['objects/open-inbox', 'objects/capture', 'objects/refresh', 'objects/open-model', 'objects/open-config'].every((id) => commandIds.includes(id)))
  check('object inbox view', Boolean(workbench.views?.['objects-inbox']) && (workbench.containers?.overlay?.items ?? []).some((item) => item.id === 'objects-inbox'))
  check('object titlebar button', (workbench.containers?.titlebar?.toolbar ?? []).some((item) => item.id === 'objects-time-button'))
  check('page picker module', commandIds.includes('picker/open') && Boolean(workbench.views?.['page-picker']))
  const newFileCommand = (workbench.commands ?? []).find((command) => command.id === 'file:new-file')
  check('file command arguments/form', Boolean(newFileCommand?.form) && Boolean(newFileCommand?.args?.name))
  check('command form module', Boolean(workbench.views?.['command-form']))
  check('container toolbar slot', workbench.containers?.titlebar?.slots?.toolbar?.position === 'end')
  check('toolbar order preserved by startup snapshot', JSON.stringify(workbench.containers?.titlebar?.toolbar?.map(item => item.id)) ===
    JSON.stringify(['command-palette-button', 'toggle-left-button', 'toggle-right-button', 'toggle-panel-button', 'objects-time-button', 'save-button', 'theme-button']))
  check('layered config and provenance preserved', workbench.config?.explorer?.['show-empty-folders'] === true &&
    workbench.provenance?.config?.['explorer/show-empty-folders'] === 'space')
  const toggle = await post('view:toggle-left-sidebar')
  check('view toggle command', toggle.ok === true && (toggle.effects ?? []).some((effect) => effect.effect === 'view/toggle' && effect.target === 'left'))
  const inspect = await post('developer:toggle-devtools')
  check('developer inspect command', inspect.ok === true && (inspect.effects ?? []).some((effect) => effect.effect === 'developer/toggle-devtools'))
  const browserInspect = await post('developer:open-browser-devtools')
  check('browser devtools attempt command', browserInspect.ok === true && (browserInspect.effects ?? []).some((effect) => effect.effect === 'developer/open-browser-devtools'))

  const catalog = await (await fetch(`${base}/api/spaces`)).json()
  check('default space', catalog.default === 'monospace')

  const mobile = workbench.devices?.mobile
  check('mobile device layout', mobile?.drawer?.containers?.includes('ilhs') === true && mobile?.drawer?.['right-containers']?.includes('rhs') === true && mobile?.drawer?.width === '92%' && mobile?.drawer?.['edge-width'] === 32 && mobile?.drawer?.navigation === 'footer' && mobile?.['hide-containers']?.includes('bhs') === true)

  const replace = await post('navigation/switch-space', { space: 'docs' }, { push: false })
  const replaceEffects = (replace.effects ?? []).map((effect) => effect.effect)
  check('switch without push replaces history', replaceEffects.includes('history/replace'))
  check('switch loads index', replace.effects?.find((effect) => effect.effect === 'store/patch')?.value?.currentPath === 'index.md')

  const push = await post('navigation/switch-space', { space: 'docs' }, { push: true })
  check('switch with push pushes history', (push.effects ?? []).some((effect) => effect.effect === 'history/push'))

  const empty = await post('navigation/switch-space', { space: 'notes' }, { push: true })
  check('empty space canonical URL', (empty.effects ?? []).some((effect) => effect.effect === 'history/push' && effect.url === '/s/notes'))

  const open = await post('navigation/open-page', { path: 'adr.md' }, { space: 'docs', push: false })
  check('page open without push replaces history', (open.effects ?? []).some((effect) => effect.effect === 'history/replace'))

  const noop = await post('editor/save', {}, { space: 'docs', path: '', text: '' })
  check('save without page is a no-op', noop.ok === true && noop.noop === true)
  check('save no-op closes overlay', (noop.effects ?? []).some((effect) => effect.effect === 'overlay/close'))

  check('when clauses compiled to AST', workbench.views?.explorer?.menus?.[0]?.when?.op === 'eq' || workbench.views?.explorer?.menus?.[0]?.when?.op === 'or')
  check('explorer view declares menus and bindings',
    (workbench.views?.explorer?.menus?.length ?? 0) === 3 && (workbench.views?.explorer?.keybindings?.length ?? 0) >= 5)

  const editDraft = await post('file:new-file', { space: 'notes', parent: '' }, { space: 'notes' })
  check('file command requires name', editDraft.ok === false && String(editDraft.error).includes('required'))
  const created = await post('file:new-file', { space: 'notes', parent: '', name: 'smoke-page' }, { space: 'notes' })
  check('new page creates and opens', created.ok === true && created.effects?.some((effect) => effect.effect === 'store/patch' && effect.value?.currentPath === 'smoke-page.md'))
  const renamed = await post('file:rename', { space: 'notes', path: 'smoke-page.md', name: 'renamed' }, { space: 'notes', path: 'smoke-page.md' })
  check('rename updates current path', renamed.ok === true && renamed.effects?.some((effect) => effect.effect === 'store/patch' && effect.value?.currentPath === 'renamed.md'))
  const folder = await post('file:new-folder', { space: 'notes', parent: '', name: 'box' }, { space: 'notes' })
  check('new folder created', folder.ok === true)
  const moved = await post('file:move', { space: 'notes', path: 'renamed.md', targetDir: 'box' }, { space: 'notes', path: 'renamed.md' })
  check('page move updates current path', moved.ok === true && moved.effects?.some((effect) => effect.effect === 'store/patch' && effect.value?.currentPath === 'box/renamed.md'))
  const removed = await post('file:delete', { space: 'notes', path: 'box/renamed.md', confirm: true }, { space: 'notes', path: 'box/renamed.md' })
  check('delete current page clears it', removed.ok === true && removed.effects?.some((effect) => effect.effect === 'store/patch' && effect.value?.currentPath === null))
  const deep = await post('file:new-folder', { space: 'notes', parent: '', name: 'deep' }, { space: 'notes' })
  const note = await post('file:new-file', { space: 'notes', parent: 'deep', name: 'note' }, { space: 'notes' })
  check('page can be created inside folder', note.ok === true && note.effects?.some((effect) => effect.value?.currentPath === 'deep/note.md'))
  const folderRenamed = await post('file:rename', { space: 'notes', path: 'deep', name: 'archive' }, { space: 'notes', path: 'deep/note.md' })
  check('folder rename moves current page path', folderRenamed.ok === true && folderRenamed.effects?.some((effect) => effect.value?.currentPath === 'archive/note.md'))
  const folderDeleted = await post('file:delete', { space: 'notes', path: 'archive', confirm: true }, { space: 'notes', path: 'archive/note.md' })
  check('folder delete clears current page', folderDeleted.ok === true && folderDeleted.effects?.some((effect) => effect.value?.currentPath === null))

  const objectInbox = await post('objects/open-inbox', { space: 'notes' }, { client: 'smoke', zone: 'UTC' })
  const objectInboxValue = objectsPatch(objectInbox)
  check('object inbox opens', objectInbox.ok === true &&
    (objectInbox.effects ?? []).some((effect) => effect.effect === 'overlay/open' && effect.view === 'objects-inbox') &&
    Array.isArray(objectInboxValue?.entries) &&
    objectInboxValue.taxa?.some((taxon) => taxon.handle === '@capture'))
  const objectCapture = await post('objects/capture', {
    space: 'notes',
    text: 'hello @capture #note',
    'recorded-at': '2026-12-06T01:30:00.000Z',
    'refers-to': '2020-01',
  }, { client: 'smoke-client', zone: 'Asia/Seoul' })
  const objectCaptureValue = objectsPatch(objectCapture)
  const capturedEntry = objectCaptureValue?.entries?.[0]
  check('object capture appends entry', objectCapture.ok === true && objectCaptureValue?.entries?.length === 1 &&
    capturedEntry?.text === 'hello @capture #note')
  check('object capture keeps time and provenance', capturedEntry?.['recorded-at'] === '2026-12-06T01:30:00.000Z' &&
    capturedEntry?.['refers-to'] === '2020-01' &&
    capturedEntry?.['recorded-by'] === 'smoke-client' &&
    capturedEntry?.['recorded-zone'] === 'Asia/Seoul')
  check('object mentions resolve', (capturedEntry?.mentions ?? []).some((mention) => mention.kind === 'mention' && mention.status === 'resolved') &&
    (capturedEntry?.mentions ?? []).some((mention) => mention.kind === 'tag' && mention.status === 'resolved'))
  check('object backlinks populated', Object.keys(objectCaptureValue?.backlinks ?? {}).length >= 2)
  const pageWrite = await post('editor/save', {
    space: 'notes',
    path: 'mention-page.md',
    text: 'page mentions @capture and #note',
  }, { space: 'notes', path: 'mention-page.md' })
  const objectRefresh = await post('objects/refresh', { space: 'notes' }, { client: 'smoke', zone: 'UTC' })
  const objectRefreshValue = objectsPatch(objectRefresh)
  const mentionPage = objectRefreshValue?.pages?.find((page) => page.path === 'mention-page.md')
  check('object page mention indexed', pageWrite.ok === true && Boolean(mentionPage) &&
    (mentionPage?.mentions ?? []).some((mention) => mention.kind === 'tag' && mention.status === 'resolved'))
  check('object page backlinks linked', (objectRefreshValue?.backlinks ?? {})[`${objectRefreshValue?.['space-id']}/taxon:capture`]?.length >= 2)


  const notesTree = await (await fetch(`${base}/api/spaces/notes/tree`)).json()
  check('special space paths', notesTree.special?.['object-model'] === 'Library/Objects.md' && notesTree.special?.config === 'config.md')
  const openModel = await post('objects/open-model', { space: 'notes' }, { space: 'notes' })
  const modelPatch = pagePatch(openModel)
  check('object model page opens', openModel.ok === true && modelPatch?.currentPath === 'Library/Objects.md' &&
    String(modelPatch?.text ?? '').includes('space-model'))
  const modelTree = (openModel.effects ?? []).find((effect) => effect.effect === 'store/patch' && effect.value?.pages)?.value
  check('object model visible in explorer tree', modelTree?.pages?.includes('Library/Objects.md') === true && modelTree?.folders?.includes('Library') === true)
  const openConfig = await post('objects/open-config', { space: 'notes' }, { space: 'notes' })
  const configPatch = pagePatch(openConfig)
  check('space config page opens', openConfig.ok === true && configPatch?.currentPath === 'config.md')
  const configTree = (openConfig.effects ?? []).find((effect) => effect.effect === 'store/patch' && effect.value?.pages)?.value
  check('space config visible in explorer tree', configTree?.pages?.includes('config.md') === true)

  check('trash stays hidden', !(notesTree.folders ?? []).some((path) => path.startsWith('.trash')))

  // v1 API: seed a small active vocabulary in the temp notes space.
  await mkdir(join(root, 'spaces/notes/Library'), { recursive: true })
  const vocabularyFixture = [
    '---', 'qs/doc: pim', '---', '',
    '```edn',
    '{:pim/pack 2',
    ' :pim/types {:pim/capture {:required #{:body}}}',
    ' :pim/fields {:body {:value :value/text}}',
    ' :pim/relations {}}',
    '```', '',
  ].join('\n')
  await writeFile(join(root, 'spaces/notes/Library/PIM.md'), vocabularyFixture)
  const api = async (method, path, body, headers = {}) => {
    const response = await fetch(`${base}${path}`, {
      method,
      headers: { 'content-type': 'application/edn', ...headers },
      body,
    })
    const text = await response.text()
    return { response, text }
  }
  const spacesApi = await api('GET', '/v1/spaces')
  check('v1 space list', spacesApi.response.status === 200 && spacesApi.response.headers.get('content-type')?.startsWith('application/edn') &&
    spacesApi.text.includes(':name "notes"'))
  const spaceApi = await api('GET', '/v1/spaces/notes')
  check('v1 space info', spaceApi.response.status === 200 && spaceApi.text.includes(':space/name "notes"') && spaceApi.text.includes(':api/version 1'))
  const vocabularyApi = await api('GET', '/v1/spaces/notes/vocabulary')
  check('v1 vocabulary', vocabularyApi.response.status === 200 && vocabularyApi.text.includes(':pim/pack 2'))
  const modelApi = await api('GET', '/v1/spaces/notes/model')
  check('v1 model read', modelApi.response.status === 200 && modelApi.text.includes(':model-path "Library/Objects.md"'))
  const pagesApi = await api('GET', '/v1/spaces/notes/pages')
  check('v1 pages list', pagesApi.response.status === 200 && pagesApi.text.includes('Library/PIM.md'))
  const pageApi = await api('GET', '/v1/spaces/notes/pages/Library/PIM.md')
  check('v1 page read', pageApi.response.status === 200 && pageApi.text.includes('qs/doc: pim'))
  const cleanUrl = await fetch(`${base}/notes`)
  const cleanHtml = await cleanUrl.text()
  check('clean space URL', cleanUrl.status === 200 && cleanHtml.includes('data-qs-runtime'))
  const manifestResponse = await fetch(`${base}/manifest.webmanifest`)
  const manifest = await manifestResponse.json()
  check('PWA manifest', manifestResponse.status === 200 &&
    manifestResponse.headers.get('content-type')?.startsWith('application/manifest+json') &&
    manifest.start_url === '/' && manifest.scope === '/' && manifest.display === 'standalone' &&
    manifest.icons?.some((icon) => icon.sizes === '192x192') &&
    manifest.icons?.some((icon) => icon.sizes === '512x512' && icon.purpose.includes('maskable')))
  const workerResponse = await fetch(`${base}/sw.js`)
  const worker = await workerResponse.text()
  check('PWA service worker', workerResponse.status === 200 &&
    workerResponse.headers.get('service-worker-allowed') === '/' &&
    worker.includes("'/js/main.js'") && worker.includes('qs-workbench-'))
  const icons = await Promise.all(['pwa-icon-192x192.png', 'pwa-icon-512x512.png', 'pwa-maskable-512x512.png', 'favicon.ico', 'apple-touch-icon-180x180.png'].map(async (name) => {
    const response = await fetch(`${base}/assets/pwa/${name}`)
    return response.status === 200 && response.headers.get('content-type')?.startsWith('image/')
  }))
  check('PWA icons', icons.every(Boolean))
  check('PWA shell links', cleanHtml.includes('rel="manifest"') &&
    cleanHtml.includes('/manifest.webmanifest') && cleanHtml.includes('theme-color') &&
    cleanHtml.includes('/assets/pwa/favicon.ico'))
  const rendered = await fetch(`${base}/spaces/docs/adr.md`)
  check('browser host renders Markdown', rendered.status === 200 && (await rendered.text()).includes('<strong>Rendered by the browser host</strong>'))
  const missingSpaceApi = await api('GET', '/v1/spaces/not-a-space')
  check('v1 unknown space', missingSpaceApi.response.status === 404 && missingSpaceApi.text.includes(':not-found'))
  const previewApi = await api('POST', '/v1/spaces/notes/previews',
    '{:vocabulary {:id :quicksilver/pim :version 2} :base [] :ops [{:op :record/create :temp-id "t1" :record {:type :pim/capture :fields {:pim/body "api smoke"}}}]}')
  // console.error("PREVIEW", previewApi.response.status, previewApi.text)
  const preview = parseEDNString(previewApi.text, { mapAs: 'object', keywordAs: 'string' })
  check('v1 preview', previewApi.response.status === 201 && Boolean(preview['preview-id']) && Boolean(preview.digest) && preview.items?.[0]?.status === 'new')
  const operationId = randomUUID()
  const commitApi = await api('PUT', `/v1/spaces/notes/transactions/${operationId}`,
    `{:preview-id #uuid "${preview['preview-id']}" :preview-digest "${preview.digest}"}`)
  const receipt = parseEDNString(commitApi.text, { mapAs: 'object', keywordAs: 'string' })
  check('v1 commit receipt', commitApi.response.status === 201 && receipt.status === 'committed' && receipt.seq === 1)
  const recordRef = receipt.items?.[0]?.ref
  const recordApi = await api('GET', `/v1/spaces/notes/records/${recordRef?.[1]}`)
  check('v1 record read', recordApi.response.status === 200 && recordApi.text.includes('api smoke'))
  const oldRevision = receipt.items?.[0]?.revision
  const patchPreviewApi = await api('POST', '/v1/spaces/notes/previews',
    `{:vocabulary {:id :quicksilver/pim :version 2} :base [{:ref ${JSON.stringify(recordRef)} :revision ${JSON.stringify(oldRevision)}}] :ops [{:op :record/patch :ref ${JSON.stringify(recordRef)} :set-fields {:pim/body "api smoke v2"}}]}`)
  const patchPreview = parseEDNString(patchPreviewApi.text, { mapAs: 'object', keywordAs: 'string' })
  check('v1 patch preview', patchPreviewApi.response.status === 201 && patchPreview.items?.[0]?.status === 'changed')
  const patchCommitApi = await api('PUT', `/v1/spaces/notes/transactions/${randomUUID()}`,
    `{:preview-id #uuid "${patchPreview['preview-id']}" :preview-digest "${patchPreview.digest}"}`)
  const patchReceipt = parseEDNString(patchCommitApi.text, { mapAs: 'object', keywordAs: 'string' })
  check('v1 patch commit', patchCommitApi.response.status === 201 && patchReceipt.seq === 2)
  const oldRead = await api('GET', `/v1/spaces/notes/records/${recordRef?.[1]}?at-seq=1`)
  check('v1 record at-seq', oldRead.response.status === 200 && oldRead.text.includes('api smoke') && !oldRead.text.includes('api smoke v2'))
  const newRead = await api('GET', `/v1/spaces/notes/records/${recordRef?.[1]}`)
  check('v1 record current after patch', newRead.response.status === 200 && newRead.text.includes('api smoke v2'))
  const oldChanges = await api('GET', '/v1/spaces/notes/changes?through=1')
  check('v1 changes through', oldChanges.response.status === 200 && oldChanges.text.includes(':through 1') && !oldChanges.text.includes(':seq 2'))

  const queryApi = await api('POST', '/v1/spaces/notes/query', '{:where {:types #{:pim/capture}} :limit 10}')
  check('v1 query', queryApi.response.status === 200 && queryApi.text.includes(':snapshot-seq 2') && queryApi.text.includes('api smoke v2'))
  const bytes = Buffer.from('blob smoke')
  const digest = `sha256:${createHash('sha256').update(bytes).digest('hex')}`
  const blobApi = await api('PUT', `/v1/spaces/notes/blobs/${digest}`, bytes, { 'content-type': 'application/octet-stream' })
  check('v1 blob digest', blobApi.response.status === 201 && blobApi.text.includes(digest))
  const badBlob = await api('PUT', `/v1/spaces/notes/blobs/sha256:${'0'.repeat(64)}`, bytes, { 'content-type': 'application/octet-stream' })
  check('v1 blob mismatch', badBlob.response.status === 422 && badBlob.text.includes(':digest-mismatch'))
  const changesApi = await api('GET', '/v1/spaces/notes/changes')
  check('v1 changes feed', changesApi.response.status === 200 && changesApi.text.includes(':through 2'))

  // The manifest's monospace name here refers only to a synthetic space under root.
  const earlyLibrary = join(root, 'spaces/monospace/Library')
  await mkdir(earlyLibrary, { recursive: true })
  await writeFile(join(earlyLibrary, 'PIM.md'), vocabularyFixture)
  const earlyBase = '/v1/spaces/monospace'
  const beforeModel = await api('POST', `${earlyBase}/previews`,
    '{:ops [{:op :record/create :temp-id "early" :record {:type :pim/capture :fields {:pim/body "before model"}}}]}')
  const earlyPreview = parseEDNString(beforeModel.text, { mapAs: 'object', keywordAs: 'string' })
  const earlyCommit = await api('PUT', `${earlyBase}/transactions/${randomUUID()}`,
    `{:preview-id #uuid "${earlyPreview['preview-id']}" :preview-digest "${earlyPreview.digest}"}`)
  const earlyRef = parseEDNString(earlyCommit.text, { mapAs: 'object', keywordAs: 'string' }).items?.[0]?.ref
  const seeded = await post('objects/open-model', { space: 'monospace' })
  check('model seeded after first v1 record inherits committed ID', earlyCommit.response.status === 201 &&
    seeded.ok === true && pagePatch(seeded)?.text?.includes(`:space/id ${JSON.stringify(earlyRef?.[0])}`))

  const changedModel = '# Synthetic conflicting model\n\n```edn\n{:space/id "fixture-conflict"}\n```\n'
  await writeFile(join(earlyLibrary, 'Objects.md'), changedModel)
  const spaceAfterModel = parseEDNString((await api('GET', earlyBase)).text, { mapAs: 'object', keywordAs: 'string' })
  const earlyRead = await api('GET', `${earlyBase}/records/${earlyRef?.[1]}`)
  check('model conflict is diagnosed without changing committed ID or record',
    spaceAfterModel['space/id'] === earlyRef?.[0] &&
    spaceAfterModel['space/identity-conflict']?.['model-id'] === 'fixture-conflict' &&
    earlyRead.response.status === 200 && earlyRead.text.includes('before model'))

  const unknown = await post('does/not-exist')
  check('unknown command fails', unknown.ok === false)

} catch (error) {
  checks.push([`server smoke threw: ${error.message}`, false])
} finally {
  await handle.stop()
  await rm(root, { recursive: true, force: true })
}

let failed = false
for (const [label, passed] of checks) {
  if (!passed) failed = true
  console.log(`${passed ? '  ok  ' : '  ✗   '}${label}`)
}
if (failed) {
  console.error('\nserver smoke failed')
  process.exit(1)
}
console.log(`\nserver smoke passed (${checks.length} checks)`)
