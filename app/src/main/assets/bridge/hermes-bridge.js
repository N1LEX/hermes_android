// Hermes Android shell bridge. Injected at document start into the Hermes Webapp origin only
// (androidx.webkit addDocumentStartJavaScript with an origin allowlist). Talks to Kotlin through
// the `hermesAndroid` WebMessageListener, which is also restricted to that origin.
(function () {
  'use strict';
  if (window.__hermesAndroidBridge) return;
  var port = window.hermesAndroid;
  if (!port) return;
  window.__hermesAndroidBridge = true;

  function send(msg) {
    try { port.postMessage(JSON.stringify(msg)); } catch (e) { /* shell gone */ }
  }

  // Bridge 8: system bars blend into the page. The status bar takes the colour actually painted at
  // the top edge of the page (the chat bar, a page header, an open sheet), the navigation bar the one
  // at the bottom edge; <meta name="theme-color"> / the canvas is the fallback.
  var lastBars = '';
  function opaqueBackground(el) {
    for (; el && el.nodeType === 1; el = el.parentElement) {
      var c = getComputedStyle(el).backgroundColor;
      var m = c && c.match(/rgba?\(([^)]+)\)/);
      if (!m) continue;
      var p = m[1].split(/[\s,\/]+/).filter(Boolean);
      var a = p.length > 3 ? parseFloat(p[3]) : 1;
      if (a >= 0.6) return c;
    }
    return null;
  }
  function fallbackColor() {
    var meta = document.querySelector('meta[name="theme-color"]');
    var color = meta && meta.getAttribute('content');
    if (!color) {
      try { color = getComputedStyle(document.body || document.documentElement).backgroundColor; } catch (e) { color = null; }
    }
    return color;
  }
  function edgeColor(y) {
    if (!document.body) return null;
    var xs = [innerWidth / 2, innerWidth - 4, 4];
    for (var i = 0; i < xs.length; i++) {
      var c = opaqueBackground(document.elementFromPoint(xs[i], y));
      if (c) return c;
    }
    return null;
  }
  function reportThemeColor() {
    var fb = fallbackColor();
    var top = edgeColor(1) || fb;
    var bottom = edgeColor(innerHeight - 2) || fb;
    if (!top || !bottom) return;
    var key = top + '|' + bottom;
    if (key === lastBars) return;
    lastBars = key;
    send({ type: 'themeColor', color: top, bottom: bottom });
  }
  var barTimer = 0;
  function scheduleThemeColor() {
    if (barTimer) return;
    barTimer = setTimeout(function () { barTimer = 0; reportThemeColor(); }, 120);
  }
  // Sampling hit-tests (elementFromPoint), which forces a layout when the page is dirty: never run it
  // on every DOM change. What moves the edge colours is the theme, a sheet, the route or the size —
  // all visible on <html>/<body> attributes or window events — plus a slow idle re-check for the rest.
  function watchThemeColor() {
    scheduleThemeColor();
    var mo = new MutationObserver(scheduleThemeColor);
    var opts = { attributes: true, attributeFilter: ['class', 'style', 'data-theme', 'data-hermes-mode', 'data-portal-sheet', 'data-shell'] };
    mo.observe(document.documentElement, opts);
    var head = document.head;
    if (head) new MutationObserver(scheduleThemeColor).observe(head, { subtree: true, attributes: true, attributeFilter: ['content'] });
    function observeBody() { if (document.body) mo.observe(document.body, opts); }
    if (document.body) observeBody(); else document.addEventListener('DOMContentLoaded', observeBody, { once: true });
    addEventListener('resize', scheduleThemeColor);
    addEventListener('hashchange', scheduleThemeColor);
    addEventListener('popstate', scheduleThemeColor);
    // Sheets slide in with transitions; sample again once one settles (not on every hover fade).
    document.addEventListener('transitionend', function (e) {
      if (e.propertyName === 'transform' || e.propertyName === 'translate') scheduleThemeColor();
    }, true);
    var ric = window.requestIdleCallback || function (fn) { return setTimeout(fn, 1); };
    setInterval(function () {
      if (document.visibilityState === 'visible') ric(reportThemeColor, { timeout: 1000 });
    }, 3000);
  }
  if (document.documentElement) watchThemeColor();
  else document.addEventListener('DOMContentLoaded', watchThemeColor, { once: true });

  // Bridge 6: Android back. Kotlin calls this; it answers whether the page consumed it.
  // Layers the Webapp closes on Escape: dialogs/menus/popovers, and the redesign's compact sheets
  // (chat sidebar, page panel, nav rail), which it mirrors onto <html data-portal-sheet>.
  var OPEN_LAYER = '[role="dialog"],[role="alertdialog"],[role="menu"],[role="listbox"],[aria-modal="true"],' +
    '[data-radix-popper-content-wrapper]';
  function visible(el) {
    var r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0 && getComputedStyle(el).visibility !== 'hidden';
  }
  window.__hermesAndroidBack = function () {
    var layers = Array.prototype.filter.call(document.querySelectorAll(OPEN_LAYER), visible);
    var sheet = document.documentElement.hasAttribute('data-portal-sheet');
    if (layers.length || sheet) {
      var active = document.activeElement;
      var target = active && active !== document.body ? active : (layers[layers.length - 1] || document.body);
      var init = { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true };
      target.dispatchEvent(new KeyboardEvent('keydown', init));
      target.dispatchEvent(new KeyboardEvent('keyup', init));
      return 'escape';
    }
    return 'none';
  };

  // Bridge 13: a pick in the compact chats sheet that doesn't change the route (New chat while already
  // on a new chat) leaves the sheet open over the focused composer with the keyboard up. The Webapp
  // closes sheets only on navigation; here, focus landing in the composer while a sheet is open
  // closes it too — the user is about to type into the chat, not the sheet.
  document.addEventListener('focusin', function (e) {
    var sheet = document.documentElement.getAttribute('data-portal-sheet');
    if (!sheet || !e.target || !e.target.closest) return;
    if (!e.target.closest('[data-slot="composer-rich-input"]')) return;
    if (sheet === 'sessions' || sheet === 'pane') {
      window.dispatchEvent(new CustomEvent('hermes:pane-toggle-reveal', { detail: { id: 'sessions', mode: 'close' } }));
    }
  }, true);

  // Bridge 3 (blob: downloads): DownloadManager cannot fetch blob: URLs, so the page reads the
  // blob and hands it over as base64. Size is capped on the Kotlin side.
  window.__hermesAndroidSaveBlob = function (url, filename, mime) {
    fetch(url).then(function (r) { return r.blob(); }).then(function (blob) {
      var reader = new FileReader();
      reader.onloadend = function () {
        send({ type: 'blob', filename: filename || 'download', mime: mime || blob.type || 'application/octet-stream',
               data: String(reader.result).split(',')[1] || '' });
      };
      reader.readAsDataURL(blob);
    }).catch(function (e) { send({ type: 'blobError', message: String(e) }); });
  };
  // Remember the download attribute of the last clicked blob link so the file keeps its name.
  document.addEventListener('click', function (ev) {
    var a = ev.target && ev.target.closest && ev.target.closest('a[href^="blob:"]');
    if (a) window.__hermesAndroidLastBlobName = a.getAttribute('download') || '';
  }, true);

  send({ type: 'ready', href: location.href });

  // Layout fixes for the Webapp's touch layout (Hermes v1.0.x), scoped to the browser host so a
  // future upstream fix simply wins or makes them no-ops:
  // - desktop-styled scrollbars (::-webkit-scrollbar) paint as thick bars beside tab strips and
  //   page edges on Android; touch scrolling needs none;
  // - the segmented control keeps its 36px desktop height while its buttons take the 44px touch
  //   target, so the selected pill hangs out of the frame.
  var FIXES =
    "html[data-hermes-desktop-host='browser'] *{scrollbar-width:none!important}" +
    // WebView still paints ::-webkit-scrollbar rules even with scrollbar-width set.
    "html[data-hermes-desktop-host='browser'] ::-webkit-scrollbar{display:none!important;width:0!important;height:0!important}" +
    "html[data-hermes-desktop-host='browser'] [data-slot='segmented-control']{height:auto!important;align-items:stretch}";
  function installFixes() {
    if (document.getElementById('hermes-android-fixes')) return;
    var style = document.createElement('style');
    style.id = 'hermes-android-fixes';
    style.textContent = FIXES;
    (document.head || document.documentElement).appendChild(style);
  }
  if (document.documentElement) installFixes();
  else document.addEventListener('DOMContentLoaded', installFixes, { once: true });

  // ---- Bridge 1: notifications ---------------------------------------------------------------
  // WebView has neither the Notification API nor ServiceWorkerRegistration.showNotification. The
  // Webapp (src/lib/browser-notifications.ts) shows its OS notifications through one of the two, so
  // both are routed to the shell, which posts them with NotificationManager. A tap comes back as
  // the same `hermes:focus-session` message the Webapp's notification worker would send.
  // `__HERMES_ANDROID_NOTIF__` is prepended by the shell: granted | default | denied.
  var notifPermission = window.__HERMES_ANDROID_NOTIF__ || 'default';
  var notifSeq = 0;
  var notifInstances = {};
  function postNotification(title, options, id) {
    options = options || {};
    var data = options.data || {};
    send({ type: 'notify', id: id, title: String(title || 'Hermes'), body: String(options.body || ''),
           tag: String(options.tag || ''), sessionId: data.focusSessionId || '', owner: data.focusOwner || null });
  }
  function HermesNotification(title, options) {
    if (!(this instanceof HermesNotification)) throw new TypeError("Failed to construct 'Notification'");
    this.title = String(title);
    this.body = (options && options.body) || '';
    this.tag = (options && options.tag) || '';
    this.data = (options && options.data) || null;
    this.onclick = null; this.onclose = null; this.onshow = null; this.onerror = null;
    if (notifPermission !== 'granted') throw new TypeError('Notification permission not granted');
    var id = 'n' + (++notifSeq);
    notifInstances[id] = this;
    this.__id = id;
    postNotification(title, options, id);
  }
  HermesNotification.prototype.close = function () {
    delete notifInstances[this.__id];
    send({ type: 'notifyClose', tag: this.tag || '' });
  };
  HermesNotification.prototype.addEventListener = function (type, fn) { this['on' + type] = fn; };
  Object.defineProperty(HermesNotification, 'permission', { get: function () { return notifPermission; } });
  HermesNotification.maxActions = 0;
  var pendingPermission = [];
  HermesNotification.requestPermission = function (cb) {
    return new Promise(function (resolve) {
      if (notifPermission !== 'default') { if (cb) cb(notifPermission); resolve(notifPermission); return; }
      pendingPermission.push(function (p) { if (cb) cb(p); resolve(p); });
      send({ type: 'notifyPermission' });
    });
  };
  try {
    Object.defineProperty(window, 'Notification', { value: HermesNotification, configurable: true, writable: true });
  } catch (e) { window.Notification = HermesNotification; }
  if (window.ServiceWorkerRegistration) {
    ServiceWorkerRegistration.prototype.showNotification = function (title, options) {
      if (notifPermission !== 'granted') return Promise.reject(new TypeError('No notification permission'));
      postNotification(title, options, '');
      return Promise.resolve();
    };
    ServiceWorkerRegistration.prototype.getNotifications = function () { return Promise.resolve([]); };
  }

  // Waits until the Webapp shell is mounted (its listeners exist), then runs fn.
  function whenAppReady(fn) {
    var tries = 0;
    (function poll() {
      if (document.querySelector('[data-slot="sidebar-wrapper"]') || ++tries > 60) fn();
      else setTimeout(poll, 500);
    })();
  }

  function focusSession(sessionId, owner) {
    if (!sessionId) return;
    whenAppReady(function () {
      var data = { type: 'hermes:focus-session', sessionId: sessionId };
      if (owner) data.owner = owner;
      try {
        if (navigator.serviceWorker) navigator.serviceWorker.dispatchEvent(new MessageEvent('message', { data: data }));
      } catch (e) { /* ignore */ }
    });
  }

  // ---- Bridge 10: share to Hermes ------------------------------------------------------------
  function composerEditor() {
    return document.querySelector('[data-slot="composer-rich-input"] [contenteditable="true"]') ||
      document.querySelector('[data-slot="composer-rich-input"]') ||
      document.querySelector('[contenteditable="true"]') || document.querySelector('textarea');
  }
  function insertText(text) {
    var editor = composerEditor();
    if (!editor) return false;
    editor.focus();
    var before = editor.innerText || editor.value || '';
    try {
      var dt = new DataTransfer();
      dt.setData('text/plain', text);
      editor.dispatchEvent(new ClipboardEvent('paste', { clipboardData: dt, bubbles: true, cancelable: true }));
    } catch (e) { /* fall through */ }
    var after = editor.innerText || editor.value || '';
    if (after === before) document.execCommand('insertText', false, text);
    return true;
  }
  function b64ToFile(f) {
    var bin = atob(f.data), bytes = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    return new File([bytes], f.name || 'shared', { type: f.mime || 'application/octet-stream' });
  }
  function dropFiles(files) {
    var target = document.querySelector('[data-slot="composer-bounds"]');
    if (!target || !files.length) return false;
    var dt = new DataTransfer();
    files.forEach(function (f) { dt.items.add(f); });
    var r = target.getBoundingClientRect();
    var at = { bubbles: true, cancelable: true, composed: true, dataTransfer: dt,
               clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 };
    target.dispatchEvent(new DragEvent('dragenter', at));
    target.dispatchEvent(new DragEvent('dragover', at));
    target.dispatchEvent(new DragEvent('drop', at));
    return true;
  }
  function share(payload) {
    whenAppReady(function () {
      var tries = 0;
      (function attempt() {
        // The composer lives on the chat surface; bring a page overlay back to the chat first.
        if (!document.querySelector('[data-slot="composer-bounds"]')) {
          if (tries === 0 && location.hash && location.hash !== '#/') location.hash = '#/';
          if (++tries < 20) { setTimeout(attempt, 300); return; }
        }
        var files = (payload.files || []).map(b64ToFile);
        var ok = true;
        if (files.length) ok = dropFiles(files) && ok;
        if (payload.text) ok = insertText(payload.text) && ok;
        send({ type: 'shareResult', ok: ok });
      })();
    });
  }

  // ---- Bridge 11: terminal keys --------------------------------------------------------------
  // The shell shows Esc/Tab/Ctrl/Alt/arrows above the keyboard while an xterm has focus and calls
  // __hermesAndroidKey. Ctrl/Alt are sticky for the next key, typed or from the row.
  var TERM_SELECTOR = '.xterm-helper-textarea';
  var sticky = { ctrl: false, alt: false };
  var KEYS = {
    Escape: 27, Tab: 9, ArrowLeft: 37, ArrowUp: 38, ArrowRight: 39, ArrowDown: 40,
    Home: 36, End: 35, PageUp: 33, PageDown: 34
  };
  function termTarget() {
    var a = document.activeElement;
    return a && a.matches && a.matches(TERM_SELECTOR) ? a : null;
  }
  function reportTerminalFocus() {
    send({ type: 'terminalFocus', focused: !!termTarget() });
  }
  document.addEventListener('focusin', reportTerminalFocus, true);
  document.addEventListener('focusout', function () { setTimeout(reportTerminalFocus, 0); }, true);
  function setSticky(name, on) {
    sticky[name] = on;
    send({ type: 'terminalSticky', ctrl: sticky.ctrl, alt: sticky.alt });
  }
  function keyFor(ch) {
    var upper = ch.toUpperCase();
    var code = /[A-Z]/.test(upper) ? 'Key' + upper : (/[0-9]/.test(ch) ? 'Digit' + ch : '');
    var keyCode = /[A-Z0-9]/.test(upper) ? upper.charCodeAt(0) : ({ '[': 219, ']': 221, '\\': 220, ' ': 32 })[ch] || 0;
    return { key: ch, code: code, keyCode: keyCode };
  }
  function pressOn(target, k, mods) {
    var init = { key: k.key, code: k.code || k.key, keyCode: k.keyCode, which: k.keyCode, bubbles: true,
                 cancelable: true, ctrlKey: !!mods.ctrl, altKey: !!mods.alt };
    target.dispatchEvent(new KeyboardEvent('keydown', init));
    target.dispatchEvent(new KeyboardEvent('keyup', init));
  }
  function consumeSticky() {
    var mods = { ctrl: sticky.ctrl, alt: sticky.alt };
    if (sticky.ctrl || sticky.alt) { sticky.ctrl = false; sticky.alt = false;
      send({ type: 'terminalSticky', ctrl: false, alt: false }); }
    return mods;
  }
  window.__hermesAndroidKey = function (name) {
    var target = termTarget();
    if (!target) return 'nofocus';
    if (name === 'Ctrl') { setSticky('ctrl', !sticky.ctrl); return 'sticky'; }
    if (name === 'Alt') { setSticky('alt', !sticky.alt); return 'sticky'; }
    var code = KEYS[name];
    if (!code) return 'unknown';
    pressOn(target, { key: name, code: name, keyCode: code }, consumeSticky());
    return 'ok';
  };
  // A typed character while Ctrl/Alt is armed becomes that chord instead of text. Covers key events
  // (hardware keyboards) and IME text input (soft keyboards), stopped in the capture phase before
  // xterm's own listeners on the textarea see them.
  function armed() { return sticky.ctrl || sticky.alt; }
  document.addEventListener('keydown', function (e) {
    if (!armed() || !e.isTrusted || e.ctrlKey || e.altKey || !termTarget() || !e.key || e.key.length !== 1) return;
    e.preventDefault(); e.stopImmediatePropagation();
    pressOn(termTarget(), keyFor(e.key), consumeSticky());
  }, true);
  // After a chord built from IME text, the rest of that input burst (the composition commit, the
  // `input` that follows) must not reach xterm as text too.
  var swallowUntil = 0;
  ['beforeinput', 'input', 'compositionstart', 'compositionupdate', 'compositionend'].forEach(function (type) {
    document.addEventListener(type, function (e) {
      var target = termTarget();
      if (!target || e.target !== target) return;
      var swallowing = Date.now() < swallowUntil;
      if (!armed() && !swallowing) return;
      e.stopImmediatePropagation();
      if (e.cancelable) e.preventDefault();
      if (swallowing && !armed()) { setTimeout(function () { target.value = ''; }, 0); return; }
      var data = e.data || '';
      // A plain insertText beforeinput is cancelable: once cancelled no `input` follows, so it has to
      // be handled here. Compositions finish with compositionend / a non-composition input.
      var done = (type === 'beforeinput' && e.inputType === 'insertText') ||
        (type === 'input' && e.inputType !== 'insertCompositionText') || type === 'compositionend';
      if (done && data) {
        var ch = data.slice(-1);
        swallowUntil = Date.now() + 150;
        setTimeout(function () { target.value = ''; }, 0);
        pressOn(target, keyFor(ch), consumeSticky());
      }
    }, true);
  });

  // ---- Native → page --------------------------------------------------------------------------
  // Bridge 12: soft keyboard. The shell keeps the WebView full height and reports, every frame of
  // the IME animation, how many CSS px at the bottom the keyboard covers. The page is shown a
  // visualViewport that much shorter: the Webapp's own `resizes-visual` path (lib/browser-viewport.ts)
  // then fits #root above the keyboard and raises data-virtual-keyboard — the iOS Safari behaviour,
  // with a cheap per-frame layout instead of a WebView resize per frame.
  var kbCovered = 0, kbSettle = 0;
  var vv = window.visualViewport;
  var vvHeight = window.VisualViewport && Object.getOwnPropertyDescriptor(VisualViewport.prototype, 'height');
  // Newer WebViews shrink visualViewport for the keyboard themselves (edge-to-edge IME insets). The
  // shell strips IME insets from the WebView so that should not happen; if a WebView still does it,
  // its own number wins and nothing is subtracted twice.
  function nativeVvHeight() { return vvHeight.get.call(vv); }
  function nativeHandlesKeyboard() { return kbCovered > 0 && innerHeight - nativeVvHeight() > kbCovered / 2; }
  if (vv && vvHeight && vvHeight.get) {
    try {
      Object.defineProperty(vv, 'height', {
        configurable: true,
        get: function () {
          var h = nativeVvHeight();
          return nativeHandlesKeyboard() ? h : Math.max(1, h - kbCovered);
        }
      });
    } catch (e) { /* keep the native viewport */ }
  }
  var DOCK = '[data-slot="composer-dock"]';
  var kbAnimTimer = 0;
  function endComposerSlide() {
    clearTimeout(kbAnimTimer);
    var d = document.querySelector(DOCK);
    var a = d && d.__hermesKbAnim;
    if (a) { d.__hermesKbAnim = null; try { a.cancel(); } catch (e) { /* */ } }
  }
  window.__hermesAndroidKeyboard = function (px) {
    px = Math.max(0, +px || 0);
    // The new size and the end of a composer slide land in the same frame: the slid composer is
    // exactly where the relaid-out one appears.
    endComposerSlide();
    if (Math.abs(px - kbCovered) < 0.5) return;
    kbCovered = px;
    document.documentElement.style.setProperty('--hermes-android-keyboard', px + 'px');
    // Fit #root right away, in this frame, as browser-viewport.ts would on its next animation frame.
    var root = document.getElementById('root');
    if (root && px > 0 && !nativeHandlesKeyboard() && document.documentElement.dataset.hermesDesktopHost === 'browser') {
      var zoom = parseFloat(getComputedStyle(document.documentElement).zoom) || 1;
      root.style.setProperty('--browser-viewport-height', Math.max(1, innerHeight - px) / zoom + 'px');
      root.style.setProperty('--browser-viewport-top', '0px');
      root.setAttribute('data-browser-viewport', '');
    } else if (root && px === 0) {
      // Keyboard gone: full height in this frame too, not one frame later.
      root.removeAttribute('data-browser-viewport');
      root.style.removeProperty('--browser-viewport-height');
      root.style.removeProperty('--browser-viewport-top');
    }
    if (vv) { try { vv.dispatchEvent(new Event('resize')); } catch (e) { /* */ } }
    clearTimeout(kbSettle);
    // Once the keyboard settles, keep the field being typed into in sight (WebView would have done
    // this itself after a resize).
    kbSettle = setTimeout(function () {
      var a = document.activeElement;
      if (kbCovered > 0 && a && a !== document.body && a.scrollIntoView) {
        try { a.scrollIntoView({ block: 'nearest' }); } catch (e) { /* */ }
      }
      // The app shell never scrolls as a document; a scrollIntoView (ours or the WebView's own
      // focus handling) that moved <html> would push the top bar off screen.
      var se = document.scrollingElement;
      if (se && (se.scrollTop || se.scrollLeft)) { se.scrollTop = 0; se.scrollLeft = 0; }
    }, 180);
  };

  // Smooth keyboard. While the IME slides, the page keeps its current layout and only the docked
  // composer moves, as a compositor-driven transform following the keyboard edge — no relayout, so
  // nothing waits on the main thread. When the keyboard settles the shell sends the final size
  // (__hermesAndroidKeyboard): one relayout, and the transform is dropped in the same frame.
  window.__hermesAndroidKeyboardAnim = function (from, to, duration, curve, startedAt) {
    endComposerSlide();
    var el = document.querySelector(DOCK);
    var r = el && el.getBoundingClientRect();
    // Only a composer docked at the bottom of the app follows the keyboard edge; anything else just
    // gets the final size now.
    if (!el || !el.animate || !curve || curve.length < 2 || !(duration > 0) || !r.height ||
        r.bottom < innerHeight - from - 140) {
      window.__hermesAndroidKeyboard(to);
      return;
    }
    var delta = to - from;
    // Opening: the layout stays at the old size (the thread fills the space above the composer) and
    // the composer rises with the keyboard; the new size comes when the keyboard settles.
    // Closing: the new, taller size is applied right away so the thread fills in behind the
    // keyboard as it leaves, and the composer starts at the keyboard edge and sinks with it.
    // (Keeping the old size while closing left a blank strip above the sinking composer.)
    var closing = delta < 0;
    if (closing) window.__hermesAndroidKeyboard(to);
    var frames = curve.map(function (v, i) {
      var ty = closing ? delta * (1 - v) : -delta * v;
      return { offset: i / (curve.length - 1), transform: 'translateY(' + ty.toFixed(1) + 'px)' };
    });
    var late = startedAt ? Math.max(0, Math.min(duration, Date.now() - startedAt)) : 16;
    try {
      var anim = el.animate(frames, { duration: duration, easing: 'linear', fill: closing ? 'none' : 'forwards' });
      // Pin it to the keyboard's clock: the IME started at startedAt (wall clock, shared by Kotlin
      // and JS); this message may arrive a little later.
      if (document.timeline && document.timeline.currentTime != null) {
        anim.startTime = document.timeline.currentTime - late;
      }
      el.__hermesKbAnim = anim;
    } catch (e) {
      window.__hermesAndroidKeyboard(to);
      return;
    }
    if (closing) return;
    // The shell's end-of-animation message normally applies the size; this is the fallback.
    kbAnimTimer = setTimeout(function () { window.__hermesAndroidKeyboard(to); }, duration - late + 250);
  };

  window.__hermesAndroidReceive = function (msg) {
    switch (msg && msg.type) {
      case 'notifyPermission':
        notifPermission = msg.permission;
        var waiting = pendingPermission; pendingPermission = [];
        waiting.forEach(function (fn) { fn(notifPermission); });
        break;
      case 'notifyClick':
        var inst = msg.id && notifInstances[msg.id];
        if (inst && typeof inst.onclick === 'function') { try { inst.onclick({ target: inst }); } catch (e) { /* */ } }
        else focusSession(msg.sessionId, msg.owner);
        break;
      case 'share':
        share(msg);
        break;
    }
  };
})();
