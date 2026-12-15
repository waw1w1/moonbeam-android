<div align="center">
  <p><a href="README.md">English</a> · <strong>简体中文</strong></p>
  <img src="store-assets/moonbeam.png" width="112" alt="Moonbeam">
  <h1>Moonbeam Android</h1>
  <p><strong>在手机、平板或电视上玩电脑游戏，使用 Windows 桌面。</strong></p>
  <p>
    <img src="https://img.shields.io/badge/Android-6.0%2B-0969DA" alt="Android 6.0+">
    <a href="https://github.com/waw1w1/sunbeam"><img src="https://img.shields.io/badge/Host-Sunbeam-ED8911" alt="Host Sunbeam"></a>
    <a href="LICENSE.txt"><img src="https://img.shields.io/badge/License-GPLv3-F5B625" alt="GPLv3"></a>
  </p>
  <p>
    <a href="https://github.com/waw1w1/moonbeam-android/releases/latest"><strong>下载 Moonbeam</strong></a> ·
    <a href="https://github.com/waw1w1/sunbeam/releases">下载 Sunbeam</a> ·
    <a href="#快速开始">快速开始</a> ·
    <a href="#主机兼容性">主机兼容性</a> ·
    <a href="https://github.com/waw1w1/moonbeam-android/issues">反馈问题</a>
  </p>
</div>

