---
navigation:
  parent: index.md
  title: 機器の所有権と移転
  position: 6
---

# 機器の所有権と移転

SpeakerとControllerは、設置時に `Personal`、`Organization`、`Public` のいずれかへ帰属します。現在の所有者は各設定画面で確認できます。

設置前の選択:

- `/abs ownership place personal`
- `/abs ownership place organization <organization>`
- `/abs ownership place public`

移転は対象機器を8ブロック以内で見ながら申請します。座標入力は不要です。申請後の操作はrequest IDだけで行えます。

- `/abs ownership transfer request personal <player>`
- `/abs ownership transfer request organization <organization>`
- `/abs ownership transfer request public`
- `/abs ownership transfer list`
- `/abs ownership transfer accept <requestId>`
- `/abs ownership transfer reject <requestId> [reason]`
- `/abs ownership transfer cancel <requestId>`

承認時は対象チャンクがロードされている必要があります。`override`は通常の移転手順ではなく、OPが障害復旧時に相手の承認を省略する操作です。必須の理由が監査へ記録されます。
