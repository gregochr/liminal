// The PWA plugin's options, apart from vite.config.js so that a test can hold them.
export const pwaOptions = {
  registerType: 'autoUpdate',
  workbox: {
    navigateFallbackDenylist: [/^\/api/, /^\/actuator/],
    // Adds the push and notificationclick handlers to the generated service worker.
    importScripts: ['push-sw.js'],
  },
  manifest: {
    name: 'Liminal',
    short_name: 'Liminal',
    description: 'Sleep and wake scheduling',
    theme_color: '#F7F4F0',
    background_color: '#F7F4F0',
    display: 'standalone',
    icons: [
      { src: '/icon-192.png', sizes: '192x192', type: 'image/png' },
      { src: '/icon-512.png', sizes: '512x512', type: 'image/png' },
    ],
  },
};
