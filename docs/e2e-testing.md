# 実クライアントE2E — Clean / Persistenceランナー

対象は専用サーバーと2人の非OPクライアントによる認可・所有権移転・再起動後の保持確認。Phase 4は承認済みで、統一入口・通常loaderでの配布JAR smoke・Linux・手動CIを含む。音声E2E、PCM測定、ディメンション移動バグの修正、製品機能追加は含めない。導入前の結果は [Phase 0](e2e-phase0.md)、初期基盤は [Phase 1検証記録](e2e-phase1-verification.md)、シナリオ結果は [Phase 2〜3検証記録](e2e-phase2-3-verification.md)、統合結果は [Phase 4検証記録](e2e-phase4-verification.md) を参照。

## 必要条件と新規チェックアウト

- Node.js **24.x**。npm依存はなく、`npm install` は不要。Phase 0の暫定案Node 22から、実際に検証する24系を正式な対応範囲にした。
- JDK 17: ABSのGradle 8.8、Minecraft、テスト用ランチャーの実行・コンパイルに使用。`java` / `javac` / `jar` / `jcmd` を含むJDKが必要。
- JDK 21: MCTestをビルドするGradle 9.7.1だけに使用。ABSの実行用JDKを21へ変更しない。
- Git、公開GitHub/Maven/Mojang/Gradle配布サイトへのHTTPSアクセス。初回はツール・Minecraft・アセット等の取得に時間とディスクを要する。
- WindowsまたはLinux。Linuxの描画にはX11/OpenGL（Mesa等）とMinecraftのネイティブライブラリが必要。画面のない環境ではXvfbを別途用意する。headless実行では `LIBGL_ALWAYS_SOFTWARE=true` と `ALSOFT_DRIVERS=null` を使用できる。OpenALの初期化は行うが、音声出力の検証にはならない。
- 所有プロセスの一覧を取得できる権限。WindowsではCIMの `Win32_Process`、Linuxでは `/proc` を読む。制限環境で監視が拒否された場合は失敗し、残存確認を省略した成功へ変更しない。

この変更を含むリビジョンをcheckoutし、リポジトリrootで以下を実行する。既存の `out/`、開発world、ユーザーのGradleキャッシュ、PoCのソース展開は不要。

Windows PowerShell:

```powershell
$env:ABS_JAVA17_HOME = 'C:\Java\jdk-17'
$env:MCTEST_JAVA21_HOME = 'C:\Java\jdk-21'
node --test e2e/tests/*.test.mjs
node e2e/verify.mjs verifyAll --loader all --suite all
```

Linux:

```bash
export ABS_JAVA17_HOME=/opt/jdk-17
export MCTEST_JAVA21_HOME=/opt/jdk-21
node --test e2e/tests/*.test.mjs
export LIBGL_ALWAYS_SOFTWARE=true
export ALSOFT_DRIVERS=null
xvfb-run -a -s '-screen 0 1280x720x24' node e2e/verify.mjs verifyAll --loader all --suite all
```

JDKのパスは実環境のものを指定する。LinuxとWindowsで同じcheckoutを共有する場合は、Linux側で `export ABS_E2E_STATE_DIR=.e2e/linux` としてキャッシュ・実行記録を分離し、重量級の実行を直列化する。既存WSLの設定やシステムパッケージをランナーが書き換えることはない。Linux内部テストとLinux Minecraftの実機検証は、検証記録上も区別する。

WSLではLinux側のファイルシステムにcheckoutを置くことを推奨する。Windows共有ドライブ上のGradle classpath snapshotは多数の小さなJAR読み取りで遅くなる。既存環境の設定変更で回避せず、専用checkoutと専用キャッシュをLinux側へ分離する。

## 統一入口

|検証|コマンド|要件|
|---|---|---|
|単体|`node e2e/verify.mjs test`|Node 24、Java 17。Gradleのみなら `./gradlew test`|
|GameTest|`node e2e/verify.mjs gameTest --loader forge`|必須のForge 8件。Gradleのみなら `./gradlew gameTest`|
|配布起動|`node e2e/verify.mjs smokeTest --loader all`|Java 17/21、固定MCTest、描画環境。本体のみ/TTS併用を各loaderで実行|
|実クライアント|`node e2e/verify.mjs e2eTest --loader all --suite all`|Clean/Persistence、専用serverと非OP 2 client|
|全体|`node e2e/verify.mjs verifyAll --loader all --suite all`|通常test/build/GameTest、内部テスト、配布smoke、実E2Eを直列実行|

