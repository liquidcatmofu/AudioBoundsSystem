# 実クライアントE2E Phase 2〜3 検証記録

検証日: 2026-12-10 JST。MCTest固定ソース版、Node.js 24系、Phase 2〜3への移行はユーザー承認済み。実行手順は [ランナーガイド](e2e-testing.md)、比較対象は [Phase 1](e2e-phase1-verification.md)。製品コード・認可仕様・loaderの変更は行わない。Phase 4、CI、音声E2E、ディメンション移動バグ修正は対象外。

## Phase 1補強

- Forgeの既存開発mainには独自の `System.exit` があるため、E2Eの `fabric.dli.main` だけをBootstrapLauncherへ切り替えた。製品の `ForgeDevelopmentLauncher` は変更していない。外側のServerLauncherを迂回して終了0だけで成功する経路を除いた。
- 停止要求は所有PIDを記したmarker、RPC停止応答、Server thread終了、delegate main復帰、Java側lifecycleの判定、OS終了コード、クラッシュ情報を別々に記録する。どれかの失敗をcleanup成功で上書きしない。JVMが0でもlifecycleが欠ければ失敗。
- JFR ThreadStartの生成元と終了時スタックで既知のTransformer残存を分類する。classpath readerに加え、shadowed TinyRemapperの `readClassAsync` → `TinyRemapperPreparedTransformerHandler.prepare` 経路も実機で確認した。ThreadPoolExecutorの仕事待ちに限って既知とし、`pool-*` という名前だけで許可しない。
- 未知の非daemonと、直接の生成元・現在のスタック・名前からABS由来と識別したdaemonは失敗する。Forgeのmodloading daemonの生成スタックにABSコンストラクタが含まれていても、直接の生成元がTransformerであるケースはABS専用と誤認しない。その他のruntime daemonも生成元をログに残す。
- 入力digestは `e2e`、各モジュールの `src`（resources/testを含む）、Gradle設定・wrapperを対象とする。監視イベントは内容hashで確認し、観測した変更は元へ戻しても記録する。OS通知を逃した瞬間的な編集まで保証するものではない。起動境界と終了時にもhashを照合する。生成物は含めない。
- run lockの所有書込み・session初期化・入力収集・実行・中断を最外側finallyで囲み、所有ファイルだけを解放する。実CLIでsession mkdirを失敗させるテストでもロック消滅を確認した。inode比較はBigIntを使用する。
- 再起動後にPIDが再利用されても、親・process groupの生成時刻と現在の生存identityに対応する子孫を追跡する。
- ForgeのPhase 0初回接続timeout原因は未確定。connectの自動再試行、接続期限の延長は追加していない。

読み取り専用 `RuntimeProbe` はMCTestのserver/render threadへ固定の観測だけをdispatchする。serverの距離・天候・時刻・生成器・構造物・ディメンション、clientの実効設定とGUIアクセス応答の受領を取得する。GUIの `access` を読み取るのは、情報未着でSaveが一時的に無効な状態を拒否成功と誤判定しないため。設置、保存、移転、破壊をこのヘルパーで代行しない。MCTest上流ソースも変更していない。

## 環境と状態分離

CleanとPersistenceは別instance/world。Persistenceだけが同じworldでサーバーを正常停止・再起動し、クライアントを再接続する。旧サーバーの正常終了と子孫消滅を確認するまで次のサーバーを起動しない。Gradleは事前準備時だけで、ゲームや再起動の親プロセスにはしない。

flat生成JSONにplains、bedrock 1層、dirt 2層、grass 1層、features/lakes無効、structure overrides空を明示した。実際の各地層とbiomeをゲーム側で確認する。view-distance=3、server/client simulation distance=5、client render distance=3、GUI scale=2、960×540、FPS=30を実行中オブジェクトから確認する。

peaceful、creative、非OP、構造物なし、mob不在、時刻6000、晴天・雷なし、自然スポーン/時刻・天候変化/火災/巡回/行商人/ファントム無効、randomTickSpeed=0、keepInventory=trueを検証する。天候観測用の小さなpredicate datapackだけを追加し、巨大fixtureや独自DSLはない。Nether/Endを無効化せず3ディメンションの存在を確認するが、移動は行わない。

## 認可・所有権・保持の検証内容

両プレイヤーは異なるoffline UUIDで、操作前後にOP=falseを確認する。管理consoleは組織・ロール・所持品・位置と環境の初期化、および状態観測に使用する。

