import { findDiagrams, withoutDiagrams } from './diagram.js'
import { inkHtml } from './ink.js'

const escapes = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }
export const escape = (text) => text.replace(/[&<>"']/g, (c) => escapes[c])

const inline = [
  [/`([^`\n]+)`/g, '<code>$1</code>'],
  [/(\*\*|__)(?=\S)(.+?)(?<=\S)\1/g, '<b>$2</b>'],
  [/(?<![\w*_])([*_])(?=[^\s*_])([^*_\n]*[^\s*_])\1(?![\w*_])/g, '<i>$2</i>'],
  [/~~(?=\S)(.+?)(?<=\S)~~/g, '<s>$1</s>'],
]
const styled = (text) => inline.reduce((html, [mark, tag]) => html.replace(mark, tag), inkHtml(escape(text)))

function line(source) {
  const heading = source.match(/^(#{1,3}) +(\S.*)$/)
  if (heading) return `<span class="h${heading[1].length}">${styled(heading[2])}</span>`
  const task = source.match(/^([ \t]*)[-*+] \[([ xX])\] (.*)$/)
  if (task) {
    const done = task[2] !== ' '
    return `<span class="item">${task[1]}<i class="box${done ? ' on' : ''}" role="img" aria-label="${done ? 'Done' : 'To do'}"></i> <span class="${done ? 'done' : ''}">${styled(task[3])}</span></span>`
  }
  const bullet = source.match(/^([ \t]*)[-*+] (.*)$/)
  if (bullet) return `<span class="item">${bullet[1]}<b class="bullet">•</b> ${styled(bullet[2])}</span>`
  const quote = source.match(/^> ?(\S.*)$/)
  if (quote) return `<span class="quote">${styled(quote[1])}</span>`
  return `<span>${styled(source) || '&nbsp;'}</span>`
}

/** Safe HTML for a card. Everything in the note is escaped before any tag is added. */
export function preview(text, chars = 600) {
  let code = false // between ``` lines, # and > are ordinary characters
  return withoutDiagrams(text).trim().slice(0, chars).split('\n').map((source) => {
    const fence = source.startsWith('```')
    if (fence) code = !code
    return fence || code ? `<span>${escape(source) || '&nbsp;'}</span>` : line(source)
  }).join('')
}

/** Safe HTML for the whole note, to read. `draw` turns a diagram's source into HTML. */
export function pageHtml(text, draw) {
  const diagrams = findDiagrams(text)
  const words = (from, to) => (text.slice(from, to).trim() ? preview(text.slice(from, to), Infinity) : '')
  return diagrams.map(({ from, source }, i) => words(diagrams[i - 1]?.to ?? 0, from) + draw(source)).join('')
    + words(diagrams.at(-1)?.to ?? 0)
}

export const firstLine = (text) => preview(withoutDiagrams(text).trim().split('\n', 1)[0].replace(/^[# ]+/, '') || 'Diagram')
