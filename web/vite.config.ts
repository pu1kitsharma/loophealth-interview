import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    host: 'localhost',
    port: 5173,
    strictPort: true,
    // Same-origin in dev: browser calls /api, Vite forwards to Spring Boot. No CORS config needed.
    proxy: { '/api': 'http://127.0.0.1:4000' },
  },
});
