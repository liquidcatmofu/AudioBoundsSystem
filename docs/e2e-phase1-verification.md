# 実クライアントE2E Phase 1 検証記録

検証日: 2026-12-10 JST。基盤実装commit: `192c81c`、最終のRPC所有者照合・終了監視修正: `d45a712`。Phase 1はユーザー承認に基づく固定ソース版MCTestと最小シナリオの基盤整備。実行手順は [ランナーガイド](e2e-testing.md)、過去の比較対象は [Phase 0](e2e-phase0.md)。Phase 2以降へは進めていない。

## 固定条件と隔離

- Windows x64、Node 24.22.3、Temurin Java 17.0.21+9でABS/Minecraftを実行。MCTestのビルドのみTemurin 21.0.12.1+1を使用。
- MCTest上流 `CoolerProYT/MC-Test`、commit `90f84b5d536bd4493d453c00ace2f32cda9baccd`、MIT。取得URL、ソースZIP・LICENSE・Gradle配布物のSHA-256、ビルド条件は [lock](../e2e/mctest.lock.json) に固定。
- ABSのForge 47.4.10、Fabric Loader 0.19.3 / API 0.92.9+1.20.1、Architectury Loom 1.7.435は更新していない。Fabric Loaderは実行時statusでも0.19.3を確認した。製品Javaコード・製品Gradle定義・CI workflowへの変更もない。独自MCTestソースフォーク・npm依存は追加していない。
- MCTestの固定ビルドはGradle 9.7.1、Loom 1.14.10、Java target 17。署名された公式バイナリという意味での出自保証ではなく、取得ハッシュ・固定条件・ローカルビルド記録・全成果物ハッシュによる検証である。依存検証メタデータは初回取得時に生成して保存する。

recipe 2のWindowsキャッシュ:

|loader|cache key|実行用mctest.jar SHA-256|
|---|---|---|
|Forge|`72a4caeab97cb7575b9f4a7ef06a33170bb75fc7e3ba1553ff4a41e779ee10c3`|`8201f79835d138e54032f1cc612754057c420f458052e871d3c77e359261e1f3`|
|Fabric|`a247477fb6b671dfb9807809fe87cf462cc55cb5cba6f35db09917efdefa90ea`|`a0bee84f97f7aab02d23ef795c934a6bde4c426db304412b4e9b459aacfdf667`|

LinuxのキャッシュkeyはForge `9a3c5c9f300abfe5384e75a149fbfd1924b66ec7ff28d4606843ad7ffb978919`、Fabric `e79f9f1dcdb2e2b100cd46f89abd809888e1497b83cb2f02471f3fc8f1e0f8fb`。Forge実行用JAR SHA-256は `2a0706c3197b1ba23163d89ff75cdcef0360cdfe6ff79362817f974b97f76938`、Fabricは上表と同一。OS/JDKが異なる成果物は別keyで管理し、全環境でのbit一致は要求・主張しない。

Fabric配布名前空間JARのSHA-256は `93bbec5dd08f583f46c51c2c48f92b963a52dc807a738155225073777f0f183f`。新しいLoomによる配布JARのガードは削除せず、上流が生成するnamed開発用JARをテストランタイムへ注入する。旧Loomで配布MCTest JARをremapできたという判定にはしない。

各キャッシュには条件全文、JDK実バージョン、OS、init script digest、全ファイルhashとビルド時刻のmanifestを保存。通常実行のログでverified cache hitを確認し、上流ソース再ビルドは行われなかった。取得ソース・巨大出力はGit除外し、成功ビルドの展開ソースと中間成果物は削除した。

## 停止と接続の調査

### Fabricの正常終了失敗

Gradleを切り離したraw serverでも再現した。`mxgbd5u4-fabric-13d34c` は約111秒、JFR採取 `mxgbn24r-fabric-ab77ab` は約122秒で終了失敗。両方とも強制cleanupを実施した**失敗**であり、残存0を正常終了とは扱っていない。

world保存後にServer threadが消え、mainが戻ってDestroyJavaVMが待機していた。thread dumpとJFRのThreadStartイベントで、32本の非daemon `pool-2-thread-*` が `ThreadPoolExecutor.getTask` に残ることを確認。生成元スタックは `CompletableFuture.supplyAsync` → `dev.architectury.transformer.transformers.classpath.ReadClasspathProviderImpl.read:103`。対象はArchitectury Transformer **5.2.91**のclasspath reader poolであり、MCTest由来とは断定しない。

