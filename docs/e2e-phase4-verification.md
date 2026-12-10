# 実クライアントE2E Phase 4 検証記録

検証日: 2026-12-10 JST。Phase 4は承認済み。音声E2E、PCM測定、ディメンション移動バグ修正、製品機能追加は対象外。前段の受入結果は [Phase 2〜3](e2e-phase2-3-verification.md)。Linuxの最終CIは全段階成功。Windowsでは先行する全段階成功に加えて、最終再実行でFabric接続timeoutを検出したため、すべての試行が安定成功したとは扱わない。

## 最終Linux CIの実行結果

[手動実行48558514095](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/48558514095) は `--ref codex/e2e-phase4`、commit `7b3e286e6a51fd7ff28876da97e9b88fd1c43ad4`、Ubuntu 24.04、Node 24.22.3で成功した。総所要820.9秒。未実行段階0、単体276件（失敗・error・skip 0）、実Forge GameTest 6件完了/6件成功、内部47件成功。配布4組合せと両loader各36アサーショングループが成功した。先行CIの空GameTest成功は下記の通り除外する。

|段階|秒|所有process＋runner RSS peak MiB|
|---|---:|---:|
|通常build/test＋実GameTest 6件|133.6|5686.7|
|Node内部47件|8.4|426.1|
|配布成果物export|8.8|649.0|
|Forge配布 本体のみ＋TTS|77.7|2868.8|
|Fabric配布 本体のみ＋TTS|73.5|2757.9|
|Forge開発E2E 36/36|293.4|6663.0|
|Fabric開発E2E 36/36|222.2|5847.1|

配布4組合せはいずれもMCTest/公式runtimeのcache hit。各serverは停止要求、Server thread終了、delegate復帰、終了0、未知残存threadなしを確認。開発E2Eもloaderごとに3回のserver正常停止と14 rootの終了0、強制終了なし、残存なしを確認した。既知Transformer threadだけを区別する判定を維持している。

runner全体の観測process RSS合計peak 7747.8 MiB、最小MemAvailable 8208.2 MiB、最大swap使用0。process合計には共有pageの重複があり、VRAMは測らない。サンプリング間の瞬間peakも保証しない。診断収集506ファイル/65,288,003 byte、省略0。初回MCTest source buildの資源値とは区別する。既定heapはserver 1024/client各1536 MiBを維持した。

## Windowsの成功記録と最終失敗

`mxhjtf38`（commit `b246891`）の `verifyAll --loader all --suite all` は1004.6秒で全段階成功した。単体276件、実GameTest 6件、当時の内部45件、配布4組合せ、Forge/Fabric各36グループ。開発E2EはForge309.1秒/6147.4 MiB、Fabric252.2秒/5271.5 MiB（個別runner RSS）。各3 server正常停止、14 root終了0、強制終了・未知thread・残存なし。native cacheは実行後の追加hash/出自検査も成功した。

その後の `mxhkvz5y` はwarm配布4組合せを323.4秒で成功。最終47件の内部テストも成功（20.1秒）、修正後の単独GameTest `mxhlml5r` は6件完了/6件成功だった。

ただし、commit `7b3e286` の最終通し `mxhmaiyj` は401.5秒で失敗した。通常テスト、実GameTest 6件、内部47件、Forge配布2組合せまでは成功し、Fabric配布の本体のみclientが接続30秒後にMinecraftの `Timed out` を返した。両開発E2Eは `notRun` として記録しており、最新通しの成功とは扱わない。Fabric server/clientはその後正常停止0、強制終了・未知thread・残存なしだったが、接続失敗を正常終了で打ち消していない。

接続開始22:59:21、失敗22:59:52。serverはPlayerOneのnull UUIDを伴う切断を記録し、成功login記録はなかった。失敗直後のServer threadはtick待機、Nettyはselector待機、client Render threadはGLFW swap内だった。これは失敗後のsnapshotであり、原因やデッドロックの断定はできない。固定MCTestのconnectは通常のConnectScreenを起動してworld状態を待つ実装だった。自動リトライや待機期限延長は追加しない。配布smokeにも接続10秒時点の診断dumpを補い、別の調査実行を下記へ記録する。

