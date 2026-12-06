# 認可・組織管理基盤の分離計画

状態: 2026-12-07に分離計画と競合修正を承認済み。Phase 2〜5の実装・Java 17全体ビルド・単体テスト276件・Forge GameTest 6件を完了。現在の構成と残存制約はdocs/authorization-modules.md、検証とコミット根拠はdocs/authorization-extraction-verification.mdを参照。以下はPhase 1時点の調査と計画である。

調査対象 HEAD: `2b7317b477bedb7b78e47db9aa5ea23ddb74b960`。開始時の作業ツリーはクリーンで、参考コミットと一致した。巻き戻しは行っていない。Phase 1時点の変更は調査文書のみであった。

## 調査根拠

Concept.md、docs/architecture-decisions.md (特に ADR-027〜029)、docs/organization-and-authorization.md、docs/implementation-status.md、docs/runtime-speech-api-v1.md、docs/testing.md と現行ソース・テスト・各 Gradle 設定を確認した。文書内の旧「未実装」説明や過去のテスト件数は現在の実装証拠とは区別する。今回の依頼に従い既存データ互換性を維持し、旧設計文書の開発用スキーマ破棄方針は適用しない。

以下の一覧は authorization 配下の全トップレベル Java 型を対象とする。依存・参照一覧はソース内の型名照合による静的調査であり、コメント上の参照も含み、実行時のコールグラフではない。公開型はすべて現行互換性の対象とし、リポジトリ内で参照がない型も削除しない。

## 結論と依存方向

`authorization-api` と `authorization-core` を Java 17 の java-library モジュールとして追加する。依存は core → api、common → api/core、tts-addon → common とする。Minecraft・Architectury・Gson・ABS固有型を新設2モジュールへ持ち込まない。

common の通常処理は参照・管理インターフェースを使用し、core の生成・構成はサーバー接続層に集約する。既存の SpeechAuthorizationService と Registry は common の互換境界として残す。新たな汎用グローバルレジストリは作らない。

既存型をすべて直接移す方式は採用しない。SpeechPermission、OrganizationRole、sealed AuthorizationScope、SpeechAccessHandle が公開シグネチャに現れるためである。汎用型を新しい基盤パッケージに定義し、必要な既存公開型は common に互換アダプターとして残す。OrganizationId の既存文字列制約も維持する。

## 公開契約とポリシー

- api: 主体種別・主体参照、PermissionId、RoleId、OrganizationId・組織参照・状態・所属参照、汎用スコープ値、判定結果、ハンドル契約、組織照会・管理・認可インターフェースを置く。公開参照DTOは不変とする。
- core: 組織・所属更新、ロール合成、期限付きgrant評価・失効、ハンドル発行・検証、監査付き状態変更を置く。ロールの権限集合・操作に必要な権限・スコープの扱いは構築時にABS側が明示的に提供する。core が ABS の定数を参照しない。
- common: SpeechPermission と OrganizationRole の定義、音声・所有権ポリシー、Public grant の許可リスト、互換サービス、統合永続化・変換、Minecraft接続を置く。

権限IDは `abs:` 名前空間と既存enum名からの明示的な全件対応表を使う。例は `SPEECH_SYNTHESIZE → abs:speech.synthesize`。WORLD_OBJECT_TRANSFER 等も個別に対応付け、文字列の自動推測を避ける。JSONとコマンドは既存enum名を維持する。未知のIDを既存enumへ丸め込まない。新しい汎用権限の永続化対応は今回の対象外とし、既存ストアで表現できない値は書き込み前に拒否する。

OrganizationRole は ABS 定義として残す。MANAGER は現行17権限中 ORGANIZATION_MANAGE を除く16権限を明示列挙する。汎用レジストリ全体や将来登録された権限へ自動拡大しない。複数ロールは対象組織・同一プレイヤーの集合和で評価し、他組織の所属を混ぜない。既存所属はプレイヤーUUIDであり、Automation等へのロール自動付与は追加しない。

旧 AuthorizationScope は sealed のまま common に保持する。api には型IDと不変の識別フィールドからなる正規化済みスコープ値を設ける。型IDごとの構築時登録定義が形状検証・組織抽出・適用可能権限を担い、未登録型、不正な属性、未登録権限は拒否する。等価性は型IDと全識別フィールドの完全一致で、階層包含や別スコープへのgrant流用を追加しない。World Object はobject UUIDに加えてownerも識別に含め、所有権変更前のgrantが変更後に適用されない既存性質を保つ。永続化codecはABS側に残し、従来の SPEECH / STATIC_AUDIO / ORGANIZATION / WORLD_OBJECT / GLOBAL 表現へ往復変換する。

