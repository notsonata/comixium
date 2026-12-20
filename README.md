<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
    <img alt="Comixium" src="docs/images/logo-light.svg" width="380">
  </picture>
</h1>

<p align="center">
  <b>Comixium is an unofficial Android app for comix (comix.ws, comix.li, comix.st).</b><br>
  Read manga, manhwa and manhua on the site you know, with native navigation, a better reader, offline chapters and no ads.
</p>

<p align="center">
  <a href="https://github.com/notsonata/comixium/releases/latest"><img alt="Download the APK" src="https://img.shields.io/badge/Download-APK-66E8FA?style=for-the-badge&logo=android&logoColor=66E8FA&labelColor=22282A"></a>
</p>

<p align="center">
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white">
  <img alt="No ads" src="https://img.shields.io/badge/ads-blocked-22282A?labelColor=66E8FA">
  <img alt="MIT License" src="https://img.shields.io/badge/license-MIT-22282A?labelColor=66E8FA">
</p>

| Home | Series | Reader | Spice mode | More |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/images/screen-home.png" width="160" alt="Comixium home tab"> | <img src="docs/images/screen-series.png" width="160" alt="Comixium series page"> | <img src="docs/images/screen-reader.png" width="160" alt="Comixium full screen reader"> | <img src="docs/images/screen-spice.png" width="160" alt="Comixium spice mode settings"> | <img src="docs/images/screen-more.png" width="160" alt="Comixium More tab"> |

## Features

- **No ads.** The popunder, promo banners and known ad and tracker hosts are blocked, with nothing to set up.
- **Feels like an app.** Bottom tabs that keep their place, a native top bar and search, Back that closes popups first, pull to refresh.
- **A better reader.** Tap zones, volume keys, full screen, movable controls and a preferred scanlator per series.
- **Downloads.** Read chapters offline, comments included.
- **Notifications.** New chapters of the series you follow, and new versions of the app.
- **Backups.** Automatic backups to a folder of your own: settings, what comix keeps on the phone, and your comix follow list.
- **Spice mode.** A private session for adult titles, kept apart from everything else.
- **Still comix.** Every page is the site's own, in your site theme, with your comix account.

The full list is in [docs/FEATURES.md](docs/FEATURES.md).

## Why Comixium

### Instead of the comix PWA

