<div align="center">
  <p><strong>English</strong> · <a href="README.zh-CN.md">简体中文</a></p>
  <img src="store-assets/moonbeam.png" width="112" alt="Moonbeam">
  <h1>Moonbeam Android</h1>
  <p><strong>Play PC games and use your Windows desktop on your Android phone, tablet, or TV.</strong></p>
  <p>
    <img src="https://img.shields.io/badge/Android-6.0%2B-0969DA" alt="Android 6.0+">
    <a href="https://github.com/waw1w1/sunbeam"><img src="https://img.shields.io/badge/Host-Sunbeam-ED8911" alt="Host Sunbeam"></a>
    <a href="LICENSE.txt"><img src="https://img.shields.io/badge/License-GPLv3-F5B625" alt="GPLv3"></a>
  </p>
  <p>
    <a href="https://github.com/waw1w1/moonbeam-android/releases/latest"><strong>Download Moonbeam</strong></a> ·
    <a href="https://github.com/waw1w1/sunbeam/releases">Download Sunbeam</a> ·
    <a href="#quick-start">Quick start</a> ·
    <a href="#host-compatibility">Host compatibility</a> ·
    <a href="https://github.com/waw1w1/moonbeam-android/issues">Report an issue</a>
  </p>
</div>

Moonbeam is an independently maintained fork of [Moonlight Android](https://github.com/moonlight-stream/moonlight-android). **Install [Sunbeam](https://github.com/waw1w1/sunbeam) on your Windows PC for the full feature set.** Together they can fit your desktop to your tablet and show you what happened on both devices when a stream stutters.

## Quick start

1. **Set up Sunbeam on your PC.** Choose a Windows x64 installer (`.exe`) with the virtual display and HID drivers from [Sunbeam releases](https://github.com/waw1w1/sunbeam/releases). On that PC, open the [Sunbeam web interface](https://localhost:47990) and create an account.
2. **Install Moonbeam on Android.** Download the file ending in `-nonRoot.apk` from the [latest release](https://github.com/waw1w1/moonbeam-android/releases/latest). Choose `-root.apk` only if your device is rooted and you need privileged input access.
3. **Find your PC.** Connect both devices to the same local network for pairing. Select your PC in Moonbeam or enter its local IP address if it doesn’t appear.
4. **Pair and stream.** On Sunbeam’s **PIN** page, enter the code displayed in Moonbeam. Return to Moonbeam and select **Connect to desktop**.

> Upgrading? Install the same Root or non-Root variant over your existing app to keep your settings and pairings. Each universal APK supports ARM64, ARM32, x86 and x86_64.

## Features

### 🖥️ Super Screen

Using a 4:3 tablet with a 16:9 PC monitor? Create a 4:3 virtual desktop for the session to fill the tablet without stretching text or icons.

- After pairing, open **More → Super Screen** in the host menu. Match either display or set a custom resolution and refresh rate.
- During a stream, tap the floating button and select **Display → Super Screen**. Moonbeam saves settings separately for each PC.

Desktop and video resolutions are independent. Reconnect after changing the desktop refresh rate to negotiate a new target video frame rate.

### 🎮 Touch, controllers, keyboards and mice

Play on your phone with the on-screen controller or connect a keyboard and mouse to your tablet. On a trackpad, scroll horizontally or vertically with two fingers and pinch to zoom.

### 🖥️ Local desktop updates

A compatible Sunbeam host can switch between video and lossless local updates as the desktop changes. For example, Moonbeam can reuse the cursor pixels when the cursor moves. It applies only complete updates to the matching video frame. If a fragment is missing, the previous picture stays visible while video continues without waiting for the fragment.

Local updates require Android 10 or later, encrypted control V2 and frame commit callbacks. SDR retains support for older hosts. HDR10 streams also need a host with local update protocol V4, an HDR10 display and a separate 10-bit BT.2020 PQ layer. Moonbeam checks support automatically and keeps streaming ordinary HDR video if any check fails.

In the stream controls, open **Status** to see video FPS, local updates per second and incoming traffic. Video FPS can reach zero on a still desktop. The two update rates are measured separately.

### 📊 Troubleshoot stutters with data from both devices

Moonbeam can request missing video packets from Sunbeam. When the picture freezes, use Sunbeam’s stream diagnostics to compare capture, encoding and transmission on the PC with packet arrivals and frame submissions on Android over the same interval. Packet loss and frame loss measure different stages of the stream.

### Phone microphone and automatic keyboard

Both features require Windows Sunbeam with `SunshineStreamAssistVersion=1` and an encrypted control connection.

- **Microphone** – Install VB-CABLE on the PC and select **CABLE Output** as your chat app’s microphone. Open the floating control on the right, go to **Status → Phone microphone** and allow recording. Sunbeam sends your voice to **CABLE Input**. The microphone starts off and mutes on backgrounding or disconnect. To start new streams unmuted, use **Settings → Audio**.
- **Keyboard** – Tap a recognized editable field to show the keyboard. The video moves up if needed and returns when the keyboard closes. A physical keyboard on Android pauses automatic opening and video movement. Once Android reports it disabled, folded away or disconnected, the next tap on an editable field restores both. Manually opened keyboards stay open. On OPPO tablets a folded cover can still appear connected, so a finger tap on an editable field lets Android try showing the keyboard. If needed, check the last tap in **Controls** and turn on **Prefer on-screen keyboard**. Physical typing or ending the stream clears this preference. Games and custom editors may not expose the caret. In the floating control’s input tab, use **Phone keyboard** to open it manually or turn off automatic activation.

## Host compatibility

If you already use Sunshine, you can keep it for basic streaming. The additional features below require a compatible Sunbeam release. Super Screen also requires a virtual display driver on the PC.

| Feature | Stock Sunshine | Sunbeam |
| --- | :---: | :---: |
| Desktop and game streaming | ✅ | ✅ |
| Touch, controller, keyboard and mouse input | ✅ | ✅ |
| Automatic keyboard and video positioning | — | ✅ |
| Phone microphone forwarding (requires VB-CABLE) | — | ✅ |
| Remote Super Screen controls | — | ✅ |
| On-demand video retransmission | — | ✅ |
| Adaptive local updates | — | ✅ |
| Host and client diagnostics | — | ✅ |

Compatible NVIDIA GameStream hosts also support basic streaming. If your host lacks Super Screen support, turn it off in the host menu before connecting.

## Building

1. To reproduce a release, check out its [tag](https://github.com/waw1w1/moonbeam-android/releases). Run `git submodule update --init --recursive` at the project root, including after updating an existing checkout.
2. Configure the Android SDK in Android Studio or set `ANDROID_HOME`. Install the SDK and NDK versions specified in `app/build.gradle`.
3. Run `./gradlew :app:assembleNonRootRelease` for a universal non-Root APK or use `:app:assembleRootRelease` for Root. On Windows, replace `./gradlew` with `gradlew.bat`.
4. The default Release builds produce unsigned APKs in `app/build/outputs/apk/<flavor>/release/`. Sign your build with your own key before installing it. APKs from the releases page are already signed and ready to install.

Add `-PsplitApks` to also build four single-architecture APKs. For just ARM64, use `-PsplitApks=arm64-v8a`. Other choices are `armeabi-v7a`, `x86` and `x86_64`. Non-Root builds compress native libraries by default. Use `-PdirectLoadLibs` for direct loading. Root builds always extract the input helper.

For a smaller APK, run `zipalign -P 16 -z 4 input-unsigned.apk aligned.apk` from Android SDK Build Tools before signing. Release downloads may be smaller after resource deduplication and extra lossless compression. Both builds include all translations, so no separate language download is required.

Sign updates with the previous key for the same variant. Keep the matching `app/build/outputs/mapping/<variant>/mapping.txt` for each release to retrace obfuscated stack traces.

Edit in-app translations in `app/src/main/res/values*/strings*.xml`. Gradle uses the Android plugin's AAPT2 to pack them into the APK. Read them with `clientText(R.array.name)` in Kotlin or `ClientText.get(context, R.array.name)` in Java. Keep labels that Android reads directly, such as manifest labels, in separate XML files as regular `@string` resources.

## Credits

Thanks to the original authors and contributors of [Moonlight Android](https://github.com/moonlight-stream/moonlight-android).

* [Cameron Gutman](https://github.com/cgutman)
* [Diego Waxemberg](https://github.com/dwaxemberg)
* [Aaron Neyer](https://github.com/Aaronneyer)
* [Andrew Hennessy](https://github.com/yetanothername)

Moonlight is the work of students at [Case Western](http://case.edu) and was
started as a project at [MHacks](http://mhacks.org).

Both variants use the moonlight-common-c PSA backend with [Mbed TLS 3.6.8](https://github.com/Mbed-TLS/mbedtls/tree/mbedtls-3.6.8) (Apache-2.0 OR GPL-2.0-or-later). See [stream_crypto_config.h](app/src/main/jni/moonlight-core/stream_crypto_config.h).

## License

Moonbeam follows the upstream [GNU General Public License v3](LICENSE.txt). Third-party components retain their respective licenses.
