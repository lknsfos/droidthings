<img src="desktop/src/main/resources/icon.png" alt="DroidThings logo" width="128">

# DroidThings

A remote for [Draw Things](https://drawthings.ai), for Android, Linux and Windows. The Mac makes the
images, the app sends prompts and settings over gRPC and shows the results.
An image can start from the prompt alone, or from a photo, a file or an earlier image.
Paint over a part of that image, and only this part changes.
The settings of an image can be copied, sent to someone as text and pasted on the Create screen.
Finished images are kept in a gallery, with favorites and collections of your own.
A LoRA from Civitai gets onto the Mac by pasting its link, or by sharing it to the app.

## Set up the Mac

In Draw Things, open the Advanced settings and turn on **API Server**. Then:

- Protocol: **gRPC**, port 7859, IP **0.0.0.0** so that other devices can reach it.
- Turn on **Model Browsing**, so the app can list the installed models.
- Transport Layer Security and Response Compression can be on or off. The TLS switch in the app must match.

The device and the Mac must be on the same network, or on the same VPN such as Tailscale. Don't open
the port to the internet: all Draw Things installs share one published certificate, so TLS here does
not prove which computer you are talking to.

## LoRAs from Civitai

Draw Things takes LoRAs only in its own format. The app converts them itself, so the Mac needs nothing but Draw Things.

1. Open the settings on the Create screen, then **Add LoRA** and **Add LoRA from Civitai**, and paste the link of its page.
   On Android, the link can also be shared from the browser to DroidThings.
2. Choose a version. The app downloads the file, checks its checksum, converts it and puts it on the Mac.
   The trigger words come along.

Civitai gives many files only to people with an account. For those, make an API key on your account page there and
save it on the Mac screen. The key stays on the device and is sent to Civitai alone.

This works for Z Image, Krea 2, Anima, FLUX.1, Chroma, FLUX.2, Qwen Image, SDXL (with Pony, Illustrious and NoobAI) and SD 1.5.
LoHa, LoKr and DoRA can't be converted, and only `.safetensors` files are accepted. A file that Draw Things has already
is never replaced.

Draw Things does not know what an uploaded file is, so the app tells it with every request. Draw Things itself may not
list such a LoRA. To use one from a second device, add it there with the same link. It is not uploaded again.

## Build

Needs JDK 17 or newer and the Android SDK. The Android tests need a JDK that Robolectric knows, such as 21.

    ./gradlew :app:assembleDebug        # app/build/outputs/apk/debug
    ./gradlew :core:test :app:testDebugUnitTest :desktop:test
    ./gradlew :desktop:run              # the desktop app, on Linux
    tools/package_desktop.sh            # .deb, .tar.gz, Windows setup and zip, all made on Linux
    tools/package_on_mac.sh             # the same packages on a Mac, in Docker
    tools/lora-tables/make.sh           # where Draw Things keeps each layer of a LoRA, on a Mac with Xcode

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
- `core/.../LoraConverter.kt` does what the LoRA importer of draw-things-community does. Its tables come from there, and
  its test compares the results with those of the importer.

The version of all apps is `appVersion` in `gradle.properties`. Android also needs a higher `versionCode`.
On the desktop, settings and images are in `~/.local/share/droidthings` or `%APPDATA%\DroidThings`.
On Linux the packages bring JetBrains' Java, with which the app draws to Wayland by itself. Through X11 it
would look blurry on a scaled screen. `DROIDTHINGS_X11=1` goes back to X11, should Wayland give trouble.
Under Wine 9 the Windows app needs a patched `java.net.NetworkInterface`, because Wine lacks a system
call that Java uses there.

`core/src/main/proto/imageService.proto`, `draw_things_root_ca.crt` and the test certificate and key come from
[draw-things-community](https://github.com/drawthingsai/draw-things-community), under GPL-3.0. The only change
is in the `.proto` file: two `java_` options. `LoraConverter.kt` follows its `LoRAImporter.swift`, and
`core/src/main/resources/lora` is made with it. When its `config.fbs`
gains fields, add them to the table in `GenerationConfig.kt`. Recommended settings are downloaded
from `models.drawthings.ai/configs.json`, as the Draw Things app does. `shared/src/resources/configs.json`
is a copy for the first start without internet.

## License

DroidThings is free software under the [GNU General Public License, version 3](LICENSE), as is Draw Things
Community, whose files listed above are part of it. It comes without any warranty.
