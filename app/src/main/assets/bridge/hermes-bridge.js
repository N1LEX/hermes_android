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

  // Bridge 8: system bar colour follows <meta name="theme-color"> (the redesign sets it from the canvas).
  var lastColor = null;
  function reportThemeColor() {
    var meta = document.querySelector('meta[name="theme-color"]');
    var color = meta && meta.getAttribute('content');
    if (!color) {
      try { color = getComputedStyle(document.documentElement).backgroundColor; } catch (e) { color = null; }
    }
    if (color && color !== lastColor) {
      lastColor = color;
      send({ type: 'themeColor', color: color });
    }
  }
  function watchThemeColor() {
    reportThemeColor();
    new MutationObserver(reportThemeColor).observe(document.documentElement, {
      subtree: true, childList: true, attributes: true, attributeFilter: ['content', 'class', 'data-theme', 'style']
    });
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
})();
