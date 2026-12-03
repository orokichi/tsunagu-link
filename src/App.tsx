import { useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react'
import { link, APP_VERSION } from './link'
import type { Notif, Photo, Transfer, State } from './link'
import { applyTheme } from './theme'
import { Icon, QuickShareIcon } from './icons'
import { DropIn, FileTypeIcon, FlipTile, TransferFlight, haptic, isFresh } from './transfer'
export { Icon, QuickShareIcon }

/**
 * Quick Link (Web) — one app shell in the ChromeOS system style:
 * a top app bar with search (drawn into the title bar when installed with
 * Window Controls Overlay), a left navigation list with a pill highlight, and
 * one page at a time on the right. Every feature lives in exactly one place:
 *
 *   ホーム            device status, quick controls, recent activity
 *   通知 / メッセージ / 通話          communication
 *   写真 / Quick Share / スマホのファイル / クリップボード   files
 *   探す                              the phone itself
 *   設定              connection, notifications on this PC, pairing, about
 */

const APK_URL = 'https://github.com/orokichi/tsunagu-link/releases/latest'
const useLink = () => useSyncExternalStore(link.subscribe, link.get)

type View = 'home' | 'notifs' | 'messages' | 'calls' | 'photos' | 'share' | 'explorer' | 'clip' | 'find' | 'settings'
interface NavItem { key: View; label: string; icon: string; section?: string }
const NAV: NavItem[] = [
  { key: 'home', label: 'ホーム', icon: 'home' },
  { key: 'notifs', label: '通知', icon: 'notifications' },
  { key: 'messages', label: 'メッセージ', icon: 'chat' },
  { key: 'calls', label: '通話', icon: 'call' },
  { key: 'photos', label: '写真', icon: 'photo_library', section: 'ファイル' },
  { key: 'share', label: 'Quick Share', icon: 'share', section: 'ファイル' },
  { key: 'explorer', label: 'スマホのファイル', icon: 'folder_open', section: 'ファイル' },
  { key: 'clip', label: 'クリップボード', icon: 'content_paste', section: 'ファイル' },
  { key: 'find', label: '探す', icon: 'location_on', section: 'デバイス' },
]
const SETTINGS: NavItem = { key: 'settings', label: '設定', icon: 'settings' }
const ALL_VIEWS: View[] = [...NAV.map((n) => n.key), 'settings']
// Old links and PWA shortcuts (?view=files) keep working.
const ALIASES: Record<string, View> = { files: 'share', quickai: 'home', remote: 'home' }

/* ---------- small helpers ---------- */
const fmtSize = (b: number) => (b < 1024 ? b + ' B' : b < 1048576 ? (b / 1024).toFixed(0) + ' KB' : b < 1073741824 ? (b / 1048576).toFixed(1) + ' MB' : (b / 1073741824).toFixed(1) + ' GB')
const fmtTime = (t: number) => {
  const d = new Date(t), now = new Date()
  return d.toDateString() === now.toDateString() ? d.toLocaleTimeString('ja-JP', { hour: '2-digit', minute: '2-digit' }) : d.toLocaleDateString('ja-JP', { month: 'short', day: 'numeric' })
}
const fmtDur = (s: number) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, '0')}`
const TRANSPORT: Record<string, { label: string; icon: string }> = {
  lan: { label: 'Wi-Fi LAN 直接', icon: 'wifi' },
  'relay-wifi': { label: '中継（Wi-Fi 経由）', icon: 'cloud_sync' },
  'relay-mobile': { label: '中継（モバイル通信）', icon: 'signal_cellular_alt' },
  relay: { label: '中継（クラウド）', icon: 'cloud' },
  usb: { label: 'USB ケーブル', icon: 'usb' },
  none: { label: '未接続', icon: 'link_off' },
}
const viaLabel = (via?: string) => via === 'lan' ? '同じネットワークで直接接続' : via === 'usb' ? 'USB ケーブルで接続' : via === 'cloud' ? 'クラウド経由で接続' : '未接続'
const viaIcon = (via?: string) => via === 'lan' ? 'wifi' : via === 'usb' ? 'usb' : via === 'cloud' ? 'cloud' : 'link_off'

function useMedia(q: string) {
  const [m, setM] = useState(() => matchMedia(q).matches)
  useEffect(() => { const mq = matchMedia(q); const f = () => setM(mq.matches); mq.addEventListener('change', f); f(); return () => mq.removeEventListener('change', f) }, [q])
  return m
}

export function Progress({ value }: { value: number }) {
  const pct = Math.max(0, Math.min(1, value)) * 100
  return <div className="progress" role="progressbar" aria-valuenow={Math.round(pct)}><i style={{ width: pct + '%' }} /></div>
}
const Empty = ({ icon, text, children }: { icon: string; text: string; children?: React.ReactNode }) =>
  <div className="empty"><Icon n={icon} /><span>{text}</span>{children}</div>
const Avatar = ({ icon, img, letter, tone = '' }: { icon?: string; img?: string | null; letter?: string; tone?: string }) =>
  <div className={'avatar ' + tone}>{img ? <img src={'data:image/png;base64,' + img} alt="" /> : letter ? <span>{letter}</span> : <Icon n={icon || 'circle'} />}</div>
const PageHead = ({ title, sub, children }: { title: string; sub?: string; children?: React.ReactNode }) => (
  <header className="page-h">
    <div className="page-h-text"><h1 className="page-title">{title}</h1>{sub && <p className="muted small">{sub}</p>}</div>
    {children && <div className="page-h-actions">{children}</div>}
  </header>
)
const Notice = ({ icon, title, text, tone = '', children }: { icon: string; title: string; text?: string; tone?: string; children?: React.ReactNode }) => (
  <div className={'notice ' + tone}>
    <Icon n={icon} />
    <div className="notice-text"><b>{title}</b>{text && <p className="small">{text}</p>}</div>
    {children && <div className="notice-actions">{children}</div>}
  </div>
)

/* ---------- Pairing ---------- */
function Pairing() {
  const s = useLink()
  const [qr, setQr] = useState('')
  useEffect(() => {
    let alive = true
    // QRCode is only needed here: loaded with this screen, not at startup.
    import('qrcode').then((m) => m.default.toDataURL(link.qrText, { margin: 1, width: 480, color: { dark: '#1b1b21', light: '#ffffff' } }))
      .then((d) => { if (alive) setQr(d) }).catch(() => {})
    return () => { alive = false }
  }, [s.code, s.secret])
  return (
    <div className="page pairing">
      <section className="card pair-card">
        <div className="pair-intro">
          <img className="pair-mark" src="/icon.svg" alt="" />
          <h1 className="pair-title">スマートフォンを接続</h1>
          <p className="muted">通知・メッセージ・通話・写真・ファイルを、この PC からそのまま扱えます。</p>
          <ol className="steps">
            <li><span>1</span><div><b>Android に Quick Link を入れる</b><a className="btn tonal" href={APK_URL} target="_blank" rel="noreferrer"><Icon n="android" />APK をダウンロード</a></div></li>
            <li><span>2</span><div><b>同じ Wi-Fi でアプリを開く</b><span className="muted small">スマホが下の「近くのデバイス」に自動で表示されます。「接続」を押し、スマホで 1 回タップして許可します（QR・コードも使えます）</span></div></li>
            <li><span>3</span><div><b>以後は自動で接続</b><span className="muted small">同じ Wi-Fi なら自動で見つけて直接、外出先ではクラウド経由でつながります</span></div></li>
          </ol>
        </div>
        <div className="pair-code">
          {s.status === 'error' ? <Notice icon="error" tone="error" title="接続サーバーに接続できません" text={s.error} /> : <>
            <div className="qr">{qr ? <img src={qr} alt="ペアリング用 QR コード" /> : <div className="loader" />}</div>
            <div className="muted small">ペアリングコード</div>
            <div className="code">{s.code.split('').map((c, i) => <span key={i}>{c}</span>)}</div>
            <div className={'chip ' + (s.status === 'waiting' ? 'ok' : '')}><Icon n={s.status === 'waiting' ? 'radar' : 'sync'} />{s.status === 'waiting' ? 'スマートフォンからの接続を待っています' : 'サーバーに接続中…'}</div>
            <button className="btn text" onClick={() => link.regenerate()}><Icon n="refresh" />コードを作り直す</button>
          </>}
        </div>
      </section>
      <section className="card"><NearbyPanel /></section>
      <section className="card"><UsbPanel /></section>
    </div>
  )
}

/** 自動検出: phones running Quick Link on the same Wi-Fi, found without a code. */
function NearbyPanel() {
  const s = useLink()
  const p = s.pairingWith
  return (
    <div className="nearby">
      <header className="card-h"><h2 className="title-m"><Icon n="wifi_find" />近くのデバイス</h2>
        <span className={'chip sm' + (s.discovery === 'on' ? ' ok' : '')}><Icon n={s.discovery === 'on' ? 'radar' : 'sync'} />
          {s.discovery === 'on' ? '同じ Wi-Fi を検索中' : s.discovery === 'starting' ? '準備中…' : s.discovery === 'unsupported' ? '非対応のブラウザ' : '自動検出は使えません'}</span>
        <button className="icon-btn sm" aria-label="もう一度探す" title="もう一度探す" onClick={() => link.lobbyKick(true)}><Icon n="refresh" /></button>
      </header>
      {p && <Notice icon="touch_app" tone="primary" title={`${p.name} で「接続」をタップしてください`} text="スマホに確認の通知が表示されています。許可すると自動でつながります。">
        <button className="btn text" onClick={() => link.cancelPairNearby()}>キャンセル</button></Notice>}
      <div className="list">
        {s.nearby.filter((d) => d.role === 'phone').map((d) => (
          <div key={d.id} className="row-item">
            <Avatar icon="smartphone" tone="primary" />
            <div className="row-body"><b className="ellipsis">{d.name}</b><span className="muted small ellipsis">{d.model || 'Android'} · Quick Link</span></div>
            <button className="btn filled" disabled={!!p} onClick={() => link.pairNearby(d.id)}><Icon n="link" />接続</button>
          </div>
        ))}
        {!s.nearby.some((d) => d.role === 'phone') && <p className="muted small pad">同じ Wi-Fi でスマホの Quick Link アプリ（v1.7.0 以降）を開くと、ここに表示されます。ペアリング済みのスマホは自動で再接続します。</p>}
      </div>
    </div>
  )
}

/** USB cable connection (pairing screen and 設定). The browser is the ADB host:
 *  no adb on the PC and no network needed. */
function UsbPanel() {
  const s = useLink()
  const on = s.via === 'usb'
  return (
    <div className="usb">
      <div className="row-item">
        <Avatar icon="usb" tone={on ? 'primary' : ''} />
        <div className="row-body"><b>USB ケーブルで接続{on && <span className="chip ok sm">接続中</span>}</b>
          <span className="muted small">Wi-Fi やモバイル通信がなくても、ケーブルだけですべての機能を使えます。</span></div>
        {on
          ? <button className="btn text" onClick={() => link.disconnectUsb()}><Icon n="usb_off" />解除</button>
          : <button className="btn tonal" disabled={s.usbBusy || !s.usbSupported} onClick={() => link.connectUsb()}><Icon n="usb" />{s.usbBusy ? '接続中…' : 'USB で接続'}</button>}
      </div>
      {s.usbMessage && <p className={'small ' + (on ? 'ok-text' : 'muted')}>{s.usbMessage}</p>}
      {!s.usbSupported && <p className="muted small">このブラウザは USB 接続に対応していません（Chrome / Edge で開いてください）。</p>}
      {!on && s.usbSupported && (
        <details className="disclosure"><summary>はじめて使うときの準備</summary>
          <ol className="small muted">
            <li>スマホの「設定」→「デバイス情報」→「ビルド番号」を 7 回タップ</li>
            <li>「開発者向けオプション」→「USB デバッグ」をオンにして、ケーブルで PC とつなぐ</li>
            <li>「USB で接続」を押してスマホを選び、スマホの「USB デバッグを許可しますか？」で「許可」</li>
          </ol>
        </details>
      )}
    </div>
  )
}

/* 「スマホを鳴らす」: click = sound, right-click / long-press = vibrate. */
function RingButton({ className = 'btn tonal' }: { className?: string }) {
  const timer = useRef<number | undefined>(undefined)
  const suppressUntil = useRef(0)
  const vibrate = () => { suppressUntil.current = Date.now() + 800; link.send({ t: 'vibrate', on: true }); link.toast('スマホを振動させています') }
  const clear = () => { if (timer.current) { clearTimeout(timer.current); timer.current = undefined } }
  return (
    <button className={className} title="クリックで音を鳴らす／右クリック・長押しで振動"
      onClick={() => { if (Date.now() < suppressUntil.current) return; link.send({ t: 'ring', on: true }) }}
      onContextMenu={(e) => { e.preventDefault(); clear(); vibrate() }}
      onPointerDown={() => { clear(); timer.current = window.setTimeout(vibrate, 600) }}
      onPointerUp={clear} onPointerLeave={clear} onPointerCancel={clear}>
      <Icon n="ring_volume" />鳴らす
    </button>
  )
}

/* ---------- Closed-window notifications (Web Push) ---------- */
/** The one place that asks to turn on notifications for this PC. Shown on the
 *  home page and the notifications page until push is on. */
function PushBanner() {
  const s = useLink()
  const perm = typeof Notification !== 'undefined' ? Notification.permission : 'denied'
  if (s.pushState === 'on' || s.pushState === 'unsupported') return null
  if (s.pushState === 'blocked' || perm === 'denied') return (
    <Notice icon="notifications_off" tone="warn" title="この PC で通知がブロックされています"
      text="アドレスバー左のアイコン（サイト設定）→「通知」を「許可」にすると、スマホの通知が届くようになります。" />
  )
  return (
    <Notice icon="notifications_active" tone="primary" title="スマホの通知をこの PC で受け取る"
      text="Quick Link のウィンドウを閉じていても、スマホに届いた通知が PC の通知として表示されます。">
      <button className="btn filled" disabled={s.pushState === 'busy'} onClick={() => link.enablePush()}>
        <Icon n="notifications_active" />{s.pushState === 'busy' ? '設定中…' : s.pushState === 'error' ? 'もう一度試す' : 'オンにする'}
      </button>
    </Notice>
  )
}

function pushResultText(r?: State['pushLast']) {
  if (!r) return '未送信'
  const t = new Date(r.time).toLocaleString('ja-JP', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' })
  if (r.status >= 200 && r.status < 300) return `${t} に送信（成功）`
  if (r.status < 0) return `${t} に送信失敗（スマホの通信エラー）`
  if (r.status === 403) return `${t} に送信失敗（鍵の不一致。再登録します）`
  if (r.status === 404 || r.status === 410) return `${t} に送信失敗（登録の期限切れ。再登録します）`
  return `${t} に送信失敗（HTTP ${r.status}）`
}

/* ---------- Home ---------- */
function batteryIcon(pct: number, charging: boolean, powerSave: boolean) {
  if (powerSave) return 'battery_saver'
  const p = Math.max(0, Math.min(100, pct))
  if (charging) return p >= 95 ? 'battery_charging_full' : p >= 85 ? 'battery_charging_90' : p >= 70 ? 'battery_charging_80'
    : p >= 55 ? 'battery_charging_60' : p >= 40 ? 'battery_charging_50' : p >= 25 ? 'battery_charging_30' : 'battery_charging_20'
  return p >= 96 ? 'battery_full' : `battery_${Math.min(6, Math.round((p / 100) * 6))}_bar`
}

function Gauge({ pct, charging, powerSave }: { pct: number | null; charging: boolean; powerSave?: boolean | null }) {
  const r = 52, c = 2 * Math.PI * r, v = Math.max(0, Math.min(1, (pct ?? 0) / 100))
  const icon = pct == null ? 'battery_unknown' : batteryIcon(pct, charging, powerSave === true)
  const title = pct == null ? 'バッテリー残量を取得していません' : `バッテリー ${pct}%${charging ? '（充電中）' : ''}${powerSave ? '・バッテリーセーバー オン' : ''}`
  return (
    <div className={'gauge' + (charging ? ' charging' : '') + (powerSave ? ' saver' : '') + (pct != null && v <= 0.15 ? ' low' : '')} role="img" aria-label={title} title={title}>
      <svg viewBox="0 0 128 128"><circle className="g-track" cx="64" cy="64" r={r} /><circle className="g-fill" cx="64" cy="64" r={r} strokeDasharray={`${c * v} ${c}`} /></svg>
      <div className="g-in"><Icon n={icon} fill /><b>{pct == null ? '—' : pct + '%'}</b></div>
    </div>
  )
}

const Stat = ({ icon, label, value, meter }: { icon: string; label: string; value: string; meter?: number }) => (
  <div className="stat"><Icon n={icon} /><div><div className="muted small">{label}</div><b>{value}</b>{meter !== undefined && <Progress value={meter} />}</div></div>
)

function Home({ go }: { go: (v: View) => void }) {
  const s = useLink()
  const i = s.info
  const [url, setUrl] = useState('')
  return (
    <div className="page">
      <PageHead title="ホーム" sub={s.device ? `${s.device.name} と接続中` : undefined} />
      <PushBanner />
      <div className="dash">
        <section className="card device-card">
          <div className="device-main">
            <Gauge pct={i ? i.battery : null} charging={!!i?.charging} powerSave={i?.powerSave} />
            <div className="device-text">
              <h2 className="title-l">{s.device?.name}</h2>
              <div className="muted">{s.device?.model} · Android {s.device?.android}</div>
              <div className="chips">
                <span className="chip ok"><Icon n={TRANSPORT[link.transport()].icon} />{TRANSPORT[link.transport()].label}</span>
                {i?.net && <span className="chip"><Icon n="signal_cellular_alt" />{i.carrier ? `${i.carrier} · ` : ''}{i.net}</span>}
                {i?.ringer && <span className="chip"><Icon n={s.sys?.ringer === 'silent' ? 'notifications_off' : s.sys?.ringer === 'vibrate' ? 'vibration' : 'notifications_active'} />{i.ringer}</span>}
              </div>
            </div>
          </div>
          {i && <Stat icon="hard_drive" label="空き容量" value={`${fmtSize(i.storageFree)} / ${fmtSize(i.storageTotal)}`} meter={1 - i.storageFree / Math.max(1, i.storageTotal)} />}
          <div className="action-row">
            <RingButton />
            <label className="btn tonal"><QuickShareIcon size={18} />ファイルを送る<input type="file" multiple hidden onChange={(e) => { if (e.target.files?.length) { link.sendFiles(e.target.files); go('share') } e.target.value = '' }} /></label>
            <button className="btn tonal" onClick={() => link.pushClipboard(true)}><Icon n="content_paste_go" />クリップボードを送る</button>
          </div>
          <WifiForce compact />
          <form className="field-row" onSubmit={(e) => { e.preventDefault(); if (url) { link.send({ t: 'open_url', url: /^https?:/.test(url) ? url : 'https://' + url }); setUrl(''); link.toast('スマホでリンクを開きました') } }}>
            <Icon n="link" /><input placeholder="スマホで開くリンク" value={url} onChange={(e) => setUrl(e.target.value)} />
            <button className="icon-btn" aria-label="スマホで開く" disabled={!url}><Icon n="send" /></button>
          </form>
        </section>

        <PhoneControls />

        <section className="card">
          <header className="card-h"><h2 className="title-m">最近の通知</h2><button className="btn text" onClick={() => go('notifs')}>すべて表示</button></header>
          <div className="list">
            {s.notifs.slice(0, 5).map((n) => <NotifRow key={n.key} n={n} compact />)}
            {!s.notifs.length && <Empty icon="notifications_none" text="通知はありません" />}
          </div>
        </section>

        <section className="card">
          <header className="card-h"><h2 className="title-m">最近の写真</h2><button className="btn text" onClick={() => go('photos')}>すべて表示</button></header>
          <div className="strip">{s.photos.slice(0, 12).map((p) => <Thumb key={p.id} p={p} />)}</div>
          {!s.photos.length && <Empty icon="photo_library" text="写真へのアクセスを許可すると表示されます" />}
        </section>
      </div>
    </div>
  )
}

/** Quick settings + now playing + volume: everything that changes the phone's state. */
function PhoneControls() {
  const s = useLink()
  const sys = s.sys, m = s.media
  const ringer = sys?.ringer || 'normal'
  const [drag, setDrag] = useState<number | null>(null)
  const vol = drag ?? sys?.vol ?? 0
  const max = sys?.volMax || 15
  return (
    <section className="card controls-card">
      <header className="card-h"><h2 className="title-m">スマホのコントロール</h2>{!sys && <span className="muted small">アプリを更新すると使えます</span>}</header>
      <div className="tiles">
        <Tile icon="screen_rotation" label="自動回転" on={!!sys?.rotate} state={sys?.rotate == null ? '—' : sys.rotate ? 'オン' : 'オフ'}
          disabled={!sys || !sys.canWrite} onClick={() => link.setSys({ key: 'rotate', on: !sys?.rotate })} />
        <Tile icon={sys?.dnd ? 'do_not_disturb_on' : 'do_not_disturb_off'} label="サイレント" on={!!sys?.dnd} state={sys?.dnd ? 'オン' : 'オフ'}
          disabled={!sys || !sys.dndAccess} onClick={() => link.setSys({ key: 'dnd', on: !sys?.dnd })} />
      </div>
      <div className="seg" role="radiogroup" aria-label="着信モード">
        {([['normal', '着信音', 'notifications_active'], ['vibrate', 'バイブ', 'vibration'], ['silent', 'ミュート', 'notifications_off']] as const).map(([k, l, ic]) => (
          <button key={k} role="radio" aria-checked={ringer === k} className={ringer === k ? 'on' : ''} disabled={!sys || ((k === 'silent' || ringer === 'silent') && !sys.dndAccess)}
            onClick={() => link.setSys({ key: 'ringer', mode: k })}><Icon n={ic} fill={ringer === k} />{l}</button>
        ))}
      </div>
      {sys && (
        <div className="volume">
          <button className="icon-btn" title={sys.muted ? 'ミュート解除' : 'ミュート'} onClick={() => link.setSys({ key: 'mute', on: !sys.muted })}><Icon n={sys.muted || vol === 0 ? 'volume_off' : vol < max / 2 ? 'volume_down' : 'volume_up'} /></button>
          <input type="range" className="slider" min={sys.volMin ?? 0} max={max} step={1} value={sys.muted ? 0 : vol} aria-label="メディアの音量"
            style={{ '--p': ((sys.muted ? 0 : vol) / max) * 100 + '%' } as React.CSSProperties}
            onChange={(e) => { const v = +e.target.value; setDrag(v); link.setSys({ key: 'vol', value: v }) }}
            onPointerUp={() => setDrag(null)} onKeyUp={() => setDrag(null)} onBlur={() => setDrag(null)} />
          <span className="vol-num">{sys.muted ? 0 : vol}</span>
        </div>
      )}
      {m ? (
        <div className={'media' + (m.playing ? ' playing' : '')}>
          <div className="art">{m.art ? <img src={'data:image/jpeg;base64,' + m.art} alt="" /> : <Icon n="music_note" />}</div>
          <div className="media-meta"><span className="muted small">{m.app}</span><b>{m.title}</b><span className="muted small">{m.artist}</span>
            <Progress value={m.duration ? (m.position || 0) / m.duration : 0} /></div>
          <div className="media-ctl">
            <button className="icon-btn" aria-label="前へ" onClick={() => link.send({ t: 'media_cmd', cmd: 'prev' })}><Icon n="skip_previous" fill /></button>
            <button className="icon-btn filled" aria-label={m.playing ? '一時停止' : '再生'} onClick={() => link.send({ t: 'media_cmd', cmd: m.playing ? 'pause' : 'play' })}><Icon n={m.playing ? 'pause' : 'play_arrow'} fill /></button>
            <button className="icon-btn" aria-label="次へ" onClick={() => link.send({ t: 'media_cmd', cmd: 'next' })}><Icon n="skip_next" fill /></button>
          </div>
        </div>
      ) : <p className="muted small media-none"><Icon n="music_off" />再生中のメディアはありません</p>}
      {sys && !sys.canWrite && <PermHint text="自動回転には、スマホで「システム設定の変更」の許可が必要です" onClick={() => link.sysPerm('write_settings')} />}
      {sys && !sys.dndAccess && <PermHint text="サイレント・ミュートには、スマホで「サイレントモードへのアクセス」の許可が必要です" onClick={() => link.sysPerm('dnd')} />}
    </section>
  )
}
const Tile = ({ icon, label, state, on, disabled, onClick }: { icon: string; label: string; state: string; on: boolean; disabled?: boolean; onClick: () => void }) => (
  <button className={'tile' + (on ? ' on' : '')} disabled={disabled} onClick={onClick} aria-pressed={on}>
    <Icon n={icon} fill={on} /><span className="tile-text"><b>{label}</b><span className="small">{disabled ? '未許可' : state}</span></span>
  </button>
)
const PermHint = ({ text, onClick }: { text: string; onClick: () => void }) => (
  <div className="perm-hint"><Icon n="lock" /><span className="small">{text}</span><button className="btn text" onClick={onClick}>スマホで許可</button></div>
)

/* ---------- Notifications ---------- */
function NotifRow({ n, compact, autoReply, onOpen, selected }: { n: Notif; compact?: boolean; autoReply?: boolean; onOpen?: () => void; selected?: boolean }) {
  const [reply, setReply] = useState<string | null>(null)
  useEffect(() => { if (autoReply) { if (n.reply) setReply(''); link.clearFocusNotif() } }, [autoReply])
  return (
    <div className={'row-item notif' + (selected ? ' sel' : '') + (onOpen ? ' clickable' : '')} onClick={onOpen}>
      <Avatar img={n.icon} icon="notifications" />
      <div className="row-body">
        <span className="muted small">{n.app} · {fmtTime(n.time)}</span>
        <b>{n.title}</b><p className={compact || onOpen ? 'clamp' : ''}>{n.text}</p>
        {!compact && !onOpen && (n.reply || !!n.actions?.length) && <div className="chips">
          {n.reply && <button className="chip-btn" onClick={() => setReply('')}><Icon n="reply" />返信</button>}
          {n.actions?.map((a, i) => <button key={i} className="chip-btn" onClick={() => link.send({ t: 'notif_action', key: n.key, index: i })}>{a}</button>)}
        </div>}
        {reply !== null && <form className="field-row" onSubmit={(e) => { e.preventDefault(); if (reply) { link.send({ t: 'notif_reply', key: n.key, text: reply }); setReply(null); link.toast('返信しました') } }}>
          <input autoFocus value={reply} onChange={(e) => setReply(e.target.value)} placeholder="返信を入力" /><button className="icon-btn filled" aria-label="送信"><Icon n="send" /></button></form>}
      </div>
      <button className="icon-btn" aria-label="消去" title="消去" onClick={(e) => { e.stopPropagation(); link.dismissNotif(n.key) }}><Icon n="close" /></button>
    </div>
  )
}
function NotifDetail({ n }: { n: Notif }) {
  const [reply, setReply] = useState('')
  return (
    <div className="detail" key={n.key}>
      <div className="detail-head">
        <Avatar img={n.icon} icon="notifications" tone="lg" />
        <div><b>{n.app}</b><div className="muted small">{new Date(n.time).toLocaleString('ja-JP')}</div></div>
        <button className="icon-btn" title="消去" onClick={() => link.dismissNotif(n.key)}><Icon n="delete" /></button>
      </div>
      <h2 className="title-l">{n.title}</h2>
      <p className="detail-body">{n.text}</p>
      {!!n.actions?.length && <div className="chips">{n.actions.map((a, i) => <button key={i} className="chip-btn" onClick={() => link.send({ t: 'notif_action', key: n.key, index: i })}>{a}</button>)}</div>}
      {n.reply && <form className="composer" onSubmit={(e) => { e.preventDefault(); if (reply) { link.send({ t: 'notif_reply', key: n.key, text: reply }); setReply(''); link.toast('返信しました') } }}>
        <input autoFocus value={reply} onChange={(e) => setReply(e.target.value)} placeholder={`${n.app} に返信`} /><button className="icon-btn filled" aria-label="送信"><Icon n="send" fill /></button></form>}
    </div>
  )
}
function Notifs() {
  const s = useLink()
  const wide = useMedia('(min-width: 1040px)')
  const [sel, setSel] = useState<string | null>(null)
  useEffect(() => { if (s.focusNotif && wide) { setSel(s.focusNotif); link.clearFocusNotif() } }, [s.focusNotif, wide])
  const cur = s.notifs.find((n) => n.key === sel) || (wide ? s.notifs[0] : undefined)
  const none = <Empty icon="notifications_none" text="通知はありません" />
  return (
    <div className="page">
      <PageHead title="通知" sub={s.notifs.length ? `${s.notifs.length} 件` : undefined}>
        <button className="btn tonal" disabled={!s.notifs.length} onClick={() => link.dismissNotif('*')}><Icon n="clear_all" />すべて消去</button>
      </PageHead>
      <PushBanner />
      {s.notifsError === 'off' && <Notice icon="notifications_off" tone="warn" title="スマホの「通知へのアクセス」がオフです" text="スマホの「設定」→「通知」→「通知へのアクセス」で Quick Link をオンにしてください。">
        <button className="btn filled" onClick={() => link.permOpen('listener')}>スマホで許可</button></Notice>}
      {wide ? (
        <div className="two-pane">
          <div className="card list scroll">{s.notifs.map((n) => <NotifRow key={n.key} n={n} onOpen={() => setSel(n.key)} selected={cur?.key === n.key} />)}{!s.notifs.length && none}</div>
          <div className="card">{cur ? <NotifDetail n={cur} /> : <Empty icon="notifications" text="通知を選択してください" />}</div>
        </div>
      ) : <div className="card list">{s.notifs.map((n) => <NotifRow key={n.key} n={n} autoReply={s.focusNotif === n.key} />)}{!s.notifs.length && none}</div>}
    </div>
  )
}

/* ---------- Messages ---------- */
function Messages({ open }: { open?: string }) {
  const s = useLink()
  const [sel, setSel] = useState<string | null>(null)
  const [text, setText] = useState('')
  const [to, setTo] = useState('')
  useEffect(() => { if (open) { setSel(open); link.openThread(open) } }, [open])
  const th = s.threads.find((t) => t.id === sel)
  const msgs = sel ? s.sms[sel] || [] : []
  const err = sel && sel !== 'new' ? s.smsError[sel] : undefined
  const busy = sel && sel !== 'new' ? s.smsBusy[sel] : false
  const more = sel && sel !== 'new' ? s.smsMore[sel] : false
  const end = useRef<HTMLDivElement>(null)
  useEffect(() => { end.current?.scrollIntoView({ block: 'end' }) }, [msgs.length, sel])
  useEffect(() => () => link.clearWatch(), [])
  const send = (e: React.FormEvent) => {
    e.preventDefault(); const addr = th ? th.address : to
    if (!text || !addr) return
    link.sendSms(addr, text, sel); setText('')
  }
  return (
    <div className={'page split' + (sel ? ' has-sel' : '')}>
      <section className="card list scroll threads">
        <header className="card-h"><h1 className="page-title">メッセージ</h1><button className="btn tonal" onClick={() => setSel('new')}><Icon n="edit_square" />新規</button></header>
        {s.threadsError && <Notice icon="error" tone="warn" title={s.threadsError === 'permission' ? 'メッセージへのアクセスが許可されていません' : 'メッセージを読み込めませんでした'}
          text={s.threadsError === 'permission' ? 'スマホの Quick Link →「連携する機能」→「メッセージ (SMS)」から許可してください。' : s.threadsError} />}
        {s.threads.map((t) => (
          <button key={t.id} className={'row-item clickable' + (sel === t.id ? ' sel' : '') + ((t.unreadCount || 0) > 0 ? ' unread' : '')} onClick={() => { setSel(t.id); link.openThread(t.id) }}>
            <Avatar letter={(t.name || t.address).slice(0, 1)} tone="letter" />
            <div className="row-body"><div className="row-line"><b>{t.name || t.address}</b>{t.kind === 'rcs' && <span className="chip sm">RCS</span>}{t.kind === 'mms' && <span className="chip sm">MMS</span>}<span className="muted small push">{fmtTime(t.time)}</span></div>
              <p className="muted clamp">{t.snippet}</p></div>
            {(t.unreadCount || 0) > 0 && <span className="badge">{t.unreadCount}</span>}
          </button>
        ))}
        {!s.threads.length && !s.threadsError && <Empty icon="sms" text="会話はありません" />}
      </section>
      <section className="card convo">
        {sel ? <>
          <header className="convo-h">
            <button className="icon-btn back" title="戻る" onClick={() => { setSel(null); link.clearWatch() }}><Icon n="arrow_back" /></button>
            {sel === 'new' ? <input className="to" placeholder="宛先の電話番号" value={to} onChange={(e) => setTo(e.target.value)} />
              : <div className="convo-title"><b>{th?.name || th?.address}</b><span className="muted small">{th?.address}{th?.kind === 'rcs' ? ' · RCS' : th?.kind === 'mms' ? ' · MMS' : ''}</span></div>}
            {th && <button className="icon-btn" title="発信" onClick={() => link.send({ t: 'dial', number: th.address })}><Icon n="call" /></button>}
          </header>
          <div className="bubbles">
            {more && <div className="center"><button className="btn text" disabled={busy} onClick={() => sel && link.loadOlder(sel)}><Icon n="history" />{busy ? '読み込み中…' : '以前のメッセージ'}</button></div>}
            {err && <Notice icon="error" tone="warn" title="メッセージを読み込めませんでした" text={err}><button className="btn tonal" onClick={() => sel && link.retryThread(sel)}>再試行</button></Notice>}
            {msgs.map((m) => <div key={m.id} className={'bubble' + (m.mine ? ' mine' : '')}>{m.body}<span>{fmtTime(m.time)}</span></div>)}
            {!msgs.length && !err && <Empty icon="forum" text={busy ? '読み込み中…' : 'メッセージはありません'} />}
            <div ref={end} />
          </div>
          <form className="composer" onSubmit={send}><input placeholder={th?.kind === 'rcs' || th?.kind === 'mms' ? 'メッセージ（SMS として送信）' : 'メッセージを入力'} value={text} onChange={(e) => setText(e.target.value)} /><button className="icon-btn filled" aria-label="送信"><Icon n="send" fill /></button></form>
        </> : <Empty icon="forum" text="会話を選択してください" />}
      </section>
    </div>
  )
}

/* ---------- Calls ---------- */
function Calls() {
  const s = useLink()
  const [num, setNum] = useState('')
  const keys = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '*', '0', '#']
  const typeIcon = (t: number) => (t === 1 ? ['call_received', 'in'] : t === 2 ? ['call_made', 'out'] : t === 3 || t === 5 ? ['call_missed', 'miss'] : ['call', ''])
  return (
    <div className="page split always">
      <section className="card list scroll">
        <header className="card-h"><h1 className="page-title">通話</h1></header>
        {s.calls.map((c, i) => { const [ic, cl] = typeIcon(c.type); return (
          <div key={i} className="row-item">
            <Avatar icon={ic} tone={'call ' + cl} />
            <div className="row-body"><div className="row-line"><b>{c.name || c.number}</b><span className="muted small push">{fmtTime(c.time)}</span></div><p className="muted small">{c.name ? c.number + ' · ' : ''}{c.duration ? fmtDur(c.duration) : '—'}</p></div>
            <button className="icon-btn" title="発信" onClick={() => link.send({ t: 'dial', number: c.number })}><Icon n="call" /></button>
          </div>) })}
        {!s.calls.length && <Empty icon="call_log" text="通話履歴へのアクセスを許可すると表示されます" />}
      </section>
      <section className="card dialer">
        <div className="dial-num">{num || <span className="muted">番号を入力</span>}</div>
        <div className="keys">{keys.map((k) => <button key={k} className="key" onClick={() => setNum(num + k)}>{k}</button>)}</div>
        <div className="dial-row">
          <span />
          <button className="call-btn" aria-label="発信" onClick={() => num && link.send({ t: 'dial', number: num })}><Icon n="call" fill /></button>
          <button className="icon-btn" aria-label="1 文字消す" onClick={() => setNum(num.slice(0, -1))}><Icon n="backspace" /></button>
        </div>
        <p className="muted small center">スマホから発信し、通話はスマホで行います</p>
      </section>
    </div>
  )
}

/* ---------- Photos ---------- */
function Thumb({ p, onOpen, sel }: { p: Photo; onOpen?: (p: Photo) => void; sel?: boolean }) {
  return (
    <button className={'thumb' + (sel ? ' sel' : '')} onClick={() => (onOpen ? onOpen(p) : link.send({ t: 'photo_get', id: p.id }))} title={p.name}>
      <img src={'data:image/jpeg;base64,' + p.thumb} alt={p.name} loading="lazy" />
      {p.video && <span className="thumb-badge"><Icon n="play_arrow" fill />{p.duration ? fmtDur(p.duration / 1000) : ''}</span>}
    </button>
  )
}
function PhotoDetail({ p, onClose }: { p: Photo; onClose?: () => void }) {
  return (
    <div className="viewer" onClick={(e) => e.stopPropagation()}>
      <img src={'data:image/jpeg;base64,' + p.thumb} alt="" />
      <div className="viewer-bar"><div><b>{p.name}</b><div className="muted small">{new Date(p.time).toLocaleString('ja-JP')} · {fmtSize(p.size)}{p.video ? ' · 動画' : ''}</div></div>
        <button className="btn filled" onClick={() => { link.send({ t: 'photo_get', id: p.id }); onClose?.(); link.toast('PC に転送しています…') }}><Icon n="download" />PC に保存</button></div>
    </div>
  )
}
function Photos() {
  const s = useLink()
  const wide = useMedia('(min-width: 1200px)')
  const [filter, setFilter] = useState<'all' | 'img' | 'vid'>('all')
  const [open, setOpen] = useState<Photo | null>(null)
  const list = s.photos.filter((p) => filter === 'all' || (filter === 'vid' ? p.video : !p.video))
  const cur = open || (wide ? list[0] : null)
  return (
    <div className="page">
      <PageHead title="写真">
        <div className="seg sm">{([['all', 'すべて'], ['img', '写真'], ['vid', '動画']] as const).map(([k, l]) => <button key={k} className={filter === k ? 'on' : ''} onClick={() => setFilter(k)}>{l}</button>)}</div>
        <button className="icon-btn" title="更新" onClick={() => link.getPhotos(true)}><Icon n="refresh" /></button>
      </PageHead>
      <div className={wide ? 'two-pane photos' : ''}>
        <div>
          <div className="gallery">{list.map((p) => <Thumb key={p.id} p={p} onOpen={setOpen} sel={wide && cur?.id === p.id} />)}</div>
          {!s.photos.length && <Empty icon="photo_library" text="写真と動画へのアクセスを許可すると表示されます" />}
          {s.photosMore && <div className="center"><button className="btn tonal" onClick={() => link.getPhotos(false)}>さらに読み込む</button></div>}
        </div>
        {wide && cur && <div className="card sticky"><PhotoDetail p={cur} /></div>}
      </div>
      {!wide && open && <div className="scrim" onClick={() => setOpen(null)}><PhotoDetail p={open} onClose={() => setOpen(null)} /></div>}
    </div>
  )
}

/* ---------- Quick Share ---------- */
function TransferRow({ t }: { t: Transfer }) {
  return (
    <DropIn id={t.id} fresh={t.dir === 'in' && t.state === 'active' && isFresh(t.id)} onLand={() => haptic('file')}><div className="row-item transfer-row">
      <span className="ftype-wrap"><FlipTile name={t.name} mime={t.mime} src={t.preview || (t.dir === 'in' && t.state === 'done' ? t.url : undefined)} size={40} big={120} /><span className={'ft-dir' + (t.dir === 'in' ? ' in' : '')}><Icon n={t.dir === 'in' ? 'south_west' : 'north_east'} /></span></span>
      <div className="row-body"><div className="row-line"><b className="ellipsis">{t.name}</b><span className="muted small push">{t.state === 'error' ? '失敗' : t.state === 'done' ? fmtSize(t.size) : `${Math.round((t.done / Math.max(t.size, 1)) * 100)}%`}</span></div>
        {t.state === 'active' ? <Progress value={t.done / Math.max(t.size, 1)} /> : <span className="muted small">{t.dir === 'in' ? 'スマホ → PC' : 'PC → スマホ（ダウンロード/Tsunagu）'}</span>}</div>
      {t.url && <a className="icon-btn" href={t.url} download={t.name} title="保存"><Icon n="save" /></a>}
    </div></DropIn>
  )
}
function Share() {
  const s = useLink()
  const [text, setText] = useState('')
  const [picked, setPicked] = useState<File[]>([])
  const sending = s.transfers.filter((t) => t.state === 'active' && t.dir === 'out')
  const pct = sending.length ? Math.round((sending.reduce((a, t) => a + t.done / Math.max(t.size, 1), 0) / sending.length) * 100) : 0
  return (
    <div className="page">
      <PageHead title="Quick Share" sub={`${s.device?.name || 'スマートフォン'} とファイルやテキストをやり取りします`}>
        {s.transfers.length > 0 && <button className="btn text" onClick={() => link.clearTransfers()}>履歴を消去</button>}
      </PageHead>
      <div className="two-pane even">
        <div className="col">
          <label className={'card dropzone' + (sending.length ? ' sending' : '')}>
            <span className="dz-mark"><QuickShareIcon size={36} /></span>
            <b>{sending.length ? `送信中… ${pct}%` : 'ファイルを選択、またはここにドロップ'}</b>
            <span className="muted small">スマホの「ダウンロード/Tsunagu」に保存されます</span>
            <input type="file" multiple hidden onChange={(e) => { if (e.target.files?.length) link.sendFiles(e.target.files); e.target.value = '' }} />
          </label>
          <section className="card">
            <header className="card-h"><h2 className="title-m">テキストとファイルを送る</h2></header>
            <textarea rows={3} placeholder="スマホに送るテキストや URL" value={text} onChange={(e) => setText(e.target.value)} />
            {!!picked.length && <div className="chips">{picked.map((f, i) => (
              <span key={i} className="chip"><FileTypeIcon name={f.name} mime={f.type} size={18} />{f.name}<button type="button" className="chip-x" aria-label="外す" onClick={() => setPicked(picked.filter((_, j) => j !== i))}><Icon n="close" /></button></span>
            ))}</div>}
            <div className="action-row end">
              <label className="btn text"><Icon n="attach_file" />ファイルを添付<input type="file" multiple hidden onChange={(e) => { if (e.target.files?.length) setPicked([...picked, ...Array.from(e.target.files)]); e.target.value = '' }} /></label>
              <button className="btn filled" disabled={!picked.length && !text.trim()} onClick={() => { link.sendToPhone(picked, text); setPicked([]); setText('') }}><QuickShareIcon size={18} />送信</button>
            </div>
            <p className="muted small">テキストはスマホのクリップボードに入ります。接続していないときは、つながった時点で送ります。スマホからは、共有メニューの「PC に送る」で送れます。</p>
          </section>
        </div>
        <section className="card list">
          <header className="card-h"><h2 className="title-m">転送履歴</h2></header>
          {s.transfers.map((t) => <TransferRow key={t.id} t={t} />)}
          {!s.transfers.length && <Empty icon="swap_vert" text="転送履歴はありません" />}
        </section>
      </div>
    </div>
  )
}

/* ---------- System share sheet (Web Share Target) ---------- */
function ShareSheet() {
  const s = useLink()
  const e = s.share
  if (!e) return null
  const text = (e.text || e.url || '').trim()
  const count = e.files.length
  return (
    <div className="scrim" onClick={() => link.closeShare()}>
      <div className="dialog" onClick={(ev) => ev.stopPropagation()} role="dialog" aria-label="共有された内容をスマートフォンに送信">
        <div className="dialog-head"><QuickShareIcon size={36} tonal /><h2 className="title-m">スマートフォンに送信</h2><button className="icon-btn" aria-label="閉じる" onClick={() => link.closeShare()}><Icon n="close" /></button></div>
        {count > 0 && <div className="list">{e.files.map((f) => (
          <div key={f.key} className="row-item"><FileTypeIcon name={f.name} mime={f.type} size={40} /><div className="row-body"><b className="ellipsis">{f.name}</b><span className="small muted">{fmtSize(f.size)}</span></div></div>
        ))}</div>}
        {text && <div className="quote">{text}</div>}
        {!text && !count && e.title && <div className="quote">{e.title}</div>}
        {!text && !count && !e.title && <p className="muted small">共有された内容が空でした。</p>}
        <p className="muted small">{s.shareQueued ? 'スマートフォンにつながった時点で自動で送信します。'
          : s.status === 'connected' ? `${s.device?.name || 'スマートフォン'} に送ります。` : 'いまは接続していません。送信を押すと、つながった時点で送ります。'}</p>
        <div className="dialog-actions">
          <button className="btn text" onClick={() => link.closeShare()}>キャンセル</button>
          {text && <button className="btn tonal" onClick={() => { navigator.clipboard.writeText(text).then(() => link.toast('コピーしました')).catch(() => {}) }}><Icon n="content_copy" />コピー</button>}
          <button className="btn filled" onClick={() => void link.sendShare()}>{s.status === 'connected' ? '送信' : '接続したら送信'}</button>
        </div>
      </div>
    </div>
  )
}

/* ---------- Phone files ---------- */
const fsJoin = (a: string, b: string) => (a ? a + '/' + b : b)
function Explorer() {
  const s = useLink()
  const path = s.fsPath
  useEffect(() => { link.fsList(link.get().fsPath) }, [])
  const segs = path ? path.split('/') : []
  const parent = segs.slice(0, -1).join('/')
  return (
    <div className="page">
      <PageHead title="スマホのファイル">
        <button className="icon-btn" title="更新" onClick={() => link.fsList(path)}><Icon n="refresh" /></button>
        <button className="btn tonal" onClick={() => { const name = prompt('新しいフォルダ名'); if (name) link.fsMkdir(path, name) }}><Icon n="create_new_folder" />新しいフォルダ</button>
        <label className="btn filled"><Icon n="upload" />アップロード<input type="file" multiple hidden onChange={(e) => { if (e.target.files) link.fsUpload(e.target.files, path); e.target.value = '' }} /></label>
      </PageHead>
      {s.fsReady && !s.fsAccess && <Notice icon="lock" tone="warn" title="すべてのファイルへのアクセスが許可されていません" text="許可がないフォルダは中身が表示されません。">
        <button className="btn filled" onClick={() => link.fsPerm()}>スマホで許可</button></Notice>}
      <nav className="crumbs" aria-label="場所">
        <button className="crumb" onClick={() => link.fsList('')}><Icon n="smartphone" />内部ストレージ</button>
        {segs.map((seg, i) => (
          <span key={i} className="crumb-wrap"><Icon n="chevron_right" /><button className="crumb" onClick={() => link.fsList(segs.slice(0, i + 1).join('/'))}>{seg}</button></span>
        ))}
      </nav>
      <section className="card list">
        {path && <button className="row-item clickable" onClick={() => link.fsList(parent)}><Avatar icon="arrow_upward" /><div className="row-body"><b>..</b><span className="muted small">上のフォルダへ</span></div></button>}
        {s.fsItems.map((it) => {
          const full = fsJoin(path, it.name)
          return (
            <div key={it.name} className={'row-item' + (it.dir ? ' clickable' : '')} onClick={() => { if (it.dir) link.fsList(full) }}>
              <Avatar icon={it.dir ? 'folder' : 'description'} tone={it.dir ? 'primary' : ''} />
              <div className="row-body"><b className="ellipsis">{it.name}</b>
                <span className="muted small">{it.dir ? 'フォルダ' : fmtSize(it.size)}{it.time ? ' · ' + new Date(it.time).toLocaleString('ja-JP', { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' }) : ''}</span></div>
              {!it.dir && <button className="icon-btn" title="PC にダウンロード" onClick={(e) => { e.stopPropagation(); link.fsDownload(full) }}><Icon n="download" /></button>}
              <button className="icon-btn" title="名前を変更" onClick={(e) => { e.stopPropagation(); const name = prompt('新しい名前', it.name); if (name && name !== it.name) link.fsRename(full, name) }}><Icon n="edit" /></button>
              <button className="icon-btn" title="削除" onClick={(e) => { e.stopPropagation(); if (confirm(`「${it.name}」を削除しますか？${it.dir ? '\nフォルダの中身もすべて削除されます。' : ''}\nこの操作は取り消せません。`)) link.fsDelete(full) }}><Icon n="delete" /></button>
            </div>
          )
        })}
        {s.fsReady && !s.fsItems.length && <Empty icon="folder_open" text={path ? 'このフォルダは空です' : 'ファイルが表示されません（許可が必要な場合があります）'} />}
        {!s.fsReady && <Empty icon="hourglass_empty" text="読み込み中…" />}
      </section>
    </div>
  )
}

/* ---------- Find ---------- */
function Find() {
  const s = useLink()
  useEffect(() => { link.getLocation() }, [])
  const loc = s.loc
  const embed = loc ? `https://www.openstreetmap.org/export/embed.html?bbox=${loc.lng - 0.006}%2C${loc.lat - 0.004}%2C${loc.lng + 0.006}%2C${loc.lat + 0.004}&layer=mapnik&marker=${loc.lat}%2C${loc.lng}` : ''
  const osmLink = loc ? `https://www.openstreetmap.org/?mlat=${loc.lat}&mlon=${loc.lng}#map=17/${loc.lat}/${loc.lng}` : ''
  return (
    <div className="page">
      <PageHead title="探す" sub={s.locMode ? `位置情報の許可: ${s.locMode === 'always' ? '常に許可' : '使用中のみ'}` : undefined}>
        <button className="btn tonal" disabled={s.locBusy} onClick={() => link.getLocation()}><Icon n="my_location" />{s.locBusy ? '取得中…' : '再取得'}</button>
        <RingButton className="btn filled" />
      </PageHead>
      {s.locError === 'permission' && <Notice icon="location_off" tone="warn" title="位置情報が許可されていません" text="スマホの Quick Link で「位置情報」を許可してください。"><button className="btn filled" onClick={() => link.locPerm('fix')}>スマホで許可</button></Notice>}
      {s.locError === 'foreground_only' && <Notice icon="location_searching" tone="warn" title="アプリを開いていないと現在地を取れません" text="位置情報を「常に許可」にすると、スマホをポケットに入れたままでも地図に出ます。">
        <button className="btn filled" onClick={() => link.locPerm('always')}>常に許可にする</button><button className="btn tonal" onClick={() => link.locNow()}>今すぐ取得</button></Notice>}
      {s.locError === 'disabled' && <Notice icon="location_disabled" tone="warn" title="スマホの位置情報がオフです" text="スマホの「設定」→「位置情報」をオンにしてください。"><button className="btn tonal" onClick={() => link.locNow()}>スマホで開く</button></Notice>}
      {s.locError === 'unavailable' && <Notice icon="location_off" tone="warn" title="位置を取得できませんでした" text="少し待って再取得するか、スマホのアプリを開いて取得してください。"><button className="btn tonal" onClick={() => link.locNow()}>スマホで開く</button></Notice>}
      {s.locMode && s.locMode !== 'always' && !s.locError && <p className="muted small">「常に許可」にすると、アプリを閉じていても取得できます。 <button className="btn text" onClick={() => link.locPerm('always')}>常に許可にする</button></p>}
      {loc ? <div className="find">
        <iframe title="地図" className="card map" src={embed} loading="lazy" />
        <section className="card">
          <Stat icon="my_location" label="精度" value={loc.acc != null ? `±${Math.round(loc.acc)} m` : '—'} />
          <Stat icon="schedule" label="最終取得" value={new Date(loc.time).toLocaleString('ja-JP')} />
          <a className="btn text" href={osmLink} target="_blank" rel="noreferrer"><Icon n="open_in_new" />OpenStreetMap で開く</a>
          <p className="muted small">地図データ © OpenStreetMap contributors</p>
        </section>
      </div> : !s.locError && <Empty icon="location_searching" text={s.locBusy ? 'スマホの位置を取得しています…' : '位置情報がまだありません'} />}
    </div>
  )
}

