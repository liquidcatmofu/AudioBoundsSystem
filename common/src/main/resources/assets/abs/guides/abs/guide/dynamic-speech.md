---
navigation:
  parent: index.md
  title: Dynamic Speech
  position: 8
---

# Dynamic Speech

Semantic IDは、表示文章ではなく「何を案内しているか」を表す安定した識別子です。鉄道案内ならTransit Announcement Moduleなど、Requirementを作る側が `station.mtr:12345` のように付与します。TTS Providerが自動で決める値ではありません。

同じSemantic IDでも、組織スコープ、Locale、Voice Profile、発音改訂、合成プロファイル改訂によって別の音声として解決されます。

手動音源と発音には `UNREVIEWED`、`NEEDS_REVIEW`、`APPROVED`、`REJECTED` のレビュー状態があります。承認済み手動音源だけを使うポリシーでは、未承認の音源は再生候補になりません。

`prepare`はキャッシュ、手動音源、ライブ合成、字幕フォールバックから期限内の結果を解決します。`cancel(requestId)`は、まだ実行中のProvider待機・合成・変換を止めたいときに使います。すでに完了したrequest IDへcancelしても、作成済みの不変資産や再生済み音声を削除する操作にはなりません。
