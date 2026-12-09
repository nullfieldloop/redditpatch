# redditpatch — Implementation Plan

Morphe patch bundle for the official Reddit Android app (`com.reddit.frontpage` `2026.49.0`, `versionCode 2649050`, `minSdk 32`) making it look and behave as close to **RIF is fun** as possible: ad-free, compact/classic density, minimal bottom bar, no autoplay, stripped tracking/clutter, and RIF-style UX.

Compatible with **Morphe Manager v2.10.2+** and **`morphe-desktop` CLI**, following the Gradle/extension conventions of `rifpatch`.

---

## 1. Target Package & Bundle Notes

- **Target APKM**: `com.reddit.frontpage_2026.49.0-2649050` (APKMirror bundle, ~79 MB compressed).
- **Structure**:
  - `base.apk` (107 MB, 11 DEX files, 101,563 classes, 0 `.so` files — mostly Kotlin + Jetpack Compose with readable `com.reddit.*` package/class names).
  - 3 ABI splits (`arm64_v8a`, `armeabi_v7a`, `x86_64`), 6 DPI splits (`120`–`480dpi`), 23 language splits.
- **Morphe Compatibility**:
  - Morphe Manager / `morphe-desktop` can consume `.apkm` bundles directly (or a merged universal APK via APKEditor if a specific CLI version requires a single APK).
  - Never commit `.apk`, `.apkm`, `.mpp`, or keystores to the repo.

---

## 2. Prioritized Patch Roadmap

### Phase 0 — Project Scaffold & Core Infrastructure
1. **Gradle & Morphe Bundle Setup** (modeled on `rifpatch`):
   - `app.morphe.patches` `2.1.1`, `:patches`, `:patches:stub`, `:extensions` (`app.morphe.extension`).
   - `.gitignore`, GPLv3 `LICENSE`, `AGENTS.md`, `patches-list.json` generation, and CI checks (`:patches:buildAndroid`, `:patches:checkStringResources`, `:patches:generatePatchesList`, `:patches:test`).
2. **Morphe Settings & Shared Extension**:
   - In-app settings hook (or Morphe preference bridge) + shared helper utilities for boolean/string patch options.
3. **Clone / Renamed App (`Change app name`, opt-in in Morphe, `default = false`)**:
   - Independent `package-name` (default `com.reddit.frontpage.rif`, or empty to update in place) and `app-name` (default `Reddit (RIF)`) options selectable in Morphe Manager / CLI, matching `rifpatch`.
   - Rewrite `AndroidManifest.xml` package, `ContentProvider` authorities, custom permissions, `FileProvider` references, and runtime `Uri.parse` / `Uri.Builder.authority` / `UriMatcher.addURI` calls so there are no install-time authority conflicts with stock `com.reddit.frontpage`.

### Phase 1 — Ad-Free, Anti-Tracking & Persistent Anonymous Mode (Highest Priority)
1. **Hide Feed & General Ads**:
   - Hook `com.reddit.ads.*` / `AdPost*` / `FeedAd*` / `Promoted*` models & feed adapters to strip promoted posts from Home, Popular, All, and subreddit feeds.
2. **Hide Comment Ads**:
   - Hook `com.reddit.comments.elements.commentad.CommentAdViewModel` and `com.reddit.ads.conversation.*` to remove in-thread comment ads.
3. **Sanitize Share Links**:
   - Hook `com.reddit.sharing.custom.url.ShareLinkFactory` (`getShortUrl` / `generateShareLink`) to strip tracking query parameters (`?utm_*`, `?share_id`, `/s/...` redirect wrappers) and output clean canonical `reddit.com` URLs.
4. **Disable Telemetry & Analytics Noise**:
   - Gate ad/tracking analytics dispatchers (`com.reddit.ads.analytics.*`, startup tracking opt-in prompts) without breaking core auth or feed loading.
5. **Disable Trackers (Attribution, Referrer & Third-Party Tracking SDKs)**:
   - Strip/neutralize third-party & first-party trackers (ad attribution, install referrer, Branch/AppsFlyer/Firebase analytics uploaders, and outbound click-tracking beacons) without breaking login or feed loading.
6. **Persistent Anonymous (Incognito) Browsing + Quick Toggle**:
   - **Stay on until turned off**: Hook `RedditSessionManager` (`afterEnterIncognitoSessionMode`, session expiry/resume handlers) and `RedditAccountDataHelper` (`removeIncognitoAccount`) so Anonymous/Incognito mode never auto-exits on backgrounding, timeout, or app restart — it stays active until explicitly toggled off.
   - **One-tap Quick Toggle**: Surface a direct Anonymous/Incognito toggle button in the top bar / main header (or configurable quick-action slot) wired directly to `RedditSessionManager` / `AccountPickerViewModel.onIncognitoToggled`, avoiding the multi-step Profile → Account Switcher flow.

### Phase 2 — Minimal Navigation, `r/all` & Clutter Removal
1. **Minimal Bottom Bar (RIF-style)**:
   - Hook `com.reddit.widget.bottomnav.*` / tab eligibility (`GamesBottomNavVariant`, `GamesTabEligibilityServiceImpl`, `com.reddit.answers.*`, `Chat`, `Create`, `Discover`) with configurable options to hide Games, Answers, Chat, Create, and Discover tabs — keeping a minimal bar (e.g., Home + Inbox, or user-selected tabs).
2. **Hide Clutter & Upsells**:
   - Suppress streak/achievement popups (`com.reddit.achievements.navbar.StreakPopupsViewModel`), screenshot share banners, Premium upsells, "Recently Visited" / recommended communities clutter (`CommunityDrawerRecentlyVisitedDelegate`), and in-feed recommendation carousels.
