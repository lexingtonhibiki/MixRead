# MixRead Android 云端开发

当前发布基线为 `0.5.0-r13-preview`。Android 工程、Gradle Wrapper、单测和许可证位于仓库根目录。

## 构建与验证

使用 JDK 21，配置 `ANDROID_HOME` 指向包含 Android SDK 37.1 的 SDK。Linux 上从仓库根目录运行：

```bash
COMMIT_NUMBER=22648 APP_VERSION_NAME=0.5.0-r13 \
  ./gradlew :app:assembleAppDebug verifyConfigArchitecture -PenableAbiSplits=false
./gradlew :app:testAppDebugUnitTest
```

Debug APK 位于 `app/build/outputs/apk/app/debug/`，云端默认调试签名可能与本机已安装版本不同。此仓库初次发布时禁用了上游自动工作流。需要运行 CI 或发布签名包时，在 GitHub 设置中配置工作流与自己的签名凭据。

## 基线与参考资料

- 云端从上游 `070ca1a` 的浅克隆快照开始，保留本地 `4787c2b`（R12）、`353905c`（R13）的变更顺序。上传历史中的提交标识已重建，默认分支是 `main`。
- R13 在 OPD2407 验证了离线混排、曝光计时和跳过后续答。连续复测的可读正文为 R12 2.395 秒、R13 2.431 秒。本轮未测得稳定提速。Android App 单测按两组运行，1,801 项全部通过。
- [Android 使用说明](ANDROID-USE.md) · [词包结构](ANDROID-WORDPACKS.md) · [「程序猿小说」逆向资料与下载](competitor/README.md)