/* ---------- Clipboard ---------- */
function Clipboard() {
  const s = useLink()
  const [text, setText] = useState('')
  return (
    <div className="page">
      <PageHead title="クリップボード" sub="この PC に戻ったとき、スマホはアプリを開いたときに自動で同期します">
        <button className="btn filled" onClick={() => link.pushClipboard(true)}><Icon n="content_paste_go" />今のクリップボードを送る</button>
      </PageHead>
      <div className="two-pane even">
        <form className="card" onSubmit={(e) => { e.preventDefault(); if (text) { link.sendClip(text); setText('') } }}>
          <header className="card-h"><h2 className="title-m">テキストを送る</h2></header>
          <textarea placeholder="スマホのクリップボードに入れるテキスト" value={text} onChange={(e) => setText(e.target.value)} rows={5} />
          <div className="action-row end"><button className="btn filled" disabled={!text}><Icon n="send_to_mobile" />送信</button></div>
        </form>
        <section className="card list">
          <header className="card-h"><h2 className="title-m">履歴</h2>{s.clips.length > 0 && <button className="btn text" onClick={() => link.clearClips()}>消去</button>}</header>
          {s.clips.map((c, i) => (
            <div key={i} className="row-item"><Avatar icon={c.from === 'pc' ? 'computer' : 'smartphone'} tone={c.from === 'phone' ? 'primary' : ''} />
              <div className="row-body"><p className="clamp">{c.text}</p><span className="muted small">{c.from === 'pc' ? 'この PC' : 'スマホ'} · {fmtTime(c.time)}</span></div>
              <button className="icon-btn" title="コピー" onClick={() => navigator.clipboard.writeText(c.text).then(() => link.toast('コピーしました'))}><Icon n="content_copy" /></button>
              <button className="icon-btn" title="スマホへ送る" onClick={() => link.sendClip(c.text)}><Icon n="send_to_mobile" /></button></div>
          ))}
          {!s.clips.length && <Empty icon="content_paste" text="履歴はありません" />}
        </section>
      </div>
    </div>
  )
}

