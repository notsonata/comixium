/*
 * Comixium page script. Injected at document start into comix pages only (its domains: see Site.kt).
 *  - installs the app stylesheet (ad hiding, native-chrome adjustments)
 *  - neutralises the site's popunder (an empty full-screen <a target=_blank> on <body>)
 *  - reports page state (url, title, login, reader, open dialog, theme colours) to the app
 *  - exposes a few helpers the app calls (open site settings / login, close dialogs, scroll)
 * The CSS placeholder below is replaced by the app with the contents of comixium.css.
 */
(function () {
  'use strict';
  if (window.__comixium) return;
  var CSS = __COMIXIUM_CSS__;
  var native = window.ComixiumNative;

  function post(obj) {
    try { if (native) native.postMessage(JSON.stringify(obj)); } catch (e) { /* bridge gone */ }
  }

  // At document start there may be no <html> yet; everything below copes with that.
  function addStyle() {
    if (document.getElementById('comixium-style')) return;
    var parent = document.head || document.documentElement;
    if (!parent) return;
    var s = document.createElement('style');
    s.id = 'comixium-style';
    s.textContent = CSS;
    parent.appendChild(s);
  }
  addStyle();

  function hostOf(href) {
    try { return new URL(href, location.href).host.toLowerCase(); } catch (e) { return ''; }
  }
  function isSiteHost(h) {
    return /(^|\.)comix\.(ws|to)$/.test(h);
  }

  // --- Popunder / clickjacking guard -------------------------------------------------------
  function isTrap(el) {
    if (!el || el.nodeType !== 1 || el.tagName !== 'A') return false;
    if ((el.textContent || '').trim() || el.children.length) return false;
    var st = el.getAttribute('style') || '';
    var fixed = /position\s*:\s*fixed/i.test(st) ||
      (el.isConnected && window.getComputedStyle(el).position === 'fixed');
    if (!fixed) return false;
    var href = el.getAttribute('href') || '';
    return el.target === '_blank' || (/^https?:/i.test(href) && !isSiteHost(hostOf(href)));
  }
  var trapsRemoved = 0;
  function zap(el) {
    if (el.parentNode) el.parentNode.removeChild(el);
    trapsRemoved++;
  }
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest ? e.target.closest('a') : null;
    if (a && isTrap(a)) {
      e.preventDefault();
      e.stopImmediatePropagation();
      zap(a);
    }
  }, true);
  // --- In-memory downloads ------------------------------------------------------------------
  // Pages build some files in memory (e.g. a library backup) and "download" them through a
  // blob: or data: link, which the app can't fetch. Keep the blobs behind object URLs so they
  // can be handed over even if the page revokes the URL right after clicking.
  var blobs = {};
  var origCreate = URL.createObjectURL;
  URL.createObjectURL = function (obj) {
    var u = origCreate.apply(URL, arguments);
    try { if (obj instanceof Blob && !/^image\//.test(obj.type)) blobs[u] = obj; } catch (e) { /* ignore */ }
    return u;
  };
  var origRevoke = URL.revokeObjectURL;
  URL.revokeObjectURL = function (u) {
    setTimeout(function () { delete blobs[u]; }, 60000);
    return origRevoke.apply(URL, arguments);
  };
  function sendBlob(blob, name) {
    var fr = new FileReader();
    fr.onload = function () {
      var s = String(fr.result);
      post({ t: 'download', name: name, mime: blob.type || 'application/octet-stream', data: s.slice(s.indexOf(',') + 1) });
    };
    fr.readAsDataURL(blob);
  }
  function handleDownload(a) {
    var href = a.href || '';
    if (!a.hasAttribute('download') || !/^(blob|data):/i.test(href)) return false;
    var name = a.getAttribute('download') || 'download';
    if (blobs[href]) sendBlob(blobs[href], name);
    else fetch(href).then(function (r) { return r.blob(); }).then(function (b) { sendBlob(b, name); });
    return true;
  }
  var origAnchorClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (handleDownload(this)) return;
    return origAnchorClick.apply(this, arguments);
  };
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest ? e.target.closest('a[download]') : null;
    if (a && handleDownload(a)) { e.preventDefault(); e.stopImmediatePropagation(); }
  }, true);

  // --- Chapter reader: touch controls ---------------------------------------------------------
  // The site's reader already toggles its controls on a double tap and turns pages on edge taps in
  // paged mode. On top of that: edge taps scroll a long strip, pinch zoom works on chapter pages,
  // and its keyboard-shortcut help is replaced by the app's touch-controls sheet.
  // Mirrors the app's settings (pushed with setPrefs). Some are applied here (taps, zoom, controls
  // layout, mobile layer); the rest (volume keys, full screen...) are only shown in the settings sheet.
  var prefs = {
    tapEdges: true, tapPaged: true, tapLayout: 'sides', tapZone: 'medium', invertTaps: false, controlsTap: 'double',
    pinchZoom: true, layout: 'rail', x: 'right', y: 'top', size: 'normal',
    volumeKeys: true, volumeInvert: false, immersive: true, keepOn: true, longPress: true, controlsHide: '',
    mobile: true, announce: true, share: true,
    gridCols: '2', // titles per row in the site's title grids (carousels, Latest Updates, grid view)
    preferGroups: {} // "Prefer scanlator": series id -> group
  };
  // --- The site's settings, kept the same in every open page ----------------------------------
  // The site keeps its settings (content filter, content preferences, theme, home sections) in
  // localStorage (settings_v2), read once when a page loads. The app keeps several pages open at
  // once (each tab), so a change made in one (More → Theme & content filter) left the others on the
  // old filter, and the next time one of them saved its settings it put the old filter back. Now a
  // page whose settings were changed elsewhere (the storage event, fired in the other pages) stops
  // writing its outdated copy and loads again with the new one: at once while out of sight, else as
  // soon as it is.
  //
  // WebView also writes storage to disk with a delay (longer after a burst of writes), so closing
  // the app soon after a change could lose it. So the app keeps a copy of every change too (the
  // siteSettings message; SiteSettingsCopy.kt) and hands it back to each page at start
  // (window.__cxSite); when storage turns out older than the copy, the copy goes back in before the
  // site reads it. The copy also carries spice mode's notes of the settings it applied, so spice
  // mode doesn't apply them again over the copy.
  var SETTINGS_KEY = 'settings_v2';
  var SETTINGS_REV_KEY = 'comixium.settingsRev';
  var SETTINGS_MARKS = ['comixium.spiceRatings', 'comixium.spiceTheme'];
  var SITE = window.__cxSite || null;
  // Fields that don't change what a page shows: worked out from others, or remembered in passing.
  var SETTINGS_IGNORED = ['customThemePalette', 'legacyHomeVisibilityImported', 'commentSort'];
  var settingsSeen = null;  // the settings this page runs with (as written by it, or read at load)
  var settingsStale = false;
  function canon(v) {
    if (Array.isArray(v)) return '[' + v.map(canon).join(',') + ']';
    if (v && typeof v === 'object') return '{' + Object.keys(v).sort().map(function (k) { return JSON.stringify(k) + ':' + canon(v[k]); }).join(',') + '}';
    return JSON.stringify(v === undefined ? null : v);
  }
  function settingsKey(raw) {
    try {
      var st = (JSON.parse(raw || 'null') || {}).state || {}, o = {};
      for (var k in st) if (SETTINGS_IGNORED.indexOf(k) < 0) o[k] = st[k];
      return canon(o);
    } catch (e) { return ''; }
  }
  function isLocalStorage(store) {
    try { return store === window.localStorage; } catch (e) { return false; }
  }
  try {
    var storageSet = Storage.prototype.setItem;
    Storage.prototype.setItem = function (key, value) {
      if (key !== SETTINGS_KEY || !isLocalStorage(this)) return storageSet.apply(this, arguments);
      if (settingsStale) return; // an outdated copy: the page is about to load the new one
      var now = settingsKey(String(value)), changed = settingsSeen !== null && now !== settingsSeen;
      settingsSeen = now;
      var r = storageSet.apply(this, arguments);
      if (changed) keepSettings(String(value));
      return r;
    };
    settingsSeen = settingsKey(localStorage.getItem(SETTINGS_KEY));
    restoreSettings();
  } catch (e) { /* no Storage */ }

  // A change: numbered (the time) in storage, and a copy to the app.
  function keepSettings(raw) {
    var rev = Date.now(), marks = {};
    try {
      storageSet.call(localStorage, SETTINGS_REV_KEY, String(rev));
      SETTINGS_MARKS.forEach(function (k) { marks[k] = localStorage.getItem(k); });
    } catch (e) { /* storage off */ }
    post({ t: 'siteSettings', value: raw, rev: rev, marks: marks });
  }
  // At start: the app's copy back in when storage has an older one (or none).
  function restoreSettings() {
    if (!SITE || typeof SITE.value !== 'string' || !(SITE.rev > 0)) return;
    if ((+localStorage.getItem(SETTINGS_REV_KEY) || 0) >= SITE.rev) return;
    storageSet.call(localStorage, SETTINGS_KEY, SITE.value);
    storageSet.call(localStorage, SETTINGS_REV_KEY, String(SITE.rev));
    var marks = SITE.marks || {};
    SETTINGS_MARKS.forEach(function (k) {
      if (typeof marks[k] === 'string') storageSet.call(localStorage, k, marks[k]);
      else localStorage.removeItem(k);
    });
    settingsSeen = settingsKey(SITE.value);
  }
  function reloadForSettings() {
    if (!settingsStale || !document.hidden) return;
    settingsStale = false; // the reload reads them fresh
    location.reload();
  }
  window.addEventListener('storage', function (e) {
    if (e.key !== SETTINGS_KEY && e.key !== null) return;
    if (!isLocalStorage(e.storageArea)) return;
    var now = settingsKey(e.newValue);
    if (settingsSeen === null || now === settingsSeen) return;
    settingsSeen = now;
    settingsStale = true;
    reloadForSettings();
  });
  document.addEventListener('visibilitychange', reloadForSettings);

  // Spice mode (a page in spice mode's own WebView profile, see SpiceMode.kt): its content filter
  // and theme go into the site's own settings (settings_v2, this profile's only) before the site
  // reads them. Each is written only when spice settings change, so changes made in the site's own
  // Theme & content filter dialog stay until then. Turning the spice theme off puts the site's main
  // theme back.
  var SPICE = window.__cxSpice || null;
  if (SPICE) {
    try {
      var sv = JSON.parse(localStorage.getItem('settings_v2') || 'null') || { state: {}, version: 4 };
      sv.state = sv.state || {};
      if (sv.version == null) sv.version = 4;
      var ratingsKey = JSON.stringify(SPICE.ratings || []);
      if (SPICE.ratings && SPICE.ratings.length && localStorage.getItem('comixium.spiceRatings') !== ratingsKey) {
        sv.state.contentRatings = SPICE.ratings;
        localStorage.setItem('comixium.spiceRatings', ratingsKey);
      }
      if (SPICE.theme) {
        var themeKey = JSON.stringify(SPICE.theme);
        if (localStorage.getItem('comixium.spiceTheme') !== themeKey) {
          var ct = { bg: SPICE.theme.bg, text: SPICE.theme.text, accent: SPICE.theme.accent, surface: null, readerBg: null };
          sv.state.theme = 'custom';
          sv.state.themePreset = null;
          sv.state.customTheme = ct;
          sv.state.customThemeSeed = ct;
          delete sv.state.customThemePalette; // the site works it out from customTheme
          localStorage.setItem('comixium.spiceTheme', themeKey);
        }
      } else if (localStorage.getItem('comixium.spiceTheme')) {
        sv.state.theme = 'main';
        sv.state.themePreset = null;
        sv.state.customTheme = null;
        sv.state.customThemeSeed = null;
        delete sv.state.customThemePalette;
        localStorage.removeItem('comixium.spiceTheme');
      }
      localStorage.setItem('settings_v2', JSON.stringify(sv));
      // "Your comix account": the site's record of the login, copied from the app's pages.
      if (typeof SPICE.auth === 'string' && SPICE.auth.charAt(0) === '{') localStorage.setItem('auth', SPICE.auth);
    } catch (e) { /* storage off */ }
  }
  try { if (settingsSeen === null) settingsSeen = settingsKey(localStorage.getItem(SETTINGS_KEY)); } catch (e) { /* storage off */ }
  var DEFAULTS = { layout: 'rail', x: 'right', y: 'top', size: 'normal' };
  var PREFS_KEY = 'comixium.reader';
  try { var saved = JSON.parse(localStorage.getItem(PREFS_KEY) || 'null'); if (saved) setPrefsFrom(saved); } catch (e) { /* none */ }

  function setPrefsFrom(p) {
    if (p.layout === 'minimal') { // older "minimal" layout = rail with only the chapter switcher and settings
      p.layout = 'rail';
      if (p.controlsHide === undefined) p.controlsHide = 'home,series,comments,chapters,autoscroll';
    }
    if (typeof p.volume === 'string' && p.volumeKeys === undefined) { // older single "volume" setting
      p.volumeKeys = p.volume !== 'off';
      p.volumeInvert = p.volume === 'inverted';
    }
    // Turning announcements back on also brings back the ones dismissed one by one.
    if ((p.announce === true && prefs.announce === false) || p.clearDismissed) saveDismissed([]);
    for (var k in p) {
      if (!Object.prototype.hasOwnProperty.call(prefs, k)) continue;
      if (k === 'preferGroups') { prefs.preferGroups = p[k] && typeof p[k] === 'object' ? p[k] : {}; continue; }
      prefs[k] = typeof prefs[k] === 'boolean' ? !!p[k] : String(p[k]);
    }
  }

  // Prefs live on <html> as data-cx-* attributes (see comixium.css): reader controls
  // layout/position/size, the mobile optimizations switch, and which page this is.
  function pageKey() {
    var path = location.pathname.replace(/\/+$/, '') || '/';
    // The site opens /user on Edit Profile when no tab is named.
    if (path === '/user') return 'user-' + (new URLSearchParams(location.search).get('tab') || 'edit');
    if (path === '/' || path === '/home') return 'home';
    return path.split('/')[1] || 'home';
  }
  function setAttr(root, name, value) {
    if (value === null) { if (root.hasAttribute(name)) root.removeAttribute(name); }
    else if (root.getAttribute(name) !== value) root.setAttribute(name, value);
  }
  function applyControls() {
    var root = document.documentElement;
    if (!root) return;
    setAttr(root, 'data-cx-mobile', prefs.mobile ? '' : null);
    setAttr(root, 'data-cx-hide', prefs.controlsHide ? prefs.controlsHide.split(',').join(' ') : null);
    setAttr(root, 'data-cx-spice', SPICE ? '' : null);
    setAttr(root, 'data-cx-spice-private', SPICE && SPICE.private ? '' : null);
    setAttr(root, 'data-cx-no-announce', prefs.announce ? null : '');
    setAttr(root, 'data-cx-no-share', prefs.share ? null : '');
    setAttr(root, 'data-cx-page', pageKey());
    gridColumns(root);
    [['layout', 'data-cx-layout'], ['x', 'data-cx-x'], ['y', 'data-cx-y'], ['size', 'data-cx-size']].forEach(function (a) {
      var v = prefs[a[0]];
      if (v === DEFAULTS[a[0]]) { if (root.hasAttribute(a[1])) root.removeAttribute(a[1]); }
      else if (root.getAttribute(a[1]) !== v) root.setAttribute(a[1], v);
    });
  }

  function isReader() {
    return !!(document.body && document.body.classList.contains('rpage-body'));
  }

  // Titles per row in the site's title grids (comixium.css, html[data-cx-grid-cols]). The carousels
  // are Swiper rails sized by their slides' CSS width (slidesPerView 'auto'), so a rail drawn before
  // the setting applied is told to measure its slides again.
  var gridColsApplied = '';
  function gridColumns(root) {
    var cols = /^[3-5]$/.test(prefs.gridCols) ? prefs.gridCols : null;
    setAttr(root, 'data-cx-grid-cols', cols);
    var key = (cols || '2') + '|' + root.getAttribute('data-cx-page');
    if (key === gridColsApplied) return;
    gridColsApplied = key;
    var remeasure = function () {
      [].forEach.call(document.querySelectorAll('.rail-swiper'), function (el) {
        try { if (el.swiper && el.swiper.update) el.swiper.update(); } catch (e) { /* not ready */ }
      });
    };
    requestAnimationFrame(remeasure);
    setTimeout(remeasure, 400);
  }

  /*
   * One step forward (dir=1) or back (dir=-1) in the chapter reader, through the reader's own
   * keyboard shortcuts so its settings apply: ArrowDown/ArrowUp scroll a long strip by the
   * user's scroll distance; s/w turn pages in paged mode regardless of reading direction.
   */
  function readerStep(dir) {
    var r = document.querySelector('.rpage');
    if (!r) return false;
    var paged = !r.classList.contains('rpage--long-strip');
    var key = paged ? (dir > 0 ? 's' : 'w') : (dir > 0 ? 'ArrowDown' : 'ArrowUp');
    var code = paged ? (dir > 0 ? 'KeyS' : 'KeyW') : key;
    window.dispatchEvent(new KeyboardEvent('keydown', { key: key, code: code, bubbles: true, cancelable: true }));
    return true;
  }

  // Reader taps. The app handles every one-finger tap on the page itself so each behaviour can be
  // configured: edge zones (sides or top/bottom, three sizes, invertible) turn the page in paged
  // mode or scroll a screen in long strip, and the middle shows/hides the reader controls with a
  // double tap, a single tap, or not at all. The tap is kept from the reader's own handler, but its
  // page-turn library (which tracks touches on document) still gets the touch end.
  var tap = null, touches = 0, lastCenterTap = 0, redispatching = false;
  var ZONES = { small: 0.2, medium: 0.25, large: 0.35 };
  function onPage(t) {
    return t && t.closest && t.closest('.rpage-main') && !t.closest('button, a, input, textarea, select, label');
  }
  function toggleControls() {
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'x', code: 'KeyX', bubbles: true, cancelable: true }));
  }
  function centerTap() {
    if (prefs.controlsTap === 'off') return;
    if (prefs.controlsTap === 'single') { toggleControls(); return; }
    var now = Date.now();
    if (now - lastCenterTap < 320) { lastCenterTap = 0; toggleControls(); } else lastCenterTap = now;
  }
  function tapZone(e, paged, r) {
    var vv = window.visualViewport;
    var fx = vv ? (e.clientX - vv.offsetLeft) / vv.width : e.clientX / window.innerWidth;
    var fy = vv ? (e.clientY - vv.offsetTop) / vv.height : e.clientY / window.innerHeight;
    var z = ZONES[prefs.tapZone] || 0.25;
    var zone;
    if (prefs.tapLayout === 'vertical') {
      zone = fy < z ? -1 : fy > 1 - z ? 1 : 0;
    } else {
      zone = fx < z ? -1 : fx > 1 - z ? 1 : 0;
      if (paged && r.classList.contains('rpage--rtl')) zone = -zone; // right-to-left books: left is next
    }
    return prefs.invertTaps ? -zone : zone;
  }
  window.addEventListener('pointerdown', function (e) {
    if (redispatching || e.pointerType !== 'touch') return;
    touches++;
    tap = touches === 1 && onPage(e.target) ? { x: e.clientX, y: e.clientY, t: Date.now(), id: e.pointerId } : null;
  }, true);
  window.addEventListener('pointercancel', function (e) {
    if (e.pointerType === 'touch') touches = Math.max(0, touches - 1);
    tap = null;
  }, true);
  window.addEventListener('pointerup', function (e) {
    if (redispatching || e.pointerType !== 'touch') return;
    touches = Math.max(0, touches - 1);
    var t = tap;
    tap = null;
    if (!t || e.pointerId !== t.id) return;
    if (Math.abs(e.clientX - t.x) > 10 || Math.abs(e.clientY - t.y) > 10 || Date.now() - t.t > 350) return;
    var r = document.querySelector('.rpage');
    if (!r) return;
    e.stopPropagation();
    redispatching = true;
    try {
      document.dispatchEvent(new PointerEvent('pointerup', {
        pointerId: e.pointerId, pointerType: 'touch', isPrimary: e.isPrimary,
        clientX: e.clientX, clientY: e.clientY, screenX: e.screenX, screenY: e.screenY, button: e.button
      }));
    } finally { redispatching = false; }
    var paged = !r.classList.contains('rpage--long-strip');
    var zone = tapZone(e, paged, r);
    if (zone !== 0 && (paged ? prefs.tapPaged : prefs.tapEdges)) { readerStep(zone); return; }
    centerTap();
  }, true);

  // --- One settings sheet: the app's reader options inside the site's own settings panel --------
  // The reader's gear opens the site's settings (a bottom sheet with mobile optimizations); these
  // sections are appended to it in the same markup, so there is one place for every reader option.
  // Changes apply here at once and are sent to the app, which stores them and syncs other pages.
  // Laid out like the app's own settings: switches for on/off options, segmented choices, and chips
  // for the buttons shown. Rows: [type, pref key, label, hint or options, only-when].
  var SECTIONS = [
    ['Chapters', [
      ['prefer', 'preferGroup', 'Prefer scanlator', '']
    ]],
    ['Tapping', [
      ['switch', 'tapPaged', 'Tap to turn pages', 'Paged mode: tap the edges'],
      ['switch', 'tapEdges', 'Tap to scroll', 'Long strip: tap the edges to move a screen'],
      ['choice', 'tapLayout', 'Tap zones', [['sides', 'Left & right'], ['vertical', 'Top & bottom']], 'taps'],
      ['choice', 'tapZone', 'Tap zone size', [['small', 'Small'], ['medium', 'Medium'], ['large', 'Large']], 'taps'],
      ['switch', 'invertTaps', 'Invert tap zones', 'Left / top goes forward', 'taps'],
      ['choice', 'controlsTap', 'Show controls with', [['double', 'Double tap'], ['single', 'Single tap'], ['off', 'Off']]]
    ]],
    ['Screen & keys', [
      ['switch', 'immersive', 'Full screen', 'Hide the status and navigation bars'],
      ['switch', 'keepOn', 'Keep screen on', 'While a chapter is open'],
      ['switch', 'volumeKeys', 'Volume keys turn pages', 'Uses your scroll distance'],
      ['switch', 'volumeInvert', 'Invert volume keys', 'Volume up goes forward', 'volume'],
      ['switch', 'pinchZoom', 'Pinch to zoom', 'Zoom into a page with two fingers'],
      ['switch', 'longPress', 'Long-press image menu', 'Save, share or copy a page']
    ]],
    ['Controls', [
      ['choice', 'layout', 'Style', [['rail', 'Rail'], ['bar', 'Bar']]],
      ['checks', 'controlsHide', 'Buttons shown', 'The settings button always stays'],
      ['choice', 'y', 'Position', [['top', 'Top'], ['bottom', 'Bottom']]],
      ['choice', 'x', 'Side', [['left', 'Left'], ['center', 'Center'], ['right', 'Right']], 'rail'],
      ['choice', 'size', 'Size', [['normal', 'Normal'], ['large', 'Large']]]
    ]]
  ];
  // Which reader control buttons to show (the settings button always stays).
  var CONTROL_ITEMS = [
    ['chapter', 'Chapter switcher'], ['home', 'Home'], ['series', 'Series page'],
    ['comments', 'Comments'], ['chapters', 'Chapter list'], ['autoscroll', 'Auto-scroll'], ['download', 'Download']
  ];
  var GESTURES_HINT = 'Swipe to turn pages or scroll, pinch to zoom, tap or drag the progress bar to jump, ' +
    'and use Back to leave the chapter. Tap zones and the controls tap work as set above.';
  var CHECK_SVG = '<svg viewBox="0 0 24 24" width="14" height="14" aria-hidden="true"><path d="M20 6 9 17l-5-5" fill="none" ' +
    'stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/></svg>';
  function hiddenControls() {
    return prefs.controlsHide ? prefs.controlsHide.split(',') : [];
  }
  // Rows that only matter while another option is on are greyed out otherwise.
  function rowEnabled(when) {
    if (when === 'taps') return prefs.tapPaged || prefs.tapEdges;
    if (when === 'volume') return prefs.volumeKeys;
    if (when === 'rail') return prefs.layout !== 'bar'; // the bar always spans the width
    return true;
  }
  function esc(t) { return String(t).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/"/g, '&quot;'); }
  function renderRow(r) {
    var type = r[0], key = r[1];
    if (type === 'prefer') {
      return '<div class="cx-row cx-row--switch cx-row--prefer" role="switch" tabindex="0" data-prefer-toggle data-when="">' +
        '<span class="cx-row__text"><span class="cx-row__label">' + esc(r[2]) + '</span>' +
        '<span class="cx-row__hint cx-prefer-hint"></span></span><span class="cx-switch" aria-hidden="true"></span></div>';
    }
    if (type === 'switch') {
      return '<div class="cx-row cx-row--switch" role="switch" tabindex="0" data-key="' + key + '" data-when="' + (r[4] || '') + '">' +
        '<span class="cx-row__text"><span class="cx-row__label">' + esc(r[2]) + '</span>' +
        '<span class="cx-row__hint">' + esc(r[3]) + '</span></span><span class="cx-switch" aria-hidden="true"></span></div>';
    }
    var out = '<div class="cx-row cx-row--choice" data-when="' + (r[4] || '') + '"><span class="cx-row__text">' +
      '<span class="cx-row__label">' + esc(r[2]) + '</span>' + (type === 'checks' ? '<span class="cx-row__hint">' + esc(r[3]) + '</span>' : '') + '</span>';
    if (type === 'checks') {
      out += '<div class="cx-chips">';
      for (var i = 0; i < CONTROL_ITEMS.length; i++) {
        out += '<span class="cx-chip" role="checkbox" tabindex="0" data-check="' + CONTROL_ITEMS[i][0] + '">' + CHECK_SVG + esc(CONTROL_ITEMS[i][1]) + '</span>';
      }
      return out + '</div></div>';
    }
    out += '<div class="cx-seg" role="radiogroup" data-key="' + key + '">';
    for (var j = 0; j < r[3].length; j++) {
      out += '<span class="cx-seg__opt" role="radio" tabindex="0" data-v="' + r[3][j][0] + '">' + esc(r[3][j][1]) + '</span>';
    }
    return out + '</div></div>';
  }
  function renderSettings() {
    var out = '';
    for (var i = 0; i < SECTIONS.length; i++) {
      out += '<section class="rpage-settings__group cx-group"><h3 class="rpage-settings__title mono">' + SECTIONS[i][0] + '</h3><div class="cx-card">';
      for (var j = 0; j < SECTIONS[i][1].length; j++) out += renderRow(SECTIONS[i][1][j]);
      out += '</div></section>';
    }
    return out + '<p class="rpage-settings__hint">' + GESTURES_HINT + '</p>';
  }
  // Rows are drawn once and then updated in place, so switches animate instead of being redrawn.
  function syncSettings(box) {
    var i, el;
    var rows = box.querySelectorAll('.cx-row');
    for (i = 0; i < rows.length; i++) rows[i].classList.toggle('is-disabled', !rowEnabled(rows[i].getAttribute('data-when')));
    var switches = box.querySelectorAll('.cx-row--switch');
    for (i = 0; i < switches.length; i++) {
      el = switches[i];
      setAttr(el, 'aria-checked', prefs[el.getAttribute('data-key')] ? 'true' : 'false');
    }
    var opts = box.querySelectorAll('.cx-seg__opt');
    for (i = 0; i < opts.length; i++) {
      el = opts[i];
      var on = String(prefs[el.parentElement.getAttribute('data-key')]) === el.getAttribute('data-v');
      el.classList.toggle('is-on', on);
      setAttr(el, 'aria-checked', on ? 'true' : 'false');
    }
    syncPreferRow(box);
    var hidden = hiddenControls();
    var chips = box.querySelectorAll('.cx-chip[data-check]');
    for (i = 0; i < chips.length; i++) {
      el = chips[i];
      var shown = hidden.indexOf(el.getAttribute('data-check')) < 0;
      el.classList.toggle('is-on', shown);
      setAttr(el, 'aria-checked', shown ? 'true' : 'false');
    }
  }
  function changePref(key, value) {
    var change = {};
    change[key] = value;
    window.__comixium.setPrefs(change);
    post({ t: 'pref', key: key, value: value });
  }
  function onSettingClick(e) {
    var t = e.target;
    if (!t || !t.closest) return;
    var row = t.closest('.cx-row');
    if (!row || row.classList.contains('is-disabled')) return;
    var chip = t.closest('.cx-chip'), opt = t.closest('.cx-seg__opt');
    if (row.hasAttribute('data-prefer-toggle')) {
      togglePrefer();
    } else if (chip) {
      var hidden = hiddenControls(), id = chip.getAttribute('data-check'), at = hidden.indexOf(id);
      if (at >= 0) hidden.splice(at, 1); else hidden.push(id);
      changePref('controlsHide', hidden.join(','));
    } else if (opt) {
      var raw = opt.getAttribute('data-v');
      changePref(opt.parentElement.getAttribute('data-key'), raw === 'true' ? true : raw === 'false' ? false : raw);
    } else if (row.classList.contains('cx-row--switch')) {
      var key = row.getAttribute('data-key');
      changePref(key, !prefs[key]);
    } else {
      return;
    }
    e.preventDefault();
    e.stopPropagation();
  }
  function readerSettingsSections() {
    var body = document.querySelector('.rpage-settings__body');
    if (!body) return;
    var box = body.querySelector(':scope > #cx-reader-settings');
    if (!box) {
      box = document.createElement('div');
      box.id = 'cx-reader-settings';
      box.addEventListener('click', onSettingClick);
      body.appendChild(box);
    }
    if (!box.firstChild) box.innerHTML = renderSettings();
    askChoice(true); // the groups for "Prefer scanlator"
    syncSettings(box);
    // The site's own "Hide controls: single / double tap" no longer applies (the app handles
    // those taps; see "Show controls with"), so hide it rather than show two settings for one thing.
    var titles = body.querySelectorAll(':scope > .rpage-settings__group > .rpage-settings__title');
    for (var i = 0; i < titles.length; i++) {
      if (/^hide controls$/i.test(titles[i].textContent.trim())) titles[i].parentElement.classList.add('cx-hidden');
    }
  }

  // --- Account menu: Followed Titles and Read History are app tabs --------------------------
  // In the account pages (More → Account settings...), those two menu items switch to the app's
  // Library and History tabs; Back there returns to the account page.
  var APP_TABS = { 'followed titles': 'library', 'read history': 'history' };
  window.addEventListener('click', function (e) {
    var item = e.target && e.target.closest ? e.target.closest('.umenu__item') : null;
    if (!item) return;
    var label = ((item.querySelector('.umenu__text') || item).textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
    var tab = APP_TABS[label];
    if (!tab) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    var open = document.querySelector('.umenu.is-open .umenu__trigger');
    if (open) open.click();
    post({ t: 'appTab', tab: tab });
  }, true);

  // --- Prefer scanlator -------------------------------------------------------------------
  // Per series, a preferred group: Prev and Next open its version of the chapter, or the most liked
  // version when it has none. It's the default: a series read for the first time prefers the group
  // of the chapter open. Turning it off picks the site's "Lock to this group" for that series
  // (LOCK), and turning that off too, neither (NONE). The app looks the versions up (the series
  // page's chapter search, in a hidden page) and sends where each button goes (setChapterChoice);
  // until then, or with the lock, the site's own Prev and Next work as usual. Going there loads the
  // page anew, replacing this one in history as the site's own chapter switch does.
  var choice = null, asked = '';
  var LOCK = '=lock', NONE = '=none';
  function readerPath() {
    var m = /^\/title\/[^/]+\/\d+-chapter-[^/?#]+/.exec(location.pathname);
    return m ? m[0] : '';
  }
  function seriesId() {
    var m = /^\/title\/([^/-]+)/.exec(location.pathname);
    return m ? m[1] : '';
  }
  /** The series' choice: a group, LOCK, NONE, or '' (not chosen yet: prefer, once the group is known). */
  function seriesChoice() {
    var id = seriesId();
    return (id && prefs.preferGroups && prefs.preferGroups[id]) || '';
  }
  function preferredGroup() {
    var v = seriesChoice();
    return v === LOCK || v === NONE ? '' : v;
  }
  // The site reads its lock from page storage as its reader opens: set it for the series first.
  var lockSet = '';
  function seriesLock() {
    var id = seriesId();
    if (!id) return;
    var want = seriesChoice() === LOCK ? '1' : '0';
    if (lockSet === id + want) return;
    lockSet = id + want;
    try { if (localStorage.getItem('rpage.lockGroup') !== want) localStorage.setItem('rpage.lockGroup', want); } catch (e) { /* private mode */ }
  }
  /** A series read for the first time prefers the group of the chapter open. */
  function autoPrefer() {
    if (seriesChoice() || !readerPath()) return;
    var g = currentGroup();
    if (g) setPreferred(g);
  }
  seriesLock();
  function sameGroup(a, b) { return String(a || '').trim().toLowerCase() === String(b || '').trim().toLowerCase(); }
  function isOnline() { return !appOffline && navigator.onLine !== false; }
  function choiceHere() { return choice && choice.path === readerPath() ? choice : null; }
  /** Asks the app where Prev and Next go: with a preferred group, or for the settings' group list. */
  function askChoice(always) {
    var p = readerPath();
    if (!p || !isReader() || !isOnline() || choiceHere() || asked === p) return;
    if (!always && !preferredGroup() && seriesChoice()) return;
    asked = p;
    post({ t: 'chapterChoice', path: p });
  }
  function currentGroup() {
    var c = choiceHere();
    if (c && c.current) return c.current;
    // The chapter list marks the chapter open; the chapter's end names its group.
    var g = document.querySelector('.rpage-chaplist__item.is-active .rpage-chaplist__group') ||
      document.querySelector('.rpage-chap-ending__meta strong');
    var t = g ? g.textContent.replace(/\s+/g, ' ').trim() : '';
    return /^unknown group$/i.test(t) ? '' : t;
  }
  function setPreferred(group) {
    var id = seriesId();
    if (!id) return;
    var map = {};
    for (var k in prefs.preferGroups) map[k] = prefs.preferGroups[k];
    if (group) map[id] = group; else delete map[id];
    window.__comixium.setPrefs({ preferGroups: map });
    seriesLock();
    post({ t: 'pref', key: 'preferGroup', value: { series: id, group: group || '' } });
    asked = '';
    askChoice(true);
    preferScanlator();
  }
  // "Prefer this group" and the site's "Lock to this group" are one or the other (or neither).
  function siteLockInput() {
    return document.querySelector('.rpage-modal--chaplist .rpage-chaplist__lock:not(.cx-chaplist-prefer) input');
  }
  /** Makes the site's lock checkbox (and its state) [on]. */
  function siteLock(on) {
    try { localStorage.setItem('rpage.lockGroup', on ? '1' : '0'); } catch (e) { /* private mode */ }
    var input = siteLockInput();
    if (input && input.checked !== on) input.click();
  }
  function siteLockOff() { siteLock(false); }
  /** Prefer this chapter's group, or stop preferring (back to the site's lock, for this series). */
  function togglePrefer() {
    if (preferredGroup()) { setPreferred(LOCK); siteLock(true); return; }
    var g = currentGroup();
    if (!g) return;
    setPreferred(g);
    siteLockOff();
  }
  document.addEventListener('click', function (e) {
    var lock = e.target && e.target.closest ? e.target.closest('.rpage-chaplist__lock:not(.cx-chaplist-prefer)') : null;
    if (!lock) return;
    setTimeout(function () {
      var input = siteLockInput();
      if (!input) return;
      // The lock, for this series: instead of preferring. Off as well: neither.
      if (input.checked) { if (seriesChoice() !== LOCK) setPreferred(LOCK); }
      else if (seriesChoice() === LOCK) setPreferred(NONE);
    }, 0);
  }, true);
  var CHECK_11 = '<svg viewBox="0 0 24 24" width="11" height="11" aria-hidden="true"><path d="M20 6 9 17l-5-5" fill="none" ' +
    'stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/></svg>';
  function preferLabel(group) {
    var pref = preferredGroup();
    return pref && !sameGroup(pref, currentGroup()) ? 'Prefer ' + pref + ' when prev, next chap' : 'Prefer this group when prev, next chap';
  }
  // In the reader's chapter list, under the site's "Lock to this group", made the same way.
  function chapterListPrefer() {
    var lock = document.querySelector('.rpage-modal--chaplist .rpage-chaplist__lock:not(.cx-chaplist-prefer)');
    if (!lock || !readerPath()) return;
    var row = lock.nextElementSibling;
    if (!row || !row.classList.contains('cx-chaplist-prefer')) {
      row = document.createElement('label');
      row.className = 'rpage-chaplist__lock cx-chaplist-prefer';
      row.setAttribute('role', 'checkbox');
      row.innerHTML = '<span class="rpage-chaplist__lock-box" aria-hidden="true"></span><span class="cx-chaplist-prefer__text"></span>';
      row.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        togglePrefer();
      });
      lock.insertAdjacentElement('afterend', row);
      // Preferring turns the lock off, also when it was set from the reader settings (once, as
      // the list opens: a tap on the lock afterwards turns preferring off instead).
      if (preferredGroup()) siteLockOff();
    }
    askChoice(true); // this chapter's group, for "this group"
    var on = !!preferredGroup();
    row.classList.toggle('is-on', on);
    setAttr(row, 'aria-checked', on ? 'true' : 'false');
    var box = row.querySelector('.rpage-chaplist__lock-box');
    if (box && (box.innerHTML !== '') !== on) box.innerHTML = on ? CHECK_11 : '';
    var text = row.querySelector('.cx-chaplist-prefer__text');
    var label = preferLabel();
    if (text && text.textContent !== label) text.textContent = label;
    row.classList.toggle('is-disabled', !on && !currentGroup());
  }
  /** The switch in the reader settings. */
  function syncPreferRow(box) {
    var row = box.querySelector('[data-prefer-toggle]');
    if (!row) return;
    var section = row.closest('.cx-group');
    if (section) section.classList.toggle('cx-hidden', !readerPath());
    var pref = preferredGroup(), cur = currentGroup();
    setAttr(row, 'aria-checked', pref ? 'true' : 'false');
    row.classList.toggle('is-disabled', !pref && !cur);
    var hint = row.querySelector('.cx-prefer-hint');
    var text = pref ? pref + ": Prev and Next open its version of each chapter, or the most liked one when it has none. Off: Lock to this group"
      : cur ? "Prev and Next open this chapter's group (" + cur + ") when it has the chapter, else the most liked version. Turns off Lock to this group"
        : (isOnline() ? 'Finding this chapter\'s group…' : 'Offline: the site picks');
    if (hint && hint.textContent !== text) hint.textContent = text;
  }
  /** Where Prev or Next goes for the preferred group, once known. */
  function pickFor(dir) {
    var c = choiceHere();
    if (!preferredGroup() || !c) return null;
    var pick = c[dir];
    return pick && pick.path && pick.path !== readerPath() ? pick : null;
  }
  // With "Lock to this group" on (the site's default), its own Prev and Next stay in the group of
  // the chapter shown: when that's where the pick goes anyway, the site switches without a reload.
  function siteGoesThere(pick) {
    var lock = true;
    try { lock = localStorage.getItem('rpage.lockGroup') !== '0'; } catch (e) { /* default */ }
    if (!lock) return false;
    var c = choiceHere();
    return pick.how === 'part' || (pick.how === 'preferred' && c && sameGroup(c.current, pick.group));
  }
  function chapterButton(el) {
    var b = el && el.closest ? el.closest('.rpage-floatctl__btn, .rpage-chap-ending__nav-btn') : null;
    if (!b) return null;
    var label = b.getAttribute('aria-label') || '';
    if (label === 'Next chapter') return { btn: b, dir: 'next' };
    if (label === 'Previous chapter') return { btn: b, dir: 'prev' };
    if (b.classList.contains('rpage-chap-ending__nav-btn')) {
      var t = b.textContent.replace(/\s+/g, ' ').trim();
      if (/^next\b/i.test(t)) return { btn: b, dir: 'next' };
      if (/^prev/i.test(t)) return { btn: b, dir: 'prev' };
    }
    return null;
  }
  function goChapter(dir, e) {
    var pick = pickFor(dir);
    if (!pick || siteGoesThere(pick)) { stepFrom = readerPath(); stepAt = Date.now(); return; }
    e.preventDefault();
    e.stopImmediatePropagation();
    // A fresh load resumes the page the account last reached in that chapter; Prev and Next start
    // it at page 1, as the site's own buttons do (#page= is the site's start page).
    location.replace(pick.path + '#page=1');
  }
  // The site's own Prev and Next switch chapters in place, keeping the scroll offset until the new
  // chapter's data and, signed in, its saved page have loaded (and for good if that fails): the new
  // chapter showed from the middle. It starts at the top as soon as its address is set.
  var stepFrom = '', stepAt = 0;
  function chapterStepped() {
    var p = readerPath();
    if (!stepFrom || p === stepFrom) return;
    var fresh = Date.now() - stepAt < 30000;
    stepFrom = '';
    // Instant: the site's smooth scrolling would run through the whole chapter on the way up.
    if (p && fresh) window.scrollTo({ top: 0, left: 0, behavior: 'instant' });
  }
  // The start page in the address has been read once the pages are listed; a reload resumes again.
  function dropStartPage() {
    if (location.hash === '#page=1' && document.querySelector('.rpage-progress__seg')) {
      history.replaceState(history.state, '', location.pathname + location.search);
    }
  }
  window.addEventListener('click', function (e) {
    var d = chapterButton(e.target);
    if (d && !d.btn.disabled) goChapter(d.dir, e);
  }, true);
  window.addEventListener('keydown', function (e) {
    if (!isReader() || e.ctrlKey || e.metaKey || e.altKey) return;
    var t = e.target;
    if (t && (t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName))) return;
    var k = String(e.key || '').toLowerCase();
    if (k === 'n' || k === ']') goChapter('next', e);
    else if (k === 'b' || k === '[') goChapter('prev', e);
  }, true);
  function pickText(pick) {
    return 'Ch. ' + pick.number + (pick.group ? ' · ' + pick.group : '') + (pick.how === 'liked' ? ' (most liked)' : '');
  }
  function preferScanlator() {
    seriesLock();
    if (!isReader()) return;
    dropStartPage();
    askChoice(false);
    autoPrefer();
    chapterListPrefer();
    // The site disables Prev or Next when the locked group has no chapter there; another group may.
    var btns = document.querySelectorAll('.rpage-floatctl__btn, .rpage-chap-ending__nav-btn');
    for (var i = 0; i < btns.length; i++) {
      var d = chapterButton(btns[i]);
      if (!d) continue;
      var pick = pickFor(d.dir);
      if (pick && btns[i].disabled) btns[i].disabled = false;
      if (btns[i].classList.contains('rpage-floatctl__btn')) {
        var title = pick ? (d.dir === 'next' ? 'Next chapter: ' : 'Previous chapter: ') + pickText(pick) : (d.dir === 'next' ? 'Next chapter' : 'Previous chapter');
        if (btns[i].title !== title) btns[i].title = title;
      }
    }
    // Under the chapter's end buttons: where Next goes.
    var next = pickFor('next');
    var navs = document.querySelectorAll('.rpage-chap-ending__nav');
    for (var j = 0; j < navs.length; j++) {
      var note = navs[j].nextElementSibling;
      if (!note || !note.classList.contains('cx-pick-note')) note = null;
      if (!next) { if (note) note.remove(); continue; }
      if (!note) {
        note = document.createElement('p');
        note.className = 'cx-pick-note';
        navs[j].insertAdjacentElement('afterend', note);
      }
      var text = 'Next: ' + pickText(next);
      if (note.textContent !== text) note.textContent = text;
    }
  }

  // --- Bottom sheets and the comments drawer: swipe down to close (mobile optimizations) -------
  // The pull is followed on the sheets themselves: a touchmove listener that may stop a scroll makes
  // every scroll under it wait for this script, so there is none on the page, only on the sheets.
  // While pulled, a sheet is its own layer (will-change) and moves at most once a frame, so it
  // isn't repainted (the comments drawer has a thousand elements and a wide shadow).
  var drag = null, dragFrame = 0;
  var SHEETS = '.minidlg__panel, .rpage-cmpanel';
  function sheetFor(t) {
    if (!prefs.mobile || !t || !t.closest) return null;
    return t.closest('.minidlg__panel') || t.closest('.rpage-cmpanel.is-open');
  }
  function armSheets() {
    var list = document.querySelectorAll(SHEETS);
    for (var i = 0; i < list.length; i++) {
      if (list[i].__cxArmed) continue;
      list[i].__cxArmed = true;
      list[i].addEventListener('touchmove', sheetMove, { passive: false });
    }
  }
  function scrollerIn(el, sheet) {
    for (var n = el; n && n !== sheet.parentElement; n = n.parentElement) {
      if (n.scrollHeight > n.clientHeight + 1) {
        var oy = window.getComputedStyle(n).overflowY;
        if (oy === 'auto' || oy === 'scroll') return n;
      }
    }
    return null;
  }
  document.addEventListener('touchstart', function (e) {
    var sheet = e.touches.length === 1 ? sheetFor(e.target) : null;
    if (sheet && !sheet.__cxArmed) armSheets(); // normally armed as it opens; else from the next touch
    drag = sheet ? { sheet: sheet, x0: e.touches[0].clientX, y0: e.touches[0].clientY, t0: Date.now(), dy: 0,
      active: false, done: false, scroller: scrollerIn(e.target, sheet) } : null;
  }, { passive: true });
  function placeSheet() {
    dragFrame = 0;
    if (drag && drag.active) drag.sheet.style.transform = 'translateY(' + drag.dy + 'px)';
  }
  function sheetMove(e) {
    if (!drag || drag.done) return;
    var t = e.touches[0];
    var dy = t.clientY - drag.y0, dx = t.clientX - drag.x0;
    if (!drag.active) {
      if (Math.abs(dy) < 8 && Math.abs(dx) < 8) return;
      // Only a downward, mostly vertical pull with nothing scrolled above it drags the sheet.
      if (dy < 0 || Math.abs(dx) > Math.abs(dy) || (drag.scroller && drag.scroller.scrollTop > 0)) { drag.done = true; return; }
      drag.active = true;
      drag.y0 = t.clientY;
      drag.t0 = Date.now();
      drag.sheet.style.transition = 'none';
      drag.sheet.style.willChange = 'transform';
      dy = 0;
    }
    drag.dy = Math.max(0, dy);
    if (!dragFrame) dragFrame = requestAnimationFrame(placeSheet);
    e.preventDefault();
  }
  function sheetRelease() {
    var d = drag;
    drag = null;
    if (dragFrame) { cancelAnimationFrame(dragFrame); dragFrame = 0; }
    if (!d || !d.active) return;
    var h = d.sheet.getBoundingClientRect().height || 1;
    var speed = d.dy / Math.max(1, Date.now() - d.t0);
    d.sheet.style.transition = 'transform .18s cubic-bezier(.2,.8,.2,1)';
    if (d.dy > h * 0.25 || speed > 0.7) {
      d.sheet.style.transform = 'translateY(100%)';
      setTimeout(function () {
        window.__comixium.closeDialog();
        setTimeout(function () { d.sheet.style.transform = ''; d.sheet.style.transition = ''; d.sheet.style.willChange = ''; }, 300);
      }, 170);
    } else {
      d.sheet.style.transform = '';
      setTimeout(function () { d.sheet.style.transition = ''; d.sheet.style.willChange = ''; }, 200);
    }
  }
  document.addEventListener('touchend', sheetRelease, { passive: true });
  document.addEventListener('touchcancel', sheetRelease, { passive: true });

  // --- Reading position guard (long strip) -----------------------------------------------------
  // Keeps the page you're reading in place if the reader moves without you touching it (content
  // loading or changing size, something taking focus). It stays out of the way while you scroll or
  // fling, right after a chapter opens (so the site can restore your place), and during auto-scroll.
  var lastInput = 0, chapterOpenedAt = 0, guardAnchor = null, guardUrl = '';
  ['touchstart', 'touchmove', 'touchend', 'pointerdown', 'wheel', 'keydown'].forEach(function (type) {
    window.addEventListener(type, function () { lastInput = Date.now(); }, { capture: true, passive: true });
  });
  function guardActive() {
    var r = document.querySelector('.rpage.rpage--long-strip');
    if (!r) return false;
    if (location.pathname !== guardUrl) { guardUrl = location.pathname; chapterOpenedAt = Date.now(); guardAnchor = null; }
    if (Date.now() - chapterOpenedAt < 4000 || Date.now() - lastInput < 2500) return false;
    return !document.querySelector('.rpage-floatctl button[aria-pressed="true"]'); // auto-scroll playing
  }
  function pageAtCenter() {
    var el = document.elementFromPoint(window.innerWidth / 2, window.innerHeight / 2);
    return el && el.closest ? el.closest('.rpage-page') : null;
  }
  function saveAnchor() {
    var pg = pageAtCenter();
    guardAnchor = pg ? { el: pg, top: pg.getBoundingClientRect().top } : null;
  }
  function keepPosition() {
    if (!guardActive()) { saveAnchor(); return; }
    if (!guardAnchor || !guardAnchor.el.isConnected) { saveAnchor(); return; }
    var moved = guardAnchor.el.getBoundingClientRect().top - guardAnchor.top;
    if (Math.abs(moved) > 2) window.scrollBy(0, moved);
  }
  var guardFrame = 0;
  window.addEventListener('scroll', function () {
    if (guardFrame) return;
    guardFrame = requestAnimationFrame(function () { guardFrame = 0; keepPosition(); });
  }, { passive: true });
  if (window.ResizeObserver) {
    var sizeWatch = new ResizeObserver(function () { keepPosition(); });
    setInterval(function () {
      var main = document.querySelector('.rpage-main');
      if (main && !main.__cxWatched) { main.__cxWatched = true; sizeWatch.observe(main); }
    }, 1000);
  }

  // Pinch zoom: the site locks zoom with its viewport tag; relax it on chapter pages only.
  var originalViewport = null;
  var ZOOMABLE = 'width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=5, user-scalable=yes, viewport-fit=cover';
  function applyZoom() {
    var m = document.querySelector('meta[name="viewport"]');
    if (!m) return;
    if (originalViewport === null) originalViewport = m.getAttribute('content') || '';
    var want = isReader() && prefs.pinchZoom ? ZOOMABLE : originalViewport;
    if (m.getAttribute('content') !== want) m.setAttribute('content', want);
  }

  // --- Mobile optimizations (see the html[data-cx-mobile] rules in comixium.css) ---------------
  // Hover styles stick after a tap on touch screens: move the site's :hover rules under
  // @media (hover: hover) so they only apply with a real pointer. Runs once per stylesheet; turning
  // the option off reloads the page, which restores the originals.
  function fixHover() {
    if (!prefs.mobile) return;
    for (var i = 0; i < document.styleSheets.length; i++) {
      var sheet = document.styleSheets[i];
      if (sheet.__cxHover) continue;
      var rules;
      try { rules = sheet.cssRules; } catch (e) { continue; } // cross-origin (fonts)
      if (!rules) continue;
      sheet.__cxHover = true;
      moveHoverRules(sheet, rules);
    }
  }
  function moveHoverRules(parent, rules) {
    for (var j = rules.length - 1; j >= 0; j--) {
      var r = rules[j];
      if (r.type === 1 && r.selectorText && r.selectorText.indexOf(':hover') >= 0) {
        var text = r.cssText;
        try {
          parent.deleteRule(j);
          parent.insertRule('@media (hover: hover) { ' + text + ' }', j);
        } catch (e) { /* leave it */ }
      } else if (r.type === 4 && r.cssRules && !/hover/.test(r.conditionText || '')) {
        moveHoverRules(r, r.cssRules);
      }
    }
  }

  // Sideways-scrolling chip rows: mark which edge has more, for the fade in comixium.css.
  function markScrollers() {
    if (!prefs.mobile) return;
    var els = document.querySelectorAll('.useg--scroll, .utabs');
    for (var i = 0; i < els.length; i++) {
      var el = els[i];
      if (!el.__cxScroll) {
        el.__cxScroll = true;
        el.addEventListener('scroll', function () { markScroller(this); }, { passive: true });
      }
      markScroller(el);
    }
  }
  function markScroller(el) {
    var more = el.scrollWidth - el.clientWidth > 2;
    var start = more && el.scrollLeft > 2;
    var end = more && el.scrollLeft < el.scrollWidth - el.clientWidth - 2;
    setAttr(el, 'data-cx-more', start && end ? 'both' : start ? 'start' : end ? 'end' : null);
  }

  // --- Series page header: badges and stats beside the cover, unless under it is shorter ------
  // Beside the cover they may run a little past its bottom, which still looks right; moving them
  // under it only pays off for very long titles (8+ lines), where it makes the header shorter.
  function fitSeriesHeader() {
    var hero = document.querySelector('.mpage__hero-inner');
    if (!hero) return;
    reviewsChip(hero);
    if (!prefs.mobile) { hero.classList.remove('cx-head-stacked'); return; }
    var parts = ['.mpage__poster', '.mpage__title-row', '.mpage__badges', '.mpage__byline'].map(function (sel) { return hero.querySelector(sel); });
    if (!parts[0] || !parts[1]) return;
    function height() {
      var top = hero.getBoundingClientRect().top, bottom = top;
      for (var i = 0; i < parts.length; i++) if (parts[i]) bottom = Math.max(bottom, parts[i].getBoundingClientRect().bottom);
      return bottom - top;
    }
    hero.classList.remove('cx-head-stacked');
    var beside = height();
    hero.classList.add('cx-head-stacked');
    var under = height();
    if (under >= beside - 4) hero.classList.remove('cx-head-stacked');
  }
  // The reviews chip ("89% recommend · Very Positive (42)") sits in the stats beside the cover,
  // where it wraps. On phones a copy takes a row of its own under the cover and title (one line
  // when it fits) and passes taps to the site's chip, hidden there (comixium.css). A copy, not the
  // chip itself: the site removes its chip from where it put it, and a moved one would break that.
  function reviewsChip(hero) {
    var copy = hero.querySelector('.cx-reviews-chip');
    var orig = prefs.mobile ? hero.querySelector('.mpage__byline .mpage__reviews-chip') : null;
    var byline = orig && orig.closest('.mpage__byline');
    hero.classList.toggle('cx-has-chip', !!byline);
    if (!byline) { if (copy) copy.remove(); return; }
    if (!copy) {
      copy = document.createElement('button');
      copy.type = 'button';
      copy.addEventListener('click', function () {
        var o = document.querySelector('.mpage__byline .mpage__reviews-chip');
        if (o) o.click();
      });
    }
    if (copy.previousElementSibling !== byline) byline.insertAdjacentElement('afterend', copy);
    var cls = orig.className + ' cx-reviews-chip';
    if (copy.className !== cls) copy.className = cls;
    if (copy.innerHTML !== orig.innerHTML) copy.innerHTML = orig.innerHTML;
    setAttr(copy, 'aria-label', orig.getAttribute('aria-label'));
    setAttr(copy, 'title', orig.getAttribute('title'));
  }
  window.addEventListener('resize', function () { fitSeriesHeader(); });
  // Text changes size when the site's font arrives, with nothing else changing on the page.
  if (document.fonts && document.fonts.addEventListener) document.fonts.addEventListener('loadingdone', function () { fitSeriesHeader(); });

  // --- Home page: dismissible announcement and share bar -------------------------------------
  var DISMISSED_KEY = 'comixium.dismissed';
  function loadDismissed() {
    try { return JSON.parse(localStorage.getItem(DISMISSED_KEY) || '[]'); } catch (e) { return []; }
  }
  function saveDismissed(list) {
    try { localStorage.setItem(DISMISSED_KEY, JSON.stringify(list.slice(-50))); } catch (e) { /* private mode */ }
  }
  function textKey(t) {
    var h = 5381;
    for (var i = 0; i < t.length; i++) h = ((h << 5) + h + t.charCodeAt(i)) | 0;
    return 'a' + (h >>> 0).toString(36);
  }
  function addClose(el, label, onClose) {
    el.classList.add('cx-dismissible');
    if (el.querySelector(':scope > .cx-close')) return;
    var b = document.createElement('button');
    b.type = 'button';
    b.className = 'cx-close';
    b.setAttribute('aria-label', label);
    b.textContent = '\u00d7';
    b.addEventListener('click', function (e) { e.preventDefault(); e.stopPropagation(); onClose(); });
    el.appendChild(b);
  }
  // Announcements stay hidden (stylesheet) until checked here, and are checked as soon as they're
  // added (see the observer below), so a dismissed one never shows, not even for a moment when the
  // site redraws the page on Back. The share bar is hidden from the first frame when turned off.
  function checkAnnouncement(a, dismissed) {
    // textContent, not innerText: innerText changes once the element is hidden.
    var key = textKey((a.textContent || '').replace(/\u00d7/g, '').replace(/\s+/g, ' ').trim());
    a.classList.toggle('cx-hidden', !prefs.announce || dismissed.indexOf(key) >= 0);
    a.classList.add('cx-checked');
    addClose(a, 'Dismiss announcement', function () {
      var list = loadDismissed();
      list.push(key);
      saveDismissed(list);
      a.classList.add('cx-hidden');
    });
  }
  function checkShareBar(s) {
    s.classList.toggle('cx-hidden', !prefs.share);
    addClose(s, 'Hide share bar', function () {
      prefs.share = false;
      try { localStorage.setItem(PREFS_KEY, JSON.stringify(prefs)); } catch (e) { /* private mode */ }
      applyControls();
      homeBlocks();
      post({ t: 'pref', key: 'share', value: false });
    });
  }
  var HOME_SHARE = '.main-col > .share-block.social-share';
  function homeBlocks(root) {
    var scope = root || document;
    var dismissed = null;
    var notes = scope.querySelectorAll ? [].slice.call(scope.querySelectorAll('aside.announce')) : [];
    if (scope.matches && scope.matches('aside.announce')) notes.push(scope);
    for (var i = 0; i < notes.length; i++) checkAnnouncement(notes[i], dismissed || (dismissed = loadDismissed()));
    // The home page's share bar (series pages have their own, left alone).
    var shares = scope.querySelectorAll ? [].slice.call(scope.querySelectorAll(HOME_SHARE)) : [];
    if (scope.matches && scope.matches(HOME_SHARE)) shares.push(scope);
    for (var j = 0; j < shares.length; j++) checkShareBar(shares[j]);
  }

  // --- Spice mode, private: the app keeps reading and saved titles itself ----------------------
  // Signed out of comix, so its account controls go (Follow, collections, rating, bookmarks,
  // posting and voting on comments: read-only). The app's Save takes Follow's place, a Continue
  // button picks up where the last chapter was left, chapters read are marked, and the reader
  // reports the page reached (the app keeps it on the phone only).
  var spiceState = null; // { series, saved, read: [chapter ids], last: { path, label, page, pages } }
  var BOOKMARK_SVG = '<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true"><path d="M6 3.5h12v17l-6-4-6 4z" ' +
    'fill="FILL" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/></svg>';
  function spiceOn() { return !!(SPICE && SPICE.private); }
  // --- Series covers: tapped, they open full size in the app's viewer (zoom, save, share) -------
  // The poster on a series page, and each cover in its "View all covers" (in place of the site's
  // lightbox, which can't zoom). The full size is the cover's URL without its "@280" size.
  function fullCover(img) {
    var best = '', bw = -1;
    (img.getAttribute('srcset') || '').split(',').forEach(function (c) {
      var p = c.trim().split(/\s+/), w = parseInt(p[1], 10) || 0;
      if (p[0] && w > bw) { best = p[0]; bw = w; }
    });
    var u = (best || img.getAttribute('src') || '').replace(/@\d+(\.[a-z0-9]+)(\?|$)/i, '$1$2');
    try { return u ? new URL(u, location.href).href : ''; } catch (e) { return ''; }
  }
  document.addEventListener('click', function (e) {
    var t = e.target;
    if (!native || !t || !t.closest) return;
    var zoom = t.closest('.mcview__zoom');
    var box = zoom ? zoom.closest('.mcview__poster') : t.closest('.mpage__poster .poster');
    var img = box && box.querySelector('img');
    var src = img ? fullCover(img) : '';
    if (!/^https:\/\//.test(src)) return;
    e.preventDefault();
    e.stopPropagation();
    var series = seriesInfoHere().title || (img.getAttribute('alt') || '');
    var label = zoom ? (zoom.getAttribute('aria-label') || '').replace(/^View\s+/, '') : '';
    post({ t: 'image', src: src, title: series, caption: label });
  }, true);

  function seriesInfoHere() {
    try {
      var data = JSON.parse(document.getElementById('initial-data').textContent);
      var q = data && data.queries;
      for (var key in q) {
        if (q[key] && q[key].title && q[key].poster) {
          var p = q[key].poster;
          return { title: q[key].title, cover: new URL(p.large || p.medium || p.small || '', location.href).href };
        }
      }
    } catch (e) { /* not there */ }
    var t = (document.title || '').split(' · ');
    return { title: t.length > 1 ? t[0] : '', cover: '' };
  }
  function spiceHere() {
    var id = seriesId();
    return spiceState && id && spiceState.series === id ? spiceState : null;
  }
  function spiceSaveButton() {
    var aux = document.querySelector('.mpage__cta-aux');
    if (!aux) return;
    var b = aux.querySelector(':scope > .cx-spice-save');
    if (!b) {
      b = document.createElement('button');
      b.type = 'button';
      b.className = 'btn btn--soft cx-spice-save';
      b.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        var st = spiceHere(), saved = !(st && st.saved), info = seriesInfoHere();
        if (st) st.saved = saved;
        post({ t: 'spiceSave', path: location.pathname, title: info.title, cover: info.cover, saved: saved });
        spicePage();
      });
      aux.insertBefore(b, aux.firstChild);
    }
    var on = !!(spiceHere() && spiceHere().saved);
    var html = BOOKMARK_SVG.replace('FILL', on ? 'currentColor' : 'none') + '<span>' + (on ? 'Saved' : 'Save') + '</span>';
    if (b.getAttribute('data-on') !== String(on)) { b.innerHTML = html; b.setAttribute('data-on', String(on)); }
    b.classList.toggle('is-on', on);
    setAttr(b, 'aria-pressed', on ? 'true' : 'false');
  }
  function spiceContinue() {
    var cta = document.querySelector('.mpage__cta');
    if (!cta) return;
    var st = spiceHere(), last = st && st.last;
    var a = cta.querySelector(':scope > .cx-spice-continue');
    cta.classList.toggle('cx-has-continue', !!last);
    if (!last) { if (a) a.remove(); return; }
    if (!a) {
      a = document.createElement('a');
      a.className = 'btn btn--primary cx-spice-continue';
      cta.insertBefore(a, cta.firstChild);
    }
    setAttr(a, 'href', last.path);
    var text = 'Continue ' + last.label + (last.page > 1 ? ' · p. ' + last.page : '');
    if (a.textContent !== text) a.textContent = text;
  }
  function spiceReadMarks() {
    var st = spiceHere();
    var read = st && st.read ? st.read : [];
    var rows = document.querySelectorAll('.mchap-item');
    for (var i = 0; i < rows.length; i++) {
      var link = rows[i].querySelector('a.mchap-row__primary[href*="-chapter-"]');
      var id = link ? chapterIdOf(link.getAttribute('href')) : '';
      rows[i].classList.toggle('cx-spice-read', !!id && read.indexOf(id) >= 0);
    }
  }
  function spiceCommentsNote() {
    var eds = document.querySelectorAll('.cm-editor');
    for (var i = 0; i < eds.length; i++) {
      var prev = eds[i].previousElementSibling;
      if (prev && prev.classList.contains('cx-spice-note')) continue;
      var n = document.createElement('p');
      n.className = 'cx-spice-note';
      n.textContent = 'Private reading: comments are read-only.';
      eds[i].parentNode.insertBefore(n, eds[i]);
    }
  }
  // The page reached in a chapter: the reader's progress bar knows it (one segment per page).
  var spiceSent = '', spiceSentAt = 0, spiceTimer = 0;
  function readerPlace() {
    var segs = document.querySelectorAll('.rpage-progress__seg');
    var total = segs.length, at = -1, i;
    for (i = 0; i < segs.length; i++) if (segs[i].classList.contains('is-active')) at = i;
    if (total === 0 || at < 0) {
      var pages = document.querySelectorAll('.rpage-page');
      var pg = pageAtCenter();
      total = Math.max(total, pages.length);
      at = pg ? [].indexOf.call(pages, pg) : -1;
    }
    return total > 0 && at >= 0 ? { page: at + 1, pages: total } : null;
  }
  function spiceRecord(now) {
    if (!spiceOn() || !isReader() || !readerPath()) return;
    var place = readerPlace();
    if (!place) return;
    var key = readerPath() + '|' + place.page;
    if (key === spiceSent) return;
    var wait = 2000 - (Date.now() - spiceSentAt);
    if (!now && wait > 0) {
      if (!spiceTimer) spiceTimer = setTimeout(function () { spiceTimer = 0; spiceRecord(true); }, wait);
      return;
    }
    spiceSent = key;
    spiceSentAt = Date.now();
    var info = seriesInfoHere(), t = (document.title || '').split(' · ');
    post({
      t: 'spiceRead', path: readerPath(), title: info.title, cover: info.cover,
      label: t.length > 1 ? t[t.length - 1] : '', page: place.page, pages: place.pages
    });
  }
  window.addEventListener('pagehide', function () { spiceRecord(true); });
  document.addEventListener('visibilitychange', function () { if (document.hidden) spiceRecord(true); });
  window.addEventListener('scroll', function () { if (spiceOn()) spiceRecord(false); }, { passive: true });
  function spicePage() {
    if (!spiceOn()) return;
    spiceSaveButton();
    spiceContinue();
    spiceReadMarks();
    spiceCommentsNote();
    spiceRecord(false);
  }

  // --- Downloads: a button on each chapter row of a series page, and one in the reader ----------
  // The app owns the downloads; it sends each chapter's state with setDownloads (id -> state).
  var dlStates = {};
  var DL_SVG = '<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path d="M12 4v11m0 0-4.5-4.5M12 15l4.5-4.5M5 19.5h14" ' +
    'fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>';
  var DL_DONE_SVG = '<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path d="m6 12.5 4 4 8-9M5 19.5h14" ' +
    'fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>';
  var DL_LABELS = {
    done: 'Downloaded', queued: 'Download waiting', preparing: 'Preparing download', active: 'Downloading',
    failed: 'Download failed, tap for options'
  };
  function chapterIdOf(href) {
    var m = /\/(\d+)-chapter-[^/?#]+\/?$/.exec(String(href || '').split(/[?#]/)[0]);
    return m ? m[1] : '';
  }
  function paintDownload(btn, id) {
    var st = dlStates[id] || '';
    var kind = st.indexOf('active:') === 0 ? 'active' : st;
    setAttr(btn, 'data-state', kind || null);
    btn.style.setProperty('--cx-p', kind === 'active' ? st.slice(7) : '0');
    btn.setAttribute('aria-label', DL_LABELS[kind] || 'Download chapter');
    var icon = kind === 'done' ? 'done' : 'dl';
    if (btn.getAttribute('data-icon') !== icon) {
      btn.setAttribute('data-icon', icon);
      btn.innerHTML = icon === 'done' ? DL_DONE_SVG : DL_SVG;
    }
  }
  function makeDownloadButton(cls, onTap) {
    var b = document.createElement('button');
    b.type = 'button';
    b.className = cls;
    b.addEventListener('click', function (e) { e.preventDefault(); e.stopPropagation(); onTap(); });
    return b;
  }
  function chapterRows() {
    if (pageKey() !== 'title') return;
    var rows = document.querySelectorAll('.mchap-item');
    for (var i = 0; i < rows.length; i++) {
      var row = rows[i];
      var a = row.querySelector('a.mchap-row__primary[href*="-chapter-"]');
      if (!a) continue;
      var btn = row.querySelector(':scope > .cx-dl');
      if (!btn) {
        btn = makeDownloadButton('cx-dl', (function (row) {
          return function () {
            // Read the row at tap time: the list reuses rows when paging.
            var link = row.querySelector('a.mchap-row__primary[href*="-chapter-"]');
            if (!link) return;
            var ch = row.querySelector('.mchap-row__ch');
            var group = row.querySelector('.mchap-row__group span');
            var title = document.querySelector('.mpage__title');
            var cover = document.querySelector('.mpage__poster img');
            post({
              t: 'download', path: link.getAttribute('href'),
              label: ch ? ch.textContent.trim() : '', group: group ? group.textContent.trim() : '',
              series: title ? title.textContent.trim() : '', cover: cover ? (cover.currentSrc || cover.src || '') : ''
            });
          };
        })(row));
        row.insertBefore(btn, row.querySelector(':scope > .mchap-bookmark'));
      }
      paintDownload(btn, chapterIdOf(a.getAttribute('href')));
    }
  }
  function readerDownload() {
    var col = document.body && document.body.classList.contains('rpage-body') && document.querySelector('.rpage-floatctl__col');
    if (!col) return;
    var btn = col.querySelector('.cx-dl-reader');
    if (!btn) {
      btn = makeDownloadButton('rpage-floatctl__btn cx-dl cx-dl-reader', function () {
        post({ t: 'download', path: location.pathname, label: '', group: '', series: '', cover: '' });
      });
      col.insertBefore(btn, col.querySelector('[aria-label="Settings"]'));
    }
    paintDownload(btn, chapterIdOf(location.pathname));
  }

  // A series page's own Download button: the app asks what to download (all, unread, how many,
  // which groups). The page's group filter knows every group; it's opened out of sight to read them.
  function seriesGroups() {
    return new Promise(function (resolve) {
      var wrap = document.querySelector('.mpage__group');
      var trigger = wrap && wrap.querySelector(':scope > button');
      function read() {
        return [].map.call(wrap.querySelectorAll('.fdrop__item'), function (i) {
          var spans = i.querySelectorAll('span');
          return (spans[spans.length - 1] || i).textContent.trim();
        }).filter(function (t) { return t && !/^all groups$/i.test(t); });
      }
      if (!trigger) return resolve([]);
      if (wrap.classList.contains('is-open')) return resolve(read());
      setAttr(document.documentElement, 'data-cx-peek', '');
      trigger.click();
      var tries = 0;
      (function poll() {
        var got = read();
        if (got.length || ++tries > 40) {
          if (wrap.classList.contains('is-open')) trigger.click();
          setTimeout(function () { setAttr(document.documentElement, 'data-cx-peek', null); }, 80);
          return resolve(got);
        }
        setTimeout(poll, 50);
      })();
    });
  }
  function offerSeriesDownload() {
    var title = document.querySelector('.mpage__title');
    var cover = document.querySelector('.mpage__poster img');
    var read = document.querySelector('.mpage__read');
    var m = read && /(\d+(?:\.\d+)?)/.exec(read.textContent || '');
    seriesGroups().then(function (groups) {
      if (!groups.length) {
        [].forEach.call(document.querySelectorAll('.mchap-row__group span'), function (g) {
          var t = g.textContent.trim();
          if (t && groups.indexOf(t) < 0) groups.push(t);
        });
      }
      post({
        t: 'downloadMany', path: location.pathname,
        series: title ? title.textContent.trim() : '', cover: cover ? (cover.currentSrc || cover.src || '') : '',
        groups: groups, current: m ? m[1] : ''
      });
    });
  }
  function seriesDownload() {
    var cta = document.querySelector('.mpage__cta');
    if (!cta || cta.querySelector('.cx-dl-series')) return;
    var b = makeDownloadButton('mpage__cta-icon cx-dl-series', offerSeriesDownload);
    b.setAttribute('aria-label', 'Download chapters');
    b.title = 'Download';
    b.innerHTML = DL_SVG;
    var more = cta.querySelector('[aria-label="More actions"]');
    if (more && more.parentNode) more.parentNode.insertBefore(b, more); else cta.appendChild(b);
  }

  // Reaching the end of a chapter (the reader's "next chapter" block comes into view) counts as
  // having read it: the app can delete a downloaded chapter afterwards (a setting).
  var endTarget = null, endObserver = null, endSent = '', chapterSince = 0, chapterPath = '';
  function watchReadEnd() {
    if (!isReader()) return;
    if (chapterPath !== location.pathname) { chapterPath = location.pathname; chapterSince = Date.now(); }
    var el = document.querySelector('.rpage-chap-ending');
    if (!el || el === endTarget || !window.IntersectionObserver) return;
    endTarget = el;
    if (endObserver) endObserver.disconnect();
    endObserver = new IntersectionObserver(function (entries) {
      entries.forEach(function (e) {
        // Not while the chapter is still laying out (the block can flash into view at first).
        if (!e.isIntersecting || endSent === location.pathname || Date.now() - chapterSince < 4000) return;
        if (!document.querySelector('.rpage-page')) return;
        endSent = location.pathname;
        post({ t: 'readEnd', path: location.pathname });
      });
    }, { threshold: 0.1 });
    endObserver.observe(el);
  }

  // --- State reporting ----------------------------------------------------------------------
  var VARS = {
    bg: '--bg', bg2: '--bg-2', surface: '--surface', surface2: '--surface-2', surface3: '--surface-3',
    textEmphasis: '--text-emphasis', text: '--text', text2: '--text-2', text3: '--text-3', text4: '--text-4',
    accent: '--accent', accent2: '--accent-2', accentInk: '--accent-ink', danger: '--danger',
    readerBg: '--reader-bg'
  };
  // Reading 15 custom properties forces a style pass, so do it only when <html> changes
  // (theme switches set data-theme / inline variables there), not on every DOM update.
  var themeCache = null;
  function theme() {
    if (themeCache) return themeCache;
    var cs = window.getComputedStyle(document.documentElement);
    var out = {};
    for (var k in VARS) out[k] = cs.getPropertyValue(VARS[k]).trim();
    if (out.bg) themeCache = out;
    return out;
  }
  function auth() {
    if (document.querySelector('.topnav .usermenu')) return 'in';
    if (document.querySelector('.topnav .login-btn')) return 'out';
    return '';
  }
  // Anything Back should close before leaving the page: dialogs, sheets, menus, dropdowns, panels.
  var OVERLAYS = [
    '.auth', '.settings-dialog', '.minidlg', '[role="dialog"][aria-modal="true"]',
    '[role="menu"]', '[role="listbox"]', '.fdrop__pop', '.nav-menu__pop', '.browse-pop',
    '.usermenu__pop', '.notifpop', '.search-pop', '.rpage-cmpanel.is-open'
  ].join(', ');
  function isShown(el) {
    if (!el.isConnected || !el.getClientRects().length) return false;
    var cs = window.getComputedStyle(el);
    return cs.display !== 'none' && cs.visibility !== 'hidden' && cs.opacity !== '0';
  }
  function openOverlay() {
    var els = document.querySelectorAll(OVERLAYS);
    for (var i = els.length - 1; i >= 0; i--) if (isShown(els[i])) return els[i]; // topmost last
    return null;
  }
  function dialogOpen() {
    return !!openOverlay();
  }
  // A view inside the site's settings (Content preferences, Custom theme) has its own back button;
  // its title goes to the app's top bar and Back returns to the main settings view.
  function settingsSubpage() {
    var d = document.querySelector('.settings-dialog');
    if (!d || !d.querySelector('.settings-dialog__back')) return '';
    var h = d.querySelector('.settings-dialog__title');
    return h ? h.textContent.trim() : '';
  }
  function snapshot() {
    var b = document.body;
    return {
      t: 'state',
      url: location.href,
      title: document.title || '',
      reader: !!(b && b.classList.contains('rpage-body')),
      auth: auth(),
      dialog: dialogOpen(),
      sub: settingsSubpage(),
      tone: document.documentElement.getAttribute('data-tone') || '',
      theme: theme(),
      traps: trapsRemoved
    };
  }
  var last = '';
  // --- Tracker ids: the titles a page lists, with their AniList, MyAnimeList, MangaUpdates,
  // MangaDex and MangaBaka links (the page's data, `links`), for backups' tracker files and sync.
  function reportIds() {
    var el = document.getElementById('initial-data');
    if (!el || el.__cxIds === location.pathname) return;
    el.__cxIds = location.pathname;
    var data;
    try { data = JSON.parse(el.textContent || ''); } catch (e) { return; }
    var out = [], seen = {};
    (function walk(o, depth) {
      if (!o || typeof o !== 'object' || depth > 8 || out.length >= 200) return;
      if (Array.isArray(o)) { for (var i = 0; i < o.length; i++) walk(o[i], depth + 1); return; }
      if (typeof o.hid === 'string' && o.links && typeof o.links === 'object' && !Array.isArray(o.links) && !seen[o.hid]) {
        seen[o.hid] = 1;
        var l = {};
        ['al', 'mal', 'mu', 'md', 'mb'].forEach(function (k) { if (typeof o.links[k] === 'string') l[k] = o.links[k].slice(0, 200); });
        out.push({ hid: o.hid, links: l });
      }
      for (var k in o) if (Object.prototype.hasOwnProperty.call(o, k) && k !== 'links') walk(o[k], depth + 1);
    })(data && (data.queries || data), 0);
    if (out.length) post({ t: 'titleIds', items: out });
  }

  function report() {
    if (!document.documentElement) return;
    armSheets();
    reportIds();
    applyZoom();
    applyControls();
    fixHover();
    markScrollers();
    homeBlocks();
    readerSettingsSections();
    fitSeriesHeader();
    chapterRows();
    readerDownload();
    seriesDownload();
    watchReadEnd();
    preferScanlator();
    spicePage();
    var s = snapshot();
    var key = JSON.stringify(s);
    if (key !== last) { last = key; post(s); }
  }
  // Report when the page is idle (not mid-scroll or mid-animation), at most ~4 times a second.
  var timer = 0;
  var idle = window.requestIdleCallback || function (cb) { return setTimeout(cb, 1); };
  function schedule() {
    if (timer) return;
    timer = setTimeout(function () {
      idle(function () { timer = 0; report(); }, { timeout: 500 });
    }, 250);
  }

  // --- Page changes: a skeleton at once instead of the old page --------------------------------
  // The site opens a link by fetching the next page (its data included) and swapping it in, so the
  // old page stayed on screen until then. When a page change starts (the site's progress bar, then
  // the new address), a skeleton shaped like the next page covers the old one, and comes off as soon
  // as the site has put the new page's data in (#initial-data changes) and drawn it. The app does
  // the same when it opens a page itself (showSkeleton before loading). A full page load just
  // replaces the document, skeleton and all.
  var skel = null, skelData = null, skelPath = '', skelTimer = 0;
  function skeletonKind(path) {
    if (/^\/title\/[^/]+\/\d+-chapter-[^/?#]+/.test(path)) return 'chapter';
    if (/^\/title\/[^/?#]+\/?$/.test(path)) return 'series';
    return 'page';
  }
  function bars(widths, cls) {
    var out = '';
    for (var i = 0; i < widths.length; i++) out += '<i class="' + (cls || '') + '" style="width:' + widths[i] + '%"></i>';
    return out;
  }
  function skeletonHtml(kind) {
    var i, out = '';
    if (kind === 'chapter') {
      return '<div class="cx-skel__page"></div><div class="cx-skel__page"></div>';
    }
    if (kind === 'series') {
      out = '<div class="cx-skel__hero"><div class="cx-skel__poster"></div><div class="cx-skel__lines">' +
        bars([92, 70]) + bars([55, 45, 60], 'sm') + '</div></div>' +
        '<div class="cx-skel__cta"><i></i></div><div class="cx-skel__actions"><i></i><i></i><i></i><i></i></div>' +
        '<div class="cx-skel__para">' + bars([100, 96, 88, 60], 'sm') + '</div><div class="cx-skel__rows">';
      for (i = 0; i < 8; i++) out += '<div class="cx-skel__row">' + bars([28]) + bars([52], 'sm') + '</div>';
      return out + '</div>';
    }
    out = '<div class="cx-skel__title">' + bars([45]) + '</div><div class="cx-skel__grid">';
    for (i = 0; i < 6; i++) out += '<div class="cx-skel__card"><div class="cx-skel__cover"></div>' + bars([90, 60], 'sm') + '</div>';
    return out + '</div>';
  }
  function initialDataNode() {
    var d = document.getElementById('initial-data');
    return d ? d.firstChild : null;
  }
  function hideSkeleton() {
    if (skelTimer) { clearTimeout(skelTimer); skelTimer = 0; }
    if (skel && skel.parentNode) skel.parentNode.removeChild(skel);
    skel = null;
  }
  /** [byApp]: the app loads [path] in full, so this document goes; nothing to watch but the clock. */
  function showSkeleton(path, byApp) {
    if (!document.body) return false;
    var kind = skeletonKind(String(path || '').split(/[?#]/)[0]);
    hideSkeleton();
    skel = document.createElement('div');
    skel.id = 'cx-skeleton';
    skel.className = 'cx-skel cx-skel--' + kind;
    skel.setAttribute('aria-hidden', 'true');
    skel.innerHTML = skeletonHtml(kind);
    document.body.appendChild(skel);
    skelData = initialDataNode();
    skelPath = String(path || '');
    // Never stuck: the site gives up on a page after 10 s and loads it in full.
    skelTimer = setTimeout(hideSkeleton, byApp ? 30000 : 12000);
    if (byApp) return true;
    (function watch() {
      if (!skel) return;
      // The site went back to the old address without changing pages.
      if (location.pathname !== skelPath.split(/[?#]/)[0]) { hideSkeleton(); return; }
      if (initialDataNode() !== skelData) {
        // The new page's data is in: let the site draw it, then uncover it.
        requestAnimationFrame(function () { requestAnimationFrame(hideSkeleton); });
        return;
      }
      requestAnimationFrame(watch);
    })();
    return true;
  }
  // A page opened by a tap (pushState; redirects replace) that is one of the app tabs' start pages:
  // the app shows that tab instead (the reader's Home in the History tab goes to the Home tab).
  var TAB_ROOTS = ['/', '/browse', '/user?tab=titles', '/user?tab=history'];
  function tabRootCheck() {
    var path = location.pathname.replace(/\/+$/, '') || '/';
    if (path === '/home') path = '/';
    var here = path + location.search;
    if (TAB_ROOTS.indexOf(here) >= 0) post({ t: 'tabRoot', path: here });
  }
  ['pushState', 'replaceState'].forEach(function (m) {
    var orig = history[m];
    history[m] = function () {
      var r = orig.apply(this, arguments);
      if (m === 'pushState') tabRootCheck();
      chapterStepped();
      seriesLock(); // before the site draws a reader for the new address
      // The router names each page it shows (history.state.id); kept with the cached page.
      var st = arguments[0], hit = pageCache[location.pathname + location.search];
      if (m === 'replaceState' && hit && st && st.id != null) hit.id = st.id;
      // The site's link handling shows its progress bar, then sets the new address.
      if (m === 'pushState' && document.getElementById('turbo-progress-bar') && arguments[2] != null) {
        var to = new URL(String(arguments[2]), location.href);
        if (to.origin === location.origin) { showSkeleton(to.pathname + to.search); skelBorn = performance.now(); }
      }
      schedule();
      return r;
    };
  });
  // Back within the page: the site redraws a page it has cached at once (no skeleton needed); one it
  // hasn't is fetched like a link, and the skeleton just shown for it stays.
  var skelBorn = 0;
  window.addEventListener('popstate', function () {
    seriesLock();
    if (skel && performance.now() - skelBorn > 100) hideSkeleton();
    schedule();
  });
  // A page brought back from the back-forward cache shouldn't come back covered.
  window.addEventListener('pageshow', function (e) { if (e.persisted) hideSkeleton(); });

  // --- Page cache: pages seen in the last few minutes open at once ---------------------------
  // The site's router keeps the pages you've seen, but only for Back; opening the same page again
  // from a link fetches it in full. Each page drawn is kept here (its data, title, body class and
  // the router's id for it) for a few minutes, and a link to one opens it from memory, the way the
  // router redraws a cached page: same data, same event (turbo:initial-updated). Chapters aren't
  // kept (the reader loads its own data and is handled by downloads).
  var PAGE_TTL = 3 * 60 * 1000, PAGE_MAX = 30;
  var pageCache = {};
  function rememberPage() {
    var d = document.getElementById('initial-data');
    if (!d || !d.textContent || skeletonKind(location.pathname) === 'chapter') return;
    var key = location.pathname + location.search, prev = pageCache[key];
    pageCache[key] = {
      title: document.title, data: d.textContent, cls: document.body ? document.body.className : '',
      id: history.state && history.state.id != null ? history.state.id : null,
      // Opened from memory (same data): it keeps its age, so it still expires.
      at: prev && prev.data === d.textContent ? prev.at : Date.now()
    };
    var keys = Object.keys(pageCache), now = Date.now();
    for (var i = 0; i < keys.length; i++) if (now - pageCache[keys[i]].at > PAGE_TTL) delete pageCache[keys[i]];
    keys = Object.keys(pageCache);
    if (keys.length > PAGE_MAX) {
      keys.sort(function (a, b) { return pageCache[a].at - pageCache[b].at; });
      for (var j = 0; j < keys.length - PAGE_MAX; j++) delete pageCache[keys[j]];
    }
  }
  function cachedPage(url) {
    var hit = pageCache[url.pathname + url.search];
    return hit && Date.now() - hit.at <= PAGE_TTL ? hit : null;
  }
  function restorePage(url, hit) {
    hideSkeleton();
    history.pushState(hit.id != null ? { id: hit.id, title: hit.title, url: url.href } : {}, '', url.href);
    document.title = hit.title;
    var d = document.getElementById('initial-data');
    if (d) d.textContent = hit.data;
    if (document.body) document.body.className = hit.cls;
    window.dispatchEvent(new CustomEvent('turbo:initial-updated'));
    window.scrollTo(0, 0);
    schedule();
  }
  window.addEventListener('click', function (e) {
    if (e.defaultPrevented || e.button > 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
    var a = e.target && e.target.closest ? e.target.closest('a[href]') : null;
    if (!a || a.getAttribute('target') === '_blank' || a.hasAttribute('download') || a.classList.contains('no-turbo')) return;
    var url = new URL(a.getAttribute('href'), location.href);
    if (url.origin !== location.origin || url.hash || url.pathname + url.search === location.pathname + location.search) return;
    if (skeletonKind(url.pathname) === 'chapter') return;
    var hit = cachedPage(url);
    if (!hit) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    restorePage(url, hit);
  }, true);

  /**
   * The app is about to go back [delta] entries to [url]. Within this page the site redraws it from
   * its cache; to another page (one loaded in full), this page is covered with its skeleton until
   * that one has loaded. Uses the Navigation API to tell the two apart.
   */
  function prepareBack(delta, url) {
    try {
      var nav = window.navigation;
      if (!nav || !nav.currentEntry) return false;
      var entry = nav.entries()[nav.currentEntry.index + delta];
      if (entry && entry.sameDocument) return false;
      var to = new URL(String(url || (entry && entry.url) || '/'), location.href);
      return showSkeleton(to.pathname + to.search, true);
    } catch (e) { return false; }
  }

  // --- Offline: the site says "Http Error" for every request that gets no answer --------------
  // Signed in, a downloaded chapter read offline asks the account API over and over (state,
  // follows, progress), each failure a toast. While the app (or the browser) says the phone is
  // offline, or comix answered that it's down, its error toasts are hidden (CSS: those marked here,
  // and any .toast--error); the site keeps the reading progress and sends it once online.
  var appOffline = false;
  var NET_ERROR = /^\s*http error\s*$/i;
  function markToast(t) {
    var text = t.querySelector('.toast__text');
    if (text && NET_ERROR.test(text.textContent || '')) t.classList.add('cx-net-error');
  }
  function markToasts(n) {
    if (n.matches('.toast')) markToast(n);
    else if (n.querySelector('.toast')) [].forEach.call(n.querySelectorAll('.toast'), markToast);
  }
  function applyOffline() {
    setAttr(document.documentElement, 'data-cx-offline', appOffline || navigator.onLine === false ? '' : null);
  }
  window.addEventListener('online', applyOffline);
  window.addEventListener('offline', applyOffline);

  // Popunder links and dialogs are added anywhere in the tree; theme/reader flags live on <html>/<body>.
  var attrObserver = new MutationObserver(function (records) {
    for (var i = 0; i < records.length; i++) if (records[i].target === document.documentElement) themeCache = null;
    schedule();
  });
  var watchedRoot = null, watchedBody = null;
  function watchRoots() {
    var root = document.documentElement, body = document.body;
    if (root && root !== watchedRoot) {
      watchedRoot = root;
      applyControls();
      applyOffline();
      attrObserver.observe(root, { attributes: true, attributeFilter: ['data-theme', 'data-tone', 'style'] });
      addStyle();
    }
    if (body && body !== watchedBody) {
      watchedBody = body;
      attrObserver.observe(body, { attributes: true, attributeFilter: ['class'] });
    }
  }
  new MutationObserver(function (records) {
    var urgent = false, pageChanged = false;
    for (var i = 0; i < records.length; i++) {
      var added = records[i].addedNodes;
      for (var j = 0; j < added.length; j++) {
        var n = added[j];
        if (n.nodeType !== 1) continue;
        if (n.tagName === 'A' && isTrap(n)) zap(n);
        else if (n.tagName === 'HTML' || n.tagName === 'HEAD' || n.tagName === 'BODY') watchRoots();
        else if (n.matches(OVERLAYS) || n.querySelector(OVERLAYS)) urgent = true;
        else markToasts(n);
        if (n.matches('aside.announce, .share-block.social-share') || n.querySelector('aside.announce, .share-block.social-share')) homeBlocks(n.parentElement || n);
      }
      if (records[i].target && records[i].target.id === 'initial-data') pageChanged = true;
      var removed = records[i].removedNodes;
      for (var k = 0; k < removed.length && !urgent; k++) {
        var m = removed[k];
        if (m.nodeType === 1 && (m.matches(OVERLAYS) || m.querySelector(OVERLAYS))) urgent = true;
      }
    }
    // Popups opening or closing are reported right away, so Back knows about them immediately.
    if (pageChanged) rememberPage();
    if (urgent) { armSheets(); readerSettingsSections(); chapterListPrefer(); setTimeout(report, 0); }
    schedule();
  }).observe(document, { childList: true, subtree: true });
  watchRoots();

  function onReady() {
    watchRoots();
    addStyle();
    var traps = document.querySelectorAll('body > a');
    for (var i = 0; i < traps.length; i++) if (isTrap(traps[i])) zap(traps[i]);
    rememberPage();
    report();
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', onReady);
  else onReady();
  window.addEventListener('load', schedule);

  // --- Helpers the app calls via evaluateJavascript -----------------------------------------
  function click(sel) {
    var el = document.querySelector(sel);
    if (el) { el.click(); return true; }
    return false;
  }
  window.__comixium = {
    v: 1,
    report: function () { last = ''; report(); },
    openSettings: function () { return click('.topnav .settings button'); },
    openLogin: function () { return click('.topnav .login-btn'); },
    openRegister: function () {
      if (!click('.topnav .login-btn')) return false;
      setTimeout(function () {
        var links = document.querySelectorAll('.auth__foot .modal__link, .auth .modal__link, .auth__foot .auth__link, .auth .auth__link');
        for (var i = 0; i < links.length; i++) {
          if (/create an account/i.test(links[i].textContent)) { links[i].click(); break; }
        }
      }, 200);
      return true;
    },
    openUserMenu: function () { return click('.topnav .usermenu button, .topnav .usermenu__btn'); },
    signOut: function () {
      if (!click('.topnav .usermenu__item--signout')) {
        click('.topnav .usermenu button, .topnav .usermenu__btn');
        setTimeout(function () { click('.usermenu__item--signout'); }, 250);
      }
      return true;
    },
    // Closes the topmost popup: its own close button, else Escape, else a press outside it.
    closeDialog: function () {
      var o = openOverlay();
      if (!o) return false;
      var sub = o.querySelector('.settings-dialog__back');
      if (sub) { sub.click(); return true; }
      var btn = o.querySelector('.modal__close, .auth__close, .settings-dialog__close, .rpage-modal__close, [aria-label^="Close"], [aria-label^="close"]');
      if (btn) { btn.click(); return true; }
      if (o.matches('.rpage-cmpanel')) {
        var toggle = document.querySelector('.rpage-floatctl button[aria-label="Toggle comments"]');
        if (toggle) { toggle.click(); return true; }
      }
      if (o.matches('.minidlg')) { o.click(); return true; } // its backdrop closes it
      var esc = { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true, cancelable: true };
      (document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keydown', esc));
      setTimeout(function () {
        if (openOverlay() !== o) return;
        // Popovers that close on a press outside them.
        document.body.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
        document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
        document.body.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      }, 60);
      return true;
    },
    readerStep: readerStep,
    /** The app is about to load [path] in this tab: cover the current page with its skeleton. */
    showSkeleton: function (path) { return showSkeleton(path, true); },
    prepareBack: function (delta, url) { return prepareBack(delta, url); },
    setPrefs: function (p) {
      setPrefsFrom(p);
      try { localStorage.setItem(PREFS_KEY, JSON.stringify(prefs)); } catch (e) { /* private mode */ }
      applyZoom();
      applyControls();
      fixHover();
      markScrollers();
      homeBlocks();
      readerSettingsSections();
      fitSeriesHeader();
      return true;
    },
    setOffline: function (on) {
      appOffline = !!on;
      applyOffline();
      return true;
    },
    setSpice: function (st) {
      spiceState = st || null;
      spicePage();
      return true;
    },
    setChapterChoice: function (c) {
      if (!c || c.path !== readerPath()) return false;
      choice = c;
      preferScanlator();
      readerSettingsSections();
      return true;
    },
    setDownloads: function (map) {
      dlStates = map || {};
      chapterRows();
      readerDownload();
      return true;
    },
    scrollByPage: function (dir) {
      window.scrollBy({ top: dir * window.innerHeight * 0.85, behavior: 'smooth' });
      return true;
    },
    scrollY: function () { return window.scrollY || document.documentElement.scrollTop || 0; }
  };
})();
