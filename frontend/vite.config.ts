import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// 빌드 결과는 ../build/frontend 로 나간다. Gradle 이 jar 의 static/ 에 넣고, 로컬 프로필은 그 폴더를 바로 읽는다.
// `npm run dev`(5173)로 띄우면 /api 등은 8083 의 Spring 으로 넘긴다(쿠키는 호스트가 같아 그대로 쓰인다).
export default defineConfig({
  plugins: [react()],
  build: {
    outDir: '../build/frontend',
    emptyOutDir: true,
    sourcemap: false,
  },
  server: {
    port: 5173,
    proxy: Object.fromEntries(
      ['/api', '/oauth2', '/login/oauth2', '/logout', '/cards', '/me/settings/kakao', '/me/verify-email', '/robots.txt', '/sitemap.xml']
        .map((p) => [p, { target: 'http://localhost:8083', changeOrigin: false }]),
    ),
  },
})
