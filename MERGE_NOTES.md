# FAgram Upstream Merge Notes (`631eb5f8` → `6f9e4ae8`, Telegram `13.1.1/7237` → `13.2.2/7303`, Layer 232 → 233)

## 1. Option A: `folders-bottom-bar.patch` → Upstream `feature/folder-tabs-bottom.patch`

Dropped `patches/fa/folders-bottom-bar.patch` and `src/fork/helpers/dialogs/FoldersHelper.kt` in favor of upstream's `patches/feature/folder-tabs-bottom.patch`.

### Behavior Diff Checklist (FAgram `folders-bottom-bar.patch` vs Upstream `folder-tabs-bottom.patch`)

| Aspect | FAgram `folders-bottom-bar.patch` | Upstream `feature/folder-tabs-bottom.patch` | Disposition |
|---|---|---|---|
| **Config key & UI toggle** | `FOLDERS_BAR_POSITION` (`folders_bar_position` int 0/1) in `AppearanceSettingsActivity` | `FOLDER_TABS_AT_BOTTOM` (`folder_tabs_at_bottom` bool) in `DialogsSettingsActivity` | Adopted upstream key + added one-time idempotent migration in `InuConfig.migrateLegacyPrefs()` (`folders_bar_position == 1` → `folder_tabs_at_bottom = true`, deletes legacy key only after `commit()` succeeds). |
| **Active tab indicator** | 32dp rounded pill (`16dp` radii, `tabLineColorKey` at 20% alpha) in `FilterTabsView` when `NonIslandHelper.foldersBar() \|\| MainTabsHelper.isMaterial()` | 3dp underline/topline (`setMd3TabIndicatorBounds`) in non-island mode; 28dp pill at `alpha(31)` otherwise | **Preserved** FAgram's 32dp rounded-pill indicator in `patches/fa/folder-tabs-pill-indicator.patch`. |
| **Bottom divider in island/M3 mode** | Drew a 1dp `Theme.dividerPaint` line at top of `FilterTabsView` | Uses frosted glass blur (`drawBottomBarsBlur`) + `NonIslandHelper.moveFilterTabBarToBottom()` top divider in classic mode + `inu_checkUi_tabsDivider()` in `MainTabsActivity` | Adopted upstream (integrates cleanly with `bottom-tabs-hide-on-scroll` and glass blur). |
| **Padding, FAB, & Bulletin offsets** | `FoldersHelper.bottomSlotPx()`, `barHeightDp()`, `DialogsFabHelper.floatingButtonOffset()`, `MainTabsHelper.resolveBulletinContainer()` | Native `DialogsActivity` layout/padding/translation + `MainTabsActivityController.inu_onBottomFilterTabsChanged()` + `clipBlurCaptureToScrolledContent()` | Adopted upstream (natively supports `bottom-tabs-hide-on-scroll`, hidden main tabs, and non-island mode). |

#### Manual Test Step for `InuConfig.migrateLegacyPrefs()`
1. Install or run an existing FAgram build with Folder Bar Position set to **Bottom** (`folders_bar_position = 1` in `inugram.xml` SharedPreferences) and no `folder_tabs_at_bottom` key.
2. Upgrade to this build and launch the app; verify folder tabs remain at the bottom (`folder_tabs_at_bottom = true`) and `folders_bar_position` is removed from `inugram.xml`.
3. Re-launch the app and verify the migration is idempotent (no errors, setting stays `true`); then toggle **Folder tabs at bottom** off in Dialogs Settings, re-launch again, and confirm the off state persists.

---

## 2. Per-Patch Rebase & Conflict Log (`patches/fa/`)

