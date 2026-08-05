---
navigation:
  parent: index.md
  title: 組織とROLE
  position: 5
---

# 組織とROLE

組織は、同じ駅名でも会社ごとに異なる読み方や音源、所有機器を安全に分離するための単位です。

組織の作成とアーカイブはOP専用です。アーカイブは削除ではなく、新しい変更を止めてID、記録、監査履歴を残します。アーカイブには理由と60秒以内の再確認が必要です。

主なコマンド:

- `/abs organization member list <organization>`
- `/abs organization member set <organization> <player> <ROLE>`
- `/abs organization member remove <organization> <player> [reason]`
- `/abs organization role list`
- `/abs organization role describe <ROLE>`

ROLEは `VIEWER`、`EDITOR`、`REVIEWER`、`OPERATOR`、`BUILDER`、`MANAGER` です。`MANAGER`は組織内のメンバー管理と所有権移転を含みますが、サーバー全体のOP権限ではありません。
