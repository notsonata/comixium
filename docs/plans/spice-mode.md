# Spice mode (planned for 2.0.0)

Agreed design, not built yet. 1.10.0 gets tested first.

Spice mode is a private reading session for adult titles: its own content filter, theme, library,
history and downloads, kept apart from normal use of the app and, by default, from the comix account.

## What the site does (researched on build `tpda7e`, 2026-12-01)

- **Content filter and theme are per device.** Both live in localStorage `settings_v2` (zustand
  persist: `contentRatings`, `theme`, `themePreset`, `customTheme`, `customThemePalette`, plus
  genres, types, blocked tags, home sections, `lockNavToGroup`, `commentSort`). Nothing syncs to
  the account.
- **The filter only covers discovery**: browse, search, home rails and recommendations send
  `content_rating[]`. Followed Titles (`folder_id`, `keyword`, `sort`, `types`, `statuses`,
  genres, years, chapter counts) and Read History (`limit`, `page`) don't. An adult title that was
  read or followed stays in the library and history on every device, whatever the filter.
- **Reading is recorded by one write**: `POST /api/v1/user/manga/<id>/progress` with
  `{mangaId, chapterId, currentPage, totalPage, ts}`, queued in `reader.progress.queue`, only when
  signed in. When AniList or MangaBaka is connected, the reader also updates them directly
  (`graphql.anilist.co` with a Bearer token).
- **Library folders are account-wide.** Custom folders (`folder_id`) and "Marinating" exist;
  account settings pick which folders feed the home rail (`followingFolders`) and notifications.
- **Signed out**, Library and History aren't available ("Log in to ..."), but comments are readable;
  posting shows "Sign in to post".
- **The reader opens at a page** from `#page=N`.
- **comix's Import** accepts a `.txt` of MAL/AniList/MangaUpdates URLs or a `.csv` exported from
  comix (follows only, no progress; merge or replace).
- **The API needs a token** from the site's scripts (`Missing token` otherwise), so anything sent to
  the account has to go through the site's own pages.
- **The site reloads itself** when the signed-in user's `hashId` changes on the user page, and once
  when an API response reports a newer `x-build-id` within 10 s of loading.

## Design

### Switching

- Toggle in More. An optional top-bar icon, hidden by default. A "Spice" tag in the top bar while on.
- Off at every launch, unless "Remember spice mode" is on.
- Optional PIN or fingerprint before it turns on.
- Turning it on or off reloads the open pages: each mode keeps its own tabs and back history.

### A separate space

- Spice mode runs in its own WebView profile (androidx.webkit `ProfileStore` / `Profile`,
  `WebViewCompat.setProfile`, feature `MULTI_PROFILE`, WebView 123+). Cookies, localStorage, cache
  and site settings are separate, so the normal profile is never touched.
- **Content filter**: erotica and pornographic by default (preset in the spice profile's
  `settings_v2`); a setting switches to all four ratings.
- **Theme**: the main colours (bg `#22282a`, text `#c8d4d8`) with a rosy-red accent, as a comix
  custom theme in the spice profile. Can be turned off or customized.
- **While on**: the app is hidden from recent apps (`FLAG_SECURE`, which also blocks screenshots).
- **Downloads** made in spice mode are stored and listed separately, only in spice mode.
- **Older phones**: where `MULTI_PROFILE` isn't supported, the More row explains that spice mode
  needs a newer Android System WebView.

### Sync levels (a spice setting)

1. **Private** (default): the spice profile is signed out of comix. Nothing reaches the account.
2. **Private, with Send to comix**: as Private, plus a "Send to comix" action on titles in the Spice
   Library (one, several or all), one-way, into the main account.
3. **Always synced**: the spice profile uses an account, and everything goes to it as on comix:
   - **your comix account**: the main profile's session is copied into the spice profile;
   - **a separate spice account**: log in, or create one with comix's signup, inside spice mode only.

### Private reading (levels 1 and 2)

- comix's Follow button is replaced by the app's Save (to the Spice Library).
- The Library and History tabs show the app's Spice Library and Spice History (native screens):
  covers, last chapter and page, time read.
- Chapters reopen at the last page (`#page=N`); chapters read are marked on series pages by the
  page script.
- Comments are read-only, with a note: "Private reading: comments are read-only." Log in, Create
  account, Like and Rate are hidden. The top bar's account icon and More's Account section show the
  private state, with a link to spice settings.
- **Import/export**: Spice Library, History and progress as a JSON file (Android's file picker),
  merging on import. Covers backups and moving phones.
- No new-chapter notifications for spice titles (comix doesn't know about them).

### Send to comix (level 2)

- Always into a folder named "Spice" on the main account; the app creates it if missing (to check
  against the site's folder controls; fallback: ask the user once to create it on comix).
- How: a hidden page in the main profile (as downloads and Prefer scanlator do) opens the series
  page and follows it into Spice, then opens the last chapter at the saved page so comix records
  the progress.
- **Warnings**:
  - first use: a full-screen explanation (sent titles and progress become part of the comix
    account, visible on every signed-in device and in normal mode on this phone, so spice privacy no
    longer covers them), with "I understand" to tick before anything is sent;
  - every send: a confirmation naming what goes ("Send 3 titles to your comix account? This can't
    be undone from Comixium.").
- Undoing it is done on comix (unfollow, remove from history).
- comix's history shows when the title was sent, not when it was read. Only follows and progress go.
- Fallback for follows only: export the Spice Library as a comix-format CSV for comix's Import
  (needs a sample export to match the columns).

### Later, maybe

- "Bring adult follows from comix": move existing follows into the private library and unfollow
  them on comix.

## Open technical questions

- The follow menu and folder controls' markup (Follow, folder pick, create folder): needs a signed-in
  look; add to the site check.
- Copying the main session into the spice profile for level 3 (CookieManager per profile; the
  session cookies are HttpOnly).
- Whether the bell's notifications should be relayed for a separate spice account (level 3), and
  with what lock-screen text.
- Keeping two sets of tabs: memory with both profiles' WebViews alive vs. recreating on switch.

## Rough shape

- `spice/SpiceMode` (state, settings, profile name, lock), `spice/SpiceStore` (library, history,
  progress, import/export; pure and unit-tested), `spice/SpiceSync` (Send to comix).
- WebEngine creates tabs per mode; `WebTab` sets the profile before first load.
- Page script: Save button, read markers, read-only comments, hidden account controls, resume page.
- Native: Spice Library / History screens, spice settings, PIN/biometric prompt, warnings.
- Site check: filter preset applied, signed-out comment view, follow and folder controls (signed in,
  when possible).
