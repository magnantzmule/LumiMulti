import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Code2,
  ExternalLink,
  FlaskConical,
  Maximize2,
  PictureInPicture2,
  Plus,
  RotateCw,
  ShieldAlert,
} from 'lucide-react';
import { AndroidCodeDrawer } from './components/AndroidCodeDrawer';
import { FloatingBubble } from './components/FloatingBubble';
import {
  EcoSettingsState,
  InstanceSummary,
  QuickMenu,
  RamRecommendationInfo,
  WebSourceMode,
} from './components/QuickMenu';
import { buildLiveTestHtml } from './data/liveTestHtml';

const LUMIVARA_URL = 'https://lumivaraonline.com/';
const INSTANCES_STORAGE_KEY = 'lumimulti_instances_v1';
const ECO_STORAGE_KEY = 'lumimulti_eco_v1';

interface DocumentPictureInPictureApi {
  requestWindow: (options?: { width?: number; height?: number }) => Promise<Window>;
  window?: Window | null;
}

interface LiveScriptStats {
  elapsedMs: number;
  ticks: number;
  score: number;
  token: string;
  fps: number | null;
}

interface WebInstance {
  id: string;
  name: string;
  profileKey: string;
  sourceMode: WebSourceMode;
  customUrl: string;
  reloadKey: number;
  cacheBust: number;
  sessionStart: number;
  liveStats: LiveScriptStats | null;
  noticeDismissed: boolean;
  isSleeping: boolean;
}

interface PersistedState {
  counter: number;
  activeId: string;
  items: Array<{
    id: string;
    name: string;
    profileKey: string;
    sourceMode: WebSourceMode;
    customUrl: string;
    isSleeping?: boolean;
  }>;
}

function getRamRecommendation(): RamRecommendationInfo {
  const nav = typeof navigator !== 'undefined' ? (navigator as { deviceMemory?: number }) : undefined;
  const totalRamGb = Math.max(2, Math.round(nav?.deviceMemory ?? 8));
  if (totalRamGb <= 6) return { totalRamGb, minRecommended: 2, maxRecommended: 3 };
  if (totalRamGb <= 10) return { totalRamGb, minRecommended: 4, maxRecommended: 5 };
  return { totalRamGb, minRecommended: 5, maxRecommended: 6 };
}

function loadEcoSettings(): EcoSettingsState {
  try {
    const raw = localStorage.getItem(ECO_STORAGE_KEY);
    if (raw) {
      const p = JSON.parse(raw) as Partial<EcoSettingsState>;
      return {
        bgFps: typeof p.bgFps === 'number' ? p.bgFps : 5,
        halfResBg: typeof p.halfResBg === 'boolean' ? p.halfResBg : true,
        muteBgAudio: typeof p.muteBgAudio === 'boolean' ? p.muteBgAudio : true,
        wakeLockEnabled: typeof p.wakeLockEnabled === 'boolean' ? p.wakeLockEnabled : true,
      };
    }
  } catch {
    // ignore
  }
  return { bgFps: 5, halfResBg: true, muteBgAudio: true, wakeLockEnabled: true };
}

