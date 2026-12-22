package com.lumimulti.overlay

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WebInstanceMeta(
    val id: String,
    val name: String,
    val profileName: String,
    val url: String,
    val isSleeping: Boolean = false
)

data class EcoSettings(
    val bgFps: Int = 5, // 0 = Full, 20 = Balanced, 5 = Eco, 1 = Ultra Eco
    val halfResBg: Boolean = true,
    val muteBgAudio: Boolean = true,
    val wakeLockEnabled: Boolean = true
)

data class RamRecommendation(
    val totalRamGb: Int,
    val minRecommended: Int,
    val maxRecommended: Int
)

/**
 * จัดการหลาย WebView Instance พร้อมแยก Login Session (WebKit Multi-Profile API)
 * และระบบประหยัด CPU / GPU / RAM แบบปลอดภัยต่อการโหลดเกม:
 * - ไม่ patch AudioContext หรือ HTMLMediaElement.prototype.play (กันเกมค้างหน้า Loading)
 * - ไม่ฉีด Eco JS ตอน onPageStarted และไม่ throttle จอหลักที่กำลังเปิดดู
 * - บัญชี 1 ใช้ Default Profile เพื่อความเข้ากันได้สูงสุดกับ ServiceWorker/IndexedDB/Cache
 *   และบัญชี 2+ แยก Profile ออกจากกัน 100%
 * - Strip "; wv" และ "Version/4.0 " ออกจาก User-Agent เพื่อให้เกมและ CDN ทำงานปกติเหมือน Chrome
 */
object WebViewHolder {

    const val TARGET_URL = "https://lumivaraonline.com/"
    const val DEFAULT_PROFILE_NAME = "Default"
    private const val PREFS_NAME = "lumimulti_instances_prefs"
    private const val KEY_INSTANCES_JSON = "instances_json"
    private const val KEY_ACTIVE_ID = "active_instance_id"
    private const val KEY_COUNTER = "instance_counter"
    private const val KEY_ECO_BG_FPS = "eco_bg_fps"
    private const val KEY_ECO_HALF_RES = "eco_half_res"
    private const val KEY_ECO_MUTE_AUDIO = "eco_mute_audio"
    private const val KEY_ECO_WAKELOCK = "eco_wakelock"
    private const val MAX_LOG_LINES = 150

    private val instances = LinkedHashMap<String, WebInstanceMeta>()
    private val webViews = LinkedHashMap<String, WebView>()
    private val contextWrappers = LinkedHashMap<String, MutableContextWrapper>()
    private val initializedIds = HashSet<String>()
    private val diagnosticLogs = ArrayDeque<String>()

    @Volatile
    var activeInstanceId: String = "inst_1"
        private set

    @Volatile
    private var ecoSettings = EcoSettings()

    private var counter = 1
    private var prefsLoaded = false

