import { defineConfig } from 'vite'

export default defineConfig({
  // The fonts live once, in the Android app's folder.
  server: { port: 5183, strictPort: true, fs: { allow: ['..'] } },
  build: { target: 'chrome120', assetsInlineLimit: 0 },
})
