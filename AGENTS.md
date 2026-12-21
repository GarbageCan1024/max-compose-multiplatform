# Repository collaboration guide

Use these conventions for issues and pull requests. Quick setup lives in [README.md](README.md) and [README.zh-CN.md](README.zh-CN.md); complete English and Chinese integration guides live in `docs/guide` and `docs/zh/guide`. Source-build checks and maintainer release procedures live in [CONTRIBUTING.md](CONTRIBUTING.md).

## Module ownership

- `max-cmp-core`: shared public APIs, state, scheduling, privacy, telemetry, native MAX bridges and Kotlin SwiftPM dependencies.
- `max-cmp-compose`: Compose integration, embedded native views, layout preview and composition lifecycle.
- `shared`: shared Compose app; `androidApp` and `iosApp`: platform hosts.
- Keep SDK packages and Maven coordinates under `dev.garbage.max.cmp`.
- The root `gradle.properties` `VERSION_NAME` is the sole SDK version source. Run `syncVersion` after changing it and `checkVersionConsistency` before publishing; application build numbers are maintained independently.

## Implementation conventions

- Read the affected APIs, callers and tests before changing behavior. Keep PRs focused on the reported problem.
- Use the version catalog, Gradle wrapper and checked-in platform configuration as the source of truth for build versions and deployment targets. Do not duplicate version lists in this file or provision another JDK when a compatible local installation exists.
- Keep AppLovin and platform-specific types out of common public APIs. Support Android and iOS explicitly; report unavailable capabilities rather than inventing provider equivalence.
- Initialize MAX once per process and serialize native operations/callbacks on the main thread. Respect consent and request-admission checks before loading or presenting ads.
- Preserve cancellation, timeout and callback ownership across retries, background transitions and disposal. Close owned controllers, leases and sessions when their owners end.
- Keep Native asset binding, clicks, privacy interaction and impression tracking in the MAX native view. Do not synthesize impressions from Compose visibility.
- Consuming apps own their mediation adapters, credentials and presentation timing. Document host configuration when an API depends on it.
- Keep MAX and UMP pins in the version catalog. Regenerate the included app's Kotlin linkage package after dependency changes and verify that the isolated Maven consumer inherits both packages from the SDK.
- Preserve existing platform minimums and public compatibility unless the PR explicitly proposes a change. Update Kotlin ABI baselines intentionally when public signatures change.

## Pull requests

- Explain the observable behavior, implementation and relevant validation. Distinguish automated coverage from checks requiring physical devices or live networks.
- Add meaningful regression coverage for changed state/lifecycle behavior. Run the checks relevant to affected modules from the contribution guide.
- Run one-off experiments in a system temporary directory outside the checkout. Remove temporary scripts, consumer projects, local test repositories and logs after use, including on failure.
- Update matching English and Chinese documentation pages when setup, defaults, public APIs or limitations change; keep both README quick starts aligned. Examples must match actual signatures and ownership rules. Site SDK versions use `{{ sdkVersion }}` and are rendered from root `VERSION_NAME`, including inside code fences. Run `npm run docs:build` for content, navigation or documentation configuration changes.
- Never commit real SDK keys, device identifiers, credentials, signing material, local configuration, generated binaries or IDE state.
- Do not publish artifacts, create releases or upload credentials as part of a PR. The repository owner controls releases through the protected release workflow.