ハンドルの公開契約だけをapiに置き、実体の生成はcore内の非公開コンストラクターに限定する。検証は自サービスが発行した実体であることとissuer/token、期限を確認し、任意のインターフェース実装や自己申告フィールドを信用しない。旧SpeechAccessHandleのコンストラクターも公開しない。common内の互換ラッパーがcoreの実体を保持し、秘密値を公開しない。判定ごとに最新状態を再評価し、grantRevisionの一致だけで許可しない。非永続化と既定30秒期限を維持する。

OP発行は既存の信頼済みサーバーアダプターが実際の実行コンテキストから決定する。apiの通常ハンドルや公開DTOからOP権限を自己指定できる設計にしない。既存issueOperatorHandleの公開シグネチャは互換性上残すが、登録サービスを利用できる同一JVMの悪意あるJava Modを隔離する保証は元からない。新しい汎用公開APIへ同等の無制限OP入口を増設しない。

ABS固有の既定許可・強制拒否はcommonのポリシーとして構成する。現行の順序（ハンドル検証、権限検証、OP、組織状態、Public World Object制約、Public音声/所有者/ロール/grant）を固定し、Archived許可4権限、Public音声view/approved resolve、個人所有、Public OP設定、cancelの主体・scope照合を維持する。

## 永続化境界

core は organizations / memberships / grants とrevisionを参照する専用不変ビュー、および監査情報と mutation を渡すトランザクションポートだけに依存する。ポートは更新失敗を通知し、成功した更新と監査を同一コミットとして返す。保存先やJSONは知らない。更新用ポートはcoreの構築用SPIとし、通常の参照APIから提供しない。

common のアダプターは ManagementState.transact のコールバック内で、その時点の最新統合contentを専用ビューへ投影し、mutation適用後に対象3要素だけを戻す。事前に取得した全体snapshotで置換しない。ownershipTransfers、catalog、pronunciationDictionaryを最新contentから引き継ぎ、監査は既存storeが一度だけ追加する。統合revision、identity continuity検証、前世代の保存、書き込み成功後のcurrent切り替えを維持する。

ManagementState / Content / Snapshot / Store は common に残す。schemaVersion=1、`<world>/abs_speech/management-state.json` と `management-state.previous.json`、全DTOフィールド、enum文字列、audit detailsを維持する。Gson依存をcoreへ移さない。辞書更新とCatalog無効化は引き続き同一統合mutationで実施し、移転完了記録後のNBT適用・クラッシュ復元もABS側のままとする。

既存AtomicFilesによる主ファイル置換と前世代コピーは2ファイルをまとめたファイルシステムトランザクションではない。今回それを新たに保証したとは記述しない。保存失敗時のメモリー状態保持と主snapshotにおける状態・監査の一体性を回帰検証する。

## ABS接続箇所

| 対象 | 現在 | 変更方針 |
|---|---|---|
| ABSCommands | 組織・Public grant・移転サービスを直接new | 生成を接続層へ集約し、既存Registryを経由する認可と用途別管理契約を注入 |
| ABSNetwork | 移転サービス生成と組織名の統合状態直接参照 | 組織照会契約とABS所有権管理契約を使用 |
| WorldObjectPlacementSelections | 組織・所属を統合状態から走査 | 組織照会契約と既存認可サービスで候補表示・配置時再検証 |
| WorldObjectOwnershipReconciliation | 統合contentの移転記録参照 | common内の移転履歴参照契約を使用、復元ロジック維持 |
| ABSServerLifecycle | store初期化後に既定認可サービスを登録 | 同じ順序でadapter/core/ABS facadeを構成、停止時解除、再起動で新issuer |
| SpeechCatalog | 統合storeへCatalog更新 | commonに残し最新content上で更新 |
| PronunciationDictionary | 統合storeで辞書とCatalog無効化 | 同じ原子境界を維持 |
| AddonRuntimeTtsService | 既存SpeechAuthorizationServiceを使用 | 公開シグネチャを維持、待機後/合成直前の再判定とcancel規則を維持 |

外部連携は構築時に差し替え可能な照会・判定契約までに留める。LuckPerms/FTB Teams、外部IDの名前空間変換、ローカルとの合成優先度、停止時fallbackは実装しない。既存OrganizationId制約を外部連携の推測で変更しない。

