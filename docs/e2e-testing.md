# 実クライアントE2E — Phase 1ランナー

対象は専用サーバーと2クライアントによる最小シナリオ。Phase 2以降の汎用fixture、移転・永続化スイート、配布ABS JARのsmoke test、CI統合は含めない。実測結果と残課題は [Phase 1検証記録](e2e-phase1-verification.md)、導入前の結果は [Phase 0](e2e-phase0.md) を参照。

## 必要条件と新規チェックアウト

- Node.js **24.x**。npm依存はなく、`npm install` は不要。Phase 0の暫定案Node 22から、実際に検証する24系を正式な対応範囲にした。
- JDK 17: ABSのGradle 8.8、Minecraft、テスト用ランチャーの実行・コンパイルに使用。`java` / `javac` / `jar` / `jcmd` を含むJDKが必要。
- JDK 21: MCTestをビルドするGradle 9.7.1だけに使用。ABSの実行用JDKを21へ変更しない。
- Git、公開GitHub/Maven/Mojang/Gradle配布サイトへのHTTPSアクセス。初回はツール・Minecraft・アセット等の取得に時間とディスクを要する。
- WindowsまたはLinux。Linuxの描画にはX11/OpenGL（Mesa等）とMinecraftのネイティブライブラリが必要。画面のない環境ではXvfbを別途用意する。音声エンジンは無効化しない。
- 所有プロセスの一覧を取得できる権限。WindowsではCIMの `Win32_Process`、Linuxでは `/proc` を読む。制限環境で監視が拒否された場合は失敗し、残存確認を省略した成功へ変更しない。

この変更を含むリビジョンをcheckoutし、リポジトリrootで以下を実行する。既存の `out/`、開発world、ユーザーのGradleキャッシュ、PoCのソース展開は不要。

Windows PowerShell:

```powershell
$env:ABS_JAVA17_HOME = 'C:\Java\jdk-17'
$env:MCTEST_JAVA21_HOME = 'C:\Java\jdk-21'
node --test e2e/tests/*.test.mjs
node e2e/runner.mjs --loader forge
node e2e/runner.mjs --loader fabric
```

Linux:

```bash
export ABS_JAVA17_HOME=/opt/jdk-17
export MCTEST_JAVA21_HOME=/opt/jdk-21
node --test e2e/tests/*.test.mjs
xvfb-run -a -s '-screen 0 960x540x24' node e2e/runner.mjs --loader forge
xvfb-run -a -s '-screen 0 960x540x24' node e2e/runner.mjs --loader fabric
```

JDKのパスは実環境のものを指定する。LinuxとWindowsで同じcheckoutを共有する場合は、Linux側で `export ABS_E2E_STATE_DIR=.e2e/linux` としてキャッシュ・実行記録を分離し、重量級の実行を直列化する。既存WSLの設定やシステムパッケージをランナーが書き換えることはない。Linux内部テストとLinux Minecraftの実機検証は、検証記録上も区別する。

WSLではLinux側のファイルシステムにcheckoutを置くことを推奨する。Windows共有ドライブ上のGradle classpath snapshotは多数の小さなJAR読み取りで遅くなる。既存環境の設定変更で回避せず、専用checkoutと専用キャッシュをLinux側へ分離する。

## 実行と判定

`runner.mjs` は依存準備、ABSのビルド・起動情報出力、Gradle終了確認、Java 17の直接起動、RPCシナリオ、終了、残存確認の順に進む。MinecraftをGradleの子タスクとして保持しない。Phase 1ではこのNode入口と内部のGradle準備タスクを使い、公開Gradle集約タスクの追加はPhase 4へ残す。通常の `build` / `test` はNodeやMCTestを要求しない。

```bash
# 準備だけ。Minecraftは起動しない。
node e2e/runner.mjs --loader forge --prepare-only

# 接続順を変える。失敗時の無条件リトライではなく、別の明示的な実行。
node e2e/runner.mjs --loader forge --order ba

# ヒープ削減の試行例。上限を大幅に増やすオプションは用意しない。
node e2e/runner.mjs --loader fabric --server-heap 768 --client-heap 1280

# サーバー終了問題の診断。rawはテスト専用終了ランチャーを使わない。
node e2e/runner.mjs --loader fabric --server-only --raw-server
```

正常終了コード0は、操作のアサーションと全管理プロセスの正常終了に成功した場合だけ。アサーション、RPCの切断/不正応答/timeout、起動失敗、非ゼロ終了、終了timeout、強制終了、残存、監視失敗は非ゼロ。SIGINT/SIGTERMはcleanup後に130/143を返す。強制cleanupで残存0になっても成功へ変更しない。`--prepare-only` は準備だけの成功として記録し、操作テスト成功と混同しない。

操作はA/B各1回の接続で実行する。RPCがまだlistenしていない起動待ちは期限付きで接続確認するが、ゲームへの参加失敗や認可操作を自動でやり直さない。GUI保存は、サーバー値、SAVE結果による画面終了、client NBT同期、再表示を別々に待つ。スクロールも可視widgetを確認するまで行い、画面外ボタンの直接呼び出しでは代替しない。

固定port 25665/25698/25699/25700を使い、使用中なら起動前に失敗する。RPCのPID/gameDirが管理対象と一致しなければ操作しない。一度に1runとし、`.e2e/run.lock` が残った場合は記載された所有者の終了を確認してから扱う。ロックを理由に他のMinecraft/Javaを終了しない。

## MCTestの出自とキャッシュ

