# Logging {#logging}

Wrapper logs use the fixed tag **MaxCMP**. Debug output defaults to on and Release output to off:

```kotlin
MaxLogger.enabled = true
MaxLogger.debugEnabled = true
MaxLogger.releaseEnabled = false
MaxLogger.minLevel = MaxLogLevel.Warn
// MaxLogger.enabled = false // Disable all wrapper logs, including custom sinks.
```

`MaxLogger.buildMode = null` selects automatic detection: Android host debuggability or the linked iOS Kotlin/Native binary mode. Set `MaxLogBuildMode.Debug` / `Release` explicitly if the host/framework modes differ. The same gates apply to custom `MaxLogSink` destinations. Native MAX verbose logs are controlled separately by `MaxConfiguration.verboseLogging`.
