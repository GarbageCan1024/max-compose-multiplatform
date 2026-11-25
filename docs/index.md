---
layout: home
hero:
  name: MAX CMP
  text: AppLovin MAX for KMP
  tagline: Shared ad APIs for Kotlin and Compose Multiplatform on Android and iOS.
  actions:
    - theme: brand
      text: Get started
      link: /guide/installation
    - theme: alt
      text: Native layouts
      link: /guide/native-layouts
features:
  - title: One shared API
    details: Manage Banner, Interstitial, Rewarded, App Open and Native placements from commonMain.
  - title: Consent before ads
    details: UMP startup gating, privacy options, explicit ATT actions and separate MAX / UMP test controls.
  - title: Host-controlled delivery
    details: Cancellable preloading, Native feed scheduling, mediation diagnostics and revenue callbacks.
---

Current SDK and iOS Gradle plugin release: **{{ sdkVersion }}**.

This SDK supports **Kotlin Multiplatform projects**. Add it to the shared module's `commonMain`; Android and iOS host apps integrate that module. Native assets, clicks and impressions stay under MAX's control.

Start with [installation](./guide/installation), configure the [Android](./guide/android) and [iOS / SPM](./guide/ios) hosts, then [initialize once](./guide/initialization). See [compatibility](./guide/compatibility) for compiler and native SDK versions, and [MAX capabilities and limits](./guide/limitations) for device validation requirements.