1. AがSpeakerを通常設置し、GUI保存・再表示とserver/client NBT同期を確認。BのGUIと破壊を拒否し、一時的な権限付与後の保存成功を確認する。
2. AをorgaのMANAGERへ設定し、Bをorgaから外す。Audio Controllerを通常設置・GUI設定し、Bの拒否と状態不変を確認する。
3. 両ブロックで、AのGUIによるPersonal/PlayerTwoへの移転申請と取消を実施。所有権不変とCANCELLEDを確認する。
4. 再申請後、Aの承認ボタンが無効であることに加え、Aの通常クライアントコマンドで不正acceptを実際にサーバーへ送る。拒否メッセージ、PENDINGの保持、所有NBT不変を確認する。
5. BがGUIで正当に承認し、COMPLETED、ObjectId保持、ownership revision +1、Personal所有への変更を確認。旧所有者の設定・破壊拒否、新所有者のGUI設定成功を確認する。
6. Persistenceではサーバーを停止・再起動し、設定・所有NBT、組織・メンバー・移転履歴を比較。再接続したA/Bの権限とGUI保存を再検証し、最後にBによる通常破壊が成功することを確認する。

`tests` の件数は名前付きassertion group数。個々のassert式の数やRPC数ではない。起動・終了・入力変更・crashの失敗はgroup数とは別に総合判定へ入る。

## 内部テストと途中で検出した問題

Node標準テストは、RPC timeout/切断/不正応答、assert失敗、起動失敗、正常終了失敗、強制終了、残存/PID再利用、監視失敗、CLI中断、late interruptに加え、lock初期化失敗・入力変更/復元・スレッド分類を検証する。Javaの試験では正常停止、停止要求なし、Server thread未起動、停止不能、delegate例外、Server thread例外、既知2経路、同名を偽装した未知worker、ABS由来の汎用名daemonを区別する。

|環境|成功/全件|失敗・skip|所要秒|
|---|---|---|---:|
|Windows / Node 24.22.3 / Java 17.0.21|39/39|0 / 0|40.3|
|WSL Arch Linux / Node 24.24.0 / Java 17.0.19|39/39|0 / 0|9.0|

初期の厳密な終了検証では、FabricのTinyRemapper残存を未知として失敗させ、JFRで生成元を特定した。次のForge検証ではABSを間接呼出元に持つmodloading daemonを過剰検出したため、直接の生成元を用いるよう補正した。修正後、両loaderでserver-onlyの実効環境検証・lifecycle終了0が成立した。

最初のFabric全体実行では、移転画面を閉じた後に親の設定画面が残り、その上で新しい設定画面を開いたため保存後にワールドへ戻らず失敗した。GUIの親階層を通常closeで閉じ切ってから開くよう修正した。

その次はClean全14 groupが成功したが、Persistence準備中の破壊拒否でRPCがtimeoutした。固定MCTestの破壊待ち既定は600 tickで、Nodeの10秒期限より長い。20 tickのジェスチャーと5秒のRPC期限を明示し、ツールの「壊れなかった」というremote応答だけを許容する。通信timeout・不正応答・その他エラーは失敗のまま。creative・到達距離を確認し、最終的な拒否は必ずサーバーのblock/NBT不変で判定する。操作の自動再実行は行わない。

## 既存テストとの役割分担と未検証事項

- 認可単体テスト: `DefaultSpeechAuthorizationServiceTest` のowner/role/scope判断、`OwnershipTransferServiceTest` の移転先承認権限・revision・expiry・operator条件、`OwnershipTransferRaceTest` の権限剥奪/取消/組織archiveとの競合、`OwnershipTransferReconcilerTest` のNBT書込み間隙、`ManagementStateStoreTest` の保存・再読込み等。E2Eでこの全行列とraceを置換しない。
- Forge GameTest: BlockEntityとNBT、Controllerのサーバー状態遷移等を制御されたheadless環境で検証する。GameTestのsetBlockは実プレイヤー設置やGUI権限確認の代わりにはしない。
- E2E: 実non-OP actor、通常設置、GUI・packet往復、破壊、通常コマンドでの不正承認、所有移転、別JVM再起動・再接続の結合を確認する。

GUIの拒否と、悪意あるcustom C2S payloadの拒否は別物。今回のserver側negativeは通常プレイヤーの不正acceptコマンドと破壊要求であり、設定packet/移転packetの任意偽造・malformed payload・全受信handlerのnegative網羅は未検証。既存の認可サービス単体テストもnetwork receiver全体を起動する証明ではない。GUIの正当な保存・移転では実packetを通すが、不正payload送信の試験済みという意味にはしない。

