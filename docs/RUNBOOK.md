# Operations Runbook & CLI Guide (`RUNBOOK.md`)
Milestone operations guide so humans and low-quota models can build, verify, release, and install **mpvRx** reliably.

## 1. Quickstart Commands
* **Repo & Anchor Check:** `python scripts/validate-repo.py`
* **Health Check (Human):** `.\doctor.bat`
* **Health Check (JSON):** `.\doctor.bat --json`
* **Smoke Test:** `.\doctor.bat --smoke`
* **Cloud CI Watch:** `gh run list --repo Mostakim2005/mpvRx --limit 5`
* **Release Tag Push:** Commit with `chore(release): vX.Y.Z` after updating `app/build.gradle.kts` and `CHANGELOG.md`, then push annotated tag `vX.Y.Z`

## 2. Cloud Build & Release Pipeline
*Verification uses GitHub Actions (`--repo Mostakim2005/mpvRx`) rather than heavy local Android NDK installs.*

| Workflow | Trigger | Purpose | Command / Check |
| :--- | :--- | :--- | :--- |
| `.github/workflows/ci.yml` | Push / PR | Repo hygiene, UTF-8 no-BOM, JSON, symbol anchors | `gh run list --repo Mostakim2005/mpvRx --workflow=ci.yml --limit 5` |
| `.github/workflows/build.yml` | Push / PR | Runs `ktlintKotlinScriptCheck`, JVM unit tests, standard `arm64-v8a` APK | `gh run watch <run-id> --repo Mostakim2005/mpvRx --exit-status` |
| `.github/workflows/release.yml` | Tag `vX.Y.Z` / manual | Validates `versionName` + `CHANGELOG.md`, builds & signs release APK, publishes GitHub Release | `gh release view vX.Y.Z --repo Mostakim2005/mpvRx` |

## 3. Targeted Test & Smoke Matrix
| Feature / Area | Targeted JVM Unit Test (`./gradlew testStandardDebugUnitTest --tests ...`) | 1-Line Smoke Check |
| :--- | :--- | :--- |
| Repo Hygiene & Symbol Anchors | `python scripts/validate-repo.py` | `.\doctor.bat --smoke` |
| Vault Isolation, Paths & Restore Fallback | `*SecureSessionAndPathTest` | `git grep resolveRestoreTargetWithFallback` |
| Bracketed `[VIDEO_ID]` Matching & Catalog Dedupe | `*JavidFilenameMatcherTest` | `git grep JavidFilenameMatcher` |
| AV Manager Sync, Oshash & Consolidation | `*UnifiedBookmarkSyncTest` | `git grep consolidateDuplicateJvidGroupsInDb` |
| Portrait Split Cap, Decoy & Quick-Seek Intervals | `*VaultIsolationAndControlsUnitTest` | `git grep QUICK_SEEK_STEPS` |
| Chapter-Style Bookmark Sync & Unicode Search | `*BookmarkPositionSyncTest`, `*TextNormalizerTest` | `git grep normalizeForSearch` |

## 4. Diagnostics & Device Install
* **Diagnostic Report:** Run `.\doctor.bat --report` to save a Markdown report to `%USERPROFILE%\Downloads\`.
* **Wireless Phone Reconnect:** `python "%USERPROFILE%\.agent-framework\skills\android-wireless\scripts\adb_wireless.py" connect --json` *(or follow paired mDNS port via `adb mdns services`)*.
* **Install Release APK Over ADB:** `gh release download vX.Y.Z --repo Mostakim2005/mpvRx -p "*arm64-v8a*.apk" -D "%USERPROFILE%\Downloads"` followed by `adb -s <serial> install -r "<apk-path>"`.

## 5. Common Failures & Exact Fixes
| Symptom / Error | Likely Cause | Exact Fix |
| :--- | :--- | :--- |
| `gh` targets upstream `Riteshp2001/mpvRx` | Upstream remote exists in git config | Always pass `--repo Mostakim2005/mpvRx` |
| Release workflow rejects push/tag | `versionName` or `CHANGELOG.md` heading mismatch | Match `versionName = "X.Y.Z"` in `app/build.gradle.kts` and `## X.Y.Z` in `CHANGELOG.md` |
| `CI/CD Build` shows cancelled on `master` | `build.yml` uses `cancel-in-progress: true` | Wait ~12–18 min for active run completion before pushing the next commit |
| Wireless ADB shows no devices | Phone re-randomized TLS port | Run `adb_wireless.py connect --json` (uses `adb mdns services`) or pass `--port <NEW_PORT>` |
