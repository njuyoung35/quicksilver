import './components/buttons.js'
import './components/titlebar.js'
import './components/explorer.js'
import './components/editor.js'
import './components/editor-group.js'
import './components/activity.js'
import './components/search.js'
import './components/calendar.js'
import './components/overlay.js'
import './components/context-menu.js'
import './components/form.js'
import './components/recovery.js'
import './components/devtools.js'
import './components/aux.js'
import './components/objects.js'
import './components/panels.js'
import './workbench.js'

if ('serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch(() => {
      /* PWA is optional; the app works without a service worker. */
    })
  })
}
