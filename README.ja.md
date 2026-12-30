# Quest Party Patches

Meta Quest の Disney+ で、ブラウザ版 [Teleparty](https://www.teleparty.com) を使う友達と一緒に作品を見られるようにするパッチです。
[Morphe](https://morphe.software) で使います。[English](README.md)

## できること

- 見ている作品でパーティーを始め、招待リンクをコピーする
- 招待リンクから参加する（作品は自動で開きます）
- 再生・一時停止・シーク・話の切り替えを、どちら側からでも合わせる
- 文字チャット
- 通常の画面でも、没入環境でも使える
- 休憩でヘッドセットを外しても相手は止まらず、戻ると自分だけが追いつく

全員に Disney+ の契約が必要です。Teleparty のアカウントは要りません。

確認済みの版は、Quest 版 Disney+（`com.disney.disneyplus`）の 26.23.1+rc1-2026.12.17 です。ほかの版は実験的な対応です。スマホ版はパッケージ名が同じですが、対応していません。

## 入れる前に

- **元のアプリはアンインストールが必要です。** 署名が変わるためで、ダウンロードした作品は消え、ログインもやり直しになります。
- **Horizon OS は改変を検知します。** 起動時に、改造アプリに関する Meta の規約に触れた「アプリを復元」のダイアログが出ます。「アプリを開く」で起動し、「復元」でストア版に戻ります。更新直後は「閉じる」しか出ないことがあります。その場合は閉じて、もう一度開いてください。
- **`Clone app` は使わないでください。** ログイン後にアプリが Meta へ年齢区分を問い合わせますが、Meta は登録済みのパッケージ名にしか答えません。クローンは「有効なプロフィールがありません」で止まります。
- ストアから更新されると、パッチが消えることがあります。

## 入れ方

開発者モードの Quest、PC の `adb` と Java 21、[Morphe Desktop](https://github.com/MorpheApp/morphe-desktop/releases) の `morphe-desktop-*-all.jar` が必要です。

1. ヘッドセットからアプリを取り出します。

   ```sh
   adb shell pm path com.disney.disneyplus
   adb pull <「package:」の後ろのパス> disneyplus.apk
   ```

2. パッチを当てます。jar の隣にできる `morphe-data/morphe.keystore` は消さないでください。次の更新で同じ鍵を使わないと、またアンインストールが必要になります。

   ```sh
   java -jar morphe-desktop-*-all.jar patch -p https://github.com/teich0psia/quest-party-patches -o disneyplus-party.apk disneyplus.apk
   ```

3. 元のアプリと入れ替えます。`disneyplus.apk` は、元に戻すときのために残しておきます。

   ```sh
   adb uninstall com.disney.disneyplus
   adb install disneyplus-party.apk
   ```

Morphe Manager にも[追加](https://morphe.software/add-source?github=teich0psia/quest-party-patches)できますが、ヘッドセット上でのパッチ適用は試していません。

## 使い方

- **始める:** 作品を再生し、プレーヤー上部の2人のアイコン →「この作品でパーティーを始める」→「招待リンクをコピー」
- **参加する:** 招待リンクをヘッドセットでコピーし、ホーム画面の同じアイコン →「リンクのパーティーに参加」

## 分かっている制限

- 切断中に送られたチャットは表示されません。
- 広告つきプラン、ライブ配信、ホストだけが操作できるパーティーは、実機で試していません。
- 音声・ビデオ通話、リアクション、GIF には対応していません。

## 通信

接続先は `ws.teleparty.com` と `api.teleparty.com` だけで、パーティーの開始時・参加時・参加中にだけ通信します。送るのは、作品の ID・種別・長さ、再生位置、読み込み中や広告中かどうか、表示名、メッセージです。利用状況の収集はしません。

## ライセンス

GPLv3 です。Disney、Teleparty、Meta、Morphe とは関係のない非公式のプロジェクトで、アプリのコードや作品は含みません。
