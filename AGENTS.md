# Repository conventions

See [CONTRIBUTING.md](CONTRIBUTING.md) for source builds, checks and releases. Keep changes focused and review the affected APIs, callers and tests together.

## Module boundaries

| Module | Responsibility |
| --- | --- |
| `max-cmp-core` | Shared APIs, state, scheduling, privacy, telemetry, native MAX bridges and SwiftPM dependencies |
| `max-cmp-compose` | Compose components, native views, layout preview and composition lifecycle |
| `shared` | Compose UI shared by the repository apps |
| `androidApp` and `iosApp` | Platform configuration and app entry points |

Keep SDK packages and Maven coordinates under `dev.garbage.max.cmp`. Use the Gradle wrapper, version catalog and checked-in platform configuration. Reuse a compatible local JDK. The root `gradle.properties` defines the SDK version through `VERSION_NAME`.

## SDK behavior

- Keep platform and AppLovin types out of common public APIs. Document Android and iOS capabilities and expose unavailable operations explicitly.
- Initialize MAX once per process. Serialize native operations and callbacks on the main thread. Respect consent and request permissions before loading or showing ads.
- Preserve cancellation, timeouts and callback ownership across retries, background transitions and disposal. Close controllers, leases and sessions when their owners end.
- Let MAX native views handle asset binding, clicks, privacy controls and impressions. Compose visibility alone cannot establish an impression.
- Keep adapter selection, credentials and presentation timing under host control.
- Preserve platform minimums and API compatibility unless the PR explicitly proposes a change. Review ABI baseline updates for public signature changes.

## Changes and checks

- Add regression coverage for state and lifecycle changes. Follow the relevant checks in the contribution guide, including linkage regeneration and Maven consumer verification for native dependency changes.
- Keep [English](README.md) and [Chinese](README.zh-CN.md) quick starts and both guide directories aligned. Document current behavior, setup and limitations. Put change history and validation results in the PR. Use `{{ sdkVersion }}` throughout site Markdown and run `npm run docs:build` for documentation changes.
- Run one-off experiments in a system temporary directory and remove their files on exit. Keep credentials, real ad and device IDs, signing material, local settings, generated binaries and IDE state out of commits.
- Leave releases and artifact uploads to the repository owner through the protected release workflow.
