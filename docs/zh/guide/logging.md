# 日志

在 Logcat 或 Xcode 控制台中按 **MaxCMP** 过滤日志。SDK 默认在 Debug 版本输出 `Verbose` 及以上级别的日志，在 Release 版本关闭日志。如需仅在 Debug 输出警告和错误，可在 `commonMain` 中设置以下选项。

```kotlin
MaxLogger.enabled = true
MaxLogger.debugEnabled = true
MaxLogger.releaseEnabled = false
MaxLogger.minLevel = MaxLogLevel.Warn
```

- `MaxLogger.enabled = false` 关闭所有 MAX CMP 日志，包括发送到自定义 `MaxLogSink` 的日志。
- `MaxLogger.buildMode = null` 自动读取 Android 应用的可调试标志或 iOS Kotlin/Native 二进制的构建模式。也可显式指定 `MaxLogBuildMode.Debug` 或 `MaxLogBuildMode.Release`。
- MAX 原生 SDK 的详细日志由 `MaxConfiguration.verboseLogging` 单独控制。
