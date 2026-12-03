/* Quick Link service worker.
 *
 * Jobs:
 *  1. PWA installability + instant offline start. The hashed files of the current
 *     build are injected below by vite.config.ts and precached on install.
 *     Same-origin requests are served **cache-first** and revalidated in the
 *     background (stale-while-revalidate): the window paints from the cache
 *     without waiting for the network at all, which is what makes a Chromebook
 *     cold start feel instant. A new deploy still wins, because the new build's
 *     service worker installs, drops the old cache and claims the pages at once.
 *     Google Fonts (which carries the Material Symbols icon font) is cached
 *     cache-first too, so icons draw offline instead of showing ligature names.
 *  2. Web Share Target (Chromebook / Android / desktop Chrome): a share from any
 *     app (files, text, a link) POSTs multipart form data to /share-target.
 *     The files are kept in a Cache, the text/title/url in IndexedDB, and the
 *     browser is redirected to the app with ?shared=<id>; the page then offers
 *     「スマートフォンに送信」.
 *  3. Desktop notifications for mirrored phone notifications, including an
 *     inline text reply action (Chrome). Reply text / action taps are forwarded
 *     to the open Quick Link page, which relays them to the phone over the
 *     paired connection. Nothing is executed from the SW itself.
 *  4. Web Push: while no Quick Link page is open, the phone itself POSTs an
 *     encrypted push (RFC 8291, VAPID-signed) to this browser's push service,
 *     which wakes this SW to show the OS notification. The SW cannot hold the
 *     WebRTC connection to the phone, so a reply typed into a push
 *     notification is stored in IndexedDB ("offline outbox", shared with the
 *     page) and sent by the page the next time it connects.
 */
// Replaced at build time (see offlinePrecache in vite.config.ts).
const BUILD_ID = 'dev'
const BUILD_ASSETS = []
const CACHE = 'quicklink-shell-' + BUILD_ID
const FONT_CACHE = 'quicklink-fonts' // survives builds: fonts never change
const SHARE_CACHE = 'quicklink-shared' // files received through the share sheet
const META_CACHE = 'quicklink-meta' // the phone's VAPID key (written by the page)
const SHARE_DB = 'tsunagu-share' // share metadata, shared with the page (src/share.ts)
const FONT_HOSTS = ['fonts.googleapis.com', 'fonts.gstatic.com']
const SHELL = ['/', '/index.html', '/manifest.webmanifest', '/icon.svg',
  '/icons/icon-192.png', '/icons/icon-512.png', '/icons/icon-maskable-512.png', '/apple-touch-icon.png',
  ...BUILD_ASSETS]
// The two stylesheets index.html asks for (the families are fixed there).
const FONT_CSS = [
  'https://fonts.googleapis.com/css2?family=Google+Sans+Flex:opsz,wght,ROND@6..144,1..1000,100&family=Noto+Sans+JP:wght@400;500;700&display=swap',
  'https://fonts.googleapis.com/css2?family=Material+Symbols+Rounded:opsz,wght,FILL,GRAD@20..48,300..700,0..1,-50..200&display=block',
]

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE)
    await Promise.allSettled(SHELL.map((u) => cache.add(new Request(u, { cache: 'reload' }))))
    const fonts = await caches.open(FONT_CACHE)
    await Promise.allSettled(FONT_CSS.map((u) => fonts.add(u)))
    await self.skipWaiting()
  })())
})

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    const keys = await caches.keys()
    await Promise.all(keys.filter((k) => k !== CACHE && k !== FONT_CACHE && k !== SHARE_CACHE && k !== META_CACHE).map((k) => caches.delete(k)))
    await self.clients.claim()
  })())
})

// ---- Web Share Target -------------------------------------------------------
async function shareDb() {
  return new Promise((res) => {
    try {
      const r = indexedDB.open(SHARE_DB, 1)
      r.onupgradeneeded = () => { try { r.result.createObjectStore('items', { keyPath: 'id' }) } catch (e) {} }
      r.onsuccess = () => res(r.result)
      r.onerror = () => res(null)
    } catch (e) { res(null) }
  })
}
async function shareStoreAdd(rec) {
  const db = await shareDb()
  if (!db) return
  await new Promise((res) => {
    try {
      const tx = db.transaction('items', 'readwrite')
      tx.objectStore('items').put(rec)
      tx.oncomplete = () => res(); tx.onerror = () => res()
    } catch (e) { res() }
  })
  db.close()
}