function formatDuration(ms: number): string {
  const totalSeconds = Math.max(0, Math.floor(ms / 1000));
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  if (hours > 0) {
    return `${String(hours).padStart(2, '0')}:${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;
  }
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;
}

function loadInitialInstances(): {
  instances: WebInstance[];
  activeId: string;
  counter: number;
} {
  const now = Date.now();
  try {
    const raw = localStorage.getItem(INSTANCES_STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw) as Partial<PersistedState>;
      if (Array.isArray(parsed.items) && parsed.items.length > 0) {
        const items: WebInstance[] = parsed.items
          .map((item, idx) => ({
            order: idx,
            inst: {
              id: item.id || `inst_${idx + 1}`,
              name: item.name || `บัญชี ${idx + 1}`,
              profileKey: item.profileKey || `lumi_profile_${idx + 1}`,
              sourceMode:
                item.sourceMode === 'live-test' || item.sourceMode === 'custom'
                  ? item.sourceMode
                  : ('lumivara' as WebSourceMode),
              customUrl: item.customUrl || LUMIVARA_URL,
              reloadKey: 1,
              cacheBust: 0,
              sessionStart: now,
              liveStats: null,
              noticeDismissed: item.sourceMode !== 'lumivara',
              isSleeping: false,
            },
          }))
          .sort((a, b) => {
            const numA = parseInt(a.inst.id.replace('inst_', ''), 10);
            const numB = parseInt(b.inst.id.replace('inst_', ''), 10);
            const validA = Number.isFinite(numA) ? numA : Number.MAX_SAFE_INTEGER;
            const validB = Number.isFinite(numB) ? numB : Number.MAX_SAFE_INTEGER;
            return validA !== validB ? validA - validB : a.order - b.order;
          })
          .map((entry) => entry.inst);

        const maxSavedNum = items.reduce((max, inst) => {
          const n = parseInt(inst.id.replace('inst_', ''), 10);
          return Number.isFinite(n) && n > max ? n : max;
        }, 1);

        return {
          instances: items,
          activeId: items[0].id,
          counter: Math.max(parsed.counter ?? maxSavedNum, maxSavedNum, items.length),
        };
      }
    }
  } catch {
    // ignore storage errors
  }

  return {
    instances: [
      {
        id: 'inst_1',
        name: 'บัญชี 1',
        profileKey: 'lumi_profile_1',
        sourceMode: 'lumivara',
        customUrl: LUMIVARA_URL,
        reloadKey: 1,
        cacheBust: 0,
        sessionStart: now,
        liveStats: null,
        noticeDismissed: false,
        isSleeping: false,
      },
    ],
    activeId: 'inst_1',
    counter: 1,
  };
}

export default function App() {
  const initial = useMemo(() => loadInitialInstances(), []);
  const ramInfo = useMemo(() => getRamRecommendation(), []);

  const [instances, setInstances] = useState<WebInstance[]>(initial.instances);
  const [activeInstanceId, setActiveInstanceId] = useState<string>(initial.activeId);
  const [ecoSettings, setEcoSettings] = useState<EcoSettingsState>(() => loadEcoSettings());
  const counterRef = useRef<number>(initial.counter);

  const [minimized, setMinimized] = useState<boolean>(false);
  const [miniPreview, setMiniPreview] = useState<boolean>(true);
  const [androidDrawerOpen, setAndroidDrawerOpen] = useState<boolean>(false);
  const [backdropFailed, setBackdropFailed] = useState<boolean>(false);
  const [toastMessage, setToastMessage] = useState<string | null>(null);
  const [now, setNow] = useState<number>(() => Date.now());
  const [pipActive, setPipActive] = useState<boolean>(false);

  const pipWindowRef = useRef<Window | null>(null);
  const iframeRefs = useRef<Map<string, HTMLIFrameElement>>(new Map());
  const wakeLockRef = useRef<{ release: () => Promise<void> } | null>(null);

  const activeInstance = useMemo(
    () => instances.find((i) => i.id === activeInstanceId) ?? instances[0],
    [instances, activeInstanceId]
  );

  // Persist instance list metadata
  useEffect(() => {
    try {
      const payload: PersistedState = {
        counter: counterRef.current,
        activeId: activeInstanceId,
        items: instances.map((i) => ({
          id: i.id,
          name: i.name,
          profileKey: i.profileKey,
          sourceMode: i.sourceMode,
          customUrl: i.customUrl,
          isSleeping: i.isSleeping,
        })),
      };
      localStorage.setItem(INSTANCES_STORAGE_KEY, JSON.stringify(payload));
    } catch {
      // ignore storage errors
    }
  }, [instances, activeInstanceId]);

  useEffect(() => {
    try {
      localStorage.setItem(ECO_STORAGE_KEY, JSON.stringify(ecoSettings));
    } catch {
      // ignore
    }
  }, [ecoSettings]);

  // Real browser Screen Wake Lock when supported and enabled
  useEffect(() => {
    let cancelled = false;
    const syncWakeLock = async () => {
      const nav = navigator as unknown as {
        wakeLock?: { request: (type: 'screen') => Promise<{ release: () => Promise<void> }> };
      };
      if (!ecoSettings.wakeLockEnabled) {
        if (wakeLockRef.current) {
          await wakeLockRef.current.release().catch(() => {});
          wakeLockRef.current = null;
        }
        return;
      }
      if (nav.wakeLock && !wakeLockRef.current && document.visibilityState === 'visible') {
        try {
          const sentinel = await nav.wakeLock.request('screen');
          if (cancelled) {
            await sentinel.release().catch(() => {});
          } else {
            wakeLockRef.current = sentinel;
          }
        } catch {
          // unsupported or denied in iframe
        }
      }
    };
    void syncWakeLock();
    return () => {
      cancelled = true;
    };
  }, [ecoSettings.wakeLockEnabled]);

  // Push Eco settings (FPS throttle, 0.5x canvas res, mute audio) to every live-test iframe
  useEffect(() => {
    instances.forEach((inst) => {
      if (inst.isSleeping || inst.sourceMode !== 'live-test') return;
      const iframe = iframeRefs.current.get(inst.id);
      if (!iframe?.contentWindow) return;
      const isBg = minimized || inst.id !== activeInstance.id;
      iframe.contentWindow.postMessage(
        {
          type: 'lumi-set-eco',
          bgFps: isBg ? ecoSettings.bgFps : 0,
          halfRes: isBg && ecoSettings.halfResBg,
          muteAudio: isBg && ecoSettings.muteBgAudio,
        },
        '*'
      );
    });
  }, [instances, activeInstance.id, minimized, ecoSettings]);

  // Cache live-test HTML per instance so iframe srcDoc stays referentially stable
  const liveTestHtmlMapRef = useRef<Map<string, string>>(new Map());
  const getLiveTestHtml = useCallback((inst: WebInstance) => {
    const cacheKey = `${inst.id}:${inst.profileKey}:${inst.name}`;
    const existing = liveTestHtmlMapRef.current.get(cacheKey);
    if (existing) return existing;
    const html = buildLiveTestHtml(inst.id, inst.name, inst.profileKey);
    liveTestHtmlMapRef.current.set(cacheKey, html);
    return html;
  }, []);

  const pipSupported = useMemo(() => {
    if (typeof window === 'undefined') return false;
    return 'documentPictureInPicture' in window;
  }, []);

  useEffect(() => {
    const timer = window.setInterval(() => {
      setNow(Date.now());
    }, 1000);
    return () => window.clearInterval(timer);
  }, []);

  // Track independent background ticks & FPS from each live-test instance
  useEffect(() => {
    const handleMessage = (event: MessageEvent) => {
      const data = event.data as Partial<LiveScriptStats> & {
        type?: string;
        instanceId?: string;
      };
      if (
        data &&
        data.type === 'webview-live-tick' &&
        typeof data.ticks === 'number' &&
        typeof data.instanceId === 'string'
      ) {
        setInstances((prev) =>
          prev.map((inst) =>
            inst.id === data.instanceId
              ? {
                  ...inst,
                  liveStats: {
                    elapsedMs: data.elapsedMs ?? 0,
                    ticks: data.ticks as number,
                    score: data.score ?? 0,
                    token: data.token ?? '—',
                    fps: typeof data.fps === 'number' ? data.fps : null,
                  },
                }
              : inst
          )
        );
      }
    };
    window.addEventListener('message', handleMessage);
    return () => window.removeEventListener('message', handleMessage);
  }, []);

  // Alt+M shortcut to toggle minimized bubble mode
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.altKey && (e.key === 'm' || e.key === 'M')) {
        e.preventDefault();
        setMinimized((prev) => !prev);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);

  const showToast = useCallback((msg: string) => {
    setToastMessage(msg);
    window.setTimeout(() => {
      setToastMessage((prev) => (prev === msg ? null : prev));
    }, 2600);
  }, []);

  const activeElapsedText = formatDuration(now - activeInstance.sessionStart);
  const awakeCount = useMemo(
    () => instances.filter((i) => !i.isSleeping).length,
    [instances]
  );

  const instanceSummaries: InstanceSummary[] = useMemo(
    () =>
      instances.map((inst) => ({
        id: inst.id,
        name: inst.name,
        sourceMode: inst.sourceMode,
        elapsedText: formatDuration(now - inst.sessionStart),
        ticks: inst.sourceMode === 'live-test' && inst.liveStats ? inst.liveStats.ticks : null,
        fps: inst.sourceMode === 'live-test' && inst.liveStats ? inst.liveStats.fps : null,
        isSleeping: inst.isSleeping,
      })),
    [instances, now]
  );

  // Sync live stats into Document PiP window if open
  useEffect(() => {
    const pipWin = pipWindowRef.current;
    if (!pipWin || pipWin.closed) return;
    const timerEl = pipWin.document.getElementById('pip-elapsed');
    const infoEl = pipWin.document.getElementById('pip-info');
    if (timerEl) timerEl.textContent = activeElapsedText;
    if (infoEl) {
      const fpsTag = ecoSettings.bgFps > 0 ? `Eco ${ecoSettings.bgFps}fps` : 'Full FPS';
      infoEl.textContent = `${awakeCount} จอรัน · ${fpsTag}`;
    }
  }, [activeElapsedText, awakeCount, ecoSettings.bgFps]);

  const handleTogglePip = useCallback(async () => {
    const api = (window as unknown as { documentPictureInPicture?: DocumentPictureInPictureApi })
      .documentPictureInPicture;
    if (!api) return;

    if (pipWindowRef.current && !pipWindowRef.current.closed) {
      pipWindowRef.current.close();
      pipWindowRef.current = null;
      setPipActive(false);
      return;
    }

    try {
      const pipWin = await api.requestWindow({ width: 290, height: 150 });
      pipWindowRef.current = pipWin;
      setPipActive(true);

      pipWin.document.body.style.margin = '0';
      pipWin.document.body.style.background = '#080e1c';
      pipWin.document.body.style.color = '#f1f5f9';
      pipWin.document.body.style.fontFamily =
        '"Plus Jakarta Sans", "Noto Sans Thai", system-ui, sans-serif';
      pipWin.document.body.style.display = 'flex';
      pipWin.document.body.style.flexDirection = 'column';
      pipWin.document.body.style.justifyContent = 'space-between';
      pipWin.document.body.style.padding = '16px';
      pipWin.document.body.style.boxSizing = 'border-box';
      pipWin.document.body.style.height = '100vh';

      const top = pipWin.document.createElement('div');
      const title = pipWin.document.createElement('div');
      title.textContent = 'LumiMulti';
      title.style.fontSize = '12px';
      title.style.color = '#7dd3fc';

      const elapsed = pipWin.document.createElement('div');
      elapsed.id = 'pip-elapsed';
      elapsed.textContent = activeElapsedText;
      elapsed.style.fontSize = '24px';
      elapsed.style.fontWeight = '600';
      elapsed.style.fontFamily = 'ui-monospace, SFMono-Regular, monospace';
      elapsed.style.marginTop = '2px';

      const info = pipWin.document.createElement('div');
      info.id = 'pip-info';
      info.textContent = `${awakeCount} จอรัน · ไม่รีโหลด`;
      info.style.fontSize = '11px';
      info.style.color = '#94a3b8';
      info.style.marginTop = '4px';

      top.append(title, elapsed, info);

      const btn = pipWin.document.createElement('button');
      btn.textContent = 'ขยายเต็มจอ';
      btn.style.height = '38px';
      btn.style.borderRadius = '10px';
      btn.style.border = 'none';
      btn.style.background = '#2563eb';
      btn.style.color = '#ffffff';
      btn.style.fontSize = '13px';
      btn.style.fontWeight = '500';
      btn.style.cursor = 'pointer';
      btn.addEventListener('click', () => {
        setMinimized(false);
        window.focus();
      });

      pipWin.document.body.append(top, btn);
      pipWin.addEventListener('pagehide', () => {
        pipWindowRef.current = null;
        setPipActive(false);
      });
    } catch {
      setPipActive(false);
    }
  }, [activeElapsedText, awakeCount]);

  const handleUpdateEco = useCallback(
    (patch: Partial<EcoSettingsState>) => {
      setEcoSettings((prev) => {
        const next = { ...prev, ...patch };
        if (patch.bgFps !== undefined) {
          showToast(
            patch.bgFps > 0
              ? `ตั้งค่าจอเบื้องหลังเป็น ${patch.bgFps} FPS แล้ว`
              : 'ตั้งค่าจอเบื้องหลังเป็น Full FPS แล้ว'
          );
        } else if (patch.halfResBg !== undefined) {
          showToast(
            patch.halfResBg
              ? 'เปิดลดความละเอียดจอเบื้องหลัง 0.5x'
              : 'ปิดลดความละเอียดจอเบื้องหลัง'
          );
        } else if (patch.muteBgAudio !== undefined) {
          showToast(
            patch.muteBgAudio
              ? 'ปิดเสียงอัตโนมัติในจอที่ไม่ได้ดู'
              : 'เปิดเสียงทุกจอพร้อมกัน'
          );
        } else if (patch.wakeLockEnabled !== undefined) {
          showToast(patch.wakeLockEnabled ? 'เปิด WakeLock กันหลับ' : 'ปิด WakeLock แล้ว');
        }
        return next;
      });
    },
    [showToast]
  );

  const handleAddInstance = useCallback(
    (mode: WebSourceMode = 'lumivara') => {
      counterRef.current += 1;
      const num = counterRef.current;
      const newInst: WebInstance = {
        id: `inst_${num}`,
        name: `บัญชี ${num}`,
        profileKey: `lumi_profile_${num}`,
        sourceMode: mode,
        customUrl: LUMIVARA_URL,
        reloadKey: 1,
        cacheBust: 0,
        sessionStart: Date.now(),
        liveStats: null,
        noticeDismissed: mode !== 'lumivara',
        isSleeping: false,
      };
      setInstances((prev) => [...prev, newInst]);
      setActiveInstanceId(newInst.id);
      setMinimized(false);
      if (awakeCount + 1 > ramInfo.maxRecommended) {
        showToast(
          `เพิ่ม ${newInst.name} แล้ว · เกินแนะนำ (${ramInfo.maxRecommended} จอสำหรับ RAM ${ramInfo.totalRamGb}GB)`
        );
      } else {
        showToast(
          mode === 'live-test'
            ? `เพิ่ม ${newInst.name} (โหมดทดสอบ Eco & แยกเซสชัน)`
            : `เพิ่ม ${newInst.name} แล้ว · แยกเซสชันบน APK จริง`
        );
      }
    },
    [awakeCount, ramInfo.maxRecommended, ramInfo.totalRamGb, showToast]
  );

  const handleSwitchInstance = useCallback(
    (id: string) => {
      const target = instances.find((i) => i.id === id);
      if (!target) return;
      if (target.isSleeping) {
        setInstances((prev) =>
          prev.map((i) =>
            i.id === id
              ? { ...i, isSleeping: false, sessionStart: Date.now(), liveStats: null }
              : i
          )
        );
        setActiveInstanceId(id);
        showToast(`ปลุก ${target.name} แล้ว (ยังจำเซสชันเดิม)`);
        return;
      }
      setActiveInstanceId(id);
      showToast(`สลับไปยัง ${target.name} (บัญชีอื่นยังรันแบบ Eco)`);
    },
    [instances, showToast]
  );

  const handleRenameInstance = useCallback(
    (id: string, newName: string) => {
      const trimmed = newName.trim();
      if (!trimmed) return;
      setInstances((prev) =>
        prev.map((i) => (i.id === id ? { ...i, name: trimmed } : i))
      );
      showToast(`เปลี่ยนชื่อเป็น "${trimmed}" แล้ว`);
    },
    [showToast]
  );

  const handleRemoveInstance = useCallback(
    (id: string) => {
      setInstances((prev) => {
        if (prev.length <= 1) return prev;
        const removed = prev.find((i) => i.id === id);
        const next = prev.filter((i) => i.id !== id);
        iframeRefs.current.delete(id);
        if (activeInstanceId === id) {
          const nextAwake = next.find((i) => !i.isSleeping);
          if (nextAwake) {
            setActiveInstanceId(nextAwake.id);
          } else {
            next[0] = { ...next[0], isSleeping: false };
            setActiveInstanceId(next[0].id);
          }
        }
        if (removed) {
          try {
            localStorage.removeItem(`lumimulti_test_session_${removed.profileKey}`);
          } catch {
            // ignore
          }
          showToast(`ปิด ${removed.name} แล้ว`);
        }
        return next;
      });
    },
    [activeInstanceId, showToast]
  );

  const handleReloadActive = useCallback(() => {
    setInstances((prev) =>
      prev.map((inst) =>
        inst.id === activeInstance.id
          ? {
              ...inst,
              reloadKey: inst.reloadKey + 1,
              sessionStart: Date.now(),
              liveStats: null,
            }
          : inst
      )
    );
    showToast(`กำลังรีเฟรช ${activeInstance.name}...`);
  }, [activeInstance.id, activeInstance.name, showToast]);

  const handleHardResetActive = useCallback(() => {
    try {
      localStorage.removeItem(`lumimulti_test_session_${activeInstance.profileKey}`);
    } catch {
      // ignore
    }
    setInstances((prev) =>
      prev.map((inst) =>
        inst.id === activeInstance.id
          ? {
              ...inst,
              cacheBust: Date.now(),
              reloadKey: inst.reloadKey + 1,
              sessionStart: Date.now(),
              liveStats: null,
            }
          : inst
      )
    );
    showToast(`ล้างแคชเฉพาะ ${activeInstance.name} แล้ว`);
  }, [activeInstance.id, activeInstance.name, activeInstance.profileKey, showToast]);

  const handleSelectMode = useCallback(
    (nextMode: WebSourceMode, nextCustomUrl?: string) => {
      setInstances((prev) =>
        prev.map((inst) => {
          if (inst.id !== activeInstance.id) return inst;
          return {
            ...inst,
            sourceMode: nextMode,
            customUrl:
              nextMode === 'lumivara'
                ? LUMIVARA_URL
                : nextMode === 'custom' && nextCustomUrl
                  ? nextCustomUrl
                  : inst.customUrl,
            noticeDismissed: nextMode !== 'lumivara',
            reloadKey: inst.reloadKey + 1,
            sessionStart: Date.now(),
            liveStats: null,
          };
        })
      );
    },
    [activeInstance.id]
  );

  const dismissNoticeForActive = useCallback(() => {
    setInstances((prev) =>
      prev.map((inst) =>
        inst.id === activeInstance.id ? { ...inst, noticeDismissed: true } : inst
      )
    );
  }, [activeInstance.id]);

  const getInstanceUrl = (inst: WebInstance) => {
    const base = inst.sourceMode === 'lumivara' ? LUMIVARA_URL : inst.customUrl;
    if (!inst.cacheBust) return base;
    try {
      const u = new URL(base);
      u.searchParams.set('_cb', String(inst.cacheBust));
      return u.toString();
    } catch {
      return base;
    }
  };

  const activeBaseUrl =
    activeInstance.sourceMode === 'lumivara' ? LUMIVARA_URL : activeInstance.customUrl;
  const showFramingNotice =
    activeInstance.sourceMode === 'lumivara' && !activeInstance.noticeDismissed && !minimized;

  return (
    <div className="relative w-screen h-screen overflow-hidden bg-[#060911]">
      {/* Background workspace visible when minimized to Floating Bubble */}
      <div
        className={`fixed inset-0 z-[15] flex flex-col items-center justify-center p-6 transition-opacity duration-200 ${
          minimized ? 'opacity-100 pointer-events-auto' : 'opacity-0 pointer-events-none'
        }`}
        aria-hidden={!minimized}
      >
        {!backdropFailed ? (
          <img
            src="/src/assets/images/minimized_backdrop_1797840030134.jpg"
            alt=""
            referrerPolicy="no-referrer"
            onError={() => setBackdropFailed(true)}
            className="absolute inset-0 w-full h-full object-cover opacity-50"
          />
        ) : (
          <div className="absolute inset-0 bg-gradient-to-b from-[#070d1c] via-[#060a14] to-[#0a1428]" />
        )}
        <div className="absolute inset-0 bg-gradient-to-t from-[#060911]/92 via-[#060911]/55 to-[#060911]/78" />

        <div className="relative z-10 max-w-xl w-full text-center flex flex-col items-center">
          <div className="flex items-center gap-2.5 mb-3">
            <img
              src="/assets/android-icons/mipmap-xxxhdpi/ic_launcher_round.png"
              alt="LumiMulti"
              className="h-9 w-9 rounded-full border border-sky-300/60"
            />
            <span className="text-xs text-sky-300 tracking-wide">
              LumiMulti · โหมด Eco {ecoSettings.bgFps > 0 ? `${ecoSettings.bgFps}fps` : 'Full'} (
              {awakeCount}/{instances.length} จอ)
            </span>
          </div>
          <h1 className="text-2xl sm:text-3xl font-semibold text-slate-50 tracking-tight [text-wrap:balance]">
            ทุก Instance ที่เปิดยังทำงานเบื้องหลังต่อเนื่อง
          </h1>
          <p className="text-sm text-slate-300 leading-relaxed mt-2.5 max-w-md">
            ลากไอคอน LumiMulti ไปวางตรงไหนก็ได้ หรือแตะหนึ่งครั้งเพื่อกลับเข้าสู่หน้าจอเกมเต็มจอ
          </p>

          <div className="mt-6 w-full rounded-2xl bg-[#0a1222]/85 backdrop-blur-md border border-white/10 divide-y divide-white/10 text-left overflow-hidden">
            {instances.map((inst) => {
              const isActive = inst.id === activeInstance.id && !inst.isSleeping;
              return (
                <button
                  key={inst.id}
                  type="button"
                  onClick={() => {
                    handleSwitchInstance(inst.id);
                    setMinimized(false);
                  }}
                  className="w-full px-4 py-3 flex items-center justify-between gap-3 hover:bg-white/5 transition-colors cursor-pointer"
                >
                  <div className="flex items-center gap-2.5 min-w-0">
                    <span
                      className={`h-2.5 w-2.5 rounded-full shrink-0 ${
                        inst.isSleeping
                          ? 'bg-slate-500'
                          : isActive
                            ? 'bg-sky-400'
                            : 'bg-emerald-400'
                      }`}
                    />
                    <div className="min-w-0">
                      <div className="text-sm font-medium text-slate-100 truncate">
                        {inst.name}{' '}
                        {inst.isSleeping ? (
                          <span className="text-xs text-amber-200/90 font-normal ml-1">
                            (พัก RAM)
                          </span>
                        ) : isActive ? (
                          <span className="text-xs text-sky-300 font-normal ml-1">
                            (จอล่าสุด)
                          </span>
                        ) : null}
                      </div>
                      <div className="text-[11px] text-slate-400 truncate font-mono">
                        {inst.isSleeping
                          ? 'คืน RAM แล้ว · แตะเพื่อปลุกด้วย Login เดิม'
                          : inst.sourceMode === 'live-test'
                            ? `Token ${inst.liveStats?.token ?? '…'} · รอบ #${inst.liveStats?.ticks ?? 0} · ${inst.liveStats?.fps ?? '--'} fps`
                            : inst.sourceMode === 'lumivara'
                              ? 'lumivaraonline.com'
                              : inst.customUrl}
                      </div>
                    </div>
                  </div>
                  <div className="flex items-center gap-3 shrink-0">
                    <span className="font-mono text-xs tabular-nums text-slate-200">
                      {inst.isSleeping ? '—' : formatDuration(now - inst.sessionStart)}
                    </span>
                    <Maximize2 className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                  </div>
                </button>
              );
            })}
          </div>

          <div className="mt-6 flex flex-wrap items-center justify-center gap-3">
            <button
              type="button"
              onClick={() => setMinimized(false)}
              className="min-h-[44px] px-5 rounded-xl bg-blue-600 hover:bg-blue-500 text-white text-sm font-medium flex items-center gap-2 transition-colors cursor-pointer whitespace-nowrap shadow-lg shadow-blue-950/50"
            >
              <Maximize2 className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>ขยาย {activeInstance.name}</span>
            </button>

            <button
              type="button"
              onClick={() => handleAddInstance('live-test')}
              className="min-h-[44px] px-4 rounded-xl bg-slate-900/80 hover:bg-slate-800 border border-slate-700/80 text-slate-100 text-sm font-medium flex items-center gap-2 transition-colors cursor-pointer whitespace-nowrap"
            >
              <Plus className="h-4 w-4 text-sky-300 shrink-0" aria-hidden="true" />
              <span>เพิ่มจอทดสอบ</span>
            </button>

            <button
              type="button"
              onClick={() => setMiniPreview((v) => !v)}
              className="min-h-[44px] px-4 rounded-xl bg-slate-900/80 hover:bg-slate-800 border border-slate-700/80 text-slate-100 text-sm font-medium flex items-center gap-2 transition-colors cursor-pointer whitespace-nowrap"
            >
              <PictureInPicture2 className="h-4 w-4 text-slate-300 shrink-0" aria-hidden="true" />
              <span>{miniPreview ? 'ซ่อนหน้าต่างย่อสด' : 'แสดงหน้าต่างย่อสด'}</span>
            </button>

            <button
              type="button"
              onClick={() => setAndroidDrawerOpen(true)}
              className="min-h-[44px] px-4 rounded-xl bg-slate-900/80 hover:bg-slate-800 border border-slate-700/80 text-slate-100 text-sm font-medium flex items-center gap-2 transition-colors cursor-pointer whitespace-nowrap"
            >
              <Code2 className="h-4 w-4 text-sky-400 shrink-0" aria-hidden="true" />
              <span>โค้ด Android APK</span>
            </button>
          </div>
        </div>
      </div>

      {/* Solid curtain separating background instances (z-0) from active instance (z-10) */}
      <div
        className="fixed inset-0 bg-[#060911] pointer-events-none"
        style={{ zIndex: 5 }}
        aria-hidden="true"
      />

      {/* Awake instances stay permanently mounted — sleeping instances are unmounted to free RAM */}
      {instances
        .filter((inst) => !inst.isSleeping)
        .map((inst) => {
          const isActive = inst.id === activeInstance.id;
          let frameStyle: React.CSSProperties;

          if (!isActive) {
            frameStyle = {
              position: 'fixed',
              inset: 0,
              width: ecoSettings.halfResBg ? '50vw' : '100vw',
              height: ecoSettings.halfResBg ? '50vh' : '100vh',
              transform: 'scale(1)',
              opacity: 1,
              zIndex: 0,
              pointerEvents: 'none',
            };
          } else if (minimized) {
            frameStyle = miniPreview
              ? {
                  position: 'fixed',
                  left: '16px',
                  bottom: '16px',
                  width: '100vw',
                  height: '100vh',
                  transformOrigin: 'bottom left',
                  transform: 'scale(0.28)',
                  borderRadius: '44px',
                  overflow: 'hidden',
                  boxShadow:
                    '0 24px 80px rgba(0, 0, 0, 0.8), 0 0 0 4px rgba(56, 189, 248, 0.55)',
                  opacity: 1,
                  zIndex: 30,
                  pointerEvents: 'none',
                  transition: 'transform 260ms cubic-bezier(0.16, 1, 0.3, 1), opacity 200ms ease',
                }
              : {
                  position: 'fixed',
                  inset: 0,
                  width: ecoSettings.halfResBg ? '50vw' : '100vw',
                  height: ecoSettings.halfResBg ? '50vh' : '100vh',
                  transformOrigin: 'center center',
                  transform: 'scale(0.96)',
                  opacity: 0,
                  zIndex: 0,
                  pointerEvents: 'none',
                  transition: 'transform 200ms ease, opacity 180ms ease',
                };
          } else {
            frameStyle = {
              position: 'fixed',
              inset: 0,
              width: '100vw',
              height: '100vh',
              transformOrigin: 'bottom left',
              transform: 'scale(1)',
              opacity: 1,
              zIndex: 10,
              pointerEvents: 'auto',
              transition: 'transform 260ms cubic-bezier(0.16, 1, 0.3, 1), opacity 200ms ease',
            };
          }

          return (
            <div key={inst.id} style={frameStyle} aria-label={`WebView ${inst.name}`}>
              <iframe
                ref={(el) => {
                  if (el) iframeRefs.current.set(inst.id, el);
                  else iframeRefs.current.delete(inst.id);
                }}
                key={`${inst.id}-${inst.reloadKey}`}
                id={`persistent-webview-${inst.id}`}
                title={`LumiMulti ${inst.name}`}
                src={inst.sourceMode === 'live-test' ? undefined : getInstanceUrl(inst)}
                srcDoc={inst.sourceMode === 'live-test' ? getLiveTestHtml(inst) : undefined}
                onLoad={() => {
                  if (inst.sourceMode !== 'live-test') return;
                  const iframe = iframeRefs.current.get(inst.id);
                  if (!iframe?.contentWindow) return;
                  const isBg = minimized || inst.id !== activeInstance.id;
                  iframe.contentWindow.postMessage(
                    {
                      type: 'lumi-set-eco',
                      bgFps: isBg ? ecoSettings.bgFps : 0,
                      halfRes: isBg && ecoSettings.halfResBg,
                      muteAudio: isBg && ecoSettings.muteBgAudio,
                    },
                    '*'
                  );
                }}
                allow="autoplay; fullscreen; gamepad; clipboard-read; clipboard-write"
                className="w-full h-full border-0 bg-[#060911]"
              />
            </div>
          );
        })}

      {minimized && miniPreview && (
        <button
          type="button"
          onClick={() => setMinimized(false)}
          aria-label="แตะหน้าต่างย่อเพื่อขยาย WebView เต็มจอ"
          title="แตะเพื่อขยายกลับเต็มจอ"
          style={{
            position: 'fixed',
            left: '16px',
            bottom: '16px',
            width: '28vw',
            height: '28vh',
            zIndex: 35,
          }}
          className="rounded-xl bg-transparent cursor-pointer focus-visible:outline-2 focus-visible:outline-sky-400"
        />
      )}

      {showFramingNotice && (
        <div className="fixed inset-0 z-20 flex items-center justify-center p-5 bg-[#060911]/82 backdrop-blur-md">
          <div className="max-w-lg w-full rounded-2xl bg-[#0b1222]/96 border border-slate-700/70 p-6 sm:p-7 shadow-[0_28px_70px_rgba(0,0,0,0.65)]">
            <div className="flex items-start gap-3">
              <img
                src="/assets/android-icons/mipmap-xxxhdpi/ic_launcher_round.png"
                alt="LumiMulti"
                className="h-11 w-11 rounded-full shrink-0 border border-sky-400/50 mt-0.5"
              />
              <div className="min-w-0">
                <h1 className="text-lg sm:text-xl font-semibold text-slate-50 leading-snug">
                  LumiMulti · lumivaraonline.com
                </h1>
                <p className="text-sm text-slate-300 leading-relaxed mt-2">
                  ในเบราว์เซอร์ เว็บเกมอาจจำกัดการฝังใน iframe และใช้คุกกี้ร่วมกัน แต่เมื่อติดตั้ง{' '}
                  <strong className="font-medium text-white">Android APK (LumiMulti)</strong>{' '}
                  จะเปิด <span className="font-mono text-xs text-sky-300">lumivaraonline.com</span>{' '}
                  เต็มจอได้ทันที พร้อมแยก Login Session ขาดจากกันทุก Instance และโหมดประหยัด{' '}
                  <span className="font-mono text-xs text-slate-100">CPU / GPU / RAM</span> ครบชุด
                </p>
              </div>
            </div>

            <div className="mt-4 flex items-center gap-2 rounded-xl bg-sky-500/10 border border-sky-400/25 px-3.5 py-2.5 text-xs text-sky-200">
              <ShieldAlert className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>
                กดปุ่มลอย LumiMulti มุมขวาเพื่อตั้งค่า <strong>FPS จอเบื้องหลัง</strong>,{' '}
                <strong>0.5x</strong>, <strong>ปิดเสียง</strong>, <strong>WakeLock</strong> และ{' '}
                <strong>พัก RAM</strong>
              </span>
            </div>

            <div className="mt-5 flex flex-col gap-2.5">
              <a
                href={LUMIVARA_URL}
                target="_blank"
                rel="noopener noreferrer"
                className="w-full min-h-[46px] px-4 rounded-xl bg-blue-600 hover:bg-blue-500 text-white text-sm font-medium flex items-center justify-center gap-2 transition-colors whitespace-nowrap"
              >
                <ExternalLink className="h-4 w-4 shrink-0" aria-hidden="true" />
                <span>เปิด Lumivara Online ในแท็บใหม่</span>
              </a>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                <button
                  type="button"
                  onClick={() => handleSelectMode('live-test')}
                  className="min-h-[44px] px-4 rounded-xl bg-slate-800/90 hover:bg-slate-700/90 border border-slate-700/80 text-slate-100 text-sm font-medium flex items-center justify-center gap-2 transition-colors cursor-pointer whitespace-nowrap"
                >
                  <FlaskConical className="h-4 w-4 text-sky-300 shrink-0" aria-hidden="true" />
                  <span>ทดสอบ Eco & Multi-Instance</span>
                </button>

                <button
                  type="button"
                  onClick={() => setAndroidDrawerOpen(true)}
                  className="min-h-[44px] px-4 rounded-xl bg-slate-800/90 hover:bg-slate-700/90 border border-slate-700/80 text-slate-100 text-sm font-medium flex items-center justify-center gap-2 transition-colors cursor-pointer whitespace-nowrap"
                >
                  <Code2 className="h-4 w-4 text-sky-300 shrink-0" aria-hidden="true" />
                  <span>โหลดโค้ด Android APK</span>
                </button>
              </div>

              <div className="pt-2 flex items-center justify-between gap-2 text-xs text-slate-400">
                <button
                  type="button"
                  onClick={dismissNoticeForActive}
                  className="min-h-[36px] hover:text-slate-200 underline underline-offset-4 cursor-pointer whitespace-nowrap"
                >
                  ซ่อนข้อความเพื่อดู iframe ตรง
                </button>
                <button
                  type="button"
                  onClick={handleReloadActive}
                  className="min-h-[36px] flex items-center gap-1.5 hover:text-slate-200 cursor-pointer whitespace-nowrap"
                >
                  <RotateCw className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>ลองโหลดใหม่</span>
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {!minimized && (
        <QuickMenu
          instances={instanceSummaries}
          activeInstanceId={activeInstance.id}
          mode={activeInstance.sourceMode}
          currentUrl={activeBaseUrl}
          elapsedText={activeElapsedText}
          mountCount={activeInstance.reloadKey}
          ecoSettings={ecoSettings}
          ramInfo={ramInfo}
          onUpdateEco={handleUpdateEco}
          onAddInstance={handleAddInstance}
          onSwitchInstance={handleSwitchInstance}
          onRenameInstance={handleRenameInstance}
          onRemoveInstance={handleRemoveInstance}
          onMinimize={() => setMinimized(true)}
          onReload={handleReloadActive}
          onHardReset={handleHardResetActive}
          onSelectMode={handleSelectMode}
          onOpenAndroidCode={() => setAndroidDrawerOpen(true)}
        />
      )}

      {toastMessage && (
        <div
          role="status"
          className="fixed bottom-6 left-1/2 -translate-x-1/2 z-[60] px-4 py-2.5 rounded-xl bg-slate-950/92 backdrop-blur-md border border-slate-700/80 text-xs sm:text-sm text-slate-100 shadow-2xl whitespace-nowrap"
        >
          {toastMessage}
        </div>
      )}

      {minimized && (
        <FloatingBubble
          instances={instanceSummaries}
          activeInstanceId={activeInstance.id}
          elapsedText={activeElapsedText}
          liveTickCount={
            activeInstance.sourceMode === 'live-test' && activeInstance.liveStats
              ? activeInstance.liveStats.ticks
              : null
          }
          miniPreview={miniPreview}
          pipSupported={pipSupported}
          pipActive={pipActive}
          onRestore={() => setMinimized(false)}
          onSwitchInstance={handleSwitchInstance}
          onToggleMiniPreview={() => setMiniPreview((v) => !v)}
          onTogglePip={handleTogglePip}
          onReload={handleReloadActive}
          onOpenAndroidCode={() => setAndroidDrawerOpen(true)}
        />
      )}

      <AndroidCodeDrawer open={androidDrawerOpen} onClose={() => setAndroidDrawerOpen(false)} />
    </div>
  );
}
