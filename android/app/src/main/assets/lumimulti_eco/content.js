/* LumiMulti Eco Helper — GeckoView Content Script
 * Throttles only requestAnimationFrame on background tabs while keeping
 * WebSocket, setInterval, setTimeout, and AudioContext completely untouched.
 */
(function () {
  if (window.__lumiEcoInstalled) return;
  window.__lumiEcoInstalled = true;

  var currentBgFps = 0;
  var rAFPatched = false;

  function ensureRafPatchOnPage() {
    if (rAFPatched) return;
    rAFPatched = true;
    try {
      var pageWin = window.wrappedJSObject || window;
      if (pageWin.__lumiSafeEcoReady) return;
      pageWin.__lumiSafeEcoReady = true;
      pageWin.__lumiBgFps = currentBgFps;

      var origRAF = pageWin.requestAnimationFrame.bind(pageWin);
      var origCAF = pageWin.cancelAnimationFrame.bind(pageWin);
      var seq = 100000;
      var pending = new Map();

      var patchedRAF = function (cb) {
        var fps = Number(pageWin.__lumiBgFps) || 0;
        if (fps <= 0 || fps >= 60) {
          return origRAF(cb);
        }
        var id = seq++;
        var delay = Math.max(16, Math.round(1000 / fps));
        var entry = { timer: 0, raf: 0, cancelled: false };
        entry.timer = pageWin.setTimeout(function () {
          if (entry.cancelled) return;
          entry.raf = origRAF(function (ts) {
            pending.delete(id);
            if (!entry.cancelled) {
              try {
                cb(ts);
              } catch (e) {}
            }
          });
        }, delay);
        pending.set(id, entry);
        return id;
      };

      var patchedCAF = function (id) {
        var entry = pending.get(id);
        if (entry) {
          entry.cancelled = true;
          pageWin.clearTimeout(entry.timer);
          if (entry.raf) origCAF(entry.raf);
          pending.delete(id);
          return;
        }
        origCAF(id);
      };

      if (typeof exportFunction === 'function') {
        pageWin.requestAnimationFrame = exportFunction(patchedRAF, pageWin);
        pageWin.cancelAnimationFrame = exportFunction(patchedCAF, pageWin);
      } else {
        pageWin.requestAnimationFrame = patchedRAF;
        pageWin.cancelAnimationFrame = patchedCAF;
      }
    } catch (e) {
      rAFPatched = false;
    }
  }

  function applyFps(fps) {
    currentBgFps = Number(fps) || 0;
    if (currentBgFps > 0 && currentBgFps < 60) {
      ensureRafPatchOnPage();
    }
    try {
      var pageWin = window.wrappedJSObject || window;
      if (pageWin.__lumiSafeEcoReady) {
        pageWin.__lumiBgFps = currentBgFps;
      }
    } catch (e) {}
  }

  try {
    var port = browser.runtime.connectNative('lumimulti_eco');
    port.onMessage.addListener(function (msg) {
      if (msg && typeof msg.bgFps !== 'undefined') {
        applyFps(msg.bgFps);
      }
    });
  } catch (e) {}
})();
