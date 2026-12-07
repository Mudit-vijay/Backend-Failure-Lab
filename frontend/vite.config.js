import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'BFL_');
  const target = process.env.BFL_API_TARGET || env.BFL_API_TARGET || 'http://127.0.0.1:8080';
  const proxy = { '/api': { target, changeOrigin: false, rewrite: path => path.replace(/^\/api/, '') } };
  return {
    plugins: [react()],
    server: { host: '127.0.0.1', port: 5173, strictPort: true, proxy },
    preview: { host: '127.0.0.1', port: 4173, strictPort: true, proxy },
    build: { sourcemap: false },
    test: { environment: 'node', include: ['src/**/*.test.js'] },
  };
});
