/*
 * Comixium new-chapter check. Injected only into the hidden page the background check loads (a light
 * page of the site, with the user's login). The site already tells signed-in users about new chapters
 * of the series they follow: its header bell, "Comics" tab. This reads that tab's unread items (the
 * site lists up to five) and sends them to the app, which shows the new ones as notifications.
 * It only opens the bell: nothing is marked as read.
 */
(function () {
  'use strict';
  if (window.__cxAlerts) return;
  window.__cxAlerts = true;
  var native = window.ComixiumAlerts;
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

  function item(li) {
    var body = li.querySelector('.notifpop__text');
    var strong = body && body.querySelector('strong, b');
    var link = li.querySelector('a.notifpop__poster[href]') || (body && body.querySelector('a[href]'));
    var img = li.querySelector('.notifpop__poster img');
    var href = link ? link.getAttribute('href') : '';
    return {
      title: text(strong),
      text: text(body),
      time: text(li.querySelector('.notifpop__time')),
      url: href && href !== '#' ? new URL(href, location.href).href : '',
      poster: img && img.getAttribute('src') ? new URL(img.getAttribute('src'), location.href).href : ''
    };
  }

  async function run() {
    // Signed in: the header has the account menu; signed out: the Log in button.
    var who = await until(function () {
      if (document.querySelector('.topnav .usermenu')) return 'in';
      if (document.querySelector('.topnav .login-btn')) return 'out';
      if (document.querySelector('.wafcap__frame, iframe[src*="challenge"]')) return 'check';
      return '';
    }, 25000);
    if (who !== 'in') { post({ type: 'done', auth: who || 'unknown', items: [] }); return; }
    var bell = await until(function () { return document.querySelector('.topnav .notifbell button, .notifbell button'); }, 8000);
    if (!bell) { post({ type: 'done', auth: 'in', items: [], why: 'nobell' }); return; }
    // The unread count comes with the account's data: "Notifications (3 unread)".
    var label = await until(function () { return /\(\d+\s+unread\)/i.test(bell.getAttribute('aria-label') || '') && bell.getAttribute('aria-label'); }, 6000);
    var m = /\((\d+)\s+unread\)/i.exec(label || '');
    if (!m || +m[1] === 0) { post({ type: 'done', auth: 'in', unread: 0, items: [] }); return; }
    bell.click();
    var pop = await until(function () { return document.querySelector('.notifpop'); }, 5000);
    if (!pop) { post({ type: 'done', auth: 'in', unread: +m[1], items: [], why: 'nopop' }); return; }
    var tabs = pop.querySelectorAll('.notifpop__tab');
    for (var i = 0; i < tabs.length; i++) {
      if (/comics/i.test(tabs[i].textContent) && tabs[i].getAttribute('aria-selected') !== 'true') tabs[i].click();
    }
    var items = await until(function () {
      if (document.querySelector('.notifpop__empty')) return [];
      var li = document.querySelectorAll('.notifpop__item');
      return li.length ? li : null;
    }, 10000);
    var out = [];
    if (items) for (var j = 0; j < items.length; j++) if (items[j].classList.contains('is-unread')) out.push(item(items[j]));
    post({ type: 'done', auth: 'in', unread: +m[1], items: out });
  }

  function start() {
    run().catch(function (e) { post({ type: 'done', auth: 'error', items: [], why: String(e && e.message || e) }); });
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start);
  else start();
})();
