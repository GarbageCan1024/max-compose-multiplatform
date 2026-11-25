# Placements {#placements}

Create a MAX unit for each native format/platform and give each logical placement a stable ID:

```kotlin
val reward = MaxPlacement("reward", MaxAdUnitIds(androidRewardId, iosRewardId))
val androidOnly = MaxPlacement("reward", MaxAdUnitIds(android = androidRewardId))
val iosOnly = MaxPlacement("reward", MaxAdUnitIds(ios = iosRewardId))
```

Only the running platform's ad unit ID is required and validated when used. Dual-platform positional/named calls remain supported. Missing current-platform IDs fail before native requests; there is no fallback to the other platform. The local placement `id` is distinct from the optional MAX `placement` string and `customData`.