製品ライブラリ更新やprivate field操作を避け、テスト専用mainを設けた。delegate mainの復帰と実際のServer thread終了を両方確認し、残存非daemonスレッドを記録して通常の `System.exit` でshutdown hookを実行する。Server thread未起動、捕捉した例外、寿命超過は失敗する。外部からの強制終了とは区別する。このmain自体も、正常停止後のworker残存・例外・停止不能・Server thread未起動を実Javaプロセスでテストした。

`TransformerRuntime` の公開APIにはpoolを閉じる操作がないことを `javap` でも確認した。代替は上流の修正を待つ、製品側のTransformer/Loomを更新する、またはprivate poolを反射で操作する方法。製品依存の更新と内部実装への依存を避け、今回はテスト専用entry pointによる終了管理を選択した。ライブラリ自身のpool管理が修正されたという意味ではない。

診断証跡は当該runの `server-threads.txt`、`thread-starts.jfr`、`thread-starts.json`。通常実行では `post-server-threads.txt` と `result.json` で停止の前提・終了コードを確認する。

### Forge初回接続timeout

Phase 0の初回A→BでBがMinecraftの30秒接続timeoutとなった事象は、サーバーのFML registry handshake送信までは追跡できたが、根本原因は未確定。今回のGradle切離し後のA→BとB→Aは、両クライアントとも最初のconnectで成功した。無条件リトライは追加していない。ゲーム接続RPCの期限は45秒で、Phase 0の60秒から延長していない。今回の成功だけで原因解消とは結論しない。

旧debug.logの比較では、Aはregistry snapshot注入とconfig sync応答まで進む一方、Bは `Starting new vanilla impl connection` の後にFML受信/応答ログがない。サーバーはBへ23:35:37〜38にsequence 1〜21を送信し、23:36:07に切断された。単にworld参加後の待機不足ではなくlogin handshake中で停止している。パケット採取・失敗時thread dumpが旧runにないため、Netty受信・Render threadへの引渡し・当時の資源競合のどれが原因かは確定できない。新ランナーは失敗時のthread dump等を保存し、再現時の切分けに備える。

## ランナー内部の検証

Node標準 `node --test e2e/tests/*.test.mjs`:

|実行環境|成功/全件|失敗・skip|所要時間|
|---|---|---|---|
|Windows、Node 24.22.3、Java 17.0.21|34/34|0 / 0|101.6秒|
|WSL Arch Linux、Node 24.24.0、Java 17.0.19|34/34|0 / 0|6.0秒|

実際のmock WebSocket接続でtimeout・切断・不正JSON/id/envelope・並行応答・中断を確認。実サブプロセスで起動失敗、非ゼロ終了、正常停止待ち、強制終了、orphan、残存検出、PID再利用、監視失敗、無関係プロセス保護、CLI中断、cleanup中の中断を確認。WindowsのSIGINTはhandlerを明示発火する試験、Linuxは実SIGINTであり同じOS信号送信とは主張しない。アサーション失敗、キャッシュ破損/条件偽装、パストラバーサル、保持対象選択、Java argfileの日本語・空白・quoteも検証する。

最終修正で、起動時・cleanup RPC再接続時ともPIDだけでなくgameDirとOSの生成時刻、終了済みでないことを照合する。異なるgameDir・終了済み・PID再利用を拒否する回帰テストを追加した。またWindowsの33件版再検証は32成功/1失敗だった。CIM queryが待機期限を超えて古いプロセス一覧を返し、終了済みCLIを強制終了扱いする問題を検出したため、判定直前にinventoryを再確認する修正と回帰テストを追加した。修正後の34件は両OSで成功。Windowsの所要時間はCIM応答負荷に依存し、初回32件の17.4秒より長かった。ログは `.e2e/runner-tests-windows-final-34.log` と `.e2e/runner-tests-linux-final-34.log`。

Linuxは既存WSLのJDKと、公式SHA-256確認済みのportable NodeをGit除外ディレクトリへ置いて実行。システム設定・既存JDK・パッケージは変更していない。Linux Minecraft実機はXvfbがないため未実行であり、Linuxの描画・音声native依存を含む実機検証は残る。

## Linuxの新規ソースからの依存準備

`git archive 192c81c` 相当のGit管理ソースだけを展開した。archive SHA-256は `d62dd59336095a5499cad654864307dc786336c31cdd24649c79c4883ad42d76`。初期状態に `.gradle`、`build`、`out`、`.e2e` はない。E2EソースdigestはWindowsの最終runと同じ `b14bd2d120960c8b12a52a81786fc4cbd5eb0d94f173ec6667e16808dfd7c6ac`。

