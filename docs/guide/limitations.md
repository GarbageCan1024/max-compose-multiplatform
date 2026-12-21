# MAX capabilities and limits

| Feature | What to plan for |
| --- | --- |
| [Rewarded introduction](./full-screen.md) | Use a MAX Rewarded unit. Provide a dismissible introduction in the app and show the ad only after the user accepts. |
| Full-screen cache | MAX keeps one ready ad per native ad unit. Use distinct units for a pool of ready ads. |
| iOS Rewarded cancellation | MAX shares the Rewarded instance and cache for each unit. The SDK ignores cancelled results. If MAX keeps returning a cancelled ad, use a different unit or restart the app process. MAX provides no force-clear API. |
| [Banner](./banner.md) | Fluid and collapsible banners are unsupported. Expand and collapse events describe creative interaction. Views sharing an ad unit may be released together. The limit is 16 active and pending-release views per unit. |
| [Native layouts](./native-layouts.md) | MAX owns media, privacy controls, clicks and impressions. The layout API does not expose price, store, video controls, swipe-to-click or image request settings. |
| Native display events | The SDK emits `Displayed` when MAX reports impression revenue. Rendering the view alone does not produce this event. |
| [Publisher settings](./mediation.md) | Configure privacy, publisher ID, segments and selective initialization. Use adapter parameters for network-specific options. |
| Audio | Use `MaxConfiguration.muted` to mute ads. The network SDK or adapter controls volume and immersive presentation. |

Use [diagnostics](./diagnostics.md) to inspect ad responses, revenue and errors. Test traffic may omit revenue and server-side reward callbacks.
