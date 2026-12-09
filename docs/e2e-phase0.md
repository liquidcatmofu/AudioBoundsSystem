# ABS 実クライアントE2E — Phase 0 調査記録と導入計画

状態: Phase 0報告完了。Forgeの最小シナリオは成功。Fabricは同じ操作に成功したが正常終了確認に失敗。正式採用・Phase 1以降は承認待ち。

## 検証基準

- 日付: 2026-12-09（Asia/Tokyo）。OS: Windows amd64。
- 再開時HEAD: `01a862547264e92565aa9d5453d93fbdfc8b094a`、ブランチ `main`、作業ツリーはクリーン。
- `git log` でPR #1のマージコミットと親 `89afafe` を確認。巻き戻し・既存変更の破棄はしていない。
- Java: Temurin 17.0.21+9、Gradle 8.8、Node.js 24.22.3。Node.js 22での実行は未検証。
- ABS: Minecraft 1.20.1、Forge 47.4.10、Fabric Loader 0.19.3、Fabric API 0.92.9+1.20.1、Architectury API 9.2.14、Architectury Loom 1.7.435。
- 生成物・取得ソース・ログは既存のGit除外対象 `out/e2e-poc/` に置く。

| 既存検証 | コマンド | 結果 |
|---|---|---|
| マージ後ビルド | `./gradlew test build --no-daemon` | 成功、66タスク中64件up-to-date。`main-baseline-build.log` |
| 単体テスト再実行 | `./gradlew :authorization-api:test :authorization-core:test :common:test :tts-addon:test --rerun-tasks --no-daemon` | 成功、276件。`main-baseline-tests.log` と各モジュールのJUnit XML |
| Forge GameTest | `./gradlew :forge:runGameTestServer --no-daemon` | 必須6件成功、31秒。`main-baseline-gametest.log` |

最初のsandbox内ビルドはユーザーGradleキャッシュのlockへのアクセス拒否で失敗。キャッシュアクセスを伴う再実行は成功した。MinecraftやABSの不具合とは分類しない。

## 既存構成の確認

指定の `Concept.md`、architecture-decisions、implementation-status、testing、release-checklist、authorization-modules、authorization-extraction-verification はすべて存在する。認可抽出後の実機GUI・複数クライアント検証が未実施である旨は既存記録とも一致する。

8モジュールのGradle設定と `.github/workflows/build.yml` を確認。既存CIはJava 17のbuildとForge GameTestを実行する。認可API/coreは純粋Java、commonのJARに一度組み込み、loaderがそれを取り込む。テスト依存をこの経路へ追加してはならない。

Forge/Fabric双方に `runClientOne` / `runClientTwo` があり、ゲームディレクトリとusernameが分離される。ただしRPCポート・UUID・キャッシュ・起動管理のE2E要件が満たされた証拠にはならない。Forgeの `runServer` は既存の `ForgeDevelopmentLauncher` を使う。両loaderの開発クライアントは既定でTTS Addonも読み込むため、ABS単独の起動検証は別途隔離した構成が必要。

既存GameTestはブロック生成・NBT往復等のサーバー内検証であり、通常設置・GUI・クライアント通信の代替にしない。`SpeakerConfigScreen` はCycleButton/EditBox/Buttonを使用し、保存は `SAVE_SPEAKER_CONFIG` を送信する。保存前の権限照会とサーバー結果待機があるため、画面が開いたことだけを成功にしない。ネットワーク側はconfigure/trigger/link/transferの権限を分けて扱う。

`ABSServerLifecycle` にはPLAYER_JOINの再生同期がある。ディメンション移動不具合の実機再現・修正は今回行わない。途中再生、離脱時の音声・字幕消去、戻った時の位置同期、別次元同一座標の分離、転送中の移動、再接続は将来の音声E2E候補に残す。

## 第一候補と取得状況

