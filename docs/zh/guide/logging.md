# 日志 {#logging}

封装日志使用固定 TAG **MaxCMP**，默认开启 Debug 输出、关闭 Release 输出：

```kotlin
MaxLogger.enabled = true
MaxLogger.debugEnabled = true
MaxLogger.releaseEnabled = false
MaxLogger.minLevel = MaxLogLevel.Warn
// MaxLogger.enabled = false // Disable all wrapper logs, including custom sinks.
```

`MaxLogger.buildMode = null` 自动读取 Android 宿主可调试标志或 iOS 链接的 Kotlin/Native 二进制模式。宿主／Framework 模式不一致时，可显式设置 `MaxLogBuildMode.Debug`／`Release`。自定义 `MaxLogSink` 同样受这些开关约束。MAX 原生详细日志通过 `MaxConfiguration.verboseLogging` 单独控制。