    /**
     * Polyfill สำหรับ Android System WebView รุ่นเก่า (Chromium < 98–119)
     * ฉีดด้วย WebViewCompat.addDocumentStartJavaScript เพื่อทำงานก่อนสคริปต์แรกของเกมเสมอ
     * โดยจะทำงานเฉพาะเมื่อเบราว์เซอร์ไม่มีฟังก์ชันนั้นจริง ๆ เท่านั้น
     */
    private val COMPAT_POLYFILL_JS = """
        (function() {
          var g = typeof globalThis !== 'undefined' ? globalThis : window;
          if (typeof g.globalThis === 'undefined') { g.globalThis = g; }

          if (typeof g.structuredClone !== 'function') {
            function _clone(val, seen) {
              if (val === null || typeof val !== 'object') return val;
              if (seen.has(val)) return seen.get(val);

              if (val instanceof Date) return new Date(val.getTime());
              if (val instanceof RegExp) return new RegExp(val.source, val.flags);

              if (typeof ArrayBuffer !== 'undefined' && val instanceof ArrayBuffer) {
                return val.slice(0);
              }
              if (typeof ArrayBuffer !== 'undefined' && ArrayBuffer.isView && ArrayBuffer.isView(val)) {
                var bufCopy = val.buffer.slice(val.byteOffset, val.byteOffset + val.byteLength);
                if (typeof DataView !== 'undefined' && val instanceof DataView) {
                  return new DataView(bufCopy);
                }
                return new val.constructor(bufCopy);
              }

              if (typeof Map !== 'undefined' && val instanceof Map) {
                var m = new Map();
                seen.set(val, m);
                val.forEach(function(v, k) {
                  m.set(_clone(k, seen), _clone(v, seen));
                });
                return m;
              }

              if (typeof Set !== 'undefined' && val instanceof Set) {
                var s = new Set();
                seen.set(val, s);
                val.forEach(function(v) {
                  s.add(_clone(v, seen));
                });
                return s;
              }

              if (Array.isArray(val)) {
                var arr = new Array(val.length);
                seen.set(val, arr);
                for (var i = 0; i < val.length; i++) {
                  if (i in val) arr[i] = _clone(val[i], seen);
                }
                return arr;
              }

              if (val instanceof Error) {
                var err = new Error(val.message);
                err.name = val.name;
                err.stack = val.stack;
                return err;
              }

              var out = Object.create(Object.getPrototypeOf(val) === Object.prototype ? Object.prototype : null);
              seen.set(val, out);
              var keys = Object.keys(val);
              for (var j = 0; j < keys.length; j++) {
                var key = keys[j];
                out[key] = _clone(val[key], seen);
              }
              return out;
            }

            g.structuredClone = function(value) {
              return _clone(value, new WeakMap());
            };
          }

          if (typeof Object.hasOwn !== 'function') {
            Object.hasOwn = function(obj, prop) {
              return Object.prototype.hasOwnProperty.call(obj, prop);
            };
          }

          if (typeof Array.prototype.at !== 'function') {
            Object.defineProperty(Array.prototype, 'at', {
              value: function(n) {
                n = Math.trunc(n) || 0;
                if (n < 0) n += this.length;
                if (n < 0 || n >= this.length) return undefined;
                return this[n];
              },
              writable: true, configurable: true
            });
          }

          if (typeof String.prototype.at !== 'function') {
            Object.defineProperty(String.prototype, 'at', {
              value: function(n) {
                n = Math.trunc(n) || 0;
                if (n < 0) n += this.length;
                if (n < 0 || n >= this.length) return undefined;
                return this[n];
              },
              writable: true, configurable: true
            });
          }

          if (typeof Array.prototype.findLast !== 'function') {
            Object.defineProperty(Array.prototype, 'findLast', {
              value: function(cb, thisArg) {
                for (var i = this.length - 1; i >= 0; i--) {
                  if (cb.call(thisArg, this[i], i, this)) return this[i];
                }
                return undefined;
              },
              writable: true, configurable: true
            });
          }

          if (typeof Array.prototype.findLastIndex !== 'function') {
            Object.defineProperty(Array.prototype, 'findLastIndex', {
              value: function(cb, thisArg) {
                for (var i = this.length - 1; i >= 0; i--) {
                  if (cb.call(thisArg, this[i], i, this)) return i;
                }
                return -1;
              },
              writable: true, configurable: true
            });
          }

          if (typeof Array.prototype.toSorted !== 'function') {
            Object.defineProperty(Array.prototype, 'toSorted', {
              value: function(cmp) { return this.slice().sort(cmp); },
              writable: true, configurable: true
            });
          }

          if (typeof Array.prototype.toReversed !== 'function') {
            Object.defineProperty(Array.prototype, 'toReversed', {
              value: function() { return this.slice().reverse(); },
              writable: true, configurable: true
            });
          }

          if (typeof Array.prototype.toSpliced !== 'function') {
            Object.defineProperty(Array.prototype, 'toSpliced', {
              value: function() {
                var copy = this.slice();
                copy.splice.apply(copy, arguments);
                return copy;
              },
              writable: true, configurable: true
            });
          }

          if (typeof Array.prototype.with !== 'function') {
            Object.defineProperty(Array.prototype, 'with', {
              value: function(index, value) {
                var copy = this.slice();
                var idx = Math.trunc(index) || 0;
                if (idx < 0) idx += copy.length;
                if (idx < 0 || idx >= copy.length) throw new RangeError('Invalid index');
                copy[idx] = value;
                return copy;
              },
              writable: true, configurable: true
            });
          }

          if (typeof Promise !== 'undefined' && typeof Promise.withResolvers !== 'function') {
            Promise.withResolvers = function() {
              var resolve, reject;
              var promise = new Promise(function(res, rej) { resolve = res; reject = rej; });
              return { promise: promise, resolve: resolve, reject: reject };
            };
          }

          if (g.crypto && typeof g.crypto.randomUUID !== 'function' && typeof g.crypto.getRandomValues === 'function') {
            g.crypto.randomUUID = function() {
              var bytes = new Uint8Array(16);
              g.crypto.getRandomValues(bytes);
              bytes[6] = (bytes[6] & 0x0f) | 0x40;
              bytes[8] = (bytes[8] & 0x3f) | 0x80;
              var hex = [];
              for (var i = 0; i < 16; i++) {
                hex.push((bytes[i] + 0x100).toString(16).slice(1));
              }
              return hex[0]+hex[1]+hex[2]+hex[3]+'-'+hex[4]+hex[5]+'-'+hex[6]+hex[7]+'-'+hex[8]+hex[9]+'-'+hex[10]+hex[11]+hex[12]+hex[13]+hex[14]+hex[15];
            };
          }

          if (typeof AbortSignal !== 'undefined' && typeof AbortController !== 'undefined') {
            if (typeof AbortSignal.timeout !== 'function') {
              AbortSignal.timeout = function(ms) {
                var ctrl = new AbortController();
                var delay = Number(ms) || 0;
                var timer = setTimeout(function() {
                  var err;
                  try {
                    err = new DOMException('The operation timed out.', 'TimeoutError');
                  } catch (e) {
                    err = new Error('The operation timed out.');
                    err.name = 'TimeoutError';
                  }
                  try { ctrl.abort(err); } catch (e) { ctrl.abort(); }
                }, delay);
                try {
                  ctrl.signal.addEventListener('abort', function() {
                    clearTimeout(timer);
                  }, { once: true });
                } catch (e) {}
                return ctrl.signal;
              };
            }

            if (typeof AbortSignal.abort !== 'function') {
              AbortSignal.abort = function(reason) {
                var ctrl = new AbortController();
                try { ctrl.abort(reason); } catch (e) { ctrl.abort(); }
                return ctrl.signal;
              };
            }

            if (typeof AbortSignal.any !== 'function') {
              AbortSignal.any = function(signals) {
                var ctrl = new AbortController();
                var list = Array.prototype.slice.call(signals || []);
                for (var i = 0; i < list.length; i++) {
                  var sig = list[i];
                  if (!sig) continue;
                  if (sig.aborted) {
                    try { ctrl.abort(sig.reason); } catch (e) { ctrl.abort(); }
                    return ctrl.signal;
                  }
                  try {
                    sig.addEventListener('abort', function(ev) {
                      if (!ctrl.signal.aborted) {
                        var t = ev && ev.target;
                        try { ctrl.abort(t && t.reason); } catch (e) { ctrl.abort(); }
                      }
                    }, { once: true });
                  } catch (e) {}
                }
                return ctrl.signal;
              };
            }

            if (AbortSignal.prototype && typeof AbortSignal.prototype.throwIfAborted !== 'function') {
              AbortSignal.prototype.throwIfAborted = function() {
                if (this.aborted) {
                  throw this.reason !== undefined ? this.reason : new Error('Aborted');
                }
              };
            }
          }

          if (typeof Object.groupBy !== 'function') {
            Object.groupBy = function(items, cb) {
              var out = Object.create(null);
              var idx = 0;
              var iter = Array.from(items);
              for (var i = 0; i < iter.length; i++) {
                var key = cb(iter[i], idx++);
                if (!out[key]) out[key] = [];
                out[key].push(iter[i]);
              }
              return out;
            };
          }

          if (typeof Map !== 'undefined' && typeof Map.groupBy !== 'function') {
            Map.groupBy = function(items, cb) {
              var out = new Map();
              var idx = 0;
              var iter = Array.from(items);
              for (var i = 0; i < iter.length; i++) {
                var key = cb(iter[i], idx++);
                if (!out.has(key)) out.set(key, []);
                out.get(key).push(iter[i]);
              }
              return out;
            };
          }

          if (typeof String.prototype.replaceAll !== 'function') {
            Object.defineProperty(String.prototype, 'replaceAll', {
              value: function(search, replacement) {
                if (search instanceof RegExp) {
                  if (!search.global) throw new TypeError('replaceAll must be called with a global RegExp');
                  return this.replace(search, replacement);
                }
                return this.split(String(search)).join(String(replacement));
              },
              writable: true, configurable: true
            });
          }

          if (typeof URL !== 'undefined' && typeof URL.canParse !== 'function') {
            URL.canParse = function(url, base) {
              try {
                new URL(url, base);
                return true;
              } catch (e) {
                return false;
              }
            };
          }
        })();
    """.trimIndent()