/** A share arrived from another app: keep it, then reopen the app on it. */
async function handleShareTarget(req) {
  try {
    const form = await req.formData()
    const title = String(form.get('title') || '')
    const text = String(form.get('text') || '')
    const url = String(form.get('url') || '')
    const list = []
    for (const value of form.getAll('files')) {
      if (value && typeof value === 'object' && typeof value.name === 'string') list.push(value)
    }
    const id = Date.now().toString(36) + Math.random().toString(36).slice(2, 7)
    const cache = await caches.open(SHARE_CACHE)
    const files = []
    for (let i = 0; i < list.length; i++) {
      const f = list[i]
      const key = '/__shared/' + id + '/' + i
      try {
        await cache.put(key, new Response(f, {
          headers: {
            'content-type': f.type || 'application/octet-stream',
            'x-name': encodeURIComponent(f.name || ('file-' + i)),
            'x-size': String(f.size || 0),
          },
        }))
        files.push({ key, name: f.name || ('file-' + i), type: f.type || 'application/octet-stream', size: f.size || 0 })
      } catch (e) { /* skip a file the Cache cannot hold */ }
    }
    await shareStoreAdd({ id, title, text, url, time: Date.now(), files })
    return Response.redirect(new URL('/?shared=' + id, self.location.origin).toString(), 303)
  } catch (e) {
    return Response.redirect(new URL('/?share_error=1', self.location.origin).toString(), 303)
  }
}

self.addEventListener('fetch', (event) => {
  const req = event.request
  const url = new URL(req.url)
  if (req.method === 'POST' && url.origin === self.location.origin && url.pathname === '/share-target') {
    event.respondWith(handleShareTarget(req))
    return
  }
  if (req.method !== 'GET') return
  // Fonts (the icon font in particular): cache-first, network only on a miss.
  if (FONT_HOSTS.includes(url.host)) {
    event.respondWith((async () => {
      const cache = await caches.open(FONT_CACHE)
      const hit = await cache.match(req)
      if (hit) return hit
      const res = await fetch(req)
      if (res.ok || res.type === 'opaque') cache.put(req, res.clone())
      return res
    })())
    return
  }
  if (url.origin !== self.location.origin) return // PeerJS cloud / push: leave alone
  // Auto-discovery key (Vercel function): always live, never cached — it is
  // derived from the network this PC is on right now.
  if (url.pathname.startsWith('/api/')) return
  // Stale-while-revalidate. Both promises start synchronously so the event's
  // lifetime covers the background refresh; the page gets the cached copy at
  // once and the network answer replaces it in the cache for the next start.
  const cacheP = caches.open(CACHE)
  const cachedP = cacheP.then((c) => c.match(req, { ignoreSearch: true })).catch(() => null)
  const networkP = fetch(req).then(async (res) => {
    if (res && res.ok) { try { const c = await cacheP; await c.put(req, res.clone()) } catch (e) {} }
    return res
  }).catch(() => null)
  event.waitUntil(networkP.then(() => {}).catch(() => {}))
  event.respondWith((async () => {
    const hit = await cachedP
    if (hit) return hit
    const res = await networkP
    if (res) return res
    if (req.mode === 'navigate') {
      const c = await cacheP
      const shell = (await c.match('/index.html', { ignoreSearch: true })) || (await c.match('/'))
      if (shell) return shell
    }
    return new Response('オフラインです。ネットワークにつながると起動できます。', { status: 503, headers: { 'content-type': 'text/plain; charset=utf-8' } })
  })())
})

// ---- Offline outbox (IndexedDB, shared with the page; see src/link.ts) ----
function outboxOpen() {
  return new Promise((res) => {
    try {
      const r = indexedDB.open('tsunagu-offline', 1)
      r.onupgradeneeded = () => { try { r.result.createObjectStore('queue', { keyPath: 'id', autoIncrement: true }) } catch (e) {} }
      r.onsuccess = () => res(r.result)
      r.onerror = () => res(null)
    } catch (e) { res(null) }
  })
}
async function queueAdd(rec) {
  const db = await outboxOpen()
  if (!db) return
  await new Promise((res) => {
    try {
      const tx = db.transaction('queue', 'readwrite')
      tx.objectStore('queue').add(rec)
      tx.oncomplete = () => res(); tx.onerror = () => res()
    } catch (e) { res() }
  })
  db.close()
}
async function tellPages(msg) {
  const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
  for (const w of wins) { try { w.postMessage(msg) } catch (e) {} }
  return wins[0]
}

