# 静的 Audio Library の資源ベース認可

Milestone 2.5 の ADR-034 と S1〜S10 に基づく現行仕様。通常サーバーで WebUI・ゲーム内一覧・保存・再生を利用できる。[ルート管理・変更要求・保存と復旧](static-library-d3-design.md) と [受入試験記録](static-library-acceptance.md) を参照。

## 1. 確定した契約

対象は静的 Library のフォルダー、アップロード音源、登録済み静的 TTS、Sequence。資源には必須の Owner と任意の Organization があり、両者は独立する。Owner が所属する組織を自動設定しない。Others は判定区分であり、Public という所有者は設けない。

| 権限 | 許可する操作 |
|---|---|
| READ | 閲覧、試聴、再生への利用 |
| WRITE | 登録、内容編集、再合成 |
| CONFIGURE | 削除、共有、権限変更、所有権管理 |

認証済み主体について次の表を上から評価し、**最初に一致した行だけ**を使う。Organization と Others だけが設定可能で、各行の3権限は独立する。ロール、ロールの和集合、上位権限からの暗黙の付与はない。

| 順 | 条件 | 基本権限 |
|---|---|---|
| 1 | サーバーが OP と確認 | 常に全権限 |
| 2 | 資源の Owner 本人 | 常に全権限 |
| 3 | 資源に Organization があり、主体がその組織に該当 | Organization の3ビット |
| 4 | 上記以外 | Others の3ビット |

組織員の READ が無効なら、Others の READ が有効でも閲覧できない。Owner は組織を脱退しても全権限を持つ。Organization 未指定なら非 OP・非 Owner は Others になる。複数操作を伴う要求は、選択した区分で必要な操作をすべて満たすこと。権限があっても双方承認、対象の同一性、期限、整合性などの手続きは省略できない。

基本権限は内部で合計6ビット。ユーザー向けの8進数表記は禁止する。画面、コマンド、ヘルプ、エラー、監査表示では区分と READ・WRITE・CONFIGURE を明示する。UNIX の実行権限に相当する項目はない。

Speaker・Controller の所有モデルと操作権、Dynamic Speech の Public／Organization、組織管理の RBAC は従来どおり。静的 CONFIGURE はブロックの WORLD_OBJECT_CONFIGURE を与えない。静的 TTS の WRITE から Dynamic Speech の SPEECH_SYNTHESIZE を導出しない。

## 2. 承認済みの詳細仕様

### S1　設定単位と継承

初版はフォルダーを設定単位とし、直下の音源・静的 TTS・Sequence はその設定を常に参照する。子フォルダーは作成時に親の Owner・Organization・権限をコピーし、以降は独立させる。登録者は作成者として記録し、WRITE だけで Owner にならない。Sequence の権限は参照音源に伝播させない。

既存フォルダー単位の管理を維持でき、親の権限変更が別の子に波及しない。代わりに親で READ を外しても子の共有は残るため、変更前にその旨と対象件数を表示する。個別例外が必要なら専用フォルダーを使う。項目別上書きや動的な親継承は、移動・祖先変更時の再評価が複雑になるため保留する。

子の作成は格納先 WRITE で許可し、設定値はサーバーがコピーする。作成要求に別の Owner や権限を指定して CONFIGURE の手続きを省略できないようにする。子だけが閲覧可能な場合は直接一覧に出し、非公開の親の名称や兄弟項目を返さない。

### S2　初期値とビット配置

新規ルートは作成者 UUID が Owner、Organization 未指定、両区分の全権限を無効とする。明示的な組織設定だけで共有を開始しない。新規の子は S1 に従う。内部配置は bit 0〜2 が Organization、bit 3〜5 が Others、各組の順は READ、WRITE、CONFIGURE。範囲外の値を切り捨てて受理しない。通信にビット値をそのまま露出しない。

### S3　旧形式の廃止

allowedPlayers、無版、未知の版は診断付きで拒否する。旧方式の判定、自動移行、並行運用、旧版へのフォールバックは行わない。非対応のフォルダーは作り直さず、音声・キャッシュを削除、上書き、公開しない。対象は静的 Library の旧認可形式に限る。

### S4　個別 ACL・Grant

