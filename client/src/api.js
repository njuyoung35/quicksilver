/** Thin fetch wrappers around the qs server API. */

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
  const data = await (await request(`/api/spaces/${encodeURIComponent(space)}/page?${query}`)).json()
  return data
}

export async function savePage (space, path, text) {
  const query = new URLSearchParams({ path })
  const data = await (await request(`/api/spaces/${encodeURIComponent(space)}/page?${query}`, {
    method: 'PUT',
    headers: { 'content-type': 'text/plain; charset=utf-8' },
    body: text,
  })).json()
  return data
}

export async function getOverview (space) {
  return (await request(`/api/spaces/${encodeURIComponent(space)}/overview`)).json()
}
