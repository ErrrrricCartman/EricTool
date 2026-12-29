# EricTool

EricTool 是一款自用 Android 工具，可以跳过开屏广告、按文字自动点击按钮，以及从新短信中提取并复制验证码。三项功能可按需开启。

当前版本为 **1.4**，包名为 `com.eric.tool`。支持 Android 8.0 及以上的 ARM64 设备。微信小程序的截屏识别需要 Android 11 及以上。

## 构建与测试

准备 JDK 17 和 Android SDK Platform 36。通过 `JAVA_HOME` 或 `PATH` 指定 JDK，通过 `ANDROID_HOME` 或项目根目录 `local.properties` 中的 `sdk.dir` 指定 Android SDK。项目自带 Gradle Wrapper，首次构建需要联网下载依赖。

在 Windows 上从项目根目录运行以下命令，执行单元测试并生成 `dist\EricTool.apk`。

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build.ps1
```

也可以直接运行 Gradle，生成的 APK 位于 `.build/app/outputs/apk/release/app-release.apk`。

```sh
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

构建不需要中转服务配置。Release 包使用本机 debug 证书签名，换机器构建时可能无法覆盖安装。卸载会清除应用设置和记录。

## 安装与使用

1. 安装自己构建的 APK。如果还在使用旧版 ADKiller 或「验证码复制」，先停用旧应用，避免重复点击或复制。
2. 在「跳过开屏广告」里点「去开启无障碍」，在系统设置中启用「EricTool 自动跳过开屏广告」。
3. 需要点击特定按钮时，在「自动点击规则」中设置按钮文字、监测时长和适用范围。默认规则为「继续骑行」，监测 60 秒。
4. 需要复制验证码时，在「验证码复制」中授权接收短信。部分系统会限制旁加载应用的权限，可在应用信息页检查「允许受限制的设置」。

普通应用通过无障碍控件匹配文字。微信小程序还可在本机截屏并用离线 OCR 识别，截图只在内存中处理。诊断模式可能在本地记录界面文字，详见[自动点击与故障排查](doc/自动点击.md)。

## 短信与隐私

**「自动发送给 agent」默认关闭。** 开启后，应用会把验证码、来源号码和短信原文发往指定中转服务。发送失败时最多重试 5 分钟。服务端只在内存中保留消息，保留时间为 10 分钟。

当前部署使用明文 HTTP，网络中间方可能读取短信内容和地址中的访问凭据。只需本地复制时请保持发送开关关闭。

构建脚本会读取仓库外的 `../secrets/relay-url.txt`。如果该文件存在，地址和凭据会写入 APK，**请勿分发该安装包**。没有该文件时默认地址为空，可在应用内填写。源码仓库不含安装包、签名密钥、个人配置或历史备份。

## 项目结构

| 目录 | 内容 |
| --- | --- |
| [app](app/) | 主应用，包含[自动点击](app/src/main/java/com/eric/tool/skip/)与[短信处理](app/src/main/java/com/eric/tool/sms/) |
| [app/src/test](app/src/test/) | 单元测试和图像识别用的灰度样本 |
| [testads](testads/) | 模拟广告场景的独立测试应用 |
| [scripts](scripts/) | Windows 构建脚本和设备测试脚本 |
| [server](server/) | 可选的 Python 中转服务、systemd 配置与运维脚本，接口说明见 [relay.py](server/relay.py) |
| [doc](doc/) | [版本记录](doc/版本记录.md)、诊断指南和各版本手工测试用例 |
