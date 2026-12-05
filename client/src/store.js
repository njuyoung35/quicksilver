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
      space: null,
      workbench: null,
      pages: [],
      folders: [],
      overview: null,
      currentPath: null,
      pageMeta: null,
      text: '',
      savedText: '',
      dirty: false,
      savedAt: null,
      theme: localStorage.getItem('qs-theme') ?? 'dark',
      dockOpen: true,
      layoutOverrides: readLayoutOverrides(),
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
