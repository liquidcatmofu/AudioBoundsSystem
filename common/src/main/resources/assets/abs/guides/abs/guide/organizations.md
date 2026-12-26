---
navigation:
  parent: index.md
  title: 組織とROLE
  position: 5
---

# 組織とROLE

組織は、同じ駅名でも会社ごとに異なる読み方や音源、所有機器を分離して管理するための任意アドオン機能です。ABS Permissions アドオン（`abs_permissions`）を導入したサーバーで利用できます。

組織の作成とアーカイブは OP 専用です。アーカイブは削除ではなく、新しい変更を止めて ID・記録・監査履歴を残します。

主なコマンド:

- `/abs organization member list <organization>`
- `/abs organization member set <organization> <player> <ROLE>`
- `/abs organization member remove <organization> <player> [reason]`
- `/abs organization role list`
- `/abs organization role describe <ROLE>`

ROLE は `VIEWER`、`EDITOR`、`REVIEWER`、`OPERATOR`、`BUILDER`、`MANAGER` です。`MANAGER` は組織内のメンバー管理・所有権移転などを含みますが、サーバー全体の OP 権限ではありません。

ABS Permissions アドオンを導入していない場合、組織 ID・所属・grant・ACL などの保存データは保持されますが、組織管理 UI・コマンド操作・審査操作は利用できません（機能なしの診断を返します）。標準の音源・Speaker・Controller・Bounds・Catalog・発音辞書はそのまま利用できます。
