# Phase 6 後の ABS 本体監査と Milestone 2.5 完了案

2026-12-13、取得した origin/main `e303c3f46260289a6dcbcb91dc6176f667e9f3eb` を静的に監査した。監査後、[静的 Library 仕様](static-audio-authorization.md) と S1〜S10 が確定した。A・B1・B2 は承認済み。C・D1・D2 は通常公開を止めたままレビュー待ち。以下の実装調査は変更前の記録。実装後の状態は [C・D1・D2 の検証記録](testing.md#static-library-cd1d2-review) を参照。

**結論**　検証の Phase 6 は完了。Dynamic Speech の Milestone 0〜2 は各時点の範囲で完了し、2.5 は部分実装。組織の権限を判定できても、保存・再生する個々の音源と組織の対応は保証できない。旧形式は非破壊で拒否し、新形式の公開は後続の利用経路が揃うまで保留する。Milestone 3 は引き続き保留する。

## 判定と証拠

「実装済み」はコード経路あり、「検証済み」は記録された条件で成功、「部分実装」は仕様の一部のみ、「未実装」は対象経路なし、「旧仕様」は後続判断で置き換わった記述。実装と検証を別に評価する。クラス名は特記以外 common の製品ソースを指す。

| 領域 | 現行判定 | 根拠と保証の限界 |
|---|---|---|
| 配信・設定 | 実装済み。Concept §1、2-3、5 の独立 HTTP 音声配信と TOML を中心にした復元像は旧仕様 | ADR-016〜018、WebRpcService、AudioTransferService。ブラウザーは loopback、本人性と転送は Minecraft 経由。ブロックは NBT が正本。TOML 自動取込はない |
| 固定 3D・操作・再同期 | 実装済み、下記条件で検証済み | SpeakerPlaybackSession、SpeakerPlaybackDelivery、SpeakerAudioManager。開始時の音源を保ち、対応クライアントへ次元単位で同期。旧版との通常再生成功から新同期機能の利用可否は推定しない |
| 範囲・字幕 | 部分実装、既存減衰と単一字幕の状態は検証済み | SpeakerConfigScreen で形状・寸法・曲線を編集。AudioBounds は境界で無音。Concept §2-2 の外側フェード、ワールド内の範囲可視化・直接編集、§2-4 の複数時刻キューは未実装。SubtitleOverlayManager は音源単位の表示・消去を扱う |
| WebUI・静的 TTS | 実装済み、限定検証済み | 既存 TTSBridge v1、LibraryTts、FFmpeg、アップロード、キャッシュ。固定応答 Provider での成功は全実エンジン・ブラウザー操作の保証に含めない |
| 認可・ワールド | 基盤実装済み、部分検証 | ADR-029〜031、authorization-extraction-verification.md。組織、ロール、期限付き grant、handle、設置選択、操作権、移転・復旧、監査。管理端末は選択と閲覧用。コマンドと移転 GUI があっても管理 WebUI は未実装 |
| Dynamic Speech | 部分実装 | AddonRuntimeTtsService は要求受付・実行時の判定、キャッシュ／ライブ合成、PreparedSpeech 生成、取消制御を実装。SpeechAudioAssetStore の登録と OP 試聴は可能。承認済み Catalog 優先解決、辞書による組織別読み分け、結果の通常再生は未実装 |
| 将来機能 | 未実装 | 移動 3D、独立 2D、時刻同期字幕、Inventory／Coverage、Manual Provider、CC:Tweaked・MTR・CRN。Concept §7 の Phase 番号、E2E Phase、Dynamic Speech Milestone は別系列 |

### 検証記録の読み方

- [5A](e2e-phase5-verification.md) は観測 PoC。[5B〜C](e2e-phase5bc-verification.md) の次元移動失敗は修正前の再現。[5D](e2e-phase5d-verification.md) で準備通知と再同期を導入し、Forge・Fabric で旧版 `c02b679` との新旧両方向・混在を含む配布試験に成功。
- [5E〜F](e2e-phase5ef-verification.md) では認証・CSRF・再接続、VOICEVOX 互換の 503／timeout／復帰、重複登録と再生、異次元の同座標での別音源と解放を観測。実転送途中の強制遷移や通知遅延の実機注入は未確認。Null バックエンドの進行確認とミックス後の波形測定を区別する。
- [6A〜E と最終回帰](e2e-phase6-verification.md) によると、Linux で両ローダーの PCM Probe／Control／Bounds／Sync が成功。Wave Writer で減衰、回転、混音、操作、キャッシュ再生を測定。Windows Bounds は履歴整理の EBUSY 後、隔離再試行で各 61 点・10 ゲート成功。全形状×曲線の実測、連続移動の過渡応答、広帯域成分の原因、実スピーカー出力は保証外。
- マージ前 `226ef2d` の Java 17 CI・Forge GameTest、Linux Phase 5 全体は成功。各ローダーで audio 13/13、dimension 2/2、integration 4/4、認可・配布 smoke も通過。Linux PCM は既存成功分を再利用。同 SHA から監査基準への差分は検証記録のみ。[リリース確認表](release-checklist.md) の未チェック項目はリリース対象ごとの判断として残す。

## Milestone 2.5 の境界監査

### 静的 Library

| 操作 | 実際の判定 | 欠けている判定 |
|---|---|---|
| 一覧・詳細・試聴 | ABSLibrary.access/listAccessible、ABSNetwork のフォルダー・項目取得、LibraryApiHandler。UUID 所有者と OP は管理可。本人または祖先フォルダーからの allowedPlayers 共有は利用のみ（ADR-008） | READ の共通判定。表示名・参照先・試聴にも同じ可視性が必要 |
| 登録 | UUID ルート、子は親の所有者を継承。子作成、アップロード、静的 TTS 作成、Sequence 作成は canManage | 格納先の WRITE と登録後の Owner・Organization、変換完了時の再判定、各 step の利用権 |
| 編集・削除 | 名前・共有、TTS 再合成、Sequence 更新、個別削除・フォルダー再帰削除は管理者限定。ルート削除は禁止 | 削除対象の子孫、別所有者への参照、削除後の保存済み設定・再生中セッションの扱い。通常音声の独立した編集 API を仮定しない |
| ブロック設定 | ABSNetwork は CONFIGURE と対象変更時の LINK 等を確認。BlockConfigApiHandler はオンライン OP 限定で Speaker の lib: 存在を確認 | 設定者が選べるかと、保存先所有者が継続利用できるかの両方。GUI 一覧の絞り込みだけでは直接参照を検証できない |
| 起動・実行 | プレイヤー操作の TRIGGER、Controller と Speaker の所有関係を判定。ControllerQueuePlan は Sequence を展開し、AudioControllerBlockEntity と SpeakerBlockEntity は LibraryRef で解決 | LibraryRef は actor・所有者を受け取らない。手動／赤石／待機後の各 step で、元 Sequence と実音源、送出元と到達先の現在の権利を照合できない |

StaticAudioOwnership と StaticAudioAuthorizationScope は型・マッピング・管理状態の表現まで存在する。LibraryFolder の ownerUuid／ownerName／parentId／allowedPlayers に新設計の独立した Organization と6ビット権限は存在しない。ABSAuthorizationPolicy の Personal 静的所有者特例は SPEECH_VIEW のみ。静的 CRUD 専用の SpeechPermission はなく、Public ワールド操作の開放設定も静的管理権を意味しない。

### 組織・音声管理

- 組織作成・確認付き archive は OP、メンバー管理は Manager／OP、Public grant は OP のコマンドがある。WebUI にはこれらとワールド所有権移転の管理面がない。管理端末、ブロック画面、OP 専用 BlockConfigApiHandler を同一視しない。
- SpeechAdminApiHandler は一覧・Ogg 試聴・状態変更・辞書 upsert を一律オンライン OP に制限。SpeechAssetKey と PronunciationEntry は文字列 semanticId を許し、ScopedSemanticId.parse を必須にしていない。辞書の照合は semanticId と locale。接頭辞のない既存値の所属は復元できない。レビュー来歴は player／GLOBAL、管理イベントは SYSTEM／GLOBAL。どちらも資源の所属証明には使えない。
- Viewer の承認済み限定、Reviewer の候補閲覧・審査、Editor の内容編集を分離する必要がある。現行 upsert は内容と reviewStatus を同時に受け取る。Public の匿名承認済み解決と認証済み管理画面の一覧は別操作。Archived は承認済み解決の許可があっても実際の resolver がない。Tombstoned の ID 保留と全資源撤去の確認も別要件。

### コード上の照合点

行番号は監査基準時点。既存の公開 API を拡張するかどうかは、次の制約を踏まえて決める。

- `ABSLibrary.java:89–109,131–169` は UUID をルート ID に使い、子作成時に親の ownerUuid を UUID として読む。組織 ID をそのまま代入する案は互換にならない。`LibraryApiHandler.java:413–424,476,567,591` では静的 TTS と Sequence の登録・更新を確認した。
- `ABSNetwork.java:272,322,382–410` の設定・参照経路、`AudioControllerBlockEntity.java:225–255` のリンク判定、`SpeakerBlockEntity.java:205` の解決は別の処理。組織 Controller から Public Speaker へのリンクが許されても、その Speaker から組織限定音源を流せるかは別に決める必要がある。
- `SpeechAdminApiHandler.java:57,124–138,190–207`、`SpeechCatalog.java:39–50,67–92`、`PronunciationDictionary.java:35–64` を照合。OP の入口判定、項目の来歴、管理更新の監査主体はそれぞれ異なる責務を持つ。
- `SpeechRequest` と `SpokenContent` は音声プロファイル、本文、locale、発音ヒント等を扱い、対象の scoped semantic ID と両 revision を直接指定する欄がない。`AddonRuntimeTtsService.java:137–162,228–257` は承認済み解決の権限を確認しても Catalog を検索しない。同じ表示文から組織や対象キーを推測しないことが判断 5 の前提になる。

### 競合と再利用

1. ADR-030 で対処済みのメンバー更新・移転は、変更する管理状態上で再認可する。OP は信頼した Minecraft 側の入力。移転の管理コミット後に NBT を反映し、中断は再照合で復旧する。全経路が一つのトランザクションに入るわけではない。
2. SpeechCatalog.updateStatus／commit と PronunciationDictionary.upsert は別クラスの synchronized。Catalog が一覧を読み、辞書更新が旧音源を STALE にし、先の一覧で Catalog を置換すると無効化が失われ得る。静的分析上の競合候補で再現未実施。対象の再取得、認可、期待 revision、差分適用、辞書と STALE、実行者・対象 scope の監査を同じ ManagementState.transact 内で確定する案。拒否時は成功監査・revision を増やさない。
3. Library は別ファイル群。Web RPC で確認後に FFmpeg／Provider 待ち、共有解除・削除・archive、古い認可で公開、という順序があり得る。ADR-009 のメタデータ最終公開は権限の直列化を保証しない。変換は既存 worker で行い、公開直前に対象の同一性と現在権限を確認し、競合する変更と公開を順序付ける境界を先に設計する。再読だけでは再確認後の競合が残る。管理トランザクション内に外部 I/O を持ち込まない。
4. [authorization-api/core](authorization-modules.md) の組織管理、所属情報、既存 Registry とサーバー本人確認を再利用する。静的 Library では OrganizationDirectory の同一 snapshot から所属を判定し、ロール和集合や grant による追加許可を通さない。他領域は既存の判定を維持する。

## 承認が必要な選択

以下は推奨案。現行の認可契約・保存形式・通信形式には適用していない。

静的 Library の判断 1〜3 は [確定仕様](static-audio-authorization.md) に統合。旧共有を含む無版データは非破壊で拒否する。以下の Dynamic Speech の判断は引き続き保留。

4. **所属と監査**　明示 scope を求める計画に対し、既存の正規 scoped ID から所属を導出すれば canonical bytes を維持できる。推奨は新規入力で factory を必須化し、旧 unscoped 値は OP 管理に留める案。独立フィールドを保存する案では ID との不一致拒否と schema 互換が必要。自動 Public 化・再ハッシュはしない。審査時の監査主体を実行者へ変更し、システム処理と区別することも承認対象。
5. **2.5 の出口**　計画は既存連携での Public 解決を要求する一方、準備済み解決は M3 にある。推奨は既存 API で表現可能な承認済み単一音源の読み取り専用解決までを 2.5 に含め、Inventory・複数分割・生成は M3 に残す案。要求からキーを一意に指定できない場合は API 変更を別審議する。代案は 2.5 を認可判断までに狭め、実解決と Archived 再生の受入を明示的に移すこと。現行の終了条件は未達のまま。

## レビュー単位と依存順

各行を独立差分とし、依存先が揃うまで外部に操作を公開しない。A は静的 Library の確定仕様を反映し、既存の組織・音声管理の検討を妨げない。新規依存・常駐スレッド・試験基盤拡張は計画に含めない。回帰は各行の変更点に限定して既存試験に追加する。

| 単位 | 前提 | 範囲と受入条件 |
|---|---|---|
| A 互換仕様 | 静的 S1〜S10 | 操作別許否表、既存共有の差分、失効点、旧形式廃止と対象外の契約を記録 |
| B1 基本判定 | A | OP → Owner → Organization → Others の最初の一致、6ビット、ロール非依存、取得失敗を確認 |
| B2 保存・旧形式廃止 | B1 | 初期値・作成時コピー、版判別、往復、旧データの非破壊拒否、公開停止を確認 |
| C READ | B2 | Web・ゲームの一覧、詳細、名称、試聴、参照で同じ判定。非表示項目の直接指定も確認 |
| D1 WRITE | C | アップロード、静的 TTS、改名、Sequence 編集と参照先 READ。変換中の失権・削除で公開しない |
| D2 CONFIGURE | C | 共有・権限変更と削除の影響を表示。子の権限不足・対象変更時に再帰削除を開始しない |
| D3 移転・組織変更 | D2 | 起案、双方承認、期限、対象 revision、組織変更時の再確認と監査。ブロック移転は別経路 |
| E 設定保存 | C | パケットと Web で既存ブロック権限、設定者と実行主体の READ を確認。拒否時は設定を変更しない |
| F 実行 | D1〜D3、E | 手動・赤石、キュー、移転後、再接続・次元同期で READ を再評価。許可時は開始音源・順序・停止を維持 |
| G 音声所属と参照 | 判断 4 | ID と scope の対応、一覧・詳細・試聴の絞り込み。二組織の同一表示名、旧 ID、Viewer と Reviewer、Public の境界を確認 |
| H 辞書・Catalog 更新 | G | 編集と審査を分離し、最新状態上で認可・監査。並行 STALE、脱退、archive、監査失敗で更新消失や部分成功がない |
| I 音声管理 WebUI | H | scope と操作別に候補を表示し、旧 OP 操作を維持。権限失効後の送信をサーバーで拒否し再取得 |
| J 組織・メンバー WebUI | 既存の管理契約 | 既存管理サービスを RPC に接続。閲覧範囲、Manager の自組織限定、OP 作成・単回の期限付き archive 確認、本人性・CSRF を確認 |
| K Public grant WebUI | J | OP 限定、既存 allowlist・期限・取消・監査をコマンドと照合。Automation／Integration に組織管理権を渡さない |
| L 移転 WebUI | J、F | 可視依頼、双方の権限、期限、対象 ID・revision、OP 理由、未ロード時の拒否を既存サービスに合わせる。遠隔操作範囲は公開前に承認 |
| M ライフサイクル | D3、H | 静的資源の組織関連付け・反映待ち検査は実装済み。Dynamic Speech と未ロード物件を含む撤去確認は未完了。確認不能なら tombstone を許可しない。履歴保持と ID 再利用禁止を確認 |
| N Public 解決 | H、M、判断 5 | 承認済みだけを解決し、Anonymous／Archived で未承認・欠損から合成しない。SCOPE_ONLY と明示的な Public fallback を区別 |

完了判定では、既存の組織仕様の Required tests と各差分の証拠を対応付ける。特に二組織で同じ表示名に異なる読みを保存し、一般・共有・管理者・連携の各経路で越境しないこと、失権や移転後にも成立することを確認する。未解決の出口条件を成功扱いにしない。

## ABS 本体と後続機能

| 機能 | 最短の前提と分離点 |
|---|---|
| 範囲の可視化・編集 | M3 非依存。現行 AudioBounds の読み取り表示から進め、編集は既存 CONFIGURE と保存応答に接続。可視化だけなら所有モデル変更を待たない |
| 独立フェード幅 | 可視化と別差分。Concept の外側拡張と現行の境界無音で到達範囲が変わる。旧設定の曲線を維持する既定値、内外境界、配信距離、NBT・TOML・パケット互換の承認後に実装 |
| PreparedSpeech 再生 | F と解決結果の利用許可が前提。単一 immutable asset から開始し、停止・再同期・寿命を確認。複数 segment は M3 と接続。ハッシュ単独を権限にしない |
| 移動 3D・2D | 固定ブロック以外の再生主体、宛先、停止・再同期の契約を先に決める。3D は追従対象消失・次元移動、2D は個別宛先と非空間化を別々に扱う。M3 非依存 |
| 時間同期字幕 | 再生開始・途中参加のオフセット、停止と差替えを共通化。単一字幕への互換と複数 cue の通信表現を決定後に実装。静的音源でも利用可能にする案 |
| Dynamic Speech | 2.5 完了 → M3 中立 SpeechRequirement・Inventory・準備・Coverage → M4 安全な Manual Pack → M5 A.I.VOICE2 手動プリセット。M6 は中立要求と再生・字幕・代替案を模擬連携で統合 |
| CC:Tweaked・MTR・CRN | CC は安定した機器 ID と限定 grant、静的制御なら F、音声解決なら N 以降。MTR は要求変換、CRN は運行情報から要求を構築。案内は M6、車外追従は移動 3D、車内個別配信は 2D に依存。各連携固有型は Core／TTS に入れない |
