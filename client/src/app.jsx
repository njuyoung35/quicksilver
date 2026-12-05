import React, { useCallback, useEffect, useRef, useState } from 'react'
import MarkdownIt from 'markdown-it'
import * as api from './api.js'
import { nowTime, pageUrl, parseRoute } from './util.js'
import { TopBar } from './workbench/topbar.jsx'
import { Sidebar } from './workbench/sidebar.jsx'
import { EditorPane } from './workbench/editor.jsx'
import { Dock } from './workbench/dock.jsx'
import { Palette } from './workbench/palette.jsx'

const markdown = new MarkdownIt({ html: false, linkify: true, breaks: false })

function initialTheme () {
  const stored = localStorage.getItem('qs-theme')
  if (stored === 'light' || stored === 'dark') return stored
  return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
}

/**
 * Workbench shell: regions, routing, page load/save, and the dock.
 * Visual modules (dock tabs, later editor views) contribute through the
 * registry imported by `builtins.js`, not through direct imports here.
 */
export function App () {
  const [spaces, setSpaces] = useState([])
  const [space, setSpace] = useState(null)
  const [pages, setPages] = useState([])
  const [currentPath, setCurrentPath] = useState(null)
  const [pageMeta, setPageMeta] = useState(null)
  const [text, setText] = useState('')
  const [savedText, setSavedText] = useState('')
  const [theme, setTheme] = useState(initialTheme)
  const [dockOpen, setDockOpen] = useState(true)
  const [dockTab, setDockTab] = useState('overview')
  const [preview, setPreview] = useState(false)
  const [palette, setPalette] = useState(null)
  const [logs, setLogs] = useState([])
  const [overview, setOverview] = useState(null)
  const [savedAt, setSavedAt] = useState(null)
  const [error, setError] = useState(null)
  const [loading, setLoading] = useState(false)

  const openSeq = useRef(0)
  const spaceRef = useRef(null)
  const logId = useRef(0)
  const dirty = text !== savedText

  const log = useCallback((message, level = 'info') => {
    setLogs((previous) => [{ id: ++logId.current, at: nowTime(), message, level }, ...previous].slice(0, 100))
  }, [])

  useEffect(() => {
    document.documentElement.dataset.theme = theme
    localStorage.setItem('qs-theme', theme)
  }, [theme])

  const loadPage = useCallback(
    async (spaceName, path, options = {}) => {
      if (!spaceName || !path) return
      const seq = ++openSeq.current
      setCurrentPath(path)
      setSavedAt(null)
      setLoading(true)
      try {
        const data = await api.getPage(spaceName, path)
        if (seq !== openSeq.current) return
        setText(data.body ?? '')
        setSavedText(data.body ?? '')
        setPageMeta({ frontmatter: data.frontmatter ?? {}, path: data.path })
        if (options.push) window.history.pushState({}, '', pageUrl(spaceName, path))
        log(`opened ${spaceName}/${path}`)
      } catch (error) {
        if (seq !== openSeq.current) return
        setError(error.message)
        log(`failed to open ${path}: ${error.message}`, 'error')
      } finally {
        if (seq === openSeq.current) setLoading(false)
      }
    },
    [log],
  )

  const loadSpace = useCallback(
    async (name, options = {}) => {
      spaceRef.current = name
      setSpace(name)
      setError(null)
      setLoading(true)
      try {
        const [pageList, stats] = await Promise.all([api.listPages(name), api.getOverview(name)])
        setPages(pageList)
        setOverview(stats)
        const target = options.path ?? (pageList.includes('index.md') ? 'index.md' : pageList[0])
        if (target) {
          await loadPage(name, target, { push: options.push ?? false })
        } else {
          setCurrentPath(null)
          setText('')
          setSavedText('')
          setPageMeta(null)
        }
      } catch (error) {
        setError(error.message)
        log(`failed to load space ${name}: ${error.message}`, 'error')
      } finally {
        setLoading(false)
      }
    },
    [loadPage, log],
  )

  const openPage = useCallback(
    (path, options) => {
      if (!path) return
      void loadPage(spaceRef.current, path, { push: true, ...options })
    },
    [loadPage],
  )

  const save = useCallback(async () => {
    if (!dirty || !currentPath || !spaceRef.current) return
    try {
      await api.savePage(spaceRef.current, currentPath, text)
      setSavedText(text)
      setSavedAt(new Date().toISOString())
      log(`saved ${spaceRef.current}/${currentPath}`)
      void api.getOverview(spaceRef.current).then(setOverview).catch(() => {})
    } catch (error) {
      setError(error.message)
      log(`save failed: ${error.message}`, 'error')
    }
  }, [dirty, currentPath, text, log])

  // Initial bootstrap: spaces, route, default page.
  useEffect(() => {
    let cancelled = false
    void (async () => {
      try {
        const list = await api.listSpaces()
        if (cancelled) return
        setSpaces(list)
        const route = parseRoute(window.location.pathname)
        const requested = route?.space && list.some((entry) => entry.name === route.space) ? route.space : null
        const fallback = list.find((entry) => entry.name === 'docs')?.name ?? list[0]?.name
        const name = requested ?? fallback
        if (!name) return
        await loadSpace(name, { path: route?.path || undefined })
      } catch (error) {
        setError(error.message)
        log(error.message, 'error')
      }
    })()
    return () => {
      cancelled = true
    }
  }, [loadSpace, log])

  // Browser back/forward.
  useEffect(() => {
    const onPopState = () => {
      const route = parseRoute(window.location.pathname)
      if (!route) return
      if (route.space !== spaceRef.current) void loadSpace(route.space, { path: route.path || undefined })
      else if (route.path) openPage(route.path, { push: false })
    }
    window.addEventListener('popstate', onPopState)
    return () => window.removeEventListener('popstate', onPopState)
  }, [loadSpace, openPage])

  // Keyboard: Ctrl/Cmd+K page picker, Ctrl/Cmd+/ commands, Ctrl/Cmd+S save.
  useEffect(() => {
    const onKeyDown = (event) => {
      if (!(event.metaKey || event.ctrlKey)) return
      const key = event.key.toLowerCase()
      if (key === 'k') {
        event.preventDefault()
        setPalette({ mode: 'page' })
      } else if (key === '/') {
        event.preventDefault()
        setPalette({ mode: 'command' })
      } else if (key === 's') {
        event.preventDefault()
        void save()
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [save])

  useEffect(() => {
    const onBeforeUnload = (event) => {
      if (!dirty) return
      event.preventDefault()
      event.returnValue = ''
    }
    window.addEventListener('beforeunload', onBeforeUnload)
    return () => window.removeEventListener('beforeunload', onBeforeUnload)
  }, [dirty])

  const previewHtml = preview ? markdown.render(text) : ''

  const commands = [
    { id: 'save', title: 'Save page', hint: 'Ctrl+S', run: save },
    { id: 'pages', title: 'Open page…', hint: 'Ctrl+K', run: () => setPalette({ mode: 'page' }) },
    { id: 'dock', title: dockOpen ? 'Hide dock' : 'Show dock', run: () => setDockOpen((value) => !value) },
    { id: 'preview', title: preview ? 'Hide preview' : 'Show preview', run: () => setPreview((value) => !value) },
    {
      id: 'theme',
      title: theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme',
      run: () => setTheme((value) => (value === 'dark' ? 'light' : 'dark')),
    },
    {
      id: 'home',
      title: 'Go to space index',
      run: () => openPage(pages.includes('index.md') ? 'index.md' : pages[0]),
    },
    { id: 'reload', title: 'Reload pages', run: () => void loadSpace(spaceRef.current) },
  ]

  const confirmDiscard = () => !dirty || window.confirm('저장하지 않은 변경이 있습니다. 버릴까요?')
  const requestOpen = (path) => {
    if (path === currentPath) return
    if (confirmDiscard()) openPage(path)
  }
  const requestSpace = (name) => {
    if (name === space) return
    if (confirmDiscard()) void loadSpace(name, { push: true })
  }

  return (
    <div className="flex h-screen flex-col overflow-hidden bg-base-100 text-base-content">
      <TopBar
        spaces={spaces}
        space={space}
        onSelectSpace={requestSpace}
        pagePath={currentPath}
        dirty={dirty}
        onSave={save}
        onOpenPages={() => setPalette({ mode: 'page' })}
        onOpenCommands={() => setPalette({ mode: 'command' })}
        onHome={() => openPage(pages.includes('index.md') ? 'index.md' : pages[0])}
        onRefresh={() => void loadSpace(spaceRef.current)}
        dockOpen={dockOpen}
        onToggleDock={() => setDockOpen((value) => !value)}
        theme={theme}
        onToggleTheme={() => setTheme((value) => (value === 'dark' ? 'light' : 'dark'))}
      />

      {error && (
        <div className="flex items-center gap-2 border-b border-error/40 bg-error/10 px-3 py-1.5 text-xs text-error">
          <span className="truncate">{error}</span>
          <button type="button" className="ml-auto underline" onClick={() => setError(null)}>
            dismiss
          </button>
        </div>
      )}

      <div className="flex min-h-0 flex-1">
        <Sidebar pages={pages} currentPath={currentPath} onOpen={requestOpen} space={space} />
        <main className="flex min-w-0 flex-1 flex-col">
          <div className="flex h-9 shrink-0 items-center gap-3 border-b border-base-300 px-3 text-xs text-base-content/50">
            <span className="truncate font-mono">{currentPath ?? '—'}</span>
            {dirty && <span className="text-warning">unsaved</span>}
            <div className="ml-auto flex items-center gap-2">
              <button type="button" className="btn btn-ghost btn-xs" onClick={() => setPreview((value) => !value)}>
                {preview ? 'Edit' : 'Preview'}
              </button>
              <button type="button" className="btn btn-primary btn-xs" onClick={save} disabled={!dirty}>
                Save
              </button>
            </div>
          </div>
          <div className="relative min-h-0 flex-1">
            {loading && <div className="absolute inset-0 z-10 bg-base-100/50" />}
            {preview ? (
              <div className="h-full overflow-auto">
                <article className="md-preview" dangerouslySetInnerHTML={{ __html: previewHtml }} />
              </div>
            ) : (
              <EditorPane value={text} onChange={setText} onSave={save} theme={theme} />
            )}
          </div>
        </main>
      </div>

      <Dock
        open={dockOpen}
        tab={dockTab}
        onTab={setDockTab}
        onClose={() => setDockOpen(false)}
        context={{ space, pagePath: currentPath, pageMeta, savedAt, dirty, text, overview, logs }}
      />

      <footer className="flex h-7 shrink-0 items-center gap-3 border-t border-base-300 px-3 text-[11px] text-base-content/40">
        <span className="font-semibold text-base-content/60">quicksilver</span>
        <span>{space ?? '—'}</span>
        <span>{pages.length} pages</span>
        <span className="ml-auto font-mono">{dirty ? 'unsaved' : savedAt ? `saved ${new Date(savedAt).toLocaleTimeString('ko-KR', { hour12: false })}` : ''}</span>
      </footer>

      {palette && (
        <Palette
          mode={palette.mode}
          commands={commands}
          pages={pages}
          onClose={() => setPalette(null)}
          onOpenPage={(path) => openPage(path)}
        />
      )}
    </div>
  )
}
