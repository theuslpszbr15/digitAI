import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Relative base: the bundle is served from https://appassets.androidplatform.net/assets/web/ inside the APK.
export default defineConfig({
  base: './',
  plugins: [react()],
  build: {
    outDir: '../app/src/main/assets/web',
    emptyOutDir: true,
    // Old system WebViews (Android 11 without Play updates, Huawei/Honor builds) lag far behind: keep the syntax conservative.
    target: 'chrome80',
    assetsInlineLimit: 0,
  },
});