通常サーバーと同じ認可経路を使う。persistence はブロック認可以外に静的 Library の認証済み Web RPC、実行主体、移転と再起動を確認する。integration は API から所有ルートを取得し、再生中の再合成を検証する。手動 CI の final は all、audio、dimension、integration と音響4スイートを独立ジョブで実行する。[受入試験記録](static-library-acceptance.md) を参照。

audio と acoustic-sync の JFR では、abs_cache の Ogg 読込みと AudioTransferService.readAudio を検査する。開始時のヘッダー、その他のヘッダー、転送 worker の読込みを別々に記録する。ヘッダーは 1 回 4 バイト、転送は計測区間ごとの期待バイト数と照合し、想定外の読込みや転送の区間外流出は失敗にする。

Phase 5A の音声観測 PoC は `node e2e/verify.mjs e2eTest --loader forge --suite audio-probe` で実行する。専用サーバーと 1 クライアントで、配信データのハッシュ、ABS の状態、Minecraft のチャンネル、OpenAL ソースの進行と停止を観測する。Linux の Null バックエンドを使う場合は上記の `ALSOFT_DRIVERS=null` を設定する。既定の `--suite all` は認可 E2E を実行する。[Phase 5A の判定条件と音源](e2e-phase5-verification.md)

PCM 校正は `node e2e/verify.mjs e2eTest --loader forge --suite acoustic-probe` で実行する。専用サーバーと 1 クライアントを使用し、このクライアントに限って OpenAL Soft Wave Writer を選択する。GitHub Actions では既存の手動 Real-client E2E の `suite=acoustic-probe` を選ぶ。測定値とサンプル位置は実行ディレクトリの `acoustic-probe.json` に保存する。[Phase 6A・6B の再現手順と実測結果](e2e-phase6-verification.md)

