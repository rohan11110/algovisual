import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

// The API listens on 127.0.0.1:8080 (backend-java/scripts/run-api.sh). Proxying /api means the
// browser talks to one origin, so the backend needs no CORS settings in development.
export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        // Browsers send every cookie set for 127.0.0.1 (any port); other local apps' cookies can
        // push the headers past what the server accepts. Only AlgoTrack's session cookie is passed on.
        configure: (proxy) =>
          proxy.on('proxyReq', (req) => {
            const cookie = String(req.getHeader('cookie') ?? '');
            const ours = cookie.split(/;\s*/).filter((c) => c.startsWith('algotrack_session='));
            if (ours.length > 0) req.setHeader('cookie', ours.join('; '));
            else req.removeHeader('cookie');
          }),
      },
    },
    // Sample programs are read from ../backend-java/samples.
    fs: { allow: ['..'] },
  },
  test: {
    environment: 'node',
  },
});
