# Dynamic Speech の認可と単一音源の解決案

基準は main `b302d9383ca663599759a5f43214037859b593e2`。G・H は管理 API と更新の認可を扱う。N は接続設計のみ。組織管理 WebUI、Inventory、複数音源の組み立て、一括準備・生成、Manual Provider は含めない。

## 所属と許否

所属の正本は `ScopedSemanticId`。新規入力は `publicId` または `organization` で生成し、文字列境界では `parse` と `value` で照合する。構文の検証に加えて組織の存在と状態を確認する。別途指定された scope と矛盾する入力は拒否する。本文、表示名、作成者、審査者、保存先から所属を補わない。静的 Library の権限ビットを使わない。

既存の SpeechAssetKey は voiceProfile、locale、semanticId、pronunciationRevision、synthesisProfileRevision の順を維持する。永続 ID は既存 canonicalizer の UTF-8 JSON に対する SHA-256 で、key-format version は 1。所属不明の旧 ID は OP の調査・復旧対象に隔離し、再ハッシュや Public への移行を行わない。通常編集と明示的な再登録を区別する。

次表は ACTIVE 組織で例外 Grant のない単一ロールの境界。承認済み閲覧には一覧・検索・詳細・試聴を含む。審査は対象種別の権限で分ける。複数ロールと期限付き Grant は現在の対象 scope でのみ評価する。

| 主体 | 承認済み閲覧 | 未承認候補・審査来歴 | 辞書編集 | 審査 | 解決・合成 |
|---|---|---|---|---|---|
| Viewer | 可 | 不可 | 不可 | 不可 | 解決のみ |
| Editor | 可 | 同一 scope の辞書編集項目のみ | 編集・提出可 | 不可 | 解決のみ |
| Reviewer | 可 | 可 | 不可 | 辞書・Catalog | 解決のみ |
| Operator | 可 | 不可 | 不可 | 不可 | 両方 |
| Builder | 可 | 不可 | 不可 | 不可 | 解決のみ |
| Manager | 可 | 可 | 可 | 辞書・Catalog | 両方 |
| OP | 全 scope | 調査・復旧を含む | 可 | 両方 | ライフサイクルに従う |
| Anonymous | 管理 API 不可 | 不可 | 不可 | 不可 | 承認済み Public の解決のみ |

Operator と Builder の閲覧・解決は既存の OrganizationRole に含まれる。Public の承認済み閲覧には既存の SPEECH_VIEW 判定と管理 API の本人確認を要求する。ARCHIVED は承認済みの閲覧・解決のみを維持し、通常の更新・生成を止める。TOMBSTONED は履歴の調査に限る。撤去確認の全体拒否は維持する。

## 編集・提出・審査の確定事項

Editor 単独でも同一 scope の未承認辞書の本文・読み・Provider 固有表現を取得し、編集・提出できる。一覧、検索、直接指定、更新応答のいずれにも審査来歴を含めない。未承認音源の試聴は許可しない。

| 辞書操作 | 必要な権限 | 操作後の状態 |
|---|---|---|
| 新規作成・内容編集 | PRONUNCIATION_EDIT | UNREVIEWED |
| 審査への提出 | PRONUNCIATION_EDIT | NEEDS_REVIEW |
| 提出された版の承認・拒否 | PRONUNCIATION_REVIEW | APPROVED または REJECTED |

内容編集で以前の承認は失効する。提出と審査では内容を変更しない。兼任者はそれぞれの権限で操作でき、自己審査禁止は設けない。審査来歴は要求本文から受け取らず、実際の主体と対象 scope を記録する。

Catalog の手動登録は既存の信頼済み内部処理と認証済み OP に限定する。CATALOG_REVIEW は審査のみを許可する。Manager を含め、組織ロールによる登録権限の追加は保留する。

## G・H の実装と検証

認証済みの `/api/speech` 配下で Catalog と辞書を検索・参照する。一覧の絞り込み、直接取得、試聴、審査履歴、Provider 一覧には同じ要求内の管理状態を使う。非 OP には全体の revision と更新時刻を返さない。Provider 一覧は可視 Catalog のメタデータに含まれる ID に限り、エンジンの能力を判定しない。試聴は排他区間外で実ハッシュを確認し、送信前に本人と資源を再確認する。

辞書は `POST /api/speech/pronunciations` または部分更新の PATCH で編集し、`/pronunciations/submit` と `/pronunciations/review` で提出・審査する。旧画面から内容と承認をまとめて送る操作は OP でも拒否する。画面側の分離は I で扱う。Catalog の審査対象は NEEDS_REVIEW。AVAILABLE からの直接承認や最終判定済みの同一版の再審査は許可しない。旧 ID の復旧は OP に限定した個別操作で、一括変換や復旧画面は含まない。