音響範囲と減衰の PCM 検証は `node e2e/verify.mjs e2eTest --loader forge --suite acoustic-bounds` で実行する。手動 Real-client E2E では `suite=acoustic-bounds` を選ぶ。実行ディレクトリの `acoustic-bounds.json` に、基準 PCM、理論ゲイン、ABS と OpenAL の観測値、判定を保存する。[Phase 6C の測定点と判定](e2e-phase6-verification.md#phase-6c-の測定方法)

定位・ミキシング・再生制御は `node e2e/verify.mjs e2eTest --loader forge --suite acoustic-control`、キャッシュ済みの途中参加と次元同期は同じ入口の `--suite acoustic-sync` で実行する。手動 Linux CI にも同名の選択肢がある。Control は 1 クライアント、Sync は 2 クライアントで PlayerTwo のみを録音する。[Phase 6D の再現手順と結果](e2e-phase6-verification.md#phase-6d-の測定方法)

Phase 6 の一式を再現する場合は、`--loader all` で `acoustic-probe`、`acoustic-bounds`、`acoustic-control`、`acoustic-sync` の 4 スイートを順に実行する。手動 GitHub Actions では各実行の終了後に次を起動する。同時に起動すると待機中の実行が置き換わる。録音するクライアントはチュートリアル通知を抑え、テスト用リソースパックで 3 種類の `minecraft:ui.toast.*` 音だけを無効化する。通知音診断は保存済み抜粋を `ABS_E2E_TOAST_EXCERPT` で明示したときだけ実行する。[Phase 6E の最終回帰](e2e-phase6-verification.md#phase-6e-の最終回帰)

Phase 5B〜5C の `node e2e/verify.mjs e2eTest --loader fabric --suite audio` は FFmpeg と実クライアント 2 台を使用し、音声登録、GUI 設定、再生、字幕、キャッシュ、Controller を検証する。次元移動による同期不具合は修正前に `--suite dimension` で再現した。[Phase 5B〜5C の結果と修正前再現](e2e-phase5bc-verification.md)

Phase 5D 修正後の `--suite dimension` は、修正前からの到着時同期の判定に加え、同じ座標の音源がある次元への往復と離脱時の解放を確認する。配布の互換性試験は `smokeTest --legacy-manifest` で旧版 JAR と現行 JAR の4組み合わせを起動する。[Phase 5D の実装と配布試験](e2e-phase5d-verification.md)

`node e2e/verify.mjs e2eTest --loader fabric --suite integration` は、実クライアント 1 台でローカル WebUI の認証と接続終了時の無効化、固定応答の VOICEVOX 互換 HTTP サーバーを使った TTS 生成・配信・再生を確認する。実行には FFmpeg が必要。Forge では `--loader forge` を指定する。GitHub Actions の Real-client E2E で `suite=phase5` を選ぶと、通常の認可・配布回帰に続けて `audio`、`dimension`、`integration` を実行する。[Phase 5E〜5F の検証記録](e2e-phase5ef-verification.md)

`--loader` は `all|forge|fabric`、`--suite` は開発E2Eの `all|clean|persistence|minimal`、`--order` は `ab|ba`。GameTestはForgeだけに存在し、Fabricだけの空の成功は返さない。source directoryの大文字小文字を明示し、GradleとNode双方で実際の完了・成功が8件未満、または forge/src/gametest/required-gametests.txt の必須名が成功記録から欠けていれば失敗する。verifyAllではloader選択にかかわらず既存Forge GameTestも維持する。

全体のロックは `.e2e/verification.lock`、各実機runは `.e2e/run.lock`。中断は所有Node子へIPCで伝え、後片付けのため最大60秒待つ。これは接続リトライや接続期限延長ではない。停止失敗・強制終了は失敗のまま。

配布smokeは公式installerのclient/serverとremap済みABS JARを使用する。各組合せで非OP接続、block登録、Addon有無、既存TOMLの読み書き、画面、正常停止を検証する。開発classpathによる36 groupのE2Eとは別の結果として `.e2e/smoke/` に保存する。

## 実行と判定

`runner.mjs` は依存準備、ABSのビルド・起動情報出力、Gradle終了確認、Java 17の直接起動、RPCシナリオ、終了、残存確認の順に進む。smoke/E2EのゲームはGradleの子タスクとして保持しない。既存GameTestは従来のGradle実行を使う。Gradle Execでは外側JVMが残るため、実測提示後のユーザー選択によりNodeを正規入口にする。通常の `build` / `test` はNodeやMCTestを要求しない。

```bash
# 準備だけ。Minecraftは起動しない。
node e2e/runner.mjs --loader forge --prepare-only

# 接続順を変える。失敗時の無条件リトライではなく、別の明示的な実行。
node e2e/runner.mjs --loader forge --order ba

# 個別スイート。省略時の --suite all は両方を順番に実行する。
node e2e/runner.mjs --loader fabric --suite clean
node e2e/runner.mjs --loader fabric --suite persistence

# 従来の最小シナリオだけを実行する。
node e2e/runner.mjs --loader forge --suite minimal

# サーバー終了問題の診断。rawはテスト専用終了ランチャーを使わない。
node e2e/runner.mjs --loader fabric --server-only --raw-server
```

正常終了コード0は、操作のアサーションと全管理プロセスの正常終了に成功した場合だけ。アサーション、RPCの切断/不正応答/timeout、起動失敗、非ゼロ終了、終了timeout、強制終了、残存、監視失敗は非ゼロ。SIGINT/SIGTERMはcleanup後に130/143を返す。強制cleanupで残存0になっても成功へ変更しない。`--prepare-only` は準備だけの成功として記録し、操作テスト成功と混同しない。

各接続段階でA/Bはそれぞれ1回だけconnectする。Persistenceの再接続は、計画したサーバー停止・再起動後の別段階。RPC起動待ちは期限付きで接続確認するが、ゲームへの参加失敗や認可操作を自動でやり直さない。Forgeの過去の初回timeout原因は未確定のままとする。GUI保存は、サーバー値、SAVE結果による画面終了、client NBT同期、再表示を別々に待つ。親画面を持つ移転GUIは、ワールドへ戻るまで通常のclose操作で閉じてから次を開く。画面外ボタンの直接呼び出しは行わない。

既定ヒープはserver 1024 MiB、client各1536 MiBを維持する。初回MCTestソースビルドと通常E2Eは別の資源測定として扱う。

## 小さな隔離環境とシナリオ

CleanとPersistenceは `fixtures/<suite>/instances/{server,client-a,client-b}` の別world・設定を使う。Persistenceは同じworldでサーバーだけを正常終了・再起動し、起動済みクライアントを再接続する。旧サーバーの終了コード、lifecycle記録、子孫消滅を確認してから再起動する。状態を他suiteへコピーしない。

スーパーフラットのbiome・地層・構造物設定をJSONで明示する。server view-distanceは3、simulation-distanceは5、client renderDistanceは3、simulationDistanceは5。平和難易度・creativeでも両プレイヤーのOPはfalse。モブ、天候・時刻変化、火災、巡回、行商人、ファントム、random tickを抑える。地層・biome・mob不在はゲーム側から、gameruleは読み戻しで確認する。天候、時刻、生成器、構造物、距離設定は実行中サーバーを読み取り確認する。

天候観測用の小さなpredicate datapackだけを配置する。巨大fixtureや汎用world構築DSLはない。Nether/Endを無効化せず、3ディメンションが存在することを観測するが、移動操作は今回の対象外。

SpeakerとAudio Controllerを通常設置し、GUIから設定する。非OP間の拒否と権限付与、移転申請・取消、申請者自身の不正承認拒否、移転先のGUI承認、旧所有者と新所有者の設定権限を確認する。PersistenceではNBT・ID・ownership revision・組織/メンバー/移転状態を比較し、再接続したクライアントから再度GUI操作する。

GUIのSave無効化はサーバー側の不正payload拒否の証明ではない。移転の不正承認は非OPクライアントの通常コマンドを実際にサーバーへ送り、拒否応答と状態不変を確認する。無効化されたボタンを強制実行したり、独自の不正C2S payload送信機能を追加したりはしない。

固定port 25665/25698/25699/25700を使い、使用中なら起動前に失敗する。RPCのPID/gameDirが管理対象と一致しなければ操作しない。一度に1runとし、`.e2e/run.lock` が残った場合は記載された所有者の終了を確認してから扱う。ロックを理由に他のMinecraft/Javaを終了しない。

## MCTestの出自とキャッシュ

固定条件は [mctest.lock.json](../e2e/mctest.lock.json)。上流commit、取得URL、ZIPとMITライセンスのSHA-256、Gradle配布物のSHA-256、Loom/ModDev/loaderのバージョンを固定する。上流Javaソースの変更は行わない。ビルド専用init scriptでLoomのSNAPSHOT指定を固定の1.14.10へ解決し、Forge versionをABSと同じ47.4.10にする。

`.e2e/cache/mctest/<key>/` のkeyには、固定条件、loader、JDK 21/17の実バージョン、OS/architecture、ビルドinit scriptのハッシュを含める。`manifest.json` の条件digestと全成果物SHA-256を毎回検証する。破損・異なる出自のキャッシュは失敗させる。正式な上流リリースJARと自前ビルドを同一視しない。

キャッシュには実行用JAR、配布名前空間のJAR、MITライセンス、Gradleの依存検証メタデータを保存する。通常のE2Eはキャッシュヒット時にソースを再ビルドしない。Gradleホームも `.e2e/cache/` 配下へ分離する。初回に取得した依存キャッシュは以後再利用する。取得ソース・buildログはGit除外の `.e2e/cache/b/` に置き、Windowsのネイティブ起動制約を避けるため短い作業パスを使用する。ビルドとその子孫の終了を確認した後、成功したソース展開・中間build出力を削除し、取得ZIP・ログ・測定記録を残す。MCTestのGradleは最大2 GiB、ABSの準備Gradleは最大1 GiB、双方2 workers・parallel無効で実行する。

これらはGradle本体のヒープ上限で、外部コンパイラやnative memoryを含む全体上限ではない。Linux初回Forgeツールビルドでは所有プロセス合計7329.4 MiB RSSを測定した。通常E2Eのキャッシュヒットと、初回source buildの資源消費を分けて扱う。

Fabricでは、上流ビルドが生成する**named開発用JAR**を既存Loomの `runtimeOnly` へ入れる。配布用intermediary JARの「新しいLoomで作られた」というガードを削除・偽装しない。配布用MCTest JARの旧Loom remap成功や、配布ABS JARの実機互換性をこの経路で検証したことにはしない。

## プロセス管理と終了

Nodeが直接起動したroot PIDと生成時刻を保持し、WindowsはCIMの親子関係・生成時刻、Linuxは `/proc` と独立process groupで追跡する。終了時にinventoryを再確認し、PID再利用の異なるプロセスを対象にしない。Javaという名前やリポジトリ全体を条件に一括終了しない。監視情報を取得できない場合は、管理する直接childを終了しても「子孫が全て消えた」と断定せず失敗する。

小さなJavaランチャーは `e2e/launcher/` にあり、Modのsource set/JARには入れない。Forgeの既存開発mainによる `System.exit` はE2E起動設定内だけで迂回し、製品コードは変更しない。Server thread終了とdelegate main復帰、PID付きの停止要求、RPCの停止応答、OSの終了コード、クラッシュ情報を別々に記録・検証する。終了0だけでは合格しない。

残存非daemonは、JFRのThreadStart生成元がTransformerのclasspath reader、またはそのshadowed TinyRemapper経路に一致し、停止時にThreadPoolExecutorの仕事待ちである場合だけ既知とする。名前だけの許可はしない。未知の非daemon、および直接の生成元・現在のスタック・名前からABS由来と識別したdaemonは失敗する。単にABSのクラスロード呼出元を含むForgeのdaemonをABS専用と誤認しない。その他のruntime daemonも分類をログへ残す。強制終了を0へ読み替えない。

読み取り専用 `RuntimeProbe` はMCTestのserver/render threadへ観測処理だけをdispatchする。実行中の設定と、GUIがアクセス応答を受け取ったことを取得し、アクセス情報未着の一時的なSave無効化を拒否成功と扱わない。設置・保存・移転をこのヘルパーで代行しない。

入力digestはE2Eだけでなく各モジュールの `src`（resources/testを含む）、Gradle設定・wrapperも含む。ファイル監視は内容hashで変更を確認し、観測できた編集は元へ戻しても記録する。atime等のメタデータ変化だけでは失敗させない。起動境界・終了時のdigest比較と合わせて実行を失敗させる。生成物 `build` / `.gradle` / `out` / `.e2e` は入力にしない。run lockは初期化を含む最外側finallyで所有ファイルだけを解放する。

長い起動引数はJava argfileへ出力する。Loomの入れ子argfileは展開し、Java 17がWindowsで使うネイティブ文字コードへ小さなJDK helperで変換する。表現不能な文字は起動前に失敗させる。スペース・日本語を含む引数の実Javaテストも内部テストに含む。

## 診断と操作

runごとに `.e2e/runs/<id>/` を作る。server/client-a/client-bのworld・設定・ログ・クラッシュレポートは当該runだけに置く。最低限次を確認する。

- `result.json`: 総合判定、エラー、cleanup判定、serverRunsの要求/応答/lifecycle、名前付きassertion groupの件数、commit、Node/JDK、ツール出自、所要時間、メモリ集計。
- `events.jsonl`: port別のRPC要求/応答、ready、アサーション到達点。正常な`result`の有無だけで成功判定しない。
- `preparation.log` / `preparation-resources.jsonl`: Gradleとその子プロセスを含む準備段階。
- `<suite>-<side>-<generation>.log` / `runtime-resources.jsonl`: ゲームとNodeを含む実行段階。
- `*-lifecycle.json`、`*-thread-origins.jfr`、`*-post-server-threads.txt`、`*-threads.txt`、`*-vm-flags.txt`、各instanceの `mctest/screenshots/`、`crash-reports/`。

connectが10秒以上pendingなら所有JVMのthread dumpを採取する。接続期限は変えず、自動再試行しない。シナリオ失敗時もスクリーンショットとthread dumpを可能な範囲で残し、診断の失敗で元のエラーを隠さない。

RSSはプロセスごとの実測値と、同時点の管理対象+Nodeの合計を記録する。観測できるCIM・jcmd等のcontroller helperも集計するが、これらは終了操作対象には加えない。個別OS peakの和を同時peakとして扱わない。RSSには共有ページの重複があり、OS全体・GPU VRAMの使用量ではない。監視はサンプリングなので短命なhelperや短時間のピークを見逃し得る。Java Xmxは別途VM.flagsでも観測する。外側から起動したXvfb等の量はこの集計とは分けて考える。

開発E2Eの `.e2e/runs/` は、完了して全プロセスが消えたrunのみ、成功・失敗それぞれ直近5件を保持する。未完了・inventory不明・管理印のないディレクトリは自動削除しない。必要な証跡は次の実行前に別途保管する。

エージェントの探索も同じ `RpcClient` と生RPCを使用できる。接続先は管理対象のport、PID、生成時刻、gameDirを照合すること。MCPやAIは自動実行には不要。シナリオは `scenarios/` の通常操作・観測の区別に従い、内部処理の異常系は `tests/` へ追加する。共通化はGUI、観測、assertion groupの通常の関数に留める。

## 制約

RPCは127.0.0.1限定だが上流には認証・Origin検証がない。信頼できる隔離した開発/CI環境に限定し、実アカウント、実world、通常サーバーへ持ち込まない。サーバーもloopback/offline固定。テスト用Mod、権限バイパス、ランチャーを製品へ組み込まない。`.e2e/` は全て生成物でありGit管理しない。削除する場合はrun lockと所有プロセスの終了を確認し、このディレクトリ以外のユーザーデータに対象を広げない。

## 手動GitHub Actions

[Real-client E2E](../.github/workflows/e2e.yml) をActions画面のRun workflowから起動し、実装のあるrefとloader/suite/orderを選ぶ。CLIは `gh workflow run e2e.yml --ref codex/e2e-phase4 -f loader=all -f suite=all -f order=ab`。mainにworkflowだけがある場合は、E2Eスクリプトの存在確認で依存取得前に明示的に失敗する。

workflow_dispatch以外のトリガー、定期実行、必須status checkは設定しない。Ubuntu runnerのメモリ/ディスクを事前確認し、Xvfb/Mesaを準備する。冷たい依存準備とcache hitを区別し、失敗時にも診断artifactを保存する。cache hitでhash/出自検証を省略しない。GitHubの制限やキャンセルでartifact収集自体が中断した場合も、未実行の検証を成功扱いしない。

配布smokeと統一入口の記録は `.e2e/smoke/` / `.e2e/verification/` に保持し、自動削除しない。長期のローカル利用では、必要な証跡を保存後、両lockがなく、対象resultの全rootがclosed・remaining空であることを確認して、対象IDの生成ディレクトリだけを整理する。完了不明の記録やユーザーの通常worldを削除対象にしない。runtime cacheの旧recipeも自動修復・自動削除せず、manifestの出自と非使用を確認して整理する。CIでは生成物をjobとともに破棄し、cacheは条件ごとのkeyとGitHubの容量制限内で管理する。

## 2026-12-23 — Permissions addon fixture and artifacts

The detailed Speech admin browser fixture now lives in `permissions-addon` test sources and is started with `./gradlew :permissions-addon:speechBrowserFixture`; `e2e/speech-admin-browser.mjs` uses that task. Distribution artifact export/evidence collection includes `permissions-addon-fabric` and `permissions-addon-forge`. `e2e/gradle/prepare.init.gradle` loads the optional Permissions addon only for real-client E2E launches (existing detailed suites require it); normal development launches and GameTests stay on standard ABS mode. `e2e/smoke.mjs` verifies `base`, `tts`, `permissions`, and `tts-permissions` distribution combinations, asserting the loaded mod IDs and that organization management is rejected in standard mode but available through the addon. The standard ABS browser fixture for solo mode is not separately automated yet; use the common `/api/me` capability fields and standard-policy unit tests as the current automated coverage. Windows browser, real-client, and distribution smoke runs are recorded in [authorization-addon-verification.md](authorization-addon-verification.md) and [testing.md](testing.md); Linux real-client runs remain required before claiming full cross-platform compatibility.