診断追加commit `a6d2d0c` の独立調査 `mxhmse6s` / `mxhmsx6z-fabric` は、Fabric本体のみ/TTS併用とも成功した（smoke 182.8秒、runtime peak各2448.0/2429.4 MiB、両cache hit）。両接続は10秒未満で、停滞中dumpの採取条件には達しなかった。全root終了0、server正常停止、強制終了・未知thread・残存なし。この成功は直前の失敗を解消した証拠ではなく、原因未確定を維持する。診断追加後の内部テストも47/47、33.3秒で成功した。Linuxの全段階実機検証対象は `7b3e286` であり、その後の差分はこの診断採取と記録更新である。

## 統一入口とGradleの境界

Gradle ExecでNodeを待つ最小の隔離プロジェクトを実行した。Node実行中もGradle本体276,512,768 byte、wrapper 110,419,968 byte、計369.0 MiB RSSを保持した。実ABSの準備・ロック・キャッシュをさらに外側Gradleから重ねる方式は採らない。

この実測を提示し、ユーザーは **Node正規入口、Gradleにはtest/gameTestを集約** する方式を選択した。`node e2e/verify.mjs <task>` のtaskは `test`、`gameTest`、`smokeTest`、`e2eTest`、`verifyAll`。loader/suite/orderは引数で選び、loader別の公開タスクは作らない。通常のGradle `build` / `test` にNode、JDK 21、MCTestを要求しない。

`verifyAll` は通常テスト・build・Forge GameTestを一度のGradle呼出しで済ませ、その終了と子孫消滅を確認してから内部テスト・配布smoke・開発E2Eを直列に実行する。配布成果物exportでは既存のremapJarをup-to-date判定で再利用する。開発E2Eの準備exportも通常のGradle依存判定を使う。常駐する外側Gradleを追加しない。

## 配布runtime

[固定条件](../e2e/distribution.lock.json) にMinecraft metadata、Forge/Fabric installer、既存バージョンのArchitectury/Fabric APIの取得元とchecksumを記録した。公式installerで通常のclient/serverを隔離構築し、公式version profileのclasspath・natives・assetsを使う。Loom launchやnamed ABS成果物を配布成功の根拠にしない。

本体およびTTS Addonは各loaderの `remapJar` 出力をGradleから取得し、hashを記録する。本体のみ／TTS併用の各組合せを別instance/worldで起動し、実クライアントの接続、非OP、両ブロックの登録、Addonの有無、画面、正常終了を観測する。このsmokeの管理consoleによるsetblockは通常プレイヤー設置試験を意味しない。通常設置・認可・移転・保持は別の開発E2Eで検証する。

操作用MCTestも配布名前空間のJARを使用する。既存Fabric開発E2Eのnamed MCTest経路とは区別する。テスト用launcherはMod JARへ含めず、既存の厳格なServerLauncherの停止・残存判定を維持する。

## 手動CIと資源予算

[ワークフロー](../.github/workflows/e2e.yml) は `workflow_dispatch` だけで起動する。権限はcontents read、loaderは直列、同時実行も抑制する。Java 17でABS/ゲーム、Java 21でMCTest source build、Node 24でrunnerを実行する。Xvfb、Mesa software renderer、OpenAL null driverを準備する。音声出力の合格判定は行わない。

