function detectEnvironment () {
  const nav = typeof navigator === 'undefined' ? {} : navigator
  const standalone = (typeof matchMedia === 'function' && matchMedia('(display-mode: standalone)').matches) || nav.standalone === true
  return {
    pwa: standalone,
    displayMode: standalone ? 'standalone' : 'browser',
    mobile: /Mobi|Android/i.test(nav.userAgent ?? ''),
    platform: nav.userAgentData?.platform ?? nav.platform ?? '',
  }
}

function readClientId () {
  try {
    const existing = localStorage.getItem('qs-client-id')
    if (existing) return existing
    const id = globalThis.crypto?.randomUUID?.() ?? `client-${Date.now()}-${Math.random().toString(36).slice(2)}`
    localStorage.setItem('qs-client-id', id)
    return id
  } catch {
    return 'client-unknown'
  }
}

function readLayoutOverrides () {
  try {
    if (typeof localStorage === 'undefined') return {}
    const parsed = JSON.parse(localStorage.getItem('qs-layout') ?? '{}')
    return parsed && typeof parsed === 'object' ? parsed : {}
  } catch {
    return {}
  }
}

/**
 * QsStore is the single client state container. Lit components subscribe to
 * `change`; commands mutate it through the workbench root.
 */
export class QsStore extends EventTarget {
  constructor () {
    super()
    this.state = {
      spaces: [],
      clientId: readClientId(),
      space: null,
      workbench: null,
      pages: [],
      folders: [],
      tree: [],
      overview: null,
      special: null,
      objects: null,
      currentPath: null,
      pageMeta: null,
      text: '',
      savedText: '',
      dirty: false,
      savedAt: null,
      theme: localStorage.getItem('qs-theme') ?? 'dark',
      activity: 'explorer',
      leftSidebarOpen: true,
      rightSidebarOpen: false,
      panelOpen: true,
      drawerOpen: false,
      rightDrawerOpen: false,
      explorerSelection: null,
      contextMenu: null,
      commandForm: null,
      devtools: null,
      recovery: null,
      layoutOverrides: readLayoutOverrides(),
      environment: detectEnvironment(),
      loading: false,
      error: null,
      logs: [],
    }
    this._logSeq = 0
  }

  get () {
    return this.state
  }

  update (patch) {
    this.state = { ...this.state, ...patch }
    this.dispatchEvent(new Event('change'))
  }

  setText (text) {
    this.update({ text, dirty: text !== this.state.savedText })
  }

  log (message, level = 'info') {
    const at = new Date().toLocaleTimeString('ko-KR', { hour12: false })
    this.update({
      logs: [{ id: ++this._logSeq, at, message, level }, ...this.state.logs].slice(0, 100),
    })
  }
}
