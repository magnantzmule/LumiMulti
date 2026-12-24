/* LumiMulti Eco Helper — GeckoView Content Script
 * Throttles only requestAnimationFrame on background tabs while keeping
 * WebSocket, setInterval, setTimeout, and AudioContext completely untouched.
 *
 * Uses content-script window.setTimeout + exportFunction safely across
 * Firefox Xray boundaries so the game's render loop can NEVER throw or freeze.
 */
(function () {
  if (window.__lumiEcoInstalled) return;
  window.__lumiEcoInstalled = true;

  var currentBgFps = 0;
  var rAFPatched = false;
  var pending = new Map();
  var origRAFRef = null;
  var pageWinRef = null;

  function safeExport(fn, targetWin) {
    if (typeof exportFunction === 'function') {
      try {
        return exportFunction(fn, targetWin);
      } catch (e) {
        return fn;
      }
    }
    return fn;
  }

  function flushPendingRafs() {
    if (!origRAFRef || !pageWinRef || pending.size === 0) return;
    var items = [];
    pending.forEach(function (entry, id) {
      items.push([id, entry]);
    });
    pending.clear();
    for (var i = 0; i < items.length; i++) {
      var entry = items[i][1];
      if (entry.cancelled) continue;
      window.clearTimeout(entry.timer);
      entry.cancelled = true;
      (function (cb) {
        try {
          origRAFRef(safeExport(function (ts) {
            try {
              cb(ts);
            } catch (e) {}
          }, pageWinRef));
        } catch (e) {}
      })(entry.cb);
    }
  }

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
      origRAFRef = origRAF;
      pageWinRef = pageWin;

      var seq = 100000;

      var patchedRAF = function (cb) {
        if (typeof cb !== 'function') {
          return origRAF(cb);
        }
        var fps = Number(pageWin.__lumiBgFps) || 0;
        if (fps <= 0 || fps >= 60) {
          return origRAF(cb);
        }
        try {
          var id = seq++;
          var delay = Math.max(16, Math.round(1000 / fps));
          var entry = { timer: 0, raf: 0, cancelled: false, cb: cb };
          entry.timer = window.setTimeout(function () {
            if (entry.cancelled) return;
            try {
              entry.raf = origRAF(safeExport(function (ts) {
                pending.delete(id);
                if (!entry.cancelled) {
                  try {
                    cb(ts);
                  } catch (e) {}
                }
              }, pageWin));
            } catch (e) {
              pending.delete(id);
              try {
                cb(performance.now());
              } catch (e2) {}
            }
          }, delay);
          pending.set(id, entry);
          return id;
        } catch (e) {
          return origRAF(cb);
        }
      };

      var patchedCAF = function (id) {
        var entry = pending.get(id);
        if (entry) {
          entry.cancelled = true;
          window.clearTimeout(entry.timer);
          if (entry.raf) {
            try {
              origCAF(entry.raf);
            } catch (e) {}
          }
          pending.delete(id);
          return;
        }
        origCAF(id);
      };

      pageWin.requestAnimationFrame = safeExport(patchedRAF, pageWin);
      pageWin.cancelAnimationFrame = safeExport(patchedCAF, pageWin);
    } catch (e) {
      rAFPatched = false;
    }
  }

  function applyFps(fps) {
    var nextFps = Number(fps) || 0;
    var prevFps = currentBgFps;
    currentBgFps = nextFps;

    if (currentBgFps > 0 && currentBgFps < 60) {
      ensureRafPatchOnPage();
    }
    try {
      var pageWin = window.wrappedJSObject || window;
      if (pageWin.__lumiSafeEcoReady) {
        pageWin.__lumiBgFps = currentBgFps;
      }
    } catch (e) {}

    // When switching back to foreground (Full FPS), immediately flush queued frames
    if ((nextFps <= 0 || nextFps >= 60) && prevFps > 0) {
      flushPendingRafs();
    }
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
