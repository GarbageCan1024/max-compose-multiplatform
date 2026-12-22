# MAX capabilities and limits

| Feature | What to plan for |
| --- | --- |
| [Rewarded introduction](./full-screen.md) | Use a MAX Rewarded unit. Provide a dismissible introduction in the app and show the ad only after the user accepts. |
| Full-screen cache | MAX keeps one ready ad per native ad unit. Use distinct units for a pool of ready ads. |
| iOS Rewarded cancellation | MAX shares an instance and cache per unit. It exposes no force-clear API or per-load callback ID. If a cancelled request never completes, a new load waits for consecutive idle checks and then a fresh MAX request-start signal. This wait counts towards the load timeout. If MAX stays busy or holds the cancelled ad, retry later or use another unit. |
| [Privacy forms](./consent.md) | Cancelling a coroutine cannot dismiss a form handed to the native SDK. If completion never arrives, ad requests and further presentations remain blocked for that session. |
| [Banner](./banner.md) | Fluid and collapsible banners are unsupported. Expand and collapse events describe creative interaction. Views sharing an ad unit may be released together. The limit is 16 active and pending-release views per unit. |
| [Native layouts](./native-layouts.md) | MAX owns media, privacy controls, clicks and impressions. The layout API does not expose price, store, video controls, swipe-to-click or image request settings. |
| Native display events | The SDK emits `Displayed` when MAX reports impression revenue. Rendering the view alone does not produce this event. |
| [Publisher settings](./mediation.md) | Configure privacy, publisher ID, segments and selective initialization. Use adapter parameters for network-specific options. |
| Audio | Use `MaxConfiguration.muted` to mute ads. The network SDK or adapter controls volume and immersive presentation. |

On iOS, if a previously unseen creative arrives after a new Rewarded request has started, MAX provides no request ID to prove which load produced it. For rewards with real value, use a [unique transaction ID per presentation](./full-screen.md) and reconcile grants with server-side records.

On each target network, test two consecutive rewarded presentations on Android and iOS. Include a background transition and a refill after dismissal. Match each reward and revenue event to its original transaction and check for duplicates. Client callbacks can be lost if the process exits or the [callback window](./full-screen.md) expires. Verify server-side delivery separately.

Use [diagnostics](./diagnostics.md) to inspect ad responses, revenue and errors. Test traffic may omit revenue and server-side reward callbacks.
