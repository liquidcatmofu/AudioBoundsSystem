# Phase 5E〜5F 検証記録

Phase 5E の統合試験は Minecraft 1.20.1 の実クライアントから `/abs ui` を実行する。Phase 5B〜5C の音声登録と同じ HTTP ヘルパーを用いる。ループバックの待ち受け、未認証の UI と API の拒否、不正な認証 URL と CSRF ヘッダー欠落の拒否、Cookie 更新、切断時の待ち受け終了、再接続後の旧 Cookie 拒否を確認する。サーバー側セッションの時間切れは時計を制御する `WebSessionStoreTest` で検証する。

VOICEVOX 互換の固定応答サーバーはループバックで 6 秒のモノラル WAV を生成する。WebUI の登録 API から実 Provider アダプターを呼び出し、HTTP 503 と応答保留による読み取りタイムアウトがそれぞれ WebUI の 502、504 になり、続く正常要求が 201 になることを確認する。同一フォルダーでの再登録と別フォルダーでの登録を含め、計 3 回のクエリと 1 回の音声生成を観測した。通常のスピーカー GUI から選び、サーバーとクライアントの Ogg のハッシュ、字幕、SoundEngine のアクティブ状態、OpenAL バッファ内オフセットの進行、停止時のリソース解放を確認する。認証 URL と Cookie はテスト内の HTTP 要求と一時ファイルで使用し、一時ファイルは成果物の収集対象外とする。

Phase 5F では Overworld と Nether の同一座標に 45 秒の異なる Ogg を置く。クライアントが移動前は Overworld 分だけを保持し、到着後は Nether 分のハッシュも一致することを確認する。往復時は各次元で再生セッションと字幕を照合し、離脱後は音声・字幕・転送・動的リソースの解放を確認する。古い準備通知と期限超過、転送完了と遷移の順序、切断時の転送容量解放は `SpeakerPlaybackReadinessTest`、`PlaybackSequenceTest`、`AudioTransferServiceLifecycleTest`、`ActiveAudioTransfersTest` で補完する。実機でチャンク転送の途中に次元移動を強制する試験と、準備通知を故意に遅延させて期限を超過させる試験は実施していない。

|実行対象|コマンド（Node.js 24）|
|---|---|
|通常の音声登録・GUI・再生・キャッシュ・Controller| `node e2e/verify.mjs e2eTest --loader <forge\|fabric> --suite audio` |
|次元遷移と異なる音源| `node e2e/verify.mjs e2eTest --loader <forge\|fabric> --suite dimension` |
|WebUI・TTS| `node e2e/verify.mjs e2eTest --loader <forge\|fabric> --suite integration` |
|認可・配布 JAR・単体・GameTest| `node e2e/verify.mjs verifyAll --loader all --suite all` |
|旧版との配布 JAR 互換性| `node e2e/verify.mjs smokeTest --loader <forge\|fabric> --legacy-manifest <path>` |

本体の起動は Java 17、MCTest サーバーツールのビルドは Java 21。Forge は 47.4.10、Fabric Loader は 0.19.3。Linux CI の OpenAL は Null バックエンドを使用する。PCM の収録、波形、音量、減衰量の測定は Phase 6 の対象。

ディメンション同期の修正前再現、原因、後方互換性と旧版の詳細は [Phase 5D の記録](e2e-phase5d-verification.md) に記載した。元の固定音源は [Phase 5A の音源仕様](e2e-phase5-verification.md) を参照。追加の `alternate-long.ogg` は FFmpeg の `aevalsrc=0.125*sin(2*PI*660*t):s=48000:d=45` を `libvorbis -q:a 4` でエンコードした。

## 初回の回帰結果

コミット `89ee7be` の Windows 実機では Forge・Fabric 双方の WebUI・TTS と、異なるハッシュを使った次元往復に成功した。Windows の Forge 音声では、最初の配信、複数音源、自然終了、キャッシュ再利用、破損キャッシュ回復を確認した後、PlayerTwo の再接続時に既存音声への途中参加がタイムアウトした。Linux の同じ試験も途中参加で停止した。[初回の Linux CI](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/48716021509)