個別共有は設けない。音声・組織・ワールド向け grant、組織内ロールを静的な判定に合算しない。

### S5　ブロックによる利用

設定保存時は既存のブロック操作権、設定者の READ、実行時のブロック主体の READ をそれぞれ確認する。実行主体はサーバーが現在の所有情報から次のように構成し、過去の設定者、最寄りの人、聴取者の権限は借りない。

| ブロック | 静的 READ の区分 |
|---|---|
| Personal | 所有 UUID で Owner → 所属 Organization → Others。プレイヤーの OP 特権は自動実行へ委譲しない |
| Organization | 組織を代表する実行主体。資源の Organization と同じ ID なら Organization、異なるか未指定なら Others。管理者個人として扱わない |
| Public | Others |

手動起動は既存 TRIGGER を通し、保存済み構成の実行は赤石と同じ主体を使う。Controller は Sequence と各 step、送出先 Speaker は実際に鳴らす音源を確認する。リンク許可だけで音源を利用させない。制御主体が不明なら拒否する。聴取者には Library の閲覧権を要求しない。既存の共有参照が停止する可能性は旧形式廃止の影響として扱う。

### S6　失効と再生中の扱い

開始済みの再生区間は終了まで維持し、新規起動、ループ、次の step、途中参加・再同期への新規配信では再判定する。失効後は新しい転送を開始しない。開始済み転送は当該区間に限定する。キャッシュや過去の許可は再利用の根拠にしない。既配信データを回収できず、即時停止にはセッション追跡と配信契約の検討が必要なため、この境界を採用する。

脱退後は Others に該当し、以前より権限が増える設定もあり得る。Organization より Others が広い場合は設定時に警告し、自動補正しない。設定者の脱退だけでは組織ブロックの主体は変わらない。

### S7　Archive・Tombstone

Archive では関連付けと所属を保持し、該当組織区分の利用を既存 READ までに制限する。WRITE・CONFIGURE を Others で再試行しない。新規関連付けは禁止し、Owner・OP の全権限と復旧手続きは維持する。Others の独立した設定は変えない。組織ブロックの既存の実行制約も維持する。

Tombstone 前に静的関連付けと保留中の変更を解消する。確認不能なら完了させない。管理状態の確定前に下記 M の検査を行う。欠損・Tombstoned ID を未指定として Others に落とさない。関連が壊れた場合は通常利用を保留し、Owner・OP が監査付きで修復する。ID と履歴は保持する。

### S8　Owner 移転と Organization 変更

CONFIGURE で起案できる。対象 ID、現 Owner と新 Owner、revision、期限を固定し、双方の明示承認を一度ずつ確認する。第三者や OP の起案は承認を代替しない。OP 復旧は通常移転と分離し監査する。移転は Organization を変更しない。

Organization は共有先であり、所有者ではない。Owner は自身が所属する ACTIVE な組織を選択でき、解除もできる。組織側の受入承認は不要。非 Owner の CONFIGURE による変更には Owner の同意を要する。関連付け確定時にも Owner の所属と ACTIVE を確認する。変更・解除時に組織ビットをクリアし、Others は維持する。脱退で既存の関連付けや Owner 権限は変化しない。

### S9　版付きメタデータ

各フォルダーの meta.json に schemaVersion（整数 1）、id、displayName、parentId（ルートは null）、ownerUuid、ownerName、organizationId（未指定は null）、permissionBits（整数 0〜63）、revision（初期 0）を保存する。ビット値は内部専用。ID と親子関係は通常の保存で変更しない。更新は保存済み revision と一致する場合だけ次の版に進める。新規作成と更新を分け、読取失敗を新規扱いしない。新規ルート ID は独立したランダム UUID。既存 ID は維持し、実メタデータの親と Owner で所有ルートを探索する。

音声形式・ハッシュ・lib: 構造、TTSBridge v1、ブロック NBT、ゲーム通信形式を変更しない。管理状態は D3 承認に基づき v1 の内容を保ったまま v2 に更新する。

### S10　CONFIGURE の範囲

