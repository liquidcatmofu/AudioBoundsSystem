---
navigation:
  parent: index.md
  title: 権限モード
  position: 7
---

# 権限モード

標準の `SCOPED` は、組織ROLE、個人所有、Public grantを検査するマルチプレイ向けモードです。

将来のサーバー設定では、次の簡略モードも予定しています。

- `OWNER_OR_OP`: 個人所有者とOPを中心に運用し、組織ROLEを展開しない
- `TRUSTED_SERVER`: ログイン済みプレイヤーへ日常的な設定・再生を許可する
- `DISABLED`: ABS固有のスコープ権限検査を日常操作では行わない

`DISABLED`でも、オブジェクトID、改訂番号、距離、監査、確認は無効になりません。組織アーカイブ、OP override、監査管理などの破壊的・全体管理操作はOP専用のままです。CC:Tweaked等の外部連携が自動的に管理者になることもありません。

簡略モードは未実装です。現在の実装は `SCOPED` として動作します。