初回の Linux CI は単体 281 件、ランナー試験 47 件、GameTest 6 件、両ローダーの既存認可、配布 JAR の本体のみ・TTS 併用、Fabric 音声、両ローダーの次元遷移に成功した。TTS のアサーションは両ローダーで成功し、サーバーを停止した後の監査が JDK の HTTP キープアライブとプロセス回収デーモンを検出した。終了監査は、実行スタックと作成元が一致するアイドル状態の JDK 管理スレッドを識別するようにした。診断テキスト・JSON に対する認証 URL、Cookie、Bearer トークンの照合結果は 0 件で、収集済み成果物に `.private` ファイルはなかった。

コミット `27a2ccd` では、Forge のログイン時にクライアントプレイヤーが確立する前でも既存形式の再生通知をゲームスレッドへ届ける受信経路を復元した。同コミットの最初の Windows Forge 実行では、Minecraft の接続を開始する前にサーバー制御 RPC の接続に失敗した。接続タイムアウトと期限は据え置いた。

|初回の成功ケース|実行 ID|経過秒|最大 RSS (GiB)|累積 CPU 秒|
|---|---|---:|---:|---:|
|Windows Forge・次元|`mxiif2xf-forge-a19737`|123.0|5.87|450.3|
|Windows Fabric・次元|`mxiikhp5-fabric-928079`|92.2|5.20|383.2|
|Windows Forge・WebUI/TTS|`mxiihqpq-forge-222907`|127.1|3.85|282.3|
|Windows Fabric・WebUI/TTS|`mxii6aej-fabric-bb988c`|122.9|3.29|168.8|
|Linux Fabric・音声|`mxijcf30-fabric-441775`|114.7|5.58|322.0|
|Linux Forge・次元|`mxij7gky-forge-4c2960`|123.1|6.03|393.1|
|Linux Fabric・次元|`mxijevw0-fabric-8a4e3e`|87.8|5.63|259.2|

最大 RSS はランナーと管理対象プロセスのサンプル合計、CPU は管理対象プロセスの累積サンプル。初回 Linux CI は Node.js 24.22.3、Windows は 24.11.1 または 24.22.3 を使用した。

## 修正後の Linux 回帰

コミット `27a2ccd` の Linux CI は成功した。Gradle の単体・ビルド・GameTest、ランナー試験、配布 JAR の本体のみ・TTS 併用、認可の clean/persistence、以下の実クライアント試験が通過した。Forge ではログイン直後の途中再生、Controller 再生中の途中参加、JFR による再転送有無まで確認した。両ローダーの WebUI/TTS は終了監査も通過した。診断テキストと JSON の認証情報照合は 0 件で、`.private` ファイルは含まれなかった。[修正後の Linux CI と診断成果物](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/48742378867)

|ローダー・試験|実行 ID|経過秒|最大 RSS (GiB)|累積 CPU 秒|
|---|---|---:|---:|---:|
|Forge・音声|`mxiq07rl-forge-ff1718`|138.8|6.29|424.2|
|Forge・次元|`mxiq372k-forge-af4441`|109.6|6.24|350.1|
|Forge・WebUI/TTS|`mxiq5jvp-forge-01501c`|100.5|4.03|214.1|
|Fabric・音声|`mxiq7pm5-fabric-3c7e51`|108.8|5.79|300.2|
|Fabric・次元|`mxiqa1tz-fabric-aac07e`|80.1|5.55|236.7|
|Fabric・WebUI/TTS|`mxiqbrut-fabric-63cbf9`|85.0|3.63|149.4|

## 旧版との接続

Phase 5D では旧版 `c02b679` と現行版の 4 構成が Forge・Fabric とも通過した。修正後の Windows Forge 再確認 `mxipqvw5-forge` では、新＋新、新サーバー＋旧クライアント、混在が通過した。旧サーバー＋新クライアントは既知の Minecraft 接続タイムアウトに達し、再生判定まで進まなかった。そのケースの結果と正常なプロセス終了を保存した。旧版に対する次元同期は今回の互換性合格条件に含めていない。[Phase 5D の互換性マトリクス](e2e-phase5d-verification.md)

修正後の Windows Fabric 再確認 `mxiqeyi2-fabric` は、新＋新、新サーバー＋旧クライアント、旧サーバー＋新クライアント、混在の全 4 構成が成功した。

## 準備通知の期限切れ

修正前の決定的テストで、サーバーの期限翌 tick に旧 READY は拒否される一方、新規再生も待機のままになることを再現した（`RENEW` を期待し `WAIT`）。修正後は、期限後に現在の接続と対象次元で配信条件を満たす再生開始が起きたときだけ、新しい世代に切り替える。新世代の待機中は同時に複数の音源が始まっても新しい挑戦や転送トークンは発行せず、最初の有効な READY で、その時点で有効な音源を現在の再生位置から同期する。

