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

辞書は `POST /api/speech/pronunciations` または部分更新の PATCH で編集し、`/pronunciations/submit` と `/pronunciations/review` で提出・審査する。旧画面から内容と承認をまとめて送る操作は OP でも拒否する。画面側の分離は I で実装した（後述）。Catalog の審査対象は NEEDS_REVIEW。AVAILABLE からの直接承認や最終判定済みの同一版の再審査は許可しない。旧 ID の復旧は OP に限定した個別操作で、一括変換や復旧画面は含まない。

ManagementState.transact 内で本人・OP・現在時刻、最新の組織状態、権限、受付時の対象、指定された期待版を照合する。辞書の発音版より古い同一 ID・locale の Catalog 項目は同時に STALE とし、遅れて届いた旧版の登録も拒否する。審査では閲覧した対象の指定を必須とする。編集等で期待版を省略した場合はサーバーの受付後の変化のみを検出する。

### 審査要求と正規形

| 審査 | 閲覧時の応答 | 承認・拒否の要求 |
|---|---|---|
| 辞書 | 対象項目の revision | 同じ semanticId・locale に対する expectedRevision（整数） |
| Catalog | 審査可能な NEEDS_REVIEW 項目の generation | 同じ keyId に対する expectedGeneration（文字列） |

審査者は一覧・詳細で内容と一緒に得た値を送る。サーバーは要求受付時の項目と最新の項目を比較し、同じトランザクション内で閲覧時の値も検証する。指定漏れと世代不一致は HTTP 409。権限のある審査者は再取得して内容を確認し直す。古い要求に最新値を自動補充しない。I 以前の画面からの世代指定のない審査も拒否する。

Catalog の値は永続キー ID、実音源の contentHash、当該キーに対する最新の catalog.* 監査イベント UUID をコロン区切りで連結し、UTF-8 の SHA-256 を計算する。旧一括登録など個別イベントのない項目では UUID 部分は空。既存の一括登録は同一キーを置換せず、個別再登録は対象キーの監査イベントを同時に追加する。A → B → A と戻しても旧世代は無効になる。別キーの更新は影響しない。クライアントでは不透明な値として扱い、認可には利用しない。非 OP には Catalog 全体の版や更新時刻を返さない。今後監査の圧縮や対象キーを記録しない置換経路を加える際は、この前提を再検討する。

新規入力では ScopedSemanticId.parse(id).value() と入力の一致を要求する。Web 登録・編集は DTO による正規化の前にも検査する。たとえば `public: station.tokyo` は `public:station.tokyo` に読み替えない。既存の非正規形・不正形式は通常の検索結果と更新対象から隔離し、OP の調査対象として保持する。旧 unscoped データ専用の復旧操作はそのまま残す。全文検索の大文字小文字の扱いは資源の同一性判定に使わない。

### 初回 G・H 検証

2026-12-21、Windows、Temurin 17.0.21.1、Gradle 8.8。実装コミット `59ebd60`。Java 376 件（common 329、authorization-api 3、authorization-core 7、tts-addon 37）、Forge GameTest 必須8件、Forge・Fabric 本体と Addon の build が成功した。Java 8 での初回起動は依存解決前に停止し、Java 17 を明示した。実クライアント・PCM 全体は今回実行していない。

- SpeechCatalogConcurrencyRegressionTest は Catalog 入力列挙中に辞書を更新する。修正前は STALE の期待に対し APPROVED が残った。修正後は無関係な追加項目と STALE の両方が残る。
- SpeechManagementWorkflowTest は同じ版への並行編集で成功・監査・管理 revision 増分が各1件であること、保存失敗、再読、組織・locale の分離を確認する。新規作成時に期待版を指定した場合の null 参照も再現し、競合拒否に修正した。
- SpeechAdminApiAuthorizationTest と SpeechAdminHardeningTest で API の認可、失効、試聴、履歴の分離を確認した。既存の canonical key の golden vector は変更していない。

### マージ前の検証

2026-12-21、Windows、実装コミット `5b52bed6c04aebffd89893af5d5d588eacff38e1`。初回 common 試験は 331 件中 2 件失敗。既存の OP による Catalog 審査と兼任者による辞書審査が閲覧値を送らず 409 を受けた。成功ケースに対象指定を追加し、省略時の拒否は別途検査した。修正後は Java 378 件（common 331、authorization-api 3、authorization-core 7、tts-addon 37）、Forge GameTest 必須 8 件、両ローダーの本体・Addon ビルドが成功した。