    /**
     * สคริปต์ Eco แบบบางและปลอดภัยสูงสุด:
     * - ติดตั้งเฉพาะเมื่อหน้าโหลดเสร็จแล้ว (onPageFinished) และถูกย้ายลงเบื้องหลังเท่านั้น
     * - ไม่แตะ AudioContext constructor, HTMLMediaElement.prototype.play, setInterval, setTimeout หรือ WebSocket
     */
    private val ECO_SAFE_JS = """
        (function() {
          if (window.__lumiSafeEcoReady) return;
          window.__lumiSafeEcoReady = true;

          const origRAF = window.requestAnimationFrame.bind(window);
          const origCAF = window.cancelAnimationFrame.bind(window);
          const pending = new Map();
          let seq = 1;

          window.__lumiBgFps = 0;
          window.__lumiMuted = false;

          window.requestAnimationFrame = function(cb) {
            const fps = Number(window.__lumiBgFps) || 0;
            if (fps <= 0 || fps >= 60) {
              return origRAF(cb);
            }
            const id = seq++;
            const delay = Math.max(16, Math.round(1000 / fps));
            const entry = { timer: 0, raf: 0, cancelled: false };
            entry.timer = window.setTimeout(function() {
              if (entry.cancelled) return;
              entry.raf = origRAF(function(ts) {
                pending.delete(id);
                if (!entry.cancelled) {
                  try { cb(ts); } catch (e) {}
                }
              });
            }, delay);
            pending.set(id, entry);
            return id;
          };

          window.cancelAnimationFrame = function(id) {
            const entry = pending.get(id);
            if (entry) {
              entry.cancelled = true;
              window.clearTimeout(entry.timer);
              if (entry.raf) origCAF(entry.raf);
              pending.delete(id);
              return;
            }
            origCAF(id);
          };

          window.__lumiSetEco = function(bgFps, muteAudio) {
            window.__lumiBgFps = Number(bgFps) || 0;
            const shouldMute = !!muteAudio;
            if (window.__lumiMuted !== shouldMute) {
              window.__lumiMuted = shouldMute;
              try {
                document.querySelectorAll('audio, video').forEach(function(el) {
                  if (shouldMute) {
                    if (el.dataset.lumiPrevMuted === undefined) {
                      el.dataset.lumiPrevMuted = el.muted ? '1' : '0';
                    }
                    el.muted = true;
                  } else if (el.dataset.lumiPrevMuted !== undefined) {
                    el.muted = el.dataset.lumiPrevMuted === '1';
                    delete el.dataset.lumiPrevMuted;
                  }
                });
              } catch (e) {}
            }
          };
        })();
    """.trimIndent()

