---
navigation:
  parent: index.md
  title: 最初の再生まで
  position: 1
---

# 最初の再生まで

1. <CommandLink command="/abs ui">`/abs ui`</CommandLink> を実行し、チャットのリンクからWebUIを開きます。
2. 音源をアップロードするか、TTSで音声を作成します。
3. 設置前に `ABS管理端末`を右クリックして帰属を選びます。コマンドを使う場合、個人所有なら <CommandLink command="/abs ownership place personal">Personalを選択</CommandLink> します。
4. Speakerを設置し、画面で音源、音量、聞こえる範囲を保存します。
5. 必要ならControllerを設置し、Speakerとキューを設定します。
6. ControllerのPlay、または設定したレッドストーン入力で再生します。

管理端末で選んだ帰属は変更またはログアウトまで、コマンドで選んだ帰属は既定で30分間有効です。コマンドは末尾に1〜1440の分数を付けて変更でき、設定時にはサーバーの現実時刻を基準にした終了日時が表示されます。選択し直すまで同じ帰属が使われ、ABS機器を設置するたびに実際の帰属先がアクションバーへ表示されます。組織所有とPublic所有は、現在の権限がサーバーで検査されます。

保存の成功または拒否は画面内に表示されます。権限がない場合、画面を閉じても設定は変更されません。