ManagementState.transact 内で本人・OP・現在時刻、最新の組織状態、権限、受付時の対象、指定された期待版を照合する。辞書の発音版より古い同一 ID・locale の Catalog 項目は同時に STALE とし、遅れて届いた旧版の登録も拒否する。期待版が省略された場合に比較できるのはサーバー受付後の変化までで、以前にクライアントが閲覧した時点との一致は保証しない。

2026-12-21、Windows、Temurin 17.0.21.1、Gradle 8.8。実装コミット `59ebd60`。Java 376 件（common 329、authorization-api 3、authorization-core 7、tts-addon 37）、Forge GameTest 必須8件、Forge・Fabric 本体と Addon の build が成功した。Java 8 での初回起動は依存解決前に停止し、Java 17 を明示した。実クライアント・PCM 全体は今回実行していない。

- SpeechCatalogConcurrencyRegressionTest は Catalog 入力列挙中に辞書を更新する。修正前は STALE の期待に対し APPROVED が残った。修正後は無関係な追加項目と STALE の両方が残る。
- SpeechManagementWorkflowTest は同じ版への並行編集で成功・監査・管理 revision 増分が各1件であること、保存失敗、再読、組織・locale の分離を確認する。新規作成時に期待版を指定した場合の null 参照も再現し、競合拒否に修正した。
- SpeechAdminApiAuthorizationTest と SpeechAdminHardeningTest で API の認可、失効、試聴、履歴の分離を確認した。既存の canonical key の golden vector は変更していない。

## N の接続案（未実装・API 変更は要承認）

SpeechRequest は voiceProfile と content.locale を持つ。SpeechRequestId は要求の識別子で、semanticId と二つの revision は指定できない。ResolutionPolicy.standard() に PREPARED_FULL_UTTERANCE は含まれず、AddonRuntimeTtsService は現在、合成権限の検査を経てキャッシュ・新規合成・字幕を扱う。このままでは承認済みの一件を一意に選べない。

1. 既存の要求・TTSBridge v1 を保持し、prepare と checkAvailability に同じ追加引数を取る overload を提案する。引数は ScopedSemanticId、pronunciationRevision、synthesisProfileRevision、SpeechScopeFallback を持つ値。既存実装では未対応を返し、明示指定を破棄して合成へ進まない。cancel は既存の要求 ID、主体、scope で処理する。
2. PREPARED_FULL_UTTERANCE の明示許可と有効な AccessHandle の scope を検査し、SPEECH_RESOLVE_APPROVED を確認する。voiceProfile と content.locale を加えて SpeechAssetKey を構成し、Catalog の完全一致、APPROVED、対応する発音版、手動限定指定、期限を照合する。availability と prepare は同じ選択規則を使い、後者で再認可する。
3. SCOPE_ONLY はその一件のみ。ORGANIZATION_THEN_PUBLIC は明示された汎用音声で、認可済みの組織候補が利用できない場合に限り、同じ localId を publicId で構成する。同一主体で Public を別途認可し、同じ版を要求する。独立した Public 版を使う場合は代替キーの明示指定を別途検討する。失権や不正な要求を fallback で救済しない。Anonymous と Archived は合成検査の前に承認済み解決を行い、欠損時は合成せず終了する。
4. SpeechAudioAssetStore.resolve は実ファイルの位置とサイズを検査する。Catalog に長さはないため、既存の有界 worker で実ハッシュと Ogg 再生時間を確認し、再認可と対象世代の照合後に一つの PreparedSpeechSegment と字幕・来歴を返す。ID やハッシュを持つ PreparedSpeech 自体には再生権を付与しない。
5. 再生側にはサーバーが確認できる要求主体と選択キーを渡す。Speaker のブロック操作権と所有主体の音声利用権を確認する。現在の startTrack と deliver は静的参照を前提とするため、Dynamic Speech 用の認可を分離し、SpeakerPlaybackSession、配信、停止と追跡を共有する。開始時の ID、ハッシュ、時間、字幕を固定し、停止でトークンと追跡を解除する。新規配信・途中参加・次元再同期は現在の主体と承認状態を再確認し、同じ世代に限り経過時間を使う。新しいループでは再解決する。聴取者に所属を要求しない。

N のレビューでは、代替キーの版、短命ハンドル失効後の実行主体の再取得、単一字幕の既存パケットへの対応、再生中の音源を GC から保護する期間を確認する。管理状態や通信形式の変更はここでは決めない。
