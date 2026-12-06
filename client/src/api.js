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
  return { spaces: data.spaces ?? [], default: data.default ?? null }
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