- SpeechAdminApiAuthorizationTest で辞書の編集・再提出、同一キーでの音源置換と元音源の再登録、指定漏れ、最新世代の審査を確認した。拒否前後は監査を含む管理状態全体を比較した。
- SpeechManagementWorkflowTest で非正規形の Public・組織 ID、不正形式と旧 ID を保存し、通常の登録・編集拒否、正規 ID の更新後の非干渉、再読後の同一性を確認した。canonical key format v1 と既存 golden vector は変更していない。

### Linux の実クライアント回帰

対象は同じ `5b52bed`。Ubuntu 24.04、Java 17.0.21.1、Node.js 24.22.3、接続順 ab。[push ビルド](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/50695667029) 成功。[手動 final](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/50695666361) は 7/8 ジョブ成功。配布 JAR の本体単独と TTS Addon 同梱は両ローダーで成功した。

| 初回実行 | Forge 成功 | Fabric 成功 |
|---|---:|---:|
| all（所有権、認可、永続化、静的 Library を含む） | 42 | 42 |
| audio | 13 | 13 |
| integration（TTS、再合成を含む） | 4 | 4 |
| acoustic-probe / bounds / control / sync | 3 / 10 / 4 / 7 | 3 / 10 / 4 / 7 |
| dimension | 未起動 | 未起動 |

[初回 dimension](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/50695666361/job/156432746851) は Maven Central の HTTP 429 により MCTest 準備時の依存関係を解決できなかった。Forge mxwhkoov-forge-9b0875、Fabric mxwhl1t7-fabric-32e181 とも判定 0 件。初回全体は失敗のまま記録する。

[同じ SHA の dimension 単独実行](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/50696231034) は Forge mxwivfz4-forge-808919 と Fabric mxwizika-fabric-98c941 で各 3 件成功。初回の各 83 件と合わせ、実クライアント試験は各 86 件、合計 172 件成功した。

G・H の審査 API の拒否・成功は Java の HTTP ハンドラー試験で検証した。既存 MCTest は既存機能の回帰確認を目的とし、新しい審査 UI の検証は含まない。

## I の実装と検証

画面は既存の WebUI、認証済み Web RPC、HTML・CSS・JavaScript を使い、`me.isOp` による音声管理画面の一律制限を撤廃した。`音声管理` は認証済みの主体に表示し、Public／Organization の scope 選択、検索、審査状態による絞り込み、詳細・発音版・合成プロファイル版の表示、条件付きの審査と履歴、必要時のみの試聴を提供する。クライアントはロールや権限名の RBAC 規則を複製せず、サーバーが返す scope 能力と項目ごとの操作可否だけを使う。

### 権限情報 API と項目能力

- 読み取り専用の `GET /api/speech/access` を追加した。現在の主体が利用できる Public と組織 scope だけを返し、TOMBSTONED は除外、ACTIVE と閲覧可能な ARCHIVED は含める。資源がまだ存在しない ACTIVE scope も編集権限があれば含める。各 scope の `canView`、`canEditPronunciations`、`canReviewPronunciations`、`canReviewCatalog` は既存の認可サービスで判定する。非 OP に全体 revision や更新時刻は返さない。
- Catalog 項目は `canPreview`、`canReview`、`canViewHistory` を返し、`canReview` の NEEDS_REVIEW 項目だけに不透明な `generation` を返す。発音項目は `canEdit`、`canSubmit`、`canReview`、`canViewHistory` を返す。`reviewProvenance` は従来どおり許可された主体だけに含める。クライアントは権限のない音源情報や非 OP 向けの全体 revision を取得・表示しない。
- 新規入力は選択 scope に対応する正規形 prefix を初期値にし、文字列を読み替えずにサーバーへ送る。空の scope でも `canEditPronunciations` が true なら新規作成できる。
- 一覧・検索・詳細・試聴・審査・履歴の各 API は従来の認可、件数・入力制限、監査を維持する。G・H の認可を緩和する変更はない。

### 画面操作と障害処理

