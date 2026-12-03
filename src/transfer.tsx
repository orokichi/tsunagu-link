import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import type { Transfer } from './link'
import { Icon, QuickShareIcon } from './icons'

/**
 * File-type icons and the Quick Share transfer animation.
 *
 * While files move between this PC and the phone, a floating card shows the
 * two devices with icons of the files in flight (PDF, image, video, audio,
 * documents, archives…) travelling along the lane in the direction of the
 * transfer. Every event is felt as well as seen: the endpoint pulses and, on
 * devices that can vibrate (Chrome on Android, some touch laptops),
 * navigator.vibrate() taps on start, on each finished file and on completion —
 * the same rhythm the Android app plays with its haptics.
 *
 * Received files also *arrive*: each new incoming file drops in from the top
 * of the window as a card and lands on the transfer card with real spring
 * physics (a damped spring simulated into Web Animations keyframes), and the
 * landing is felt — the tap fires at the moment the card first touches down.
 * Image files can be flipped over (3D card flip) to reveal a preview.
 */

export type FileKind = 'pdf' | 'image' | 'video' | 'audio' | 'doc' | 'sheet' | 'slide' | 'zip' | 'apk' | 'code' | 'text' | 'file'

const EXT: Record<string, FileKind> = {
  pdf: 'pdf',
  jpg: 'image', jpeg: 'image', png: 'image', gif: 'image', webp: 'image', heic: 'image', heif: 'image', bmp: 'image', svg: 'image', avif: 'image', raw: 'image', dng: 'image',
  mp4: 'video', mov: 'video', mkv: 'video', webm: 'video', avi: 'video', m4v: 'video', '3gp': 'video',
  mp3: 'audio', m4a: 'audio', aac: 'audio', wav: 'audio', flac: 'audio', ogg: 'audio', opus: 'audio', mid: 'audio',
  doc: 'doc', docx: 'doc', odt: 'doc', rtf: 'doc', pages: 'doc',
  xls: 'sheet', xlsx: 'sheet', ods: 'sheet', csv: 'sheet', tsv: 'sheet', numbers: 'sheet',
  ppt: 'slide', pptx: 'slide', odp: 'slide', key: 'slide',
  zip: 'zip', rar: 'zip', '7z': 'zip', tar: 'zip', gz: 'zip', tgz: 'zip', bz2: 'zip', xz: 'zip',
  apk: 'apk', apks: 'apk', xapk: 'apk', aab: 'apk',
  js: 'code', ts: 'code', tsx: 'code', jsx: 'code', py: 'code', kt: 'code', java: 'code', c: 'code', cpp: 'code', h: 'code', rs: 'code', go: 'code', html: 'code', css: 'code', json: 'code', xml: 'code', sh: 'code', yml: 'code', yaml: 'code',
  txt: 'text', md: 'text', log: 'text',
}

export function fileKind(name: string, mime = ''): FileKind {
  const ext = (name.split('.').pop() || '').toLowerCase()
  if (EXT[ext]) return EXT[ext]
  const m = mime.toLowerCase()
  if (m === 'application/pdf') return 'pdf'
  if (m.startsWith('image/')) return 'image'
  if (m.startsWith('video/')) return 'video'
  if (m.startsWith('audio/')) return 'audio'
  if (m.includes('zip') || m.includes('compressed') || m.includes('tar')) return 'zip'
  if (m.includes('android.package')) return 'apk'
  if (m.includes('spreadsheet') || m.includes('excel') || m === 'text/csv') return 'sheet'
  if (m.includes('presentation') || m.includes('powerpoint')) return 'slide'
  if (m.includes('word') || m.includes('opendocument.text')) return 'doc'
  if (m.startsWith('text/')) return 'text'
  return 'file'
}

const KIND: Record<FileKind, { icon: string; label: string }> = {
  pdf: { icon: 'picture_as_pdf', label: 'PDF' },
  image: { icon: 'image', label: '画像' },
  video: { icon: 'movie', label: '動画' },
  audio: { icon: 'music_note', label: '音声' },
  doc: { icon: 'description', label: '文書' },
  sheet: { icon: 'table_chart', label: '表' },
  slide: { icon: 'slideshow', label: 'スライド' },
  zip: { icon: 'folder_zip', label: 'アーカイブ' },
  apk: { icon: 'android', label: 'アプリ' },
  code: { icon: 'code', label: 'コード' },
  text: { icon: 'article', label: 'テキスト' },
  file: { icon: 'draft', label: 'ファイル' },
}