候補はMCTest `1.20.1.1`。ソースは1.20.1ブランチのコミット `90f84b5d536bd4493d453c00ace2f32cda9baccd` に固定して検査した。最新版ブランチやWebサイトの説明だけで互換性を判断しない。

- [上流固定ソース](https://github.com/CoolerProYT/MC-Test/tree/90f84b5d536bd4493d453c00ace2f32cda9baccd)
- [導入説明](https://mctest.coolerpromc.com/guide/getting-started)
- [生RPC仕様](https://mctest.coolerpromc.com/reference/protocol)

公開Mavenの以下のURLは実取得で404だった（2026-12-09）。不存在を成功や互換性確認として扱わない。

```text
https://maven.coolerpromc.com/releases/com/coolerpromc/mctest/mctest-forge-1.20.1/maven-metadata.xml
https://maven.coolerpromc.com/releases/com/coolerpromc/mctest/mctest-fabric-1.20.1/maven-metadata.xml
https://maven.coolerpromc.com/releases/com/coolerpromc/mctest/mctest-forge-1.20.1/1.20.1.1/mctest-forge-1.20.1-1.20.1.1.jar
```

GitHub branches APIでは対応ブランチと固定SHAを取得できた。Releases APIの取得結果に代替配布成果物はなかった。固定ソースのzipを `out/e2e-poc/source/` に展開し、その中だけでビルドを試行した。ABSの製品依存関係は変更していない。

```powershell
# 作業場所: out/e2e-poc/source/CoolerProYT-MC-Test-90f84b5
./gradlew.bat :forge:build :fabric:build --no-daemon
```

Java 17での上流ビルドは設定段階で失敗。上流wrapperはGradle 9.7.1、解決されたFabric Loom 1.14.10には実行用Java 21以上が必要だった。ソースの `java_version=17` はゲーム向けtoolchain指定であり、ビルドJVMの要件と区別する。既存のJDK 21による再試行は7分23秒で両loaderのbuildに成功した（`mctest-source-build-jdk21.log`）。上流zipのSHA-256は `7bae6dd2d8d5562ae8d6cd6b318f38b6fca95f0c6b496531c7acda144013c5d4`。

Forgeの上流metadataは最低47.4.28を要求し、ABSの47.4.10とは不一致。このため上流ソースのGradle propertyだけを上書きして `./gradlew.bat :forge:jar :forge:reobfJar '-Pforge_version=47.4.10' --no-daemon` をJDK 21で実行し、1分8秒で成功した（`mctest-forge-47.4.10-build-retry.log`）。最初の引用符なし引数はPowerShellに分割されtask選択で失敗した。ABSのForge設定や上流Javaソースは変更していない。この再ビルド品を公式配布版と同一視しない。

一時的な `out/e2e-poc/poc.init.gradle` と `startup.mjs` により隔離した起動を試行した。最初のafterEvaluate依存追加は既にresolve済みのため失敗し、plugin適用時へ移した。Fabricの配布用JARをmodRuntimeOnlyへ入れた試行は、Loom 1.7.435が「newer version of Loom (1.14.10)」として拒否した。製品Loomを更新せず、上流のMojang名開発用JARをruntimeOnlyへ入れる別試行で切り分ける。これは配布用JARの実行時互換性の確認にはならない。

Forge 47.4.10向けJARのSHA-256は `8201f79835d138e54032f1cc612754057c420f458052e871d3c77e359261e1f3`。生成metadataの `[47.4.10,)` とentrypointのclass major 61（Java 17）を確認した。LoomのSRG→named変換は成功。試行用スクリプトにはWindowsの引数引用とLoom runDirの相対パス指定の修正が必要だった。いずれも製品コードの修正ではない。

`node out/e2e-poc/startup.mjs forge` の試行で、Java 17専用サーバーはABS・TTS Addon・MCTestを読み込み、127.0.0.1:25665でlistenし、25698の生RPC `status` / `players` / `stop` が動作した。Gradle開始から正常停止まで44秒（`forge-relative-startup-result.log`、`forge-startup.log`）。これは開発環境であり、配布ABS JARの試験ではない。

`node out/e2e-poc/multi.mjs forge` は `multi-forge-1796826843413/` に新規worldとserver/client-a/client-bを生成。server ready 28.6秒、A ready 59.9秒、B ready 90.5秒（開始からの累積）。各statusで一意gameDir・PID・RPCポートを照合した。A（PlayerOne）は3.1秒でin-worldに到達したが、Bは30秒で「Failed to connect to the server: Timed out」となった。したがって2人同時参加・非OPアサーション・設置以降のシナリオは未実行。`rpc.jsonl` と各ゲームのdebug.logに証拠を保存した。失敗後は両clientのquitとserverのstopが応答し、3つのGradle親プロセスがすべてexit 0になった。ゲーム終了の成功とシナリオ失敗は別の判定である。

`node out/e2e-poc/multi.mjs forge reverse` の別world `multi-forge-1796827025168/` ではB→Aの順で両方の接続に成功。初回timeoutは未解明の不安定性として残す。サーバー `players` のPlayerOne UUIDは `9fcfeca6-a915-30ca-b4d5-90473e8e3017`、PlayerTwoは `c4b25999-677f-39e1-bd5e-172e451bb84d`、両者 `op=false` を実測した。consoleで組織/ロール/所持品を初期化し、A自身の所有組織選択コマンド→selectItem→useOnでスピーカーを設置。サーバー側のblockと所有組織orga、WorldObjectIdの存在を確認し、GUIを開いてRadiusへ9を入力できた。ただしSaveは画面外でassertに失敗した。ABSのmouseScrolledはdeltaの符号だけを使い1イベント1行移動するため、PoCスクリプトの1回の大きなscrollでは足りなかった。画面外ボタンを直接呼び出さず、可視判定まで複数回scrollする方針へ修正した。失敗時のスクリーンショット・3JVMのthread dumpと正常終了を記録した。

次のworld `multi-forge-1796827200642/` では、可視のSaveをclickWidgetで押し、serverの `data get block ... Bounds.Radius` が9.0dを返した。ただし即座に再表示したGUIは16.0だった。これを成功扱いせず失敗画像・thread dumpを採取し、GUIのSAVE結果による自動終了とclient NBT同期の両方を待つようにPoC側を修正した。製品コードには変更を加えていない。

### Forgeの最終PoC成功記録

`node out/e2e-poc/multi.mjs forge reverse` の `multi-forge-1796827370291/` では以下をすべて自動実行して成功した。Nodeの表示は拡張シナリオの未実装を示す `partial-poc-success` であり、Phase 0の通常設置・GUI設定・別主体操作という最小シナリオを満たす。Phase 1以降の完成や全要件の達成は意味しない。

1. Java 17 / Forge 47.4.10の専用serverと独立した2クライアントを起動。A/BのPID・gameDir・portを照合。
2. 同一serverへの参加と異なる名前/UUID、両者非OPをserver `players` でassert。
3. 管理consoleで組織A/Bと所属を作成（AはorgaのBUILDER、BはorgbのVIEWER）、所持品と位置を準備。Aが通常コマンドで設置先orgaを選択。
4. Aがspeakerを手に持ち、草ブロック上面への `useOn` で設置。server block、orga所有、WorldObjectIdを確認。
5. Aがspeakerを右クリックしてGUIを開き、Radiusへ9をキー入力。複数回スクロールして可視かつactiveのSaveを通常click。
6. serverのRadius=9.0d、GUIの正常終了、client NBTへの9.0d反映をそれぞれ待機。再度右クリックし、GUIに9が表示されることをassert。
7. 実測したserver値に対して意図的に8を期待するassertを実行し、確実に失敗することを確認。
8. Bが右クリック。Saveのdisabledを確認し、破壊も試行。10tick後にserver blockと完全なblockEntity NBTが変更前と同一であることをassert。
9. consoleでBにorgaのBUILDERを付与し、両者非OPを再assert。同じGUI操作でBがRadius=11を保存し、server値11.0dをassert。単なる操作不能を拒否成功と誤認していない。
10. 両clientをquit、serverをstop。3つのGradle親プロセスがexit 0になり、cleanup完了。

server ready 25.636秒、A ready 54.122秒、B ready 83.729秒（累積）。シナリオ判定まで96.343秒、正常終了完了まで99.107秒。証拠は `forge-multi-sync-result.log`、当該runの `rpc.jsonl`、各log、`client-a/mctest/screenshots/saved-radius-9.png`。設置・設定・破壊をsetblock/data merge/内部APIで代替していない。`data get` は観測専用。

このPoCでは再生操作、所有権移転、再起動永続化、ABS単独、配布ABS JAR、Linuxを試験していない。AのBUILDER+OPERATOR同時所属も未検証。現行consoleのmember setは単一ロールの置換なので、将来の複数ロール初期化には既存スキーマの小fixture等を検討し、テスト目的の製品コマンド追加は先行しない。

### Fabricの操作成功と終了失敗

同じスクリプトを `node out/e2e-poc/multi.mjs fabric reverse` で実行し、`multi-fabric-1796827491963/` に隔離。Fabric用は上流生成のnamed開発用JARをruntimeOnlyで読み込んだ。SHA-256は `a0bee84f97f7aab02d23ef795c934a6bde4c426db304412b4e9b459aacfdf667`。

Forgeと同じ、2人参加・異なるUUID・非OP・通常設置・orga所有とobject ID・可視widgetによる保存・server=9/client同期/GUI再表示=9・誤った期待値8の失敗・BのSave無効化/破壊拒否と完全NBT不変・非OPのBに権限を付与した後のserver=11保存を確認した。client A/Bはquit後exit 0。serverもstopに応答し、全dimensionのworld保存完了ログを出した。

ただしserver JVMが60秒以内に終了しなかったため、当該PoC識別子を付けたJVMだけを強制終了した。`:fabric:runServer` はexit value -1で失敗した。これは正常終了の成功ではない。原因は未確定であり、Forgeで既に対策されているArchitectury workerの残存等を次段階で切り分ける。ユーザーの通常ゲーム/他のJavaを一括終了していない。後続のOS確認で今回の識別子付きJVMと3親PIDの残存は0だった。

server ready 126.611秒、A ready 237.863秒、B ready 336.363秒（累積）、操作判定まで346.914秒。強制cleanupまで約408秒。キャッシュ状態と初回設定処理がForge最終runと異なるため、loader固有の性能差と断定しない。操作終了直前のRSS/peak RSS（MiB）はserver PID 48244: 1497.8/1504.2、A PID 38508: 1762.9/1783.6、B PID 42456: 1802.0/1847.4。RSS合計5062.6 MiBで、OS・Gradle等を含む全体ピークではない。

**判定上の注意:** この実行時点の使い捨てPoCスクリプトには、操作成功を先に `partial-poc-success` と出し、finally内の強制cleanupを終了コードへ反映しない欠陥があった。そのため保存済みNode終了コード0をスイート成功の根拠にしてはならない。Fabricの総合判定は「正常終了失敗」。観測後にスクリプトを修正し、cleanup timeout/非ゼロ終了/残存を失敗にし、最終結果をcleanup後に出すようにした。修正後は構文検査のみで、重量級シナリオの再実行はしていない。この原型を完成したランナーとして導入しない。

## 固定ソースで確認したAPIと制約

以下はソース確認結果であり、ABS実機での動作成功ではない。

| 要件 | 確認した実装 | 実行上の残課題 |
|---|---|---|
| Forge / Fabric / Java 17 | 両loaderのentrypointとmetadata、Java 17 toolchainがある | JARの実ビルド・Java 17起動が必要。上流Forgeは47.4.28、Fabric APIは0.92.12でABSと異なる |
| 専用サーバー | `MCTestServer`、`ServerMethods`、loader別イベント登録 | ABSのサーバー起動との共存を実証する |
| 独立RPC | `mctest.port` / `mctest.serverPort` | A/B/serverを異なるポートにしPID・gameDirも照合する |
| AIを使わない操作 | WebSocketで `{id,method,params}`、同idのresult/error | MCPは不要。全接続・RPCに外部タイムアウトを付ける |
| MCP操作 | ソースの `mctest-mcp` は0.3.0、Node >=22 | npm配布版との同一性・実行は未検証。PoCは生RPCを優先 |
| GUI | `snapshot`, `clickWidget`, `click`, `key`, `type`, `scroll` | ABSのスクロール領域と画面外Saveを実操作で確認する |
| 通常設置・破壊 | `useOn` は `MultiPlayerGameMode.useItemOn`、破壊はgameMode経由 | リーチ内で実行しサーバー側block/NBTで確定する |
| 非OP確認 | サーバー `players` がUUIDと `isOp` を返す | 各認可ケースの直前に両プレイヤーの `op=false` をassertする |
| 自動OP無効化 | `MCTestServer.autoOp()` が `mctest.autoOp=false` を読む | 既定true。必ず起動引数に指定し、既存ops.jsonを再利用しない |
| 権威ある観測 | サーバー `block` が `saveWithFullMetadata()` のSNBTを返す | クライアントblockと区別。SNBT構文を壊す部分一致判定を避ける |
| 初期化 | サーバー `command` はconsole権限、結果と出力を返す | 組織・所属・inventory・環境初期化に限定する |
| 終了 | クライアント `quit`、サーバー `stop` | 応答後のPID終了まで有限時間で確認する |
| ネットワーク | `ControlServer.HOST` は127.0.0.1固定 | 認証・Origin検証はWebSocket handshakeに見当たらない。ローカル他プロセスを信頼するテスト環境に限定 |

上流のランチャーはGradle起動とプロセス探索によるfallbackを持つ。プロジェクト全体のJava検索で既存開発ゲームまで巻き込む設計は流用せず、当該runのPID・開始時刻・一意gameDirを検証して終了させる。上流の簡易RPCサンプルは全待機のタイムアウト保証をそのまま満たすものではない。

Forge実機で利用できた生RPCは、clientの `status` / `connect` / `command` / `selectItem` / `useOn` / `snapshot` / `clickWidget` / `key` / `type` / `scroll` / `closeScreen` / `breakBlock` / `block(source=client)` / `screenshot` / `quit`、serverの `status` / `players` / `command` / `block` / `waitFor` / `stop`。GUI widget操作で足りたため座標clickへのfallbackは不要だったが、座標clickとMCP経由の操作自体は未実行。未実行APIを「利用できない」とは断定しない。配布Maven成果物の取得とFabric配布JARの旧Loom remapは失敗した経路として区別する。

ライセンスは固定ソース内のMIT License（Copyright 2026 CoolerProMC）で確認。コピー・再配布時は著作権表示と許諾文を保持する。Minecraft本体・mappings・loaderの再配布条件までMITになるわけではなく、それぞれの条件に従う。巨大な取得物や上流ソースをABSのGit管理には追加しない。

## 実機PoCの判定表

| 項目 | 判定 | 必要な証拠 |
|---|---|---|
| ABS入り専用サーバーとMCTestの共存 | 両loaderで起動成功 | Java 17、status/mod一覧、127.0.0.1 listen。終了は別判定 |
| 2クライアント起動・独立RPC | 両loaderで成功 | A/Bのtitle ready、異なるPID/gameDir/port |
| 2クライアント同時参加 | 両loaderで成功、Forge初回timeoutあり | 別UUIDと両者op=falseをserver playersで照合 |
| 非OPの通常設置 | 両loaderで成功 | playersのop=false、useOn履歴、server block |
| GUIを開く・変更・保存・再表示 | 両loaderの最終PoCで成功 | 可視widget操作、server=9、client同期と再表示=9 |
| 所有組織・object UUID確認 | 両loaderで成功 | server NBTのorgaとWorldObjectId |
| 他プレイヤーの拒否・権限付与後の成功 | 両loaderで設定保存・破壊拒否を確認 | disabled Save、完全NBT不変、付与後の通常保存でserver=11。再生は未検証 |
| 保存・再起動 | 未検証 | 同一world再起動後の状態、再操作 |
| 全プロセス終了・異常終了時cleanup | Forge正常終了成功、Fabric server正常終了失敗 | Fabricは保存後の強制cleanupで残存0。ユーザー中断時の検証は未実施 |
| Fabricの起動・操作 | 開発用JARで成功、終了に制約 | 配布用JARの旧Loom remapは失敗。上記記録参照 |
| RSS・起動時間 | 一部測定 | 下記。OS全体・launcher等を含む総量は未測定 |
| Linux CI | 未検証 | Xvfb/Mesaで同じシナリオを実行した記録 |

JVMヒープ上限はserver 1024 MiB、A/B各1536 MiB、Xms各128 MiBを指定。初回の複数起動時、Windows Get-Processで以下を観測した（`memory-samples.jsonl`）。安定した最小値は未決定。MCTestソースビルドのメモリや既存GameTest時間を、この3プロセスの実測値として転用しない。

| JVM | PID | 23:35:42のRSS MiB | その時点までのpeak RSS MiB |
|---|---:|---:|---:|
| server | 35380 | 1498.1 | 1575.8 |
| Client A | 46272 | 2055.5 | 2199.9 |
| Client B | 44908 | 1996.6 | 2143.9 |

同時点のゲームRSS合計は5550.2 MiB。個別peakの和は同時ピークではない。Gradle launcher/daemon、Node、描画・OSを含む全体量は未計測なので、Linux CIのメモリ予算が十分とはまだ判断できない。ヒープ4 GiBだけを必要メモリとして案内しない。

Forge最終成功runの操作終了直前のRSS/peak RSS（MiB）はserver PID 13172: 1482.6/1594.0、A PID 48740: 2055.9/2153.3、B PID 3948: 2063.9/2172.6。同時点のRSS合計は5602.4 MiB。継続サンプリングではないため、スイート全体の同時最大RSSではない。

既存6 Modモジュールのbuild/libsにある20 JAR（開発用・source等を含む）を走査し、MCTestクラスと同名のnested JARは0件だった（`abs-artifact-isolation.json`）。PoC依存は明示的に `-I out/e2e-poc/poc.init.gradle` を渡した起動だけへ追加し、製品Gradle/POM/ソースは変更していない。

## 承認後の導入案

推奨はMCTestを第一候補として維持し、固定ソースからの再現可能なテスト専用ビルドを使う方針について承認を得ること。Forgeの47.4.10向け再ビルド・Loom remap/refmap・Java 17実機操作は確認できた。Fabric配布JARの旧Loom remap拒否、正常終了失敗、Forge初回接続timeoutは未解決であり、CIの必須gateへ採用できる状態ではない。Phase 1の最初にこの3点とcleanupの失敗判定を解決・再検証する。製品Loom/Forge更新やテスト専用の製品コード変更は提案に含めない。

代わりに上流の互換成果物公開を待つ案はローカルsource buildの保守負担を減らせるが、公開時期とABSの旧Loomへの対応は未確定。代替OSSへ切り替える場合も同じGUI/複数非OPのPoCが必要であり、起動テストだけで今回の主要要件を満たしたとしない。

予定構成は `e2e/package.json`、`runner.mjs`、`lib/rpc.mjs`、`lib/process.mjs`、`tests/*.test.mjs`、小さなconfig/fixturesのみ。Node標準のtest/assert/WebSocket/child_processを使い、操作の共通化は生RPCの薄いclientに留める。Playwright・PCM・外部Mod連携は今回導入しない。

1. Phase 1: PID管理、有限待機、RPC照合、操作履歴、結果・バージョン・JAR hash・RSS・スクリーンショットを整備。ゲーム終了確認までを総合判定に含め、cleanupでの失敗をfinallyが隠さない構成にする。接続失敗・応答欠落・意図的な期待値不一致・終了timeoutを実際に失敗として検証する。PoCは起動中にGradleを保持するが、完成版では事前build/起動情報生成とNodeによるゲームPID管理を分け、不要なGradle JVMを残さない方式を検証する。
2. Phase 2: 一意run配下にserver/A/Bを分離。loopback/offlineの新規flat world、固定seed・gamerule・言語・960×540/GUI 2・FPS 30を生成。音声エンジンは維持。生成後の実ワールドと有効設定を観測する。Clean/Persistenceから開始し、Legacyは出自を示せる小fixtureが用意できた時だけ追加する。
3. Phase 3: 管理consoleで組織A/BとBuilder/Operator等を初期化し、非OPで設置→GUI→保存→server NBT→B拒否→B付与後成功。続いて既存の移転コマンド/GUIによるrequest/不正accept/正当accept/cancelと再起動を検証する。管理APIで検証対象の設置・保存・再生・破壊を代替しない。
4. Phase 4: rootのtask選択と名前衝突を確認して `gameTest`、`smokeTest`、`e2eTest`、`verifyAll` を集約。loader/suiteはpropertyで選ぶ。既存 `build` / `test` にNodeや重量級E2Eを要求せず、空の成功taskは作らない。ビルド後にゲームを直列起動しGradleとNodeの二重制御を避ける。
5. CI: 独立 `workflow_dispatch`、read-only、有限job timeout、Xvfb/Mesa、失敗時にもログをupload。定期実行/必須checkは別承認。workflow変更後actionlintを実行する。

サーバー設定上書きは上流のoffline/whitelist処理にも注意する。`server-ip=127.0.0.1` とRPC listenerを実測し、外部公開されないことを確認する。実アカウント・既存world/configは使わない。RPC認証がないため、共有ホストでの利用は避け、CIも隔離した一時環境とする。製品JAR/POMにMCTestが含まれないことは、依存設定だけでなく最終JARの全エントリと依存関係を検査する。

代替候補の [MC-Runtime-Test](https://github.com/headlesshq/mc-runtime-test-mod) と [HeadlessMC](https://github.com/headlesshq/headlessmc) は起動/実行時テストの候補。今回の独自GUI・2非OPクライアントの一式を満たす固定版APIは未確認。MCTestの取得/起動が解決しない場合に比較する。大規模独自Mod・製品コードのテスト用変更・恒久的製品依存追加は承認なしで進めない。

Phase 0の結果と実装計画を提示した時点で停止し、人間の承認後にPhase 1以降へ進む。今回の承認対象は、上記の制約を前提として固定ソース版MCTestを採用候補に進め、Phase 1で残課題から実装する方針である。Phase 0〜4完了、CI安定稼働、正常終了の両loader成功を承認済みと解釈しない。

本作業のGit管理対象の変更はこの報告、testingの入口、提案ADRのみ。使い捨てのPoCスクリプト・上流ソース・実行証拠は `out/e2e-poc/` に保持し、製品・CIの設定変更は行っていない。後続の再現には当該ローカル成果物を使用する。恒久ランナーのインストール/Gradle公開タスク/CI/シナリオ追加ガイドはPhase 1以降の成果物であり、今回実装済みとはしない。