1. **`branding.patch`** — Clean. (FAgram `applicationId = "xie.fa.gram"` + `.beta`, `accountType = "xie.fa.gram"`, `google-services.json`, `FAgram` strings across 8 locales).
2. **`disable-ads.patch`** — Clean.
3. **`local-premium.patch`** — **Conflicted** in `UserConfig.java:19` (upstream added `import java.util.ArrayList;`). Resolved by placing `import desu.inugram.InuConfig;` after `TL_account`.
4. **`folder-tabs-pill-indicator.patch`** *(new)* — Preserves FAgram's 32dp rounded-pill active tab indicator in `FilterTabsView.java` on top of upstream `feature/folder-tabs-bottom.patch`.
5. **`online-status-indicator.patch`** — **Conflicted** in `ChatMessageCell.java` (upstream added `if (isCompactMode())` for inline compact name avatars). Ported `StatusIndicatorHelper.getOnlineColor(...)` dot positioning to use `avatarImage.getImageX() + avatarImage.getImageWidth() - dp(7)` and `avatarImage.getImageY() + avatarImage.getImageHeight() - dp(7)` so it works in both compact and standard modes.
6. **`lastfm-now-playing.patch`** — **Conflicted** in `TMessagesProj/build.gradle` (upstream bumped Firebase BoM 34.19.0, added `firebase-pnv`, `aidl true`, `hiddenapibypass`). Preserved all upstream build changes and re-added `androidx.security:security-crypto:1.1.0-alpha06` + `LASTFM_API_KEY` `buildConfigField`.
7. **`local-folders.patch`** — **Conflicted** in:
   - `DatabaseMigrationHelper.java` & `MessagesStorage.java`: Telegram 13.2.2 bumped `LAST_DB_VERSION` 179 → 181 (`widget_state` / `widget_heights`). Kept `LAST_DB_VERSION = 181` untouched and moved `dialog_filter` `type` / `local` column `ALTER TABLE` migration into `InuDatabaseHelper` (v2 → v3, runs before `loadDialogFilters()`), preserving both fresh installs (`CREATE TABLE dialog_filter`) and existing FAgram 180 → 181 DB upgrades.
   - `MessagesStorage.java`: Adapted both `REPLACE INTO dialog_filter` sites to Telegram 13.2.2's `entitiesBuffer` serialization.
   - `FolderBottomSheet.java` & `FiltersSetupActivity.java`: Updated import anchors and `sendDialogFiltersOrder` indentation.
8. **`icon-branding.patch`** — Clean.
9. **`bot-webview-container-npe.patch`** — Clean.
10. **`clickable-bio-links.patch`** — Clean.
11. **`update-version-comparison.patch`** — Clean.
12. **`members-filter.patch`** — **Conflicted** in `ProfileActivity.java:347` (upstream already imports `ProfileHelper` via `profile-menu.patch`). Dropped duplicate import hunk; all functional hunks applied cleanly.
13. **`unlimited-pinned-chats.patch`** — Clean, plus updated `DialogsAdapter.ItemInternal.pinned` to recognize local pins (`LocalPinHelper.isFilterLocalPin` / `isLocalPin`) so upstream's new `feature/cross-account-chats.patch` (`inu_addExtraEntries()`) inserts cross-account chats after locally pinned chats rather than between server and local pins. Audited against `DialogsAdapter.java`, `DialogCell.java`, `DialogsActivity.java`, and `feature/folder-tabs-bottom.patch`.
14. **`always-show-downloads-button.patch`** — **Conflicted** in `DownloadProgressIcon.java:53` (upstream added `@Override public void updateColors()`). Re-applied constructor frame init, `update(...)`, and listener/progress logic cleanly.
15. **`anti-screenshot-notification.patch`** — Clean.
16. **`anti-disappearing-media.patch`** — Clean.
17. **`bypass-content-restrictions.patch`** — **Conflicted** in `ChatActivity.java` (`OPTION_REPLY` moved `noforwards` check inside chat permission `if`, and `URLSpanMono` context shifted). Ported both `MessageObject.inu_isNoForwards(...)` guards cleanly.
18. **`bypass-channel-restrictions.patch`** — **Conflicted** in:
    - `MessageObject.java`: `hasInlineBotButtons()` added `!linksHidden && `. Kept `!linksHidden &&` with `!inu_isRestrictedMessage()`.
    - `TranslateController.java`: added `!(MessageObject.getMedia(messageObject) instanceof TLRPC.TL_messageMediaWidget) &&`. Kept widget check with `!MessageObject.inu_isRestrictedMessage(messageObject)`.
    - `ChatMessageCell.java`: added `!messageObject.linksHidden &&` and merged `reactionsLayoutInBubble` caption offset branches. Updated all remaining `!messageObject.isRestrictedMessage` checks to `!MessageObject.inu_isRestrictedMessage(messageObject)`.
19. **`quote-sqlite-linker-script.patch`** *(new, last in `patches/fa/series`)* — Quotes `"INPUT(\"${stockLib.absolutePath}\")\n"` in `TMessagesProj_App/build.gradle` so `cargo-ndk` / `ld.lld` works when the repo path contains spaces. **Upstream bug to report** in Inugram's `patches/feature/plugins.patch`.

---

## 3. Task 1: Last.fm Diagnosis, Fixes & Unit Tests

