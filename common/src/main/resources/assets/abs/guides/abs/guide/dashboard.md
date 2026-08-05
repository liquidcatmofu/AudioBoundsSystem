---
navigation:
  parent: index.md
  title: WebUIと音源ライブラリ
  position: 4
---

# WebUIと音源ライブラリ

<CommandLink command="/abs ui">`/abs ui`</CommandLink> を実行すると、クライアントPCのloopbackアドレスに一時的なWebUIを開きます。専用サーバーが外部向けWebサーバーを公開する仕組みではありません。

WebUIでは音源ライブラリ、TTS Provider、SpeakerとControllerの設定を扱います。ログイン情報はプレイヤーごとに発行され、サーバー側で同じ権限検査を受けます。

音源を作成できることと、特定の会社・機器で使用できることは別の権限です。拒否された場合は、対象の所有者、組織ROLE、レビュー状態を確認してください。