3. **Restore / Surface `r/all` Feed (High Priority)**:
   - Ensure `r/all` is always directly accessible from the feed switcher / community drawer without being hidden or buried behind Popular/Discover.

### Phase 2b — In-App Morphe Settings & Crash/Exception Log Viewer
1. **In-App Morphe Settings Menu**:
   - Surface a `redditpatch` / Morphe settings entry inside Reddit's Settings screen so runtime-toggleable patches can be configured without repatching.
2. **Crash & Exception Log Viewer**:
   - Capture uncaught crashes and extension exceptions locally and expose a viewer/export screen inside Morphe Settings (matching `rifpatch`).

### Phase 3 — Compact / Classic Density, No Autoplay & RIF Navigation Flow
1. **Disable Video & GIF Autoplay by Default**:
   - Hook `RedditDataSaverModeSettings` / `VideoAutoPlaySettingsFlag` / `AutoplayVideoPreviewsOption` / `RedditVideoAutoplayPrefsTrackerVisibilityDelegate` so video and animated image previews never autoplay unless explicitly enabled.
2. **Compact / Classic Feed Density**:
   - Force classic/compact feed view mode as default, tighten card/row spacing and thumbnail presentation where feasible in Compose/View feed items, and remove oversized media/poll/live-card chrome.
3. **Disable Refresh on Back-to-Exit**:
   - Prevent pressing Back from scrolling to the top or triggering a feed refresh when navigating back / exiting (`BottomNavBackExitVariant`, home pager back-press handlers).
4. **Disable Feed Auto-Refresh**:
   - Prevent automatic feed refresh / scroll-position reset when resuming the app from background or switching tabs.
5. **RIF-Style Forward Button**:
   - Record the screen/state popped on Back navigation and expose a RIF-style Forward button to jump back to where you were.

### Phase 4 — RIF-Style UX Polish & Feed Hygiene
1. **Open Links Externally**:
   - Hook `CustomTabNavigationHelper` / `OpenLinksUserSettingsBottomSheet*` to prefer external browser (or user's default handler) instead of Reddit's in-app browser.
2. **Hide "Recommended / Similar to" Feed Injections**:
   - Strip non-subscribed community recommendation cards from Home feeds (separate from ads).
3. **Remove Image Attribution Watermark & Hide Screenshot Share Popup**:
   - Save/download images cleanly without Reddit's attribution banner and suppress the "This post looks better when you share it" screenshot popup.
4. **Comment Navigation & AutoModerator Collapse**:
   - Collapse AutoModerator / stickied bot comments by default and support RIF-style root-comment jumping (next/previous parent comment).
5. **RIF-Style Defaults, Refresh Rate & Icons**:
   - Default feed/comment sort overrides, disable swipe-to-navigate quirks, **Prefer high refresh rate** (90/120Hz on adaptive-refresh devices), optional AMOLED/dark theme refinements, and **Unlock premium app icons**.

### Phase 5 — Power-User Filtering & Optional Parity Patches
1. **Universal Content Filtering**:
   - Configurable local keyword, subreddit, domain, flair, and author filters for posts and comment branches (ported from `rifpatch`).
2. **Permanently Disable NSFW** *(opt-in, `default = false`)*:
   - Optional NSFW lock that cannot be turned off in app settings (matching `rifpatch`).
3. **Restore `r/random` Navigation (Low Priority)**:
   - Add RIF-style `r/random` subreddit jump support once core feed, navigation, and media patches are complete.

---

### Real-Device Feedback Backlog (from `2026.49.0` on-phone test)
- **Working**: `Reddit (RIF)` branding, Login (stacked with Morphe), Compact/Classic density, Ad-free feeds, Games/Answers removed.
- **Fix / Build Next**:
  1. **Fix Video/GIF Autoplay** — `valueOf` enum hook did not stop actual playback; hook the runtime `shouldAutoplay` / `RedditDataSaverModeSettings` / media player autoplay gate in `2026.49.0`.
  2. **True `r/all` Feed Data** — `RestoreRAllPatch` currently renames the Popular tab label; wire the feed/screen to load actual `r/all` posts rather than `r/popular`.
  3. **Incognito Toggle on Bottom Toolbar** — place a direct one-tap Anonymous/Incognito toggle button on the bottom navigation bar.
  4. **Back Button & Explicit Refresh Button** — ensure single Back navigates back a page without auto-refreshing (rather than immediately exiting), and add an explicit Refresh button.
  5. **RIF-Style Visual UX Overhaul** — tighten feed item layout, typography, colors/theme, and top/bottom bar chrome to look and feel like RIF is fun.

---

## 3. Verification & Test Plan

1. **Automated Build & Unit Checks (every PR)**:
   - `./gradlew :patches:buildAndroid :patches:checkStringResources :patches:generatePatchesList :patches:test --no-daemon`
   - Fingerprint unit/smoke tests verifying every patch fingerprint matches `com.reddit.frontpage` `2026.49.0` cleanly with zero ambiguous matches.
2. **CLI Patching Smoke Test**:
   - Patch the local `2026.49.0` `.apkm` using `morphe-desktop` CLI (and verify compatibility with Morphe Manager `v2.10.2+`).
   - Confirm clean patch application, resource compilation, and APK signing with no warnings/errors.
3. **On-Device / Emulator Runtime Verification (`adb`)**:
   - Install patched APK on Android 12L+ (API 32+) device/emulator.
   - Verify cold launch, login/anonymous browsing, Home/Subreddit/Comments feeds (0 ads), bottom nav bar state, no video autoplay, clean share URLs, external link opening, and zero crashes in `logcat`.
