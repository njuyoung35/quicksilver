import { html } from 'lit'
import { unsafeSVG } from 'lit/directives/unsafe-svg.js'
import {
  PanelLeft,
  PanelRight,
  PanelBottom,
  Save,
  SunMoon,
  Folder,
  FolderOpen,
  FileText,
  FileSearch,
  ChevronRight,
  ChevronLeft,
  ChevronDown,
  Plus,
  Pencil,
  Trash2,
  Move,
  MoreHorizontal,
  Search,
  X,
  Code,
  Command,
  TriangleAlert,
  RefreshCw,
  House,
  ScanSearch,
  ExternalLink,
  Bug,
  Menu,
  FilePlus,
  FolderPlus,
  FolderInput,
  Circle,
  Clock,
  Library,
  CalendarDays,
  Settings,
  Files,
} from 'lucide'

const ICONS = {
  'sidebar-left': PanelLeft,
  'sidebar-right': PanelRight,
  'panel-left': PanelLeft,
  'panel-right': PanelRight,
  'panel-bottom': PanelBottom,
  save: Save,
  theme: SunMoon,
  'sun-moon': SunMoon,
  folder: Folder,
  'folder-open': FolderOpen,
  file: FileText,
  'file-text': FileText,
  'file-search': FileSearch,
  'chevron-right': ChevronRight,
  'chevron-left': ChevronLeft,
  'chevron-down': ChevronDown,
  plus: Plus,
  pencil: Pencil,
  trash: Trash2,
  'trash-2': Trash2,
  move: Move,
  more: MoreHorizontal,
  search: Search,
  close: X,
  x: X,
  code: Code,
  command: Command,
  'alert-triangle': TriangleAlert,
  alert: TriangleAlert,
  refresh: RefreshCw,
  home: House,
  'scan-search': ScanSearch,
  'external-link': ExternalLink,
  bug: Bug,
  menu: Menu,
  'file-plus': FilePlus,
  'folder-plus': FolderPlus,
  'folder-input': FolderInput,
  circle: Circle,
  clock: Clock,
  library: Library,
  calendar: CalendarDays,
  'calendar-days': CalendarDays,
  settings: Settings,
  files: Files,
}

const pascal = (name) => String(name).split('-').map((part) => part.charAt(0).toUpperCase() + part.slice(1)).join('')

function resolveIcon (name) {
  if (!name) return Circle
  return ICONS[name] ?? ICONS[String(name).toLowerCase()] ?? ICONS[pascal(name)] ?? Circle
}

function escapeAttr (value) {
  return String(value).replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;')
}

function markup (name, size, strokeWidth) {
  const nodes = resolveIcon(name)
  const children = nodes.map(([tag, attrs]) => `<${tag} ${Object.entries(attrs ?? {}).map(([key, value]) => `${key}="${escapeAttr(value)}"`).join(' ')}/>`).join('')
  return `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="${strokeWidth}" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${children}</svg>`
}

/** Render a Lucide icon. Names may be kebab-case aliases or Lucide names. */
export function icon (name, { size = 16, className = 'qs-icon', strokeWidth = 2 } = {}) {
  return html`<span class=${className} aria-hidden="true">${unsafeSVG(markup(name, size, strokeWidth))}</span>`
}
