# Train Analyzer

電車の走行位置・遅れ確認ツール「Train Analyzer」の Cloudflare Workers 版です。

公開版 v14 の画面とAPIを独立して動かす構成です。現行サイトは切り替え確認まで残します。Node.js 24 LTS と Cloudflare アカウントを用意してください。

## 初回の検証公開
展開した package.json のあるフォルダーで PowerShell を開きます。同じアカウントに同名の Worker がある場合は誤更新防止のため wrangler.json の name を変更してください。

```powershell
npm.cmd install
npx.cmd wrangler login
npx.cmd wrangler whoami
npm.cmd run deploy
npx.cmd wrangler secret put ODPT_KEY
npx.cmd wrangler secret put ODPT_CHALLENGE_KEY
```

whoami で対象アカウントを確認してから公開します。初回公開直後は都営以外が未接続です。secret put の入力待ちで順に通常版、チャレンジ専用のキーを入力します。新規キーを推奨します。ソースやコマンド引数に書かないでください。旧キーの削除は旧版停止後に行います。

## 切り替え前の確認

- 出力された workers.dev の URL で対応事業者7社を確認します。高田馬場→九段下で東西線の時刻表と路線情報、小平→高田馬場→九段下→馬喰横山で乗り換え時刻、国分寺→三鷹でJRの走行位置を運行時間内に確認します。
- ブラウザ内の保存経路と通知設定はURLのホストごとに独立します。旧画面で控え、本番ドメインで再登録します。遅延通知はWeb Push対応です（画面を閉じていても届きます）。WorkerにKVバインディング `SUBS`、シークレット `VAPID_PRIVATE_KEY`（EC P-256 JWK）、Cronトリガー `* * * * *` が必要です。通知設定の時間帯の30分前から毎分確認し、基準以上の遅れ・3分以上の変化・復帰を通知します。
- 本番には管理下のドメインを使います。Cloudflare の対象 Worker の Settings → Domains & Routes → Add → Custom Domain で未使用のサブドメインを指定します。動作確認後に旧URLからの案内を切り替えます。問題があれば旧版に戻します。
- 公開を広げる前に /api/ の利用量とエラーを確認し、必要に応じてレート制限を設定します。チャレンジ専用データの利用条件を確認してください。移行版でも日本時間2027年3月13日0時に限定APIの呼び出しが止まります。

## 保守
dist は画面の編集元、cloud/rail.js は鉄道API、handler.js はHTTP処理です。アイコンPNGは Git 上では dist/*.png.b64（base64テキスト）として保持し、build.mjs が復元します。worker.js は自動生成されます。npm.cmd test でテストし、npm.cmd run deploy で再公開します。Git 管理時は .gitignore を維持し、初回インストール後の package-lock.json を保存します。

## Train Analyzer 1.2

### Android ウィジェット

「ウィジェット設定」から駅・路線・方面を選んで保存し、ホーム画面に Train Analyzer を配置します。4×2 推奨。設定は全ウィジェットで共通です。従来の乗車駅・降車駅からの自動移行はありません。

- 時刻表（1〜3本）、接近案内、自動切替（発車見込みまで5分以内）を選べます。位置未確認では時刻表を表示します。灰色は元の時刻、黄色は遅れを反映した発車見込みです。
- 徒歩0〜60分。表示条件は「発車見込みが現在時刻＋徒歩時間以降」です。「駅に向かう」で到着時刻を固定します。「徒歩設定に戻す」または到着1時間後の再取得で解除します。
- 発車順は降車駅不要。到着順では比較駅に直通する便を対象にします。種別の複数選択と、種別から有料と分かる便の除外ができます。追加料金の判定は全列車を保証しません。
- 右上の矢印で更新します。Android の定期更新は30分で、画面使用中は非正確アラームでも更新を試みます。省電力設定や通信状態で更新が遅れるため、表示時刻を確認してください。

### Web と API

経路検索の結果は区間順に並びます。前の区間で便を選ぶと乗り継ぎを再計算します。時刻表と接近案内は画面上部で切り替えられます。APK はビルド時の dist を同梱し、データは引き続き Worker から取得します。

専用エンドポイントの例は `/api/widget?line=JR-East.ChuoRapid&from=15&dir=-1&walk=10&limit=2` です。from と to（到着順のみ）は /api/lines の駅配列の添字、dir は +1（数値 1）または -1、ready は固定到着の Unix ミリ秒、kind は繰り返し指定、paid=0 は有料と判別した便を除外します。遅延情報の期限切れ時は元の時刻を使います。駅時刻表しか取得できない路線では、比較駅で列車番号を照合できる便や終着駅が一致する便に限ります。概算到着は目安です。

Worker の更新前に専用エンドポイントが 404 を返す場合は旧 /api/departures を使い、「区間検索」と表示します。隣駅・主要駅・終点の区間検索を統合するため、一部の通過列車、区間運転、到着比較、種別の候補に制限があります。全機能には Web と Worker の同時更新が必要です。

### ビルドと検証

- リポジトリ直下で npm test を実行し、生成した Worker と時刻・位置・乗換判定をテストします。
- Android SDK 35、JDK 17、Gradle 8.9 を用意し、android ディレクトリで gradle :app:assembleDebug を実行します。debug は jp.tacurry.itsumono.board、release は jp.tacurry.itsumono です。既存 APK の更新には同じ署名鍵が必要です。