サーバーの 200 tick とクライアントの 10 秒は別々に計測される。クライアントが古い待機を先に終了しても、新しい世代の通知を受け取れる。古い READY が先に届いた場合はサーバーの期限、世代、接続と次元で判定し、期限超過や不一致を拒否する。新世代が正しく確定した後は、重複 READY および古い開始・停止を拒否する。復帰に使用するパケットと形式は既存のものを使う。

再現と復帰は `SpeakerPlaybackReadinessTest` で時計を進めて検証した。実クライアントでは通常の移動と再生経路を確認し、期限を意図的に超過させる経路と転送中断との競合は単体テストで補完した。

修正コミット `d7e1f31` の対象テストは 6 件成功した。Windows の次元試験は Forge `mxirwaoo-forge-ba2e74` と Fabric `mxiryf6w-fabric-f4efe5` が成功した。Linux では両ローダーの次元と WebUI/TTS、既存認可、配布 JAR、Gradle、ランナー試験が通過した。両ローダーの音声操作は成功し、JFR の読み取り時刻をランナーの操作区間に照合する再転送の判定が失敗した。破損キャッシュ回復の区間に対応する読み取りバイト数が直前のキャッシュ再利用区間に計上された。Forge の記録では区間開始より 299 ms、Fabric では 146 ms 前に記録されていた。Fabric では初回転送の一部も冷キャッシュ区間より前に記録された。Linux の集計失敗を成果物に残した。[修正後の回帰と診断成果物](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/48752536145)

集計失敗に使われた長尺音源の生の読み取り総量は両ローダーとも 253,548 バイトで、期待した 3 転送分と一致した。タイムスタンプのずれを仮定した事後照合では全区間が期待値と一致する範囲があり、CI の判定は失敗のまま記録した。

Windows の Fabric 音声試験 `mxit7irk-fabric-0c66c3` は JFR の判定を含む全 13 件が通過した。Forge 音声試験 `mxit44j1-forge-b0d5df` は、既知の接続タイムアウトで音声判定に達しなかった。

## JFR の区間計測

以前の集計は、Node.js の `Date.now()` で記録した操作区間と、別プロセスのサーバー JVM が JFR から変換した `FileRead.getStartTime()` を比較していた。失敗時は両者の時刻をそのまま照合すると、読み取りの一部が実際の操作より前の区間に入った。

コミット `1ea908f` では、既存 RuntimeProbe を通じてサーバーのゲームスレッド上で `abs.e2e.AudioTransferBoundary` を記録する。開始イベントの記録を確認してから操作し、クライアントの停止・解放とサーバーの再生・転送・トークン解放を確認してから終了イベントを記録する。対象の `AudioTransferService.readAudio` による `jdk.FileRead` を同じ JFR 記録の開始・終了イベントで区切り、区間 ID と音源ファイルごとに読み取ったバイト数を比較する。境界の欠落・重複・順序違反や、区間外・境界をまたぐ・想定外のファイルの読み取りは失敗になる。単体テストは同じ総量を別区間に配分したときの誤りも検出する。

Windows の Forge `mxitn0j9-forge-4903ec` と Fabric `mxitpu5s-fabric-ce60d5` は音声 E2E 全 13 件が成功し、管理対象プロセスをすべて解放した。両ローダーで初回は長尺 169,032 バイトと短尺 19,006 バイト、キャッシュ再利用は 0 バイト、片側の破損回復は 84,516 バイト、途中参加は 0 バイトを確認した。

Linux の最終 `verifyAll` は単体 283 件、GameTest 6 件、ランナー試験 50 件、ビルド、両ローダーの配布 JAR（本体のみ・TTS 併用）と既存認可がすべて成功した。追加の音声 E2E は Forge `mxiu5c7u-forge-b41295` と Fabric `mxiud1t9-fabric-28175e` が各 13 件成功し、区間別の転送量は上記 Windows の実測値と一致した。追加の次元移動と WebUI/TTS も両ローダーで成功し、管理対象プロセスの残存は 0 件だった。過去の Windows Forge の接続タイムアウト、および実機で強制していない転送中断と次元移動の競合は上記の記録に残す。[最終 Linux CI と成果物](https://github.com/liquidcatmofu/AudioBoundsSystem/actions/runs/48760507139)
