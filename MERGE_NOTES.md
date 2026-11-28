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
