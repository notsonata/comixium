// Daily check that comix still has everything Comixium hooks into.
// Loads the live site in Chromium at phone size with the app's injected page script (the same
// script and stylesheet the app ships) and checks each dependency. Prints a Markdown report;
// exits 1 if any check fails on a page that loaded, 2 if the site couldn't be reached at all.
// GitHub's runners sometimes get Cloudflare's "checking your browser" page: the script waits for it
// to clear and retries; checks on pages that stay behind it are reported as skipped, not failed.
//
// usage: node scripts/site-check/check.mjs [--base https://comix.ws]
import { chromium } from 'playwright';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const inject = join(root, 'app/src/main/assets/inject');
const BASE = (process.argv.includes('--base') ? process.argv[process.argv.indexOf('--base') + 1] : 'https://comix.ws').replace(/\/$/, '');
const pageScript = readFileSync(join(inject, 'comixium.js'), 'utf8')
  .replace('__COMIXIUM_CSS__', JSON.stringify(readFileSync(join(inject, 'comixium.css'), 'utf8')));
const collectScript = readFileSync(join(inject, 'collect.js'), 'utf8');
const alertsScript = readFileSync(join(inject, 'alerts.js'), 'utf8');
const exportScript = readFileSync(join(inject, 'export.js'), 'utf8');

const results = [];
let section = '';
let blockedSection = false;
const check = (name, ok, detail = '', affects = '') =>
  results.push({ section, name, ok: !!ok, skipped: blockedSection, detail, affects });
const wait = ms => new Promise(r => setTimeout(r, ms));
/** A saved answer's bytes (base64 from collect.js; the chapter data is binary). */
const answerBytes = a => a.data !== undefined ? Buffer.from(a.data, 'base64') : a.body;
/** Polls fn until it returns something truthy or the time is up; returns the last value. */
async function until(fn, ms = 8000) {
  const end = Date.now() + ms;
  let v = null;
  while (!(v = await fn().catch(() => null)) && Date.now() < end) await wait(250);
  return v;
}
// Cloudflare sometimes lets a page load but challenges the requests it makes for its data (lists,
// genres). Checks that need that data are reported as skipped, not failed, once that happened.
let dataChallenged = false;
const checkData = (name, ok, detail = '', affects = '') =>
  results.push({ section, name, ok: !!ok, skipped: blockedSection || (!ok && dataChallenged), detail, affects });

const browser = await chromium.launch();
const ctx = await browser.newContext({
  userAgent: 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36',
  viewport: { width: 412, height: 915 }, isMobile: true, hasTouch: true,
});
await ctx.addInitScript({ content: 'window.__msgs=[];window.ComixiumNative={postMessage:function(s){window.__msgs.push(JSON.parse(s));}};' + pageScript });
const page = await ctx.newPage();
const errors = [];
page.on('response', r => {
  const h = r.headers();
  if (h['cf-mitigated'] === 'challenge' || ([403, 503].includes(r.status()) && /cloudflare/i.test(h.server || '') && ['xhr', 'fetch'].includes(r.request().resourceType()))) dataChallenged = true;
});
page.on('pageerror', e => { if (/comixium/i.test(e.stack || '')) errors.push(e.message); });
const lastState = () => page.evaluate(() => [...window.__msgs].reverse().find(m => m.t === 'state') || null);

const challenged = (p = page) => p.evaluate(() =>
  /__cf_chl/.test(location.href) ||
  /just a moment|attention required|verify(ing)? you are human|checking your browser/i
    .test(document.title + ' ' + ((document.body && document.body.innerText) || '').slice(0, 400)) ||
  !!document.querySelector('#challenge-form, #challenge-running, iframe[src*="challenges.cloudflare.com"]:not(.auth iframe)'),
).catch(() => true);

/**
 * Loads a page, waiting out Cloudflare challenges. Returns true if the real page loaded.
 * Bounded so a runner stuck behind challenges can't run for long: two attempts per page, and once
 * the overall budget is spent, the remaining pages are skipped.
 */