/* ---------- Settings ---------- */
function Switch({ on, onChange, disabled, label }: { on: boolean; onChange: (v: boolean) => void; disabled?: boolean; label: string }) {
  return <button className={'switch' + (on ? ' on' : '')} role="switch" aria-checked={on} aria-label={label} disabled={disabled} onClick={() => onChange(!on)}><i /></button>
}
/** 「Wi-Fi を強制」: keep the link on Wi-Fi and on the direct LAN route. */
function WifiForce({ compact }: { compact?: boolean }) {
  const s = useLink()
  const connected = s.status === 'connected'
  const tr = TRANSPORT[link.transport()]
  const w = s.phoneWifi
  const wifiOff = connected && !!w && !w.enabled
  const notJoined = connected && !!w && w.enabled && !w.connected
  const status = !connected ? 'スマホとつながると経路を表示します'
    : !s.forceWifi ? `いまの経路: ${tr.label}`
    : wifiOff ? 'スマホの Wi-Fi がオフです。スマホに表示するパネルでオンにしてください'
    : notJoined ? 'スマホが Wi-Fi に未接続です（PC と同じ Wi-Fi を選んでください）'
    : link.transport() === 'lan' ? 'Wi-Fi の LAN で直接接続しています（モバイル通信・中継は使っていません）'
    : w && !w.force ? 'スマホのアプリが古いか、設定を反映中です'
    : w?.bound ? `スマホの通信を Wi-Fi に固定しました。いまは ${tr.label}。同じ Wi-Fi なら直接接続に切り替えます`
    : `直接接続を試しています（いまは ${tr.label}）`
  return (
    <div className={'wifi-force' + (s.forceWifi ? ' on' : '') + (compact ? ' compact' : '')}>
      <div className="row-item">
        <span className={'shape-badge' + (s.forceWifi ? ' on' : '')}><Icon n={s.forceWifi ? 'wifi_lock' : 'wifi'} fill={s.forceWifi} /></span>
        <div className="row-body"><b>Wi-Fi を強制</b><span className="muted small">{status}</span></div>
        <Switch label="Wi-Fi を強制" on={s.forceWifi} onChange={(v) => link.setForceWifi(v)} />
      </div>
      <div className="chips wifi-chips">
        <span className={'chip' + (link.transport() === 'lan' ? ' ok' : '')}><Icon n={tr.icon} />{tr.label}</span>
        {connected && w && <span className="chip"><Icon n={w.enabled ? (w.connected ? 'signal_wifi_4_bar' : 'wifi_find') : 'wifi_off'} />スマホの Wi-Fi: {w.enabled ? (w.connected ? '接続中' : '未接続') : 'オフ'}</span>}
        {s.forceWifi && w?.bound && <span className="chip ok"><Icon n="lock" />Wi-Fi に固定</span>}
        {connected && (wifiOff || notJoined || (s.forceWifi && w && !w.connected)) && <button className="chip-btn" onClick={() => link.openPhoneWifi()}><Icon n="open_in_new" />スマホの Wi-Fi パネルを開く</button>}
      </div>
      {!compact && <p className="muted small pad">Android はアプリが Wi-Fi を勝手にオンにすることを許可していないため、オフのときはスマホに Wi-Fi のパネルを出してオンにしてもらいます。オンのときは Quick Link の通信を Wi-Fi に固定し（モバイル通信に切り替わらない）、PC と同じ Wi-Fi なら直接接続を優先します。ブラウザからは Wi-Fi 名（SSID）を調べられないため、ネットワークの自動選択はできません。Wi-Fi にインターネットがないと中継は使えず、同じ Wi-Fi の PC とだけつながります。</p>}
    </div>
  )
}
function Settings() {
  const s = useLink()
  const target = link.lanTarget()
  const [ip, setIp] = useState(target?.manual ? target.eps.ips[0] : '')
  const [port, setPort] = useState(String(target?.manual ? target.eps.port : 47822))
  const pc = link.pcInfo()
  const perm = typeof Notification !== 'undefined' ? Notification.permission : 'denied'
  const connected = s.status === 'connected'
  return (
    <div className="page settings">
      <PageHead title="設定" />

      <h2 className="section-title">通知</h2>
      <section className="card list">
        <div className="row-item">
          <Avatar icon="notifications_active" tone={s.pushState === 'on' ? 'primary' : ''} />
          <div className="row-body"><b>アプリを閉じていても通知を受け取る</b>
            <span className="muted small">{s.pushState === 'unsupported' ? 'このブラウザは Web Push に対応していません'
              : perm === 'denied' ? 'ブラウザの通知がブロックされています（サイト設定で「通知」を許可してください）'
              : s.pushState === 'on' ? (s.pushSynced ? `スマホに登録済み${s.pushCount ? `（${s.pushCount} 個のブラウザ）` : ''}` : 'スマホにつながった時点で登録します')
              : 'スマホの通知を、ウィンドウを閉じていても PC の通知として表示します'}</span></div>
          <Switch label="アプリを閉じていても通知を受け取る" on={s.pushState === 'on'} disabled={s.pushState === 'unsupported' || s.pushState === 'busy' || perm === 'denied'}
            onChange={(v) => v ? void link.enablePush() : void link.disablePush()} />
        </div>
        {s.pushState === 'on' && <div className="row-item">
          <Avatar icon="send" />
          <div className="row-body"><b>テスト通知</b><span className="muted small">前回の送信: {pushResultText(s.pushLast)}</span></div>
          <button className="btn tonal" disabled={!connected || !s.pushSynced || s.pushTesting} onClick={() => link.testPush()}>{s.pushTesting ? '送信中…' : 'スマホから送る'}</button>
        </div>}
        <p className="muted small pad">スマホのアプリが PC へ直接プッシュ通知を送ります（サーバーを経由せず、内容は暗号化されます）。Windows / macOS では Chrome がバックグラウンドで動いている必要があります（Chrome の設定 →「システム」→「Google Chrome を閉じた際にバックグラウンド アプリの処理を続行する」）。ChromeOS ではそのまま届きます。</p>
      </section>

      <h2 className="section-title">接続</h2>
      <section className="card list">
        <div className="row-item">
          <Avatar icon={viaIcon(s.via)} tone={s.via ? 'primary' : ''} />
          <div className="row-body"><b>{connected ? `${s.device?.name} と接続中` : 'スマートフォンと未接続'}</b><span className="muted small">{TRANSPORT[link.transport()].label}{s.latency != null && connected ? ` · 応答 ${s.latency} ms` : ''}</span></div>
        </div>
        <WifiForce />
        <div className="row-item">
          <Avatar icon="wifi_find" tone={s.discovery === 'on' ? 'primary' : ''} />
          <div className="row-body"><b>自動検出</b><span className="muted small">{s.discovery === 'on' ? '同じ Wi-Fi の Quick Link アプリを自動で見つけ、ペアリング済みのスマホには自動で再接続します' : s.discovery === 'starting' ? '準備中…' : 'いまは使えません（オフライン、またはブラウザが非対応）'}</span></div>
          <button className="btn text" onClick={() => link.lobbyKick(true)}><Icon n="refresh" />再検索</button>
        </div>
        {!connected && <NearbyPanel />}
        <div className="radio-list" role="radiogroup" aria-label="接続方法">
          {([['auto', '自動（おすすめ）', '同じ Wi-Fi では直接、使えないときはクラウド経由'], ['cloud', 'クラウドのみ', '常にインターネット経由（LAN は使いません）']] as const).map(([k, l, d]) => (
            <button key={k} role="radio" aria-checked={s.mode === k} className={'radio-row' + (s.mode === k ? ' on' : '')} onClick={() => link.setMode(k)}>
              <span className="radio" /><span className="row-body"><b>{l}</b><span className="muted small">{d}</span></span>
            </button>
          ))}
        </div>
      </section>

      <section className="card list">
        <div className="row-item">
          <Avatar icon={target?.manual ? 'push_pin' : 'wifi_find'} />
          <div className="row-body"><b>ローカル接続先</b><span className="muted small">{target ? `${target.eps.ips[0]}:${target.eps.port}（${target.manual ? '手動' : '自動'}）` : '未検出'}</span></div>
          <button className="btn tonal" disabled={s.lanBusy} onClick={() => link.connectLocal()}>{s.lanBusy ? '接続中…' : '今すぐ試す'}</button>
          {target?.manual && <button className="btn text" onClick={() => { link.clearManualLan(); setIp('') }}>自動に戻す</button>}
        </div>
        <details className="disclosure pad"><summary>接続先を手動で指定</summary>
          <form className="lan-form" onSubmit={(e) => { e.preventDefault(); link.setManualLan(ip, Number(port)) }}>
            <label>スマホの IP アドレス<input inputMode="decimal" placeholder="192.168.1.23" value={ip} onChange={(e) => setIp(e.target.value)} /></label>
            <label>ポート<input inputMode="numeric" placeholder="47822" value={port} onChange={(e) => setPort(e.target.value)} /></label>
            <button className="btn filled" disabled={!ip.trim()}>保存</button>
          </form>
          <p className="muted small">スマホの「設定」→「Wi-Fi」で IP アドレスを確認できます。ポートは通常 47822 です。</p>
        </details>
        {s.lanMessage && <p className="muted small pad">{s.lanMessage}</p>}
      </section>

      <section className="card"><UsbPanel /></section>

      <h2 className="section-title">ペアリング</h2>
      <section className="card list">
        <div className="row-item">
          <Avatar icon="phonelink_erase" />
          <div className="row-body"><b>スマートフォンとの連携を解除</b><span className="muted small">新しいペアリングコードを作り、この PC の登録とプッシュ通知の購読を削除します</span></div>
          <button className="btn tonal danger" onClick={() => { if (confirm('ペアリングを解除して新しいコードを作りますか？')) link.regenerate() }}>解除</button>
        </div>
      </section>

      <h2 className="section-title">この PC について</h2>
      <section className="card list">
        <div className="info-grid pad">
          <Stat icon="computer" label="端末" value={pc.name} />
          <Stat icon="public" label="ブラウザ" value={`${pc.browser} · ${pc.os}`} />
          <Stat icon="aspect_ratio" label="画面" value={pc.screen} />
          <Stat icon="info" label="バージョン" value={`Quick Link Web ${APP_VERSION}`} />
        </div>
        <div className="row-item">
          <Avatar icon="android" />
          <div className="row-body"><b>Android アプリ</b><span className="muted small">最新の APK は GitHub Releases にあります</span></div>
          <a className="btn text" href={APK_URL} target="_blank" rel="noreferrer"><Icon n="open_in_new" />開く</a>
        </div>
      </section>
    </div>
  )
}

