import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    port: 5173,
    // Same-origin in dev: browser calls /api, Vite forwards to Spring Boot. No CORS config needed.
    proxy: { '/api': 'http://localhost:4000' },
  },
});