Linuxの内部テストは実施するが、描画・音声native依存を含むLinux Minecraft実機は未検証。組織宛/公開宛の移転、expiry/race全行列、Legacy fixture、音声再生・転送、ディメンション移動、配布ABS JARの実機、CIは今回の合格範囲外。Phase 4以降には進まず、次の承認を待つ。

## 資源の扱い

既定はserver 1024 MiB、client各1536 MiBのまま。MCTest固定ソース・JDK分離・cache条件もPhase 1から維持する。初回Linux Forgeツールビルドの約7.16 GiB RSSは初回準備の値であり、通常のcache hit実行の値と混ぜない。

測定は各所有プロセスとNode/観測可能な補助プロセスのRSS。個別OS peakの和を同時peakとせず、Gradle準備とゲーム実行を別記する。共有ページ重複、サンプリングの見逃し、VRAM/外部Xvfb未計上という限界は維持する。通常のcache hit実行の測定値を以下へ記録する。

## 接続失敗と監視の補正

Forge A→B実行 `mxh55b49-forge-d64d9f` はClean 14 group成功後、PersistenceのPlayerOne接続で30秒timeoutした（全体223.2秒）。serverはFML handshake sequence 1–21を送信したが、client側の応答処理が進まない。Phase 0ではPlayerTwoだったため、特定プレイヤーや接続順を原因とは断定できない。原因は未確定のまま。

この失敗を保存した上で、診断追加commit `a09914e` で明示的に別runをB→A順に起動し、36 group成功した。失敗run内でのリトライではなく、タイムアウト解消や安定性の証明でもない。10秒pending時のthread dump採取を追加し、接続期限は延長していない。

入力監視の初期版はGradle/DrvFSのメタデータ変化を編集と誤認し、Minecraft起動前に失敗した。元・終了時digestが同じであることを確認し、イベントの内容hash確認とメタデータだけの回帰試験を追加した。最終Fabric確認の最初の起動もsandboxのCIM拒否で失敗し、inventory不明を正常終了へ読み替えなかった。所有プロセスを観測できる実行権限で別runを開始した。

## 最終実行結果

両loaderとも実装commit `a09914e84831ffac959f605076bff14ae44d2eab`、入力digest `9cd1cb8dd98fa67db96f77db7c54b01bd55684865b4b865e2923706698bfe396`。Windows、Node 24.22.3、Java 17.0.21で実施。ツールは出自・hash確認済みcache hitで、上流sourceの再ビルドなし。

|loader / 接続順|成功group|全体秒|実行段階peak RSS MiB|ABS Gradle準備peak RSS MiB|run ID|
|---|---:|---:|---:|---:|---|
|Forge / B→A|36 / 36|261.0|5973.0|1045.5|`mxh5i2cy-forge-a15c58`|
|Fabric / A→B|36 / 36|221.9|5233.5|1108.9|`mxhb5m31-fabric-e0a305`|

各loaderの内訳はClean 14、Persistence seed 14、reload 8 group。正常停止3回それぞれで要求・RPC応答・Server thread終了・delegate復帰・終了0を確認し、未知残存thread 0、既知idle Transformer worker 64、クラッシュなし。管理対象root 14個（ゲームJVM 7、argfile補助7）はすべて終了0、強制終了なし、残存なし。server 1024 MiB / client各1536 MiBをVM.flagsでも確認した。

生の結果・イベント・JFR・ログ・設定・画面・management snapshotはGit除外の `.e2e/runs/<id>/` と、保持期限から分離した `.e2e/phase23-evidence/<id>/` に保存した。巨大worldや上流sourceをGitへ追加していない。

## 通常ビルドとの分離確認

E2E init scriptなしのJava 17通常ビルドで `test build :forge:runGameTestServer --no-daemon --console=plain --max-workers=2 -Dorg.gradle.jvmargs=-Xms128M -Xmx1024M --gradle-user-home .e2e/cache/gradle-abs --rerun-tasks` を実行した。Gradle 8.8 wrapperは隔離cacheから起動し、74 task全実行、1分12秒で成功。単体テスト276件は失敗・error・skip 0、Forge GameTestは6件すべて成功。Windows/LinuxのNode内部テストは最終commitで39/39（40.3秒 / 9.0秒、失敗・skip 0）。これらの再検証はゲームの資源測定終了後に実施した。

再生成された24 JARをZIPエントリで検査し、`abs/e2e/`、`com/coolerpromc/mctest/`、MCTest内包JARは0。Phase 1承認時点 `e83c544` との差分はE2Eと文書のみで、製品source/build設定・loader version変更なし。最終run後のrun lock残存なし。workflowは変更していない。