/* ---------- Search (top app bar) ---------- */
interface Hit { icon: string; title: string; sub: string; run: () => void }
function Search({ go }: { go: (v: View, opts?: { thread?: string }) => void }) {
  const s = useLink()
  const [q, setQ] = useState('')
  const [open, setOpen] = useState(false)
  const [idx, setIdx] = useState(0)
  const ref = useRef<HTMLInputElement>(null)
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      const typing = e.target instanceof HTMLElement && /^(INPUT|TEXTAREA)$/.test(e.target.tagName)
      if ((e.key === 'k' && (e.ctrlKey || e.metaKey)) || (e.key === '/' && !typing)) { e.preventDefault(); ref.current?.focus() }
    }
    window.addEventListener('keydown', k); return () => window.removeEventListener('keydown', k)
  }, [])
  const hits = useMemo<Hit[]>(() => {
    const t = q.trim().toLowerCase(); if (!t) return []
    const has = (...xs: (string | undefined)[]) => xs.some((x) => x && x.toLowerCase().includes(t))
    const out: Hit[] = []
    for (const n of [...NAV, SETTINGS]) if (has(n.label)) out.push({ icon: n.icon, title: n.label, sub: 'ページ', run: () => go(n.key) })
    for (const n of s.notifs.filter((n) => has(n.app, n.title, n.text)).slice(0, 6)) out.push({ icon: 'notifications', title: n.title || n.app, sub: `通知 · ${n.app}`, run: () => { link.focusNotification(n.key); go('notifs') } })
    for (const th of s.threads.filter((th) => has(th.name, th.address, th.snippet)).slice(0, 6)) out.push({ icon: 'chat', title: th.name || th.address, sub: `メッセージ · ${th.snippet}`, run: () => go('messages', { thread: th.id }) })
    for (const c of s.calls.filter((c) => has(c.name, c.number)).slice(0, 3)) out.push({ icon: 'call', title: c.name || c.number, sub: '通話履歴', run: () => go('calls') })
    for (const c of s.clips.filter((c) => has(c.text)).slice(0, 3)) out.push({ icon: 'content_paste', title: c.text.slice(0, 60), sub: 'クリップボード', run: () => go('clip') })
    return out.slice(0, 12)
  }, [q, s.notifs, s.threads, s.calls, s.clips])
  const pick = (h?: Hit) => { if (!h) return; h.run(); setQ(''); setOpen(false); ref.current?.blur() }
  return (
    <div className={'search' + (open && hits.length ? ' open' : '')}>
      <Icon n="search" />
      <input ref={ref} value={q} placeholder="通知・メッセージ・ページを検索" aria-label="検索"
        onChange={(e) => { setQ(e.target.value); setIdx(0); setOpen(true) }} onFocus={() => setOpen(true)} onBlur={() => setTimeout(() => setOpen(false), 150)}
        onKeyDown={(e) => {
          if (e.key === 'ArrowDown') { e.preventDefault(); setIdx((i) => Math.min(hits.length - 1, i + 1)) }
          else if (e.key === 'ArrowUp') { e.preventDefault(); setIdx((i) => Math.max(0, i - 1)) }
          else if (e.key === 'Enter') pick(hits[idx])
          else if (e.key === 'Escape') { setQ(''); ref.current?.blur() }
        }} />
      {q && <button className="icon-btn sm" aria-label="クリア" onMouseDown={(e) => e.preventDefault()} onClick={() => setQ('')}><Icon n="close" /></button>}
      {open && q.trim() && (
        <div className="search-pop" role="listbox">
          {hits.map((h, i) => (
            <button key={i} role="option" aria-selected={i === idx} className={'search-hit' + (i === idx ? ' on' : '')} onMouseDown={(e) => e.preventDefault()} onClick={() => pick(h)}>
              <Icon n={h.icon} /><span className="row-body"><b className="ellipsis">{h.title}</b><span className="muted small ellipsis">{h.sub}</span></span>
            </button>
          ))}
          {!hits.length && <div className="muted small pad">「{q}」に一致する項目はありません</div>}
        </div>
      )}
    </div>
  )
}