### Root Causes Found
1. **Local builds had empty `BuildConfig.LASTFM_API_KEY` + personal-key fallback gap**: `LastFmStorage.resolveApiKey()` only used `personalApiKey` when `isSelf == true`, so when `BuildConfig.LASTFM_API_KEY` was empty (local build without `LASTFM_API_KEY` env / `local.properties`), viewing another user's profile failed with `"No Last.fm API key available"` even if a personal API key was configured. Additionally, `TMessagesProj/build.gradle` read `local.properties` / `System.getenv("LASTFM_API_KEY")` directly instead of using Gradle `providers.fileContents(...)` / `providers.environmentVariable(...)`, which can go stale with `org.gradle.configuration-cache=true`.
2. **Bio sync silently dropped when `userFull == null`**: `LastFmBioSyncHelper.syncNow()` returned early if `messagesController.getUserFull(clientUserId) == null` without requesting `loadFullUser(...)` + waiting for `userInfoDidLoad`.
3. **15s polling blocked by 15s API cache**: `NowPlayingCardView.pollRunnable` called `fetchTrack(false)` every `15_000L` ms against a `15_000L` ms `CACHE_TTL_MS` in `LastFmApiClient`, so timer jitter (`now - cached.timestamp < 15_000L`) could skip polls; `LastFmApiClient` also cached `null` failures for 15s and settings edits didn't clear the cache.
4. **Profile UI didn't refresh Last.fm row on bio/settings changes**: `ProfileActivity.DiffCallback.areContentsTheSame()` didn't check `inu_lastFmUsername` changes, `ProfileActivity.onResume()` didn't recompute `inu_lastFmUsername` on self profile, and `InuSettingsActivity` dropped `currentAccount` when opening `UserProfileSettingsActivity`.

### Fixes Applied
- Extracted pure-JVM bio-tag, URL/User-Agent, key-resolution, and JSON response parsing into `src/core/src/main/kotlin/desu/inugram/core/lastfm/LastFmCore.kt` with 13 unit tests in `src/core/src/test/kotlin/desu/inugram/core/lastfm/LastFmCoreTest.kt`.
- Wired `LastFmCore` into `LastFmStorage`, `LastFmApiClient` (added `forceRefresh`, `clearCache()`, no negative caching, structured `ApiError` handling), `LastFmBioSyncHelper` (`loadFullUser` + one-shot `userInfoDidLoad` retry), `ProfileHelper`, `NowPlayingCardView`, and `InuSettingsActivity`.
- Updated `fa__lastfm-now-playing` (`TMessagesProj/build.gradle` configuration-cache-safe `providers` + `ProfileActivity.java` `DiffCallback`/`userInfoDidLoad`/`onResume` refresh).
- Added `Log.d("FAgramLastFm", ...)` trace logging (no secrets) across all stages.

---

## 4. Task 2: Inugram Branding Audit & Classification

### (a) User-Visible / External → Replaced with FAgram
| Location | Before | After |
|---|---|---|
| `src/res-app/values*/strings_fa.xml` (`InuSettingNotFound`, 6 locales) | `"Inugram"` | `"FAgram"` |
| `src/res-app/values-{ru,uk,tr,ja,zh-rCN}/strings_fa.xml` (`InuWhatsNewDisabledInfo`, 5 locales) | `"Inugram"` | `"FAgram"` |
| `src/res-app/values*/strings_fa.xml` (`InuPluginsErrorApiVersion`, 6 locales) | `"Inugram"` | `"FAgram"` |
| `src/res-app/values/strings_fa.xml` (`InuExtraDebugLogs`) | `"[Inu] Extra debug logs"` | `"[FAgram] Extra debug logs"` |
| `src/fork/helpers/LogsHelper.kt` | `"inugram-log.txt"`, `"inugram-logs.zip"` | `"fagram-log.txt"`, `"fagram-logs.zip"` |
| `src/fork/helpers/CrashReporter.kt` | `"inugram-heap-dump-"`, `"inugram-crash.log"`, `"inugram-heap-dump.hprof"` | `"fagram-heap-dump-"`, `"fagram-crash.log"`, `"fagram-heap-dump.hprof"` |
| `src/fork/helpers/plugins/platform/PluginXposed.kt` | `"xposed: Inugram is in LSPosed scope..."` | `"xposed: FAgram is in LSPosed scope..."` |
| `src/fork/helpers/cloud/SettingsBackupHelper.kt` & `ChatHelper.kt` | `".inu-settings.json"` | `".fagram-settings.json"` (still imports legacy `.inu-settings.json`) |
| `src/fork/ui/settings/PasscodeSettingsActivity.kt` & `PasscodeHelper.kt` | `"https://t.me/inusettings/..."` | `"https://t.me/fasettings/..."` (still accepts legacy `inusettings` host) |
| `README.md` | `# Inugram` | `# FAgram` (credits upstream Inugram patchset) |