/** A coloured file tile (each type has its own hue, like the Files app). */
export function FileTypeIcon({ name, mime, size = 40, className = '' }: { name: string; mime?: string; size?: number; className?: string }) {
  const k = fileKind(name, mime)
  return (
    <span className={`ftype ft-${k} ${className}`} style={{ width: size, height: size, fontSize: Math.round(size * 0.55) }} title={KIND[k].label} aria-hidden="true">
      <span className="ms" style={{ fontVariationSettings: "'FILL' 1", fontSize: 'inherit' }}>{KIND[k].icon}</span>
    </span>
  )
}

const canVibrate = () => typeof navigator !== 'undefined' && typeof (navigator as any).vibrate === 'function'
/** Same rhythm as the Android app: tick on start, short tap per file, a
 *  double tap when everything is done, a long buzz on failure. */
export function haptic(kind: 'start' | 'file' | 'done' | 'error') {
  if (!canVibrate()) return
  const p = kind === 'start' ? [14] : kind === 'file' ? [8] : kind === 'done' ? [18, 70, 32] : [60, 40, 60]
  try { (navigator as any).vibrate(p) } catch {}
}


/* ---------------- spring physics ---------------- */
export interface SpringSpec { stiffness: number; damping: number; mass?: number }
/** M3 Expressive spatial springs (fast / default / slow), in the same units as Compose. */
export const SPRING = {
  fast: { stiffness: 800, damping: 34 } as SpringSpec,
  bouncy: { stiffness: 380, damping: 15 } as SpringSpec,
  drop: { stiffness: 260, damping: 13 } as SpringSpec,
}
/**
 * Simulates a damped spring from `from` to 0 and returns the progress samples
 * (1 → 0 with overshoot), the duration, and the moment it first reaches the
 * target (the "landing", used to sync the haptic tap).
 */
export function simulateSpring(spec: SpringSpec, v0 = 0) {
  const m = spec.mass ?? 1, dt = 1 / 120
  let x = 1, v = v0, t = 0, landed = -1
  const pts: number[] = [x]
  while (t < 3) {
    const a = (-spec.stiffness * x - spec.damping * v) / m
    v += a * dt; x += v * dt; t += dt
    if (landed < 0 && x <= 0) landed = t
    pts.push(x)
    if (t > 0.2 && Math.abs(x) < 0.002 && Math.abs(v) < 0.02) break
  }
  pts[pts.length - 1] = 0
  return { pts, duration: t * 1000, landAt: (landed < 0 ? t : landed) * 1000 }
}
/** When each transfer was first drawn: a card only falls while it is new. */
const firstSeen = new Map<string, number>()
export function isFresh(id: string) {
  const now = Date.now()
  const t = firstSeen.get(id)
  if (t === undefined) { firstSeen.set(id, now); if (firstSeen.size > 200) firstSeen.delete(firstSeen.keys().next().value as string); return true }
  return now - t < 700
}
const reducedMotion = () => typeof matchMedia !== 'undefined' && matchMedia('(prefers-reduced-motion: reduce)').matches

/**
 * A file card that falls from the top of the window and lands in place with a
 * springy bounce. Only cards that are new when they mount fall; the rest are
 * drawn in place (so re-renders never replay the drop).
 */
