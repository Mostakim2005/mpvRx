# Project Operating Instructions (`AGENTS.md`)
> **Scope:** Repo-specific facts only (inherits universal workflow from global `AGENTS.md` — never duplicate it here).

## 1. Run & Recover (Quickstart for Humans & Low-Quota Models)
* **Cloud Verification (Authoritative):** Push to `origin` (`master`) and check `gh run list --repo Mostakim2005/mpvRx --limit 5 --json databaseId,headSha,status,conclusion,workflowName` *(note: `build.yml` uses `cancel-in-progress`, so wait ~12–18 min for a build before pushing the next commit; pass `--repo Mostakim2005/mpvRx` rather than defaulting to `upstream`)*
* **Local Unit Tests (When JDK/SDK Present):** `./gradlew testStandardDebugUnitTest`
* **Tag Release (Must Match `CHANGELOG.md` & `versionName`):** Commit with subject `chore(release): vX.Y.Z`, then `git tag -a vX.Y.Z -m "Release vX.Y.Z"` and push tag to trigger `.github/workflows/release.yml`
* **If Broken:** Inspect CI logs via `gh run view <run-id> --repo Mostakim2005/mpvRx --log-failed`, run `python scripts/validate-repo.py`, and check Section 5 traps below.

## 2. Repository Identity & Stack
* **Project Name:** mpvRx (`mpvRx`)
* **Verification Mode:** `[GitHub-First (Remote Configured)]` — `https://github.com/Mostakim2005/mpvRx` (forked from `Riteshp2001/mpvRx`), authoritative runners `.github/workflows/build.yml` and `.github/workflows/ci.yml`
* **Runtime / Language:** Kotlin 2.1+, Java 17, Android SDK 36 (minSdk 26, compileSdk 37) + C/C++ JNI (`libmpv`)
* **Framework / Host:** Jetpack Compose + Material 3, Room (`MpvRxDatabase` & `SecureVaultDatabase`), Koin DI, `NanoHTTPD` (`VaultStreamingProxy`)
* **Target OS / Build Output:** Android APK / AAB (`mpvRx-arm64-v8a-vX.Y.Z.apk` via `.github/workflows/release.yml`)
* **Shared Libraries & Local Ports:** None (loopback HTTP range proxy inside `VaultStreamingProxy` for encrypted `MVX1` playback)
* **Integrates With:** `AV Manager` / `Stash` bookmark LAN/USB sync (strictly isolated inside unlocked Primary Secret Vault `.vault/`)

## 3. Verification & Build Commands
*(GitHub Actions `.github/workflows/build.yml` is the authoritative APK/unit-test runner; do not install heavy Android NDK toolchains locally unless needed.)*
* **Ktlint & JVM Unit Tests:** `./gradlew ktlintKotlinScriptCheck testStandardDebugUnitTest --stacktrace --no-daemon`
* **Release APK Build:** `./gradlew assembleStandardRelease -PexperimentalBuild=true -PtargetAbi=arm64-v8a`
* **Structure & Hygiene:** `python scripts/validate-repo.py`

## 4. Repository Layout
* `app/src/main/java/app/gyrolet/mpvrx/` — Core Android application (`ui/player/`, `ui/bookmarks/`, `ui/securefolder/`, `domain/`, `database/`, `repository/`, `preferences/`)
* `app/src/test/java/app/gyrolet/mpvrx/` — JVM unit tests (`UnifiedBookmarkSyncTest.kt`, `VaultIsolationAndControlsUnitTest.kt`, `BookmarkPositionSyncTest.kt`, `RelativeSeekBatcherTest.kt`, `TextNormalizerTest.kt`)
* `scripts/` — `validate-repo.py` and `report-ci-failure.py` (shared Agents Framework CI helpers)
* `.github/workflows/` — `build.yml` (Android build & tests), `ci.yml` (repo hygiene), `release.yml`, `preview.yml`, `mapping.yml`
* `docs/` — `PRODUCT.md` (Intent), `DECISIONS_AND_TRAPS.md` (Choices & Traps), `ARCHITECTURE.md` (Execution), `MUSIC_PLAYER_CUSTOMIZATION.md`

## 5. Critical Trap Warnings (1-Line Pointers)
*(Full rationale and `file :: symbol` anchors live in `docs/DECISIONS_AND_TRAPS.md`.)*
* **Path Normalization:** Never use `java.net.URI` for local file path normalization (non-ASCII/opaque URIs yield null path and crash Room flows); use `PlaybackIdentity.normalizeLocalPath`.
* **Release Workflow Subject:** Release commit subject must match `chore(release): vX.Y.Z` and match `versionName` + `CHANGELOG.md`.
* **Non-Interactive Git:** Always set `GIT_TERMINAL_PROMPT=0` for git commands.
* **Dual-Orientation Android UI Previews:** Always render Portrait and Landscape layouts separately in visual previews (HTML previews stay disposable in `%USERPROFILE%\Downloads\`, never in `docs/`).
* **150ms Native Lock Timeout & Off-Main-Thread Seeks:** Never block Compose/main thread on `nativeLock.lock()`; use `tryLock(150 ms)` and coalesce seeks through `RelativeSeekBatcher`.
* **Hard Vault Segregation (`Normal` vs `Primary` vs `Decoy`):** Never let `AV Manager` sync, JAVID groups, or `.vault/` / `.vault_d/` data leak into Normal Mode or across vault compartments.
