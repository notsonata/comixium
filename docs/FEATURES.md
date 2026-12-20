# Comixium features

Everything Comixium adds on top of comix. The short version is in the [README](../README.md#features).

## Feels like an app

- Bottom tabs for Home, Browse, Library, History and More, each remembering where you were
- Native top bar, search with recent searches, and Back that goes where you expect (popups close first)
- Pages switch at once to a skeleton while they load, and pages seen in the last few minutes open instantly, Back included
- Pull to refresh, proper offline and site-down screens
- Follows comix to its current domains: reads comix's list at mycomix.info, moves on by itself when the domain in use is dropped, sends visitors to comix's "We're moving" page, or can't be reached
- More → Domain: pick one of comix's domains, with whether each answers and how fast
- comix's own MangaBaka and AniList sync (More → Sync, signed in): connecting signs in to the tracker inside the app, so it comes back to comix still logged in
- The site's data (settings, content filter, search history, recently viewed, reader and scanlator choices) comes along on every domain switch, in the app's pages and spice mode's; the login cookies too when the new domain has none of its own

## Reader

- Full screen chapters that keep the screen awake
- Double tap to show the controls, tap the edges to turn pages or scroll, pinch to zoom
- Tapping is fully adjustable: zones on the sides or top and bottom, three sizes, inverted, or off
- Volume keys turn pages, normal or inverted
- Reader controls can be moved, resized and trimmed: rail or bar; top or bottom; left, center or right; tick which buttons show
- Every reader option in one settings sheet, opened from the gear while reading
- Prefer a scanlator per series, on by default for the group you start a series with: Prev and Next open its version of each chapter, or the most liked one when it has none. Turn it off for a series to use the site's "Lock to this group" there

## No ads

- Removes the popunder that opens on the first tap, and the promo banners
- Blocks known ad and tracker hosts
- Other sites only open when a link to them is actually tapped

## Looks like comix

- Every page is drawn by comix itself, so it looks and works like the site
- App colours follow the theme picked in the site's settings
- Mobile optimizations tidy up the spots where the site still acts like a desktop page
- 2 to 5 titles per row in grids of titles: the home page, and grid view in Browse, your library and collections
- Hide the home page announcements and share bar

## Downloads

- Download one chapter from the button beside it, or many from a series page's Download button: unread, all, or from a chapter; any number of them; from the scanlators you prefer, one version per chapter
- Downloaded chapters open in the usual reader, comments included, with no connection; find them in Library → Downloaded
- They also open while comix is down or in maintenance: the app takes that like no connection, reopens a downloaded chapter from the phone and hides the site's error messages
- Optionally delete chapters once read, or only download on Wi-Fi
- Deleting all downloads, or all of a series', asks first and wants a slide across to go ahead
- Downloading doesn't count as reading: reading progress and history on comix stay as they were

## Backups

- More → Backup: backups to a folder you pick (they outlive the app), by hand or automatically every 12 hours, day, 3 days or week, keeping the newest 3 to 30
- Each one has the app's settings and what comix keeps on the phone (settings, search history, recently viewed, reader choices), never the login
- Signed in, your comix follow list as comix itself exports it (CSV, links, MyAnimeList XML), and your whole reading history and library as JSON and CSV; the last ones comix gave are kept, so backups made while comix is down still have them
- For trackers: each title with its AniList, MyAnimeList, MangaUpdates, MangaDex and MangaBaka ids; spice mode's library and history with chapters read, and a MyAnimeList XML file for a tracker's import (AniList: Settings → Import)
- Save the follow list to Downloads any time, for comix's Import or another tracker
- Spice mode's private library, history, progress, covers and settings back up on their own, to the same folder or a separate one
- Restore from a backup file; Android's own backup leaves out downloads, spice mode and the WebView's data

## Notifications and updates

- New chapters of the series you follow show up as phone notifications (signed in), checked every few hours in the background
- New versions of Comixium are offered in the app, with what's new; one tap downloads and installs them
- Betas only if you ask for them (Settings → Updates → Pre-releases)

## Spice mode

- A private session for adult titles, turned on from More or a top bar button: its own pages, login, site settings and downloads, kept apart from the rest of the app
- Content filter set to erotica and pornographic (or all ratings), with the site's dark colours and a rose, ruby, coral or magenta accent
- Private by default: signed out of comix; Save takes Follow's place, and saved titles, history and the page you stopped on stay on the phone (Library and History show them)
- Series pages mark the chapters you've read and offer Continue at the page you stopped on
- Comments and reviews are read-only, and Follow, Rate, likes and bookmarks are hidden
- Clear spice data asks first and wants a slide across to go ahead
- Sync to a MangaBaka library (More → Sync, in spice mode): sign in once, and titles read or saved go there as private entries with the chapters read, on a "Comixium: Spice" list made for you (progress only goes up, nothing is removed); the Spice tag shows a sync mark while it's on
- Automatic backups of the private library, history, progress and covers, to the app's backup folder or one of their own; export and import by hand too
- Or use your comix account, or a separate account only for spice mode
- Optional fingerprint, face or PIN before it turns on or its settings open
- Screenshots blocked and the app hidden from recent apps while it's on (screenshots can be allowed)
- Off at every launch unless remembered
- No notifications for spice titles
- Needs Android System WebView 123 or newer

## Handy extras

- Share any series
- Tap a series cover to see it full size and zoom in; save or share it from there
- Long-press any image to save or share it
- Downloads and library backups from the site work
- comix links from other apps can open in Comixium (on Android 12 and up, turn on its links under App info → Open by default)
- No analytics or tracking of its own
