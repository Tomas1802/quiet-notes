import { cpSync } from 'node:fs'
import { defineConfig } from 'vite'

// Excalidraw fetches its fonts by address. Xiaolai (Chinese, 13 MB) is left out; those characters use the system font.
cpSync('node_modules/@excalidraw/excalidraw/dist/prod/fonts', 'public/excalidraw/fonts', {
  recursive: true,
  filter: (path) => !path.includes('Xiaolai'),
})

// `--mode android` builds only the canvas, which Gradle packs into the Android app.
export default defineConfig(({ mode }) => ({
  // The fonts live once, in the Android app's folder.
  server: { port: 5183, strictPort: true, fs: { allow: ['..'] } },
  build: { target: 'chrome120', assetsInlineLimit: 0, rollupOptions: { input: mode === 'android' ? 'canvas.html' : 'index.html' } },
}))
