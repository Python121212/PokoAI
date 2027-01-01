# 開発署名について

`mimi-dev.p12` は Pixel 9a 向けの開発用 debug APK を署名するための固定キーストアです。

- alias: `mimi-dev`
- パスワード: `mimi-dev-password`
- RSA 2048 / PKCS12 / 有効期間10年

このファイルとパスワードを公開リポジトリに同梱しているため、第三者も同じ署名鍵を利用できます。本番配布用には環境変数 `ANDROID_KEYSTORE_*` / `ANDROID_KEY_*` で別の鍵を指定してください。
