import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// The screens talk to the server through /api; in development Vite passes those calls on.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/api': 'http://localhost:8080' },
  },
})