- Catalog は scope、検索条件、審査状態で絞り込み、詳細、試聴、発音版、合成プロファイル版を表示する。承認・却下は `canReview` の項目だけに表示し、閲覧時に得た `generation` を `expectedGeneration` として送る。古い審査要求に最新の世代を自動補充・再送しない。履歴は `canViewHistory` の項目だけに表示し、クリック時だけ取得する。
- 試聴はボタンのクリック時だけ音源を取得し、事前読み込みや一括取得をしない。画面を閉じる場合、scope を変更する場合、更新する場合は再生を停止して Object URL と参照を解放する。
- 発音辞書は内容編集（新規・編集で UNREVIEWED）、提出（NEEDS_REVIEW）、審査（APPROVED／REJECTED）を独立した操作にした。旧編集フォームの審査状態選択欄を撤去した。Editor は同一 scope の未承認項目を編集・提出でき、Reviewer 単独には編集操作を表示しない。編集は閲覧時の revision を `expectedRevision` として送り、審査も閲覧時の revision を必須にする。編集・提出・審査を一括送信しない。
- 401 は認証失効として画面を破棄して再認証を案内する。内部状態、scope、一覧、編集ダイアログの識別子を無効化し、進行中の取得・保存・試聴要求を中断する。遅延応答は状態照合で破棄し、破棄後の画面操作で例外を起こさない。
- 403 と 404 はどちらも権限情報と可視資源を再取得する。操作対象の1行だけを削除せず、失効した scope の他の資源・操作を残さない。再取得中と失敗時は旧権限・旧一覧を消去して操作を無効化し、フィルター操作でも旧スナップショットを再表示しない。編集中の入力内容は保持するが、サーバーから最新権限を確認できるまで保存を無効化する。409 は対象変更を通知して最新情報の確認を求め、自動更新・自動再送しない。
- 編集ダイアログは一覧の取得世代と独立したダイアログ世代を持ち、保存開始時の対象・revision・scope・ダイアログ世代を固定する。古い保存結果は別のダイアログを閉じたり別対象のエラーを表示したりせず、409 の自動再送も行わない。
- scope 切替時は進行中の取得を中断し、scope と要求世代を照合して古い応答を破棄する。これにより別 scope の表示混入を防ぐ。
- 試聴は同時に1件だけ取得する。取得中の同一項目への連打は追加要求を発生させず、別項目への切替は前の要求を中断する。画面終了・scope 切替・更新時は進行中の取得を中断し、不要な応答を再生しない。常駐処理や音源キャッシュは追加しない。

### I の検証

2026-12-22、Windows 11、Temurin 17.0.21.1、Gradle 8.8、Node.js 26.14.0、Google Chrome 159.0.8154.113。Java 381 件（common 334、authorization-api 3、authorization-core 7、tts-addon 37）、Forge GameTest 必須 8 件、Forge・Fabric 本体と Addon の build が成功した。追加の `SpeechAdminAccessApiTest` は `/access` の scope 列挙、空 scope、ARCHIVED、TOMBSTONED 除外、Public grant の期限、項目別操作可否を確認した。

`node e2e/speech-admin-browser.mjs` はテスト専用ループバック fixture（`SpeechAdminBrowserFixture`）上で実 `SpeechAdminApiHandler`、`ManagementState`、`SpeechCatalog`、`PronunciationDictionary`、`SpeechAudioAssetStore` を使い、ヘッドレス Chrome を CDP で操作して 15 ステップすべてに成功した。確認範囲は Viewer／Editor／Reviewer／兼任者／Manager／OP の表示・操作差、別組織の非表示と非干渉、Public と ARCHIVED の制限、空 scope での正規形 ID 新規作成、編集→提出→却下→再編集→承認、旧 revision と旧 generation の競合拒否と入力保持、A→B→A 差し替え後の旧審査拒否、複数資源を持つ組織からの除名後の 404 による全可視範囲更新、403 権限失効時の再取得と非表示化、権限再取得の遅延・失敗中の旧一覧非表示、遅延保存応答と別編集ダイアログの隔離、並行要求中の 401 セッション失効、試聴の遅延読み込み、連打・切替・画面終了時の中断と解放、未承認音源の試聴拒否、scope 切替中の遅延応答破棄、静的 Library 表示と既存 TTS ダイアログの回帰である。fixture の `/api/me`、Library、TTS 一覧は画面回帰用の固定応答である。

実 Minecraft クライアントの `integration` シナリオ（固定 VOICEVOX 互換 Provider、Forge・Fabric、Node.js 24.11.1、Java 17/21）にも `speech-admin-api-and-preview-over-web-rpc` を追加し、実 WebUI→Minecraft Web RPC 経由で `/api/speech/access`、Catalog 登録・審査、発音辞書の作成・編集・提出・審査、非 OP の全体 revision 非公開、承認済み Ogg 試聴と未承認試聴拒否を確認して両ローダーで成功した。

## 発音版と N の判断事項

現行の requireCurrentPronunciation は同じ Scoped ID と locale の辞書が存在し、音源の発音版がそれより小さい場合に拒否する。今回の世代照合はこの登録・承認ポリシーを変えない。