公開リポジトリのUbuntu runnerは公式仕様で16 GB。開始時にMemTotal 12 GiB以上と空きディスク12 GiB以上を確認する。初回Forge MCTestビルドの既測7.16 GiB RSSと通常E2Eの5〜6 GiBを同時に重ねない。runner全体のメモリとprocess RSS、個別runの準備／実行段階を別々に記録する。[GitHubのrunner仕様](https://docs.github.com/en/actions/reference/runners/github-hosted-runners) を参照。

MCTest成果物、公式runtime、内容addressのdownload、Gradle依存を再利用する。成果物cacheはhit時も条件digestとファイルhashを検証する。cache keyにOS、architecture、JDK、固定条件、recipeを含める。失敗やtimeout時もログ、イベント、設定、JFR、thread dump、画面、resource traceを収集し、巨大source/worldをuploadしない。collectorが量を省略した場合も記録する。

## 残る確認

Windows/Linuxの実Minecraft、両loaderの配布組合せ、通常276件／GameTest 6件、内部テスト、実CI runの結果を以下へ追記する。Forgeの接続timeoutは原因未確定のまま。自動リトライ、期限延長、失敗の無視を追加しない。GUI拒否と偽造C2S payload拒否の区別、およびPhase 2〜3の未検証範囲を維持する。

## 追加承認と独立コミット

GitHubはdefault branch未登録のworkflowを404で拒否した。ユーザー承認に従い、mainへは `.github/workflows/e2e.yml` だけを独立commit `c7cb679a549fbf861ffe8a6d62887956d47e9093` で追加した。checkout直後、Java/Node setup・apt・依存cacheより先に必要スクリプトを確認し、workflow-only refでは明示的に失敗する。triggerはworkflow_dispatchのみ。既存CI、製品、Gradle設定はこのmain commitに含めていない。実CIはすべて `--ref codex/e2e-phase4`。mainを作業ブランチへ統合した際の競合はなかった。

通常Forge配布環境ではNightConfigのsplit packageを検出した。追加承認を受け、両loader、本体/Addonごとにcore/toml 3.6.7を固有packageへ分離した。E2E基盤とは独立したcommit `b62f8b6`。Java source・認可仕様・loaderは変更していない。公開境界、依存同梱、ライセンス、class参照の確認は [NightConfigの検証記録](nightconfig-packaging-verification.md) を参照。配布smokeには既存形式のTOMLを与え、非既定値の適用と従来serializerの書戻しを追加した。

## 検出した基盤の不具合と保持した失敗

- Forge配布server `mxhhwt1d-forge` はNightConfig module衝突で終了1。製品配布の問題として保持し、承認されたパッケージ修正で対応した。
- 次の `mxhiccqc-forge` はserver正常終了0だがclientが重複Minecraft moduleで終了1。公式Forge profileは `${version_name}.jar` をmodule scanから除外するため、継承vanilla JARの実ファイル名をその契約に合わせた。製品コードやloaderを変更して隠さない。
- `mxhifzeq-forge` はアセットhash不一致で準備を失敗した。`orb.ogg` と `successful_hit.ogg` は同じhashであり、並行したcache書込み中の一時的な不完全データを読んでいた。取得をhash単位にし、完成済みblobだけを排他的なhard linkで公開する。Windowsの開いたファイルをrename置換できない制約も並行回帰試験で検出・修正した。破損cacheを無条件に許可・再取得する処理はない。
- WSL共有ドライブ上の準備試行 `mxhhzif2-fabric-1d5466` は追加承認のパッケージ変更前に明示的に中断し、未検証として保持した。その際、外側Nodeが子を早く強制終了してlockを残す問題を検出。所有IPC channelで中断を伝え、子のcleanup後に待機を終えるよう修正した。古い試行のlockは所有PIDが消えたことをLinux /procで確認してから除いた。実Minecraft完了の証拠にはしない。
- 集約入口の準備失敗は、実行していないsmoke/E2Eを成功扱いせず、`notRun` と失敗をresultへ残す。実CLIを欠けたJDKで起動する回帰テストを追加した。

## 先行CI試行の記録

[48541350394](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/48541350394) はcommit `6d1eebb` のcold run。通常build/testと内部43件は通過したが、最終監査でLinux GameTestは0件だったと判明した。GameTest合格の根拠には使わない。さらにForge配布clientの上記ファイル名問題で失敗した。後続Fabric/E2Eは未実行。10分16.2秒、診断49ファイル/5,167,936 byte、収集省略0。正常終了したserverと失敗したclientを区別している。

|cold準備段階|同時点の所有process＋runner RSS peak MiB|
|---|---:|
|ABS通常build/test＋GameTest起動（当時0件）|5422.7|
|MCTest Forge固定source build|4365.6|

これはこのCIで観測した値であり、Phase 1のLinux source build 7329.4 MiB（7.16 GiB）を上限から取り除く根拠にはしない。初期MemTotal 15982 MiB、available 14902 MiB、swap 3071 MiB。Mesa/XvfbのOpenGL 4.5 software renderingが有効であることを記録した。hostのMemAvailableと全体process RSSも別traceへ保存する。

## Windows配布の先行成功

commit `07f4e36` 相当の配布smokeは両loader・2組合せすべて成功。正常停止・終了0、強制終了なし、残存なし、未知threadなし。各runはMCTest cache hit、公式runtimeの初回構築だった。後続の統一入口全体実行とLinux CIを別途確認する。

|loader / run|組合せ成功|準備を含む秒|本体のみruntime peak MiB|TTS併用runtime peak MiB|
|---|---:|---:|---:|---:|
|Forge `mxhijuhd-forge`|2/2|170.2|2477.6|2423.8|
|Fabric `mxhinie9-fabric`|2/2|158.1|2464.6|2271.2|

TOMLはbyte同一性の試験ではない。既存のlowercase enum/trailing slash等を読み込み、従来と同じ正規化・comment付与で書戻すことを確認する。所有設定はpublicRequiresOp=true、Addonはserver/client双方でcache 17 MiBの非既定値が適用され、voicevox URL末尾slashが正規化されることを観測した。音声合成・再生は試していない。

## 最終監査で除外したCIの空成功

`forge/src/gametest` はGit上ではlowercaseだが、Gradleのcustom source set `gameTest` の既定は `src/gameTest`。Windowsでは6件を見つけ、Linuxでは `compileGameTestJava NO-SOURCE` のまま `All 0 required tests passed` で終了0になっていた。CIの終了statusだけを見た先行確認は不十分だった。

そのため、先行Linux CI `48541350394`、`48543692106`、`48547323725`、`48548838525`、`48553734697` は、配布/E2Eの個別結果や資源観測は保持するが、Phase 4全体の合格として採用しない。通常単体276件のJUnit結果とは別の問題である。

修正commit `7b3e286` はJava sourceを変えず、Forge GameTestのjava/resourcesをGitと同じlowercase pathに明示した。直接Gradle入口はsource不在・完了6件未満・required成功6件未満で失敗し、Node入口もserver logの実件数を独立に検証する。0件、完了記録なし、不足した成功件数、ANSI付き正常出力の低コスト回帰試験を追加した。Windowsでは `mxhlml5r` が6件完了/6件成功を確認し、内部テストは47/47。Linuxは上記の修正後CIで6件完了/6件成功を再確認した。

## Cache再利用時に検出したnative書込み

Windowsのwarm試行 `mxhjmv48-forge` と [Linux warm試行48547323725](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/48547323725) は、共有runtime cacheにLWJGLが `glfw.dll` / `libglfw.so` を展開していたため、unrecorded fileとして起動前に失敗した。未知ファイルの許可や破損cacheの正常扱いは行わない。

`b246891` ではnative seedをimmutableに保ち、LWJGL/JNAの全展開先を各client instanceへ分離した。新しいpolicyをcache条件に含め、旧cacheを黙って修復して再利用しない。修正後のWindowsは両loaderの配布4組合せと各36 groupを成功し、実行後の追加検証でも両cacheがhash/出自検査を通過してcacheHit=trueを返した。最終版 `a8d24b4` のWindows warm配布試行 `mxhkvz5y` は全4組合せを成功した。

CI cacheはMCTest、immutable download、公式runtime、Gradleへ分離した。MCTest keyにdistribution recipeを混ぜない。Nodeの軽微な変更だけで上流sourceを再ビルドせず、runtime recipe変更時もdownload blobを再利用する。source/loader/OS/arch/JDK/build条件のreceipt検証は省略しない。最初のcombined cacheからの移行は、同じ条件の旧cacheだけを復元して各validatorで再確認する。失敗runでも準備済みcacheを保存するが、検証自体の失敗は残る。

中断の最終監査では、成功codeを設定後にSIGINT/SIGTERMが届く場合を再現し、全入口のhandler disposalで130/143を維持するよう修正した。テストはMinecraftを起動せず検証する。

## 最終監査と残る制約

PR準備時にoriginをfetchし、mainの `01a8625` 以降の変更がworkflow 1ファイルだけであることを再確認した。`git merge-tree --write-tree HEAD origin/main` は競合なし。Phase 4ブランチのmainとの差分に製品Java source、既存build CI、gradle.propertiesの変更はない。追加承認されたNightConfigのGradle packaging修正は独立commitのまま保持する。

最終の `actionlint .github/workflows/e2e.yml`、`git diff --check`、Node構文検査は成功。変更したMarkdownはlycheeで31リンク/0 error。配布JARの最終class検査は4組合せで元NightConfig参照0、core/toml分離、license保持、不要なMinecraft/loader class同梱なし。製品24 JARの別検査でもMCTest・E2E・GameTest・JUnit等の混入なし。

残課題はWindows Fabricの新たな間欠接続timeoutと、既知Forge初回timeoutの原因特定。成功した単独調査や先行通し結果で失敗を置き換えない。GUI操作拒否と偽造C2S要求拒否は別であり、後者の追加実クライアント検証は行っていない。通常単体/GameTestの認可カバー範囲とPhase 2〜3の制約を維持する。配布smokeは起動・接続・設定IOであり、配布環境で全36グループを再実行したものではない。音声、PCM、ディメンション移動、製品機能、定期CI/必須status昇格には着手していない。
