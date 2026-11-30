import { fileURLToPath, URL } from 'node:url';
import react from '@vitejs/plugin-react';
import { defineConfig, type Plugin } from 'vite';

/** Firebase Phone Auth từ chối Host: localhost — 307 sang 127.0.0.1 cùng path. */
function redirectLocalhostToLoopback(): Plugin {
  return {
    name: 'redirect-localhost-to-127',
    configureServer(server) {
      server.middlewares.use((req, res, next) => {
        const host = String(req.headers.host || '');
        if (!/^localhost(?::|$)/i.test(host) && !host.startsWith('[::1]')) {
          next();
          return;
        }
        const port = host.includes(':') ? host.split(':').pop() : String(server.config.server.port || 5180);
        res.statusCode = 307;
        res.setHeader('Location', `http://127.0.0.1:${port}${req.url || '/'}`);
        res.end();
      });
    },
  };
}

export default defineConfig({
  plugins: [react(), redirectLocalhostToLoopback()],
  resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
  optimizeDeps: { include: ['@goongmaps/goong-js'] },
  // Chỉ máy này — không mở LAN. OTP/Firebase: http://127.0.0.1:5180
  server: { host: '127.0.0.1', port: 5180 },
});
