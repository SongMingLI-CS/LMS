import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'
import { VitePWA } from 'vite-plugin-pwa'
import { fileURLToPath, URL } from 'node:url'
import { readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'

// Pre-cache only bundled, literal Ionicons names. No user data or API responses.
function offlineIcons() {
    const src = fileURLToPath(new URL('./src', import.meta.url))
    const available = readdirSync(fileURLToPath(new URL('./public/ionicons/svg', import.meta.url)))
    const used = new Set()
    function scan(folder) {
        for (const file of readdirSync(folder, { withFileTypes: true })) {
            if (file.name === '__tests__') continue
            const path = join(folder, file.name)
            if (file.isDirectory()) scan(path)
            else if (/\.(vue|ts|js)$/.test(file.name)) {
                for (const match of readFileSync(path, 'utf8').matchAll(/['"]([a-z][a-z0-9-]*)['"]/g)) {
                    used.add(match[1])
                }
            }
        }
    }
    scan(src)
    return available.filter((file) => file.endsWith('.svg') && used.has(file.slice(0, -4))).map((file) => 'ionicons/svg/' + file)
}

// 开发服务器默认 5173；/api 与登录相关路径代理到本地 Spring Boot (8080)
export default defineConfig({
    plugins: [
        vue({
            template: {
                compilerOptions: {
                    isCustomElement: (tag) => tag.startsWith('ion-')
                }
            }
        }),
        VitePWA({
            registerType: 'autoUpdate',
            includeAssets: ['pwa/*.png', 'pwa/mark.svg'],
            manifest: {
                name: 'LMS 智慧图书馆管理系统',
                short_name: 'LMS',
                description: '图书借阅与馆藏管理系统（Vue3 + Spring Boot）',
                lang: 'zh-CN',
                start_url: '/',
                scope: '/',
                display: 'standalone',
                background_color: '#ffffff',
                theme_color: '#103b68',
                icons: [
                    { src: 'pwa/icon-192.png', sizes: '192x192', type: 'image/png' },
                    { src: 'pwa/icon-512.png', sizes: '512x512', type: 'image/png' },
                    { src: 'pwa/icon-512-maskable.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' }
                ]
            },
            workbox: {
                globPatterns: ['*.{js,html}', 'assets/**/*.{js,css,jpg,svg,png,woff2}', 'ionicons/*.js', ...offlineIcons()],
                navigateFallback: '/index.html',
                navigateFallbackDenylist: [/^\/api(?:\/|$)/],
                cleanupOutdatedCaches: true,
                clientsClaim: true
            },
            devOptions: { enabled: false }
        })
    ],
    resolve: {
        alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) }
    },
    server: {
        port: 5173,
        proxy: {
            '/api': { target: 'http://localhost:8080', changeOrigin: true },
            '/login': { target: 'http://localhost:8080', changeOrigin: true },
            '/register': { target: 'http://localhost:8080', changeOrigin: true },
            '/forgot-password': { target: 'http://localhost:8080', changeOrigin: true },
            '/reset-password': { target: 'http://localhost:8080', changeOrigin: true }
        }
    },
    build: {
        outDir: '../src/main/resources/static',
        emptyOutDir: true,
        sourcemap: false,
        chunkSizeWarningLimit: 1024
    },
    test: {
        environment: 'node',
        include: ['src/**/*.test.{js,ts}']
    }
})
