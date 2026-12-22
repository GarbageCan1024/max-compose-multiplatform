# MAX capabilities and limits

| Feature | What to plan for |
| --- | --- |
| [Full-screen pools](./full-screen.md) | Each native unit holds one ready ad. Use distinct units to cache several ads. |
| Rewarded interstitials | Use a MAX Rewarded unit. The app provides a dismissible introduction and shows the ad after the user accepts. |
| iOS Rewarded cancellation | MAX shares a cache per unit and provides no force-clear operation or per-load callback ID. A cancelled request can delay the next load until timeout. Retry later or use another unit. |
| [Privacy forms](./consent.md) | Cancelling the caller leaves an open native form on screen. New requests and presentations wait for the native completion callback. |
| [Banner](./banner.md) | Fluid and collapsible banners are unsupported. The same unit can have up to 16 active or pending-release views in total. |
| [Native layouts](./native-layouts.md) | MAX handles media, privacy controls, taps and impressions. Price, store, video controls, swipe gestures and image request options are unavailable. |
| Native impressions | `Displayed` depends on the MAX impression-level revenue callback. Rendering a view alone cannot establish an impression. |
| Audio | Set `MaxConfiguration.muted` to mute ads. The network SDK controls volume and immersive presentation. |

For rewards with real value, use a [unique transaction ID per presentation](./full-screen.md) and reconcile with server-side records. Client callbacks can be lost after process exit or the callback deadline. Test traffic may omit server-side callbacks.
