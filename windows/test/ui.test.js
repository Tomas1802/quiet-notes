import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { colors, defaultFont, fontOrder, fonts, noteStyle } from '../src/look.js'
import { firstLine, preview } from '../src/markdown.js'

test('cards style Markdown and drop the markers', () => {
  assert.equal(preview('# Hi'), '<span class="h1">Hi</span>')
  assert.equal(preview('**b** *i* ~~s~~ `c`'), '<span><b>b</b> <i>i</i> <s>s</s> <code>c</code></span>')
  assert.match(preview('- [x] milk'), /box on.*done">milk/)
  assert.match(preview('- a'), /•<\/b> a/)
  assert.equal(firstLine('\n## Title\nmore'), '<span>Title</span>')
})

test('code blocks keep their # and quote signs', () => {
  assert.equal(preview('```\n# a\n> b\n```\n# c'), '<span>```</span><span># a</span><span>&gt; b</span><span>```</span><span class="h1">c</span>')
})

test('ordinary punctuation is left alone', () => {
  for (const s of ['2 * 3 * 4', 'snake_case_name', '#tag', 'a - b', '**']) assert.equal(preview(s), `<span>${s}</span>`)
})

test('note text can never become HTML', () => {
  const ours = /<\/?(span|b|i|s|code)( class="[a-z0-9 ]*")?( role="img" aria-label="(Done|To do)")?>/g
  for (const s of ['<img src=x onerror=alert(1)>', '# <script>x</script>', '- [ ] <p>', '**<u>**', '`<u>`', '> <a href="x">', '1. <svg/onload=x>']) {
    assert.doesNotMatch(preview(s).replace(ours, ''), /[<>"]/, s)
    assert.match(preview(s), /&lt;/, s)
  }
})

test('fonts and colors keep the positions the Android app stores', () => {
  const kotlin = readFileSync(new URL('../../app/src/main/java/dev/quiet/notes/Look.kt', import.meta.url), 'utf8')
  const list = (name) => kotlin.slice(kotlin.indexOf(`val ${name} = listOf(`)).split('\n)')[0]
  const names = (text, type) => [...text.matchAll(new RegExp(`${type}\\(\\s*"([^"]+)"`, 'g'))].map((m) => m[1])
  assert.deepEqual(fonts.map((f) => f.name), names(list('NoteFonts'), 'NoteFont'))
  assert.deepEqual(colors.map((c) => c.name), names(list('NoteColors'), 'NoteColor'))
  assert.match(kotlin, new RegExp(`DEFAULT_FONT = ${defaultFont}\\b`))
  assert.deepEqual([...fontOrder].sort((a, b) => a - b), fonts.map((_, i) => i))
})

test('unknown fonts and colors fall back, and cannot inject styles', () => {
  assert.equal(noteStyle({ font: 99, color: 'x;background:url(evil)' }), '--note:var(--c0);--font:F0;--scale:1')
})
