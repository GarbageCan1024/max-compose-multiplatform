# 日志

在 Logcat 或 Xcode 控制台中按 **MaxCMP** 过滤。Debug 默认输出 `Verbose` 及以上级别的日志，Release 默认关闭日志。如需仅在 Debug 输出警告和错误，可在 `commonMain` 中按以下方式配置。

```kotlin
MaxLogger.enabled = true
MaxLogger.debugEnabled = true
MaxLogger.releaseEnabled = false
MaxLogger.minLevel = MaxLogLevel.Warn
```

- 系统日志省略异常详情。多行消息或包含已识别敏感字段的消息会整体替换为 `[redacted]`。请勿在日志中写入密钥或个人信息。
- 自定义 `MaxLogger.sink` 会原样收到应用主动传给 `MaxLogger` 的消息和异常，请在上报前脱敏。若接收器抛出异常，MAX CMP 会丢弃该条日志。设置 `MaxLogger.enabled = false` 可关闭两种输出。
- `MaxLogger.buildMode = null` 自动读取 Android 应用的可调试标志或 iOS Kotlin/Native 二进制的构建模式。也可显式指定 `MaxLogBuildMode.Debug` 或 `MaxLogBuildMode.Release`。
- MAX 原生 SDK 的详细日志由 `MaxConfiguration.verboseLogging` 单独控制。
