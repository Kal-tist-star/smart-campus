import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  resolve: {
    // import.meta.glob('@/assets/policies/*.md') 需要 @ 指向 src
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) }
  },
  server: {
    // Portfolio demo: local interface only.
    host: '127.0.0.1',
    port: 5173,
    proxy: {
      // 前端请求 /api 转发到后端
      '/api': {
        target: process.env.SC_API_TARGET || 'http://localhost:8080',
        changeOrigin: true
      }
    }
  }
})