最初はWSLのWindows共有ドライブ上で空の専用Gradleホームから開始したが、Gradle classpath snapshotの小さなJAR読み取りが遅かった。`mxh0o6k7-forge-db5bb6` は676.5秒で所有PID/生成時刻を照合してSIGTERM中断。cleanupのforced=true・remaining=[]・Gradle root code=143を記録した失敗であり、正常終了とは扱わない。Node/Gradle親/daemonのPID消滅を別途確認した。

取得済みの専用MCTestキャッシュとソースをLinux一時領域へ移し、別runで再実行。ABSのプロジェクトローカルcache/build出力と専用Gradleホームはこの時点でも空で、既存 `out` を使用していない。一時領域がWSLコマンド終了後に保持されない環境のため、コピー・両loaderの準備・証跡退避を一つのshell内で直列実行した。

|run|コマンドの対象|判定|全所要秒|ABS準備同時RSS peak MiB|
|---|---|---|---:|---:|
|`mxh19qqs-forge-acbc31`|`--loader forge --prepare-only`|成功、Node exit 0|907.4|3087.4|
|`mxh1t79y-fabric-407fcc`|`--loader fabric --prepare-only`|成功、Node exit 0|41.8|966.7|

両方ともMCTestを当該OS/JDKの条件でビルド・検証し、ABSのコンパイル、起動構成出力、Gradleと子孫の終了確認を完了した。FabricのABS準備ではForge準備中に取得した共通キャッシュを再利用している。`preparedOnly=true` の結果であり、Minecraft操作成功とは混同しない。archive展開のためGit metadataはなくresultのcommit/worktreeはnullだが、上記archiveと入力digestで検証対象を識別できる。

証跡は `.e2e/linux-native-evidence/` の `exit-codes.txt`、`runs/`、`tool-cache/`、`builds/`。中断runも保持する。各source build/preparationの所有プロセス終了に成功しなければ準備全体も成功しない。

## 実Minecraft最小シナリオと資源

各runは独立worldと2クライアントを使用する。非OP・別UUIDを確認し、Aの通常設置、GUI半径9保存と再表示、サーバーNBT、Bの保存/破壊拒否と状態不変、権限付与後のBによる半径11保存を確認する。意図的に期待値8としたアサーションが失敗することも検証した。準備Gradleと子孫の終了を確認してからJavaを直接起動する。

|run|条件|結果|全所要秒|runtime同時RSS peak MiB|準備同時RSS peak MiB|
|---|---|---|---:|---:|---:|
|`mxgc1u4e-fabric-317300`|Fabric A→B、server1024/client1536 MiB、`192c81c`|成功、全Java終了0、強制なし・残存0|71.8|5136.5|679.2|
|`mxh0dltc-forge-ea3e0e`|Forge server768/client1280 MiB|失敗、初期world生成でJava heap space不足|89.4|—|—|
|`mxh0g451-forge-08023b`|Forge B→A、server1024/client1280 MiB、`192c81c`|成功、全Java終了0、強制なし・残存0|113.8|5875.8|1059.2|
|`mxh0j09m-fabric-f7493e`|Fabric B→A、server768/client1280 MiB、`192c81c`|成功、全Java終了0、強制なし・残存0|106.8|4908.9|1015.5|
|`mxh29974-forge-f5a8f3`|Forge A→B、server1024/client1536 MiB、`d45a712`|成功、全Java終了0、強制なし・残存0|511.5|6028.9|1052.4|
|`mxh2l88q-fabric-bbdf3e`|Fabric B→A、server1024/client1536 MiB、`d45a712`|成功、全Java終了0、強制なし・残存0|157.5|5294.1|971.2|

Forge 768 MiBの失敗を受け、サーバー既定上限1024 MiBは維持する。クライアント1280 MiBのForge最小シナリオは成功したが、単発測定のため既定1536 MiBを直ちに変更しない。ヒープ上限とプロセス全体RSSは別であり、既定Fabricの個別OS peakはserver1527.6、client-a1792.6、client-b1808.3 MiBだった。削減Forgeの個別OS peakはserver1571.8、client-a2132.7、client-b2122.2 MiB。表の同時peakは各プロセス個別peakの和ではない。Nodeと観測できたhelperも含めるが共有ページは重複し、短命プロセス・瞬間peak・VRAM・外部Xvfbは網羅しない。

MCTest recipe 2のソースビルド時の同時RSS peakはForge2170.8 MiB、Fabric1660.3 MiB。Gradleを含む全所有treeとNodeをサンプリングした値で、JVMのXmxだけを資源消費として扱っていない。