const started = Date.now();
const BUDGET_MS = 9 * 60 * 1000;
async function open(path, p = page) {
  for (let attempt = 0; attempt < 2 && Date.now() - started < BUDGET_MS; attempt++) {
    await p.goto(BASE + path, { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
    for (let i = 0; i < 15 && await challenged(p); i++) await wait(1000); // challenges usually clear in a few seconds
    if (!(await challenged(p))) {
      await p.waitForLoadState('networkidle', { timeout: 15000 }).catch(() => {});
      await wait(1500);
      blockedSection = false;
      return true;
    }
    await wait(5000);
  }
  blockedSection = true; // checks in this section are reported as skipped
  return false;
}

try {
  // --- Home -----------------------------------------------------------------------------------
  section = 'Home';
  await open('/');
  check('App page script runs', await page.evaluate(() => !!window.__comixium), errors.join('; '), 'everything below');
  const diag = await page.evaluate(() => JSON.stringify({
    url: location.href, title: document.title,
    top: [...(document.querySelector('#app-root') || document.body).children].slice(0, 6).map(e => e.tagName + '.' + e.className).join(' '),
    css: document.styleSheets.length, bg: getComputedStyle(document.documentElement).getPropertyValue('--bg'),
    text: document.body.innerText.replace(/\s+/g, ' ').slice(0, 160),
  }));
  check('Header `.topnav`', await page.$('.topnav'), diag, 'native top bar replaces it; site header would show twice');
  check('Header hidden by app stylesheet', await page.evaluate(() => getComputedStyle(document.querySelector('.topnav') || document.body).visibility === 'hidden'), '', 'double header');
  check('Log in button `.topnav .login-btn`', await page.$('.topnav .login-btn'), '', 'native Log in button, logged-in detection, Library/History prompt');
  check('Settings button `.topnav .settings button`', await page.$('.topnav .settings button'), '', 'More → Theme & content filter');
  const st = await lastState();
  check('Page state reaches the app', st, '', 'titles, login state, theme sync');
  check('Theme variables (--bg, --accent, --text)', st && st.theme && st.theme.bg && st.theme.accent && st.theme.text, st ? JSON.stringify({ bg: st.theme.bg, accent: st.theme.accent }) : '', 'native colours follow the site theme');
  check('Logged-out state detected', st && st.auth === 'out', st ? `auth=${st.auth}` : '', 'Library/History log-in prompt');
  await wait(3500); // the site adds its popunder link every 3 s
  check('No full-screen popunder link left on the page', await page.evaluate(() => ![...document.querySelectorAll('body > a')].some(a => !a.textContent.trim() && getComputedStyle(a).position === 'fixed' && getComputedStyle(a).display !== 'none')), '', 'ad blocking');
  check('Promo banner hidden', await page.evaluate(() => ![...document.querySelectorAll('.home-banner, a[href*="utm_source=comix"]')].some(e => e.offsetParent !== null)), '', 'ad blocking');

  section = 'Mobile layer';
  check('Mobile optimizations active (`data-cx-mobile`)', await page.evaluate(() => document.documentElement.hasAttribute('data-cx-mobile')), '', 'mobile optimizations');
  check('Site hover rules moved under (hover: hover)', await page.evaluate(() => { let bare = 0; const walk = (rules, inHover) => { for (const r of rules) { if (r.type === 1 && r.selectorText && r.selectorText.includes(':hover') && !inHover) bare++; else if (r.cssRules) walk(r.cssRules, inHover || /hover/.test(r.conditionText || '')); } }; for (const s of document.styleSheets) { try { walk(s.cssRules, false); } catch (e) {} } return bare === 0; }), '', 'no sticky hover after taps');
  check('Footer `footer.footer` hidden', await page.evaluate(() => { const f = document.querySelector('footer.footer'); return !!f && f.offsetParent === null; }), '', 'footer hidden in the app');
  check('Announcements `aside.announce` get a close button', await page.$('aside.announce .cx-close'), '', 'dismissible announcements');
  check('Announcements are shown once checked (hidden until then, so dismissed ones never flash)', await page.evaluate(() => [...document.querySelectorAll('aside.announce')].every(a => a.classList.contains('cx-checked') && getComputedStyle(a).display !== 'none')), '', 'dismissible announcements');
  check('Share bar `.share-block` gets a close button', await page.$('.share-block .cx-close'), '', 'dismissible share bar');
  check('Carousel arrows `.section__controls .nav-btn` hidden', await page.evaluate(() => { const b = document.querySelector('.section__controls .nav-btn:not(.nav-btn--kebab)'); return !!b && b.offsetParent === null; }), '', 'cleaner home carousels');
  {
    // Titles per row (App settings → Look & feel): the carousels' slides (Swiper, `slidesPerView: 'auto'`)
    // and the Latest Updates grid follow the setting, and a swipe still lands on a slide's edge.
    await page.evaluate(() => window.__comixium.setPrefs({ gridCols: '4' })); await wait(700);
    const cols = await page.evaluate(() => {
      const rail = document.querySelector('.rail-swiper:not(.hcoll-swiper)'), grid = document.querySelector('.grid-updates');
      if (!rail || !grid || !rail.swiper) return null;
      const w = rail.getBoundingClientRect().width, slide = rail.querySelector('.swiper-slide').getBoundingClientRect().width;
      rail.swiper.slideNext(0);
      const edge = Math.round(rail.swiper.slides[rail.swiper.activeIndex].getBoundingClientRect().left - rail.getBoundingClientRect().left);
      rail.swiper.slideTo(0, 0);
      return { perView: Math.round(w / slide * 10) / 10, gridCols: getComputedStyle(grid).gridTemplateColumns.split(' ').length, edge };
    });
    await page.evaluate(() => window.__comixium.setPrefs({ gridCols: '2' })); await wait(300);
    check('Titles per row: 4 across in the home carousels (`.rail-swiper .swiper-slide`) and Latest Updates (`.grid-updates`)',
      cols && cols.perView > 4 && cols.perView < 4.6 && cols.gridCols === 4 && Math.abs(cols.edge) <= 1, JSON.stringify(cols), 'home page titles per row');
  }

  section = 'Dialogs';
  await page.evaluate(() => window.__comixium.openLogin()); await wait(800);
  check('Log in dialog opens (`.auth`)', await page.$('.auth'), '', 'native Log in button');
  check('Google sign-in hidden (`.auth__socials`)', await page.evaluate(() => { const s = document.querySelector('.auth__socials'); return !s || s.offsetParent === null; }), '', 'Google button would show and fail');
  check('Dialog reported as open', (await lastState())?.dialog === true, '', 'Back closes dialogs');
  await page.evaluate(() => window.__comixium.closeDialog()); await wait(600);
  check('Log in dialog closes (`.modal__close`)', !(await page.$('.auth')), '', 'Back closes dialogs');
  await page.evaluate(() => window.__comixium.openRegister()); await wait(900);
  check('Create-account link (`.auth .modal__link`) opens the sign-up form (`.modal__title`)', await page.evaluate(() => /create your account/i.test((document.querySelector('.auth .modal__title, .auth__title') || {}).textContent || '')), '', 'More → Create an account');
  await page.evaluate(() => window.__comixium.closeDialog()); await wait(500);
  await page.evaluate(() => window.__comixium.openSettings()); await wait(700);
  check('Site settings dialog (`.settings-dialog`)', await page.$('.settings-dialog'), '', 'More → Theme & content filter');
  check('Site settings fill the page (`.settings-dialog__panel`)', await page.evaluate(() => { const p = document.querySelector('.settings-dialog__panel'); if (!p) return false; const r = p.getBoundingClientRect(); return Math.abs(r.top) < 2 && Math.abs(r.height - innerHeight) < 2; }), '', 'Theme & content filter page');
  await until(() => page.$('.settings-advanced-row'));
  await page.evaluate(() => document.querySelector('.settings-advanced-row')?.click());
  const sub = await until(async () => (await lastState())?.sub === 'Content preferences' && 'Content preferences');
  checkData('Content preferences view has a back button (`.settings-dialog__back`)', sub, String((await lastState())?.sub), 'Content preferences title in the top bar, Back to the main settings');
  await page.evaluate(() => window.__comixium.closeDialog());
  checkData('Back from Content preferences returns to the main settings', sub && await until(() => page.$('.settings-dialog .settings-advanced-row')), '', 'Back inside Theme & content filter');
  await page.evaluate(() => window.__comixium.closeDialog()); await wait(500);
  {
    // The site's settings (settings_v2) are read once per page and the app keeps several pages open:
    // a change made in one has to reach the others (the page script reloads an out-of-sight page
    // whose settings changed elsewhere, and keeps a page from writing its outdated copy back).
    const other = await ctx.newPage();
    await other.addInitScript({ content: 'Object.defineProperty(document, "hidden", { get: () => true });' });
    await other.goto(BASE + '/', { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {}); await wait(2500);
    let reloaded = 0; other.on('load', () => reloaded++);
    const ratings = p => p.evaluate(() => { try { return JSON.parse(localStorage.getItem('settings_v2')).state.contentRatings.slice().sort().join(','); } catch (e) { return ''; } });
    const before = await ratings(page);
    await page.evaluate(() => { const o = document.querySelector('.settings-dialog'); if (!o) document.querySelector('.topnav .settings button')?.click(); }); await wait(800);
    const toggled = await page.evaluate(() => { const s = document.querySelector('.settings-dialog .ui-switch'); if (!s) return false; s.click(); return true; }); await wait(3500);
    const after = await ratings(page);
    const seen = await ratings(other).catch(() => '');
    checkData('A content filter change reaches the other open pages (`settings_v2`, storage event)', toggled && after !== before && reloaded >= 1 && seen === after,
      JSON.stringify({ before, after, otherReloaded: reloaded, other: seen }), 'content filter remembered across tabs');
    // The app keeps a copy of each change (`siteSettings`) and puts it back at start when storage
    // lost it (WebView writes storage to disk late): a fresh profile given the copy uses it.
    const kept = await page.evaluate(() => window.__msgs.filter(m => m.t === 'siteSettings').pop());
    if (kept) {
      const fc = await browser.newContext({ userAgent: 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36', viewport: { width: 412, height: 915 }, isMobile: true });
      const site = { value: kept.value, rev: kept.rev, marks: {} };
      await fc.addInitScript({ content: 'window.ComixiumNative={postMessage:function(){}};window.__cxSite=' + JSON.stringify(site) + ';' + pageScript });
      const fp = await fc.newPage();
      const asked = new Set();
      fp.on('request', q => { const u = decodeURIComponent(q.url()); if (/content_rating/.test(u)) asked.add((u.match(/content_rating\[\]=[a-z]+/g) || []).map(x => x.split('=')[1]).sort().join(',')); });
      await fp.goto(BASE + '/', { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {}); await wait(3500);
      const restored = await ratings(fp).catch(() => '');
      checkData("A lost change comes back from the app's copy (`window.__cxSite` into `settings_v2` before the site reads it)",
        restored === after && asked.size > 0 && [...asked].every(r => r === after), JSON.stringify({ restored, requested: [...asked] }), 'content filter remembered after closing the app');
      await fc.close();
    } else checkData("A lost change comes back from the app's copy", false, 'no siteSettings message after the change', 'content filter remembered after closing the app');
    await page.evaluate(() => document.querySelector('.settings-dialog .ui-switch')?.click()); await wait(500); // back as it was
    await page.evaluate(() => window.__comixium.closeDialog()); await wait(500);
    await other.close();
  }

  // --- Series page ----------------------------------------------------------------------------
  section = 'Series page';
  let otherChapter = null;
  const titleHref = await until(() => page.evaluate(() => (document.querySelector('a[href^="/title/"]:not([href*="-chapter-"])') || {}).getAttribute?.('href')), 10000);
  checkData('Series links look like `/title/<slug>`', titleHref && /^\/title\/[^/]+\/?$/.test(titleHref), titleHref || 'none found', 'series detection (share button)');
  if (titleHref) {
    // Opening a series from a page: the site fetches the next page before swapping it in; the page
    // script covers the old page with a skeleton at once (on the site's pushState) until then.
    const shown = await page.evaluate(href => { document.querySelector(`a[href="${href}"]`)?.click(); return !!document.getElementById('cx-skeleton'); }, titleHref).catch(() => false);
    const swapped = await until(() => page.evaluate(() => !!document.querySelector('.mpage__hero-inner') && !document.getElementById('cx-skeleton')), 15000);
    checkData('Opening a series shows its skeleton at once, until the site draws it (`#turbo-progress-bar`, `#initial-data`)', shown && swapped, JSON.stringify({ shown, swapped: !!swapped }), 'page changes without waiting on the old page');
    // The series' ids on AniList, MyAnimeList, MangaUpdates, MangaDex and MangaBaka, from the page's
    // data (`links`: al, mal, mu, md, mb), for backups' tracker files and syncing.
    const seriesHid = /^\/title\/([A-Za-z0-9]+)-/.exec(titleHref)?.[1];
    const ids = await until(() => page.evaluate(h => { for (const m of window.__msgs || []) if (m.t === 'titleIds') { const it = m.items.find(i => i.hid === h); if (it) return it; } return null; }, seriesHid), 8000);
    // A title comix links nowhere sends no ids (its `links` are all null): then its page has to have
    // the fields, with nothing in them.
    const linked = ids && ids.links && Object.keys(ids.links).some(k => ['al', 'mal', 'mu', 'md', 'mb'].includes(k) && /^https:\/\//.test(ids.links[k]));
    const unlinked = ids && !linked && await page.evaluate(() => /"links":\{"al":null,"mal":null,"mu":null,"md":null,"mb":null\}/.test(document.getElementById('initial-data')?.textContent || '')).catch(() => false);
    checkData('A series page names the series\' tracker links (`#initial-data` … `links` al, mal, mu, md, mb)', linked || unlinked,
      (ids ? JSON.stringify(ids).slice(0, 200) : 'no titleIds message for ' + seriesHid) + (unlinked ? ' (linked nowhere; the fields are there)' : ''), 'tracker files in backups, MangaBaka sync');
    // Back, then the same series again: from the page script's cache, without fetching it.
    const fetched = () => page.evaluate(href => performance.getEntriesByType('resource').filter(e => new URL(e.name).pathname === href).length, titleHref);
    await page.evaluate(() => history.back());
    const home = await until(() => page.evaluate(() => location.pathname === '/home' || location.pathname === '/'), 8000);
    const before = await fetched();
    await page.evaluate(href => document.querySelector(`a[href="${href}"]`)?.click(), titleHref);
    const again = await until(() => page.evaluate(href => location.pathname === href && !!document.querySelector('.mpage__hero-inner'), titleHref), 8000);
    const after = await fetched();
    checkData('A series seen moments ago opens from memory (`turbo:initial-updated`), without fetching it again', home && again && after === before,
      JSON.stringify({ home: !!home, again: !!again, fetches: [before, after] }), 'instant revisits');
    await open(titleHref);
    check('Series header parts (`.mpage__hero-inner`, `.mpage__poster`, `.mpage__title-row`)', await page.$('.mpage__hero-inner .mpage__poster') && await page.$('.mpage__hero-inner .mpage__title-row'), '', 'title beside the cover');
    check('Title sits beside the cover', await page.evaluate(() => { const p = document.querySelector('.mpage__poster'), t = document.querySelector('.mpage__title-row'); if (!p || !t) return false; const a = p.getBoundingClientRect(), b = t.getBoundingClientRect(); return b.left >= a.right - 1 && b.top < a.bottom; }), '', 'title beside the cover');
    const chapterHref = await page.evaluate(() => (document.querySelector('a[href*="-chapter-"]') || {}).getAttribute?.('href'));
    otherChapter = await page.evaluate(first => [...document.querySelectorAll('a[href*="-chapter-"]')].map(a => (a.getAttribute('href') || '').split(/[?#]/)[0])
      .find(h => /^\/title\/[^/]+\/\d+-chapter-/.test(h) && h !== (first || '').split(/[?#]/)[0]) || null, chapterHref);
    checkData('Chapter links look like `/title/<slug>/<id>-chapter-<n>`', chapterHref && /^\/title\/[^/]+\/\d+-chapter-[^/?#]+\/?$/.test(chapterHref), chapterHref || 'none found', 'reader mode, Back treating chapters as one page');
    checkData('Chapter rows (`.mchap-item` > `.mchap-row__primary`, `.mchap-bookmark`)', await page.$('.mchap-item a.mchap-row__primary[href*="-chapter-"]') && await page.$('.mchap-item > .mchap-bookmark'), '', 'download buttons on chapter rows');
    checkData('Download button on each chapter row', await until(() => page.evaluate(() => document.querySelectorAll('.mchap-item > .cx-dl').length > 0)), '', 'downloads');
    await page.evaluate(() => { window.__msgs.length = 0; document.querySelector('.mchap-item > .cx-dl')?.click(); });
    const dl = await until(() => page.evaluate(() => window.__msgs.find(m => m.t === 'download') || null), 2000);
    checkData('Download tap names the chapter, series and cover', dl && /-chapter-/.test(dl.path) && dl.label && dl.series && dl.cover,
      dl ? JSON.stringify({ path: dl.path, label: dl.label, group: dl.group, series: dl.series }) : 'no message', 'downloads (labels, cover)');
    checkData('Chapter search box and sort (`.mchap-search input`, `.mchap-toolbar__sort`)', await page.$('.mchap-search input') && await page.$('.mchap-toolbar__sort .useg__btn'), '', 'series downloads');
    const likes = await page.evaluate(() => [...document.querySelectorAll('.mchap-item')].slice(0, 5).map(i => (i.querySelector('.mchap-row__likes') || {}).textContent));
    checkData('Chapter rows show likes (`.mchap-row__likes`)', likes.length && likes.every(t => /\d/.test(t || '')), likes.join(', '), 'Prefer scanlator (most liked version)');
    check('Download button beside Read (`.mpage__cta`)', await until(() => page.$('.mpage__cta .cx-dl-series')), '', 'series downloads');
    await page.evaluate(() => { window.__msgs.length = 0; document.querySelector('.mpage__cta .cx-dl-series')?.click(); });
    const many = await until(() => page.evaluate(() => window.__msgs.find(m => m.t === 'downloadMany') || null), 4000);
    checkData('Series Download lists the groups (`.mpage__group` menu)', many && many.groups && many.groups.length > 0 && many.series,
      many ? JSON.stringify({ groups: many.groups.slice(0, 4), current: many.current, series: many.series }) : 'no message', 'series downloads (scanlators)');
    check('Group menu closed again after reading it', !(await page.$('.mpage__group.is-open')), '', 'series downloads');

    // Tapping the cover opens it full size in the app (the URL without its "@280" size).
    await page.evaluate(() => { window.__msgs.length = 0; document.querySelector('.mpage__poster .poster img')?.click(); });
    const cover = await page.evaluate(() => window.__msgs.find(m => m.t === 'image'));
    const coverOk = cover && await page.evaluate(async u => { try { const r = await fetch(u); return r.ok && /^image\//.test(r.headers.get('content-type') || ''); } catch (e) { return false; } }, cover.src);
    check('Cover tap sends the full-size cover (`.mpage__poster .poster img`, without `@280`)', cover && !/@\d+\./.test(cover.src) && coverOk,
      cover ? cover.src.replace(/^https:\/\/[^/]+/, '') + (coverOk ? '' : ' (not an image)') : 'no message', 'full-size cover viewer');
    const coversLink = await page.$('.mpage__covers-link');
    if (coversLink) {
      await page.evaluate(() => document.querySelector('.mpage__covers-link').click());
      const zoom = await until(() => page.$('.mcview__zoom'), 6000);
      await page.evaluate(() => { window.__msgs.length = 0; document.querySelector('.mcview__zoom')?.click(); }); await wait(400);
      const other = await page.evaluate(() => window.__msgs.find(m => m.t === 'image'));
      check('"View all covers" covers open in the app, not the site\'s lightbox (`.mcview__zoom`, `.mcover-lightbox`)',
        zoom && other && other.caption && !(await page.$('.mcover-lightbox')), other ? `${other.caption}: ${other.src.replace(/^https:\/\/[^/]+/, '')}` : 'no message', 'full-size cover viewer');
      await page.evaluate(() => document.querySelector('.mcview__back')?.click()); await wait(800);
    }
  }
  // The reviews chip in the stats beside the cover: on phones a copy has its own row under the
  // cover and title, on one line, and a tap on it goes to the reviews (a title with reviews).
  if (await open('/title/9nej6-return-of-the-blossoming-blade')) {
    const chip = await until(() => page.evaluate(() => {
      const orig = document.querySelector('.mpage__byline .mpage__reviews-chip'), copy = document.querySelector('.mpage__hero-inner .cx-reviews-chip');
      if (!orig || !copy) return null;
      const c = copy.getBoundingClientRect(), p = document.querySelector('.mpage__poster').getBoundingClientRect();
      return { hidden: orig.offsetWidth === 0, under: c.top >= p.bottom - 1, oneLine: c.height < 40, text: copy.textContent.replace(/\s+/g, ' ').trim() };
    }), 8000);
    const y0 = await page.evaluate(() => scrollY);
    await page.evaluate(() => document.querySelector('.cx-reviews-chip')?.click());
    const went = await until(() => page.evaluate(y => (scrollY > y + 200 && document.querySelector('.mdisc .utab.is-on')?.textContent.includes('Reviews')) || null, y0), 4000);
    check('Reviews chip on a row of its own under the cover (`.mpage__byline .mpage__reviews-chip`), tapping it opens the reviews',
      chip && chip.hidden && chip.under && chip.oneLine && went, chip ? JSON.stringify({ ...chip, went: !!went }) : 'no chip', 'series header layout');
    if (titleHref) await open(titleHref); // the reader below starts from the series found above
  }

  // --- Reader -----------------------------------------------------------------------------------
  // Uses the chapter found above, or a known one if the series page was behind a challenge.
  section = 'Reader';
  {
    const chapterHref = (await page.evaluate(() => (document.querySelector('a[href*="-chapter-"]') || {}).getAttribute?.('href')).catch(() => null))
      || '/title/9nej6-return-of-the-blossoming-blade/11578620-chapter-185';
    {
      await open(chapterHref);
      check('Reader page marker `body.rpage-body`', await page.evaluate(() => document.body.classList.contains('rpage-body')), '', 'reader mode');
      check('Reader reported to the app', (await lastState())?.reader === true, '', 'full screen, keep screen on, volume keys');
      check('Reader layout `.rpage` + `.rpage-main`', await page.$('.rpage .rpage-main'), '', 'edge taps');
      check('Floating controls `.rpage-floatctl__row` / `__col`', await page.$('.rpage-floatctl .rpage-floatctl__row') && await page.$('.rpage-floatctl .rpage-floatctl__col'), '', 'controls layout/position/size options');
      const labels = await page.evaluate(() => [...document.querySelectorAll('.rpage-floatctl button')].map(b => b.getAttribute('aria-label')));
      check('Help and Settings buttons (aria-label)', labels.includes('Help') && labels.includes('Settings'), labels.join(', '), 'touch-controls sheet, minimal layout');
      check('Progress bar `.rpage-progress--*`', await page.$('[class*="rpage-progress--"]'), '', 'controls keep clear of the progress bar');
      const longStrip = await page.evaluate(() => document.querySelector('.rpage')?.classList.contains('rpage--long-strip'));
      check('Default mode is long strip (`.rpage--long-strip`)', longStrip, '', 'edge taps, volume keys');
      if (longStrip) {
        const y0 = await page.evaluate(() => scrollY);
        await page.evaluate(() => window.__comixium.readerStep(1)); await wait(900);
        check('Reader scrolls on ArrowDown (volume keys)', (await page.evaluate(() => scrollY)) > y0, '', 'volume keys');
        const y1 = await page.evaluate(() => scrollY);
        await page.touchscreen.tap(395, 500); await wait(900);
        check('Right-edge tap scrolls (long strip)', (await page.evaluate(() => scrollY)) > y1, '', 'edge taps');
      }
      check('Help button hidden (settings live behind the gear)', await page.evaluate(() => { const b = document.querySelector('.rpage-floatctl button[aria-label="Help"]'); return !!b && !b.getClientRects().length; }), '', 'one settings button');
      const h0 = await page.evaluate(() => document.querySelector('.rpage').classList.contains('rpage--chrome-hidden'));
      await page.touchscreen.tap(206, 500); await wait(120); await page.touchscreen.tap(206, 500); await wait(600);
      check('Double tap toggles controls (reader `x` shortcut)', (await page.evaluate(() => document.querySelector('.rpage').classList.contains('rpage--chrome-hidden'))) !== h0, '', 'show/hide controls');
      if (await page.evaluate(() => document.querySelector('.rpage').classList.contains('rpage--chrome-hidden'))) {
        await page.touchscreen.tap(206, 500); await wait(120); await page.touchscreen.tap(206, 500); await wait(600);
      }
      await page.evaluate(() => document.querySelector('.rpage-floatctl button[aria-label="Settings"]')?.click()); await wait(700);
      check('Reader settings open as a bottom sheet (`.minidlg`)', await page.evaluate(() => { const p = document.querySelector('.minidlg__panel'); return !!p && Math.abs(p.getBoundingClientRect().bottom - innerHeight) < 2; }), '', 'reader panels as bottom sheets');
      check('App options inside the reader settings sheet', await page.evaluate(() => document.querySelectorAll('.rpage-settings__body #cx-reader-settings .cx-row').length > 10), '', 'reader settings (taps, volume, controls)');
      check('Reader settings sheet reported as a popup', (await lastState())?.dialog === true, '', 'Back closes popups first');
      await page.evaluate(() => window.__comixium.closeDialog()); await wait(600);
      check('Back helper closes the settings sheet', !(await page.$('.minidlg')), '', 'Back closes popups first');
      await page.evaluate(() => document.querySelector('.rpage-floatctl button[aria-label="Toggle comments"]')?.click()); await wait(800);
      check('Comments panel opens as a bottom drawer (`.rpage-cmpanel`)', await page.evaluate(() => { const c = document.querySelector('.rpage-cmpanel.is-open'); if (!c) return false; const r = c.getBoundingClientRect(); return Math.abs(r.bottom - innerHeight) < 2 && Math.abs(r.width - innerWidth) < 2; }), '', 'comments drawer');
      await page.evaluate(() => window.__comixium.closeDialog()); await wait(600);
      check('Pinch zoom enabled on chapters', await page.evaluate(() => /user-scalable=yes/.test(document.querySelector('meta[name=viewport]').content)), '', 'pinch zoom');
      check('Download button among the reader controls', await page.$('.rpage-floatctl__col .cx-dl-reader'), '', 'download from the reader');
      check('Chapter title reads "<series> · <chapter>"', await page.evaluate(() => / · \S/.test(document.title)), await page.evaluate(() => document.title), 'download labels');
      const ending = await page.evaluate(() => ({
        group: (document.querySelector('.rpage-chap-ending__meta strong') || {}).textContent || '',
        nav: [...document.querySelectorAll('.rpage-chap-ending__nav-btn')].map(b => b.textContent.replace(/\s+/g, ' ').trim()),
      }));
      // "Next · Ch. 186"; on the newest chapter just "Next" (no number: the series ends there).
      check('Chapter ending names the group and the chapters around it (`.rpage-chap-ending`)', ending.group && ending.nav.some(t => /^Next\b/.test(t)) && ending.nav.every(t => /^(Prev|Next)\b/.test(t)), JSON.stringify(ending), 'series downloads, "read to the end"');
      check('Prev / Next chapter buttons (aria-label)', labels.includes('Previous chapter') && labels.includes('Next chapter'), labels.join(', '), 'Prefer scanlator');

      // Prefer scanlator: with a preferred group the page asks the app where Prev and Next go, shows
      // it, and Next opens the pick (here another chapter of the same series, as if it were the
      // preferred group's version).
      // (Opening the settings sheet above already asked, for its list of groups.)
      const here = await page.evaluate(() => location.pathname);
      const sid = /^\/title\/([^/-]+)/.exec(here)?.[1] || '';
      await page.evaluate(id => { const g = {}; g[id] = 'Some Group'; window.__comixium.setPrefs({ preferGroups: g }); }, sid);
      const asked = await until(() => page.evaluate(() => window.__msgs.find(m => m.t === 'chapterChoice') || null), 3000);
      check('Prefer scanlator: the page asks where Prev and Next go', asked && asked.path === here, asked ? asked.path : 'no message', 'Prefer scanlator');
      const other = otherChapter && otherChapter !== here ? otherChapter : '/title/9nej6-return-of-the-blossoming-blade/11686169-chapter-186';
      await page.evaluate(([path, to]) => window.__comixium.setChapterChoice({ path, current: 'Other Group', groups: ['Other Group', 'Some Group'], prev: null, next: { path: to, number: '9999', group: 'Some Group', how: 'preferred' } }), [here, other]);
      await wait(400);
      check('Prefer scanlator: the chapter end says where Next goes', await page.evaluate(() => /Next: Ch\. 9999 · Some Group/.test((document.querySelector('.cx-pick-note') || {}).textContent || '')), '', 'Prefer scanlator');
      await page.evaluate(() => document.querySelector('.rpage-floatctl button[aria-label="Settings"]')?.click()); await wait(700);
      check('Prefer scanlator: a switch in the reader settings, naming the group preferred', await page.evaluate(() => { const r = document.querySelector('[data-prefer-toggle]'); return !!r && r.getAttribute('aria-checked') === 'true' && /^Some Group:/.test(r.querySelector('.cx-prefer-hint').textContent); }), '', 'Prefer scanlator');
      await page.evaluate(() => window.__comixium.closeDialog()); await wait(500);
      await page.evaluate(() => document.querySelector('.rpage-floatctl__chap')?.click()); await wait(900);
      const lockRow = await page.evaluate(() => {
        const l = document.querySelector('.rpage-modal--chaplist .rpage-chaplist__lock');
        const p = l && l.nextElementSibling;
        return { lock: !!(l && l.querySelector('input')), prefer: !!(p && p.classList.contains('cx-chaplist-prefer') && p.getAttribute('aria-checked') === 'true'),
          text: p ? p.textContent : '', lockOn: !!(l && l.querySelector('input') && l.querySelector('input').checked) };
      });
      check('Prefer scanlator: "Prefer … when prev, next chap" under "Lock to this group" (`.rpage-chaplist__lock input`), the lock turned off',
        lockRow.lock && lockRow.prefer && lockRow.text === 'Prefer Some Group when prev, next chap' && !lockRow.lockOn, JSON.stringify(lockRow), 'Prefer scanlator');
      await page.evaluate(() => window.__comixium.closeDialog()); await wait(500);
      await page.evaluate(() => document.querySelector('.rpage-floatctl button[aria-label="Next chapter"]')?.click());
      const went = await until(() => page.evaluate(to => location.pathname === to || null, other), 10000);
      check('Prefer scanlator: Next opens the picked version', went, page.url(), 'Prefer scanlator');
      // Signed in, a fresh load resumes the page the account last reached; Next asks for page 1
      // (#page=1, dropped from the address once the reader has read it).
      const top = went && await until(() => page.evaluate(() => (location.hash === '' && document.querySelector('.rpage-progress__seg') && scrollY < 50) || null), 10000);
      check('Prefer scanlator: Next starts the picked chapter at page 1 (`#page=1`)', !!top, went ? JSON.stringify(await page.evaluate(() => ({ hash: location.hash, y: scrollY }))) : 'not opened', 'Prefer scanlator');
      // The default: a series with no choice prefers the group of the chapter open (the chapter
      // end names it), with the site's lock off; turning that off picks the lock for the series.
      await page.evaluate(() => { window.__msgs.length = 0; window.__comixium.setPrefs({ preferGroups: {} }); }).catch(() => {});
      const auto = await until(() => page.evaluate(() => window.__msgs.find(m => m.t === 'pref' && m.key === 'preferGroup') || null), 6000);
      const autoGroup = await page.evaluate(() => ((document.querySelector('.rpage-chap-ending__meta strong') || {}).textContent || '').trim());
      check('Prefer scanlator by default: a series with no choice prefers the open chapter\'s group, lock off (`rpage.lockGroup` 0)',
        auto && auto.value && auto.value.series === sid && auto.value.group === autoGroup && await page.evaluate(() => localStorage.getItem('rpage.lockGroup')) === '0',
        JSON.stringify({ sent: auto && auto.value, group: autoGroup, lock: await page.evaluate(() => localStorage.getItem('rpage.lockGroup')) }), 'Prefer scanlator by default');
      await page.evaluate(() => document.querySelector('.rpage-floatctl__chap')?.click()); await wait(900);
      await page.evaluate(() => { window.__msgs.length = 0; document.querySelector('.cx-chaplist-prefer')?.click(); }); await wait(500);
      const off = await page.evaluate(() => ({ sent: (window.__msgs.find(m => m.t === 'pref' && m.key === 'preferGroup') || {}).value || null,
        lock: !!document.querySelector('.rpage-modal--chaplist .rpage-chaplist__lock:not(.cx-chaplist-prefer) input:checked'), stored: localStorage.getItem('rpage.lockGroup') }));
      check('Prefer scanlator: turning it off picks "Lock to this group" for the series', off.sent && off.sent.group === '=lock' && off.lock && off.stored === '1', JSON.stringify(off), 'Prefer scanlator by default');
      await page.evaluate(() => window.__comixium.closeDialog()); await wait(500);
      await page.evaluate(() => window.__comixium.setPrefs({ preferGroups: {} })).catch(() => {});

      // The site's own Next switches chapters in place and, signed in, only scrolls up once the
      // account's saved page for the new chapter has loaded (never, if that fails). Holding its
      // scrolling back stands in for that wait: the page script brings the new chapter to the top.
      const stepFrom = '/title/9nej6-return-of-the-blossoming-blade/11578620-chapter-185';
      if (await open(stepFrom)) {
        await page.evaluate(() => {
          window.scrollTo({ top: Math.min(20000, document.documentElement.scrollHeight / 2), behavior: 'instant' });
          const to = window.scrollTo.bind(window), into = Element.prototype.scrollIntoView;
          window.__cxHold = true;
          // (the site's calls only: the page script's own goes through)
          window.scrollTo = function (a) { if (window.__cxHold && a && typeof a === 'object' && !/chapterStepped/.test(new Error().stack)) return; return to.apply(null, arguments); };
          Element.prototype.scrollIntoView = function () { if (!window.__cxHold) return into.apply(this, arguments); };
          document.querySelector('.rpage-floatctl button[aria-label="Next chapter"]')?.click();
        });
        const moved = await until(() => page.evaluate(f => location.pathname !== f || null, stepFrom), 10000);
        await wait(300);
        const y = await page.evaluate(() => { window.__cxHold = false; return Math.round(scrollY); });
        check('Next starts the new chapter at the top before the site does', moved && y < 50, `${moved ? 'switched' : 'did not switch'}, y ${y}`, 'Next chapter');
      } else check('Next starts the new chapter at the top before the site does', false, '', 'Next chapter');

      // The reader's Home (`a[aria-label="Home"]`, a pushState to /) in the History tab: the app
      // shows its Home tab instead, so the bottom bar and the page agree.
      await page.evaluate(() => { window.__msgs.length = 0; document.querySelector('.rpage-floatctl a[aria-label="Home"]')?.click(); });
      const root = await until(() => page.evaluate(() => window.__msgs.find(m => m.t === 'tabRoot') || null), 8000);
      check("The reader's Home tells the app it opened the Home tab's page (`tabRoot` /)", root && root.path === '/', root ? JSON.stringify(root) : 'no message', 'bottom bar follows the page');
    }

    // Downloads run collect.js in a page of their own, with every image answered by a placeholder
    // (as the app does), then open the saved chapter with the network cut, as the app does offline.
    section = 'Downloads';
    const UA = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36';
    const pixel = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=', 'base64');
    /** Runs one collector job on [path]; returns its messages and the chapter-data request flags. */
    async function collect(path, job) {
      const c = await browser.newContext({ userAgent: UA, viewport: { width: 412, height: 915 }, isMobile: true, hasTouch: true });
      // The app answers the hello with the job; only site pages get the script (not about:blank).
      await c.addInitScript({ content: `if (/comix\\.(ws|to)$/.test(location.hostname)) { window.__got = []; window.ComixiumCollector = { onmessage: null, postMessage: function (s) {
        var m = JSON.parse(s); window.__got.push(m);
        if (m.type === 'hello') setTimeout(function () { window.ComixiumCollector.onmessage({ data: ${JSON.stringify(JSON.stringify(job))} }); }, 0); } }; ${collectScript} }` });
      await c.route('**/*', r => {
        const q = r.request();
        if (q.resourceType() === 'image') return r.fulfill({ status: 200, contentType: 'image/png', body: pixel });
        // The app drops progress uploads.
        if (/\/api\/v1\/user\//.test(q.url()) && q.method() !== 'GET') return r.fulfill({ status: 200, contentType: 'application/json', body: '{"status":"ok","result":null}' });
        return r.continue();
      });
      const flags = [];
      c.on('request', q => { const m = /\/api\/v1\/chapters\/\d+\?(.*)/.exec(q.url()); if (m) flags.push(m[1]); });
      const p = await c.newPage();
      await p.goto(BASE + path, { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
      const end = await until(() => p.evaluate(() => window.__got && window.__got.find(m => ['pages', 'failed', 'rows', 'info'].includes(m.type)) || null), 200000);
      const msgs = await p.evaluate(() => window.__got || []).catch(() => []);
      await c.close();
      if (end && end.why === 'check') dataChallenged = true;
      return { end, msgs, flags };
    }

    // Series downloads look numbers up with the series page's chapter search (one page of results, never paging).
    const series = chapterHref.replace(/\/[^/]+$/, '');
    const first = await collect(series, { mode: 'first', have: [] });
    const firstRows = first.end && first.end.type === 'rows' ? first.end.rows : [];
    checkData('Oldest-first list gives the first chapter', firstRows.length && Math.min(...firstRows.map(r => parseFloat(r.number))) <= 1, firstRows.slice(0, 3).map(r => r.number).join(', '), 'series downloads ("All")');
    const find = await collect(series, { mode: 'find', number: '2', have: [] });
    const rows = find.end && find.end.type === 'rows' ? find.end.rows : [];
    checkData('Chapter search finds every version of a number', rows.length && rows.every(r => r.number === '2' && /-chapter-2$/.test(r.path)), rows.map(r => r.group).join(', ') || JSON.stringify(find.end), 'series downloads');

    // Prefer scanlator looks up the versions around a chapter: the numbers below, at and above it.
    const ver = await collect(series, { mode: 'versions', numbers: ['2', '3', '1'], have: [] });
    const vrows = ver.end && ver.end.type === 'rows' ? ver.end.rows : [];
    const bands = new Set(vrows.map(r => Math.floor(parseFloat(r.number))));
    checkData('Versions around a chapter, with their likes', vrows.length && [1, 2, 3].every(b => bands.has(b)) && vrows.every(r => Number.isInteger(r.likes)),
      vrows.slice(0, 4).map(r => `${r.number} ${r.group} ${r.likes}`).join(' | ') || JSON.stringify(ver.end), 'Prefer scanlator');

    // An early chapter, so it has a next one.
    const saveHref = rows[0]?.path || chapterHref;
    // Series downloads look at each chapter they queue, to learn the number after it.
    const peek = await collect(saveHref, { mode: 'peek', have: [] });
    checkData('A quick look at a chapter reads its number and the next one', peek.end && peek.end.type === 'info' && peek.end.number === '2' && parseFloat(peek.end.next) > 2,
      peek.end ? JSON.stringify(peek.end) : 'no answer', 'series downloads (finding the next chapter)');
    const { end, msgs, flags } = await collect(saveHref, { mode: 'chapter', comments: true, have: [] });
    const ok = end && end.type === 'pages' && end.found === end.total && end.total > 0 && end.urls.every(u => /^https:\/\//.test(u));
    checkData('Every page image found by scrolling the reader', ok, end ? `${end.type} ${end.why || ''} ${end.found}/${end.total}` : 'no answer', 'downloads');
    checkData('Series title and cover found for downloads', end && end.series && /^https:\/\//.test(end.cover || ''), end ? JSON.stringify({ series: end.series, cover: (end.cover || '').slice(0, 60) }) : '', 'downloads (series name, cover)');
    checkData('Chapter number, group and next chapter read from the reader', end && end.number && end.group && end.next, end ? JSON.stringify({ number: end.number, group: end.group, next: end.next }) : '', 'series downloads (one version per chapter)');
    checkData("The collector doesn't trip the site's tamper flags (v=0)", flags.length && flags.every(f => /(^|&)v=0(&|$)/.test(f)), flags.map(f => f.replace(/&_=.*/, '')).join(' | '), 'downloads (not flagged as a bot)');
    const answers = msgs.filter(m => m.type === 'answer');
    const doc = msgs.find(m => m.type === 'document');
    const chapterAnswer = answers.find(a => /\/api\/v1\/chapters\/\d+/.test(a.url));
    checkData('Chapter page, chapter data (with x-enc) and comments saved', doc && /id="initial-data"/.test(doc.html) && chapterAnswer && chapterAnswer.enc && answers.some(a => /\/threads\/\d+\/comments/.test(a.url)),
      `${answers.length} answers, enc ${chapterAnswer ? chapterAnswer.enc : '-'}, page ${doc ? doc.html.length : 0} chars`, 'offline reading in the site\'s reader, offline comments');
    if (ok) {
      const res = await fetch(end.urls[0], { headers: { 'User-Agent': 'Mozilla/5.0 (Linux; Android 14)' } }).catch(e => ({ ok: false, status: String(e) }));
      check('Page images download without cookies or a referrer', res.ok && /^image\//.test(res.headers.get('content-type') || ''), String(res.status), 'downloads');
    }
    if (ok && doc && chapterAnswer) {
      // Offline: only what was saved, answered the way OfflineServer does.
      const key = u => /(^|\.)comix\.(ws|to)$/.test(u.hostname) ? u.pathname + u.search : u.href;
      const assets = new Map(msgs.filter(m => m.type === 'asset').map(m => [key(new URL(m.url)), m]));
      const images = new Set(end.urls.map(u => new URL(u).pathname));
      let hits = 0;
      const oc = await browser.newContext({ userAgent: UA, viewport: { width: 412, height: 915 }, isMobile: true, hasTouch: true });
      await oc.addInitScript({ content: 'window.__msgs=[];window.ComixiumNative={postMessage:function(s){window.__msgs.push(JSON.parse(s));}};' + pageScript });
      await oc.route('**/*', r => {
        const q = r.request(), u = new URL(q.url());
        if (u.pathname.startsWith('/hi/')) { if (images.has(u.pathname)) { hits++; return r.fulfill({ status: 200, contentType: 'image/png', body: pixel }); } return r.abort('internetdisconnected'); }
        if (q.isNavigationRequest()) return r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: doc.html });
        const asset = assets.get(key(u));
        if (asset) return r.fulfill({ status: 200, headers: { 'access-control-allow-origin': '*' }, contentType: asset.ct, body: Buffer.from(asset.data, 'base64') });
        if (/\/api\/v1\/chapters\/\d+/.test(u.pathname)) return r.fulfill({ status: 200, headers: { 'x-enc': chapterAnswer.enc }, contentType: chapterAnswer.ct, body: answerBytes(chapterAnswer) });
        return r.abort('internetdisconnected');
      });
      const op = await oc.newPage();
      await op.goto(BASE + saveHref, { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
      const shown = await until(() => op.evaluate(() => document.querySelectorAll('.rpage-page img[src^="http"]').length || null), 15000);
      await until(async () => hits > 0 || null, 5000);
      check("A saved chapter opens offline in the site's reader", shown && hits > 0, `${shown || 0} pages shown, ${hits} images from the saved list (${new URL(end.urls[0]).pathname.slice(0, 12)}…)`, 'offline reading');
      check('Reader controls on the offline chapter', await until(() => op.$('.rpage-floatctl__col .cx-dl-reader'), 6000), '', 'offline reading (same reader UI)');
      await oc.close();

      // Signed in, the reader tracks the page you're on only once the account's state for the chapter
      // answers; offline the app answers it with a blank one (OfflineServer.BLANK_STATE), tells the
      // page it's offline, and the page script hides the site's "Http Error" toasts. A made-up user
      // in local storage is enough for the site to act signed in; nothing reaches an account.
      const sc = await browser.newContext({ userAgent: UA, viewport: { width: 412, height: 915 }, isMobile: true, hasTouch: true });
      await sc.addInitScript({ content: `try { localStorage.getItem('auth') || localStorage.setItem('auth', JSON.stringify({ state: { user: { id: 1, hashId: 'check', username: 'check', displayName: 'check' } }, version: 0 })); } catch (e) {}` });
      await sc.addInitScript({ content: 'window.ComixiumNative={postMessage:function(){}};' + pageScript +
        ';window.__toasts=[];new MutationObserver(function(){document.querySelectorAll(".toast__text").forEach(function(t){if(t.__seen)return;t.__seen=1;' +
        'setTimeout(function(){var b=t.closest(".toast");window.__toasts.push({text:t.textContent,shown:!!b&&getComputedStyle(b).display!=="none"});},0);});}).observe(document,{subtree:true,childList:true});' +
        'document.addEventListener("DOMContentLoaded",function(){window.__comixium.setOffline(true);});' });
      let stateAsked = 0;
      await sc.route('**/*', r => {
        const q = r.request(), u = new URL(q.url());
        if (u.pathname.startsWith('/hi/')) return images.has(u.pathname) ? r.fulfill({ status: 200, contentType: 'image/png', body: pixel }) : r.abort('internetdisconnected');
        if (q.isNavigationRequest()) return r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: doc.html });
        const asset = assets.get(key(u));
        if (asset) return r.fulfill({ status: 200, headers: { 'access-control-allow-origin': '*' }, contentType: asset.ct, body: Buffer.from(asset.data, 'base64') });
        if (/\/api\/v1\/chapters\/\d+/.test(u.pathname)) return r.fulfill({ status: 200, headers: { 'x-enc': chapterAnswer.enc }, contentType: chapterAnswer.ct, body: answerBytes(chapterAnswer) });
        if (/^\/api\/v1\/user\/chapters\/\d+\/state$/.test(u.pathname) && q.method() === 'GET') { stateAsked++; return r.fulfill({ status: 200, contentType: 'application/json', body: '{"status":"ok","result":{"liked":false}}' }); }
        return r.abort('internetdisconnected');
      });
      const sp = await sc.newPage();
      await sp.goto(BASE + saveHref, { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
      await until(() => sp.evaluate(() => document.querySelectorAll('.rpage-page img[src^="http"]').length || null), 15000);
      await sp.mouse.move(200, 400);
      const segs = () => sp.evaluate(() => { const s = [...document.querySelectorAll('.rpage-progress__seg')]; return { total: s.length, at: s.findIndex(x => x.classList.contains('is-active')) }; });
      for (let i = 0; i < 80 && (await segs()).at < (await segs()).total - 1; i++) { await sp.mouse.wheel(0, 3000); await wait(120); }
      const bar = await segs();
      check('Signed in and offline, the reader tracks the page once its account state answers (`/api/v1/user/chapters/<id>/state`)',
        stateAsked > 0 && bar.total > 1 && bar.at === bar.total - 1, `state asked ${stateAsked}x, at page ${bar.at + 1} of ${bar.total}`, 'reading progress in downloaded chapters offline');
      const toasts = await sp.evaluate(() => window.__toasts || []);
      const netErrors = toasts.filter(t => /^\s*http error\s*$/i.test(t.text));
      check('"Http Error" toasts hidden while offline', netErrors.length > 0 && netErrors.every(t => !t.shown),
        `${netErrors.length} "Http Error", ${netErrors.filter(t => t.shown).length} shown; others: ${toasts.filter(t => !netErrors.includes(t)).map(t => t.text).join(', ') || 'none'}`, 'no Http Error messages offline');
      await sc.close();

      // comix down (here: maintenance, 503 with its own message) while the phone is online. The app
      // (WebTab.onReceivedHttpError, SiteDown) takes the failed account state as offline: the page is
      // told so and reopened once, now answered from disk. Its error toasts must be .toast--error for
      // the page script's CSS to hide them.
      const dc = await browser.newContext({ userAgent: UA, viewport: { width: 412, height: 915 }, isMobile: true, hasTouch: true });
      await dc.addInitScript({ content: `try { localStorage.getItem('auth') || localStorage.setItem('auth', JSON.stringify({ state: { user: { id: 1, hashId: 'check', username: 'check', displayName: 'check' } }, version: 0 })); } catch (e) {}` });
      await dc.addInitScript({ content: 'window.ComixiumNative={postMessage:function(){}};' + pageScript +
        ';try{if(sessionStorage.cxOff)window.__comixium.setOffline(true)}catch(e){}' +
        ';window.__toasts=[];new MutationObserver(function(){document.querySelectorAll(".toast__text").forEach(function(t){if(t.__seen)return;t.__seen=1;' +
        'setTimeout(function(){var b=t.closest(".toast");window.__toasts.push({text:t.textContent,error:!!b&&b.classList.contains("toast--error"),shown:!!b&&getComputedStyle(b).display!=="none"});},0);});}).observe(document,{subtree:true,childList:true});' });
      let down = false, reopened = false, reloaded = false, dp;
      const firstToasts = [];
      await dc.route('**/*', async r => {
        const q = r.request(), u = new URL(q.url());
        if (u.pathname.startsWith('/hi/')) return images.has(u.pathname) ? r.fulfill({ status: 200, contentType: 'image/png', body: pixel }) : r.abort('internetdisconnected');
        if (q.isNavigationRequest()) return r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: doc.html });
        const asset = assets.get(key(u));
        if (asset) return r.fulfill({ status: 200, headers: { 'access-control-allow-origin': '*' }, contentType: asset.ct, body: Buffer.from(asset.data, 'base64') });
        if (/\/api\/v1\/chapters\/\d+/.test(u.pathname)) return r.fulfill({ status: 200, headers: { 'x-enc': chapterAnswer.enc }, contentType: chapterAnswer.ct, body: answerBytes(chapterAnswer) });
        const state = /^\/api\/v1\/user\/chapters\/\d+\/state$/.test(u.pathname) && q.method() === 'GET';
        if (state && down) return r.fulfill({ status: 200, contentType: 'application/json', body: '{"status":"ok","result":{"liked":false}}' });
        if (u.hostname !== new URL(BASE).hostname) return r.abort('internetdisconnected');
        await r.fulfill({ status: 503, contentType: 'application/json', body: '{"status":"error","message":"Down for maintenance"}' }).catch(() => {});
        if (state && !reopened) {
          reopened = down = true;
          await wait(1500);
          firstToasts.push(...await dp.evaluate(() => window.__toasts || []).catch(() => []));
          await dp.evaluate(() => { sessionStorage.cxOff = '1'; }).catch(() => {});
          dp.reload({ waitUntil: 'domcontentloaded' }).catch(() => {}).then(() => { reloaded = true; });
        }
      });
      dp = await dc.newPage();
      await dp.goto(BASE + saveHref, { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
      await until(async () => reloaded && await dp.evaluate(() => document.querySelectorAll('.rpage-page img[src^="http"]').length || null), 20000);
      await wait(1000);
      await dp.mouse.move(200, 400);
      const dsegs = () => dp.evaluate(() => { const s = [...document.querySelectorAll('.rpage-progress__seg')]; return { total: s.length, at: s.findIndex(x => x.classList.contains('is-active')) }; });
      for (let i = 0; i < 80 && (await dsegs()).at < (await dsegs()).total - 1; i++) { await dp.mouse.wheel(0, 3000); await wait(120); }
      const dbar = await dsegs();
      await wait(800);
      const after = await dp.evaluate(() => window.__toasts || []);
      check("comix down: its error messages are `.toast--error` toasts", firstToasts.length > 0 && firstToasts.every(t => t.error),
        `${firstToasts.length} before the app reacts: ${[...new Set(firstToasts.map(t => t.text + (t.error ? '' : ' (not toast--error)')))].join(', ')}`, 'error messages hidden while comix is down');
      check('comix down, signed in: the reopened chapter tracks the page and shows no error messages', reopened && dbar.total > 1 && dbar.at === dbar.total - 1 && after.every(t => !t.shown),
        `at page ${dbar.at + 1} of ${dbar.total}; ${after.length} messages, ${after.filter(t => t.shown).length} shown`, 'downloaded chapters while comix is down');
      await dc.close();
    }

  }

  // --- Other routes ---------------------------------------------------------------------------
  section = 'Routes';
  await open('/genres');
  check('Breadcrumbs `*__crumbs` hidden', await page.evaluate(() => { const c = document.querySelector('[class$="__crumbs"], [class*="__crumbs "]'); return !!c && c.offsetParent === null; }), '', 'breadcrumbs hidden in the app');
  await open('/browse?q=solo');
  check('`/browse?q=` searches', await page.evaluate(() => [...document.querySelectorAll('input')].some(i => /solo/i.test(i.value))), '', 'native search');
  {
    // Titles per row also applies to grid view (`.list-grid--cards`, Browse's Grid view button).
    await page.evaluate(() => document.querySelector('.view-toggle__btn[aria-label="Grid view"]')?.click());
    const shown = await until(() => page.$('.list-grid.list-grid--cards .card'), 6000);
    await page.evaluate(() => window.__comixium.setPrefs({ gridCols: '5' })); await wait(400);
    const n = await page.evaluate(() => { const g = document.querySelector('.list-grid--cards'); return g ? getComputedStyle(g).gridTemplateColumns.split(' ').length : 0; });
    await page.evaluate(() => window.__comixium.setPrefs({ gridCols: '2' }));
    await page.evaluate(() => document.querySelector('.view-toggle__btn[aria-label="List view"]')?.click());
    checkData('Titles per row: 5 across in Browse grid view (`.view-toggle__btn`, `.list-grid--cards`)', shown && n === 5, `${n} columns`, 'titles per row in grid views');
  }
  await open('/user?tab=titles');
  check('Logged out `/user` redirects home', /\/home\/?$|\/$/.test(new URL(page.url()).pathname), page.url(), 'Library/History log-in prompt');

  // --- Spice mode -------------------------------------------------------------------------------
  // Spice pages run in their own WebView profile, started with a config (SpiceMode.startConfig):
  // here a context of their own, signed out (private reading).
  section = 'Spice mode';
  {
    const spiceCfg = { ratings: ['erotica', 'pornographic'], theme: { bg: '#22282a', text: '#c8d4d8', accent: '#f2627b' }, private: true, auth: null };
    const xc = await browser.newContext({ userAgent: 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36', viewport: { width: 412, height: 915 }, isMobile: true, hasTouch: true });
    await xc.route(/\/hi\//, r => r.abort());
    await xc.addInitScript({ content: 'window.__msgs=[];window.ComixiumNative={postMessage:function(s){window.__msgs.push(JSON.parse(s));}};window.__cxSpice=' + JSON.stringify(spiceCfg) + ';' + pageScript });
    const xp = await xc.newPage();
    const ratings = new Set();
    xp.on('request', q => { const u = decodeURIComponent(q.url()); if (/content_rating/.test(u)) ratings.add((u.match(/content_rating\[\]=[a-z]+/g) || []).map(x => x.split('=')[1]).sort().join(',')); });
    await open('/', xp);
    const accent = await xp.evaluate(() => getComputedStyle(document.documentElement).getPropertyValue('--accent').trim().toLowerCase());
    check('Spice theme applied through the site settings (`settings_v2` custom theme)', accent === '#f2627b', accent, 'spice theme');
    checkData('Spice content filter sent with listings (`content_rating[]`)', ratings.size > 0 && [...ratings].every(r => r === 'erotica,pornographic'), [...ratings].join(' | '), 'spice content filter');
    const href = await until(() => xp.evaluate(() => (document.querySelector('a[href^="/title/"]:not([href*="-chapter-"])') || {}).getAttribute?.('href')), 10000)
      || '/title/9nej6-return-of-the-blossoming-blade';
    await open(href, xp);
    check('Save replaces Follow (`.mpage__cta-aux` gets `.cx-spice-save`, `.mpage__follow` hidden)',
      await until(() => xp.$('.mpage__cta-aux .cx-spice-save')) && await xp.evaluate(() => { const f = document.querySelector('.mpage__follow'); return !!f && getComputedStyle(f).display === 'none'; }),
      '', 'spice library (private reading)');
    check('Collect, Rate and chapter bookmarks hidden (`.mpage__collect`, `.mpage__rate`, `.mchap-bookmark`)', await xp.evaluate(() =>
      ['.mpage__collect', '.mpage__rate', '.mchap-bookmark'].every(q => [...document.querySelectorAll(q)].every(e => getComputedStyle(e).display === 'none'))), '', 'private reading');
    await xp.evaluate(() => document.querySelector('.cx-spice-save')?.click()); await wait(300);
    const saved = await xp.evaluate(() => window.__msgs.find(m => m.t === 'spiceSave'));
    check('Save tells the app the title, cover and series', saved && saved.saved && saved.title && /^https:\/\//.test(saved.cover) && /^\/title\//.test(saved.path), saved ? JSON.stringify(saved).slice(0, 160) : 'no message', 'spice library');
    const chapter = await xp.evaluate(() => (document.querySelector('a[href*="-chapter-"]') || {}).getAttribute?.('href'));
    if (chapter) {
      await xp.evaluate(c => window.__comixium.setSpice({ series: location.pathname.split('/')[2].split('-')[0], saved: true, read: [], last: { path: c + '#page=3', label: 'Ch.1', page: 3, pages: 20 } }), chapter);
      check('Continue replaces Start reading (`.mpage__cta > .mpage__read`)', await until(() => xp.evaluate(() => {
        const c = document.querySelector('.mpage__cta .cx-spice-continue'), r = document.querySelector('.mpage__read');
        return !!c && /Continue/.test(c.textContent) && (!r || getComputedStyle(r).display === 'none');
      }), 4000), '', 'resume at the last page');
      await open(chapter, xp);
      await xp.mouse.move(200, 400);
      for (let i = 0; i < 6; i++) { await xp.mouse.wheel(0, 2500); await wait(600); }
      await wait(2200);
      const reads = await xp.evaluate(() => window.__msgs.filter(m => m.t === 'spiceRead'));
      const last = reads[reads.length - 1];
      check('Reading is recorded (page reached, from `.rpage-progress__seg.is-active`)', last && last.page > 1 && last.pages > 1 && last.path === new URL(BASE + chapter).pathname,
        last ? `page ${last.page} of ${last.pages}, ${reads.length} messages` : 'none', 'spice history and resume');
      const ctrls = await xp.evaluate(() => ['.rpage-chap-ending__like', '.rpage-cmpanel__like', '.rpage-cmpanel__follow'].filter(q => document.querySelector(q)).length);
      check('Reader Like and Follow hidden', await xp.evaluate(() => ['.rpage-chap-ending__like', '.rpage-cmpanel__like', '.rpage-cmpanel__follow']
        .every(q => [...document.querySelectorAll(q)].every(e => getComputedStyle(e).display === 'none'))), `${ctrls} of 3 present`, 'private reading');
    }
    // Reviews read only: no prompt to write one, no Helpful votes, no Report (a title with reviews).
    // They're in the discussion's Reviews tab (`.mdisc .utab`; Comments is open first).
    if (await open('/title/9nej6-return-of-the-blossoming-blade', xp)) {
      await xp.evaluate(() => document.querySelector('.mdisc')?.scrollIntoView());
      await until(() => xp.evaluate(() => { const t = [...document.querySelectorAll('.mdisc .utab')].find(t => /review/i.test(t.textContent)); if (t) t.click(); return !!t; }), 10000);
      // (the cards' footers can draw a moment after the cards)
      const review = () => xp.evaluate(() => {
        if (!document.querySelector('.rv-card')) return null;
        const q = ['.rv-own', '.rv-card__votes', '.rv-card__actions'];
        return { present: q.filter(s => document.querySelector(s)).length, shown: q.filter(s => [...document.querySelectorAll(s)].some(e => e.offsetWidth > 0)).length };
      });
      const rv = await until(async () => { const r = await review(); return r && r.present === 3 ? r : null; }, 12000) || await review().catch(() => null);
      checkData('Reviews read only (`.rv-own`, `.rv-card__votes`, `.rv-card__actions` hidden)', rv && rv.present === 3 && rv.shown === 0, rv ? `${rv.present} of 3 present, ${rv.shown} shown` : 'no reviews', 'private reading');
    }
    await xc.close();
  }

  // --- New-chapter notifications ----------------------------------------------------------------
  // The background check loads /privacy with alerts.js and reads the header bell (signed in only).
  // Signed out here, so this checks the page and the login detection the script starts with.
  section = 'Notifications';
  {
    const ac = await browser.newContext({ userAgent: 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36', viewport: { width: 412, height: 915 } });
    await ac.addInitScript({ content: 'window.__got=null;window.ComixiumAlerts={postMessage:function(s){window.__got=JSON.parse(s);}};' + alertsScript });
    const ap = await ac.newPage();
    await ap.goto(BASE + '/privacy', { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
    const got = await until(() => ap.evaluate(() => window.__got), 30000);
    if (got && got.auth === 'check') blockedSection = true;
    check('The check page (`/privacy`) has the header and reads the login state', got && got.auth === 'out', got ? JSON.stringify(got) : 'no answer', 'new-chapter notifications');
    await ac.close();
  }

  // --- Backup -----------------------------------------------------------------------------------
  // Backups ask comix for the account's follow list the way its own account page does: Import /
  // Export / Sync (`/user?tab=backup`), Export, each format (export.js, run by FollowList.kt). There's
  // no account here, so the page is drawn as for a made-up user (the account page's shell with
  // `"page":"user"`, `/api/v1/user` answering with that user) and the export itself is answered here;
  // what's checked is comix's page and the address it asks.
  section = 'Backup';
  blockedSection = false;
  {
    const UA = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36';
    const user = { id: 1, hashId: 'check', username: 'check', displayName: 'Check' };
    const bc = await browser.newContext({ userAgent: UA, viewport: { width: 412, height: 915 }, isMobile: true });
    await bc.addInitScript({ content: `try { localStorage.setItem('auth', JSON.stringify({ state: { user: ${JSON.stringify(user)} }, version: 0 })); } catch (e) {}` });
    await bc.addInitScript({ content: 'window.__got=null;window.ComixiumExport={postMessage:function(s){window.__got=JSON.parse(s);}};' + exportScript });
    const home = await (await bc.request.get(BASE + '/home')).text().catch(() => '');
    const shell = home.replace(/(id="initial-data"[^>]*>)\{"page":"home","queries":\{[\s\S]*?<\/script>/, '$1{"page":"user","queries":{}}</script>');
    checkData('The page shell carries its page (`initial-data`, `"page":"home"`)', shell !== home && /"page":"user"/.test(shell), '', 'follow list in backups');
    const asked = [];
    await bc.route(u => new URL(u).pathname === '/user', r => r.request().isNavigationRequest() ? r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: shell }) : r.fallback());
    await bc.route(/\/api\/v1\/user(\?|$)/, r => r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ status: 'ok', result: user }) }));
    await bc.route(/\/api\/v1\/user\/.+/, r => {
      const u = new URL(r.request().url());
      if (u.pathname === '/api/v1/user/list-backup/export') { asked.push(u.searchParams.get('format')); return r.fulfill({ status: 200, contentType: 'text/plain', body: 'list:' + u.searchParams.get('format') }); }
      // History and library, two pages each, in the shape comix's lists have (result.items,
      // result.pagination): checks export.js's paging, not the account's real fields.
      if ((u.pathname === '/api/v1/user/history' || u.pathname === '/api/v1/user/following-titles') && u.searchParams.get('limit') === '100') {
        const pg = +u.searchParams.get('page');
        const items = pg === 1 ? [{ id: 1 }, { id: 2 }] : pg === 2 ? [{ id: 3 }] : [];
        return r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ status: 'ok', result: { items, pagination: { current_page: pg, last_page: 2 } } }) });
      }
      if (u.pathname.includes('export')) asked.push('other:' + u.pathname);
      return r.fulfill({ status: 200, contentType: 'application/json', body: '{"status":"ok","result":{"items":[]}}' });
    });
    const bp = await bc.newPage();
    await bp.goto(BASE + '/user?tab=backup', { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
    const got = await until(() => bp.evaluate(() => window.__got), 40000);
    const tabs = await bp.evaluate(() => [...document.querySelectorAll('.utab')].map(t => t.textContent.trim()).join(', ')).catch(() => '');
    check('Account page: Import / Export / Sync has an Export tab (`.utab`)', /Export/.test(tabs), tabs || 'no tabs', 'follow list in backups');
    check('Export asks `/api/v1/user/list-backup/export?format=` csv, txt and mal', asked.join(',') === 'csv,txt,mal', asked.join(', ') || 'nothing asked', 'follow list in backups');
    check('export.js gets all three files from the page', got && got.type === 'files' && got.files && got.files.csv === 'list:csv' && got.files.txt === 'list:txt' && got.files.mal === 'list:mal',
      got ? JSON.stringify(got).slice(0, 160) : 'no answer', 'follow list in backups');
    check('export.js reads every page of the history and library (`/api/v1/user/history`, `/api/v1/user/following-titles`, page & limit)',
      got && got.history && got.library && got.history.items.length === 3 && got.library.items.length === 3,
      got ? JSON.stringify({ history: got.history, library: got.library }).slice(0, 200) : 'no answer', 'everything read, in backups');
    await bc.close();
    // Signed out, comix sends the account page elsewhere: the export says so instead of waiting.
    const oc = await browser.newContext({ userAgent: UA, viewport: { width: 412, height: 915 }, isMobile: true });
    await oc.addInitScript({ content: 'window.__got=null;window.ComixiumExport={postMessage:function(s){window.__got=JSON.parse(s);}};' + exportScript });
    const op = await oc.newPage();
    await op.goto(BASE + '/user?tab=backup', { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
    const out = await until(() => op.evaluate(() => window.__got), 40000);
    check('Signed out, export.js answers "signedOut"', out && out.type === 'signedOut', out ? JSON.stringify(out) : 'no answer', 'follow list in backups');
    await oc.close();
  }

  // --- Tracker sync (comix's own) ------------------------------------------------------------------
  // comix's Sync tab (`/user?tab=backup`, Sync): Connect MangaBaka / Connect AniList ask
  // `/api/v1/user/<tracker>/connect` and send the page to the `authorizeUrl` it answers; the tracker
  // comes back to comix's `/api/v1/user/<tracker>/callback`, which needs the login. The app keeps
  // those sign-ins in its WebView (LinkPolicy.startsSignIn: the trackers' hosts and authorize pages);
  // in a browser tab the callback had no login and showed {"message":"Unauthenticated."}.
  section = 'Tracker sync';
  blockedSection = false;
  {
    const UA = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36';
    const user = { id: 1, hashId: 'check', username: 'check', displayName: 'Check' };
    const AUTHORIZE = { mangabaka: 'https://mangabaka.org/auth/oauth2/authorize', anilist: 'https://anilist.co/api/v2/oauth/authorize' };
    const policy = readFileSync(join(root, 'app/src/main/java/com/notsonata/comixium/web/LinkPolicy.kt'), 'utf8');
    for (const [t, url] of Object.entries(AUTHORIZE)) {
      const u = new URL(url);
      check(`LinkPolicy keeps ${u.host}${u.pathname} in the WebView (TRACKER_AUTHORIZE)`, policy.includes(`"${u.host}" to "${u.pathname}"`), '', 'comix\'s MangaBaka and AniList sync in the app');
    }
    const sc = await browser.newContext({ userAgent: UA, viewport: { width: 412, height: 915 }, isMobile: true });
    await sc.addInitScript({ content: `try { localStorage.setItem('auth', JSON.stringify({ state: { user: ${JSON.stringify(user)} }, version: 0 })); } catch (e) {}` });
    const home = await (await sc.request.get(BASE + '/home')).text().catch(() => '');
    const shell = home.replace(/(id="initial-data"[^>]*>)\{"page":"home","queries":\{[\s\S]*?<\/script>/, '$1{"page":"user","queries":{}}</script>');
    const asked = [], went = [];
    await sc.route(u => new URL(u).pathname === '/user', r => r.request().isNavigationRequest() ? r.fulfill({ status: 200, contentType: 'text/html; charset=utf-8', body: shell }) : r.fallback());
    await sc.route(/\/api\/v1\/user(\?|$)/, r => r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ status: 'ok', result: user }) }));
    await sc.route(/\/api\/v1\/user\/.+/, r => {
      const u = new URL(r.request().url());
      const m = u.pathname.match(/^\/api\/v1\/user\/(mangabaka|anilist)\/connect$/);
      if (m) {
        asked.push(m[1]);
        const to = AUTHORIZE[m[1]] + '?client_id=check&response_type=code&state=check&redirect_uri=' + encodeURIComponent(BASE + '/api/v1/user/' + m[1] + '/callback');
        return r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ status: 'ok', result: { authorizeUrl: to } }) });
      }
      return r.fulfill({ status: 200, contentType: 'application/json', body: '{"status":"ok","result":{"items":[]}}' });
    });
    await sc.route(/^https:\/\/(mangabaka\.org|anilist\.co)\//, r => { went.push(r.request().url()); return r.fulfill({ status: 200, contentType: 'text/html', body: '<p>tracker</p>' }); });
    for (const t of ['MangaBaka', 'AniList']) {
      const key = t.toLowerCase();
      const sp = await sc.newPage();
      await sp.goto(BASE + '/user?tab=backup', { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
      const tab = await until(() => sp.evaluate(() => { const b = [...document.querySelectorAll('.utab')].find(b => /sync/i.test(b.textContent)); if (b) b.click(); return !!b; }).catch(() => false), 30000);
      // Clicked in the page: comix's ads put a layer over it.
      const button = tab && await until(() => sp.evaluate(n => { const b = [...document.querySelectorAll('button')].find(b => b.textContent.trim() === 'Connect ' + n); if (b) b.click(); return !!b; }, t).catch(() => false), 15000);
      check(`Sync tab: "Connect ${t}" button`, !!button, tab ? 'no button' : 'no Sync tab (`.utab`)', 'comix\'s MangaBaka and AniList sync in the app');
      const to = await until(async () => went.find(u => u.startsWith(AUTHORIZE[key])), 15000);
      check(`Connect ${t} asks \`/api/v1/user/${key}/connect\` and goes to its \`authorizeUrl\``, asked.includes(key) && !!to,
        (asked.includes(key) ? 'asked; ' : 'not asked; ') + (to || 'went to ' + (sp.url() || 'nowhere')), 'comix\'s MangaBaka and AniList sync in the app');
      await sp.close();
      // The callback exists and needs comix's login (401 signed out, not 404).
      const cb = await fetch(BASE + '/api/v1/user/' + key + '/callback?code=check&state=check', { headers: { 'User-Agent': UA, Accept: 'application/json' } })
        .then(async r => ({ status: r.status, text: (await r.text()).slice(0, 80) })).catch(e => ({ status: 0, text: String(e) }));
      check(`\`/api/v1/user/${key}/callback\` needs the login (401)`, cb.status === 401, `${cb.status} ${cb.text}`, 'comix\'s MangaBaka and AniList sync in the app');
    }
    await sc.close();
  }

  // --- Domains ----------------------------------------------------------------------------------
  // The app reads comix's list at mycomix.info (DomainList.kt: the "Domains" section's links and
  // copy buttons), leaves a domain that sends pages to `/user/domain-move` (Site.MOVE_PATH), and
  // moves the site's data to the new domain with SiteDataMover.kt's scripts, run here the same way
  // (on a blank page answered for each domain).
  section = 'Domains';
  blockedSection = false;
  {
    const UA = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36';
    const hub = await fetch('https://mycomix.info/', { headers: { 'User-Agent': UA, Accept: 'text/html' } }).then(r => r.ok ? r.text() : '').catch(() => '');
    const part = (hub.match(/id="domains-title"([\s\S]*?)<\/section>/) || [])[1] || '';
    const listed = [...new Set([...part.matchAll(/(?:data-copy|href)="https:\/\/([A-Za-z0-9.-]+)\/?"/g)]
      .map(m => m[1].toLowerCase().replace(/^www\./, ''))
      .filter(h => /^[a-z0-9-]+(\.[a-z0-9-]+)+$/.test(h) && h.split('.')[0].includes('comix') && !h.startsWith('mycomix')))];
    check('mycomix.info lists comix\'s domains (`#domains-title` section)', listed.length > 0 && listed.length <= 8,
      listed.join(', ') || (hub ? 'no domains found' : 'mycomix.info not reachable'), 'domain list, moving on when comix leaves a domain');
    const loc = await fetch('https://comix.to/home', { redirect: 'manual', headers: { 'User-Agent': UA } })
      .then(r => r.headers.get('location') || `status ${r.status}`).catch(() => 'not reachable');
    const elsewhere = /^https?:/.test(loc) && new URL(loc).host === 'comix.to' && !/\/user\/domain-move\/?$/.test(new URL(loc).pathname);
    check('A domain comix left (comix.to) sends pages to `/user/domain-move`', !elsewhere, loc, 'leaving a domain comix is moving away from');

    const target = listed.find(d => d !== new URL(BASE).host);
    if (target) {
      const mover = readFileSync(join(root, 'app/src/main/java/com/notsonata/comixium/web/SiteDataMover.kt'), 'utf8');
      const grab = name => (mover.match(new RegExp('private const val ' + name + ' =\\s*([\\s\\S]*?)\\n\\s*(?:\\n|})')) || [])[1]
        .split('\n').map(l => l.trim().replace(/^\+\s*/, '').replace(/\s*\+$/, '')).filter(Boolean).map(l => JSON.parse(l)).join('');
      const READ = grab('READ'), WRITE = grab('WRITE');
      const dc = await browser.newContext({ userAgent: UA, viewport: { width: 412, height: 915 } });
      await dc.route(/\/__comixium__\/site-data$/, r => r.fulfill({ status: 200, contentType: 'text/html', body: '<!doctype html><meta charset=utf-8><title></title>' }));
      const dp = await dc.newPage();
      const visit = async (url) => {
        await dp.goto(url, { waitUntil: 'domcontentloaded', timeout: 30000 }).catch(() => {});
        for (let i = 0; i < 15 && await challenged(dp); i++) await wait(1000);
        if (await challenged(dp)) return false;
        await dp.waitForLoadState('networkidle', { timeout: 15000 }).catch(() => {});
        return true;
      };
      if (await visit(BASE + '/home') && await visit(`https://${target}/home`)) {
        // Signed out on the old domain: a search, a reader choice, the app's reader layout. The new
        // domain has a key of its own from an earlier visit.
        await dp.evaluate(() => localStorage.setItem('cx.stale', '1'));
        await visit(BASE + '/home');
        await dp.evaluate(() => {
          localStorage.setItem('front_t3.searchHistory', JSON.stringify(['comixium carry check']));
          localStorage.setItem('rpage.lockGroup', '1');
          localStorage.setItem('comixium.reader', JSON.stringify({ layout: 'rail', x: 'left' }));
        });
        await dp.goto(BASE + '/__comixium__/site-data');
        const data = await dp.evaluate(READ);
        await dp.goto(`https://${target}/__comixium__/site-data`);
        await dp.evaluate(`(${WRITE})(${JSON.stringify(data)}, false)`);
        await visit(`https://${target}/home`);
        await wait(1500);
        const after = await dp.evaluate(() => Object.fromEntries(Object.keys(localStorage).map(k => [k, localStorage.getItem(k)])));
        const kept = [
          /comixium carry check/.test(after['front_t3.searchHistory'] || '') && 'search history',
          after['rpage.lockGroup'] === '1' && 'reader choice',
          /"x":"left"/.test(after['comixium.reader'] || '') && 'app reader layout',
        ].filter(Boolean);
        check(`The site keeps the data moved to another domain (${new URL(BASE).host} → ${target})`, kept.length === 3 && !('cx.stale' in after),
          `kept: ${kept.join(', ') || 'nothing'}; ${'cx.stale' in after ? 'old key left' : 'old key gone'}`, 'settings and history surviving a domain switch');
      } else {
        blockedSection = true;
        check(`The site keeps the data moved to another domain (${new URL(BASE).host} → ${target})`, false, 'challenged', 'settings and history surviving a domain switch');
      }
      await dc.close();
    }
  }
} catch (e) {
  check('Check script ran to the end', false, String(e && e.stack || e));
} finally {
  await browser.close();
}

const failed = results.filter(r => !r.ok && !r.skipped);
const skipped = results.filter(r => r.skipped);
const reachable = results.some(r => !r.skipped);
const status = failed.length ? `${failed.length} problem${failed.length > 1 ? 's' : ''}`
  : !reachable ? 'site unreachable (Cloudflare challenge)'
  : skipped.length ? `no problems (${skipped.length} checks skipped behind a Cloudflare challenge)` : 'all good';
const lines = [`# Site check: ${status}`, '', `Checked ${BASE} on ${new Date().toISOString().slice(0, 10)}.`, ''];
if (failed.length) {
  lines.push('## Broken', '', '| Area | Check | Affects | Detail |', '| --- | --- | --- | --- |');
  failed.forEach(r => lines.push(`| ${r.section} | ${r.name} | ${r.affects} | ${String(r.detail).replace(/\|/g, '\\|').slice(0, 200)} |`));
  lines.push('');
}
lines.push('## All checks', '');
results.forEach(r => lines.push(`- ${r.skipped ? '⏭️' : r.ok ? '✅' : '❌'} ${r.section}: ${r.name}${r.skipped ? ' (skipped: Cloudflare challenge)' : ''}`));
console.log(lines.join('\n'));
// On GitHub Actions, also surface each failure as an annotation on the run / pull request.
if (process.env.GITHUB_ACTIONS) {
  const esc = t => String(t).replace(/%/g, '%25').replace(/\r/g, '').replace(/\n/g, ' ');
  failed.forEach(r => console.error(`::error title=Site check: ${esc(r.section)}::${esc(r.name)}. Affects: ${esc(r.affects)}. ${esc(r.detail).slice(0, 300)}`));
  if (skipped.length) console.error(`::warning title=Site check::${skipped.length} checks skipped behind a Cloudflare challenge: ${esc([...new Set(skipped.map(r => r.section))].join(', '))}`);
}
process.exit(failed.length ? 1 : reachable ? 0 : 2);
