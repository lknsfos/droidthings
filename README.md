<img src="desktop/src/main/resources/icon.png" alt="DroidThings logo" width="128">

# DroidThings

A remote for [Draw Things](https://drawthings.ai), for Android, Linux and Windows. The Mac makes the
images, the app sends prompts and settings over gRPC and shows the results.
An image can start from the prompt alone, or from a photo, a file or an earlier image.
Paint over a part of that image, and only this part changes.
The settings of an image can be copied, sent to someone as text and pasted on the Create screen.
Finished images are kept in a gallery, with favorites and collections of your own.

## Set up the Mac

In Draw Things, open the Advanced settings and turn on **API Server**. Then:

- Protocol: **gRPC**, port 7859, IP **0.0.0.0** so that other devices can reach it.
- Turn on **Model Browsing**, so the app can list the installed models.
- Transport Layer Security and Response Compression can be on or off. The TLS switch in the app must match.

The device and the Mac must be on the same network, or on the same VPN such as Tailscale. Don't open
the port to the internet: all Draw Things installs share one published certificate, so TLS here does
not prove which computer you are talking to.

## Build

Needs JDK 17 or newer and the Android SDK. The Android tests need a JDK that Robolectric knows, such as 21.

    ./gradlew :app:assembleDebug        # app/build/outputs/apk/debug
    ./gradlew :core:test :app:testDebugUnitTest :desktop:test
    ./gradlew :desktop:run              # the desktop app, on Linux
    tools/package_desktop.sh            # .deb, .tar.gz, Windows setup and zip, all made on Linux
    tools/package_on_mac.sh             # the same packages on a Mac, in Docker

A release build is signed when `keystore.properties` exists in this folder (`storeFile`,
`storePassword`, `keyAlias`, `keyPassword`). Keep using the same keystore, or Android will refuse
to install updates over the old version.

`tools/fake_server.py` stands in for Draw Things when there is no Mac at hand.

## Layout

- `core`: plain Kotlin without Android. gRPC client, configuration FlatBuffer, tensor and fpzip
  decoding, latent previews, recommended settings.
- `shared`: the screens and the logic, in Jetpack Compose. Not a Gradle module: `app` and `desktop`
  each compile these sources, against Google's and JetBrains' build of Compose. Whatever the systems do
  differently goes through the `Platform` interface.
- `app`: the Android app. `desktop`: the Linux and Windows app.

The version of all apps is `appVersion` in `gradle.properties`. Android also needs a higher `versionCode`.
On the desktop, settings and images are in `~/.local/share/droidthings` or `%APPDATA%\DroidThings`.
On Linux the packages bring JetBrains' Java, with which the app draws to Wayland by itself. Through X11 it
would look blurry on a scaled screen. `DROIDTHINGS_X11=1` goes back to X11, should Wayland give trouble.
Under Wine 9 the Windows app needs a patched `java.net.NetworkInterface`, because Wine lacks a system
call that Java uses there.

`core/src/main/proto/imageService.proto`, `draw_things_root_ca.crt` and the test certificate and key come from
[draw-things-community](https://github.com/drawthingsai/draw-things-community), under GPL-3.0. The only change
is in the `.proto` file: two `java_` options. When its `config.fbs`
gains fields, add them to the table in `GenerationConfig.kt`. Recommended settings are downloaded
from `models.drawthings.ai/configs.json`, as the Draw Things app does. `shared/src/resources/configs.json`
is a copy for the first start without internet.

## License

DroidThings is free software under the [GNU General Public License, version 3](LICENSE), as is Draw Things
Community, whose files listed above are part of it. It comes without any warranty.
