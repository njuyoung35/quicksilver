/**
 * Built-in visual modules register themselves here. The shell never imports
 * them by name; extracting them to plugin packages later means changing this
 * file (and the registry seam), not the shell.
 */
import { registerDockTab } from './registry.js'
import { OverviewTab } from './workbench/dock-overview.jsx'
import { DataTab } from './workbench/dock-data.jsx'
import { ConsoleTab } from './workbench/dock-console.jsx'

registerDockTab({ id: 'overview', title: 'Overview', order: 10, component: OverviewTab })
registerDockTab({ id: 'data', title: 'Data', order: 20, component: DataTab })
registerDockTab({ id: 'console', title: 'Console', order: 90, component: ConsoleTab })