フォルダーの権限変更は直下の項目に反映し、子への一括上書きは初版では提供しない。再帰削除は全対象フォルダーで CONFIGURE を必要とし、ルート削除禁止を維持する。別フォルダーを指す Sequence の参照先は削除しない。対象件数と影響を確認後、対象集合・各 revision・権限を再検証し、追加・失権・不明な子があれば着手前に全体を拒否する。I/O 中断時の復旧が確立するまでは再帰操作を拡張しない。

CONFIGURE は自分を含む区分への WRITE や CONFIGURE の再付与も可能にする強い委任である。Others への付与や自己失権は影響を明示して再確認する。UI は子に権限が伝播しないことも明示する。CONFIGURE 単独で非公開音源の内容を返さない。

## 3. 実装境界と回帰条件

- 既存の Minecraft 本人確認、Registry、authorization-api の OrganizationDirectory.snapshot()、Membership、OrganizationId、OrganizationStatus を使う。組織と所属を一つの snapshot から読み、組織 ID と UUID の一致だけを使う。取得失敗を非所属と誤認しない。組織操作は既存 core に委ねる。
- StandardAuthorizationService.evaluate はロール和集合と grant を評価するため、静的判定の代用にはしない。common の純粋な判定処理を Web、パケット、実行処理で共有する。既存の StaticAudioAuthorizationScope は管理状態 v1 の契約として残すが、Library では使わない。SpeechPermission、既存ロール、公開 handle、他領域の判定順を変更しない。
- 書込みでは ADR-030 の考え方を再利用する。変換・合成は既存 worker で行い、公開時に本人性、所属、資源版、参照先を再確認する。Library ファイルと管理状態は別の保存境界であり、再読だけでは競合を防げない。ManagementState → ABSLibrary の順で更新し、D3 の決定と監査を同時保存する。
- 操作の対応は一覧・名称・試聴が READ、新規作成は格納先 WRITE、改名・再合成は対象 WRITE、削除・共有は対象 CONFIGURE。Sequence の登録・更新は格納先 WRITE と参照先 READ を必要とする。WRITE 単独の応答で既存内容を返さない。
- 既存試験に、全64通りの区分ビットと優先順、ロール変更の不変性、複数所属、脱退、旧形式の非破壊拒否、失権中の合成、移転の二重承認、子の削除拒否、次の step と再同期を各差分に応じて追加する。新規依存・常駐スレッド・試験基盤は不要。

## 4. 判定と保存の境界

- 認証済み UUID、サーバーが確認した OP 状態、組織・所属の同一 snapshot を判定に使う。OP と Owner を先に決定し、組織照合が必要な場合に snapshot がなければ拒否する。
- 親は保存済み状態と照合し、作成時に子へ設定をコピーする。変更時は revision を照合する。D3 の決定・反映は原子的置換を必須とする。

## 5. 一覧・登録・管理

### C　本人と資源の照合

Web はセッションとオンラインプレイヤー、ゲーム内はサーバー側のプレイヤーを起点とする。LibraryAccess は OrganizationDirectory の一つの snapshot と FolderAccess.evaluate を使う。祖先の存在・整合性を確かめるが、祖先の権限は継承しない。欠損・破損・循環のある経路を拒否し、正常な別経路の一覧取得は継続する。親が閲覧不可の子は親 ID を伏せて最上位に表示する。所有ルートは parentId と ownerUuid で判定し、ID 順に選択する。登録先は API が返すフォルダー ID で指定する。参照先が閲覧不可になった Sequence は一覧・詳細から外す。

### D1　登録と更新

WRITE のみなら作成・編集の応答は成功の通知だけとする。既存 TTS と一致しても内容、既存 ID、重複を示す別の成功ステータスは返さない。Sequence は保存する全 step の参照先 READ を再検証する。表示名だけの変更も同じ。編集時の参照は audio と tts に限る。

変換・合成・ハッシュ計算・再生時間の取得と大容量ファイルの準備を排他区間外で済ませる。公開時は ManagementState.transact と同じ ManagementState.class、次に ABSLibrary.class の順で取得する。現在の本人性・所属・権限区分・フォルダー全体と revision を照合し、再合成では元の項目も比較する。TTS の同時登録は最終重複照合から公開まで TTS 書込み同士を直列化し、一覧走査は管理状態のロック取得前に行う。新しい再生ファイルを確定してから項目メタデータを公開する。失権した要求は公開せず、一時ファイルを片付ける。

