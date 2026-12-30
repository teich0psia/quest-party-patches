# Quest Party Patches

Watch Disney+ on a Meta Quest together with friends who use [Teleparty](https://www.teleparty.com) in their browser.

These patches are for use with [Morphe](https://morphe.software). [日本語版はこちら](README.ja.md)

## What it does

- Start a party for the video you are watching, and copy the invite link.
- Join a party from an invite link. Its video opens by itself.
- Play, pause, seek and change episodes together, in both directions.
- Read and send chat messages.
- Works in the normal window and in the immersive environments.
- Take the headset off for a break: the others keep watching, and you catch up when you are back.

Everyone needs their own Disney+ subscription. A Teleparty account is not needed.

| App | Package | Tested version |
|---|---|---|
| Disney+ for Meta Quest | `com.disney.disneyplus` | 26.23.1+rc1-2026.12.17 |

Other versions are experimental. The Disney+ app for phones has the same package name, but is not supported.

## Before you install

- **The original app has to be uninstalled**, because the signature changes. This removes its downloads and signs you out.
- **Horizon OS notices the change.** It shows a "Restore app" dialog that refers to Meta's rules on modified apps when you open Disney+. "Open app" starts the patched app, and "Restore" replaces it with the store version. Right after an update there may only be "Close". Close it and open Disney+ again.
- **Do not use `Clone app`.** After you sign in, the app asks Meta for the age category of your account, and Meta only answers apps with a registered package name. A clone stops with "no eligible profile".
- An update from the store may remove the patch.

## Install

You need a Quest with developer mode, `adb` and Java 21 on a PC, and `morphe-desktop-*-all.jar` from
[Morphe Desktop](https://github.com/MorpheApp/morphe-desktop/releases).

1. Copy the app from your headset.

   ```sh
   adb shell pm path com.disney.disneyplus
   adb pull <the path after "package:"> disneyplus.apk
   ```

2. Patch it. Keep `morphe-data/morphe.keystore`, which is created next to the jar. Later updates need the same key, or
   you have to uninstall the app again.

   ```sh
   java -jar morphe-desktop-*-all.jar patch -p https://github.com/teich0psia/quest-party-patches -o disneyplus-party.apk disneyplus.apk
   ```

3. Replace the original app. Keep `disneyplus.apk`, so that you can go back.

   ```sh
   adb uninstall com.disney.disneyplus
   adb install disneyplus-party.apk
   ```

You can also add the patches to Morphe Manager, but patching on the headset itself is not tested.

[Add to Morphe](https://morphe.software/add-source?github=teich0psia/quest-party-patches)

## Use

- **Start a party:** play a video, press the icon with two people at the top of the player, and choose "Start a party for this video". Then copy the invite link and send it to your friends.
- **Join a party:** copy the invite link on the headset, press the same icon on the home screen, and choose "Join the party".

The texts are in Japanese if the headset is set to Japanese, and in English otherwise.

## Known limits

- Messages that were sent while you were disconnected are not shown.
- Plans with ads, live streams and parties where only the host has control are not tested on a headset.
- Voice and video chat, reactions and GIFs are not supported.

## Privacy

The patch connects to `ws.teleparty.com` and `api.teleparty.com`, and only while you start, join or are in a party. It sends what the browser extension sends for a party: the id, type and length of the video, the position, whether your player is loading or shows an ad, your display name and your messages. It has no analytics.

## Development

Needs JDK 21 and an Android SDK (`ANDROID_HOME`).

```sh
./gradlew buildAndroid                      # writes patches/build/libs/patches-*.mpp
dev/run-tests.sh                            # party logic against a mock server, see the comments in the file
dev/device/verify-apk.sh patched.apk        # checks the injected code with the verifier of a connected headset
```

- `extensions/extension/.../teleparty`: the party protocol and the sync rules, in plain Java.
- `extensions/extension/.../disney`: access to the player of the app.
- `patches/.../PlayerAccessPatch.kt`: finds the obfuscated player methods and connects them.

## License and disclaimer

GPLv3, see [LICENSE](LICENSE) and [NOTICE](NOTICE). Based on the
[Morphe patches template](https://github.com/MorpheApp/morphe-patches-template).

This is an unofficial project. It is not made or endorsed by Disney, Teleparty, Meta or Morphe. It contains no code or
content of the app.
