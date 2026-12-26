# 静的 Library D3 確定仕様

[ADR-034 と S8 の資源契約](static-audio-authorization.md) に従う。通常サーバーの認証済み Library 操作に適用する。ブロック所有権移転とは別の要求・監査記録を使用する。

## 1. ルートと参照

- 新規ルートにはランダム UUID を付け、ディレクトリを新規予約する。既存 ID、親子関係、ファイル、lib: 参照は移動・改名しない。従来の新版ルート ID に作成者 UUID が残っていても所有権判定に使わない。
- 実メタデータの parentId が null かつ ownerUuid が本人のルートをすべて認める。表示上親を隠した子、他人が共有したルートは含めない。WebUI の初期選択は所有ルートの ID 昇順で先頭。登録・編集先は ID で明示する。
- 一覧要求では ABSLibrary の排他区間内で探索し、所有ルートがなければ Owner 限定で一つ作る。対応表や常駐索引はない。欠損・循環・非対応データ・反映待ち・読取り失敗で不在を断定できない場合は作成しない。判定可能な他のフォルダーは個別に扱う。
- 移転先に別のルートがあっても統合しない。旧 Owner は残る所有ルートまたは新規ルートを使う。子は旧 Owner のまま独立する。

## 2. 認証と要求

通常のセッション本人確認、オンライン確認、変更時の CSRF 検証、既存 Web RPC を通す。サーバーが要求 UUID、実行者、OP、時刻、現在の所属と署名者を決定する。要求の変更先、起案者、現 Owner、対象 ID、期待 revision、絶対期限は起案後に変えない。

| 操作 | 判定 |
| --- | --- |
| TRANSFER | CONFIGURE で起案。現・新 Owner が順不同で明示署名する。起案だけでは署名にならない。Owner とその表示名だけを変更し、Organization、権限、子は維持する |
| LINK | 共有先は Owner が所属する ACTIVE 組織。起案・承認・確定時に再確認する。組織管理者の承認は不要 |
| UNLINK | 旧組織への所属は不要。組織変更・解除は Organization の 3 ビットだけを消し、Others を保持する。同一先は拒否。脱退だけでは解除しない |
| RECOVERY | 現在の OP が理由と対象版を指定して直接決定する独立操作。通常の双方署名を作らない |

組織操作は Owner 本人の明示起案を同意とし、他者起案では Owner の署名が必要。通常確定は起案者が行う。署名時も起案者自身の最新 CONFIGURE を調べる。オフラインの起案者に OP 特権を認めない。移転先のオンライン表示名が得られない場合は UUID を表示名にする。時刻が期限に達した時点から新たな承認・確定を拒否する。

### 操作経路

基準パスは `/api/library/{folderId}`。既存の GET permissions で CONFIGURE のみの利用者も revision を得られる。WebUI で指定したフォルダー ID と起案後の要求 ID を当事者に伝えて照会する。自動通知は行わない。

| メソッドと相対パス | 入力と応答 |
| --- | --- |
| POST changes | kind、target、revision、minutes。target は移転先 UUID、組織 ID、解除なら `-`。期間は正の整数分で UI 初期値 60。RECOVERY は minutes の代わりに reason を指定する |
| GET changes/{requestId} | 起案者、現・新 Owner、OP が状態と変更内容を照会できる |
| POST changes/{requestId}/approve | 空の JSON オブジェクト。本人の署名を最新要求に一度だけ追加する |
| POST changes/{requestId}/commit | 空の JSON オブジェクト。確定済みの再送は結果だけ返す |

応答は要求 ID、対象 ID、期待版、種別、起案者、変更前後の主体、期限、状態、各署名の有無に限定する。親、フォルダー名、項目、音声、原稿、OP 理由、保存用の変更前後の全値は返さない。OPEN、EXPIRED、PENDING、COMPLETE を区別し、確定後に反映が残れば 202 を返す。管理保存結果が不明な場合は 503、UNKNOWN と要求 ID を返し、管理者の確認後に照会する。

## 3. ManagementState v2 とバックアップ

共通実装の管理スナップショットに libraryChanges を追加する。authorization-api/core に Library 型を追加しない。既存の組織・所属・Grant・Catalog・辞書・ブロック移転と論理監査を保存する。ブロックの WorldObjectId、移転要求、OwnershipTransferReconciler は流用しない。フォルダーは引き続き schemaVersion 1。旧静的認可形式は対象外。

