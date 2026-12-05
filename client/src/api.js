import { parseEDNString } from 'edn-data'

async function request (url, options) {
  const response = await fetch(url, options)
  if (!response.ok) {
    let detail = ''
    try {
      detail = (await response.json()).error ?? ''
    } catch {
      /* non-JSON error body */
    }
    throw new Error(`${response.status} ${response.statusText}${detail ? ` — ${detail}` : ''}`)
  }
  return response
}

export async function listSpaces () {
  const data = await (await request('/api/spaces')).json()
  return data.spaces ?? []
}

export async function listPages (space) {
  const data = await (await request(`/api/spaces/${encodeURIComponent(space)}/pages`)).json()
  return data.pages ?? []
}

export async function getPage (space, path) {
  const query = new URLSearchParams({ path })
  return (await request(`/api/spaces/${encodeURIComponent(space)}/page?${query}`)).json()
}

export async function savePage (space, path, text) {
  const query = new URLSearchParams({ path })
  return (await request(`/api/spaces/${encodeURIComponent(space)}/page?${query}`, {
    method: 'PUT',
    headers: { 'content-type': 'text/plain; charset=utf-8' },
    body: text,
  })).json()
}

export async function getTree (space) {
  return (await request(`/api/spaces/${encodeURIComponent(space)}/tree`)).json()
}

export async function getOverview (space) {
  return (await request(`/api/spaces/${encodeURIComponent(space)}/overview`)).json()
}

/**
 * Fetches the assembled workbench as EDN and parses it into plain JS data.
 * Keywords become strings (`:view/overview` -> "view/overview") by design.
 */
export async function getWorkbench (space) {
  const response = await fetch(`/api/workbench?space=${encodeURIComponent(space)}`)
  if (!response.ok) throw new Error(`${response.status} ${response.statusText}`)
  const text = await response.text()
  return parseEDNString(text, { mapAs: 'object', keywordAs: 'string' })
}

/** Executes a server-registered command and returns its effects. */
export async function executeCommand (id, args = {}, context = {}, options = {}) {
  const response = await request('/api/commands', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ id, args, context, requestId: options.requestId }),
    signal: options.signal,
  })
  return response.json()
}

/** Asks the server to cancel an in-flight command request. */
export async function cancelCommand (requestId) {
  const response = await request('/api/commands/cancel', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ requestId }),
  })
  return response.json()
}
