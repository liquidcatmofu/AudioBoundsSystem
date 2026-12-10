# Phase 5A 音声観測 PoC

起点は PR #2 のマージコミット `0387beb20c46fec6b152a5efa38e24c9de172e9d`。ブランチは `codex/phase-5-audio-e2e`。Minecraft 1.20.1、Forge 47.4.10、Fabric Loader 0.19.3、MCTest 1.20.1.1 を使用する。

## 変更前の Windows 基準検証

Node 24.22.3、Temurin 17.0.21、MCTest ビルド用 Temurin 21.0.13。検証記録は `.e2e/verification/`、実クライアント実行記録は `.e2e/runs/` に保存した。

| 検証 | 結果 | 証跡 |
| --- | --- | --- |
| `node e2e/verify.mjs test` | 成功。Gradle は up-to-date、既存の JUnit XML は 276 件・失敗 0 | `mxhqz2l5` |
| `node e2e/verify.mjs gameTest --loader forge` | 6 件完了、6 件成功 | `mxhqznq5` |
| `node --test e2e/tests/*.test.mjs` | 47 件成功 | `.e2e/phase5a-work/baseline-runner-tests.log` |
| `node e2e/verify.mjs e2eTest --loader all --suite all` | Forge・Fabric の Clean/Persistence 成功、各 36 アサーショングループ | `mxhr3f84`、Forge `mxhr3fce-forge-bdcab4`、Fabric `mxhray0s-fabric-018c66` |

初回の制限環境では Windows CIM とループバックアクセスが阻まれた。権限付き実行の初回 E2E は中断試行が残したロックで停止し、所有 PID の終了を確認してロックを退避した。次の試行で JDK 21 の未指定を検出し、環境変数で既存インストールを指定した。Phase 4 の Forge・Fabric の間欠接続タイムアウトは既知事項として引き継ぐ。[Phase 4 検証記録](e2e-phase4-verification.md)

## 観測方式

既存の RuntimeProbe に要求時のみ実行する音声スナップショットを追加する。MCTest のサーバースレッドで Overworld の固定座標 `(0, -60, 0)` にあるスピーカーと転送数を読む。クライアントのレンダースレッドでは ABS・字幕・Minecraft SoundEngine の状態を読む。OpenAL ソースの状態、秒オフセット、ストリーミングチャンネルの使用数は、Minecraft の `ChannelAccess.executeOnChannels` に委譲して音声用 Executor 内で読む。チャンネルがその間に解放された場合、OpenAL の状態は欠測として返る。チャンネル割当の消失は次のレンダースレッドの観測で確認する。秒オフセットはストリーミング用バッファ内で進み、音源全体のシーク位置は ABS が記録する開始オフセットで別途確認する。

シナリオは専用サーバーとクライアント 1 台を使う。サーバーワールドに配信用 fixture とメタデータを準備し、サーバーコンソールのブロック配置とレッドストーンで再生を開始・停止する。配信前にクライアントキャッシュが空であることを確認し、生成されたキャッシュの SHA-256 を照合する。成功条件は SoundEngine 初期化、OpenAL の `AL_PLAYING` とオフセット進行、停止後のチャンネル・動的音声・ダウンロード・転送・字幕の解放。音声登録、GUI 設定、出力 PCM はこのシナリオの計測範囲外。

## テスト音源

FFmpeg 9.1 の `libvorbis` で生成したモノラル 48 kHz の Ogg Vorbis。振幅はフルスケールの 0.125（ピーク）。`FREQ` と `SECONDS` を下表の値に置き換える。通常の実行ではリポジトリ内の生成済みファイルを使う。コンテナのページシリアルやエンコーダーの差でバイト列が変わり得るため、再生成後は実ファイルの SHA-256 を記録する。

```sh
ffmpeg -f lavfi -i "aevalsrc=0.125*sin(2*PI*FREQ*t):s=48000:d=SECONDS" -c:a libvorbis -q:a 4 -map_metadata -1 OUTPUT.ogg
ffprobe -v error -show_entries format=duration -of csv=p=0 OUTPUT.ogg
```

| ファイル | Hz | 実測秒 | バイト | SHA-256 |
| --- | ---: | ---: | ---: | --- |
| `short.ogg` | 440 | 3 | 9,288 | `5f77d4075b964f9e094f06b94471bcce3a5a97d62fcdbadacaa1a02f11d79a35` |
| `long.ogg` | 440 | 45 | 85,174 | `43c05f765ef224d534af09de20e9a20d4df33067966ec18a758214d957a974f9` |
| `alternate.ogg` | 660 | 3 | 9,615 | `00c4879e799257cf4e4937b8f6b6980f802a1d4d7ed8ce40208ca60c1ac33880` |
| `silence.ogg` | 0 | 3 | 3,991 | `14daa5e5ce6827718968bc8d71934cd42df5b4a664266bd8ed30155c435a43b2` |
| `invalid.ogg` | — | — | 17 | `fc6465701fdd33b802bda7735b592f96b5bac8022f4b1c5fce5d70fb04e71a65` |

`invalid.ogg` は改行なしの UTF-8 文字列 `not an Ogg stream`。現行の最大チャンクは 30 KiB なので `long.ogg` は 3 チャンクになる。中断競合を決定的に作るための転送途中の同期点は別途検討する。

## 実クライアント PoC の結果

