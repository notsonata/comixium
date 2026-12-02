<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
    <img alt="Comixium" src="docs/images/logo-light.svg" width="380">
  </picture>
</p>

<p align="center">
  <b>comix as a real Android app.</b><br>
  The site you know and love, with native navigation, a better reader and no ads.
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
| <img src="docs/images/screen-home.png" width="160" alt="Home tab"> | <img src="docs/images/screen-series.png" width="160" alt="Series page"> | <img src="docs/images/screen-reader.png" width="160" alt="Full screen reader"> | <img src="docs/images/screen-spice.png" width="160" alt="Spice settings"> | <img src="docs/images/screen-more.png" width="160" alt="More tab"> |

## Why Comixium

[Mihon](https://mihon.app) (and Tachiyomi before it) is a great reader for pulling manga from many sites into one library. Comixium does one thing: it's comix, as an app.

- **Your comix account is your library.** Follows, reading history, collections and ratings are the ones on the site, so they match comix in your browser and on any other device. Mihon keeps its own library on the phone, separate from your comix account.
- **All of comix, not just the chapters.** Comments, ratings, collections, groups, community pages, notifications and the site's AniList and MangaBaka sync all work, because they're the site's own pages.
- **Nothing to install or wait on.** Mihon reads each site through an extension that pulls chapters out of its pages; when the site changes, the extension can stop working until someone updates it. Comixium shows comix's own pages, so new site features show up right away and reading keeps working. Only the app's own additions (tap zones, ad clean-up, layout fixes) can go stale, and a daily check flags that.
- **The reader you already know**, with app extras on top: tap zones, volume keys, full screen, movable controls.
- **No ads**, with nothing to set up.

Pick Mihon instead if you want one library across many sites, or a library that doesn't need an account. Comixium reads from comix only, and needs a connection for everything except downloaded chapters.

## Features

**Feels like an app, not a website**

- Bottom tabs for Home, Browse, Library, History and More, each remembering where you were
- Native top bar, search with recent searches, and Back that goes where you expect (popups close first)
- Pages switch at once to a skeleton while they load, and pages seen in the last few minutes open instantly, Back included
- Pull to refresh, proper offline and site-down screens
- Switches to comix.to automatically when comix.ws is down

**Reads better**

- Full screen chapters that keep the screen awake
- Double tap to show the controls, tap the edges to turn pages or scroll, pinch to zoom
- Tapping is fully adjustable: zones on the sides or top and bottom, three sizes, inverted, or off
- Volume keys turn pages, normal or inverted
- Reader controls can be moved, resized and trimmed: rail or bar; top or bottom; left, center or right; tick which buttons show
- Every reader option in one settings sheet, opened from the gear while reading
- Prefer a scanlator per series: Prev and Next open its version of each chapter, or the most liked one when it has none

**No ads**

- Removes the popunder that opens on the first tap, and the promo banners
- Blocks known ad and tracker hosts
- Other sites only open when a link to them is actually tapped

**Looks like comix**

- Every page is drawn by comix itself, so it looks and works like the site
- App colours follow the theme picked in the site's settings
- Mobile optimizations tidy up the spots where the site still acts like a desktop page

**Downloads**

- Download one chapter from the button beside it, or many from a series page's Download button: unread, all, or from a chapter; any number of them; from the scanlators you prefer, one version per chapter
- Downloaded chapters open in the usual reader, comments included, with no connection; find them in Library → Downloaded
- Optionally delete chapters once read, or only download on Wi-Fi
- Downloading doesn't count as reading: reading progress and history on comix stay as they were

**Notifications and updates**

- New chapters of the series you follow show up as phone notifications (signed in), checked every few hours in the background
- New versions of Comixium are offered in the app, with what's new; one tap downloads and installs them

**Spice mode**

- A private session for adult titles, turned on from More or a top bar button: its own pages, login, site settings and downloads, kept apart from the rest of the app
- Content filter set to erotica and pornographic (or all ratings), with the site's dark colours and a rose, ruby, coral or magenta accent
- Private by default: signed out of comix, with saved titles, history and the page you stopped on kept only on the phone (Library and History show them); export and import them as a file
- Or use your comix account, or a separate account only for spice mode
- Optional fingerprint, face or PIN before it turns on; screenshots blocked and the app hidden from recent apps while it's on (screenshots can be allowed); off at every launch unless remembered
- Needs Android System WebView 123 or newer

**Handy extras**

- Share any series; tap a series cover to see it full size and zoom in; long-press an image to save or share it
- Downloads and library backups work
- comix links from other apps can open in Comixium (on Android 12 and up, turn on its links under App info → Open by default)
- Hide the home page announcements and share bar
- Show 2 to 5 titles per row in grids of titles (the home page, and grid view in Browse, your library and collections)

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
No. Comixium is an unofficial app. All content comes from comix.ws, shown by the site itself.
</details>

<details>
<summary><b>Why can't I sign in with Google?</b></summary>
<br>
Google blocks its sign-in inside apps that display web pages, so the button is hidden. Use your comix email and password instead.
</details>

<details>
<summary><b>How do downloads work?</b></summary>
<br>
Tap the download button next to a chapter, or a series page's Download button to pick many (unread, all, or from a chapter; how many; which scanlators). The app opens each chapter out of sight and saves what the site's reader needs: the page, the chapter data, the comments if wanted, and the images. Keep Comixium open while chapters are prepared (a few seconds each); the images keep downloading in the background. Downloaded chapters are in Library → Downloaded and open in the usual reader, with or without a connection; offline, the reader's chapter list is empty, but Prev and Next move between downloaded chapters. They're stored inside the app, so uninstalling removes them. More → Downloads shows what's downloading and has the settings. Opening a chapter to download it doesn't mark it read on comix.
</details>

<details>
<summary><b>What is spice mode?</b></summary>
<br>
A separate session for adult titles: More → Spice mode, or the top bar button (turned on in Spice settings). It runs in its own WebView profile, so its login, cookies, site settings, history and downloads are kept apart from the app's, and nothing from it shows outside spice mode. By default it's signed out of comix: Save (in place of Follow) and the chapters you read are kept on the phone only, in Library and History, and comments are read-only. Spice settings can switch it to your comix account (what you read then goes to that account, on every device) or to a separate account. It can ask for the phone's screen lock before turning on, and blocks screenshots (which also hides the app in recent apps) while on, unless screenshots are allowed in Spice settings. Back up the private library and history with Export in Spice settings.
</details>

<details>
<summary><b>comix.ws is down. Does the app still work?</b></summary>
<br>
Yes. It retries on comix.to automatically for the rest of the session. The two domains keep separate logins, so you may need to log in again there. The domain can also be switched by hand in More → App settings.
</details>

<details>
<summary><b>Something looks off after a site update</b></summary>
<br>
The app hooks into parts of the site, and a daily check flags when comix changes them, so fixes usually follow quickly. In the meantime, turning off <b>Mobile optimizations</b> in More → App settings shows the site's own layout.
</details>

<details>
<summary><b>Where are the settings?</b></summary>
<br>
While reading, the gear in the reader controls opens every reader option in one sheet: tapping, volume keys, zoom, full screen, controls layout and the site's own reader settings. More → App settings has the same reader options plus home page blocks, titles per row, notifications, updates, mobile optimizations, the back animation and its speed, ad blocking, domain and cache. The site's general settings (theme, content filter) open from More → Theme & content filter. Spice mode has its own in More → Spice settings: switching, content filter, theme, account, screen lock, screenshots and backup.
</details>

<details>
<summary><b>Does the app collect any data?</b></summary>
<br>
No. There is no analytics or tracking of its own. It only talks to comix.ws / comix.to and the image servers they use, plus any site opened from a tapped link, and it blocks known trackers. The update check asks GitHub for Comixium's releases, without anything about you (it can be turned off in Settings → Updates). Downloaded chapters stay on the phone.
</details>

## What's new

See [Releases](https://github.com/notsonata/comixium/releases) or [CHANGELOG.md](CHANGELOG.md).

## Building from source

See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) for how the app works, building, tests, the daily site check and the release process.

## Credits

- Content: [comix.ws](https://comix.ws). Comixium is not affiliated with comix.
- Fonts: Poppins and JetBrains Mono, SIL Open Font License
- Icons: drawn from [Lucide](https://lucide.dev), ISC License
- Ad and tracker list: [StevenBlack/hosts](https://github.com/StevenBlack/hosts), MIT License

Licence texts are in [`third_party/`](third_party).

## License

Comixium's code is released under the [MIT License](LICENSE). The comix name, logo and site content belong to their owners and aren't covered by it.
