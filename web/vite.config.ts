import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Relative base: the bundle is served from https://appassets.androidplatform.net/assets/web/ inside the APK.
export default defineConfig({
  base: './',
  plugins: [react()],
  build: {
    outDir: '../app/src/main/assets/web',
    emptyOutDir: true,
    target: 'chrome100',
    assetsInlineLimit: 0,
  },
});