/* ---------- Shell ---------- */
export default function App() {
  const s = useLink()
  const [view, setView] = useState<View>(() => {
    const q = new URLSearchParams(location.search)
    const v = q.get('view') || ''
    const resolved = (ALIASES[v] || v) as View
    if (ALL_VIEWS.includes(resolved)) return resolved
    if (q.get('notif')) return 'notifs'
    return q.get('share') === '1' ? 'share' : 'home'
  })
  const [thread, setThread] = useState<string | undefined>()
  const [drawer, setDrawer] = useState(false)
  const [drag, setDrag] = useState(false)
  const connected = s.status === 'connected'
  const connectedRef = useRef(false)
  connectedRef.current = connected
  const go = (v: View, opts?: { thread?: string }) => { setView(v); setThread(opts?.thread); setDrawer(false) }

  useEffect(() => {
    applyTheme(s.seed)
    const mq = matchMedia('(prefers-color-scheme: dark)'); const f = () => applyTheme(s.seed)
    mq.addEventListener('change', f); return () => mq.removeEventListener('change', f)
  }, [s.seed])
  useEffect(() => { if (s.focusNotif) setView('notifs') }, [s.focusNotif])
  useEffect(() => { const n = NAV.find((x) => x.key === view) || SETTINGS; document.title = `${n.label} – Quick Link` }, [view])

  // Drop anywhere to send files (window-level counter so it never sticks).
  useEffect(() => {
    let count = 0
    const hasFiles = (e: DragEvent) => !!e.dataTransfer && Array.from(e.dataTransfer.types || []).includes('Files')
    const reset = () => { count = 0; setDrag(false) }
    const enter = (e: DragEvent) => { if (!connectedRef.current || !hasFiles(e)) return; count++; setDrag(true) }
    const over = (e: DragEvent) => { if (hasFiles(e)) e.preventDefault() }
    const leave = (e: DragEvent) => { if (!hasFiles(e)) return; if (!e.relatedTarget) { reset(); return } count = Math.max(0, count - 1); if (count === 0) setDrag(false) }
    const drop = (e: DragEvent) => {
      if (!hasFiles(e)) return
      e.preventDefault()
      const files = e.dataTransfer?.files
      reset()
      if (connectedRef.current && files && files.length) { link.sendFiles(files); setView('share') }
    }
    const evs: [string, (e: any) => void][] = [['dragenter', enter], ['dragover', over], ['dragleave', leave], ['drop', drop], ['dragend', reset], ['blur', reset]]
    for (const [n, f] of evs) window.addEventListener(n, f)
    return () => { for (const [n, f] of evs) window.removeEventListener(n, f) }
  }, [])

  const badges: Partial<Record<View, number>> = {
    notifs: s.notifs.length,
    messages: s.threads.reduce((a, t) => a + (t.unreadCount || 0), 0),
  }
  const page =
    view === 'settings' ? <Settings /> :
    !connected ? <Pairing /> :
    view === 'home' ? <Home go={go} /> : view === 'notifs' ? <Notifs /> : view === 'messages' ? <Messages open={thread} /> :
    view === 'calls' ? <Calls /> : view === 'photos' ? <Photos /> : view === 'share' ? <Share /> :
    view === 'explorer' ? <Explorer /> : view === 'find' ? <Find /> : view === 'clip' ? <Clipboard /> : <Find />
  const navButton = (n: NavItem) => (
    <button key={n.key} className={'nav-item' + (view === n.key ? ' on' : '')} disabled={!connected && n.key !== 'settings'} aria-current={view === n.key ? 'page' : undefined}
      title={n.label} onClick={() => go(n.key)}>
      {n.key === 'share' ? <QuickShareIcon size={20} className="nav-qs" /> : <Icon n={n.icon} fill={view === n.key} />}<span className="nav-label">{n.label}</span>
      {badges[n.key] ? <em className="nav-badge">{badges[n.key]! > 99 ? '99+' : badges[n.key]}</em> : null}
    </button>
  )
  let lastSection: string | undefined
  return (
    <div className={'app' + (drawer ? ' drawer-open' : '')}>
      <header className="topbar">
        <button className="icon-btn menu-btn" aria-label="メニュー" onClick={() => setDrawer((d) => !d)}><Icon n="menu" /></button>
        <div className="brand"><img src="/icon.svg" alt="" /><span>Quick Link</span></div>
        {connected ? <Search go={go} /> : <div className="search-spacer" />}
        <button className={'status-chip' + (connected ? ' ok' : '')} onClick={() => go('settings')} title={connected ? TRANSPORT[link.transport()].label : '未接続'}>
          <Icon n={connected ? 'smartphone' : 'phonelink_off'} fill={connected} />
          <span className="status-name">{connected ? s.device?.name : '未接続'}</span>
          {connected && s.info && <span className="status-batt"><Icon n={batteryIcon(s.info.battery, !!s.info.charging, !!s.info.powerSave)} />{s.info.battery}%</span>}
          {connected && <Icon n={TRANSPORT[link.transport()].icon} />}
        </button>
      </header>
      <nav className="nav" aria-label="メイン">
        <div className="nav-list">
          {NAV.map((n) => {
            const head = n.section && n.section !== lastSection ? <div key={'h' + n.section} className="nav-section">{n.section}</div> : null
            lastSection = n.section
            return [head, navButton(n)]
          })}
        </div>
        <div className="nav-foot">{navButton(SETTINGS)}</div>
      </nav>
      <div className="nav-scrim" onClick={() => setDrawer(false)} />
      <main className="main">
        {s.incomingCall && <div className="notice primary call-banner"><Icon n="ring_volume" fill /><div className="notice-text"><b>着信: {s.incomingCall.name || s.incomingCall.number || '不明な番号'}</b><p className="small">スマホで応答してください</p></div>
          <div className="notice-actions"><button className="btn filled danger" onClick={() => link.send({ t: 'call_end' })}><Icon n="call_end" />拒否</button></div></div>}
        {page}
      </main>

      {s.pending && <div className="scrim"><div className="dialog"><div className="dialog-head"><Icon n="phonelink_lock" /><h2 className="title-m">{s.pending.name} が接続しようとしています</h2></div>
        <p className="muted">スマホのアプリから、この PC への接続が求められています。心当たりがあれば許可してください。許可すると、次回からは同じ Wi-Fi で自動的に接続します。</p>
        <div className="dialog-actions"><button className="btn text" onClick={s.pending.reject}>拒否</button><button className="btn filled" onClick={s.pending.accept}>許可</button></div></div></div>}
      {s.ringing && <div className="scrim" onClick={() => link.stopRing()}><div className="dialog center"><Icon n="ring_volume" fill className="big-icon ringing" /><h2 className="title-l">{s.device?.name || 'スマホ'} から呼び出し中</h2><p className="muted">この PC はここにあります</p><button className="btn filled" onClick={() => link.stopRing()}><Icon n="stop" fill />停止</button></div></div>}
      {s.inbox && <div className="scrim" onClick={() => link.clearInbox()}><div className="dialog" onClick={(e) => e.stopPropagation()}><div className="dialog-head"><Icon n="sms" /><h2 className="title-m">{s.device?.name || 'スマホ'} からのテキスト</h2></div>
        <textarea readOnly value={s.inbox.text} rows={Math.min(8, Math.max(3, s.inbox.text.split('\n').length))} onFocus={(e) => e.currentTarget.select()} />
        <div className="dialog-actions"><button className="btn text" onClick={() => link.clearInbox()}>閉じる</button>
          {/^https?:\/\/\S+$/.test(s.inbox.text.trim()) && <a className="btn tonal" href={s.inbox.text.trim()} target="_blank" rel="noreferrer" onClick={() => link.clearInbox()}><Icon n="open_in_new" />開く</a>}
          <button className="btn filled" onClick={() => { const t = s.inbox!.text; navigator.clipboard.writeText(t).then(() => link.toast('コピーしました')).catch(() => {}); link.clearInbox() }}><Icon n="content_copy" />コピー</button></div></div></div>}
      {drag && <div className="drop-overlay"><QuickShareIcon size={56} /><b>ドロップして{s.device ? `${s.device.name} に送信` : 'スマホに送信'}</b></div>}
      <ShareSheet />
      <TransferFlight transfers={s.transfers} phoneName={s.device?.name || 'スマートフォン'} onOpen={() => { if (connected) go('share') }} />
      <div className="toasts" aria-live="polite">{s.toasts.map((t) => <div key={t.id} className="toast">{t.text}{t.action && <button onClick={t.action.run}>{t.action.label}</button>}</div>)}</div>
    </div>
  )
}
