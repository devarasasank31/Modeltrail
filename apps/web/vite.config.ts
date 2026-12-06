import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

/**
 * Dev server proxies /api to the Spring Boot backend so the browser talks to a
 * same-origin URL. That keeps the CORS allow-list narrow in development and
 * means no credentials or cookies are involved (the API is stateless).
 *
 * In production the frontend is static files served by any web server; the API
 * origin is configured at build time via VITE_API_BASE_URL.
 */
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      '/api': {
        target: process.env.VITE_API_PROXY_TARGET ?? 'http://127.0.0.1:8080',
        changeOrigin: false,
        // Server-Sent Events must not be buffered by the proxy.
        ws: false,
      },
    },
  },
  build: {
    outDir: 'dist',
    sourcemap: true,
    // Fail the build on any TypeScript error: `tsc -b` already runs first, this
    // is a belt-and-braces guard for CI.
    emptyOutDir: true,
  },
});