## 実装と検証の順序

1. Phase 2: 専用状態ビューとtransaction port、ABS adapterを追加。現行サービスをその境界へ切り替える。古いsnapshot取得後にCatalog/辞書/移転が更新されても消えない回帰試験、失敗時の状態・監査・revision保持を追加する。
2. Phase 3: apiを追加し汎用契約と明示変換を導入。既存公開型・コンストラクター・メソッド・enum・sealed境界を維持したまま接続する。
3. Phase 4: coreへ標準実装を抽出。ABS facadeから委譲し、汎用単体テストをcoreへ移動、既存型互換テストと音声/所有権テストはcommonに残す。テスト削除・アサーション緩和はしない。
4. Phase 5: 全サブプロジェクトへのLoom/Architectury/Minecraft一律設定をModモジュールだけの設定へ変更。api/coreはjava-libraryとJava 17のみ。既存Mod設定を維持し、commonのAPI利用者へapi依存を公開する。Fabric/Forge本体JARへapi/coreをそれぞれ一度だけ同梱し、Addonには重複同梱しない。開発run・GameTestのruntime classpathにも接続する。transitive falseとshadowBundleの現在の指定を踏まえ明示設定する。
5. 各段階で対象コンパイルと回帰テストを実施してレビュー可能な単位を維持する。最終的に設計文書・実装状況・testing記録を更新し、次のADRとして依存方向・互換層・永続化境界を記録する。

最終検証はJava 17で `./gradlew clean test build`、`./gradlew :forge:runGameTestServer`、`git diff --check`。新設モジュールはMinecraft起動不要のcompile/testを実行し、依存グラフとソース・成果物でABS/Minecraft/Architecturyへの逆依存と循環を検査する。ルートGradle構成時に既存Mod用プラグインを解決することと、新設モジュールのコンパイル/runtime依存は区別する。

組織作成/複数所属/複数ロール/Archive/Tombstone、grant期限・失効・完全scope一致、全主体種別、外国issuer/偽実装/期限切れハンドル、権限変更後の再評価、未知の主体・権限・scope拒否を確認する。現行コードは主体providerの登録認証を担当しないため、未知主体の扱いは既存Anonymous Public読み取りとの区別を明示してテストし、主体認証モデルを勝手に変更しない。

現行storeで生成した旧JSON fixtureを保存し、新実装で読み込み・更新・再読み込み、前世代保持、provenanceと全scope形状を確認する。既存ManagementStateStoreTestにはこれらの一部と破損拒否・no-op拒否・ID連続性検証があるため再利用する。I/O失敗、他ドメイン更新保持、移転/NBT復元、辞書/Catalog原子性、TTS認可、停止/再登録は追加・既存回帰試験で確認する。両loader JARのクラス重複と欠落も検査する。

Phase 1時点では、ビルド・単体テスト・GameTest・実機検証は実行していなかった。過去のtesting記録は今回の成功証拠にしない。承認後の実装時に結果と根拠コミットを記録し、手動検証と自動検証を区別する。

## 承認事項

この構成と互換アダプター方針によるPhase 2〜5は承認・実装済みである。汎用6型は不必要な互換型の複製を避け、既存FQNのままAPIへ移動した。公開API破壊、保存スキーマ変更、権限・ロール・所有権の意味変更、外部依存追加は計画に含めない。実装中に必要となった場合は選択肢と影響を提示して再度停止する。

## 全クラスの依存・参照と配置方針

次の一覧で「互換」は旧公開型をcommonへ残して汎用契約または実装へ変換・委譲する意味である。「保存」は現在のJSONへの関与を示し、新設モジュールにcodecを移す意味ではない。