Windows は `node e2e/verify.mjs e2eTest --loader forge --suite audio-probe` と、同じ入口の `--loader fabric` を実行した。Forge の `mxhrj6nq` / `mxhrj6um-forge-f06108` では、クライアントログに OpenAL 初期化と SoundEngine 起動を記録した。ゲームへの接続時にタイムアウトし、音源再生の各判定は未実行。子プロセスは正常終了し、強制終了と残存はゼロ。接続待ちのスレッドダンプを採取した。Phase 4 の接続タイムアウトと同じ症状で、原因は未確定。

**Windows / Fabric**（`mxhrm6ip` / `mxhrm6qw-fabric-bf25ec`）は 3 判定すべて成功。45 秒の音源を配信し、空だったクライアントキャッシュに作成されたファイルが配信用 SHA-256 と一致した。ABS の開始オフセットは 0.130 秒。OpenAL は `AL_PLAYING` でバッファ内オフセットが 0.203 秒から 0.263 秒に進行した。サーバーは再生中・残り 889 tick、クライアントは正しい日本語字幕・残り 894 tick を観測した。停止後のスナップショットでは、クライアントのチャンネル割当・ストリーミングチャンネル使用数・動的リソース・ダウンロード・字幕と、サーバーのアクティブ転送・残存トークンはすべてゼロだった。

Windows / Fabric のラン全体は 73.9 秒、サーバー準備完了は開始から 48.8 秒、クライアント準備完了は 68.0 秒、シナリオは 3.36 秒。ランナーを含む同時サンプリング RSS ピークは 3.36 GiB、サーバーとクライアントの CPU 時間はそれぞれ 101.5 秒と 78.5 秒。クライアントのキャッシュ容量は 85,174 バイト。全管理対象プロセスが終了コード 0 で正常終了し、強制終了・残存・サーバーの未知スレッドはゼロ。トークンの個別ライフサイクル、短い転送区間の独立した RSS ピーク、反復時の状態残存は未計測。音声試行時点の作業ツリーは各 `result.json` の `inputs` に記録した。

Java 17 で RuntimeProbe のコンパイルを確認し、変更後のランナー内部テストも 47 件すべて成功した。既存の配布用 ABS Forge/Fabric JAR のエントリ一覧には RuntimeProbe・MCTest・Phase 5A の fixture が含まれていないことを確認した。PoC は `e2e/` に配置し、製品のソースセットや依存関係は変更していない。

Linux は Arch WSL、WSLg の X11、Node 24.24.0、Java 17.0.19、MCTest ビルド用 Java 21.0.11 で `ALSOFT_DRIVERS=null` を設定した。初回の準備試行 `mxhrp64r` は Gradle がネットワーク依存の取得待ちだったため中断し、準備プロセスの終了コード 143 を記録した。オフラインでの準備試行 `mxhs7i17` は LWJGL 3.3.1 の Linux ネイティブ JAR 7 件がキャッシュに存在せず失敗した。いずれも Minecraft 起動前のため音声判定は未実行。証跡は `.e2e/phase5a-linux-evidence/` に保存した。

**Linux / Fabric / OpenAL Null**（`mxhs9sq1` / `mxhs9suv-fabric-330b3f`）は既存 Gradle キャッシュの再利用と通常の依存取得で準備を完了し、Windows と同じ `node e2e/verify.mjs e2eTest --loader fabric --suite audio-probe` の 3 判定すべてに成功した。デバイス名は `No Output`。配信データの SHA-256 が一致し、`AL_PLAYING` のバッファ内オフセットが 0.204 秒から 0.264 秒へ進んだ。ABS の開始オフセットは 0.117 秒。停止後にストリーミングチャンネルを含む全検査対象の一時状態がクリアされた。

Linux のラン全体は 529.1 秒（Gradle 準備 475 秒）、サーバー準備完了は開始から 500.8 秒、クライアント準備完了は 523.9 秒、シナリオは 3.75 秒。同時サンプリング RSS ピークは 3.99 GiB、サーバーとクライアント JVM の CPU 時間はそれぞれ 67.4 秒と 67.7 秒。強制終了・残存・サーバーの未知スレッドはゼロ。音声 PoC の GitHub Actions 実行と Forge の音声再生確認は未達。PCM の収録と測定は Phase 6 へ引き継ぐ。

## 承認後の計画

1. 5B で実際の登録経路、2 クライアント配信とハッシュ、キャッシュ再利用を検証する。要求時のスナップショットだけでは瞬間的なトークン消費や転送開始を見落とし得るため、先に既存ログと決定的な単体・統合テストで補える範囲を確認する。
2. 5C で通常 GUI、Controller、停止・自然終了、字幕、途中参加の検証を追加する。途中参加時はサーバーの再生経過とクライアントの開始オフセットを比較し、tick と観測間隔に基づいて許容範囲を決める。
3. 5D で移動先のスピーカーが継続再生中であることを対照クライアントで確かめ、移動側の未同期を再現する。コード上では `SpeakerPlaybackTracker.syncPlayer` の登録が参加イベントに限られ、クライアントの一括清掃は退出イベントにある。これは現時点の調査仮説。再現結果と、移動先のチャンク準備・古い転送完了・同一座標の分離を考慮した修正案を提示し、製品コード変更前に承認を得る。
4. 5E で実 WebUI と固定応答 TTS を検証する。5F で両ローダー、Windows・Linux、手動 CI、配布 JAR と資源計測を確認する。Phase 6 に PCM、減衰、定位の測定を引き継ぐ。