1. サーバー起動時に v1 を検証し、Library 記録を空と解釈する。更新処理を受け付ける前にワールドの abs_pre_v2/UUID/ に存在する abs_speech、abs_library、abs_library_retired、abs_cache をコピーする。完了時だけ COMPLETE を作る。リンクやコピー失敗時に更新を続けない。バックアップの空き容量を事前に確保する。
2. 元の管理ファイルを previous に残し、管理 revision・時刻・監査を変えず版を 2 にして原子的に置換する。以降の管理操作も Library 記録を保持する。v2 からの通常起動では再バックアップしない。
3. 管理状態の欠損時に previous、初期化マーカー management-state.initialized、バックアップの痕跡があれば起動を拒否する。履歴の痕跡が一切ない新規ストアだけを空として開く。全ファイルと痕跡を同時に失った場合は新規ストアと区別できない。未知版、重複キー、構造破損、要求と署名監査の矛盾は拒否する。起動に失敗した場合は管理状態を初期化し直さず、Library を停止する。
4. 旧版へ戻す場合はサーバーを停止し、現状を別途保全する。COMPLETE のある同一世代の管理状態、Library、退避領域、キャッシュを組で戻す。世代に存在しなかったディレクトリを別世代から混ぜない。ワールド全体を戻す場合は別途取得した同世代のワールドバックアップを使う。previous は直前の管理世代にすぎず、単独での巻戻しを行わない。

## 4. コミット、監査、再起動

ManagementState.class → ABSLibrary.class の順で直列化する。既存の認可サービスから組織 snapshot を取得する。管理スナップショットには要求と監査を同時に記録する。署名は最新要求の既署名者を照合し、状態遷移ごとに管理 revision が進む。起案・署名だけではフォルダー revision は変わらない。

1. 起案者の現在の権限、要求、当事者、署名、期限、対象・祖先、変更前の全値と組織条件を再確認する。
2. **管理状態へ PENDING と決定監査を同時保存した時点がコミット点。** 変更前と次版の完全な値を保持する。決定後の脱退や期限切れは再反映を妨げない。古い View を無効化し、当該対象の読取り、更新、子作成、所有ルートの補充を止める。
3. フォルダーが変更前と完全一致すれば次版を原子的に保存する。保存後に再読する。変更後と一致していれば再書込みしない。
4. COMPLETE と反映監査を管理状態へ同時保存してから利用を再開する。承認者・起案者の監査は本人、機械的な反映は SYSTEM（abs / library）として区別する。以前の ANONYMOUS 監査はそのまま保持する。
5. 起動時は Web RPC 等の開始前に PENDING を照合する。決定前は再認可、決定済みは上記 3〜4 の不足分だけを実行する。完了済みは再適用しない。

監査は library.propose、library.approve、library.decide、library.recover、library.applied を区別し、要求 ID、対象 ID、種別、実行者、変更前後の主体、発生時刻、期限、期待版と次版、復旧理由を必要に応じて記録する。既存の論理追記方式に合わせ、期限切れ・完了済み要求も監査と一緒に保持する。期限は利用時に評価する。自動削除・常駐監視はなく、履歴とともにスナップショット容量・照合コストが増える。

| 障害 | 処理 |
| --- | --- |
| 管理保存前に失敗 | フォルダーを更新しない。保存済みの要求を再認可する |
| 管理置換の結果不明 | 実ファイルを新旧の全バイトと照合する。どちらとも一致しないか再読できなければ管理状態を停止し、Library 全体も停止する |
| 決定後の反映または完了記録失敗 | PENDING を保持し、再起動時に照合する。反映済みなら完了記録だけを保存する |
| 変更前後のどちらにも一致しない、未知形式、欠損 | 対象を停止し、要求 ID と対象 ID で診断する。自動上書き・自動削除・巻戻しをしない |
| 完了後のフォルダー単独巻戻し | 最新の完了版より古い値、同版の不一致、確定した Owner・組織・親との矛盾を拒否する |

D3 の管理保存、D3 記録を含む以降の管理保存、v1 更新、フォルダー反映は原子的置換を必須とする。未対応なら通常置換へ移らない。他用途の AtomicFiles 契約は維持する。対象は単一サーバーのプロセス停止後の復旧。ファイルの force と原子的置換だけでは電源断時のディレクトリ永続性、媒体破損や外部編集からの復元は保証しない。

検証範囲は [試験記録](testing.md) に記載する。

## 2026-12-23 optional-detail addendum

D3 folder records and `ManagementState` v2 remain unchanged. Standard ABS mode uses `StandardLibraryPolicy` and keeps READ/viewing usable for authenticated players while applying `[editing] allow_edit_others` to WRITE/CONFIGURE-style editing; folder ACL management and change/transfer endpoints require the optional `abs_permissions` addon. Existing `ownerUuid`, `organizationId`, `permissionBits` and history are not migrated or rewritten. See [authorization-addon.md](authorization-addon.md).
