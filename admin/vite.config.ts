import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// The app calls /admin/* on its own address, so the login cookie stays on one site. Here Vite passes those calls on to
// the API; on AWS, CloudFront will. base './': the built files work under any path.
export default defineConfig({
  base: './',
  plugins: [react()],
  server: { port: 5175, strictPort: true, proxy: { '/admin/': 'http://localhost:8080' } },
  test: { environment: 'jsdom', include: ['test/**/*.test.tsx'] },
});