    /**
     * ตัวแปลง CSS สำรองสำหรับ Android System WebView รุ่นเก่า (Chromium < 104)
     * ทำงานเฉพาะเมื่อเบราว์เซอร์ไม่รองรับ @layer, inset หรือ @media range เท่านั้น
     * บน WebView รุ่นใหม่ (Chrome 104+) จะจบการทำงานทันทีโดยไม่แตะหน้าเว็บ
     */
    private val COMPAT_CSS_JS = """
        (function() {
          if (window.__lumiCssCompatDone) return;
          window.__lumiCssCompatDone = true;

          function supportsAtLayer() {
            try {
              var st = document.createElement('style');
              st.textContent = '@layer __lumi_t { .__lumi_layer_probe__ { z-index: 4321; } }';
              var probe = document.createElement('div');
              probe.className = '__lumi_layer_probe__';
              probe.style.position = 'fixed';
              probe.style.top = '-9999px';
              probe.style.visibility = 'hidden';
              var head = document.head || document.documentElement;
              var body = document.body || document.documentElement;
              head.appendChild(st);
              body.appendChild(probe);
              var ok = window.getComputedStyle(probe).zIndex === '4321';
              st.remove();
              probe.remove();
              return ok;
            } catch (e) {
              return true;
            }
          }

          var hasLayer = supportsAtLayer();
          var hasInset = !!(window.CSS && CSS.supports && CSS.supports('inset', '0'));
          var hasMediaRange = false;
          try {
            hasMediaRange = !!(window.matchMedia && window.matchMedia('(width >= 0px)').matches);
          } catch (e) {
            hasMediaRange = true;
          }

          if (hasLayer && hasInset && hasMediaRange) {
            return;
          }

          function unwrapAtLayers(css) {
            var out = '';
            var i = 0;
            var n = css.length;
            while (i < n) {
              var ch = css[i];
              if (ch === '/' && css[i + 1] === '*') {
                var endC = css.indexOf('*/', i + 2);
                if (endC === -1) { out += css.slice(i); break; }
                out += css.slice(i, endC + 2);
                i = endC + 2;
                continue;
              }
              if (ch === '"' || ch === "'") {
                var q = ch;
                var j = i + 1;
                while (j < n && (css[j] !== q || css[j - 1] === '\\')) j++;
                out += css.slice(i, j + 1);
                i = j + 1;
                continue;
              }
              if (css.slice(i, i + 6) === '@layer' && (i + 6 >= n || /[\s,{]/.test(css[i + 6]))) {
                var k = i + 6;
                while (k < n && css[k] !== '{' && css[k] !== ';') k++;
                if (k >= n) break;
                if (css[k] === ';') {
                  i = k + 1;
                  continue;
                }
                var depth = 1;
                var p = k + 1;
                while (p < n && depth > 0) {
                  if (css[p] === '/' && css[p + 1] === '*') {
                    var ec = css.indexOf('*/', p + 2);
                    p = ec === -1 ? n : ec + 2;
                    continue;
                  }
                  if (css[p] === '"' || css[p] === "'") {
                    var qq = css[p++];
                    while (p < n && (css[p] !== qq || css[p - 1] === '\\')) p++;
                    p++;
                    continue;
                  }
                  if (css[p] === '{') depth++;
                  else if (css[p] === '}') depth--;
                  p++;
                }
                out += unwrapAtLayers(css.slice(k + 1, p - 1)) + '\n';
                i = p;
                continue;
              }
              out += ch;
              i++;
            }
            return out;
          }

          function expandInset(css) {
            return css.replace(/([;{\s])inset\s*:\s*([^;{}!]+)(!important)?/g, function(full, pre, val, imp) {
              var parts = val.trim().split(/\s+/);
              var sfx = imp ? ' !important' : '';
              if (parts.length === 1) {
                var a = parts[0];
                return pre + 'top:' + a + sfx + ';right:' + a + sfx + ';bottom:' + a + sfx + ';left:' + a + sfx;
              }
              if (parts.length === 2) {
                return pre + 'top:' + parts[0] + sfx + ';right:' + parts[1] + sfx + ';bottom:' + parts[0] + sfx + ';left:' + parts[1] + sfx;
              }
              if (parts.length === 3) {
                return pre + 'top:' + parts[0] + sfx + ';right:' + parts[1] + sfx + ';bottom:' + parts[2] + sfx + ';left:' + parts[1] + sfx;
              }
              if (parts.length === 4) {
                return pre + 'top:' + parts[0] + sfx + ';right:' + parts[1] + sfx + ';bottom:' + parts[2] + sfx + ';left:' + parts[3] + sfx;
              }
              return full;
            }).replace(/([;{\s])inset-inline\s*:\s*([^;{}!]+)(!important)?/g, function(full, pre, val, imp) {
              var parts = val.trim().split(/\s+/);
              var sfx = imp ? ' !important' : '';
              var l = parts[0];
              var r = parts.length > 1 ? parts[1] : l;
              return pre + 'left:' + l + sfx + ';right:' + r + sfx;
            }).replace(/([;{\s])inset-block\s*:\s*([^;{}!]+)(!important)?/g, function(full, pre, val, imp) {
              var parts = val.trim().split(/\s+/);
              var sfx = imp ? ' !important' : '';
              var t = parts[0];
              var b = parts.length > 1 ? parts[1] : t;
              return pre + 'top:' + t + sfx + ';bottom:' + b + sfx;
            });
          }

          function convertMediaRanges(css) {
            return css
              .replace(/\(\s*width\s*>=\s*([^)]+)\)/g, '(min-width: ' + String.fromCharCode(36) + '1)')
              .replace(/\(\s*width\s*<=\s*([^)]+)\)/g, '(max-width: ' + String.fromCharCode(36) + '1)')
              .replace(/\(\s*height\s*>=\s*([^)]+)\)/g, '(min-height: ' + String.fromCharCode(36) + '1)')
              .replace(/\(\s*height\s*<=\s*([^)]+)\)/g, '(max-height: ' + String.fromCharCode(36) + '1)');
          }

          function transformCss(css) {
            var next = css;
            if (!hasLayer && next.indexOf('@layer') !== -1) {
              next = unwrapAtLayers(next);
            }
            if (!hasInset && next.indexOf('inset') !== -1) {
              next = expandInset(next);
            }
            if (!hasMediaRange && (next.indexOf('width >=') !== -1 || next.indexOf('width <=') !== -1)) {
              next = convertMediaRanges(next);
            }
            return next;
          }

          var processed = new Set();

          function patchInlineStyles() {
            var styles = document.querySelectorAll('style:not([data-lumi-css-fix])');
            for (var i = 0; i < styles.length; i++) {
              var el = styles[i];
              if (processed.has(el)) continue;
              processed.add(el);
              var txt = el.textContent || '';
              var fixed = transformCss(txt);
              if (fixed !== txt) {
                el.textContent = fixed;
              }
            }
          }

          function patchLink(link) {
            var href = link.href || '';
            if (!href || processed.has(href)) return;
            if (href.indexOf(window.location.origin) !== 0 && href.charAt(0) !== '/') return;
            processed.add(href);
            fetch(href, { credentials: 'same-origin' }).then(function(res) {
              if (!res.ok) return null;
              return res.text();
            }).then(function(css) {
              if (!css) return;
              var fixed = transformCss(css);
              if (fixed !== css) {
                var st = document.createElement('style');
                st.setAttribute('data-lumi-css-fix', '1');
                st.textContent = fixed;
                if (link.parentNode) {
                  link.parentNode.insertBefore(st, link.nextSibling);
                } else {
                  (document.head || document.documentElement).appendChild(st);
                }
              }
            }).catch(function() {});
          }

          function scanAll() {
            patchInlineStyles();
            var links = document.querySelectorAll('link[rel="stylesheet"]');
            for (var i = 0; i < links.length; i++) {
              patchLink(links[i]);
            }
          }

          scanAll();
          if (typeof MutationObserver !== 'undefined') {
            var mo = new MutationObserver(function(mutations) {
              for (var i = 0; i < mutations.length; i++) {
                var added = mutations[i].addedNodes;
                for (var j = 0; j < added.length; j++) {
                  var node = added[j];
                  if (!node || node.nodeType !== 1) continue;
                  if (node.tagName === 'LINK' && (node.rel || '').toLowerCase() === 'stylesheet') {
                    patchLink(node);
                  } else if (node.tagName === 'STYLE' && !node.hasAttribute('data-lumi-css-fix')) {
                    patchInlineStyles();
                  }
                }
              }
            });
            mo.observe(document.documentElement, { childList: true, subtree: true });
          }
        })();
    """.trimIndent()

    data class WebViewEngineInfo(
        val packageName: String,
        val versionName: String,
        val chromeMajor: Int
    ) {
        val isOutdatedForModernGame: Boolean
            get() = chromeMajor in 1..111
    }

    @Volatile
    private var cachedChromeVersion: String = ""

    fun getWebViewEngineInfo(context: Context): WebViewEngineInfo {
        val pkg = try {
            WebViewCompat.getCurrentWebViewPackage(context)
        } catch (_: Exception) {
            null
        }
        val pkgName = pkg?.packageName ?: "com.google.android.webview"
        val verName = pkg?.versionName?.ifBlank { cachedChromeVersion } ?: cachedChromeVersion
        val major = Regex("(\\d+)\\.").find(verName)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("Chrome/(\\d+)").find(cachedChromeVersion)?.groupValues?.get(1)?.toIntOrNull()
            ?: 0
        return WebViewEngineInfo(pkgName, verName.ifBlank { "ไม่ทราบเวอร์ชัน" }, major)
    }

    private fun log(tag: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(diagnosticLogs) {
            diagnosticLogs.addLast("[$ts][$tag] $message")
            while (diagnosticLogs.size > MAX_LOG_LINES) {
                diagnosticLogs.removeFirst()
            }
        }
    }

