import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import path from 'path'
import { fileURLToPath } from 'url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

/** Firebase Phone Auth từ chối Host: localhost — 307 sang 127.0.0.1 cùng path. */
function redirectLocalhostToLoopback() {
  return {
    name: 'redirect-localhost-to-127',
    configureServer(server) {
      server.middlewares.use((req, res, next) => {
        const host = String(req.headers.host || '')
        if (!/^localhost(?::|$)/i.test(host) && !host.startsWith('[::1]')) {
          next()
          return
        }
        const port = host.includes(':') ? host.split(':').pop() : String(server.config.server.port || 5173)
        res.statusCode = 307
        res.setHeader('Location', `http://127.0.0.1:${port}${req.url || '/'}`)
        res.end()
      })
    },
  }
}

// Vite config — alias @ trỏ vào thư mục src để import ngắn gọn
export default defineConfig({
  plugins: [react(), redirectLocalhostToLoopback()],
  resolve: {
    alias: {
      '@': path.resolve(__dirname, './src'),
    },
  },
  optimizeDeps: {
    include: ['@goongmaps/goong-js'],
  },
  server: {
    // Chỉ máy này — không mở LAN (192.168.x.x). OTP/Firebase: mở http://127.0.0.1:5173
    host: '127.0.0.1',
    port: 5173,
    // Proxy /api → Spring Boot. Mặc định :8080 = server.port của API (SERVER_PORT:8080).
    // Máy nào chạy API cổng khác: đặt biến môi trường API_PROXY_TARGET (vd. http://127.0.0.1:8081) trước khi npm run dev.
    proxy: {
      '/api': {
        target: process.env.API_PROXY_TARGET || 'http://127.0.0.1:8080',
        changeOrigin: true,
      },
    },
  },
})