| 例 | 現在の動作とリスク |
|---|---|
| 辞書 2、音源 1 | 登録・審査時に旧版を拒否する。辞書更新時に古い音源を STALE にする |
| 辞書 2、音源 3 | 将来版という理由では拒否されない。辞書が 3 に進んでも同じ版の音源は STALE にならず、事前の承認が残り得る。4 に進めば STALE になる |
| 辞書なし、音源 1 | 辞書なしでも他の条件を満たせば登録・承認できる。後から辞書 1 を作っても過去の音声とその読みの一致は証明できない |
| 辞書と音源が同じ版 | 辞書の審査状態は音源とは独立する。辞書が未承認や拒否でも、版の一致だけで音源の適切性は判断できない |

N では辞書依存の音源に対して同一 scope・locale、両者の APPROVED、現在版との完全一致を要求する案を推奨する。先行承認済み音源については当該辞書の成立後の再審査または生成来歴の検証が必要かを別途決める。辞書不要の音源の扱いも未確定であり、版 0 を自動的に辞書不要とはみなさない。Public fallback の場合にも Public 側でこれらを独立に照合する。別 scope の同じ版番号は同じ読みを意味しない。

## N の接続案（未実装・API 変更は要承認）

SpeechRequest は voiceProfile と content.locale を持つ。SpeechRequestId は要求の識別子で、semanticId と二つの revision は指定できない。ResolutionPolicy.standard() に PREPARED_FULL_UTTERANCE は含まれず、AddonRuntimeTtsService は現在、合成権限の検査を経てキャッシュ・新規合成・字幕を扱う。このままでは承認済みの一件を一意に選べない。

1. 既存の要求・TTSBridge v1 を保持し、prepare と checkAvailability に同じ追加引数を取る overload を提案する。引数は ScopedSemanticId、pronunciationRevision、synthesisProfileRevision、SpeechScopeFallback を持つ値。既存実装では未対応を返し、明示指定を破棄して合成へ進まない。cancel は既存の要求 ID、主体、scope で処理する。
2. PREPARED_FULL_UTTERANCE の明示許可と有効な AccessHandle の scope を検査し、SPEECH_RESOLVE_APPROVED を確認する。voiceProfile と content.locale を加えて SpeechAssetKey を構成し、Catalog の完全一致、APPROVED、対応する発音版、手動限定指定、期限を照合する。availability と prepare は同じ選択規則を使い、後者で再認可する。
3. SCOPE_ONLY はその一件のみ。ORGANIZATION_THEN_PUBLIC は明示された汎用音声で、認可済みの組織候補が利用できない場合に限り、同じ localId を publicId で構成する。同一主体で Public を別途認可し、同じ版を要求する。独立した Public 版を使う場合は代替キーの明示指定を別途検討する。失権や不正な要求を fallback で救済しない。Anonymous と Archived は合成検査の前に承認済み解決を行い、欠損時は合成せず終了する。
4. SpeechAudioAssetStore.resolve は実ファイルの位置とサイズを検査する。Catalog に長さはないため、既存の有界 worker で実ハッシュと Ogg 再生時間を確認し、再認可と対象世代の照合後に一つの PreparedSpeechSegment と字幕・来歴を返す。ID やハッシュを持つ PreparedSpeech 自体には再生権を付与しない。
5. 再生側にはサーバーが確認できる要求主体と選択キーを渡す。Speaker のブロック操作権と所有主体の音声利用権を確認する。現在の startTrack と deliver は静的参照を前提とするため、Dynamic Speech 用の認可を分離し、SpeakerPlaybackSession、配信、停止と追跡を共有する。開始時の ID、ハッシュ、時間、字幕を固定し、停止でトークンと追跡を解除する。新規配信・途中参加・次元再同期は現在の主体と承認状態を再確認し、同じ世代に限り経過時間を使う。新しいループでは再解決する。聴取者に所属を要求しない。

N のレビューでは、代替キーの版、短命ハンドル失効後の実行主体の再取得、単一字幕の既存パケットへの対応、再生中の音源を GC から保護する期間を確認する。管理状態や通信形式の変更はここでは決めない。

## 2026-12-23 standard-mode registration and optional review addon

Catalog/pronunciation validation, scope derivation, canonical IDs, revisions, `STALE` invalidation and atomic `ManagementState` persistence remain in ABS common. In standard mode (no `abs_permissions`), a valid player registration is saved and becomes usable (`Catalog AVAILABLE` / pronunciation `APPROVED`) without another player's approval; existing unapproved/rejected/invalid/STALE states are preserved and never auto-approved. Review submission/approval/rejection, legacy recovery and provenance workflow are provided by `permissions-addon` (`PermissionsReviewOperations`) and return `REVIEW_WORKFLOW_UNAVAILABLE` without it. New registrants and existing registrants recovered from append-only audit events are trusted server context, not display names. See [authorization-addon.md](authorization-addon.md).
