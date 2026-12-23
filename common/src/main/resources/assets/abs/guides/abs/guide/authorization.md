---
navigation:
  parent: index.md
  title: 権限モード
  position: 7
---

# 権限モード

ABS 単体では、認証済みプレイヤーが音源・Speaker・Controller・Bounds・Catalog・発音辞書を通常どおり閲覧・試聴・再生・登録できます。

## ABS 単体（標準編集モード）

`serverconfig/abs-authorization.toml` で編集方針を設定します。

```toml
[editing]
allow_edit_others = true
```

- `true`（既定）: 他のプレイヤーの登録物・所有ブロックも共同編集できます。
- `false`: 自分の登録物・所有ブロックのみ編集できます。他人の所有物や所有者不明の資源は編集できませんが、閲覧・利用・再生は引き続き可能です。OP は常に管理できます。
- フォルダーの既存 ACL、組織所属、grant、所有権、審査状態は保持されますが、単体モードの通常操作の追加条件にはなりません。
- 新規登録・ブロック設置は許可され、通常プレイヤーの新規配置は本人所有になります。所有権移転、組織・メンバー・grant 管理、Library ACL 管理、審査・承認操作は ABS Permissions アドオン導入時のみ利用できます。
- 単体モードで新規登録した Dynamic Speech は検証・保存後に利用可能になります。既存の未承認・拒否・STALE 状態は自動変更されません。

## ABS Permissions アドオン導入時

`abs_permissions` を導入すると、従来の組織・所属・ROLE・grant・静的 Library の READ / WRITE / CONFIGURE・資源単位の認可・所有権移転・審査ワークフローが有効になります。

- アドオンの認可が優先され、単体モードの `allow_edit_others` は適用されません。
- アドオン未導入時は標準編集モードで起動し、詳細管理画面・操作は非表示または機能なしの診断になります。
- アドオンの初期化エラーや判定例外は標準の許可へフォールバックせず、安全に拒否して診断を残します。

詳細は `docs/authorization-addon.md` と `docs/authorization-modules.md` を参照してください。
