# Changelog

Each section becomes the notes of the GitHub release for that version.

## 2.1.1

Backups:

- Signed in, a backup now has everything comix lists for the account: the whole reading history and the library, every page of each, as JSON and as CSV, next to comix's own export of the follow list (CSV, links, MyAnimeList XML)
- A trackers folder in each backup has every followed title with its AniList, MyAnimeList, MangaUpdates, MangaDex and MangaBaka ids, for moving the list to a tracker
- Spice mode's backups add its library and history as JSON and CSV (status, chapters read, last chapter and page, those ids) and a MyAnimeList XML file for a tracker's import (AniList: Settings → Import); titles without a MyAnimeList id are only in the JSON and CSV
- The ids come from comix's own pages as they're browsed; each backup looks up up to 40 of the missing ones

MangaBaka:

- Spice mode can sync to a MangaBaka library (More → Sync, in spice mode → Connect MangaBaka): sign in with MangaBaka in the browser, and with "Sync spice entries automatically" on, every title spice mode reads or saves goes there a minute after reading, with the chapters read
- Synced spice titles go on a "Comixium: Spice" list on MangaBaka, made when it isn't there (private like the entries); titles already in the MangaBaka library are added to it too
- While spice entries sync by themselves, spice mode says so: a sync mark on the Spice tag in the top bar, and on More's spice mode row
- New entries are private by default; ones already on MangaBaka keep their setting. Chapters read only ever go up, "plan to read" becomes "reading" once a chapter is opened, and nothing is removed from MangaBaka
- Titles are matched by comix's own link to MangaBaka, or through their AniList or MyAnimeList id; ones comix doesn't link anywhere can't be matched, and the sync says how many
- More has a Sync section: in private spice mode it opens the MangaBaka sync; otherwise it opens comix's own MangaBaka and AniList sync for your account (its Import / Export / Sync page), or asks to log in. Nothing of spice mode shows there outside it
- The MangaBaka sign-in stays on the phone in its own file, left out of every backup; Clear spice data disconnects it
- comix's own Connect MangaBaka and Connect AniList (its Sync tab) work in the app: the tracker's sign-in stays inside the app until it's back on comix. It opened in the browser, which came back to comix without the login and showed `{"message":"Unauthenticated."}`
- Google refuses its sign-in inside apps, so choosing Google on MangaBaka's sign-in there says so instead of opening a page that can't work: sign in another way (email, Discord, AniList, MyAnimeList), or connect from comix in a browser, since comix keeps the connection with the account

Erasing:

- Clear spice data, Delete all downloads and deleting all of a series' downloads ask first, say what goes (how many chapters and how much space), and only go ahead once a slider is dragged all the way across, so a stray tap can't erase anything. Removing a single chapter or title still asks with a button

Tabs:

- A link in one tab to another tab's page opens that tab instead: the reader's Home in the History tab shows the Home tab (the bottom bar said History while showing the home page), and the account page's own History or Titles links open those tabs. The tab left goes back to where it was, and Back returns to it

comix's update:

- More → Create an account opens comix's sign-up form again; comix renamed its sign-in dialog's links, so it only opened the sign-in form

## 2.1.0

Backups:

- More → Backup makes backups to a folder you pick (Documents works), so they stay when the app is uninstalled: by hand, or automatically every 12 hours, day, 3 days or week, when the battery isn't low. The newest 3, 7, 14 or 30 stay; nothing else in the folder is touched
- A backup is one zip: the app's settings, what comix keeps on the phone (its settings, search history, recently viewed, reader choices) and, signed in, the comix follow list as comix itself exports it (CSV, the titles' links, MyAnimeList XML). It has a short note on what's inside, for opening it without the app
- comix keeps the follow list on its servers, so each backup asks comix for it and keeps the last one it got: a backup made while comix is down, or after it's gone, still carries it with its date. More → Backup → Save it to Downloads hands it to comix's own Import or another tracker
- Spice mode backs up its private library, history, progress, covers, settings and site data on its own (Spice settings), automatically too, to the app's backup folder or one of its own; with a separate spice account, its follow list as well
- Restore from More → Backup (spice backups from Spice settings → Import, which still takes exported files). The app restarts to finish; the login isn't in a backup and stays as it is
- No login, password or downloaded chapters go in a backup
- Android's own backup (Google account) now leaves out downloaded chapters, spice data and the WebView's data. With downloads over its 25 MB limit it backed up nothing at all; now the app's settings go