固定条件は [mctest.lock.json](../e2e/mctest.lock.json)。上流commit、取得URL、ZIPとMITライセンスのSHA-256、Gradle配布物のSHA-256、Loom/ModDev/loaderのバージョンを固定する。上流Javaソースの変更は行わない。ビルド専用init scriptでLoomのSNAPSHOT指定を固定の1.14.10へ解決し、Forge versionをABSと同じ47.4.10にする。

`.e2e/cache/mctest/<key>/` のkeyには、固定条件、loader、JDK 21/17の実バージョン、OS/architecture、ビルドinit scriptのハッシュを含める。`manifest.json` の条件digestと全成果物SHA-256を毎回検証する。破損・異なる出自のキャッシュは失敗させる。正式な上流リリースJARと自前ビルドを同一視しない。

キャッシュには実行用JAR、配布名前空間のJAR、MITライセンス、Gradleの依存検証メタデータを保存する。通常のE2Eはキャッシュヒット時にソースを再ビルドしない。Gradleホームも `.e2e/cache/` 配下へ分離する。初回に取得した依存キャッシュは以後再利用する。取得ソース・buildログはGit除外の `.e2e/cache/b/` に置き、Windowsのネイティブ起動制約を避けるため短い作業パスを使用する。ビルドとその子孫の終了を確認した後、成功したソース展開・中間build出力を削除し、取得ZIP・ログ・測定記録を残す。MCTestのGradleは最大2 GiB、ABSの準備Gradleは最大1 GiB、双方2 workers・parallel無効で実行する。

これらはGradle本体のヒープ上限で、外部コンパイラやnative memoryを含む全体上限ではない。Linux初回Forgeツールビルドでは所有プロセス合計7329.4 MiB RSSを測定した。通常E2Eのキャッシュヒットと、初回source buildの資源消費を分けて扱う。

Fabricでは、上流ビルドが生成する**named開発用JAR**を既存Loomの `runtimeOnly` へ入れる。配布用intermediary JARの「新しいLoomで作られた」というガードを削除・偽装しない。配布用MCTest JARの旧Loom remap成功や、配布ABS JARの実機互換性をこの経路で検証したことにはしない。

## プロセス管理と終了

Nodeが直接起動したroot PIDと生成時刻を保持し、WindowsはCIMの親子関係・生成時刻、Linuxは `/proc` と独立process groupで追跡する。終了時にinventoryを再確認し、PID再利用の異なるプロセスを対象にしない。Javaという名前やリポジトリ全体を条件に一括終了しない。監視情報を取得できない場合は、管理する直接childを終了しても「子孫が全て消えた」と断定せず失敗する。

サーバー用の小さなJavaランチャーは `e2e/launcher/` にあり、Modのsource set/JARには入れない。MinecraftのServer threadが終了し、delegate mainが戻ったことを確認して、残る非daemonスレッドを記録したうえでJVMを終了する。Server thread未起動・例外・寿命超過は非ゼロ。OSからの強制終了を0へ読み替える仕組みではない。実際の原因と適用結果は検証記録に示す。

長い起動引数はJava argfileへ出力する。Loomの入れ子argfileは展開し、Java 17がWindowsで使うネイティブ文字コードへ小さなJDK helperで変換する。表現不能な文字は起動前に失敗させる。スペース・日本語を含む引数の実Javaテストも内部テストに含む。

## 診断と操作

runごとに `.e2e/runs/<id>/` を作る。server/client-a/client-bのworld・設定・ログ・クラッシュレポートは当該runだけに置く。最低限次を確認する。

- `result.json`: 総合判定、エラー、cleanup判定、commit、Node/JDK、ツール出自、所要時間、メモリ集計。
- `events.jsonl`: port別のRPC要求/応答、ready、アサーション到達点。正常な`result`の有無だけで成功判定しない。
- `preparation.log` / `preparation-resources.jsonl`: Gradleとその子プロセスを含む準備段階。
- `server.log` / `client-a.log` / `client-b.log` / `runtime-resources.jsonl`: ゲームとNodeを含む実行段階。
- `*-threads.txt`、`*-vm-flags.txt`、各instanceの `mctest/screenshots/`、`post-server-threads.txt`、`crash-reports/`。

RSSはプロセスごとの実測値と、同時点の管理対象+Nodeの合計を記録する。観測できるCIM・jcmd等のcontroller helperも集計するが、これらは終了操作対象には加えない。個別OS peakの和を同時peakとして扱わない。RSSには共有ページの重複があり、OS全体・GPU VRAMの使用量ではない。監視はサンプリングなので短命なhelperや短時間のピークを見逃し得る。Java Xmxは別途VM.flagsでも観測する。外側から起動したXvfb等の量はこの集計とは分けて考える。

完了して全プロセスが消えたrunのみ、成功・失敗それぞれ直近5件を保持する。未完了・inventory不明・管理印のないディレクトリは自動削除しない。必要な証跡は次の実行前に別途保管する。

エージェントの探索も同じ `RpcClient` と生RPCを使用できる。接続先は管理対象のportとPIDを照合すること。MCPやAIは自動実行には不要で、MCPのインストールもこの手順では行わない。新しいシナリオは `scenarios/minimal.mjs` の通常操作・観測の区別に従い、内部処理の異常系は `tests/` へ追加する。追加スイートや汎用world生成の設計は後続Phaseで判断する。

## 制約

RPCは127.0.0.1限定だが上流には認証・Origin検証がない。信頼できる隔離した開発/CI環境に限定し、実アカウント、実world、通常サーバーへ持ち込まない。サーバーもloopback/offline固定。テスト用Mod、権限バイパス、ランチャーを製品へ組み込まない。`.e2e/` は全て生成物でありGit管理しない。削除する場合はrun lockと所有プロセスの終了を確認し、このディレクトリ以外のユーザーデータに対象を広げない。