### (b) Internal / Protocol / Upgrade-Compat / Legal Attribution → Kept
- `InuAboutDescription` (all locales) — legally/properly credits upstream Inugram patchset.
- Internal Kotlin/Java/JNI/Rust package `desu.inugram.*`, class/method/field/resource names (`InuConfig`, `InuHooks`, `inu_*`, `R.string.Inu*`, `R.drawable.inu_*`, Manifest component names `desu.inugram.*`) — avoids upstream patch conflicts.
- SharedPreferences (`"inugram"`, `"inugram_hidden"`, `"inugram_passcode"`, `"inugram_notifications"`, `"inugram_wallet"`, `"inugram_packless_stickers"`) & `PluginFs.STORE = "inugram_plugins"` — preserves existing user settings/plugins across upgrades.
- Internal Intent actions (`desu.inugram.RELOAD_THEME`, `desu.inugram.action.*`, `desu.inugram.plugins.DEV`, `desu.inugram.helpers.update.ApkInstaller.STATUS`), `InuHooks` legacy `"Inugram"` → `"FAgram"` download-dir migration, and `UpdateHelper.APK_RE` `^(?:inugram|fagram)-...`.
- `@inugram/cli` & `@inugram/plugin-types` SDK packages (plugin ecosystem compatibility; root `package.json` `"name"` is already `"fagram"`).
- Firebase `google-services.json` (`inugram-5dcad`) with `package_name` `xie.fa.gram` / `xie.fa.gram.beta` in `patches/fa/branding.patch`.

---

## 5. Task 3: Client Identity, Configurable `TG_APP_ID`/`TG_APP_HASH`, `isBetaApp()` Audit, & `google-services.json` Analysis

### `patches/fa/client-identity.patch` (after `branding.patch` in `patches/fa/series`)
- `TMessagesProj/build.gradle`: Reads `tg.app_id` / `tg.app_hash` from `worktree/local.properties` or `TG_APP_ID` / `TG_APP_HASH` env vars via configuration-cache-safe `providers.fileContents` / `providers.environmentVariable`. Local debug builds fall back to `24432768` / `081555aafce571f3e4c4b3f9fe653dc1`; release builds and CI (`CI=true`) fail fast with a `GradleException` if unset or invalid.
- `BuildVars.java`: Wires `APP_ID = BuildConfig.TG_APP_ID` and `APP_HASH = BuildConfig.TG_APP_HASH`; updates `isBetaApp()` to `"xie.fa.gram.beta"`.
- `SessionsActivity.java`: Updates `createLocalSession()` placeholder `session.app_name` from `"Telegram Android"` to `"FAgram"` (keeping `ConnectionsManager.java` `app_version` format untouched).

### `isBetaApp()` Call-Site Audit (all 6 call sites in `TMessagesProj`, 0 in `src/`)
1. `BuildVars.java:68`: `useInvoiceBilling()` → `... || isBetaApp() && false || ...` (dead/short-circuited `false`, no effect).
2. `MessagesController.java:23708`: `getRestrictionReason()` → `(!isStandaloneBuild() && !isBetaApp() || DEBUG_PRIVATE_VERSION)` (bypasses Play Store restriction filtering on beta builds, matching `DEBUG_PRIVATE_VERSION`).
3. `MessagesController.java:23728`: `isSensitiveContent()` → same benign beta-build check.
4. `MessageObject.java:672`: `isRestrictedMessage()` → same benign beta-build check.
5. `MessageObject.java:689`: `isRestrictedMessage()` → same benign beta-build check.
6. `TONIntroActivity.java:121`: `allowTopUp()` → enables TON top-up button on beta builds alongside standalone/Huawei builds (benign).

### `google-services.json` (`inugram-5dcad`) Ownership & FCM Implications
- `project_id: "inugram-5dcad"` (`project_number: "1058545853294"`) comes from upstream Inugram's `patches/misc/build-support.patch`. `patches/fa/branding.patch` only changed `package_name` to `xie.fa.gram` and `xie.fa.gram.beta`.
- **Implication for FCM:** FCM push registration requires the APK's `applicationId` and signing SHA-1/SHA-256 to match an Android OAuth/app entry in the Firebase project (`inugram-5dcad`) whose credentials are in `google-services.json`. Because FAgram uses Inugram's `inugram-5dcad` project without owning that Firebase console, FCM token registration / push delivery on `xie.fa.gram` may fail or be rejected unless FAgram registers its own Firebase project and replaces `google-services.json` (in `patches/fa/branding.patch`).

### Pre-Ship Test Checklist (Device Required)
1. Test login persistence and existing session behavior on a **secondary account** before shipping a new `TG_APP_ID`.
2. Open **Settings → Devices / Sessions** and confirm the app appears as `FAgram`.
3. Verify **FCM push notifications** arrive while the app is backgrounded/closed.
4. Verify **Last.fm** Now Playing card and **in-app update checker** still work.
