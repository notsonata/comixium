/*
 * Comixium follow list export. Injected only into the hidden page a backup loads: comix's account
 * page, Import / Export / Sync (/user?tab=backup). comix's Export there builds the follow list as a
 * file in the page (CSV, plain links, or MyAnimeList XML) and "downloads" it; this presses Export
 * for each format, keeps the file instead of downloading it, and sends all three to the app, with
 * the account's whole reading history and library. It only reads: nothing on the account changes.
 */
(function () {
  'use strict';
  if (window.__cxExport) return;
  window.__cxExport = true;
  var native = window.ComixiumExport;
  var sent = false;
  function post(o) {
    if (sent) return;
    sent = true;
    try { if (native) native.postMessage(JSON.stringify(o)); } catch (e) { /* bridge gone */ }
  }
  function sleep(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }
  async function until(fn, ms) {
    for (var t = 0; t <= ms; t += 200) {
      var v = fn();
      if (v) return v;
      await sleep(200);
    }
    return null;
  }
  function text(el) { return el ? el.textContent.replace(/\s+/g, ' ').trim() : ''; }

  // The page builds each file as a Blob behind an object URL, then clicks a download link to it.
  var made = [];
  var create = URL.createObjectURL;
  URL.createObjectURL = function (obj) {
    var u = create.apply(URL, arguments);
    try { if (obj instanceof Blob && !/^image\//.test(obj.type)) made.push(obj); } catch (e) { /* ignore */ }
    return u;
  };
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest && e.target.closest('a[download]');
    if (a) e.preventDefault();
  }, true);

  function tab(name) {
    return [].find.call(document.querySelectorAll('.utab'), function (b) { return text(b).toLowerCase() === name; });
  }
  function exportButton() {
    return [].find.call(document.querySelectorAll('.upanel button'), function (b) { return /download export|preparing/i.test(text(b)); });
  }
  function failedToast() {
    return [].some.call(document.querySelectorAll('.toast--error .toast__text, .toast__text'), function (t) { return /export failed/i.test(text(t)); });
  }
  function account() {
    try {
      var u = JSON.parse(localStorage.getItem('auth') || '{}').state.user;
      return (u && (u.displayName || u.display_name || u.username)) || '';
    } catch (e) { return ''; }
  }

  var FORMATS = ['csv', 'txt', 'mal'];

  // Everything else the account keeps that its export leaves out: what was read (History) and the
  // library as the site lists it (folders, progress). The account's own pages ask these addresses
  // without anything added, so the same requests from here get the same answers. Each list is
  // read page by page (page, limit, as the site's lists go) until a page comes back empty or the
  // same as the last one.
  var PAGE = 100, MAX_PAGES = 200;
  async function allPages(path) {
    var out = [], last = '';
    for (var page = 1; page <= MAX_PAGES; page++) {
      var r;
      try {
        r = await fetch(path + (path.indexOf('?') < 0 ? '?' : '&') + 'limit=' + PAGE + '&page=' + page,
          { credentials: 'same-origin', headers: { Accept: 'application/json' } });
      } catch (e) { return { items: out, error: 'network' }; }
      if (!r.ok) return { items: out, error: String(r.status) };
      var j = null;
      try { j = await r.json(); } catch (e) { return { items: out, error: 'not json' }; }
      var res = j && j.result;
      var items = res && (Array.isArray(res) ? res : res.items || res.data) || [];
      if (!items.length) break;
      var first = JSON.stringify(items[0]);
      if (first === last) break; // the same page again: the list doesn't page this way
      last = first;
      for (var i = 0; i < items.length; i++) out.push(items[i]);
      var pg = res.pagination || res.meta || null;
      var lastPage = pg && (pg.last_page || pg.lastPage || pg.total_pages || pg.totalPages);
      if (lastPage && page >= lastPage) break;
      if (pg && (pg.has_more === false || pg.hasMore === false || pg.next === null)) break;
    }
    return { items: out };
  }

  async function run() {
    // The account page, or the site sending a signed-out visitor elsewhere.
    var start = await until(function () {
      if (!/^\/user\/?$/.test(location.pathname)) return 'out';
      return tab('export');
    }, 30000);
    if (!start) return post({ type: 'failed', why: 'The export page didn\'t open' });
    if (start === 'out') return post({ type: 'signedOut' });
    start.click();
    var files = {};
    for (var i = 0; i < FORMATS.length; i++) {
      var f = FORMATS[i];
      var radio = await until(function () { return document.querySelector('input[name="export-format"][value="' + f + '"]'); }, 10000);
      if (!radio) return post({ type: 'failed', why: 'No ' + f + ' format' });
      radio.click();
      var btn = await until(function () { var b = exportButton(); return b && !b.disabled && radio.checked ? b : null; }, 10000);
      if (!btn) return post({ type: 'failed', why: 'No export button' });
      var before = made.length;
      btn.click();
      var blob = await until(function () { return made.length > before ? made[made.length - 1] : (failedToast() ? 'failed' : null); }, 120000);
      if (!blob || blob === 'failed') return post({ type: 'failed', why: blob ? 'comix couldn\'t export the list' : 'The export took too long' });
      files[f] = await blob.text();
      await until(function () { var b = exportButton(); return b && !b.disabled; }, 10000);
    }
    var history = await allPages('/api/v1/user/history');
    var library = await allPages('/api/v1/user/following-titles');
    post({ type: 'files', files: files, account: account(), history: history, library: library });
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', function () { run(); });
  else run();
})();
