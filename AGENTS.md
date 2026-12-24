# Repository conventions

Use [CONTRIBUTING.md](CONTRIBUTING.md) for builds, checks and releases. Review affected APIs, callers and tests together.

## Module boundaries

| Module | Responsibility |
| --- | --- |
| `max-cmp-core` | Shared APIs, state, scheduling, privacy, telemetry, native MAX bridges and SwiftPM dependencies |
| `max-cmp-compose` | Compose components, native views, layout preview and composition lifecycle |
| `shared` | Compose UI shared by the repository apps |
| `androidApp` and `iosApp` | Platform configuration and app entry points |

Keep Kotlin packages under `dev.garbage.max.cmp`. The Maven group is `io.github.garbagecan1024`. The `:max-cmp-compose` module publishes as `max-cmp`, and `:max-cmp-core` publishes as `max-cmp-core`.

Use the Gradle wrapper, version catalog and checked-in platform configuration. Reuse a compatible local JDK. The root `gradle.properties` defines the SDK version through `VERSION_NAME`.

## SDK behavior

- Keep platform and AppLovin types out of common public APIs. Document Android and iOS capabilities and expose unavailable operations explicitly.
- Initialize MAX once per process. Serialize native operations and callbacks on the main thread. Respect consent and request permissions before loading or showing ads.
- Preserve cancellation, timeouts and callback ownership across retries, background transitions and disposal. Close controllers, leases and sessions when their owners end.
- Let MAX native views handle asset binding, clicks, privacy controls and impressions. Compose visibility alone cannot establish an impression.
- Keep adapter selection, credentials and presentation timing under host control.
- Preserve platform minimums and API compatibility unless the PR explicitly proposes a change. Review ABI baseline updates for public signature changes.

## Changes and checks

- Cover state and lifecycle changes with regression tests. For native dependency changes, regenerate the iOS linkage package and verify the Maven consumer.
- Keep the [English](README.md) and [Chinese](README.zh-CN.md) quick starts and guides in sync. Document current usage and limitations. Keep change history and verification results in the PR. Run `npm run docs:build` after documentation changes.
- Run one-off experiments in a system temporary directory and remove their files on exit. Keep credentials, real ad and device IDs, signing material, local settings, generated binaries and IDE state out of commits.
- Only the repository owner may sign and upload releases from a local machine and approve them in Central Portal. Keep Maven Central credentials and publishing tasks out of GitHub Actions.
