import './components/buttons.js'
import './components/titlebar.js'
import './components/explorer.js'
import './components/editor.js'
import './components/overlay.js'
import './components/context-menu.js'
import './components/form.js'
import './components/aux.js'
import './components/objects.js'
import './components/panels.js'
import './workbench.js'
import { registerType } from './registry.js'

registerType('titlebar/page-name', 'qs-titlebar-page-name')
registerType('titlebar/space-switcher', 'qs-titlebar-space-switcher')
registerType('explorer/tree', 'qs-explorer')
registerType('view/texteditor', 'qs-texteditor')
registerType('view/overview', 'qs-view-overview')
registerType('view/console', 'qs-view-console')
registerType('statusbar/space', 'qs-statusbar-space')
registerType('statusbar/save-state', 'qs-statusbar-save-state')
registerType('rhs/aux', 'qs-rhs-aux')
registerType('ui/button', 'qs-ui-button')
registerType('ui/icon-button', 'qs-ui-icon-button')
registerType('palette/command', 'qs-command-palette')
registerType('picker/page', 'qs-page-picker')
registerType('form/command', 'qs-command-form')
registerType('objects/inbox', 'qs-objects-inbox')

if ('serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch(() => {
      /* PWA is optional; the app works without a service worker. */
    })
  })
}
