# 認可分離の検証記録

## 基準検証（2026-12-07）

基準コミット: `2b7317b477bedb7b78e47db9aa5ea23ddb74b960`。
Java: Temurin 17.0.21+9、Gradle 8.8、Windows amd64。

- `./gradlew clean test build --no-daemon`: 成功。既存6モジュール、246テスト（common 209、addon 37）、失敗・error・skipは0。
- `./gradlew :forge:runGameTestServer --no-daemon`: 成功。必須6件成功。
- オフラインGameTestは既存Architectury agentのキャッシュ不足で失敗し、通常実行で取得後に成功した。依存の追加はない。
- 基準ログ: `out/authorization-extraction/baseline/`。過去の検証結果と今回の結果を区別する。

## 承認済みの競合修正

分離前実装で、認可後・更新前にManager所属を削除しても所属追加が成功し、Archive後にも所属追加が成功することを2件の決定的なinterleavingで確認した。修正前の2テストは成功し、不正更新・成功監査・revision増加・再読込後の残存を確認した。旧挙動を仕様として維持する意味ではない。

ユーザーは競合に起因する不正更新を拒否する意味変更だけを承認した。通常のロール・権限・OP・音声ポリシーの変更は承認されていない。

組織のID予約・Archive・所属追加/削除と、移転のrequest/accept/reject/cancel/expire/completeを調査。事前取得した結果で更新する組織操作と移転操作に同種の競合を確認した。Public grant作成は認証済みOPコンテキストと不変の許可リストを使用し、他のロールやgrantに基づく認可はない。revokeは最新リストから削除し、既に削除されたgrantでは更新自体が失敗する。OP状態のライブ再取得や外部認証I/Oは追加しない。

更新callback内で渡された最新状態に対して、所属・組織状態・grantを再評価する。移転の状態遷移では対象レコードの一致も検証し、並行した完了や取消を古いレコードで上書きしない。拒否は成功監査生成とrevision加算より前に例外となる。先行操作は維持される。追加のロック取得や外部I/Oは行わない。

最初の修正後 `:common:compileJava :common:test --offline --no-daemon`: 成功。元の競合再現手法を維持して拒否・先行状態維持を検証するテストへ変更した。後続Phaseと最終検証は下記に追記する。


## Phaseごとのレビュー単位と検証

| 単位 | 根拠コミット | 実行した検証 | 結果 |
|---|---|---|---|
| 承認済み競合修正 | 4131dc7 | :common:compileJava :common:test | 成功。認可後のManager削除・Archiveによる不正更新を拒否する回帰に変更。 |
| Phase 2 状態境界 | de84321 | :common:compileJava :common:test | 成功。最新統合contentへのマージと拒否時の状態保持を追加検証。 |
| Phase 3 公開API | 339fd53 | :authorization-api:compileJava :authorization-api:test :common:compileJava :common:test :tts-addon:test | 成功。追加契約テストも実行。純粋モジュール追加と同時にGradleを分岐。 |
| Phase 4 標準実装 | d471959 | :authorization-api:test :authorization-core:test :common:test :tts-addon:test | 成功。旧新判定比較、偽造/他issuer/期限切れハンドル、未知権限/scope、ロール合成・失効、追加競合回帰。 |
| Phase 5 接続/成果物 | 5e97a3f | 両loaderを含むcompile/test、最終clean test build、純粋Javaのみ再コンパイル/test/verifyIsolation、Forge GameTest | 成功。最終結果は下記。 |

Phase 2の暫定的な状態投影型は、Phase 4でAPIのAuthorizationContent/Stateへ集約し、最終実装では削除した。互換層に組織管理やgrant更新の二重実装は残していない。旧評価器はテストソースにだけ固定しており、稼働成果物には入らない。

## 最終検証（対象コード: 5e97a3f）

Java 17.0.21+9、Gradle 8.8、Minecraft 1.20.1、Forge 47.4.10、Windows amd64。