| 現行型 | 同パッケージ依存 | パッケージ外の参照元 | 保存との関係 | 配置方針 |
|---|---|---|---|---|
| AuthorizationGrant | AuthorizationScope, SpeechActorRef, SpeechPermission | ABSCommands | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| AuthorizationScope | GlobalAuthorizationScope, OrganizationAuthorizationScope, SpeechAuthorizationScope, StaticAudioAuthorizationScope, WorldObjectAuthorizationScope | AddonRuntimeTtsService, SpeechAdminApiHandler, SpeechReviewProvenance | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| DefaultSpeechAuthorizationService | AuthorizationScope, ManagementState, ManagementStateSnapshot, Organization, OrganizationAuthorizationScope, OrganizationId, OrganizationStatus, SpeechAccessHandle, SpeechActorRef, SpeechActorType, SpeechAuthorizationDecision, SpeechAuthorizationScope, SpeechAuthorizationService, SpeechPermission, SpeechScope, StaticAudioAuthorizationScope, StaticAudioOwnership, WorldObjectAuthorizationScope, WorldObjectOwner | ABSServerLifecycle | 状態参照・更新（Registry除く） | coreへ汎用実装抽出、ABS部分と互換はcommon |
| GlobalAuthorizationScope | AuthorizationScope | PronunciationDictionary, SpeechAdminApiHandler, SpeechCatalog | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| ManagementState | AuthorizationScope, ManagementStateContent, ManagementStateSnapshot, ManagementStateStore, SpeechActorRef | ABSNetwork, PronunciationDictionary, SpeechCatalog, WorldObjectOwnershipReconciliation, WorldObjectPlacementSelections | 統合保存本体/状態 | common維持 |
| ManagementStateContent | AuthorizationGrant, Organization, OrganizationId, OrganizationMembership, OwnershipTransferRequest | PronunciationDictionary, SpeechCatalog | 統合保存本体/状態 | common維持 |
| ManagementStateSnapshot | ManagementStateContent, SpeechAuditEvent |  | 統合保存本体/状態 | common維持 |
| ManagementStateStore | AuthorizationGrant, AuthorizationScope, GlobalAuthorizationScope, ManagementStateContent, ManagementStateSnapshot, Organization, OrganizationAuthorizationScope, OrganizationId, OrganizationMembership, OrganizationRole, OrganizationStatus, OwnershipTransferRequest, OwnershipTransferStatus, SpeechActorRef, SpeechActorType, SpeechAuditEvent, SpeechAuthorizationScope, SpeechPermission, SpeechScope, StaticAudioAuthorizationScope, StaticAudioOwnership, WorldObjectAuthorizationScope, WorldObjectId, WorldObjectOwner |  | 統合保存本体/状態 | common維持 |
| Organization | OrganizationId, OrganizationStatus | ABSCommands, ABSNetwork, OwnershipTransferScreen, WorldObjectPlacementSelections | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| OrganizationArchiveConfirmations | Organization, OrganizationId, SpeechActorRef | ABSCommands | 実行時処理。ハンドル/確認は非永続 | common維持 |
| OrganizationAuthorizationScope | AuthorizationScope, Organization, OrganizationId | WorldObjectPlacementSelections | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| OrganizationId | Organization | ABSCommands, ABSNetwork, AudioControllerTomlConfig, SpeakerTomlConfig, WorldObjectIdentityNbt, WorldObjectPlacementSelections | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| OrganizationManagementService | AuthorizationScope, GlobalAuthorizationScope, ManagementState, ManagementStateContent, ManagementStateSnapshot, Organization, OrganizationAuthorizationScope, OrganizationId, OrganizationMembership, OrganizationRole, OrganizationStatus, SpeechAccessHandle, SpeechActorRef, SpeechAuthorizationDecision, SpeechAuthorizationService, SpeechPermission | ABSCommands | 状態参照・更新（Registry除く） | coreへ汎用実装抽出、ABS部分と互換はcommon |
| OrganizationMembership | Organization, OrganizationId, OrganizationRole, SpeechPermission |  | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| OrganizationRole | SpeechPermission | ABSCommands | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| OrganizationStatus |  | WorldObjectPlacementSelections | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| OwnershipTransferReconciler | OwnershipTransferRequest, OwnershipTransferStatus, WorldObjectIdentity | WorldObjectOwnershipReconciliation | 実行時処理。ハンドル/確認は非永続 | common維持 |
| OwnershipTransferRequest | OwnershipTransferStatus, SpeechActorRef, WorldObjectId, WorldObjectOwner | ABSCommands, ABSNetwork | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| OwnershipTransferService | AuthorizationScope, GlobalAuthorizationScope, ManagementState, ManagementStateContent, ManagementStateSnapshot, Organization, OrganizationId, OrganizationStatus, OwnershipTransferRequest, OwnershipTransferStatus, SpeechActorRef, SpeechAuthorizationDecision, SpeechAuthorizationService, SpeechPermission, WorldObjectAccessPolicy, WorldObjectAuthorizationScope, WorldObjectId, WorldObjectIdentity, WorldObjectOwner | ABSCommands, ABSNetwork | 状態参照・更新（Registry除く） | common維持 |
| OwnershipTransferStatus |  | ABSNetwork | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| PublicGrantManagementService | AuthorizationGrant, AuthorizationScope, GlobalAuthorizationScope, ManagementState, ManagementStateContent, ManagementStateSnapshot, SpeechActorRef, SpeechActorType, SpeechAuthorizationScope, SpeechPermission, SpeechScope | ABSCommands | 状態参照・更新（Registry除く） | Public制約はcommon、grant更新機構はcore |
| ScopedSemanticId | Organization, OrganizationId, SpeechScope |  | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| SpeechAccessHandle | AuthorizationScope, SpeechActorRef | AddonRuntimeTtsService, RuntimeTtsService, TTSAddonCommand, WorldObjectPlacementSelections | 実行時処理。ハンドル/確認は非永続 | apiへ汎用契約抽出、common互換 |
| SpeechActorRef | SpeechActorType | ABSCommands, ABSNetwork, AddonRuntimeTtsService, PronunciationDictionary, SpeechAdminApiHandler, SpeechCatalog, SpeechReviewProvenance, TTSAddonCommand, WorldObjectAccess, WorldObjectPlacementSelections | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| SpeechActorType |  | ABSCommands, PronunciationDictionary, SpeechCatalog, TTSAddonCommand | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| SpeechAuditEvent | AuthorizationScope, SpeechActorRef |  | 保存型の直接/間接構成要素（codecはStore） | apiへ汎用契約抽出、common互換 |
| SpeechAuthorizationDecision |  | AddonRuntimeTtsService, WorldObjectAccess, WorldObjectPlacementSelections | 実行時処理。ハンドル/確認は非永続 | apiへ汎用契約抽出、common互換 |
| SpeechAuthorizationScope | AuthorizationScope, SpeechScope | TTSAddonCommand | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| SpeechAuthorizationService | AuthorizationScope, SpeechAccessHandle, SpeechActorRef, SpeechAuthorizationDecision, SpeechPermission | ABSServerLifecycle, AddonRuntimeTtsService, TTSAddonCommand, WorldObjectAccess, WorldObjectPlacementSelections | 状態参照・更新（Registry除く） | common維持 |
| SpeechAuthorizationServiceRegistry | AuthorizationScope, SpeechAccessHandle, SpeechActorRef, SpeechAuthorizationDecision, SpeechAuthorizationService, SpeechPermission | ABSCommands, ABSNetwork, ABSServerLifecycle, AddonRuntimeTtsService, TTSAddonCommand, WorldObjectAccess | 実行時処理。ハンドル/確認は非永続 | common維持 |
| SpeechPermission |  | ABSCommands, ABSNetwork, ABSServerLifecycle, AddonRuntimeTtsService, SpeakerBlock, WorldObjectAccess, WorldObjectPlacementSelections | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| SpeechScope | Organization, OrganizationId | TTSAddonCommand | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| StaticAudioAuthorizationScope | AuthorizationScope, StaticAudioOwnership |  | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| StaticAudioOwnership | Organization, OrganizationId |  | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| WorldObjectAccessPolicy | SpeechAccessHandle, SpeechActorRef, SpeechAuthorizationDecision, SpeechAuthorizationService, SpeechPermission, WorldObjectAuthorizationScope, WorldObjectIdentity, WorldObjectOwner | ABSNetwork, AudioControllerBlockEntity, WorldObjectAccess | 実行時処理。ハンドル/確認は非永続 | common維持 |
| WorldObjectAuthorizationScope | AuthorizationScope, WorldObjectId, WorldObjectOwner |  | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| WorldObjectId |  | WorldObjectIdentityNbt, WorldObjectLocator | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| WorldObjectIdentity | WorldObjectId, WorldObjectOwner | ABSCommands, ABSNetwork, AudioControllerBlockEntity, AudioControllerTomlConfig, OwnedWorldObject, SpeakerBlockEntity, SpeakerTomlConfig, WorldObjectAccess, WorldObjectIdentityNbt, WorldObjectOwnershipReconciliation | 保存型の直接/間接構成要素（codecはStore） | common維持 |
| WorldObjectOwner | Organization, OrganizationId | ABSCommands, ABSNetwork, AudioControllerBlockEntity, SpeakerBlockEntity, WorldObjectIdentityNbt, WorldObjectPlacementSelections | 保存型の直接/間接構成要素（codecはStore） | common維持 |
