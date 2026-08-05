---
navigation:
  parent: index.md
  title: Audio Controller
  position: 3
item_ids:
  - abs:audio_controller
---

# Audio Controller

<BlockImage id="audio_controller" float="right" />

Controllerは複数のSpeakerと音源をキューにまとめ、Play、Stop、レッドストーン入力から再生します。

画面には現在の所有者と、設定・再生・リンクの権限が表示されます。権限がない状態でSaveを押しても、サーバーは変更を拒否し、理由を画面とアクションバーへ返します。

ControllerとSpeakerは、互いの所有スコープでリンクが許可される必要があります。会社ごとに分離した機器を、別会社のControllerから意図せず操作することはできません。

キュー変更後はSaveの受理を確認してから画面を閉じてください。
