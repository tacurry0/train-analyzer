# train-analyzer（いつもの電車）

電車の走行位置・遅れ確認ツール「いつもの電車」の Cloudflare Workers 版です。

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

## Androidアプリ（ウィジェット）

`android/` にホーム画面ウィジェット付きの小さなAndroidアプリがあります。ウィジェットは `/api/summary` から次の電車・遅れを取得し、タップでWeb版を開きます。経路はアプリ内の「ウィジェットの経路」から変更できます（既定: 国分寺 → 渋谷）。

APKはGitHub Actions（`.github/workflows/android.yml`）でビルドされ、`android-latest` リリースに `itsumono.apk` として公開されます。デバッグ署名のため、更新時は上書きインストールできない場合があります。その場合は一度アンインストールしてから入れてください（ウィジェットの経路設定は消えます）。
