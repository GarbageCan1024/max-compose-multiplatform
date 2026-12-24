# Logging

Filter Logcat or the Xcode console by **MaxCMP**. By default, Debug logs all levels from `Verbose` up and Release logs nothing. To show only warnings and errors in Debug, configure `commonMain` as follows.

```kotlin
MaxLogger.enabled = true
MaxLogger.debugEnabled = true
MaxLogger.releaseEnabled = false
MaxLogger.minLevel = MaxLogLevel.Warn
```

- The platform logger omits exception details and replaces multiline messages and recognized sensitive fields with `[redacted]`. Keep keys and personal data out of messages.
- A custom `MaxLogger.sink` receives the messages and exceptions your app passes to `MaxLogger` unchanged. Redact them before export. If the sink throws, MAX CMP drops the entry. Set `MaxLogger.enabled = false` to disable both destinations.
- `MaxLogger.buildMode = null` uses the Android app’s debuggable flag or the iOS Kotlin/Native binary mode. To override detection, use `MaxLogBuildMode.Debug` or `MaxLogBuildMode.Release`.
- Set `MaxConfiguration.verboseLogging` separately for the native MAX SDK.