Moonbeam 是基于 [Moonlight Android](https://github.com/moonlight-stream/moonlight-android) 独立维护的串流客户端。**要使用完整功能，请在 Windows 电脑上安装 [Sunbeam](https://github.com/waw1w1/sunbeam)。** 两端配合，可以让电脑桌面贴合平板屏幕，也能在画面卡顿时对照两端的数据找原因。

## 快速开始

1. **在电脑上安装 Sunbeam。** 从[主机端发布页](https://github.com/waw1w1/sunbeam/releases)选择包含虚拟显示器和 HID 驱动的 Windows x64 完整安装包（`.exe`）。在这台电脑上打开 [Sunbeam 管理页面](https://localhost:47990)，创建账号和密码。
2. **在安卓设备上安装 Moonbeam。** 从[客户端发布页](https://github.com/waw1w1/moonbeam-android/releases/latest)下载文件名以 `-nonRoot.apk` 结尾的免 Root 版。设备已取得 Root 权限且需要特权输入时，选 `-root.apk`。
3. **找到电脑。** 首次连接时，让两台设备接入同一个局域网。在 Moonbeam 中选择电脑。如果列表里没有出现，手动输入电脑的局域网 IP 地址。
4. **配对并串流。** 在 Sunbeam 管理页面的 **PIN** 页输入 Moonbeam 显示的配对码。配对成功后，回到 Moonbeam，选择 **连接桌面**。

> 从旧版升级？请沿用原来的免 Root 或 Root 版本，直接覆盖安装，以保留设置和配对记录。两个通用包都包含 ARM64、ARM32、x86 和 x86_64 四种架构，无需按处理器选包。

## 主要功能

### 🖥️ 超级屏

电脑接着 16:9 显示器，平板却是 4:3？超级屏可以为这次串流创建 4:3 虚拟桌面，让画面铺满平板，文字和图标也不会被拉伸。

- 配对后，在主机菜单中打开 **更多 → 超级屏**。可以跟随电脑显示器、跟随安卓设备屏幕，或自定义分辨率和刷新率。
- 串流时，点开悬浮按钮，选择 **显示 → 超级屏** 即可切换。每台电脑可以保存不同的设置。

桌面分辨率和视频分辨率可以分别设置。串流中修改桌面刷新率后，重新连接才能协商新的视频目标帧率。

### 🎮 触屏、手柄和键鼠

在手机上用虚拟手柄玩游戏，或给平板接上实体键盘和鼠标操作桌面。使用触控板时，双指可以横向或纵向滚动，双指捏合可以缩放。

### 🖥️ 桌面局部更新

使用支持自适应更新的 Sunbeam 时，主机会根据画面变化选择视频或无损局部更新。例如移动光标时，手机可以复用已经显示的光标像素。客户端只在对应视频底帧上显示完整的更新，缺片时保留上一幅完整画面，下一帧视频无需等待补片。

局部更新需要 Android 10 或更高版本、加密控制 V2 和画面提交回调。SDR 仍兼容旧版主机。HDR10 串流还需要主机支持局部更新协议 V4，屏幕支持 HDR10，设备能准确显示独立的 10 位 BT.2020 PQ 图层。连接后自动检测，条件不满足时保持普通 HDR 视频，无需另开选项。

在串流控制岛的 **状态** 页可以查看视频 FPS、局部更新次数和实际接收流量。静止画面的视频 FPS 可以为 0，局部更新次数单独统计。

### 📊 画面卡顿时，查看两端数据

配合 Sunbeam，Moonbeam 可以请求主机重发丢失的视频包。遇到卡顿时，在 Sunbeam 的串流诊断中对照同一时段的电脑采集、编码、发送和客户端收包、提交画面的数据。网络丢包率和客户端丢帧率衡量的是不同环节。

### 手机麦克风和自动键盘

这两项功能需要支持 `SunshineStreamAssistVersion=1` 的 Windows 版 Sunbeam 和加密控制连接。

- **麦克风**：先在电脑上安装 VB-CABLE，在聊天或会议软件的麦克风列表里选 **CABLE Output**。打开右侧悬浮球 → **状态 → 手机麦克风**，首次开麦时允许录音。Sunbeam 将声音送到 **CABLE Input**。默认关麦，切到后台或断开会关麦。想在每次新串流时自动打开，可在 **设置 → 声音** 开启。
- **键盘**：点中电脑上可识别的编辑框时，手机自动弹出键盘。输入位置被遮挡时画面上移，收起键盘后复位。安卓端有可用的实体字母键盘时暂停自动弹出和上移。系统识别到键盘停用、折起或断开后，下次点击输入框即可恢复。手动打开的键盘不会因此关闭。OPPO 平板上的磁吸键盘套反折后可能仍被系统列为可用，手指点中输入框时会尝试显示软键盘。若仍未弹出，在悬浮球的 **操控** 页查看上次点击结果，打开 **优先软键盘** 后再点输入框。用实体键盘打字或断开串流后会关闭此选项。游戏和自绘输入框可能不提供光标位置，可在悬浮球的 **操控 → 手机键盘** 手动打开，也可在这里关闭自动弹出。

## 主机兼容性

已有 Sunshine 的用户可以继续使用基础串流。下表中的扩展功能需要配套版本的 Sunbeam，超级屏还需要主机安装虚拟显示器驱动。

| 功能 | 原版 Sunshine | Sunbeam |
| --- | :---: | :---: |
| 桌面和游戏串流 | ✅ | ✅ |
| 触屏、手柄和键鼠输入 | ✅ | ✅ |
| 点击输入框自动弹出键盘和移动画面 | — | ✅ |
| 手机麦克风回传（需 VB-CABLE） | — | ✅ |
| 在客户端控制超级屏 | — | ✅ |
| 按需重传视频包 | — | ✅ |
| 自适应局部更新 | — | ✅ |
| 主机和客户端联合诊断 | — | ✅ |

兼容的 NVIDIA GameStream 主机也可以用于基础串流。如果主机不支持超级屏，请先在主机菜单中关闭该选项，再连接桌面。

## 从源码构建

1. 构建已发布版本时，先检出对应的 [Release 标签](https://github.com/waw1w1/moonbeam-android/releases)。在项目根目录运行 `git submodule update --init --recursive`，更新旧工作区后也要执行一次。
2. 在 Android Studio 中配置 Android SDK，或设置 `ANDROID_HOME`。按 `app/build.gradle` 指定的版本安装 SDK 和 NDK。
3. 运行 `./gradlew :app:assembleNonRootRelease` 构建免 Root 通用包。Root 版使用 `:app:assembleRootRelease`。Windows 下请用 `gradlew.bat` 替代 `./gradlew`。
4. 默认构建得到的 Release 包在 `app/build/outputs/apk/<渠道>/release/`，安装前需用自己的密钥签名。发布页的 APK 已签名，下载后可直接安装。

添加 `-PsplitApks` 可额外构建四个单架构包。只需要 ARM64 时用 `-PsplitApks=arm64-v8a`，也可指定 `armeabi-v7a`、`x86` 或 `x86_64`。免 Root 版默认压缩原生库，添加 `-PdirectLoadLibs` 可改为直接加载。Root 版始终解压输入辅助程序。

如需进一步压缩，在签名前用 Android SDK Build Tools 执行 `zipalign -P 16 -z 4 input-unsigned.apk aligned.apk`。发布包可能经过资源去重和额外的无损压缩，体积略小。两种构建都内置全部译文，无需联网下载语言包。

覆盖升级时，使用同一渠道的原密钥签名。保留每次发布对应的 `app/build/outputs/mapping/<变体>/mapping.txt`，用于还原混淆后的崩溃堆栈。

应用内译文在 `app/src/main/res/values*/strings*.xml` 中编辑。Gradle 会调用 Android 插件自带的 AAPT2 将译文打包进 APK。Kotlin 用 `clientText(R.array.name)` 读取，Java 用 `ClientText.get(context, R.array.name)`。清单标题等供 Android 直接读取的文字放在单独的 XML 文件中，沿用普通 `@string` 资源。

## 致谢

感谢 [Moonlight Android](https://github.com/moonlight-stream/moonlight-android) 的原作者和贡献者。Moonlight 最初由凯斯西储大学的学生在 MHacks 上发起。

* [Cameron Gutman](https://github.com/cgutman)
* [Diego Waxemberg](https://github.com/dwaxemberg)
* [Aaron Neyer](https://github.com/Aaronneyer)
* [Andrew Hennessy](https://github.com/yetanothername)

两个版本均通过 moonlight-common-c 的 PSA 接口使用 [Mbed TLS 3.6.8](https://github.com/Mbed-TLS/mbedtls/tree/mbedtls-3.6.8) (Apache-2.0 OR GPL-2.0-or-later)。配置见 [stream_crypto_config.h](app/src/main/jni/moonlight-core/stream_crypto_config.h)。

## 许可证

Moonbeam 沿用上游的 [GNU 通用公共许可证第 3 版](LICENSE.txt)。第三方组件遵循各自的许可条款。