    fun getDiagnosticLogText(): String {
        synchronized(diagnosticLogs) {
            if (diagnosticLogs.isEmpty()) {
                return "ยังไม่มีข้อผิดพลาดในการโหลดหน้าเกม"
            }
            return diagnosticLogs.joinToString("\n")
        }
    }

    fun clearDiagnosticLogs() {
        synchronized(diagnosticLogs) {
            diagnosticLogs.clear()
        }
    }

    fun isMultiProfileSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    fun isProcessIsolationMode(): Boolean =
        ProcessSlotHelper.isProcessIsolationNeeded()

    fun getCurrentProcessSlot(context: Context): Int =
        ProcessSlotHelper.currentSlot(context)

    fun getIsolationModeLabel(): String = when {
        isMultiProfileSupported() -> "Profile แยก 100%"
        isProcessIsolationMode() -> "Process แยก 100%"
        else -> "ต้องอัปเดต WebView"
    }

    fun getRamRecommendation(context: Context): RamRecommendation {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val totalGb = ((info.totalMem / (1024.0 * 1024.0 * 1024.0)) + 0.5).toInt().coerceAtLeast(2)
        return when {
            totalGb <= 6 -> RamRecommendation(totalGb, 2, 3)
            totalGb <= 10 -> RamRecommendation(totalGb, 4, 5)
            else -> RamRecommendation(totalGb, 5, 6)
        }
    }

    fun getEcoSettings(context: Context): EcoSettings {
        if (isProcessIsolationMode()) {
            val fresh = SlotStateStore.read(context, TARGET_URL).eco
            ecoSettings = fresh
            return fresh
        }
        ensureLoaded(context)
        return ecoSettings
    }

