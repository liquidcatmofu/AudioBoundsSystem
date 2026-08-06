---
navigation:
  parent: index.md
  title: 機器の所有権と移転
  position: 6
---

# 機器の所有権と移転

SpeakerとControllerは、設置時に `Personal`、`Organization`、`Public` のいずれかへ帰属します。現在の所有者は各設定画面で確認できます。

`ABS管理端末`を右クリックすると、現在の設置帰属、参加組織、ROLE、設置に使用できる帰属を確認・変更できます。端末から選んだ帰属は、変更またはログアウトまで有効です。Sneakしながら右クリックすると、利用可能な帰属を順番に切り替えます。端末はクリエイティブタブ、または `/give @s abs:ownership_management` で入手できます。

画面に表示されても `WORLD_OBJECT_PLACE` を持たない組織は選択できません。端末やクライアントの表示は権限そのものではなく、設置時にはサーバーが組織状態と権限を再検査します。

既定では全プレイヤーがPublicを選択でき、Public機器を設定・再生・リンク・撤去・移転できます。サーバー管理者はワールドの `serverconfig/abs-authorization.toml` でPublicをOP限定にできます。また、ログイン直後の既定帰属をPersonalまたはPublicから選べます。設定はサーバー再起動時に読み込まれます。

```toml
[ownership]
public_requires_op = false
default_placement_owner = "PERSONAL"
```

設置前の選択:

- `/abs ownership place personal`
- `/abs ownership place organization <organization>`
- `/abs ownership place public`

コマンド選択は既定で30分間です。末尾に1〜1440の分数を付けると有効時間を変更できます。

移転は対象機器を8ブロック以内で見ながら申請します。座標入力は不要です。申請後の操作はrequest IDだけで行えます。

- `/abs ownership transfer request personal <player>`
- `/abs ownership transfer request organization <organization>`
- `/abs ownership transfer request public`
- `/abs ownership transfer list`
- `/abs ownership transfer accept <requestId>`
- `/abs ownership transfer reject <requestId> [reason]`
- `/abs ownership transfer cancel <requestId>`

承認時は対象チャンクがロードされている必要があります。`override`は通常の移転手順ではなく、OPが障害復旧時に相手の承認を省略する操作です。必須の理由が監査へ記録されます。
