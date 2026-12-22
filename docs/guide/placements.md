# Placements

Create a MAX ad unit for each format and platform. Give each logical placement a stable ID.

```kotlin
val reward = MaxPlacement("reward", MaxAdUnitIds(androidRewardId, iosRewardId))
val androidOnly = MaxPlacement("reward", MaxAdUnitIds(android = androidRewardId))
val iosOnly = MaxPlacement("reward", MaxAdUnitIds(ios = iosRewardId))
```

Choose one of these declarations for a placement. The SDK checks the running platform’s ID before a native request. Supplying only the other platform’s ID causes the request to fail.

The SDK trims leading and trailing whitespace from the current platform’s ad unit ID. A blank ID is invalid. Two IDs that differ only in surrounding whitespace refer to the same unit and cannot be used as separate pool entries.

Use `id` for the stable identifier in your app, `placement` for the optional MAX reporting name and `customData` for additional data sent to MAX.