LinuxのMCTestソースビルドはForge **7329.4 MiB**、Fabric1942.6 MiB。Forge初回の外部再コンパイル処理が大きく、peak時にはGradle以外の子Javaプロセス単体で約4930 MiB RSSがあった。GradleのXmx2048 MiBは全子JVMを含むメモリ上限ではない。Windows側の測定は取得・変換済みの依存キャッシュがあり、Linuxのcold buildと同じ条件ではない。通常のE2Eでは検証済みJARを再利用してこのソースビルドを行わない。

Fabricは削減設定でも成功し、個別OS peakはserver1252.6、client-a1807.4、client-b1794.8 MiB。同時RSS peakの低下は観測できたが、キャッシュ温度・実行順も違うためヒープ削減だけの因果効果とは断定しない。

Windowsでの初回の独立ABS Gradle home準備は約13分20秒。既存のグローバルGradleキャッシュやPoCソース展開は使わなかったが、このcheckoutには過去のプロジェクトローカル `.gradle`/build出力が存在した。Windowsの完全fresh checkoutからの実機実行まで確認したとは主張しない。Linuxでの新規ソース・空のABSキャッシュからの準備結果は上記の別項に記録した。実装と手順は `out/` や既存 `.e2e` を前提にせず、wrapper・取得・ビルド・起動を準備する。

途中で検出して修正した問題: Windowsの深いソース展開パスによるCreateProcess 267、wrapper終了直後にGradle daemonを早く強制終了してしまう待機、Java17の入れ子argfile非対応、日本語argfileのネイティブ文字コード不一致。CIMアクセス拒否の実行 `mxh0cqb2-forge-3b75ba` はMinecraft起動前の監視失敗として非ゼロにし、監視可能な権限で別実行した。

証跡はGit除外 `.e2e/runs/<id>/` の `result.json`、`events.jsonl`、ログ、スクリーンショット、VM.flags、resource JSONL。成功・失敗各5件の保持上限がある。実行時のソースdigestと終了時digestを照合し、途中変更を成功として扱わない。

Phase 1レビュー用には、worldや巨大キャッシュを含めず主要な記録を `.e2e/phase1-evidence-d45a712/<id>/` に退避した。raw FabricのJFR/threads、失敗run、ヒープ削減run、最終runの結果・RPC履歴・RSS・スクリーンショットを含む。`d45a712` のE2E入力digestは `ece610085f5a06dd1a0545c14458dd352678dc239aaebb4619edcbb8084ca3d3`。最終Forgeの個別OS peakはserver1575.4、client-a2218.9、client-b2218.1 MiBだった。今回の起動時間には大きな差があるが、readiness期限180秒・ゲーム接続RPC45秒を延長したり、connectを自動再試行したりしていない。

最終Fabricも同じ入力digest・cache hitで、個別OS peakはserver1514.3、client-a1802.0、client-b1862.8 MiB。`post-server-threads.txt` の先頭でServer thread終了とdelegate main復帰を確認し、残るpool workerの記録後に全rootが終了0となった。両最終runの全6 root（argfile helperを含む）がclosed=true、forced=false、remaining=[]であり、run lockも解放された。

## 既存ゲートと成果物

E2E用init scriptを使わずJava 17で `test build :forge:runGameTestServer --rerun-tasks` を実行し、1分47秒でBUILD SUCCESSFUL、74 tasks全て実行。unit test XMLの合計276件、failure/errorとも0。Forge GameTestも6件全て成功した。通常テストの入口にNode/MCTestの要求はない。

製品の各 `build/libs` にあるJAR 24個をZIP entryで検査し、`com/coolerpromc/mctest/`、`abs/e2e/`、MCTest nested JARはいずれも0件。ランナー専用のJavaクラスはrun内のlauncherディレクトリにだけコンパイルされる。証跡ログは `.e2e/phase1-normal-checks.log`。Markdownリンクはlycheeのoffline検証を実施する。

## 範囲と残課題

製品コード変更、loader更新、恒久MCTest fork、大幅依存追加は実施していない。通常のbuild/testへNodeやMCTestを必須化していない。配布ABS JARによる実機smoke、Linux上の両loader実Minecraft、音声再生・転送・restart永続化、汎用fixture、CI・定期実行は未検証または後続Phase。Forge timeoutの根本原因も未確定である。Phase 2以降の承認は、この記録の確認後に別途判断する。

最小presetには既存PoC由来のvanilla警告も残る。flat generatorの空設定はデフォルトflatへfallbackし、通常設置の対象がgrassであることはシナリオで確認している。clientの `simulationDistance:3` はvanillaの許容範囲外で、実行後optionsではデフォルト12となった。資源測定はこの実効設定での値である。全設定の有効値検証やpreset整理は、後続のfixture Phaseで扱う。
