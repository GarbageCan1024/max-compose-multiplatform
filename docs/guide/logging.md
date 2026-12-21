# Logging

SDK logs use the **MaxCMP** tag. Logging is enabled by default for Debug builds and disabled for Release builds.

```kotlin
MaxLogger.enabled = true
MaxLogger.debugEnabled = true
MaxLogger.releaseEnabled = false
MaxLogger.minLevel = MaxLogLevel.Warn
// MaxLogger.enabled = false // Disable all SDK logs, including custom sinks.
```

`MaxLogger.buildMode = null` uses the Android app’s debuggable flag or the linked iOS Kotlin/Native binary mode. Set `MaxLogBuildMode.Debug` / `Release` explicitly if the host/framework modes differ. The same gates apply to custom `MaxLogSink` destinations. Native MAX verbose logs are controlled separately by `MaxConfiguration.verboseLogging`.