// ---- Web Push: a phone notification arrived while the page was closed ----
// The phone pushes when the Quick Link page is not demonstrably live (closed
// window, sleeping PC, silent link). It may also have handed the same
// notification to a half-dead page, so a notification that is already on
// screen with the same tag and text is not shown (or sounded) twice, and a
// focused Quick Link window gets it in-app instead.
async function visibleFocusedClient() {
  const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
  return wins.find((w) => w.focused && w.visibilityState === 'visible')
}
self.addEventListener('push', (event) => {
  event.waitUntil((async () => {
    let d = {}
    try { d = event.data ? event.data.json() : {} } catch (e) {
      try { d = { text: event.data.text() } } catch (e2) {}
    }
    const title = d.test ? 'Quick Link: テスト通知' : d.app ? `${d.app}: ${d.title || '通知'}` : (d.title || 'Quick Link の通知')
    const body = d.text || ''
    const tag = d.key || undefined
    if (tag) {
      const shown = await self.registration.getNotifications({ tag }).catch(() => [])
      if (shown.some((n) => n.body === body && n.title === title)) return
    }
    if (!d.test && await visibleFocusedClient()) {
      // The user is looking at Quick Link: Chrome does not require an OS
      // notification for a focused page, and the page shows it in its list.
      await tellPages({ type: 'push_seen', key: d.key || '', title, body })
      return
    }
    const actions = []
    if (d.reply) actions.push({ action: 'reply', type: 'text', title: '返信', placeholder: '返信を入力…' })
    for (const [i, t] of (d.actions || []).entries()) {
      if (actions.length >= 2) break
      actions.push({ action: 'a' + i, title: t })
    }
    await self.registration.showNotification(title, {
      body,
      icon: '/icons/icon-192.png',
      badge: '/icons/icon-192.png',
      tag,
      renotify: !!tag,
      timestamp: d.time || Date.now(),
      data: { key: d.test ? '' : (d.key || ''), push: true },
      actions: actions.length ? actions : undefined,
    })
  })())
})

// The push service rotated (or expired) the subscription: re-subscribe with
// the phone's VAPID key and queue the new subscription for the page to hand
// to the phone on its next connection. Chrome may give no oldSubscription, so
// the key the page last used is read from the meta cache.
async function storedVapid() {
  try {
    const c = await caches.open(META_CACHE)
    const r = await c.match('/__meta/vapid')
    return r ? (await r.text()).trim() : ''
  } catch (e) { return '' }
}
function b64urlToBytes(s) {
  const pad = '='.repeat((4 - (s.length % 4)) % 4)
  const bin = atob((s + pad).replace(/-/g, '+').replace(/_/g, '/'))
  const u = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) u[i] = bin.charCodeAt(i)
  return u
}
self.addEventListener('pushsubscriptionchange', (event) => {
  event.waitUntil((async () => {
    try {
      const old = event.oldSubscription
      let key = old && old.options && old.options.applicationServerKey
      if (!key) { const v = await storedVapid(); if (v) key = b64urlToBytes(v) }
      if (!key) return
      const sub = event.newSubscription || await self.registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: key })
      await queueAdd({ kind: 'subscription', subscription: sub.toJSON(), time: Date.now() })
      await tellPages({ type: 'push_queue_changed' })
    } catch (e) { /* the page re-subscribes on its next connection anyway */ }
  })())
})

/** The Quick Link window to use: a focused one, else any window of this app. */
async function appWindow() {
  const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
  return wins.find((w) => w.focused) || wins.find((w) => w.visibilityState === 'visible') || wins[0]
}
/** Open (or bring forward) Quick Link on a notification. */
async function openApp(key) {
  const win = await appWindow()
  if (win) {
    if (key) { try { win.postMessage({ type: 'focus_notif', key }) } catch (e) {} }
    try { await win.focus() } catch (e) {}
    return win
  }
  const url = key ? '/?notif=' + encodeURIComponent(key) : '/?view=notifs'
  try { return await self.clients.openWindow(url) } catch (e) { return null }
}

self.addEventListener('notificationclick', (event) => {
  const n = event.notification
  const key = (n.data && n.data.key) || ''
  const fromPush = !!(n.data && n.data.push)
  const action = event.action || ''
  n.close()
  // A link sent from the phone (「PC で開く」) whose tab could not be opened
  // directly (popup blocked): the notification click carries the user
  // activation needed to open it.
  if (n.data && n.data.url) { event.waitUntil(self.clients.openWindow(n.data.url).catch(() => {})); return }
  event.waitUntil((async () => {
    const win = await appWindow()
    const index = parseInt(action.slice(1), 10) || 0

    // Inline reply typed into the notification.
    if (action === 'reply' && event.reply && key) {
      if (win && !fromPush) { win.postMessage({ type: 'notif_reply', key, text: event.reply }); return }
      // Push (no live page, or a page that may not be connected): the SW
      // cannot reach the phone, so the page sends it on its next connection.
      await queueAdd({ kind: 'reply', key, text: event.reply, time: Date.now() })
      await tellPages({ type: 'push_queue_changed' })
      if (!win) await self.registration.showNotification('Quick Link', {
        body: '返信を保存しました。Quick Link を開いてスマホにつながると送信します。',
        icon: '/icons/icon-192.png', tag: 'quicklink-pending-' + key,
      })
      return
    }
    if (action.startsWith('a') && key) {
      if (win && !fromPush) { win.postMessage({ type: 'notif_action', key, index }); return }
      await queueAdd({ kind: 'action', key, index, time: Date.now() })
      await tellPages({ type: 'push_queue_changed' })
      if (!win) await self.registration.showNotification('Quick Link', {
        body: '操作を保存しました。Quick Link を開いてスマホにつながると実行します。',
        icon: '/icons/icon-192.png', tag: 'quicklink-pending-' + key,
      })
      return
    }
    // Body click (or "reply" without text): open / focus the app on it.
    await openApp(key)
  })())
})