comix can be installed from the browser as a web app ([comix.ws/pwa](https://comix.ws/pwa)). That gives a home screen icon and a window without the address bar, but inside it's the same website:

| | comix PWA | Comixium |
| --- | --- | --- |
| Ads | The site's ads and pop-ups, unless the browser blocks them | Blocked, along with known trackers |
| Getting around | The site's menus; Back steps through browser history | Tabs that keep their place, Back that closes popups first, pull to refresh |
| Reader | The site's reader | The site's reader plus tap zones, volume keys, full screen and movable controls |
| Offline | Doesn't open without a connection | Downloaded chapters, comments included |
| New chapters | No notifications | Phone notifications for the series you follow |
| A domain taken down | Tied to the domain it was installed from | Follows comix to its current domains (from mycomix.info), settings included |
| Private reading | Not in the web app | Spice mode |
| Runs on | Android, iPhone, computers | Android 8.0 and up |
| Installing | From the browser, nothing else needed | An APK from GitHub; updates are offered in the app |

The PWA is the better pick on an iPhone or a computer, or if you'd rather not install an app from outside the Play Store. Both use the same comix account, so follows and reading history carry over either way.

### Instead of Mihon

[Mihon](https://mihon.app) (and Tachiyomi before it) is a great reader for pulling manga from many sites into one library. Comixium does one thing: it's comix, as an app.

- **Your comix account is your library.** Follows, reading history, collections and ratings are the ones on the site, so they match comix in your browser and on any other device. Mihon keeps its own library on the phone, separate from your comix account.
- **All of comix, not just the chapters.** Comments, ratings, collections, groups, community pages, notifications and the site's AniList and MangaBaka sync all work, because they're the site's own pages.
- **Nothing to install or wait on.** Mihon reads each site through an extension that pulls chapters out of its pages; when the site changes, the extension can stop working until someone updates it. Comixium shows comix's own pages, so new site features show up right away and reading keeps working. Only the app's own additions (tap zones, ad clean-up, layout fixes) can go stale, and a daily check flags that.

Pick Mihon instead if you want one library across many sites, or a library that doesn't need an account. Comixium reads from comix only, and needs a connection for everything except downloaded chapters.

## Install

1. Download `comixium-<version>.apk` from the [latest release](https://github.com/notsonata/comixium/releases/latest).
2. Open it on your phone and allow installs from your browser or files app when Android asks.
3. Log in with your comix email and password.

**Updating:** Comixium offers new versions itself (Settings → Updates). Installing the newer APK over the old one works too. Login and settings are kept.

**Betas:** newer builds appear on the [releases page](https://github.com/notsonata/comixium/releases) as betas (`2.0.0-beta.1`, `beta.2`…) before they've been tested on a phone; the release drops the suffix. The latest release is always the newest tested one. To be offered betas in the app, turn on Settings → Updates → Pre-releases.

**Coming from a version before 1.7.0:** uninstall it first. 1.7.0 is signed with a new key, so Android won't install it over older versions. You'll need to log in again.

**Checking a download:** every APK from 1.7.0 on is signed with the certificate whose SHA-256 is `ba6780acf4966f6daa0e9829b6233eb8ac5ba153e66a3d58edb8237f7df281e9`. Android refuses updates signed with any other key.

Requires Android 8.0 or newer.

## FAQ

<details>
<summary><b>Is this an official comix app?</b></summary>
<br>
No. Comixium is an unofficial app. All content comes from comix, shown by the site itself.
</details>

<details>
<summary><b>Why can't I sign in with Google?</b></summary>
<br>
Google blocks its sign-in inside apps that display web pages, so the button is hidden. Use your comix email and password instead.

The same goes for MangaBaka's Google sign-in when connecting MangaBaka from comix's own Sync tab (More → Sync): the app says so instead of opening it. Sign in to MangaBaka another way there (email, Discord, AniList, MyAnimeList), or connect from comix in a browser once; comix keeps the connection with your account, so the app syncs too.
</details>

<details>
<summary><b>How do downloads work?</b></summary>
<br>
Tap the download button next to a chapter, or a series page's Download button to pick many (unread, all, or from a chapter; how many; which scanlators). The app opens each chapter out of sight and saves what the site's reader needs: the page, the chapter data, the comments if wanted, and the images. Keep Comixium open while chapters are prepared (a few seconds each); the images keep downloading in the background. Downloaded chapters are in Library → Downloaded and open in the usual reader, with or without a connection; offline, the reader's chapter list is empty, but Prev and Next move between downloaded chapters. They're stored inside the app, so uninstalling removes them. More → Downloads shows what's downloading and has the settings. Opening a chapter to download it doesn't mark it read on comix.
</details>

<details>
<summary><b>comix is down or in maintenance. Can I still read?</b></summary>
<br>
Downloaded chapters, yes. Library → Downloaded and More → Downloads are part of the app, and the chapters open from the phone. When comix answers that it's down (Cloudflare's "web server is down" errors, or maintenance), the app treats that like having no connection, a minute at a time: a downloaded chapter already open reopens from the phone, its comments come from what was saved, and the site's error messages are hidden. If comix's server doesn't answer at all, that kicks in once Cloudflare reports it, which takes from a few seconds to over a minute. Everything else needs comix; its error page offers comix's other domains and the downloaded chapters.
</details>

<details>
<summary><b>Is my data backed up? What if comix goes away?</b></summary>
<br>
More → Backup makes backups to a folder you pick on the phone (Documents works), by hand or automatically (every 12 hours to weekly, keeping the newest few). They stay when the app is uninstalled. Each backup is one zip with the app's settings, what comix keeps on the phone (its settings, search history, recently viewed, reader choices) and, signed in, your comix account: the follow list as comix exports it (CSV, the titles' links, MyAnimeList XML) and your whole reading history and library as JSON and CSV. A trackers folder lists each title with its AniList, MyAnimeList, MangaUpdates, MangaDex and MangaBaka ids; for spice mode it has the library and history with chapters read, and a MyAnimeList XML file that AniList's import (and other trackers') takes. comix keeps the follow list on its servers, so a backup asks comix for it and keeps the last one it got: a backup made while comix is down still has it, with its date, and More → Backup can save it to Downloads for comix's own Import or another tracker. Spice mode backs up its private library, history, progress and covers on its own, optionally to a separate folder (Spice settings). No login or password is in a backup, and downloaded chapters aren't either. Restore one from More → Backup (spice ones from Spice settings → Import); the app restarts to finish.
</details>

<details>
<summary><b>What is spice mode?</b></summary>
<br>
A separate session for adult titles: More → Spice mode, or the top bar button (turned on in Spice settings). It runs in its own WebView profile, so its login, cookies, site settings, history and downloads are kept apart from the app's, and nothing from it shows outside spice mode. By default it's signed out of comix: Save (in place of Follow) and the chapters you read are kept on the phone only, in Library and History, and comments and reviews are read-only. Spice settings can switch it to your comix account (what you read then goes to that account, on every device) or to a separate account. It can ask for the phone's screen lock before turning on, and blocks screenshots (which also hides the app in recent apps) while on, unless screenshots are allowed in Spice settings. Its private library and history can be backed up automatically (optionally to a folder of their own) or exported by hand, in Spice settings, and synced to a MangaBaka library as private entries on a "Comixium: Spice" list, in More → Sync.
</details>

<details>
<summary><b>comix moved to a new domain. Does the app still work?</b></summary>
<br>
Yes. The app reads comix's list of current domains at mycomix.info and moves on by itself when the one in use is dropped or unreachable. The domain can also be picked by hand in More → Domain, which shows whether each one answers. The site's settings and history in the app (and in spice mode) come along on every switch, so nothing has to be set again when signed out. The login cookies come along when the new domain has none of its own, but comix may still ask you to log in again there.
</details>

<details>
<summary><b>Something looks off after a site update</b></summary>
<br>
The app hooks into parts of the site, and a daily check flags when comix changes them, so fixes usually follow quickly. In the meantime, turning off <b>Mobile optimizations</b> in More → App settings shows the site's own layout.
</details>

<details>
<summary><b>Where are the settings?</b></summary>
<br>
While reading, the gear in the reader controls opens every reader option in one sheet: tapping, volume keys, zoom, full screen, controls layout and the site's own reader settings. More → App settings has the same reader options plus home page blocks, titles per row, notifications, updates, mobile optimizations, the back animation and its speed, ad blocking and cache. The site's general settings (theme, content filter) open from More → Theme & content filter. Spice mode has its own in More → Spice settings: switching, content filter, theme, account, screen lock, screenshots and backup.
</details>

<details>
<summary><b>Does the app collect any data?</b></summary>
<br>
No. There is no analytics or tracking of its own. It only talks to comix (its domains, and mycomix.info for the list of them) and the image servers it uses, plus any site opened from a tapped link, and MangaBaka only if you connect spice mode's sync to it, and it blocks known trackers. The update check asks GitHub for Comixium's releases, without anything about you (it can be turned off in Settings → Updates). Downloaded chapters stay on the phone.
</details>

## What's new

See [Releases](https://github.com/notsonata/comixium/releases) or [CHANGELOG.md](CHANGELOG.md).

## Building from source

See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) for how the app works, building, tests, the daily site check and the release process.

## Credits

- Content: comix ([mycomix.info](https://mycomix.info) lists its domains). Comixium is not affiliated with comix.
- Fonts: Poppins and JetBrains Mono, SIL Open Font License
- Icons: drawn from [Lucide](https://lucide.dev), ISC License
- Ad and tracker list: [StevenBlack/hosts](https://github.com/StevenBlack/hosts), MIT License

Licence texts are in [`third_party/`](third_party).

## License

Comixium's code is released under the [MIT License](LICENSE). The comix name, logo and site content belong to their owners and aren't covered by it.
