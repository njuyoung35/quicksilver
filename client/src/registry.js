/**
 * Client-side contribution registry.
 *
 * The shell owns layout and state; dock tabs and views are contributed here.
 * This is the seam where built-in visual modules (and later plugin-provided
 * client halves) register themselves without the shell importing them by name.
 */
const dockTabs = []
const views = new Map()

export function registerDockTab (tab) {
  dockTabs.push(tab)
}

export function dockTabsList () {
  return [...dockTabs].sort((a, b) => (a.order ?? 100) - (b.order ?? 100))
}

export function registerView (id, component) {
  views.set(id, component)
}

export function getView (id) {
  return views.get(id) ?? null
}
