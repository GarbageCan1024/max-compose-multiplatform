# MAX capabilities and limits {#max-capabilities}

| Area | Native SDK boundary |
| --- | --- |
| Rewarded introduction | Uses a MAX Rewarded unit; there is no separate rewarded-interstitial native unit. |
| Full-screen inventory | One ready creative per native unit; pools require distinct configured units. |
| iOS Rewarded cancellation | The native per-unit instance/cache is shared and has no force-clear API. Cancelled results stay isolated; a persistent cancelled cache may require a fresh process or different unit. |
| Banner | Fluid/collapsible inventory has no direct MAX equivalent. Expanded/collapsed callbacks describe creative interaction. Same-unit sibling views defer disposal; the wrapper bounds live/retired instances at 16 per unit. |
| Native | MAX owns media/privacy interaction; provider-specific price/store fields, video playback control, swipe-to-click and image-request options have no portable MAX equivalent. |
| Native display events | Derived from MAX's impression-revenue callback; no callback means no wrapper Displayed event. Rendering never synthesizes an impression. |
| Privacy / targeting | Use MAX privacy, publisher ID, segments, adapter extras and selective initialization. Google-only request switches are not exposed as equivalent MAX settings. |
| Audio | MAX mute is supported; ad volume and immersive presentation belong to the presenting SDK/adapter. |

Validate live fills, adapter-specific interactions, delayed rewards, impression/revenue and server callbacks on your deployed Android/iOS devices. Automated wrapper tests do not substitute for network delivery.
