# Quick Link

PC と Android をシームレスにつなぐ連携システム（旧称 Tsunagu）。Windows の「スマートフォン連携」のように、ブラウザからスマホの通知・メッセージ・通話・写真・ファイル・クリップボードを扱えます。同じ Wi-Fi なら端末どうしが自動で見つかってつながり（初回だけ 1 タップで許可）、ファイルは Quick Share のアニメーションと振動で送受信を知らせます（受信したファイルは画面の上から落ちてきて着地、画像はカードをタップで裏返してプレビュー）。接続は Wi-Fi が標準で、通信を Wi-Fi に固定して同じ Wi-Fi では直接接続（LAN）を使い、つながらないときは中継に切り替えます。写真やファイルを開いて 4 本の指で下から上へスワイプすると、そのファイルを PC に送れます（ジェスチャーで送信）。PC 側は ChromeOS のシステムアプリ（設定・ファイル・Phone Hub）に揃えたデザイン（Material You / Jelly、ダイナミックカラー、ライト／ダーク自動）で、PWA としてインストールするとタイトルバーまで一体のウィンドウになります。

- **Web（PC 側）**: https://tsunagu-link.vercel.app
- **Android APK**: [Releases](https://github.com/orokichi/tsunagu-link/releases/latest)

## 画面構成（Web）
| ナビ | 内容 |
|---|---|
| ホーム | スマホの状態（バッテリー・接続経路・回線・容量）、鳴らす／ファイル・クリップボード送信／リンクを開く、スマホのコントロール（自動回転・サイレント・着信モード・音量・再生中）、最近の通知と写真 |
| 通知 | ミラー表示・返信・アクション・消去（広い画面では一覧と詳細の 2 ペイン） |
| メッセージ | SMS / MMS / RCS スレッドの閲覧・送信・既読 |
| 通話 | 通話履歴・ダイヤルパッドから発信・着信の拒否 |
| ファイル › 写真 | 最近の写真・動画を閲覧して PC に保存 |
| ファイル › Quick Share | PC ⇄ スマホのファイル・テキスト送信（ドラッグ＆ドロップ、OS の共有シート＝Web Share Target）。転送中はファイルの種類ごとのアイコンが流れるアニメーションと振動（対応端末）で知らせ、受信したファイルは上から落ちてきてばねの動きで着地（スマホのジェスチャーで送られたものには「ジェスチャーで送信」と表示）。画像のカードはタップで 3D に裏返ってプレビュー |
| ファイル › スマホのファイル | ストレージを辿ってダウンロード・アップロード・削除・名前変更・フォルダ作成 |
| ファイル › クリップボード | 双方向同期と履歴 |
| デバイス › 探す | 現在地を地図（OpenStreetMap）に表示、鳴らす／振動 |
| 設定 | 閉じていても通知（Web Push）とテスト通知、現在の経路、自動検出、接続方法（自動／クラウドのみ）、詳細（Wi-Fi を優先・標準はオン）、ローカル接続先、USB ケーブル接続、ペアリング解除、この PC の情報 |

未接続のときは接続画面に「近くのデバイス」（同じ Wi-Fi で見つかったスマホ）・QR コード・ペアリングコード・USB 接続が並びます。

上部の検索バー（Ctrl+K または /）で、通知・メッセージ・通話・クリップボード・ページを横断して探せます。幅に応じて、ナビは「ラベル付き → アイコンのみ → メニュー」に切り替わります。

## Android アプリ
「接続」（状態と経路・近くの PC・PC にファイルを送る・Quick Share の転送アニメーション）「この PC」（PC でリンクを開く・テキスト送信・PC に通知・PC を鳴らす）「PC への通知」（Web Push の登録状況・前回の送信結果・テスト通知）「連携する機能」（通知・メッセージ・通話／写真とファイル／探す／システム）「ジェスチャーで送信」（説明・ユーザー補助の許可・オン／オフ）「詳細」（Wi-Fi を優先）「ヘルプ」の順に並んだ 1 画面構成です。未ペアリングのときは「近くの PC」と QR コード・コード入力の画面になります。PC からファイルが届くと、他のアプリの上に受信画面（送信元・ファイル・進行状況・開く）を表示し、ファイルが上から落ちてきて着地する瞬間・転送の開始・各ファイル・完了で振動します。画像はカードをタップすると裏返ってプレビューを表示します。

ジェスチャーで送信: 対応する写真・ファイルアプリ（Google フォト・Files by Google・ファイル・Galaxy ギャラリー／マイファイル など）で画像・ファイルを開き、画面の下のほうに 4 本の指を置いて上へスワイプすると、ファイルのカードが指について上がり、離すと PC へ飛んでいきます（しきい値の手前で離すとばねで戻ってキャンセル）。ユーザー補助の「Quick Link（ジェスチャーで送信）」の許可が必要です。

## 構成
- 自動検出: ブラウザは mDNS / UDP ブロードキャストを使えないため、同じルーターの下の端末が共有する「グローバル IP」で待ち合わせる。`api/ip.js`（Vercel のサーバーレス関数、状態なし・IP は保存も返却もしない）が IP（IPv6 は /64）を SHA-256 で 16 桁の鍵にし、PC とスマホはそれぞれ PeerJS ID `quicklink-lobby-<鍵>-<0..5>` の空き枠を取り、他の枠をノックして `lq_hi` を交換する。PC は自分のペアリングコードを、スマホは端末名・インストール ID・LAN アドレスを知らせる。ペアリング済みの組み合わせはそのまま再接続（スマホは PC のコードに発信、PC はスマホの最新 LAN アドレスに直接接続）。新しい組み合わせは、PC の「接続」→ 1 回限りのチケット（3 分）→ スマホで 1 タップ許可、またはスマホの「接続」→ PC で許可。スマホは Wi-Fi / 有線のときだけ参加する（モバイル回線は多数の利用者で IP を共有するため）
- 通信: WebRTC DataChannel（端末間 P2P・暗号化）。同一 LAN ではスマホ側の認証付きシグナリング受け口（PNA 対応 HTTP）で直接接続し、トラフィックはインターネットを経由しない。接続先はスマホが知らせる IP を自動で使い、設定タブで IP とポートを手動指定もできる。LAN が使えない環境では PeerJS クラウド経由にフォールバック（シグナリングのみクラウド）
- USB ケーブル: アプリがローカルソケット `tsunagu-usb` を開き、PC のブラウザが ADB（WebUSB）のホストになって直接そのソケットと話す（`@yume-chan/adb`）。adb コマンドも Wi-Fi もモバイル通信も使わず、ケーブルの中だけで完結する。フレームは `[length:u32 BE][utf8 JSON]` で、他のトランスポートと同じメッセージを運ぶ。窓口は adb（uid 2000）からの接続だけを受け付け、最初のフレームでペアリング鍵の SHA-256 を確認する。優先順位は USB ＞ LAN ＞ クラウド
- 起動とオフライン: Service Worker（`public/sw.js`）がビルドのハッシュ付きファイルを先読みし、同一オリジンの取得はキャッシュ優先（裏で更新）で返すため、Chromebook でも待ちなしで立ち上がる（`vite.config.ts` の `offlinePrecache` がビルド時に一覧を注入）。Web フォントは `preload` + 非同期適用、PeerJS・ADB・QRCode は必要になった時点で読み込む
- 閉じていても通知（Web Push）: プッシュ用サーバーは置かず、スマホ自身が送信者（VAPID 鍵をスマホ内で生成）。PC は Service Worker で購読し、購読情報をペアリング済みの接続でスマホに渡す。スマホは、PC から 12 秒以上応答がない（＝ウィンドウを閉じた・スリープ・回線切替）ときの新しい通知／内容が変わった通知を RFC 8291（aes128gcm）で暗号化し、RFC 8292（VAPID）で署名してブラウザのプッシュサービスへ直接 POST する（`android/.../WebPush.kt`）。`public/sw.js` が OS 通知を出し、同じタグ・本文の通知は二重に出さない。通知のクリックで Quick Link を前面に出す／開く。返信・ボタン操作はページが次に接続したときに送る。Windows / macOS では Chrome がバックグラウンドで動いている必要がある
- 共有シート: `manifest.webmanifest` の `share_target`（POST / multipart）で OS の共有を受け、`sw.js` がファイルを Cache、テキスト類を IndexedDB に預けて `/?shared=<id>` へリダイレクトする
- Wi-Fi を優先（v1.9 から標準・既定でオン）: `ConnectivityManager.requestNetwork`（TRANSPORT_WIFI、インターネット不要）で Wi-Fi を確保し、その Wi-Fi がインターネットに届く（VALIDATED）とき、または他にインターネットに届くネットワークがないときに `bindProcessToNetwork` でプロセス全体（ヘッドレス WebView の PeerJS / WebRTC・DNS・Web Push を含む）を Wi-Fi に固定する。インターネットのない Wi-Fi でモバイル通信が使えるときは固定せず、中継はモバイル通信、LAN 直結は Wi-Fi で行う（`android/.../WifiForce.kt`）。Android 10 以降はアプリから Wi-Fi をオンにできないため、`Settings.Panel.ACTION_WIFI` はユーザーがアプリでオンにしたときと PC から `wifi_panel` で依頼したときだけ表示する。状態は `wifi_state`（force・enabled・connected・bound・internet・at）で PC に送り、設定は `wifi_force`（on・at）で双方向に同期（新しい方が有効、保存キーは PC が `preferWifi`、スマホが `prefer`）。PC は有効中、LAN 直結を最大 10 秒間隔で再試行する。SSID はブラウザから分からないためネットワークの自動選択はしない
- ジェスチャーで送信: 送信ジェスチャー専用の最小限の AccessibilityService（`android/.../GestureSend.kt`、`res/xml/gesture_service.xml`）。Android のマルチフィンガー ジェスチャー（`FLAG_REQUEST_MULTI_FINGER_GESTURES` / `GESTURE_4_FINGER_SWIPE_UP`）はタッチ探索モードが前提で 1 本指の通常操作が壊れ、パススルー領域（`setTouchExplorationPassthroughRegion` / `setGestureDetectionPassthroughRegion`）内で始まったタッチはジェスチャー検出の対象外になるため使わない。代わりに、対応ビューアが前面かつロック解除中だけ、ナビゲーションバー直上に透明な `TYPE_ACCESSIBILITY_OVERLAY` の帯（72dp）を置き、帯に 3 本以上の指が 450ms 以内に触れたら送信ジェスチャー、それ以外のタッチは指を離した時点で `dispatchGesture` によりそのままアプリへ再生する（再生中は帯を `FLAG_NOT_TOUCHABLE` に）。開いているファイルはアクセシビリティツリーのテキスト／説明からファイル名を拾って MediaStore（DISPLAY_NAME・新しい順）で解決し、見つからなければ `takeScreenshot` の画面（システムバーを除く）を PNG で送る。送信は `file_start` に `src: "gesture"` を付け、PC は「ジェスチャーで送信」と表示する
- 接続維持: 両端が 4 秒ごとに ping/pong を交わし、14 秒応答がなければトランスポートを破棄して再接続（指数バックオフ）。`online` / `visibilitychange` / `ConnectivityManager` で即時に再接続する
- `/` Web: Vite + React + TypeScript、@material/material-color-utilities（`src/App.tsx` が画面、`src/link.ts` が接続・自動検出・プロトコル、`src/transfer.tsx` がファイル種別アイコン・転送アニメーション・受信時の落下（減衰ばねをシミュレートした Web Animations）・画像のフリップカード、`src/icons.tsx` が Quick Share のマーク（矢印をグリフとして currentColor／トーンの丸で描画）、`public/sw.js` がオフライン起動・共有シート・Web Push、`api/ip.js` が自動検出の待ち合わせ鍵）
- `/android` Android: Kotlin + Jetpack Compose（Material 3 Expressive: MaterialExpressiveTheme / MotionScheme.expressive / MaterialShapes / LoadingIndicator / WavyProgress）。接続と自動検出はフォアグラウンドサービス内のヘッドレス WebView（PeerJS、`assets/bridge.html`）で維持し、通知リスナー・SMS・通話・MediaStore・MediaSession などネイティブ API とブリッジ。受信画面は SYSTEM_ALERT_WINDOW のオーバーレイ（Compose、`TransferUi.kt`）、送信ジェスチャーのカードはユーザー補助のオーバーレイ（Compose、`GestureSend.kt`）、触覚フィードバックは VibrationEffect の Composition（`Discovery.kt`）

## ビルドと公開
- Web: `main` への push で Vercel が自動デプロイ（`api/` はサーバーレス関数）
- APK: `android/` の変更で GitHub Actions が固定キー（暗号化して保管、復号パスワードはリポジトリ Secret `TS_KEY_PASS`）で署名し、`QuickLink-v<バージョン>.apk` として Releases に公開