対象は同一サーバープロセスの標準管理サービスと Library の更新経路。外部ファイル編集や別プロセス、複数ファイルの電源断時の一括復旧は保証しない。未参照の再生ファイルは残り得る。静的キャッシュ GC は停止中。

### D2　管理と削除

既知 ID の GET /api/library/{id}/permissions は CONFIGURE のみで利用できる。返すのは revision、organization、others、permissions、accessClass のみ。通常一覧、フォルダー詳細、項目と試聴には引き続き READ が必要。WRITE 単独の登録と編集にこの GET は不要。現行 WebUI の一覧は READ を持つ範囲に限られ、既知 ID を直接入力する管理画面は未実装。

音源の DELETE は CONFIGURE を再確認し、項目 JSON の削除で登録解除を確定する。対象 ID に対応しない元ファイル名や非対応フォルダーは確定前に拒否する。元ファイルは排他区間外で通常ファイルだけを掃除し、削除例外は警告として記録する。掃除失敗でも登録解除の成功応答は変えず、自動再試行や静的キャッシュの削除はしない。

権限変更は PATCH /api/library/{id}/permissions で revision と organization、others の権限名配列を指定する。Others への CONFIGURE 追加は confirmOthersConfigure、操作主体の権限縮小は confirmSelfLoss の明示確認を必要とする。既存の子に設定は伝播しない。Owner と組織 ID はこの操作では変更できない。

フォルダー削除は最新 revision を要求し、対象集合と全 revision、各対象の CONFIGURE を確定時に再照合する。子の有無を確定できない場合も拒否する。ルートと非空フォルダーは削除しない。空の末端だけを同一ファイルシステム上で abs_library_retired 配下へ原子的に移す。原子的移動ができない環境では処理を中止する。退避物を自動削除しない。

複数の子は別々のディレクトリにある。一部の移動後に中断した場合の復旧手順がないため、**再帰削除は無効**。将来有効化するには、対象集合の固定、クラッシュ後の復旧、非対応データの保護を一緒に検証する必要がある。

## 6. ブロック設定・再生・組織ライフサイクル

### D3 の補足

LibraryAccess は ManagementState.class → ABSLibrary.class の順で組織 snapshot と Library 世代を一緒に取得する。管理状態の更新、権限や所有情報の変更をまたいだ View は再利用できない。機械的な反映の新規監査には SYSTEM（abs / library）を使う。過去の ANONYMOUS 記録は書き換えない。完了履歴は起動時に照合し、反映待ちと矛盾した対象を停止する。再生 tick で履歴や全フォルダーを走査せず、所有ルートや完了履歴の常駐索引を持たない。

### E　保存を許す境界

- C2S は既存の距離・ブロック操作権、Web はセッション・OP・CSRF を維持する。Web の変更はサーバースレッドで本人と OP を再確認し、対象のロード済みブロックを解決する。ブロック状態が確認できない場合は TOML だけを先に更新しない。
- BlockSettings で CONFIGURE、設定者 READ、現在の実行主体の READ を確認してから保存コールバックを実行する。Controller ではリンク変更時の既存 LINK 判定を維持する。既存リンクでも送出先の所有互換性と実音源の READ を確認する。所有情報未確定、参照先不明、非対応形式、反映待ちは拒否する。
- 本人を特定できない TOML 読込みから静的参照を新規設定しない。NBT の復元だけでは再生資格を得ない。全観測者へ配る更新タグには静的音源や Sequence の非公開表示名を入れない。表示名の取得には認証済みの Library 経路を使う。

### F　開始と再配信

BlockLibrary は S5 の主体を使う。Controller はキュー展開時に Sequence と全 step を検証する。各 step の開始時は元の Sequence ID、step 位置、参照と現在の Controller・Speaker の所有情報を確認する。送出のために Speaker の保存済み設定を置換しない。