export function DropIn({ id, fresh, children, onLand, className = '' }: { id: string; fresh: boolean; children: ReactNode; onLand?: () => void; className?: string }) {
  const ref = useRef<HTMLDivElement>(null)
  useLayoutEffect(() => {
    const el = ref.current
    if (!el || !fresh || reducedMotion() || typeof el.animate !== 'function') { if (fresh) onLand?.(); return }
    const top = el.getBoundingClientRect().top
    const dist = Math.max(160, top + 80) // from just above the window's top edge
    const { pts, duration, landAt } = simulateSpring(SPRING.drop)
    const tilt = ((id.charCodeAt(0) || 7) % 2 ? 1 : -1) * (8 + (id.length % 7))
    const step = Math.max(1, Math.floor(pts.length / 90))
    const frames: Keyframe[] = []
    for (let i = 0; i < pts.length; i += step) {
      const x = pts[i]
      // Squash a little on impact (x < 0 is the overshoot past the landing spot).
      const squash = x < 0 ? Math.min(0.12, -x * 1.6) : 0
      frames.push({
        offset: Math.min(1, i / (pts.length - 1)),
        transform: `translateY(${(-x * dist).toFixed(1)}px) rotate(${(x * tilt).toFixed(2)}deg) scale(${(1 + squash * 0.6).toFixed(3)}, ${(1 - squash).toFixed(3)})`,
        opacity: x > 0.85 ? Math.max(0, (1 - x) / 0.15) : 1,
      })
    }
    frames.push({ offset: 1, transform: 'none', opacity: 1 })
    const anim = el.animate(frames, { duration, easing: 'linear', fill: 'backwards' })
    const land = window.setTimeout(() => onLand?.(), landAt)
    return () => { clearTimeout(land); anim.cancel() }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [id])
  return <div ref={ref} className={'dropin ' + className}>{children}</div>
}

/**
 * The file's type tile; for an image with a preview, a card that flips over in
 * 3D on tap to show the picture (tap again to flip back). The flip runs on a
 * spring, and the tile grows a little so the preview is worth looking at.
 */
export function FlipTile({ name, mime, src, size = 40, big = 112, className = '' }: { name: string; mime?: string; src?: string; size?: number; big?: number; className?: string }) {
  const [flipped, setFlipped] = useState(false)
  const image = fileKind(name, mime) === 'image' && !!src
  if (!image) return <FileTypeIcon name={name} mime={mime} size={size} className={className} />
  const s = flipped ? big : size
  return (
    <button type="button" className={'flip ' + (flipped ? 'on ' : '') + className} style={{ width: s, height: s }}
      aria-pressed={flipped} aria-label={flipped ? `${name} のプレビューを閉じる` : `${name} をプレビュー`} title={flipped ? 'タップで戻す' : 'タップでプレビュー'}
      onClick={(e) => { e.stopPropagation(); e.preventDefault(); setFlipped(!flipped); haptic('file') }}>
      <span className="flip-in">
        <span className="flip-face front"><FileTypeIcon name={name} mime={mime} size={size} /><span className="flip-hint ms">flip</span></span>
        <span className="flip-face back"><img src={src} alt="" loading="lazy" draggable={false} /></span>
      </span>
    </button>
  )
}

interface Pulse { side: 'pc' | 'phone'; n: number; tone: 'ok' | 'err' }

/** Floating transfer card, shown on every page while files are moving. */
export function TransferFlight({ transfers, phoneName, onOpen }: { transfers: Transfer[]; phoneName: string; onOpen: () => void }) {
  const prev = useRef(new Map<string, Transfer['state']>())
  /** Ids of the files in the current burst (reset when a new burst starts from idle). */
  const batch = useRef(new Set<string>())
  const [pulse, setPulse] = useState<Pulse>({ side: 'phone', n: 0, tone: 'ok' })
  const [linger, setLinger] = useState<number>(0)
  const lingerRef = useRef(0)
  const [, tick] = useState(0)

  const active = transfers.filter((t) => t.state === 'active')

  const doneTimer = useRef<number | undefined>(undefined)
  useEffect(() => {
    const before = prev.current
    const wasBusy = Array.from(before.values()).includes('active')
    const next = new Map<string, Transfer['state']>()
    let started: Transfer | null = null, finished: Transfer | null = null, failed = false
    for (const t of transfers) {
      next.set(t.id, t.state)
      const was = before.get(t.id)
      if (was === undefined && t.state === 'active') started = t
      if (was === 'active' && t.state === 'done') finished = t
      if (was === 'active' && t.state === 'error') failed = true
    }
    prev.current = next
    const stillActive = transfers.some((t) => t.state === 'active')
    if (started) {
      const s0 = started as Transfer
      // Files of one send arrive one after another: a gap shorter than the
      // linger window still belongs to the same burst.
      const pendingDone = doneTimer.current !== undefined
      clearTimeout(doneTimer.current); doneTimer.current = undefined
      if (!wasBusy && !pendingDone && Date.now() > lingerRef.current) batch.current = new Set()
      for (const t of transfers) if (t.state === 'active') batch.current.add(t.id)
      haptic(!wasBusy && !pendingDone ? 'start' : 'file')
      setPulse((p) => ({ side: s0.dir === 'out' ? 'pc' : 'phone', n: p.n + 1, tone: 'ok' }))
    }
    if (finished) {
      const f = finished as Transfer
      if (stillActive) haptic('file')
      setPulse((p) => ({ side: f.dir === 'out' ? 'phone' : 'pc', n: p.n + 1, tone: 'ok' }))
    }
    if (failed) { haptic('error'); setPulse((p) => ({ ...p, n: p.n + 1, tone: 'err' })) }
    if ((finished || failed) && !stillActive) {
      const until = Date.now() + 3600
      lingerRef.current = until
      setLinger(until)
      clearTimeout(doneTimer.current)
      doneTimer.current = window.setTimeout(() => {
        doneTimer.current = undefined
        if (!failed) haptic('done')
        tick((x) => x + 1)
      }, 450)
      window.setTimeout(() => tick((x) => x + 1), 3700)
    }
  }, [transfers])
  useEffect(() => () => clearTimeout(doneTimer.current), [])

  const showLinger = !active.length && Date.now() < linger
  if (!active.length && !showLinger) return null

  const inBatch = transfers.filter((t) => batch.current.has(t.id))
  const list = inBatch.length ? inBatch : active
  const dir: 'in' | 'out' = (active[0] || list[0])?.dir || 'out'
  const total = list.reduce((a, t) => a + Math.max(t.size, 1), 0)
  const done = list.reduce((a, t) => a + (t.state === 'done' ? Math.max(t.size, 1) : Math.min(t.done, Math.max(t.size, 1))), 0)
  const pct = Math.round((done / Math.max(total, 1)) * 100)
  const current = active[0]
  const finishedCount = list.filter((t) => t.state === 'done').length
  const errors = list.filter((t) => t.state === 'error').length
  // Up to three icons in flight, cycling through the files of this batch.
  const flying = [...active, ...list.filter((t) => t.state !== 'active')].slice(0, 3)
  while (flying.length && flying.length < 3) flying.push(flying[flying.length % Math.max(1, flying.length)])

  return (
    <div className={'tflight' + (active.length ? ' live' : ' finished') + (dir === 'in' ? ' rev' : '')} role="status" aria-live="polite" onClick={onOpen}>
      <div className="tf-head">
        <QuickShareIcon size={22} tonal />
        <b>{active.length ? (dir === 'out' ? `${phoneName} に送信中` : `${phoneName} から受信中`) : errors ? '一部のファイルを送れませんでした' : '転送が完了しました'}</b>
        <span className="muted small push">{pct}%</span>
      </div>
      <div className="tf-stage">
        <div className={'tf-end' + (pulse.side === 'pc' ? ' p' + (pulse.n % 2) : '') + (pulse.tone === 'err' && pulse.side === 'pc' ? ' err' : '')}>
          <span className="tf-dev"><Icon n="laptop_chromebook" fill /></span><span className="small">この PC</span>
        </div>
        <div className="tf-lane">
          <i className="tf-track" />
          {active.length > 0 && flying.map((t, i) => (
            <span key={i + t.id} className="tf-fly" style={{ animationDelay: `${i * 0.55}s` }}>
              <FileTypeIcon name={t.name} mime={t.mime} size={30} />
            </span>
          ))}
          {!active.length && <span className="tf-check"><Icon n={errors ? 'error' : 'check_circle'} fill /></span>}
        </div>
        <div className={'tf-end' + (pulse.side === 'phone' ? ' p' + (pulse.n % 2) : '') + (pulse.tone === 'err' && pulse.side === 'phone' ? ' err' : '')}>
          <span className="tf-dev"><Icon n="smartphone" fill /></span><span className="small ellipsis">{phoneName}</span>
        </div>
      </div>
      {list.length > 0 && <div className="tf-drops" onClick={(e) => e.stopPropagation()}>
        {list.slice(0, 6).map((t) => (
          <DropIn key={t.id} id={t.id} fresh={t.dir === 'in' && isFresh(t.id)} onLand={() => { haptic('file'); setPulse((p) => ({ side: 'pc', n: p.n + 1, tone: 'ok' })) }}>
            <span className={'tf-drop' + (t.state === 'active' ? ' busy' : t.state === 'error' ? ' err' : '')} title={t.name}>
              <FlipTile name={t.name} mime={t.mime} src={t.preview || (t.dir === 'in' && t.state === 'done' ? t.url : undefined)} size={36} big={96} />
            </span>
          </DropIn>
        ))}
      </div>}
      <div className="tf-foot">
        {current ? <><FileTypeIcon name={current.name} mime={current.mime} size={22} /><span className="ellipsis small">{current.name}</span>{current.src === 'gesture' && <span className="chip sm"><Icon n="swipe_up" />ジェスチャーで送信</span>}</> : <span className="small muted">{finishedCount} 件 完了{errors ? ` · ${errors} 件 失敗` : ''}</span>}
        <span className="small muted push">{list.length > 1 ? `${Math.min(finishedCount + 1, list.length)} / ${list.length}` : ''}</span>
      </div>
      <div className="progress"><i style={{ width: pct + '%' }} /></div>
    </div>
  )
}
