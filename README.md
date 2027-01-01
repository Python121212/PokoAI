# PokoAI

Pixel 9a（Android `arm64-v8a`）向けのオフラインLLMチャットアプリです。llama.cpp、Vulkan GPU、CPUフォールバック、Kotlin + Jetpack Composeで構成しています。

## モデル

- Qwen3.5 4B `Q5_K_M`
- Qwen3-VL 4B `Q4_K_M` + `mmproj-Qwen3VL-4B-Instruct-F16.gguf`
- Qwen2.5-Coder 7B `Q4_K_M`

モデルは常に1つだけ resident にします。画像を添付して送信すると、Qwen3.5が委譲計画を立て、Qwen3-VLへ自動切り替え、解析後に元のモデルへ再起動して結果を統合します。GGUFとmmprojはアプリ内からダウンロード／インポート／削除できます。

## チャット機能

- ストリーミング表示と `<think>...</think>` の思考テキスト分割
- 常時2回の自己反省・検証・修正
- DuckDuckGo Instant Answer APIを優先し、一般検索結果がない場合はHTML/Liteへフォールバック
- 画像付きプロンプトのネイティブ `mtmd`処理
- 8GB RAM向けの単一モデル常駐、mmap、メモリ圧迫時の自動アンロード（LMKを無効化するものではありません）

## GitHub Actions連携

`GitHub Actions設定`から `owner/name` とトークンを入力し、チャット入力をGitHub REST操作に変換して実行できます。操作自体は `.github/workflows/llm-ops.yml` が実行し、結果を `PokoAI result <requestId>` というIssueに保存します。トークンにはActionsの起動権限と、操作対象リポジトリの読み書き権限が必要です。トークンは端末内のUI状態に保持するだけで、ファイルへ保存しません。

`repository_dispatch`はデフォルトブランチのWorkflowを対象にするため、`llm-ops.yml`をすぐに利用するにはこのブランチのPRを `main`へマージしてください。マージ前はActions画面から手動でWorkflowを確認できます。

## APK

GitHub Actionsで `app-debug.apk`をビルドし、`pokoai-dev` Releaseにアップロードします。debug署名には指定の `app/signing/mimi-dev.p12`（alias `mimi-dev`）を使用します。固定キーストアとパスワードを公開リポジトリに同梱しているため、第三者も同じ署名を利用できます。本番配布時は `ANDROID_KEYSTORE_*` / `ANDROID_KEY_*`で別の鍵を指定してください。

実機での推論・Vulkan・画像入力・LMK挙動はまだ検証が必要です。
