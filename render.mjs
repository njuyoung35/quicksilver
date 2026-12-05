/**
 * Markdown rendering on the JavaScript edge.
 *
 * This is a third-party, effect-adjacent package: it stays out of the Clojure
 * core. The server's Clojure code calls the function exposed at
 * `globalThis.__QS_RENDER__` and receives HTML as a plain string.
 */
import MarkdownIt from 'markdown-it'

const markdown = new MarkdownIt({ html: false, linkify: true, breaks: false })

/** Renders Markdown source to HTML. */
export function renderMarkdown (source) {
  return markdown.render(source ?? '')
}
