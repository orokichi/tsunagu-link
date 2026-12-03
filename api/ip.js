// Quick Link auto-discovery rendezvous key.
//
// Browsers cannot do mDNS/UDP broadcast, so devices on the same Wi-Fi find each
// other through the one thing they share on the internet: their public IP.
// This stateless function hashes the caller's public address (IPv4 as is, IPv6
// by its /64 network prefix) into a short lobby key. Both the PC page and the
// Android app ask for it and then meet in PeerJS "lobby" slots named after the
// key (quicklink-lobby-<key>-<n>). The address itself is never stored or
// returned, and nothing is kept between calls.
import { createHash } from 'node:crypto'

function expand6(ip) {
  const [head, tail = ''] = ip.split('::')
  const h = head ? head.split(':') : []
  const t = ip.includes('::') ? (tail ? tail.split(':') : []) : []
  const fill = ip.includes('::') ? new Array(Math.max(0, 8 - h.length - t.length)).fill('0') : []
  return [...h, ...fill, ...t].map((x) => (x || '0').toLowerCase().padStart(4, '0'))
}

export default function handler(req, res) {
  const hdr = (k) => String(req.headers[k] || '').split(',')[0].trim()
  let ip = hdr('x-real-ip') || hdr('x-vercel-forwarded-for') || hdr('x-forwarded-for') || (req.socket && req.socket.remoteAddress) || ''
  ip = ip.replace(/^\[|\]$/g, '').replace(/^::ffff:/i, '').replace(/%.*$/, '')
  let scope = ip
  let family = 4
  if (ip.includes(':')) {
    family = 6
    scope = expand6(ip).slice(0, 4).join(':') + '::/64'
  }
  const key = ip ? createHash('sha256').update('quicklink-lobby-v1|' + scope).digest('hex').slice(0, 16) : ''
  res.setHeader('Access-Control-Allow-Origin', '*')
  res.setHeader('Access-Control-Allow-Methods', 'GET, OPTIONS')
  res.setHeader('Cache-Control', 'no-store, max-age=0')
  res.setHeader('Content-Type', 'application/json; charset=utf-8')
  if (req.method === 'OPTIONS') { res.statusCode = 204; res.end(); return }
  res.statusCode = key ? 200 : 503
  res.end(JSON.stringify({ key, family, v: 1 }))
}