| 検証 | 結果と根拠 |
|---|---|
| ./gradlew clean test build --no-daemon | 全8モジュール成功、74タスクを実行。276テスト（api 3/core 7/common 229/addon 37）、failures/errors/skippedはいずれも0。out/authorization-extraction/final-build-packaging.logと各test-results/test XML。 |
| 新設モジュール単独 | API/coreのcompileJava・test・verifyIsolationを--rerun-tasks --offline --no-daemonで実行して成功。Modのコンパイル・Minecraft起動タスクは含まれない。pure-java-final.log。 |
| ./gradlew :forge:runGameTestServer --no-daemon | 最終cleanビルド後に全6必須GameTest成功。final-gametest-clean.log。API移動後のクラス読み込み、サーバー開始/停止と既存NBT/playback検証を含む。 |
| 依存境界 | 各純粋モジュールのcheck内verifyIsolationが成功。JDK 17 jdepsでもapi → java.base、core → api/java.baseのみ。api-dependencies.logとcore-dependencies.log。 |
| 旧新比較 | 許可/拒否コード/メッセージの完全一致を5万超の組合せで確認。全主体種別、各ロール/複数ロール、複数組織の分離、Public/個人/組織/World Object/Global、Active/Archive/Tombstone/不明組織、OPとPublic設定、grant期限・失効、cancelを比較。承認された競合修正は通常比較の対象外として、同じinterleavingを安全動作の独立テストで検証。 |
| 競合と失敗 | Manager削除、grant失効、Archive、Tombstone、同一組織ID作成、移転の重複request/accept/cancel/expire/completeと対象組織失効を検証。拒否された操作のrevision/成功監査/状態追加がないことを確認。無関係な組織変更で有効な移転完了を拒否しない回帰も含む。 |
| 永続化 | v1固定JSON fixtureの読み込み・権限判定・更新・保存・再読込、前世代の元byte列、enum/grant/移転の保持、NBT復元整合性を確認。最新統合状態へのマージ、書き込み失敗時のメモリー/主ファイル保持、保存できない汎用権限の事前拒否も検証。既存の全永続化・Catalog・辞書テストは削除/緩和していない。 |
| JAR | api/coreの全25クラスがcommon/Fabric/Forgeに各1回存在。tts-addon/tts-addon-fabric/tts-addon-forgeへのコピーは0。全成果物のクラス重複・テスト評価器/競合テスト/fixture混入は0。artifact-inspection.log。 |
| 文書・差分 | lychee --offlineの対象文書リンクは3件OK、0 errors。git diff --check成功。外部サイトの可用性はオフライン検査の対象外。 |

## 中間失敗と修正

抽出後最初のForge開発GameTestはSpeechActorTypeのNoClassDefFoundErrorで起動に失敗した（final-gametest.log）。Forgeの開発用モジュール層が、commonと別JARに分かれた旧パッケージを解決できなかったためであり、分離前の認可競合とは別の問題である。commonのjar/sourcesJarへ純粋2プロジェクトのmain出力を組み込み、loader側はその成果物をtransitive falseで一度だけ同梱する構成へ修正した。修正後GameTest成功、さらにclean test buildとGameTestを再実行して成功した。反射・グローバルなクラス登録などで問題を隠蔽していない。

## 残存する結合・未検証

- 音声/World Objectポリシー、既存API互換型と役割定義、統合JSONストア、NBT適用/復元はcommonに残る。汎用6型の旧FQNはAPI内で維持する。詳細はdocs/authorization-modules.md。
- 通常認可は既存規則のまま。更新時の標準認可はcallbackの最新contentだけを評価し、外部の任意サービスを呼ばない。初回のカスタムSpeechAuthorizationServiceは維持するが、外部認可と独自権限の合成は今回設計/実装していない。
- 有効期限は既存APIと同じく操作に渡されたInstantで評価する。OPは認証済み実行コンテキストの値を使用し、callback内でプレイヤーリストを再取得しない。
- 実ユーザーワールドを複製した更新・再起動、Forge/FabricのGUI・複数クライアント・実際の所有権操作、クライアントでの音声再生は未実施。固定JSON fixture、既存単体テスト、headless Forge GameTestの成功と区別する。
- LuckPerms/FTB Teams連携、独立Mod配布、ストレージ分割・データ移行は対象外。従来2ファイル保存をまとめたファイルシステム原子性の追加は行っていない。
