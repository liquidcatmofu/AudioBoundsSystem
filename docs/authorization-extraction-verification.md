# 認可分離の検証記録

## 基準検証（2026-12-07）

基準コミット: `2b7317b477bedb7b78e47db9aa5ea23ddb74b960`。
Java: Temurin 17.0.21+9、Gradle 8.8、Windows amd64。

- `./gradlew clean test build --no-daemon`: 成功。既存6モジュール、246テスト（common 209、addon 37）、失敗・error・skipは0。
- `./gradlew :forge:runGameTestServer --no-daemon`: 成功。必須6件成功。
- オフラインGameTestは既存Architectury agentのキャッシュ不足で失敗し、通常実行で取得後に成功した。依存の追加はない。
- 基準ログ: `build/authorization-extraction-baseline/`。過去の検証結果と今回の結果を区別する。

## 承認済みの競合修正

分離前実装で、認可後・更新前にManager所属を削除しても所属追加が成功し、Archive後にも所属追加が成功することを2件の決定的なinterleavingで確認した。修正前の2テストは成功し、不正更新・成功監査・revision増加・再読込後の残存を確認した。旧挙動を仕様として維持する意味ではない。

ユーザーは競合に起因する不正更新を拒否する意味変更だけを承認した。通常のロール・権限・OP・音声ポリシーの変更は承認されていない。

組織のID予約・Archive・所属追加/削除と、移転のrequest/accept/reject/cancel/expire/completeを調査。事前取得した結果で更新する組織操作と移転操作に同種の競合を確認した。Public grant作成は認証済みOPコンテキストと不変の許可リストを使用し、他のロールやgrantに基づく認可はない。revokeは最新リストから削除し、既に削除されたgrantでは更新自体が失敗する。OP状態のライブ再取得や外部認証I/Oは追加しない。

更新callback内で渡された最新状態に対して、所属・組織状態・grantを再評価する。移転の状態遷移では対象レコードの一致も検証し、並行した完了や取消を古いレコードで上書きしない。拒否は成功監査生成とrevision加算より前に例外となる。先行操作は維持される。追加のロック取得や外部I/Oは行わない。

最初の修正後 `:common:compileJava :common:test --offline --no-daemon`: 成功。元の競合再現手法を維持して拒否・先行状態維持を検証するテストへ変更した。後続Phaseと最終検証は下記に追記する。