Domains:

- comix keeps moving to new domains as old ones are taken down. The app now reads comix's own list at mycomix.info (at launch, at most twice a day) instead of knowing only comix.ws and comix.to
- More → Domain lists comix's current domains (comix.li, comix.st and comix.ws today) with whether each one answers and how fast, to pick one that works on your connection
- When comix drops the domain in use from its list, or sends its pages to its "We're moving" page (comix.to does now), the app moves to another one by itself and says so
- The site's data comes along on every switch, picked or automatic: settings, content filter, search history, recently viewed, reader and scanlator choices, in the app's pages and in spice mode's. Signed out, nothing has to be set again. A domain that has data of its own gets the data from the one being left
- The login cookies come along too when the new domain has no login of its own; comix may still ask to log in again there
- If every known domain is down, the app checks mycomix.info for a new one; the error page offers comix's next domain
- Links to any comix domain open in the app, on the domain in use

Downloads:

- Downloaded chapters keep working while comix is down or in maintenance, not only offline. comix answering with Cloudflare's "web server is down" errors (520-526, 530) or a 502, 503 or 504 for the chapter now counts as no connection for a minute at a time
- Signed in, a downloaded chapter open when comix goes down reopens from the phone, so the reader tracks the page again (it stayed on page 1 waiting for the account's state) and comments come from what was saved
- The site's error messages ("Http Error", "Down for maintenance") are hidden while comix is down, as they already were offline; up to a dozen could pile up while reading a chapter
- The Downloads screen says "Waiting for comix to come back" instead of waiting for a connection while comix is down

Reader:

- Next and Prev chapter open the new chapter at the top. Signed in, the site waits for the account's saved page in that chapter before scrolling up, so the new chapter could show from the middle (and stay there if that request failed)
- With Prefer scanlator, Next and Prev also start the chosen version at page 1 instead of resuming the page last reached in it
- Prefer this group is the default instead of the site's "Lock to this group": a series read for the first time prefers the group of the chapter open, so Prev and Next keep to that group and fall back to the most liked version where it has no chapter, instead of stopping. Turning Prefer off in a series uses the lock there (remembered per series); turning the lock off too uses neither
- Pulling the chapter list, settings and comments sheets down to close follows the finger more smoothly: the comments drawer is no longer repainted on every move (about 95% less drawing work while pulling it), and moves are applied once per frame
- Scrolling no longer waits on the app's page script anywhere outside those sheets: the listener that lets a sheet be pulled used to sit on the whole page

Series page:

- The recommendation (e.g. "89% recommend · Very Positive (42)") has a row of its own under the cover and title, on one line when it fits, instead of wrapping beside the cover; tapping it still opens the reviews
- Reviews (comix's new section next to Comments) are read-only in private spice mode: no prompt to write one, no Helpful votes and no Report, like comments

## 2.0.0

Spice mode:

- A private session for adult titles: More → Spice mode, or a top bar button (Spice settings → Top bar button); a "Spice" tag shows in the top bar while it's on
- Runs in its own WebView profile: its own pages, login, cookies, site settings and back history, kept apart from the app's; turning it on or off starts the pages over
- Content filter set to erotica and pornographic ("Adult only", the default, or all ratings), and a theme with the site's dark colours and a rose, ruby, coral or magenta accent (or the site's own theme); the site's Theme & content filter can still change both
- Private by default: signed out of comix; Save takes Follow's place (styled like it: tinted with the accent once saved, readable with every accent), and saved titles, the last chapter and page read, and chapters read to the end stay on the phone
- Library and History show the saved titles and spice reading history (covers kept on the phone); series pages mark the chapters read and offer Continue at the page you stopped on
- Comments are read-only, and Follow, Rate, likes and bookmarks are hidden while private
- Export and import the private library, history and progress as a file (merged on import); Clear spice data deletes them and signs spice mode out
- Or use your comix account (copied in when spice mode turns on), or a separate account logged in only in spice mode, each with a warning first
- Optional screen lock (fingerprint, face, PIN or pattern) before spice mode turns on or its settings open
- Screenshots and screen recording are blocked while it's on, which also blanks the app in recent apps; Spice settings → Allow screenshots turns that off (on Android 13 and later the app can then still be left out of recent apps)
- Off at every launch, unless Remember spice mode is on
- Downloads made in spice mode are kept and listed apart, only in spice mode
- No notifications for spice titles
- Needs Android System WebView 123 or newer; More says so on older phones

Series page:

- Tap the cover to see it full size: pinch or double tap to zoom, drag to look around, tap to hide the bars; Save and Share are at the bottom
- The covers in "View all covers" open the same way, with their volume shown

Title grids:

- Titles per row, 2 to 5 (More → App settings → Look & feel), in every grid of titles: the home page's carousels and Latest Updates, and grid view in Browse, your library, groups and collections; smaller text and badges at 4 and 5

Top bar:

- Its buttons sit closer together, spice mode's included
- The account icon is gone: the account is in More (Profile, Account settings)

Site settings:

- The content filter, content preferences, theme and home sections stay as set: a change made in More → Theme & content filter now reaches the pages already open in other tabs (they load again with it, out of sight), and those pages can no longer put their older settings back; in spice mode as well as normal mode
- They're also kept when the app is closed and reopened: Android's WebView saves page storage to disk late, so a change made shortly before closing the app could be lost; the app now keeps its own copy of every change and puts it back when a page starts with an older one

Settings:

- Switches keep one description whatever their state, instead of a different one when on and off
- Block ads no longer shows how many requests it blocked
- New chapters shows how the last check went on a line of its own, under Check every

## 1.10.0

Reader:

- "Prefer this group when prev, next chap" in the reader's chapter list, under "Lock to this group" (also a switch in the reader settings, Chapters): Prev and Next open that group's version of the chapter; when it doesn't have one, the most liked version instead of the first one listed
- Prefer and Lock are one or the other: turning one on turns the other off, and both can be off; the choice is kept per series
- Unlike "Lock to this group", a missing chapter doesn't stop the reader or skip ahead: it reads that one from another group, then goes back to the preferred group
- Groups that split a chapter in parts (189 and 189.2) are read through, and another group's version of the same chapter isn't followed by its second half
- The end of a chapter shows where Next goes ("Next: Ch. 186 · group")

Notifications:

- New chapters of the series you follow on comix show up as phone notifications, from the site's own notification list (signed in); tap one to open the chapter
- Checked every 3 hours by default (1, 3, 6 or 12 in Settings → Notifications), only on a connection and when the battery isn't low; each check opens one small page of the site, without images, and nothing runs in between
- Notifications aren't marked as read on comix
- Before Android asks for permission, Comixium explains what the notifications are for; Not now skips Android's prompt

Updates:

- Comixium checks its GitHub releases on launch (at most every few hours) and in the background, and offers a new version once, with its notes
- Update downloads it, checks it's signed with Comixium's key and installs it; Android asks once to allow installs from Comixium, then on Android 12 and later updates install without a confirmation (Comixium closes when it's done: open it again; older Android versions confirm each install)
- Builds for testing are betas (1.10.0-beta.1, then beta.2 with the next fixes); the release drops the suffix
- With Pre-releases on (Settings → Updates), betas are offered too; with it off, only tested releases
- Settings → Updates: turn checks off, include pre-releases, check now; More shows an available update at the top
- More → About has Check for updates, under the version

Browsing:

- Opening a manga (or any page) switches at once to a skeleton of it while it loads, instead of keeping the old page on screen until the new one is ready; pages opened by the app (search results, More) do the same
- Pages seen in the last 3 minutes open at once from memory: Back, then the same manga again, doesn't wait
- Back to a page the site reloads in full shows its skeleton right away instead of the page you're leaving

Account:

- The account icon in the top bar opens Account settings
- Account settings fit a phone better: no profile card above them, and plain rows with dividers instead of boxes inside boxes, so the text gets more room
- More → Profile shows the profile card and the section menu (they were hidden as on the Library tab)
- Pages opened from More don't show the previous page while loading, and tapping the one already open doesn't load it again
- In the account pages' menu, Followed Titles opens the Library tab and Read History the History tab; Back returns to the account page

Fixes:

- Dismissed or turned-off announcements no longer flash on the home page when going back to it
- Downloaded chapters open offline again: comix now sends chapter data in a binary form that was saved wrongly, so chapters downloaded since that change opened empty; they're prepared again (images kept) the next time Comixium is open and online
- Series downloads find chapters with decimal numbers (189.2) right away instead of after a 12-second wait

## 1.9.0

Downloads:

- Download a chapter for offline reading from the button on its row on a series page, or from the reader's controls (the button can be hidden like the others)
- Download many chapters from a series page's Download button (solid, beside Read): unread (from where you left off), all, or from a chapter number; up to the latest, 5, 10, 25 or any number
- A series download lists each chapter as waiting as soon as it's found (a few seconds each), in More → Downloads and on the series page, without waiting for earlier ones to download
- Pick scanlators in order of preference: each chapter is downloaded once, from the first picked group that has it, so duplicate listings from several groups don't multiply the download
- Downloaded chapters open in the usual reader, with the same controls, settings and comments, with or without a connection, also when the connection drops while Comixium is open
- Signed in, the reader's progress bar follows along in downloaded chapters read offline, and the reading progress reaches your comix account the next time it's online
- No "Http Error" messages while offline
- Comments are saved with each chapter (Download comments, on by default), also for accounts that load comments only on request
- Library has a Downloaded section beside the site's library: downloads by series, with sizes and delete per chapter, per series or all; the offline screen links to it
- More → Downloads shows what's downloading and the download settings: delete chapters once read to the end, download comments, only on Wi-Fi
- Chapter rows show each download's state: waiting, progress (the same as in More → Downloads, from finding the pages to the last image), done, failed
- Downloading doesn't count as reading: progress and history on comix stay as they were
- Keep the app open while chapters are prepared (a few seconds each); pages keep downloading in the background, and waiting or unfinished downloads resume the next time the app opens
- Chapters downloaded with the first 1.9.0 build are updated for the new reader the next time the app is open and online; their images are kept

Fixes:

- No sideways stretch on any page, including the library
- Series pages keep the badges and stats beside the cover unless the title is very long; they used to move under it, leaving the title alone beside the cover, whenever they ran even slightly past it

## 1.8.0

Crash reports:

- If Comixium closes unexpectedly, the next launch shows what went wrong, to copy or share; the report stays on your phone unless you share it
- On Android 11 and up, this includes crashes inside the page engine and the app freezing

## 1.7.1

Reader settings:

- Redesigned: switches for on/off options, compact selectors for choices
- Grouped into Tapping, Screen & keys, and Controls
- Options that don't apply right now are greyed out, like tap zone size with tapping off
- Pick the control buttons shown with chips

## 1.7.0

New signing key:

- Uninstall Comixium before installing this version; Android won't install it over older ones
- Log in again afterwards, and set your app settings again

Theme & content filter:

- Opens as a full page instead of a bottom sheet
- Content preferences opens as its own page; Back returns to theme and content filter

## 1.6.0

Series page (mobile optimizations):

- Title sits next to the cover, with tags, rank and score below it
- Tags, rank and score move under the cover when the title is long

Top bar:

- Settings gear removed; theme and content filter live in More
- No search icon on Browse, which has its own search box

Theme & content filter:

- Opens as a bottom sheet that closes with a swipe down or Back

More:

- Shorter: account, browse shortcuts in a grid, settings and about
- App options moved to their own App settings page
- Notifications and Backup left the account list; they're in the top bar and on the profile page

App settings:

- Back animation can be turned off
- Back animation speed: fast, normal or slow
- Clear cache shows how much space the cache uses and how much was freed

## 1.5.0

Reader:

- Chapter list and settings sheets close by swiping down; no close buttons
- Comments open as a pull-out drawer from the bottom
- Controls bar stays centred when the progress bar is on the side
- Choose which control buttons to show with checkboxes
- Reading position stays put when something on the page loads or changes size

## 1.4.0

Reader settings:

- One settings button: the reader's gear opens a single sheet with every reader option
- Help button removed; its touch info is at the bottom of the settings sheet

Tapping:

- Tap to turn pages (paged) and tap to scroll (long strip) can each be turned off
- Tap zones on the left and right, or at the top and bottom
- Small, medium or large tap zones
- Inverted tap zones
- Show controls with a double tap, a single tap, or not at all

More reader options:

- Inverted volume keys
- Long-press image menu can be turned off

Navigation:

- Back closes open popups first: reader settings, chapter list, comments, menus and dropdowns
- No back gesture animation when Back only closes a popup
- No sideways stretch when a swipe reaches the edge of the page

## 1.3.0

Smoother:

- Back gesture follows the finger and settles faster
- Page titles crossfade instead of popping
- Loading bar animates smoothly
- Background tabs pause while hidden
- Removed always-running logo animations that cost scrolling smoothness
- Lighter page monitoring while scrolling

Mobile optimizations (on by default, More → Settings):

- Library folders shown as chips instead of a cut-off scrolling row
- All library sort options visible
- Library and History skip the profile card
- Profile stats fit the screen
- Popular groups counts no longer cut off
- Reader settings, chapter list and small dialogs open as bottom sheets
- No stuck hover highlights after a tap
- No scrollbars, site footer or breadcrumbs
- Home carousels without arrow buttons (swipe instead)
- Chip rows that scroll sideways fade at the edge to show there's more

Home page:

- Close button on announcements and the share bar
- Toggles for both in More → Home page

## 1.2.0

Navigation:

- Back from a series page opened from the reader returns to where the series was opened from
- Back leaves the reader in one step instead of going through every chapter read
- Back gesture shows a preview animation on Android 14+

Reader controls:

- Layout options: rail, bar or minimal
- Position options: top or bottom, left, center or right
- Large size option for bigger touch targets
- Controls stay clear of the progress bar
- Set from the reader's help button or More → Reader controls

## 1.1.0

New look:

- Now uses original comix logo for branding

Reader:

- Touch controls guide replaces the keyboard shortcuts help
- Double tap to show or hide reader controls
- Tap the left or right edge to scroll in long strip mode
- Pinch to zoom on chapter pages
- Edge taps and pinch zoom can be turned off in More → Reader

## 1.0.0

First release:

- comix.ws as a native Android app, with pages rendered by the site itself

Navigation:

- Bottom tabs for Home, Browse, Library, History and More
- Native top bar with back, page title, search, site settings and log in
- Native search with recent searches

Ad blocking:

- Removes the popunder and promo banners
- Blocks third-party ad and tracker hosts
- Blocks redirects to other sites that weren't tapped

Reader:

- Full screen, keeps the screen on
- Volume keys turn pages

Other:

- App colours follow the site theme
- Share button on series pages
- Long-press images to save, share or copy them
- File uploads and downloads, including library backups
- Opens comix.ws and comix.to links from other apps
- Falls back to comix.to when comix.ws is down
- Email and password log in (Google sign-in doesn't work inside apps)
