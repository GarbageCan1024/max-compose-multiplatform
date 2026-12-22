# Placements

Create a MAX ad unit for each format and platform. Use a stable app-defined `id`, such as `"reward"`, to reference the placement in shared code. Choose one of these declarations.

```kotlin
val reward = MaxPlacement("reward", MaxAdUnitIds(androidRewardId, iosRewardId))
val androidOnly = MaxPlacement("reward", MaxAdUnitIds(android = androidRewardId))
val iosOnly = MaxPlacement("reward", MaxAdUnitIds(ios = iosRewardId))
```

Only the current platform’s ID is required. The SDK trims it and rejects a missing or blank value before loading. Use distinct ad unit IDs in a [full-screen pool](./full-screen.md).

Set `placement` for the optional MAX reporting name and `customData` for additional data. See [adapter parameters](./mediation.md) for network-specific settings.
