import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// In development Vite plays the part of Nginx: one address for the pages and the gateway.
const gateway = { target: 'http://127.0.0.1:8082', changeOrigin: false };

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: { '/api': gateway, '/oauth2': gateway, '/login': gateway, '/logout': gateway },
  },
  test: { environment: 'jsdom' },
});
