# Developing Wordkeep

A Kotlin Multiplatform port of [Markor](https://github.com/gsantner/markor): one Compose Multiplatform UI in `shared/` for Android, iOS and the web (Wasm). `app/` is the Android app.

[README](../README.md) · [Store listing](../store-listing/README.md) · [Web demo](https://markor-five.vercel.app/)

## Quick start

```bash
git clone https://github.com/bernaferrari/markor.git
cd markor
./gradlew :app:installFlavorDefaultDebug
```

## What you need

| Tool | Version | Notes |
| --- | --- | --- |
| JDK | 17 or newer | Bytecode targets 17; CI uses Temurin 21 |
| Gradle | 9.8.1 | Through `./gradlew` |
| Android SDK | Platform 37 | `minSdk` 26 |
| Xcode | Any with iOS 15 SDK or newer | iOS only; deployment target 15.0 |
| Node.js | Optional | Gradle downloads its own for the web build; needed only for Screenshot Studio |

## Run it

| Target | Command |
| --- | --- |
| Android | `./gradlew :app:installFlavorDefaultDebug` |
| iOS | Open `iosApp/iosApp.xcodeproj` in Xcode and press Run (it calls `:shared:embedAndSignAppleFrameworkForXcode`) |
| Web, dev server | `./gradlew :webApp:wasmJsBrowserDevelopmentRun` |
| Web, production build | `./scripts/verify-web-deploy.sh --serve` (builds, checks the dist and serves it) |

## Where things live

| Path | What's there |
| --- | --- |
| `shared/` | All UI, data and logic. `commonMain` plus `androidMain`, `iosMain`, `wasmJsMain`, `jvmMain` |
| `app/` | Android entry point and Glance widgets; flavors `flavorDefault`, `flavorGplay`, `flavorAtest` |
| `app/src/storeCapture/` | Screenshot-only build type that seeds fictional notes |
| `iosApp/` | Xcode project and Swift entry point |
| `webApp/` | Wasm browser entry point, deployed to Vercel |
| `scripts/` | Web deploy and verify scripts, Material Symbols generator |
| `store-listing/` | Play screenshots, listing text and icon layers (`brand/`) |
| `metadata/` | Legacy Markor changelogs and feature graphic |

| Concern | Library |
| --- | --- |
| UI | Compose Multiplatform, Material 3, Material Kolor |
| Storage | Room 3 (KMP) for note metadata, DataStore for preferences |
| DI and navigation | Koin, Navigation 3 |
| Other | Coroutines, Serialization, Coil 3, Glance |

## Before you push

```bash
./gradlew :shared:jvmTest :shared:testAndroidHostTest :app:testFlavorDefaultDebugUnitTest :app:assembleFlavorDefaultDebug
./gradlew :shared:wasmJsBrowserTest :webApp:wasmJsBrowserDistribution
./scripts/verify-web-deploy.sh --skip-build
./gradlew :shared:iosSimulatorArm64Test :shared:linkDebugFrameworkIosSimulatorArm64
```

[tests.yml](../.github/workflows/tests.yml) runs JVM tests, Android host/unit tests and the debug APK build, and iOS simulator tests and framework link on every push and pull request. [deploy-web-vercel.yml](../.github/workflows/deploy-web-vercel.yml) runs Wasm browser tests, verifies the production web bundle, and deploys `main` to production and same-repo PRs to previews. The iOS commands require a Mac.

## Store screenshots and icon

[Screenshot Studio](https://github.com/bernaferrari/screenshot-studio) comes from the `screenshot-studio` package (`npx screenshot-studio …`, run in the repository); `store-listing/` keeps only this app's words, look and captures.

- `storeCapture` is a debug-based build type (`com.bernaferrari.wordkeep.storecapture`). Its `StoreCaptureActivity` seeds a private notebook with fictional notes. Build it with `./gradlew :app:assembleFlavorDefaultStoreCapture`.
- `npx screenshot-studio recapture` builds that APK, captures every size on the capture emulator (`emulator-5578`, never a phone) and exports. Add a locale (`en-US`), `--profile phone`, `--no-build` or `--no-capture`. The scene tour it runs is `store-listing/capture.tour.ts`; `npx screenshot-studio tour --profile phone` runs it alone.
- Export only: `npx screenshot-studio export --locale en-US`. Live editor: `npx screenshot-studio studio`.
- Icons are SVG layers in `store-listing/brand/` (main), `brand/todo`, `quicknote` and `linkbox` (widget variants) and `brand/atest` (the `flavorAtest` icon), listed in `brand/icon.json`. Regenerate every target with `npx screenshot-studio icons`. Don't edit the generated `res/` icons by hand.

## Good to know

- The Gradle project is still named `Markor` and the package is `com.bernaferrari.wordkeep`. Don't rename either: the package is the installed app id.
- `flavorAtest` installs beside the normal app (`com.bernaferrari.wordkeep_test`) with a date-based version code, so you can test without touching your real notes.
- Release builds read optional local signing properties; credentials and keystores stay outside Git. See Google Play release below.
- Notes are plain files in app storage or a shared folder. Test with throwaway notes, and capture only on the disposable emulator.
- Credits: a port of [Markor](https://github.com/gsantner/markor) by Gregor Santner. Licensed under Apache 2.0 ([LICENSE](../LICENSE)).

## Google Play release

See [PLAY_STORE.md](PLAY_STORE.md) for listing preparation and declarations. Release signing is optional for local compilation and is loaded from an ignored root `signing.properties`, or the file named by `WORDKEEP_SIGNING_PROPERTIES`. A signed release requires `storeFile`, `storePassword`, `keyAlias` and `keyPassword`; keep this file and the upload keystore outside Git.

```sh
WORDKEEP_SIGNING_PROPERTIES="$HOME/.local/share/wordkeep/release-signing/signing.properties" ./gradlew :app:bundleFlavorGplayRelease
```

The AAB is written to `app/build/outputs/bundle/flavorGplayRelease/`. Back up the upload keystore and credentials securely. The Play signing key and upload key are separate when using Google Play App Signing.

## Note reliability release gate

Repeatable automated scenarios (run before every release; all use synthetic fixtures, never real notes):

- **Lifecycle survivor test** — two notes created, one edited with a simulated external edit, conflict copy preserved byte-exact, rename, trash and restore into an occupied name, then a fresh repository reopen asserting the exact content of every survivor. Lives in the shared repository lifecycle tests.
- **Failure-injection suites** — per-key throwing storage, corrupted/blank/wrong-shape indexes, malformed trash wrappers with extra files, unreadable notes during asset cleanup, missing export sources: destructive operations must fail closed and user bytes must survive untouched.
- **Cross-tab mutation tests** — real browser Web Locks: a held lock queues the second caller, a cancelled queued caller never blocks a third.
- **Concurrent metadata tests** — real in-memory Room: racing pin/color/archive/label/content writes on one note all survive.

Gradle tasks (run sequentially if memory requires):

```
./gradlew :shared:jvmTest :shared:testAndroidHostTest :app:testFlavorDefaultDebugUnitTest :app:assembleFlavorDefaultDebug --console=plain
./gradlew :shared:wasmJsBrowserTest :webApp:wasmJsBrowserDistribution --console=plain
./scripts/verify-web-deploy.sh --ci --skip-build
./gradlew :shared:iosSimulatorArm64Test :shared:linkDebugFrameworkIosSimulatorArm64 --console=plain
git diff --check
```

### Manual device checklist (cannot be automated)

- Background the app mid-edit with the OS task switcher and reopen: no lost text, no stale conflict.
- Edit the same note in two genuine browser tabs, then refresh one of them: external edit and local draft both survive, conflict resolution behaves.
- Share a note as ZIP, then share the same note again after editing; the recipient must still be able to read the first ZIP's exact bytes.
- Browser storage limits: private browsing / quota-restricted storage must show a readable error on the loading shell, never a permanent spinner.

These gates reduce the risk of data loss; they are not a guarantee the app is free of bugs.
