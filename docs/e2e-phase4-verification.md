# 実クライアントE2E Phase 4 検証記録

検証日: 2026-12-10 JST。Phase 4は承認済み。音声E2E、PCM測定、ディメンション移動バグ修正、製品機能追加は対象外。前段の受入結果は [Phase 2〜3](e2e-phase2-3-verification.md)。以下は作業中の記録で、未確定の項目を成功扱いしない。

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
