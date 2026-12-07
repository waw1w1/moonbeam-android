# Moonbeam Android

<img src="store-assets/moonbeam.png" width="112" alt="Moonbeam">

**moonbeam-android** 是 Moonbeam 的 Android 客户端，基于 [Moonlight Android](https://github.com/moonlight-stream/moonlight-android) 独立开发。通过 Sunshine 或 NVIDIA GameStream，把电脑桌面和游戏串流到手机、平板或 Android TV。

选择主机并完成配对后，即可连接桌面，使用触屏、手柄或键鼠操作。支持超级屏的主机还能按客户端的尺寸和刷新率创建虚拟桌面。

## Building

* Run `git submodule update --init --recursive` from the root of `moonbeam-android`.
* Both Android flavors use the PSA backend in moonlight-common-c with [Mbed TLS 3.6.8](https://github.com/Mbed-TLS/mbedtls/tree/mbedtls-3.6.8) (Apache-2.0 OR GPL-2.0-or-later). Run the submodule command above after upgrading an existing checkout. The streaming configuration is in `app/src/main/jni/moonlight-core/stream_crypto_config.h`.
* Configure the Android SDK in Android Studio or set `ANDROID_HOME`. Install the SDK and NDK versions specified in `app/build.gradle`.
* Build the APK using Android Studio or gradle
* `./gradlew :app:assembleNonRootRelease -PsplitApks` builds the universal APK plus standalone ARM64, ARMv7, x86 and x86_64 APKs. Use `:app:assembleRootRelease` for the separate Root channel. Sign updates with the previous key for the same channel.
* Non-root release APKs compress native libraries for download. Add `-PdirectLoadLibs` to keep them uncompressed for direct loading. Root always extracts its input helper.

## Upstream Moonlight authors

* [Cameron Gutman](https://github.com/cgutman)  
* [Diego Waxemberg](https://github.com/dwaxemberg)  
* [Aaron Neyer](https://github.com/Aaronneyer)  
* [Andrew Hennessy](https://github.com/yetanothername)

Moonlight is the work of students at [Case Western](http://case.edu) and was
started as a project at [MHacks](http://mhacks.org).
