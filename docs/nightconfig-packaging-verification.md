# NightConfig配布パッケージの分離

2026-12-10、Phase 4の通常Forge配布起動で `Module abs contains package com.electronwill.nightconfig.core` を検出した。Forge自身の3.6.4と、ABSが同梱していた3.6.7のpackageが衝突した。開発Loom起動の成功では発見できなかった配布固有の失敗である。

ユーザー承認に従い、Javaソース・認可仕様・loader・NightConfigのバージョンは変更せず、両loaderの配布JARを同じ方針にした。[共通のパッケージ設定](../gradle/nightconfig.gradle) はcore/toml **3.6.7だけ** をtransitive=falseで明示し、本体は `io.github.liquidcatmofu.abs.internal.nightconfig`、Addonは `io.github.liquidcatmofu.abs.tts.internal.nightconfig` へrelocateする。

TTS commonのNightConfigはcompileOnlyであり、元のAddon配布JARに専用コピーはなかった。loaderのAddon shadowBundleへcore/tomlを明示追加し、common projectの推移的な依存同梱を無効にした。ABSのTTS bridge、runtime service境界、Addonの公開TTSConfigはABS/JavaのDTO・Path・String・Map等を用い、NightConfig型を受け渡さない。CommentedFileConfigはメソッド内部、CommentedConfigを受けるserialization helperはprivateである。compileOnlyの型を他方のprivateコピーへ結び付ける必要はない。

NightConfigの[上流3.6.7ソース](https://github.com/TheElectronWill/night-config/tree/da96a7762efd9086197a436a0aec75fe278c0560)、LGPL-3.0本文、GPL-3.0本文、出自・置換ビルド手順のNOTICEを各製品JARの `META-INF/licenses/nightconfig/` に保持した。上流ライセンスのSHA-256は `da7eabb7bafdf7d3ae5e9f223aa5bdc1eece45ac569dc21b3b037520b4464768`。依存のライセンスを製品のMITで置き換えない。

## 初期検証

Windows / Java 17の通常 `test build gameTest --rerun-tasks` は74 task全実行、1分6秒で成功。既存単体276件、Forge GameTest 6件が成功した。E2E用のinit scriptは使っていない。

最終remap済みのForge/Fabric本体と両Addon、計4 JARをZIPと各classの参照文字列で検査した。各JARは固有namespaceのcore 140 class / toml 14 classを持ち、元packageのclass/参照0、Addonから本体のprivate NightConfigへの参照0。Minecraft・Architectury・Fabricのclass同梱0、ライセンス/NOTICE 3ファイルを確認した。証跡は `.e2e/phase4-nightconfig-jar-inspection.json`。

実配布client/serverの本体のみ・Addon併用、既存TOMLの読み書き、Windows/Linux/CIの結果は [Phase 4検証記録](e2e-phase4-verification.md) へ記録する。この文書の初期検査だけで実機互換性を合格扱いしない。

## 配布実機での追加確認

WindowsとUbuntu 24.04の通常loaderで、本体のみ/Addon併用の4組合せが起動・接続・設定IOを成功した。既存形式のworld authorization TOMLは非既定値public_requires_op=trueを読み、personal表記を従来と同じPERSONALへ書戻す。Addonのserver/client双方ではcache 17 MiBが適用され、既存URLの末尾slash正規化とコメント書込みを確認した。これらの配布結果と、別途見つかったLinux GameTest source directoryの問題を混同しない。総合受入はPhase 4記録の最終件数を参照する。