登録・再合成では排他区間の外で同じ Ogg バイト列から SHA-256 と再生時間を求める。固有のファイル名、長さ、最終更新ミリ秒、ハッシュ、再生 tick を対応付ける playbackVerification をエントリーに保存する。ファイルの公開後にメタデータを公開する。フォルダーの schemaVersion、lib: 参照と通信形式は変えない。 新規登録・合成・再合成で転送上限（64 MiB）、ハッシュ、再生時間、世代の検証に失敗した場合は公開しない。移動後の実ファイルを再確認し、再合成の失敗で既存の登録を置き換えない。

ABS だけがメタデータと世代ファイルを書き、公開後は世代ファイルを変更しないことが信頼の前提となる。開始時は ManagementState → ABSLibrary の同じ排他区間で最新 READ、世代の一致、通常ファイル、転送上限、SHA-256 の書式、1〜2147483647 tick、先頭 4 バイトを確認してから既存の再生を切り替える。確認情報のない既存エントリーや更新時刻の変わったコピーは自動補完せず、設定・再生を拒否する。元のデータは残す。検証情報は電子署名ではなく、同じサイズ・時刻・先頭を保った破損は開始時には検出できない。転送時に worker が上限内のファイルサイズに合わせて配列を確保し、短縮・超過と実バイト列のハッシュを照合する。メモリに音声を常駐させない。キャッシュヒットでは開始時のハッシュに対応するクライアント側の音源を使う。

以降の判定は開始、次の step、ループ、再トリガー、再配信の各境界で行う。進行中の区間は元の参照、ファイル、ハッシュ、長さ、字幕と時計を維持する。

途中参加・再接続・次元遷移後の同期では、開始元 Controller の位置とオブジェクト ID、リンク、Sequence と対象音源を現在の状態で再確認する。聴取者の Library 権限は使わない。転送トークンは聴取者、位置、区間 ID、ファイルとハッシュに紐付く。既存 worker がバイト列を読みハッシュを確認した後、サーバースレッドで有効な要求、同一接続・プレイヤー・次元・区間・パス・ハッシュと最新 READ を確認し、ロック内で最初の最大 30 KiB を送信キューに渡す。この時点を転送開始とする。以降は worker で継続し、失権だけでは中断しない。破棄、切断、次元切替、サービス停止で転送管理から外れた要求は次のバッチを送らない。キャッシュヒットでも新しい再生パケットの認可を省略しない。

試聴も READ と同じ世代検証を通す。排他区間の外で実データのハッシュを照合し、応答前に READ と対象世代を再確認する。通常サーバーと試験で公開条件は共通。

### M　組織の撤去前確認

Archive は一致する Organization の既存ビットを READ だけに制限する。READ を新たに付与しない。Owner・OP と Others の規則は維持し、所属や資源を削除しない。

サーバーの ManagementState.transact で TOMBSTONED への遷移を検出した時だけ、D3 と同じ順序で両ロックを取る。反映待ちの変更前後、フォルダーの関連付け、親子の完全性、ディレクトリとメタデータを確認する。保留・不整合、探索失敗、旧形式、欠損、循環がある場合は拒否する。確認用の集合は処理中だけ保持する。未確定の起案だけでは関連付けは成立せず、D3 の確定時に ACTIVE と所属を再確認する。

静的側の検査が通っても Dynamic Speech と未ロードのワールドオブジェクトの撤去確認が未完了のため、Tombstone を保存しない。新規の撤去 API は設けない。

## Standard-mode and optional-addon operation (2026-12-23)

The ACL table above is the detailed policy supplied by the optional `abs_permissions` addon (`DetailedLibraryPolicy`). Without that addon, the server selects `StandardLibraryPolicy` from the session: authenticated players can always view/preview/use all folders, own folders remain editable, and `serverconfig/abs-authorization.toml` `[editing] allow_edit_others = true` allows collaborative editing of all folders while `false` restricts other folders to READ. Existing folder owner UUID, organization link and ACL bits remain persisted unchanged; `LibraryAccess.configure` and owner-transfer/ACL management endpoints are unavailable in standard mode (HTTP 501/feature diagnostic) and hidden by `/api/me` capabilities. Unknown metadata fields are preserved when known folder/entry fields are rewritten. No schema or ownership migration was performed. See [ABS standard editing mode and ABS Permissions](authorization-addon.md).