    fun updateEcoSettings(context: Context, settings: EcoSettings) {
        if (isProcessIsolationMode()) {
            ecoSettings = settings
            SlotStateStore.update(context, TARGET_URL) { it.copy(eco = settings) }
            return
        }
        ensureLoaded(context)
        ecoSettings = settings
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_ECO_BG_FPS, settings.bgFps)
            .putBoolean(KEY_ECO_HALF_RES, settings.halfResBg)
            .putBoolean(KEY_ECO_MUTE_AUDIO, settings.muteBgAudio)
            .putBoolean(KEY_ECO_WAKELOCK, settings.wakeLockEnabled)
            .apply()
    }

    private fun syncFromSharedStore(context: Context) {
        val state = SlotStateStore.read(context, TARGET_URL)
        instances.clear()
        for (meta in state.instances) {
            instances[meta.id] = meta
        }
        counter = state.counter
        ecoSettings = state.eco
        activeInstanceId = state.activeInstanceId
    }

    fun ensureLoaded(context: Context) {
        if (isProcessIsolationMode()) {
            syncFromSharedStore(context)
            prefsLoaded = true
            return
        }
        if (prefsLoaded) return
        prefsLoaded = true

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        counter = prefs.getInt(KEY_COUNTER, 1).coerceAtLeast(1)
        ecoSettings = EcoSettings(
            bgFps = prefs.getInt(KEY_ECO_BG_FPS, 5),
            halfResBg = prefs.getBoolean(KEY_ECO_HALF_RES, true),
            muteBgAudio = prefs.getBoolean(KEY_ECO_MUTE_AUDIO, true),
            wakeLockEnabled = prefs.getBoolean(KEY_ECO_WAKELOCK, true)
        )

        val raw = prefs.getString(KEY_INSTANCES_JSON, null)
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    val savedProfile = obj.optString("profileName").trim()
                    val profileName = if (id == "inst_1" || savedProfile.isEmpty()) {
                        DEFAULT_PROFILE_NAME
                    } else {
                        savedProfile
                    }
                    val url = obj.optString("url", TARGET_URL).ifBlank { TARGET_URL }
                    val sleeping = obj.optBoolean("isSleeping", false)
                    if (id.isNotEmpty() && name.isNotEmpty()) {
                        instances[id] = WebInstanceMeta(id, name, profileName, url, sleeping)
                    }
                }
            } catch (_: Exception) {
                instances.clear()
            }
        }

        if (instances.isEmpty()) {
            val first = WebInstanceMeta(
                id = "inst_1",
                name = "บัญชี 1",
                profileName = DEFAULT_PROFILE_NAME,
                url = TARGET_URL,
                isSleeping = false
            )
            instances[first.id] = first
            counter = 1
        }

        val savedActive = prefs.getString(KEY_ACTIVE_ID, null)
        activeInstanceId = if (savedActive != null && instances.containsKey(savedActive)) {
            savedActive
        } else {
            instances.values.firstOrNull { !it.isSleeping }?.id ?: instances.keys.first()
        }

        instances[activeInstanceId]?.let { active ->
            if (active.isSleeping) {
                instances[activeInstanceId] = active.copy(isSleeping = false)
            }
        }
        persist(context)
    }

    private fun persist(context: Context) {
        val arr = JSONArray()
        for (meta in instances.values) {
            arr.put(
                JSONObject().apply {
                    put("id", meta.id)
                    put("name", meta.name)
                    put("profileName", meta.profileName)
                    put("url", meta.url)
                    put("isSleeping", meta.isSleeping)
                }
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_INSTANCES_JSON, arr.toString())
            .putString(KEY_ACTIVE_ID, activeInstanceId)
            .putInt(KEY_COUNTER, counter)
            .apply()
    }

    fun getInstances(context: Context): List<WebInstanceMeta> {
        ensureLoaded(context)
        return instances.values.toList()
    }

    fun getActiveMeta(context: Context): WebInstanceMeta {
        ensureLoaded(context)
        return instances[activeInstanceId] ?: instances.values.first()
    }

    fun getInstanceCount(context: Context): Int {
        ensureLoaded(context)
        return instances.size
    }

    fun getAwakeInstanceCount(context: Context): Int {
        ensureLoaded(context)
        return instances.values.count { !it.isSleeping }
    }

    fun createInstance(context: Context, customUrl: String = TARGET_URL): WebInstanceMeta? {
        if (isProcessIsolationMode()) {
            var createdMeta: WebInstanceMeta? = null
            val next = SlotStateStore.update(context, TARGET_URL) { state ->
                val usedSlots = state.instances.map { SlotRoutes.slotFromInstanceId(it.id) }.toSet()
                val freeSlot = (1..ProcessSlotHelper.MAX_PROCESS_SLOTS).firstOrNull { !usedSlots.contains(it) }
                if (freeSlot == null) {
                    state
                } else {
                    val id = SlotRoutes.instanceIdForSlot(freeSlot)
                    val meta = WebInstanceMeta(
                        id = id,
                        name = "บัญชี $freeSlot",
                        profileName = if (freeSlot == 1) DEFAULT_PROFILE_NAME else "lumi_slot_$freeSlot",
                        url = customUrl.ifBlank { TARGET_URL },
                        isSleeping = false
                    )
                    createdMeta = meta
                    val resetSet = if (freeSlot >= 2) state.pendingResetSlots + freeSlot else state.pendingResetSlots
                    state.copy(
                        instances = state.instances + meta,
                        activeInstanceId = meta.id,
                        counter = maxOf(state.counter, freeSlot),
                        pendingResetSlots = resetSet
                    )
                }
            }
            syncFromSharedStore(context)
            val created = createdMeta ?: return null
            val mySlot = ProcessSlotHelper.currentSlot(context)
            if (SlotRoutes.slotFromInstanceId(created.id) == mySlot) {
                getOrCreateWebView(context, created.id)
            }
            return created
        }

        ensureLoaded(context)
        counter += 1
        val num = counter
        val id = "inst_$num"
        val meta = WebInstanceMeta(
            id = id,
            name = "บัญชี $num",
            profileName = "lumi_profile_$num",
            url = customUrl.ifBlank { TARGET_URL },
            isSleeping = false
        )
        instances[id] = meta
        activeInstanceId = id
        persist(context)
        getOrCreateWebView(context, id)
        return meta
    }

    fun setActiveInstance(context: Context, id: String): WebInstanceMeta? {
        if (isProcessIsolationMode()) {
            var targetMeta: WebInstanceMeta? = null
            SlotStateStore.update(context, TARGET_URL) { state ->
                val list = state.instances.map { m ->
                    if (m.id == id) {
                        val updated = if (m.isSleeping) m.copy(isSleeping = false) else m
                        targetMeta = updated
                        updated
                    } else {
                        m
                    }
                }
                if (targetMeta != null) state.copy(instances = list, activeInstanceId = id) else state
            }
            syncFromSharedStore(context)
            val meta = targetMeta ?: return null
            val mySlot = ProcessSlotHelper.currentSlot(context)
            if (SlotRoutes.slotFromInstanceId(meta.id) == mySlot) {
                getOrCreateWebView(context, meta.id)
            }
            return meta
        }

        ensureLoaded(context)
        val meta = instances[id] ?: return null
        val updated = if (meta.isSleeping) meta.copy(isSleeping = false) else meta
        instances[id] = updated
        activeInstanceId = id
        persist(context)
        getOrCreateWebView(context, id)
        return updated
    }

    fun sleepInstance(context: Context, id: String): Boolean {
        if (isProcessIsolationMode()) {
            var changed = false
            SlotStateStore.update(context, TARGET_URL) { state ->
                val meta = state.instances.firstOrNull { it.id == id }
                val awakeOthers = state.instances.filter { it.id != id && !it.isSleeping }
                if (meta == null || meta.isSleeping || awakeOthers.isEmpty()) {
                    state
                } else {
                    changed = true
                    val updatedList = state.instances.map { if (it.id == id) it.copy(isSleeping = true) else it }
                    val nextActive = if (state.activeInstanceId == id) awakeOthers.first().id else state.activeInstanceId
                    state.copy(instances = updatedList, activeInstanceId = nextActive)
                }
            }
            syncFromSharedStore(context)
            if (!changed) return false
            val mySlot = ProcessSlotHelper.currentSlot(context)
            val targetSlot = SlotRoutes.slotFromInstanceId(id)
            if (targetSlot == mySlot) {
                destroyWebViewById(id)
            } else {
                SlotBroadcast.send(context, SlotBroadcast.CMD_SLEEP, targetSlot)
            }
            return true
        }

        ensureLoaded(context)
        val meta = instances[id] ?: return false
        if (meta.isSleeping) return false
        val awakeOthers = instances.values.filter { it.id != id && !it.isSleeping }
        if (awakeOthers.isEmpty()) return false

        destroyWebViewById(id)

        instances[id] = meta.copy(isSleeping = true)
        if (activeInstanceId == id) {
            activeInstanceId = awakeOthers.first().id
        }
        persist(context)
        return true
    }

    fun removeInstance(context: Context, id: String): Boolean {
        if (isProcessIsolationMode()) {
            var removed = false
            var targetSlot = -1
            SlotStateStore.update(context, TARGET_URL) { state ->
                if (state.instances.size <= 1) return@update state
                val meta = state.instances.firstOrNull { it.id == id } ?: return@update state
                removed = true
                targetSlot = SlotRoutes.slotFromInstanceId(id)
                val remaining = state.instances.filter { it.id != id }
                val nextActive = if (state.activeInstanceId == id) {
                    remaining.firstOrNull { !it.isSleeping }?.id ?: remaining.first().id
                } else {
                    state.activeInstanceId
                }
                val fixedList = remaining.map { if (it.id == nextActive && it.isSleeping) it.copy(isSleeping = false) else it }
                val resetSet = if (targetSlot >= 2) state.pendingResetSlots + targetSlot else state.pendingResetSlots
                state.copy(
                    instances = fixedList,
                    activeInstanceId = nextActive,
                    pendingResetSlots = resetSet
                )
            }
            syncFromSharedStore(context)
            if (!removed) return false

            val mySlot = ProcessSlotHelper.currentSlot(context)
            if (targetSlot == mySlot) {
                destroyWebViewById(id)
                ProcessSlotHelper.wipeSlotWebViewData(context, targetSlot)
            } else {
                SlotBroadcast.send(context, SlotBroadcast.CMD_CLOSE, targetSlot)
            }
            return true
        }

        ensureLoaded(context)
        if (instances.size <= 1) return false
        val meta = instances.remove(id) ?: return false

        destroyWebViewById(id)

        // ห้ามลบ Default Profile ของระบบ
        if (meta.profileName != DEFAULT_PROFILE_NAME && isMultiProfileSupported()) {
            try {
                ProfileStore.getInstance().deleteProfile(meta.profileName)
            } catch (_: Exception) {
            }
        }

        if (activeInstanceId == id) {
            val nextAwake = instances.values.firstOrNull { !it.isSleeping }
            if (nextAwake != null) {
                activeInstanceId = nextAwake.id
            } else {
                val first = instances.values.first()
                instances[first.id] = first.copy(isSleeping = false)
                activeInstanceId = first.id
            }
        }
        persist(context)
        return true
    }

    private fun destroyWebViewById(id: String) {
        val view = webViews.remove(id)
        contextWrappers.remove(id)
        initializedIds.remove(id)
        if (view != null) {
            detachFromParent(view)
            view.stopLoading()
            view.removeAllViews()
            view.destroy()
        }
    }

    private fun buildCleanMobileUserAgent(originalUa: String): String {
        return originalUa
            .replace("; wv", "")
            .replace(Regex("Version/\\d+\\.\\d+\\s*"), "")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun getOrCreateWebView(context: Context, id: String): WebView {
        ensureLoaded(context)
        val existing = webViews[id]
        if (existing != null) {
            return existing
        }

        val meta = instances[id] ?: getActiveMeta(context)
        val appContext = context.applicationContext
        val wrapper = MutableContextWrapper(appContext)
        contextWrappers[meta.id] = wrapper

        val view = WebView(wrapper)

        // บัญชี 1 ใช้ Default Profile เพื่อความเข้ากันได้สูงสุดกับ ServiceWorker/IndexedDB/Cache
        // บัญชี 2+ ใช้ Multi-Profile เพื่อแยก Cookies / Storage / Login Session ขาดจากกัน 100%
        val useCustomProfile = !isProcessIsolationMode() &&
            meta.profileName != DEFAULT_PROFILE_NAME &&
            isMultiProfileSupported()
        if (useCustomProfile) {
            try {
                val profileStore = ProfileStore.getInstance()
                val profile = profileStore.getOrCreateProfile(meta.profileName)
                WebViewCompat.setProfile(view, profile.name)
                profile.cookieManager.apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(view, true)
                }
                log(meta.name, "ใช้ Profile แยก: ${profile.name}")
            } catch (e: Exception) {
                log(meta.name, "ตั้ง Profile แยกไม่สำเร็จ: ${e.message}")
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(view, true)
                }
            }
        } else {
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(view, true)
            }
            val suffix = ProcessSlotHelper.currentDataDirSuffix(context)
            if (isProcessIsolationMode()) {
                log(meta.name, "แยก Process อิสระ (${suffix ?: "main/default"})")
            } else {
                log(meta.name, "ใช้ Default Profile")
            }
        }

        view.apply {
            // ใช้ LAYER_TYPE_NONE เพื่อให้ Android HWUI ใช้ swapchain หลักของ Chromium โดยตรง
            // (ห้ามใช้ LAYER_TYPE_HARDWARE บน WebView เพราะจะซ้อน offscreen FBO ทำให้ภาพกระพริบ/จอแดง/จอดำ)
            setLayerType(View.LAYER_TYPE_NONE, null)
            setBackgroundColor(Color.parseColor("#060911"))
            overScrollMode = View.OVER_SCROLL_NEVER

            settings.apply {
                javaScriptEnabled = true
                javaScriptCanOpenWindowsAutomatically = true
                setSupportMultipleWindows(false)
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                textZoom = 100
                allowFileAccess = false
                allowContentAccess = true
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                userAgentString = buildCleanMobileUserAgent(userAgentString)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    safeBrowsingEnabled = true
                }
            }

            // ฉีด polyfill (structuredClone ฯลฯ) ก่อนสคริปต์แรกของหน้าเว็บเสมอ
            val hasDocStartScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            if (hasDocStartScript) {
                try {
                    WebViewCompat.addDocumentStartJavaScript(
                        this,
                        COMPAT_POLYFILL_JS,
                        setOf("*")
                    )
                    log(meta.name, "เปิดใช้ Polyfill ก่อนโหลดหน้าเว็บ")
                } catch (e: Exception) {
                    log(meta.name, "addDocumentStartJavaScript ล้มเหลว: ${e.message}")
                }
            } else {
                log(meta.name, "WebView รุ่นเก่า (ใช้ fallback onPageStarted)")
            }

            // บันทึกเวอร์ชัน WebView เพื่อช่วยตรวจสอบถ้ายังพบ API ไม่รองรับ
            val chromeMatch = Regex("Chrome/([\\d.]+)").find(settings.userAgentString ?: "")
            if (chromeMatch != null) {
                cachedChromeVersion = chromeMatch.groupValues[1]
                log(meta.name, "WebView Engine: Chrome ${chromeMatch.groupValues[1]}")
            }

            isFocusable = true
            isFocusableInTouchMode = true
            keepScreenOn = false

            webViewClient = object : WebViewClient() {
                override fun onPageStarted(webView: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(webView, url, favicon)
                    // Fallback สำหรับ WebView รุ่นเก่าที่ไม่รองรับ DOCUMENT_START_SCRIPT
                    if (!hasDocStartScript) {
                        webView?.evaluateJavascript(COMPAT_POLYFILL_JS, null)
                    }
                    log(meta.name, "เริ่มโหลด: $url")
                }

                override fun onPageFinished(webView: WebView?, url: String?) {
                    super.onPageFinished(webView, url)
                    log(meta.name, "โหลดหน้าเสร็จ: $url")
                    webView?.let {
                        // ตัวแปลง CSS สำรอง (ทำงานเฉพาะ WebView เก่ากว่า Chrome 104)
                        it.evaluateJavascript(COMPAT_CSS_JS, null)
                        // ใช้ Eco Mode เฉพาะตอนที่หน้านี้ไปอยู่เบื้องหลังจริง ๆ เท่านั้น (ไม่รบกวนการโหลดตอนอยู่หน้าจอหลัก!)
                        val isBg = meta.id != activeInstanceId || FloatingBubbleService.isRunning
                        if (isBg) {
                            applyEcoToWebView(it, isBackground = true)
                        }
                    }
                }

                override fun onReceivedError(
                    webView: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(webView, request, error)
                    log(
                        meta.name,
                        "ERR ${error?.errorCode}: ${error?.description} (${request?.url})"
                    )
                }

                override fun onReceivedHttpError(
                    webView: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    super.onReceivedHttpError(webView, request, errorResponse)
                    val code = errorResponse?.statusCode ?: return
                    if (code >= 400) {
                        log(meta.name, "HTTP $code: ${request?.url}")
                    }
                }

                override fun shouldOverrideUrlLoading(
                    webView: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val scheme = request?.url?.scheme?.lowercase(Locale.US) ?: return false
                    return scheme != "http" &&
                        scheme != "https" &&
                        scheme != "about" &&
                        scheme != "blob" &&
                        scheme != "data"
                }

                override fun onRenderProcessGone(
                    webView: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    log(meta.name, "Renderer ปิดตัว (didCrash=${detail?.didCrash()})")
                    if (webView != null && webViews[meta.id] === webView) {
                        detachFromParent(webView)
                        webViews.remove(meta.id)
                        initializedIds.remove(meta.id)
                        webView.destroy()
                    }
                    return true
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    if (consoleMessage != null &&
                        consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR
                    ) {
                        log(
                            meta.name,
                            "JS: ${consoleMessage.message()} (${consoleMessage.lineNumber()})"
                        )
                    }
                    return super.onConsoleMessage(consoleMessage)
                }
            }

            if (!initializedIds.contains(meta.id)) {
                initializedIds.add(meta.id)
                loadUrl(meta.url)
            }
        }

        webViews[meta.id] = view
        return view
    }

    fun getAllAwakeWebViews(context: Context): List<Pair<WebInstanceMeta, WebView>> {
        ensureLoaded(context)
        if (isProcessIsolationMode()) {
            val myId = SlotRoutes.instanceIdForSlot(ProcessSlotHelper.currentSlot(context))
            val meta = instances[myId] ?: return emptyList()
            if (meta.isSleeping) return emptyList()
            return listOf(meta to getOrCreateWebView(context, meta.id))
        }
        return instances.values
            .filter { !it.isSleeping }
            .map { meta -> meta to getOrCreateWebView(context, meta.id) }
    }

    fun getExistingWebViewForCurrentSlot(context: Context): WebView? {
        if (isProcessIsolationMode()) {
            val myId = SlotRoutes.instanceIdForSlot(ProcessSlotHelper.currentSlot(context))
            return webViews[myId]
        }
        return webViews[activeInstanceId]
    }

    fun refreshEcoFromStore(context: Context, allInBackground: Boolean) {
        if (isProcessIsolationMode()) {
            ecoSettings = SlotStateStore.read(context, TARGET_URL).eco
        }
        applyEcoState(allInBackground = allInBackground)
    }

    fun bindAllContexts(context: Context) {
        for (wrapper in contextWrappers.values) {
            wrapper.baseContext = context
        }
    }

    fun detachFromParent(view: WebView) {
        val parent = view.parent
        if (parent is ViewGroup) {
            parent.removeView(view)
        }
    }

    fun detachAllFrom(container: ViewGroup) {
        for (view in webViews.values) {
            if (view.parent === container) {
                container.removeView(view)
            }
        }
    }

    private fun applyEcoToWebView(webView: WebView, isBackground: Boolean) {
        val s = ecoSettings
        val targetFps = if (isBackground) s.bgFps else 0
        val shouldMute = isBackground && s.muteBgAudio

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val priority = if (isBackground) {
                WebView.RENDERER_PRIORITY_BOUND
            } else {
                WebView.RENDERER_PRIORITY_IMPORTANT
            }
            webView.setRendererPriorityPolicy(priority, false)
        }

        if (isBackground && (targetFps > 0 || shouldMute)) {
            webView.evaluateJavascript(ECO_SAFE_JS, null)
            webView.evaluateJavascript(
                "if(window.__lumiSafeEcoReady && window.__lumiSetEco){window.__lumiSetEco($targetFps,$shouldMute);}",
                null
            )
        } else {
            // กลับหน้าจอหลัก: ไม่ฉีด JS เพิ่มถ้ายังไม่เคยเปิด Eco เพื่อคงความเร็วและปลอดภัยสูงสุด
            webView.evaluateJavascript(
                "if(window.__lumiSafeEcoReady && window.__lumiSetEco){window.__lumiSetEco(0,false);}",
                null
            )
        }
    }

    fun applyEcoState(allInBackground: Boolean) {
        val currentActive = activeInstanceId
        for ((id, view) in webViews) {
            val isBg = allInBackground || id != currentActive
            applyEcoToWebView(view, isBackground = isBg)
        }
    }

    fun keepAllRunning() {
        for (view in webViews.values) {
            view.visibility = View.VISIBLE
            view.onResume()
            view.resumeTimers()
        }
    }

    fun refreshSurface(id: String) {
        val view = webViews[id] ?: return
        view.setLayerType(View.LAYER_TYPE_NONE, null)
        view.setBackgroundColor(Color.parseColor("#060911"))
        view.visibility = View.VISIBLE
        view.alpha = 1f
        view.isEnabled = true
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.onResume()
        view.resumeTimers()
        applyEcoToWebView(view, isBackground = false)
        view.requestLayout()
    }

    fun notifyActiveResize() {
        webViews[activeInstanceId]?.evaluateJavascript(
            "window.dispatchEvent(new Event('resize'));",
            null
        )
    }

    fun trimMemoryCaches(includeActive: Boolean = false) {
        val currentActive = activeInstanceId
        for ((id, view) in webViews) {
            if (!includeActive && id == currentActive && !FloatingBubbleService.isRunning) {
                continue
            }
            try {
                view.clearCache(false)
            } catch (_: Exception) {
            }
        }
    }

    fun reloadActive() {
        webViews[activeInstanceId]?.reload()
    }

    fun clearCacheAndHardResetActive(context: Context) {
        ensureLoaded(context)
        val meta = instances[activeInstanceId] ?: return
        val view = webViews[meta.id] ?: return

        view.stopLoading()
        view.clearCache(true)
        view.clearHistory()
        view.clearFormData()

        if (meta.profileName != DEFAULT_PROFILE_NAME && isMultiProfileSupported()) {
            try {
                val profile = ProfileStore.getInstance().getOrCreateProfile(meta.profileName)
                profile.webStorage.deleteAllData()
                val cookieManager = profile.cookieManager
                cookieManager.removeAllCookies {
                    cookieManager.flush()
                    view.post {
                        view.loadUrl(meta.url)
                    }
                }
                return
            } catch (_: Exception) {
            }
        }

        WebStorage.getInstance().deleteAllData()
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies {
            cookieManager.flush()
            view.post {
                view.loadUrl(meta.url)
            }
        }
    }

    fun goBackIfPossible(): Boolean {
        val view = webViews[activeInstanceId] ?: return false
        return if (view.canGoBack()) {
            view.goBack()
            true
        } else {
            false
        }
    }

    fun destroyAll() {
        for (view in webViews.values) {
            detachFromParent(view)
            view.stopLoading()
            view.removeAllViews()
            view.destroy()
        }
        webViews.clear()
        contextWrappers.clear()
        initializedIds.clear()
    }
}
