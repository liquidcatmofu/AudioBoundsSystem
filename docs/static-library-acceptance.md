# 静的 Audio Library の受入試験

検証候補では Linux の全対象を分割実行で確認し、Windows では Forge の通常接続順でタイムアウトが残った。通信互換試験は全8構成成功。

## 対象と前提

[資源ベース認可](static-audio-authorization.md) と [所有権移転・復旧](static-library-d3-design.md) を通常サーバーで有効化した。GameTest、MCTest ともに公開スイッチや認可の特例を使わない。以下の SHA は試験した製品・ランナーの版を表す。文書だけの変更は含めない。

- 初回候補 `1636f157df5696755557fd43b38621cfd02da396` で登録時の検証、所有ルートの API 探索、公開停止の撤去、受入シナリオを導入。[push ビルド](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/49138321310) 成功。
- 検証候補 `12a10ff60784d70c0e317948c24c002c13ac6610` は試聴の実データ照合と再認可、再合成中の区間の検証、旧サーバー専用 fixture の分離を追加。[push ビルド](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/49139281214) 成功。
- 2026-12-14 JST。Minecraft 1.20.1、Forge 47.4.10、Fabric Loader 0.19.3、Windows では Node.js 24.11.1、Ubuntu 24.04 では Node.js 24 系と Java 17 系で MCTest を使用。サーバー 1024 MiB、クライアント各 1536 MiB の上限を維持。Linux は Xvfb、ソフトウェア描画と OpenAL null 出力を使用する。PCM の既存の判定条件は変更していない。

## 実クライアントで判定する内容

- persistence は既存のブロック認可と再起動に Library の6ケースを追加した。2人のゲーム内セッションからローカル WebUI を開き、HTTP と Minecraft RPC を経由する。非公開の親と直接 ID、子のコピー後の独立性、WRITE 単独の登録、CONFIGURE 単独の管理と削除、所属・ロールの変更と Others へのフォールスルー禁止を検査する。
- 現 Owner と新 Owner が別々に署名する。片方だけの確定拒否、移転後の複数ルート、元 Owner の新しいルート、同じ lib: 参照の試聴ハッシュ、再起動前後の監査列を照合する。Organization の関連付けは非所属時に拒否し、成立時に Organization ビットだけをクリアする。
- OP による他人の Personal Speaker への設定拒否と NBT 不変、Organization Speaker の次ループ拒否、Organization Controller から Public Speaker への送出拒否・許可・次 step 拒否を確認する。赤石試験のブロックはサーバーコマンドで配置する。audio は実際の GUI・C2S、Controller、キャッシュ、停止、所有者変更を通す。dimension は再接続・次元移動後の新規配信を確認する。
- integration は実際の TTS Addon とローカルの固定 VOICEVOX 互換 Provider を使う。再生中に同じ ID で別の長さ・ハッシュの音声を再合成し、元の参照、開始時刻、ハッシュ、長さとクライアントの再生 ID が変化しないことを確認する。外部商用エンジンやブラウザー DOM の全ボタン操作は対象外。

## ローカル回帰

Windows、Temurin 17.0.21、Gradle 8.8。初回候補は Java 355 件。検証候補は Java 357 件（authorization-api 3、authorization-core 7、common 310、tts-addon 37）。両候補で build、Forge GameTest 必須8件、Node.js 61 件が成功した。ローダー共通の Java 試験を二重計上していない。Forge GameTest は Forge のみで実施した。

初回候補の Windows 実行結果は各ローダーで 48 件成功。実行 ID は次のとおり。

| スイート | Forge | Fabric | 各件数 |
|---|---|---|---:|
| persistence | mxm3j6yt-forge-39e521 | mxm3tmuk-fabric-d4ce25 | 28 |
| integration | mxm3oevh-forge-24a0b0 | mxm3r5hy-fabric-039439 | 4 |
| audio | mxm3wkr4-forge-5e4eaf | mxm3zg61-fabric-d6cdc1 | 13 |
| dimension | mxm42dil-forge-23b165 | mxm457ec-fabric-b720a0 | 3 |

検証候補の Windows 実行では 93 件成功、1スイートが接続に失敗した。

| スイート | Forge | Fabric | 成功件数 Forge / Fabric |
|---|---|---|---:|
| persistence | mxm4cx1u-forge-56bdd1 | mxm4ha4t-fabric-6844e1 | 28 / 28 |
| integration | mxm47lsr-forge-6d215e | mxm4ahm1-fabric-e0eb42 | 4 / 4 |
| audio | mxm4kzzj-forge-d90943 | mxm4ofwf-fabric-2226c8 | 13 / 13 |
| dimension | mxm4re28-forge-94281d | mxm4uiy6-fabric-53e628 | 0 / 3 |

Forge dimension（検証 ID mxm4rdmr）は最初の PlayerOne の接続で Timed out。サーバー側はログイン完了前に切断を記録した。強制終了・残存プロセスはなく、原因は特定していない。同じ接続順 ab での再試行はしていない。初回候補の Windows 成功と同じ検証候補の Linux 成功は、この Windows 実行の代替として計上しない。

