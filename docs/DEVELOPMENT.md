# Developing Comixium

## How it works

comix has no public API, and its private one is signed and encrypted by code that changes with
every deploy. So Comixium doesn't use it. Each tab is a WebView showing the real site, and
everything around the pages is native (Kotlin, Jetpack Compose):

- **Shell** (`app/src/main/java/.../ui`): bottom tabs, top bar, search, More and Settings screens, reader
  sheets, predictive back. Each tab keeps its own WebView and history.
- **Web engine** (`app/src/main/java/.../web`): tab state, link policy (external links open in a
  Custom Tab only when tapped), ad blocker, comix's domains (`Domains`, from mycomix.info) with fallback and the site's data moved along (`SiteDataMover`), page-level Back
  (`BackStack`), downloads and file pickers.
- **Page script** (`app/src/main/assets/inject/comixium.js` + `comixium.css`), injected at document
  start into comix pages only:
  - hides the site header (the app clicks its hidden buttons for login and settings);
  - removes ads;
  - reports page state (URL, title, login, reader, theme colours) to the app;
  - adds reader touch controls and control layouts;
  - applies the mobile optimizations (`html[data-cx-mobile]`).
  - adds download buttons to chapter rows and the reader controls (`setDownloads` paints their state),
    and a Download button to series pages (it reads the group filter's names out of sight);
  - reports reaching the end of a chapter (`readEnd`), for "Delete after reading";
  - "Prefer scanlator": a group per series in the reader settings, and Prev / Next that open its version.

### Downloads

Chapter images and data come from an encrypted API, so downloads let the site's own reader do the
work, and save enough of the page that the same reader runs offline
(`app/src/main/java/.../offline`):

1. **Collect** (`PageCollector` + `assets/inject/collect.js`): a WebView placed behind the app's
   screens loads the chapter. It has to be attached and drawn, just covered: the reader fills in a
   page's `<img>` only as it scrolls near, which needs frames. The script, injected only there,
   says hello and gets its job from the app (a reply on the same message channel). For a chapter
   it shows a long strip (it overrides the `settings_v2` read without saving it), drops writes to
   `reader.progress*`, scrolls page by page and reports every `.rpage-page img` address. Then it
   reaches the end so the comments load (tapping `.rpage-load-comments button` for accounts that
   turned off loading them automatically; a chapter without a thread stops after the look-up),
   and sends what the reader needs offline: the page itself
   (fetched again), the scripts, styles and Latin fonts it used, and the chapter data and comment
   threads (asked for again by the addresses the page used; the chapter data keeps its `x-enc`
   header). Answers travel as base64 and are stored byte for byte: since `x-enc: 3` the chapter
   data is binary (`application/octet-stream`). Chapters saved as text before that
   (`responses.properties` without `exact`) count as not recorded and are prepared again. The app drops non-GET calls to `/api/v1/user/` (progress), so the visit isn't
   recorded as reading. Every image request in this WebView gets a 1x1 placeholder.
   The site reports pages whose `fetch`, `XMLHttpRequest.prototype.open` or `JSON.parse` were
   replaced (`v=2&w=…` on its API calls), so the script wraps none of them; `Storage` isn't
   reported. The site check verifies `v=0`.
2. **Fetch** (`PageFetcher`): the images download directly, three at a time across chapters,
   while the next chapter is prepared. The image hosts need no cookies or referrer.
3. **Store** (`DownloadStore`): `files/downloads/<series>/<chapter id>/` holds the images
   (`001.webp`…), `page.html`, `images.txt` (each page's image path), the API answers and
   `chapter.properties` (label, group, next chapter number, read). Scripts and styles are shared by
   all chapters in `_assets/` and pruned when nothing uses them. The queue is kept in
   `_queue.properties`, so waiting and unfinished chapters resume on the next launch.
4. **Read** (`OfflineServer`, used by every tab's `shouldInterceptRequest`): image paths
   (`/hi/…`, the same on every host and stable over time) and saved scripts are always answered
   from disk. A downloaded chapter's page comes from disk when offline, or always in Library →
   Downloaded (`DOWNLOADED_PAGE` tab, `preferOffline`). Its chapter data comes from disk only for a
   page that came from disk (it has to match that page's scripts) or offline; comments only
   offline (keyed with the chapter's `page_url` reduced to its path, so either domain matches). The app's page script runs on it as on any chapter, so the reader UI is the same.
   Offline, the reader's chapter list is empty (paged API, not saved); Prev/Next work between
   downloaded chapters.
   Signed in, the reader tracks the page you're on (the progress bar, and the reading progress it
   queues in `reader.progress.queue` and sends to `/api/v1/user/manga/<id>/progress`) only once
   `/api/v1/user/chapters/<id>/state` has answered; offline that answer is a blank state
   (`{"result":{"liked":false}}`), so tracking starts, and the queue is sent on a later online load.

**Offline** (`Connectivity`): Android's network callbacks give the state (asking
`ConnectivityManager` again from inside a callback can return the network that's going away). A
validated connection can still have no internet for a while (a Wi-Fi with none, until Android checks
again), so a site request that fails with no connection (`onReceivedError`: host lookup, connect,
timeout) also counts as offline for 20 s and asks Android to check again
(`reportNetworkConnectivity`); a new or returning connection is tried at once. When that failure is
a downloaded chapter's page, chapter data or account state, the tab opens it again from disk, once.
comix answering that it's down counts too (`SiteDown`, from `onReceivedHttpError`), for 60 s and
without asking Android to check: Cloudflare's origin errors (520-526, 530) from any site request,
and 502/503/504 from the page itself or what a chapter needs (its data, account state, comments);
503 marked `cf-mitigated` is Cloudflare's browser check, not maintenance. While it lasts, any API
502/503/504 keeps it going. Pages get the state with their settings (`setOffline`); while offline
the page script hides the site's error toasts (`.toast--error`, and "Http Error" by its text: its
API layer shows one for every request without an answer).

**Series downloads** (`SeriesWalk`): the series' chapter list is paged, and the site flags fast
paging without taps, so a series download never pages it. It walks one number at a time: the series
page's chapter search (`number=` on page 1) lists every group's version of a number; the first
preferred group's version is queued (or the number is skipped when none has it), and a `peek` of
that chapter reads its Next button (`.rpage-chap-ending__nav-btn`, "Next · Ch. 186"; a bare "Next"
on the newest chapter) for the next number. "All" starts from the oldest-first list; "Unread" from
the number on the series page's Read/Continue button. Look-ups run in a second hidden WebView
(`ChapterDownloads.finder`) alongside chapter preparation, so every chapter shows as waiting as
soon as it's found.

**Progress** (`ChapterDownloads.progressOf`): finding a chapter's pages is the first half, its
images the second; the Downloads list and the ring on a chapter row show the same value.

**Read to the end**: the page script reports when the reader's chapter ending comes into view; with
"Delete after reading" on, the chapter is deleted once no tab shows it.

Collecting pauses when the app leaves the screen (no frames), and resumes when it's back. The
site check runs `collect.js` against live pages and opens the saved chapter with the network cut.

### Backups

`Backups` writes one zip per backup (`BackupFormat`: `manifest.json`, a `README.txt` for people,
then the parts) to a folder picked with the system folder picker (`SafFolder`, a persisted tree
URI), by hand or from `BackupJob` (JobScheduler, periodic, battery not low, no network needed).
The newest N of each kind stay; only files named like that kind's backups are ever deleted.

- App: `settings.json` (an allowlist of the app's preferences, typed; no state or timers),
  `site-data.json` (the profile's page storage read on the blank page `SiteDataMover` answers
  itself, so it works offline; `auth` and anything named like a secret left out), and `comix/`:
  the follow list.
- Spice: `spice.json` (the same file as Spice settings → Export), `covers/`, its settings and site
  data, and the follow list of a separate spice account.

The follow list (`FollowList`): comix's account page has Import / Export / Sync
(`/user?tab=backup`), whose Export builds the list in the page (`GET
/api/v1/user/list-backup/export?format=csv|txt|mal`) and downloads it from a blob. A hidden WebView
loads that page with `export.js`, which presses Export for each format and keeps the blobs; nothing
that writes to the account is let through. The last good export is kept in
`files/backup/follows-<profile>/`, so a backup made while comix is down still carries it. The site
check draws the account page for a made-up user (the page shell with `"page":"user"`) to check the
tabs and the export address.

After the export, `export.js` reads the account's History (`/api/v1/user/history`) and library
(`/api/v1/user/following-titles`) page by page (`page`, `limit=100`; stops on an empty page, a
repeat of the last one, or `pagination.last_page`), from the page itself: the account pages ask
those addresses without the signature comix's catalog requests carry, so the same requests work.
They're kept raw (`comix/history.json`, `library.json`) and flattened to CSV with every field found
(`TrackerExport.flatten`), since their fields aren't known here.

Tracker ids (`TitleIds`, per profile, `files/backup/ids-*.json`): the page script sends each title
it finds in a page's `#initial-data` with its `links` (al, mal, mu, md, mb); a backup looks up up to
40 missing ones from their series pages (`TrackerExport.idsInPage`). `trackers/` has the follow
list's ids, and for spice mode the library, history and MyAnimeList XML (`TrackerExport`; progress
is the last chapter opened, minus one if it was left before the end).

Restoring puts the settings back, merges the site data into page storage (the login stays), adds
spice data like Import does, and restarts the app after a few seconds (page storage reaches disk a
few seconds after a write). Android's own backup (`backup_rules.xml`, `data_extraction_rules.xml`)
leaves out downloads, spice data and the WebView's directory: over 25 MB it would back up nothing.

### Prefer scanlator

The reader's own Prev and Next go to the next chapter of the same group ("Lock to this group", the
site's default, stored in `rpage.lockGroup`) or of whichever group the site lists first. Comixium adds
a preferred group per series (`ReaderPrefs.preferredGroups`, keyed by the series id, the slug's first
part; set from the reader settings' Chapters section):

1. A reader page with a preferred group (or with its settings open, for the list of groups) sends
   `chapterChoice`. The finder WebView (shared with series downloads, one job at a time) opens the
   series page and searches its chapter list for the whole numbers around the chapter (`versions`
   job in `collect.js`; searching 189 also lists 189.2). Each row has its group and likes
   (`.mchap-row__likes`). Answers are kept per chapter for the session (`ChapterChoices`).
2. `ChapterChoice` (pure, unit-tested) picks where Prev and Next go: the preferred group's version of
   the next number, else the most liked one. Parts of a split chapter (a group with both 189 and
   189.2) aren't chapters of their own: the group's own next part comes first, and another group's
   189 goes on to 190, not to the second half. A decimal from a group without the whole number (an
   extra) is a chapter. Beyond the numbers searched (a gap), the site decides.
3. The page gets the picks (`setChapterChoice`) and catches taps on the reader's Prev / Next
   (`.rpage-floatctl__btn[aria-label="Next chapter"]`, `.rpage-chap-ending__nav-btn`, keys n b ] [)
   to `location.replace` the picked chapter (the site's own switch replaces history too). When the
   site's lock already goes there (same group), it's left to the site, which switches without a
   reload. A button the site disabled is enabled when there's a pick.
4. The choice is in the reader settings' Chapters section and in the reader's chapter list, under
   the site's "Lock to this group" (`.cx-chaplist-prefer` after `.rpage-chaplist__lock`).
5. Preferring is the default: a series with no entry gets the group of the chapter open as soon as
   it's known (`autoPrefer`). Turning it off stores `=lock` (the site's lock for that series), and
   turning the lock off too `=none` (`ReaderPrefs.LOCK`/`NONE`, never a group). The site reads its
   lock (`rpage.lockGroup`) from page storage as its reader mounts, so the page script sets it for
   the series on every address change, before the reader draws (`seriesLock`).

**MangaBaka** (`mangabaka/`): spice mode's private reading to the user's MangaBaka library. OAuth 2
with PKCE (public client, no secret; client id and redirect `com.notsonata.comixium:/oauth/mangabaka`
registered on MangaBaka) in a Custom Tab; `MangaBakaRedirectActivity` takes the redirect, checks
`state`, and the code is exchanged at `/auth/oauth2/token`. Tokens live in their own preferences file
(`mangabaka.xml`, excluded from Android's backup and never in the app's); the access token is
refreshed a day before it expires, one refresh at a time, keeping the rotated refresh token at once
(`invalid_grant` signs out). A sync (`MangaBakaPlan`, unit-tested) maps titles to MangaBaka series by
comix's `links.mb`, else `/v1/source/my-anime-list|anilist/{id}` (following merges, remembered),
reads the entries in batches of 100 (`GET /v1/my/library/batch?series_id=..`), and writes only what
moves forward (`POST /v1/my/library/batch`): new entries (private unless turned off), more chapters,
plan to read → reading. What was sent is remembered per series, so unchanged titles aren't asked
about again. It runs a minute after spice data changes (`WebEngine.onSpiceData`), on Sync now, and
after connecting. Synced titles go on a "Comixium: Spice" list (`/v2/my/library/lists`: found by
name, else made, private like the entries): new entries name it in the batch (`lists`, which
replaces an entry's lists, so only for entries made here), others are put on it one by one
(`PUT /v2/my/library/{series}/lists/{list}`, 350 ms apart). The screen is More → Sync, shown only in
private spice mode (closed when that ends); outside it More's Sync row opens comix's own sync. Rate limit: 180 requests a minute; a 429 is retried once after `Retry-After`.

**comix's own tracker sync** (its Sync tab, Connect MangaBaka / Connect AniList) asks
`/api/v1/user/<tracker>/connect` and sends the page to the `authorizeUrl` it answers; the tracker
comes back to `/api/v1/user/<tracker>/callback`, which needs comix's login (a cookie). Off-site pages
normally open in a Custom Tab, where that login isn't, and the callback answered
`{"message":"Unauthenticated."}`. So `LinkPolicy.startsSignIn` (mangabaka.org's and anilist.co's
authorize pages, or their `redirect_uri` on a comix domain) starts a sign-in that `WebTab` keeps in
its WebView, every page of it (MangaBaka's sign-in, Discord's, ...) until the page is back on the
site. Google's sign-in inside it (`accounts.google.com`) isn't opened: Google refuses it in a
WebView, and a toast says to sign in another way or connect from comix in a browser. The site
check's Tracker sync section plays the Sync tab's buttons and checks both callbacks still need the login.

**Tabs follow the page.** The page script reports a pushState (a tap; redirects replace) to an app
tab's start page (`/`, `/browse`, `/user?tab=titles`, `/user?tab=history`) as `tabRoot`; the app
shows that tab at its start, sends the tab the page was in back a step, and Back returns there.

**Sheets.** With mobile optimizations, small dialogs are bottom sheets and comments a drawer, pulled
down to close. The touchmove listener that can cancel the scroll is on the sheets only (`armSheets`):
on the document it made every scroll wait for the page script. While pulled, a sheet is its own
layer (`will-change: transform`; the open comments drawer always) and moves once a frame.

### Notifications and updates

`BackgroundCheck` is a periodic `JobScheduler` job (any network, battery not low, persisted), every
1 to 12 hours as set for new chapters, or every 12 hours for updates alone.

- **New chapters** (`ChapterAlerts`): comix lists new chapters of followed series in its header
  bell's "Comics" tab, for signed-in users. Its API needs a token from the site's scripts, so the
  check loads `/privacy` (light, but it has the header) in a WebView that isn't shown, without images,
  fonts or ads, and `assets/inject/alerts.js` reads the bell: the unread count from its label, then
  the popover's unread items (up to five). Opening the popover marks nothing read. Items not seen
  before become notifications (`Notify`), opening the chapter in the app. A signed-out answer is
  remembered, and checks wait until a page reports a login again. On Android 13+ the app explains
  the notifications in its own dialog first (once, when signed in, or when New chapters is turned on);
  Android's permission prompt only follows Allow.
- **Updates** (`update/`): `Releases` (pure, unit-tested) reads GitHub's releases API and picks the
  update (`1.10.0-beta.2` < `1.10.0`): a higher version, or the same version built from another commit after this build's commit
  (fixes to an untested version rebuild it; `BuildConfig.COMMIT` and `COMMIT_TIME` come from git at
  build time). Pre-releases, and new builds of the installed version, only count with the
  Pre-releases setting on: with it off, only a higher tested version is offered. `Updater` checks
  on launch (at most every 6 hours) and from the job, downloads the APK, checks its package name and
  signing certificate against the running app, and installs it with a `PackageInstaller` session
  (`USER_ACTION_NOT_REQUIRED` with `UPDATE_PACKAGES_WITHOUT_USER_ACTION`, so on Android 12+ a
  self-update needs no confirmation once installs from Comixium are allowed). Debug builds don't
  check.

### Spice mode

A private session for adult titles (`spice/`). `SpiceMode` holds its settings and state; while it's
on, `WebEngine.tab` hands out spice mode's own tabs (keys prefixed `spice:`) in the WebView profile
`spice` (androidx.webkit `ProfileStore`, Android System WebView 123+, `MULTI_PROFILE`): their own
cookies, storage, cache and site settings. `WebTab` sets the profile before the WebView's first use.
Turning it off closes those tabs; the shell (`ComixiumApp`) is keyed on the mode, so each mode starts
with its own screens and back history. Sign-in state and site colours are kept per mode
(`WebEngine.onPageState`), so spice pages never change the app's own.

- **Start config.** Spice pages get `window.__cxSpice` before the page script
  (`SpiceMode.startConfig`): content ratings, the theme (`#22282a`, `#c8d4d8`, an accent) and whether
  it's private. The page script writes them into the site's `settings_v2` before the site reads it,
  each only when it changed since the last write (`comixium.spiceRatings`, `comixium.spiceTheme`), so
  changes made in the site's own Theme & content filter dialog stay. Changing a setting that pages
  load with bumps `generation` and the spice pages start over.
- **Private reading** (the default account mode): signed out of comix. The page script
  (`data-cx-spice-private`) hides Follow, Collect, Rate, bookmarks, likes, votes and the comment
  composer, puts a Save button in `.mpage__cta-aux` (`spiceSave`), reports the reader's page from
  `.rpage-progress__seg.is-active` (`spiceRead`, throttled), and gets back what the app keeps about the
  series (`setSpice`): saved, chapters read (`readEnd`), and where to continue (a Continue button in
  place of Start reading, `#page=N`). `SpiceData` (pure, unit-tested) holds the library, history and
  read chapters, keyed by the series id so renamed slugs keep their entries; `SpiceStore` writes it
  atomically to `files/spice/`, with covers beside it. Library and History show native lists
  (`SpiceScreens.kt`) instead of the site's account pages. Export and import use the same JSON
  (`kind: "spice"`, validated on import, merged newest-first).
- **Account modes.** "Your comix account" copies the app profile's comix cookies (HttpOnly included,
  via `CookieManager.getCookie`) and the site's `auth` store (read from an app page, written by the
  page script) into the spice profile each time it turns on. "A separate account" logs in inside
  spice mode only. Changing modes signs the spice profile out (cookies and site storage cleared).
- **Privacy.** Optional screen lock before it turns on (`BiometricPrompt` with
  `BIOMETRIC_WEAK | DEVICE_CREDENTIAL` on Android 11+, device credential on 10,
  `KeyguardManager.createConfirmDeviceCredentialIntent` on 8 and 9); `FLAG_SECURE` while on unless
  screenshots are allowed (it also blanks recent apps), and with them allowed
  `setRecentsScreenshotEnabled(false)` on Android 13+ for "Hide from recent apps"; off at every launch unless Remember is on. Spice downloads are their own
  `ChapterDownloads` (`files/downloads-spice/`, collector pages in the spice profile). No
  notifications come from spice mode.

### Page changes

The site opens a link by fetching the next page (with its data) and swapping it in (a Turbo-like
router: progress bar `#turbo-progress-bar`, then `history.pushState`, then `#initial-data` and the
body replaced). The page script covers the old page with a skeleton of the next one (series,
chapter, or a generic grid) on that `pushState`, and removes it two frames after `#initial-data`
changes, or when the address goes back (no swap), on Back (the site redraws cached pages at once),
or after 12 s. When the app opens a page itself (`WebTab.open`), it calls `showSkeleton(path)` on
the current page before loading.

**Page cache.** The router keeps the pages you've seen, but only for Back; a link to one is
fetched again. The page script keeps each page it sees drawn (`#initial-data`, title, body class and
the router's `history.state.id`) for 3 minutes (30 pages at most, chapters left out), and a link to
one replays it the router's way: `pushState`, the data put back, `turbo:initial-updated`. Opening
it from memory doesn't make it younger, so it still expires.

**Back.** `WebTab.handleBack` asks the page first (`prepareBack`): when the entry it goes to belongs
to another document (the Navigation API's `sameDocument`), a page the site will load in full, the
current page shows its skeleton until then; within the page the router redraws from its cache
anyway. The WebView's back-forward cache is on where supported (comix's pages are `no-store`, which
usually keeps them out of it).

### Home page blocks and account pages

- Announcements (`aside.announce`) are hidden by the stylesheet until the page script has checked
  them against the dismissed list (`cx-checked`), and the check runs as soon as one is added, so a
  dismissed one never shows when the site redraws the page on Back. With announcements or the home
  page's share bar (`.main-col > .share-block.social-share`; series pages have their own) turned off, `<html>` carries `data-cx-no-announce` /
  `data-cx-no-share` from the first frame.
- Series covers: a tap on the poster (`.mpage__poster .poster`) or on a cover's View button in
  "View all covers" (`.mcview__zoom`, in place of the site's `.mcover-lightbox`) sends `image` with
  the full-size address (the largest `srcset` entry, else the address without its `@280` size). The
  app shows it in `ImageViewer`, drawn in the activity's own window rather than a dialog, so spice
  mode's `FLAG_SECURE` covers it; it's fetched with the page profile's cookies.
- The site's settings (`settings_v2`: content filter, content preferences, theme, home sections)
  are read once when a page loads, and the app keeps a page open per tab. The page script wraps
  `Storage.prototype.setItem` to remember what this page last wrote, and listens for the `storage`
  event (fired in the other pages of the same profile): when another page changed them (compared
  without key order or derived fields like `customThemePalette`), it drops this page's own writes of
  its outdated copy and reloads it, at once while hidden (tabs out of sight are paused, so hidden),
  else on `visibilitychange`.
- WebView commits localStorage to disk late (a delay that grows after bursts of writes), so a
  change could be lost when the app is closed soon after. Every change the page script sees is
  numbered (`comixium.settingsRev`, the time) and sent to the app (`siteSettings`), which keeps the
  newest per mode in its preferences (`SiteSettingsCopy`). Each page starts with that copy
  (`window.__cxSite`), and when storage's number is lower (or missing), the copy goes back into
  `settings_v2` before the site reads it, with spice mode's notes of what it applied
  (`comixium.spiceRatings`, `comixium.spiceTheme`) so spice mode doesn't apply its defaults over
  it. Clear spice data drops spice mode's copy.
- Titles per row (2 to 5): `html[data-cx-grid-cols]`, on every page. The carousels are Swiper rails
  with `slidesPerView: 'auto'`, sized by the slides' CSS width (`.rail-swiper .swiper-slide`, 2 per
  view under 500px); the stylesheet overrides that width, and the columns of the home page's
  `.grid-updates` and of grid view (`.list-grid--cards`: Browse, the library, groups, collections).
  The page script calls `swiper.update()` on each rail when the value or the page changes, so the
  rails measure their slides again. The collections rail (`.hcoll-swiper`) keeps its own size.
- In the account pages' menu (`.umenu__item`), Followed Titles and Read History send `appTab`: the
  app opens its Library or History tab instead, and Back from its top level returns to the account
  page.

### Ad blocking

comix's ads are mostly first-party: an empty full-screen link its own bundle adds to `<body>`
(a popunder on the first tap) and promo banners. The page script removes the link and the
stylesheet hides the banners. Third-party ad and tracker hosts are blocked at the network level
using `assets/adblock/hosts.txt` (StevenBlack/hosts). Image requests are never blocked, because
chapter pages come from rotating CDN hosts.

## Build

Requirements: JDK 17+ and the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`).

```bash
./gradlew assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`. Without the release key it comes out unsigned
(`app-release-unsigned.apk`); debug builds (`assembleDebug`) use the standard debug key.

## Signing

The release key is never committed. `app/signing/release-cert.sha256` (public) is the SHA-256 of
its certificate; CI checks every release APK against it before publishing.

- **Locally:** put `release.jks` and `release.properties` in `app/signing/` (both gitignored).
- **CI:** the `SIGNING_BUNDLE` Actions secret is a base64 `.tar.gz` of those two files, unpacked
  into `app/signing/` before the build. Pull requests from forks don't get secrets, so they build
  unsigned and never publish. A push to `main` without a signed APK fails instead of publishing.

To make the secret from the two files:

```bash
tar -czf - -C app/signing release.jks release.properties | base64 -w0
```

Keep a copy of the key somewhere safe: GitHub can't show a secret again, and without the key
no update can install over the current release. Until 1.7.0 the key was committed to the repo,
so that old key is retired; never sign with it again.

## Tests

```bash
./gradlew testDebugUnitTest
```

JVM unit tests cover URL handling, Back, the ad blocker, link policy and page messages.
Robolectric loads the real packaged assets. Roborazzi renders the native screens to
`app/screenshots/`; regenerate them with:

```bash
./gradlew recordRoborazziDebug
```

## Site check

The app depends on parts of the site: header buttons, dialog and reader class names, the chapter
URL format, reader keyboard shortcuts and theme variables. `.github/workflows/site-check.yml`
runs daily:

- it loads the live site at phone size with the app's page script and checks each of these hooks;
- if one breaks, it opens an issue naming what changed and which feature it affects, and closes
  the issue once the check passes again;
- pages that GitHub's runners can't load past a Cloudflare challenge count as skipped, not failed.

Run it locally:

```bash
cd scripts/site-check && npm install && npx playwright install chromium && node check.mjs
```

## Releases

Every merge to `main` builds the signed APK and publishes a GitHub release named after the app
version: tag `v1.3.0`, title "Comixium 1.3.0", asset `comixium-1.3.0.apk`.

- **Version:** set `appVersion` in `app/build.gradle.kts`. `versionCode` is derived from it
  (`1.2.3-beta.4` → 1020304, `1.2.3` → 1020399, so a release comes after its betas).
- **Betas:** builds for testing are `x.y.z-beta.N` (tag `vx.y.z-beta.N`, always a pre-release).
  Every merge to `main` for a version being tested bumps the beta number; fixes stay in the same
  version (its changelog section). Publishing a beta deletes a plain `vx.y.z` pre-release from
  before betas were numbered (it would count as newer than every beta).
- **Notes:** the release notes are that version's section of [`CHANGELOG.md`](../CHANGELOG.md)
  (betas use their version's section). Earlier releases are re-synced from the same file. CI fails
  if the current version has no section.
- **Release:** when a version has been tested on a phone, drop the beta suffix and list the version
  in [`.github/tested-versions`](../.github/tested-versions) in the same change. "Latest" (the
  README's download link) is always the newest listed version; a version without a suffix that isn't
  listed still goes out as a pre-release.
- **Same version:** a merge that doesn't change `appVersion` rebuilds that release on the new
  commit (avoid for betas: bump the number).

To start a new version, bump `appVersion` and add a `## x.y.z` section to the changelog.
Changelog style: short headed bullet lists, no first person.

## Project layout

| Path | What it is |
| --- | --- |
| `app/src/main/java/.../ui` | Compose shell: tabs, top bar, search, More, Settings, reader sheets |
| `app/src/main/java/.../ui/theme` | Site design tokens (colours, Poppins, JetBrains Mono) |
| `app/src/main/java/.../web` | Web engine: tabs, Back, links, ad blocker, prefs, downloads, Prefer scanlator |
| `app/src/main/java/.../offline` | Downloads: queue, hidden collector pages, store, offline server |
| `app/src/main/java/.../alerts` | Background check, new-chapter notifications |
| `app/src/main/java/.../spice` | Spice mode: settings, profile, private library and history |
| `app/src/main/java/.../update` | Update check, download and install |
| `app/src/main/assets/inject` | Page script and stylesheet injected into comix pages |
| `app/src/main/assets/adblock` | Ad and tracker host list |
| `app/signing` | Release key certificate fingerprint; the key itself stays out of the repo |
| `art/` | Logo source |
| `docs/` | README images, the full feature list and this guide |
| `scripts/` | Release notes extraction, site check |
| `.github/workflows` | Build and release (`android.yml`), daily site check (`site-check.yml`) |
| `third_party/` | Licences for bundled fonts, icons and the host list |
