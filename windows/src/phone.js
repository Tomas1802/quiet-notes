// The canvas alone, for the Android app. `phone` is the app's side of the conversation (see DrawingBoard.kt).
import { loadCanvas, unpack } from './diagram.js'

const container = document.getElementById('canvas')
document.fonts.add(new FontFace('F0', 'url(/ui.ttf)', { weight: '300 900' })) // the app hands out its own copy

const canvas = await loadCanvas()

window.openDiagram = (source, { dark, ...colors }) => {
  const elements = source ? unpack(source) : []
  if (!elements) return phone.done() // damaged: an empty canvas would overwrite it
  for (const [name, color] of Object.entries(colors)) document.documentElement.style.setProperty(`--${name}`, color)
  window.finish = canvas.openCanvas(container, elements, {
    dark,
    desktop: false,
    onSave: (changed) => phone.save(changed),
    onDone: () => phone.done(),
  }).done
}

window.drawDiagram = (key, source, dark, scale) => canvas.drawPng(unpack(source), dark, scale)
  .catch((error) => { console.error('diagram not drawn', error); return '' })
  .then((picture) => phone.drawn(key, picture))

phone.ready()
