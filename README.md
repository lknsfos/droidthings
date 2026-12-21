# DroidThings

An Android remote for [Draw Things](https://drawthings.ai). The Mac makes the images, the phone
sends prompts and settings over gRPC and shows the results.

## Set up the Mac

In Draw Things, open the Advanced settings and turn on **API Server**. Then:

- Protocol: **gRPC**, port 7859, IP **0.0.0.0** so that other devices can reach it.
- Turn on **Model Browsing**, so the app can list the installed models.
- Transport Layer Security and Response Compression can be on or off. The TLS switch in the app must match.

The phone and the Mac must be on the same network, or on the same VPN such as Tailscale. Don't open
the port to the internet: all Draw Things installs share one published certificate, so TLS here does
not prove which computer you are talking to.

## Build

Needs JDK 17 or newer and the Android SDK.

    ./gradlew :app:assembleDebug        # app/build/outputs/apk/debug
    ./gradlew :core:test :app:testDebugUnitTest

A release build is signed when `keystore.properties` exists in this folder (`storeFile`,
`storePassword`, `keyAlias`, `keyPassword`). Keep using the same keystore, or Android will refuse
to install updates over the old version.

`tools/fake_server.py` stands in for Draw Things when there is no Mac at hand.

## Layout

- `core`: plain Kotlin without Android. gRPC client, configuration FlatBuffer, tensor and fpzip
  decoding, latent previews, recommended settings.
- `app`: the Android app, in Jetpack Compose.

`core/src/main/proto/imageService.proto`, `draw_things_root_ca.crt` and the test certificate come from
[draw-things-community](https://github.com/drawthingsai/draw-things-community). When its `config.fbs`
gains fields, add them to the table in `GenerationConfig.kt`. Recommended settings are downloaded
from `models.drawthings.ai/configs.json`, as the Draw Things app does. `app/src/main/assets/configs.json`
is a copy for the first start without internet.
