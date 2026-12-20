import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// 개발 서버(npm run dev)는 /api 를 백엔드로 넘긴다. 컨테이너끼리면 VITE_API_TARGET=http://backend:8080
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/api': process.env.VITE_API_TARGET ?? 'http://localhost:18080' },
  },
});
