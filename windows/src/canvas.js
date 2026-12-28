// The drawing canvas: Excalidraw, trimmed to what a note needs.
import { Excalidraw, exportToBlob, exportToSvg, MainMenu, restoreElements } from '@excalidraw/excalidraw'
import '@excalidraw/excalidraw/index.css'
import './canvas.css'
import { createElement as h, Fragment } from 'react'
import { createRoot } from 'react-dom/client'
import { pack } from './diagram.js'

const SAVE_DELAY_MS = 150
const MAX_PNG_SIDE = 1600
const { ClearCanvas, Help } = MainMenu.DefaultItems

const restore = (elements) => restoreElements(elements, null, { repairBindings: true })

/** What to export: the diagram on a transparent background. */
const scene = (elements, dark) => ({
  elements: restore(elements),
  appState: { exportBackground: false, exportWithDarkMode: dark, viewBackgroundColor: 'transparent' },
  files: null,
  exportPadding: 6,
})

/** The address of an SVG picture of the diagram. */
export async function draw(elements, dark) {
  const svg = await exportToSvg(scene(elements, dark))
  return URL.createObjectURL(new Blob([new XMLSerializer().serializeToString(svg)], { type: 'image/svg+xml' }))
}

/** The diagram as a PNG in base64, for Android, which can't show an SVG. `scale` is pixels per unit; large diagrams get fewer. */
export async function drawPng(elements, dark, scale) {
  const blob = await exportToBlob({
    ...scene(elements, dark),
    mimeType: 'image/png',
    getDimensions(width, height) {
      const fit = Math.min(scale, MAX_PNG_SIDE / Math.max(width, height))
      return { width: width * fit, height: height * fit, scale: fit }
    },
  })
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(reader.result.split(',')[1])
    reader.onerror = () => reject(reader.error)
    reader.readAsDataURL(blob)
  })
}

/**
 * Shows the canvas in `container`. `onSave` gets the packed diagram after every change, `onDone` is for when the person
 * leaves. An empty canvas is only saved then, so clearing it to start over keeps the diagram's place in the note.
 * Returns what "Done" does. Without `desktop`, exporting (a phone's web view can't save files) and the list of keys are left out.
 */
export function openCanvas(container, elements, { dark, desktop = true, onSave, onDone }) {
  const initial = restore(elements)
  let latest = initial
  let saved = pack(initial)
  let timer
  let api
  function save(leaving) {
    clearTimeout(timer)
    const source = pack(latest)
    if (source === saved || (!source && !leaving)) return
    saved = source
    onSave(source)
  }
  /** Exports on white: on the canvas's own see-through background, dark lines would get lost. */
  const exportImage = () => api.updateScene({ appState: { viewBackgroundColor: '#ffffff', openDialog: { name: 'imageExport' } } })
  const root = createRoot(container)
  function done() {
    save(true)
    root.unmount()
    onDone()
  }
  const drawing = h(Excalidraw, {
    initialData: { elements: initial, appState: { viewBackgroundColor: 'transparent' } },
    excalidrawAPI(ready) {
      api = ready
      if (initial.length) requestAnimationFrame(() => api.scrollToContent(initial, { fitToContent: true, animate: false }))
    },
    theme: dark ? 'dark' : 'light',
    onChange(changed, { openDialog, viewBackgroundColor }) {
      if (!openDialog && viewBackgroundColor !== 'transparent') api.updateScene({ appState: { viewBackgroundColor: 'transparent' } })
      latest = changed
      clearTimeout(timer)
      timer = setTimeout(save, SAVE_DELAY_MS, false)
    },
    UIOptions: {
      canvasActions: { loadScene: false, saveToActiveFile: false, export: false, toggleTheme: false, changeViewBackgroundColor: false },
      tools: { image: false },
    },
    aiEnabled: false,
    validateEmbeddable: false,
    autoFocus: true,
    handleKeyboardGlobally: true,
  }, h(MainMenu, null, desktop && h(MainMenu.Item, { onSelect: exportImage }, 'Export image'), h(ClearCanvas), desktop && h(Help)))
  root.render(h(Fragment, null, drawing, h('button', { className: 'finish', onClick: done }, 'Done')))
  return done
}