接続順の切り分けとして PlayerTwo を先に接続する ba 順で同じ版の Windows Forge dimension を別途実行した（mxm5bw1l-forge-bb6315）。既存の上限とタイムアウトで再生同期、往復・解放、失効後のキャッシュ済み次元同期・再接続拒否の3件に成功した。

### 配布 JAR の通信互換

Windows の旧版は `c02b679401a1e395ffc815d5e5ab4a88dc51f7ff`、新版は `12a10ff`。Forge（mxm4xm59-forge）と Fabric（mxm54apy-fabric）で、新サーバー＋新クライアント、新サーバー＋旧クライアント、旧サーバー＋新クライアント、新サーバー＋新旧混在の計8構成が成功した。各クライアントの受信ファイルの SHA-256 とストリーム読込みを確認した。旧サーバーは隔離した旧認可データ、新サーバーは version 1 のフォルダーと検証済み音源を使用した。これは既存通信の確認で、ワールドの移行や旧共有データの読込みを保証しない。

| ローダー | 新版 SHA-256 | 旧版 SHA-256 |
|---|---|---|
| Forge | `37ee2508d3e4547daacd755184940b833a568aec891797f2b4aa4923a795cd09` | `1c9f8b9086f20f30857655e853dcc1babbe2de638236fbed7163b2ec5f2b145f` |
| Fabric | `077beedebf659520caa9c407760e872aae0c1020879f17771012a1c992e2b5e1` | `c9facc206d4023bb3319707c256bcd3bac3e62283131029793d5a7bfc6fa05f9` |

## Linux 手動 CI

[初回候補の final](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/49138321640) は失敗。dimension と acoustic-sync は MCTest 準備時に Gson 2.10.1、ASM 9.9 などを解決できず、両ローダーで Minecraft 起動前に停止した。この4実行の実クライアント判定は各0件。all（各42件と配布 JAR の本体単独・Addon 同梱）、audio、integration、acoustic-probe、acoustic-bounds、acoustic-control は両ローダーで成功した。失敗ジョブの再試行は行っていない。

[検証候補の final](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/49139280897) は同じ入力（loader all、order ab）で 7/8 ジョブ成功。Node.js 24.22.3、Java 17.0.21.1。Gradle の test・build・必須 GameTest 8 件、ランナー試験、配布 JAR の本体単独と TTS Addon 同梱（各ローダー2構成）が成功した。実クライアントの件数は以下のとおり。all は clean と persistence を含む。

| スイート | Forge 成功 | Fabric 成功 |
|---|---:|---:|
| all | 42 | 42 |
| audio（JFR 4 件を含む） | 13 | 13 |
| dimension | 3 | 3 |
| integration | 4 | 4 |
| acoustic-probe | 3 | 3 |
| acoustic-control | 4 | 4 |
| acoustic-sync | 7 | 7 |
| acoustic-bounds | 未起動 | 未起動 |

[acoustic-bounds のジョブ](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/49139280897/job/151165916325) は Maven Central の HTTP 429 により ASM 9.8 等を解決できず、両ローダーで準備に失敗した。実行 ID は mxm4hl94-forge-419877 と mxm4vguv-fabric-63f613。判定は各0件で final 全体は失敗のまま。初回候補での各10件の成功は別に扱う。

[独立した acoustic-bounds](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/49143670434) は同じ `12a10ff` に対し、8 ジョブ同時の依存解決を避けて単独で実行した。Forge（mxm5ctrl-forge-07efca）と Fabric（mxm5oqsh-fabric-420cf5）で各10件成功。final の各76件と合わせて各86件、両ローダー計172件の判定が成功した。単一の final 実行で全ジョブが成功した記録はない。

### JFR

検証候補の Linux では両ローダーで audio のコールド転送が 169,032 B と 19,006 B、キャッシュ破損後の対象クライアントへの再送が 84,516 B。キャッシュヒット・途中参加の転送読込みは各 0 B。各再生開始はヘッダー 4 B を読み込んだ。acoustic-sync ではコールド転送が 190,508 B、キャッシュ済み途中参加・次元同期はいずれも 0 B。転送 worker、開始時のヘッダー、その他のヘッダーを分けて照合した。これらはファイル読込み量の結果であり、レイテンシや最大同時接続数の保証ではない。

## 運用上の制限

未検証の既存音源と非対応フォルダーを自動補完・削除しない。旧認可形式のままでは利用できない。管理状態と Library は同じ世代でバックアップする。再帰削除は無効で、空の末端だけを退避できる。退避先、不要になった世代、参照不明の静的キャッシュは自動回収されない。再合成を繰り返すと古い世代のファイルサイズの合計に応じて使用量が増え、項目を削除しても同量の空きが戻る保証はない。空き容量を監視し、参照の完全性が確認できないファイルを一括削除しない。

静的 Library の検査を通っても Dynamic Speech と未ロードのワールドオブジェクトの撤去確認が終わるまで Tombstone を拒否する。G 以降と組織管理 WebUI は対象外。
