# Logging

Filter by **MaxCMP** in Logcat or the Xcode console. The SDK logs at `Verbose` and above in Debug by default. Release logging is off. To show only warnings and errors in Debug, set these options in `commonMain`.

```kotlin
MaxLogger.enabled = true
MaxLogger.debugEnabled = true
MaxLogger.releaseEnabled = false
MaxLogger.minLevel = MaxLogLevel.Warn
```

- `MaxLogger.enabled = false` disables all MAX CMP logs, including output to a custom `MaxLogSink`.
- `MaxLogger.buildMode = null` uses the Android app’s debuggable flag or the iOS Kotlin/Native binary mode. To override detection, use `MaxLogBuildMode.Debug` or `MaxLogBuildMode.Release`.
- Set `MaxConfiguration.verboseLogging` separately for the native MAX SDK.
