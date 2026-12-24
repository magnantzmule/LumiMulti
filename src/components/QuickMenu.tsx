import React, { useEffect, useRef, useState } from 'react';
import {
  Code2,
  ExternalLink,
  FlaskConical,
  Globe,
  Minimize2,
  Pencil,
  Plus,
  RotateCw,
  Trash2,
  Volume2,
  VolumeX,
  X,
  Zap,
} from 'lucide-react';

const APP_VERSION = '0.1.0';

export type WebSourceMode = 'lumivara' | 'live-test' | 'custom';

export interface EcoSettingsState {
  bgFps: number; // 0 = Full, 20 = Balanced, 5 = Eco, 1 = Ultra Eco
  halfResBg: boolean;
  muteBgAudio: boolean;
  wakeLockEnabled: boolean;
}

export interface RamRecommendationInfo {
  totalRamGb: number;
  minRecommended: number;
  maxRecommended: number;
}

export interface InstanceSummary {
  id: string;
  name: string;
  sourceMode: WebSourceMode;
  elapsedText: string;
  ticks: number | null;
  fps: number | null;
  isSleeping: boolean;
}

interface QuickMenuProps {
  instances: InstanceSummary[];
  activeInstanceId: string;
  mode: WebSourceMode;
  currentUrl: string;
  elapsedText: string;
  mountCount: number;
  ecoSettings: EcoSettingsState;
  ramInfo: RamRecommendationInfo;
  onUpdateEco: (next: Partial<EcoSettingsState>) => void;
  onAddInstance: (mode?: WebSourceMode) => void;
  onSwitchInstance: (id: string) => void;
  onRenameInstance: (id: string, newName: string) => void;
  onRemoveInstance: (id: string) => void;
  onMinimize: () => void;
  onReload: () => void;
  onHardReset: () => void;
  onSelectMode: (mode: WebSourceMode, customUrl?: string) => void;
  onOpenAndroidCode: () => void;
}

const BUBBLE_SIZE = 58;
const EDGE_MARGIN = 16;
const MENU_WIDTH = 312;
const STORAGE_KEY = 'lumimulti_menu_bubble_pos_v1';

const FPS_OPTIONS: Array<{ value: number; label: string }> = [
  { value: 0, label: 'Full' },
  { value: 20, label: '20' },
  { value: 5, label: '5' },
  { value: 1, label: '1' },
];

function loadInitialPos(): { x: number; y: number } {
  const vw = typeof window !== 'undefined' ? window.innerWidth : 1280;
  const vh = typeof window !== 'undefined' ? window.innerHeight : 720;
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw) as { x: number; y: number };
      if (Number.isFinite(parsed.x) && Number.isFinite(parsed.y)) {
        return {
          x: Math.min(Math.max(EDGE_MARGIN, parsed.x), Math.max(EDGE_MARGIN, vw - BUBBLE_SIZE - EDGE_MARGIN)),
          y: Math.min(Math.max(EDGE_MARGIN, parsed.y), Math.max(EDGE_MARGIN, vh - BUBBLE_SIZE - EDGE_MARGIN)),
        };
      }
    }
  } catch {
    // ignore storage errors
  }
  return {
    x: Math.max(EDGE_MARGIN, vw - BUBBLE_SIZE - EDGE_MARGIN),
    y: Math.min(Math.max(24, Math.round(vh * 0.22)), Math.max(24, vh - BUBBLE_SIZE - 24)),
  };
}

export function QuickMenu({
  instances,
  activeInstanceId,
  mode,
  currentUrl,
  elapsedText,
  mountCount,
  ecoSettings,
  ramInfo,
  onUpdateEco,
  onAddInstance,
  onSwitchInstance,
  onRenameInstance,
  onRemoveInstance,
  onMinimize,
  onReload,
  onHardReset,
  onSelectMode,
  onOpenAndroidCode,
}: QuickMenuProps) {
  const [pos, setPos] = useState<{ x: number; y: number }>(loadInitialPos);
  const [dragging, setDragging] = useState(false);
  const [open, setOpen] = useState(false);
  const [imgFailed, setImgFailed] = useState(false);
  const [urlDraft, setUrlDraft] = useState(currentUrl);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editDraft, setEditDraft] = useState('');
  const containerRef = useRef<HTMLDivElement | null>(null);

  const dragRef = useRef<{
    pointerId: number;
    startX: number;
    startY: number;
    originX: number;
    originY: number;
    moved: boolean;
  } | null>(null);

  useEffect(() => {
    setUrlDraft(currentUrl);
  }, [currentUrl]);

  useEffect(() => {
    const handleResize = () => {
      const vw = window.innerWidth;
      const vh = window.innerHeight;
      setPos((prev) => {
        const snapLeft = prev.x + BUBBLE_SIZE / 2 < vw / 2;
        return {
          x: snapLeft ? EDGE_MARGIN : Math.max(EDGE_MARGIN, vw - BUBBLE_SIZE - EDGE_MARGIN),
          y: Math.min(Math.max(EDGE_MARGIN, prev.y), Math.max(EDGE_MARGIN, vh - BUBBLE_SIZE - EDGE_MARGIN)),
        };
      });
    };
    window.addEventListener('resize', handleResize);
    return () => window.removeEventListener('resize', handleResize);
  }, []);

  useEffect(() => {
    if (!open) return;
    const handleClickOutside = (e: MouseEvent) => {
      if (containerRef.current && !containerRef.current.contains(e.target as Node)) {
        setOpen(false);
      }
    };
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setOpen(false);
    };
    window.addEventListener('mousedown', handleClickOutside);
    window.addEventListener('keydown', handleKey);
    return () => {
      window.removeEventListener('mousedown', handleClickOutside);
      window.removeEventListener('keydown', handleKey);
    };
  }, [open]);

  const persistPos = (next: { x: number; y: number }) => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
    } catch {
      // ignore storage errors
    }
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLButtonElement>) => {
    e.currentTarget.setPointerCapture(e.pointerId);
    dragRef.current = {
      pointerId: e.pointerId,
      startX: e.clientX,
      startY: e.clientY,
      originX: pos.x,
      originY: pos.y,
      moved: false,
    };
    setDragging(true);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLButtonElement>) => {
    const d = dragRef.current;
    if (!d || d.pointerId !== e.pointerId) return;
    const dx = e.clientX - d.startX;
    const dy = e.clientY - d.startY;
    if (Math.abs(dx) > 6 || Math.abs(dy) > 6) {
      d.moved = true;
      setOpen(false);
    }
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    setPos({
      x: Math.min(Math.max(8, d.originX + dx), Math.max(8, vw - BUBBLE_SIZE - 8)),
      y: Math.min(Math.max(8, d.originY + dy), Math.max(8, vh - BUBBLE_SIZE - 8)),
    });
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLButtonElement>) => {
    const d = dragRef.current;
    if (!d || d.pointerId !== e.pointerId) return;
    dragRef.current = null;
    setDragging(false);

    if (!d.moved) {
      setOpen((v) => !v);
      return;
    }

    const vw = window.innerWidth;
    const vh = window.innerHeight;
    const snapLeft = pos.x + BUBBLE_SIZE / 2 < vw / 2;
    const snapped = {
      x: snapLeft ? EDGE_MARGIN : Math.max(EDGE_MARGIN, vw - BUBBLE_SIZE - EDGE_MARGIN),
      y: Math.min(Math.max(EDGE_MARGIN, pos.y), Math.max(EDGE_MARGIN, vh - BUBBLE_SIZE - EDGE_MARGIN)),
    };
    setPos(snapped);
    persistPos(snapped);
  };

  const handleSubmitCustomUrl = (e: React.FormEvent) => {
    e.preventDefault();
    const trimmed = urlDraft.trim();
    if (!trimmed) return;
    const normalized = /^https?:\/\//i.test(trimmed) ? trimmed : `https://${trimmed}`;
    onSelectMode('custom', normalized);
    setOpen(false);
  };

  const awakeCount = instances.filter((i) => !i.isSleeping).length;
  const overRecommended = awakeCount > ramInfo.maxRecommended;
  const vw = typeof window !== 'undefined' ? window.innerWidth : 1280;
  const vh = typeof window !== 'undefined' ? window.innerHeight : 720;
  const isOnLeft = pos.x + BUBBLE_SIZE / 2 < vw / 2;
  const openUpward = pos.y > vh * 0.5;

  return (
    <>
      {open && (
        <div
          className="fixed inset-0 z-30 bg-black/25"
          aria-hidden="true"
          onClick={() => setOpen(false)}
        />
      )}

      <div
        ref={containerRef}
        className="fixed top-0 left-0 z-40 select-none"
        style={{
          transform: `translate3d(${pos.x}px, ${pos.y}px, 0)`,
          transition: dragging ? 'none' : 'transform 220ms cubic-bezier(0.16, 1, 0.3, 1)',
        }}
      >
        <div className="relative">
          <button
            type="button"
            onPointerDown={handlePointerDown}
            onPointerMove={handlePointerMove}
            onPointerUp={handlePointerUp}
            onPointerCancel={handlePointerUp}
            aria-label="เปิดเมนู LumiMulti หรือลากเพื่อย้ายตำแหน่ง"
            aria-expanded={open}
            title="แตะเพื่อเปิดเมนู · ลากเพื่อย้ายตำแหน่ง"
            className="relative h-[58px] w-[58px] rounded-full overflow-hidden border-2 border-sky-300/75 bg-[#0b2a5b] shadow-[0_12px_32px_rgba(0,0,0,0.6),0_0_0_1px_rgba(56,189,248,0.3)] touch-none cursor-grab active:cursor-grabbing active:scale-95 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-sky-400 transition-transform duration-150"
          >
            {!imgFailed ? (
              <img
                src="/assets/android-icons/mipmap-xxxhdpi/ic_launcher_round.png"
                alt="LumiMulti"
                referrerPolicy="no-referrer"
                draggable={false}
                onError={() => setImgFailed(true)}
                className="h-full w-full object-cover pointer-events-none"
              />
            ) : (
              <span className="h-full w-full flex items-center justify-center text-xs font-semibold text-white">
                LM
              </span>
            )}
          </button>

          <span
            aria-hidden="true"
            className="pointer-events-none absolute -bottom-0.5 -right-0.5 h-5 min-w-[20px] px-1 rounded-full bg-blue-600 border border-sky-300/80 text-[10px] font-bold text-white flex items-center justify-center shadow-md tabular-nums"
          >
            {awakeCount}
          </span>
        </div>

        {open && (
          <div
            style={{
              width: `${Math.min(MENU_WIDTH, vw - 96)}px`,
              maxHeight: `${Math.max(340, vh - 40)}px`,
            }}
            className={`absolute overflow-y-auto code-scroll rounded-2xl bg-[#0b1222]/96 backdrop-blur-xl border border-slate-700/75 shadow-[0_24px_60px_rgba(0,0,0,0.72)] p-3 flex flex-col gap-2 ${
              isOnLeft ? 'left-[70px]' : 'right-[70px]'
            } ${openUpward ? 'bottom-0' : 'top-0'}`}
          >
            <div className="px-1 pb-2 border-b border-slate-800/80 flex items-center justify-between gap-2">
              <div className="flex items-center gap-2 min-w-0">
                <img
                  src="/assets/android-icons/mipmap-xxxhdpi/ic_launcher_round.png"
                  alt=""
                  className="h-6 w-6 rounded-full shrink-0 border border-sky-400/40"
                />
                <div className="min-w-0 flex-1">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-sm font-semibold text-slate-50 leading-tight truncate">
                      LumiMulti
                    </span>
                    <span className="font-mono text-[11px] font-semibold text-sky-300 shrink-0">
                      v{APP_VERSION}
                    </span>
                  </div>
                  <div
                    className={`text-[10.5px] truncate mt-0.5 ${
                      overRecommended ? 'text-amber-300' : 'text-slate-400'
                    }`}
                  >
                    RAM {ramInfo.totalRamGb}GB · แนะนำ {ramInfo.minRecommended}–
                    {ramInfo.maxRecommended} จอ
                  </div>
                </div>
              </div>
              <span className="hidden" aria-hidden="true">
                {elapsedText} · #{mountCount}
              </span>
            </div>

            {/* Instances Switcher with Sleep / Wake */}
            <div className="flex flex-col gap-1.5">
              <div className="px-1 flex items-center justify-between text-[11px] text-slate-400">
                <span>รายการ Instance (แยกเซสชัน)</span>
              </div>

              <div className="flex flex-col gap-1 max-h-36 overflow-y-auto code-scroll pr-0.5">
                {instances.map((inst) => {
                  const active = inst.id === activeInstanceId && !inst.isSleeping;
                  const isEditing = editingId === inst.id;
                  const commitRename = () => {
                    const next = editDraft.trim();
                    if (next) {
                      onRenameInstance(inst.id, next);
                    }
                    setEditingId(null);
                  };
                  return (
                    <div
                      key={inst.id}
                      className={`flex items-center gap-1 rounded-xl border px-2 py-1.5 transition-colors ${
                        inst.isSleeping
                          ? 'bg-slate-900/40 border-slate-800/80'
                          : active
                            ? 'bg-blue-500/15 border-sky-400/60'
                            : 'bg-slate-900/70 border-slate-800 hover:bg-slate-800/80'
                      }`}
                    >
                      {isEditing ? (
                        <form
                          onSubmit={(e) => {
                            e.preventDefault();
                            commitRename();
                          }}
                          className="flex-1 min-w-0 flex items-center gap-1"
                        >
                          <input
                            type="text"
                            autoFocus
                            value={editDraft}
                            onChange={(e) => setEditDraft(e.target.value)}
                            onBlur={commitRename}
                            onKeyDown={(e) => {
                              if (e.key === 'Escape') setEditingId(null);
                            }}
                            aria-label="แก้ไขชื่อบัญชี"
                            className="flex-1 min-w-0 h-6 px-2 rounded-md bg-slate-950 border border-sky-400/70 text-xs text-white focus:outline-none"
                          />
                        </form>
                      ) : (
                        <button
                          type="button"
                          onClick={() => {
                            onSwitchInstance(inst.id);
                            setOpen(false);
                          }}
                          className="flex-1 min-w-0 flex items-center justify-between gap-2 text-left cursor-pointer"
                        >
                          <div className="flex items-center gap-2 min-w-0">
                            <span
                              className={`h-2 w-2 rounded-full shrink-0 ${
                                inst.isSleeping
                                  ? 'bg-slate-500'
                                  : active
                                    ? 'bg-sky-400'
                                    : 'bg-emerald-400/80'
                              }`}
                              aria-hidden="true"
                            />
                            <span
                              className={`text-xs truncate ${
                                inst.isSleeping
                                  ? 'text-slate-400'
                                  : active
                                    ? 'text-white font-semibold'
                                    : 'text-slate-200'
                              }`}
                            >
                              {inst.name}
                            </span>
                          </div>
                          <span className="font-mono text-[10.5px] text-slate-400 tabular-nums shrink-0">
                            {inst.isSleeping
                              ? '—'
                              : inst.fps !== null && inst.ticks !== null
                                ? `${inst.fps}fps #${inst.ticks}`
                                : inst.elapsedText}
                          </span>
                        </button>
                      )}

                      <button
                        type="button"
                        onClick={() => {
                          setEditingId(inst.id);
                          setEditDraft(inst.name);
                        }}
                        title="แก้ไขชื่อบัญชี"
                        aria-label={`แก้ไขชื่อ ${inst.name}`}
                        className="h-6 w-6 rounded-lg text-sky-200/85 hover:text-sky-100 hover:bg-sky-500/20 flex items-center justify-center shrink-0 cursor-pointer"
                      >
                        <Pencil className="h-3 w-3" aria-hidden="true" />
                      </button>

                      {instances.length > 1 && (
                        <button
                          type="button"
                          onClick={() => onRemoveInstance(inst.id)}
                          aria-label={`ปิด ${inst.name}`}
                          className="h-6 w-6 rounded-lg text-rose-300/80 hover:text-rose-200 hover:bg-rose-500/20 flex items-center justify-center shrink-0 cursor-pointer"
                        >
                          <X className="h-3.5 w-3.5" aria-hidden="true" />
                        </button>
                      )}
                    </div>
                  );
                })}
              </div>

              <div className="grid grid-cols-2 gap-1.5">
                <button
                  type="button"
                  onClick={() => {
                    onAddInstance('lumivara');
                    setOpen(false);
                  }}
                  className="min-h-[36px] px-2.5 rounded-xl bg-sky-500/15 hover:bg-sky-500/25 border border-sky-400/40 text-sky-200 text-xs font-medium flex items-center justify-center gap-1.5 transition-colors cursor-pointer whitespace-nowrap"
                >
                  <Plus className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  <span>เพิ่มบัญชีใหม่</span>
                </button>
                <button
                  type="button"
                  onClick={() => {
                    onAddInstance('live-test');
                    setOpen(false);
                  }}
                  className="min-h-[36px] px-2.5 rounded-xl bg-slate-800/80 hover:bg-slate-700/80 border border-slate-700/70 text-slate-200 text-xs font-medium flex items-center justify-center gap-1.5 transition-colors cursor-pointer whitespace-nowrap"
                >
                  <FlaskConical className="h-3.5 w-3.5 text-sky-300 shrink-0" aria-hidden="true" />
                  <span>เพิ่มจอทดสอบ</span>
                </button>
              </div>
            </div>

            {/* Eco Mode / Resource Optimization */}
            <div className="border-t border-slate-800/80 pt-2 flex flex-col gap-1.5">
              <div className="px-1 flex items-center gap-1.5 text-[11px] text-slate-300">
                <Zap className="h-3.5 w-3.5 text-sky-300 shrink-0" aria-hidden="true" />
                <span>ประหยัด CPU / GPU (FPS จอเบื้องหลัง)</span>
              </div>

              <div className="grid grid-cols-4 gap-1">
                {FPS_OPTIONS.map((opt) => {
                  const selected = ecoSettings.bgFps === opt.value;
                  return (
                    <button
                      key={opt.value}
                      type="button"
                      onClick={() => onUpdateEco({ bgFps: opt.value })}
                      className={`h-8 rounded-lg text-[11px] font-semibold border transition-colors cursor-pointer ${
                        selected
                          ? 'bg-blue-600 border-sky-300/80 text-white'
                          : 'bg-slate-900/70 border-slate-800 text-slate-300 hover:bg-slate-800'
                      }`}
                    >
                      {opt.label}
                    </button>
                  );
                })}
              </div>

              <div className="grid grid-cols-3 gap-1">
                <button
                  type="button"
                  onClick={() => onUpdateEco({ halfResBg: !ecoSettings.halfResBg })}
                  className={`h-8 px-1.5 rounded-lg text-[10.5px] font-medium border transition-colors cursor-pointer whitespace-nowrap ${
                    ecoSettings.halfResBg
                      ? 'bg-sky-500/15 border-sky-400/50 text-sky-200'
                      : 'bg-slate-900/60 border-slate-800 text-slate-400'
                  }`}
                >
                  จอหลัง 0.5x
                </button>

                <button
                  type="button"
                  onClick={() => onUpdateEco({ muteBgAudio: !ecoSettings.muteBgAudio })}
                  className={`h-8 px-1.5 rounded-lg text-[10.5px] font-medium border flex items-center justify-center gap-1 transition-colors cursor-pointer whitespace-nowrap ${
                    ecoSettings.muteBgAudio
                      ? 'bg-sky-500/15 border-sky-400/50 text-sky-200'
                      : 'bg-slate-900/60 border-slate-800 text-slate-400'
                  }`}
                >
                  {ecoSettings.muteBgAudio ? (
                    <VolumeX className="h-3 w-3 shrink-0" aria-hidden="true" />
                  ) : (
                    <Volume2 className="h-3 w-3 shrink-0" aria-hidden="true" />
                  )}
                  <span>ปิดเสียง</span>
                </button>

                <button
                  type="button"
                  onClick={() => onUpdateEco({ wakeLockEnabled: !ecoSettings.wakeLockEnabled })}
                  className={`h-8 px-1.5 rounded-lg text-[10.5px] font-medium border transition-colors cursor-pointer whitespace-nowrap ${
                    ecoSettings.wakeLockEnabled
                      ? 'bg-sky-500/15 border-sky-400/50 text-sky-200'
                      : 'bg-slate-900/60 border-slate-800 text-slate-400'
                  }`}
                >
                  WakeLock
                </button>
              </div>
            </div>

            {/* Primary Actions */}
            <div className="border-t border-slate-800/80 pt-2 flex flex-col gap-1.5">
              <button
                type="button"
                onClick={() => {
                  setOpen(false);
                  onMinimize();
                }}
                className="w-full min-h-[40px] px-3 rounded-xl bg-blue-600 hover:bg-blue-500 text-white text-sm font-medium flex items-center gap-2.5 transition-colors cursor-pointer whitespace-nowrap"
              >
                <Minimize2 className="h-4 w-4 shrink-0" aria-hidden="true" />
                <span>ย่อแอป (ทำงานเบื้องหลัง)</span>
              </button>

              <div className="grid grid-cols-2 gap-1.5">
                <button
                  type="button"
                  onClick={() => {
                    setOpen(false);
                    onReload();
                  }}
                  className="min-h-[38px] px-2.5 rounded-xl bg-slate-800/90 hover:bg-slate-700/90 text-slate-100 text-xs font-medium flex items-center justify-center gap-1.5 transition-colors cursor-pointer whitespace-nowrap"
                >
                  <RotateCw className="h-3.5 w-3.5 text-sky-300 shrink-0" aria-hidden="true" />
                  <span>รีเฟรชบัญชีนี้</span>
                </button>

                <button
                  type="button"
                  onClick={() => {
                    setOpen(false);
                    onHardReset();
                  }}
                  className="min-h-[38px] px-2.5 rounded-xl bg-rose-500/15 hover:bg-rose-500/25 border border-rose-400/30 text-rose-200 text-xs font-medium flex items-center justify-center gap-1.5 transition-colors cursor-pointer whitespace-nowrap"
                >
                  <Trash2 className="h-3.5 w-3.5 text-rose-300 shrink-0" aria-hidden="true" />
                  <span>ล้างแคชบัญชีนี้</span>
                </button>
              </div>
            </div>

            {/* Source switcher */}
            <div className="border-t border-slate-800/80 pt-2 flex flex-col gap-1.5">
              <div className="grid grid-cols-2 gap-1.5">
                <button
                  type="button"
                  onClick={() => {
                    onSelectMode('lumivara');
                    setOpen(false);
                  }}
                  className={`min-h-[34px] px-2.5 rounded-xl text-xs font-medium flex items-center justify-center gap-1.5 border transition-colors cursor-pointer whitespace-nowrap ${
                    mode === 'lumivara'
                      ? 'bg-slate-800 border-sky-500/60 text-white'
                      : 'bg-slate-900/60 border-slate-800 text-slate-300 hover:bg-slate-800/70'
                  }`}
                >
                  <Globe className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  <span>Lumivara</span>
                </button>

                <button
                  type="button"
                  onClick={() => {
                    onSelectMode('live-test');
                    setOpen(false);
                  }}
                  className={`min-h-[34px] px-2.5 rounded-xl text-xs font-medium flex items-center justify-center gap-1.5 border transition-colors cursor-pointer whitespace-nowrap ${
                    mode === 'live-test'
                      ? 'bg-slate-800 border-sky-500/60 text-white'
                      : 'bg-slate-900/60 border-slate-800 text-slate-300 hover:bg-slate-800/70'
                  }`}
                >
                  <FlaskConical className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  <span>ทดสอบสคริปต์</span>
                </button>
              </div>

              <form onSubmit={handleSubmitCustomUrl} className="flex gap-1.5">
                <input
                  type="text"
                  value={urlDraft}
                  onChange={(e) => setUrlDraft(e.target.value)}
                  placeholder="https://lumivaraonline.com/"
                  aria-label="กรอก URL เว็บไซต์"
                  className="flex-1 min-w-0 h-8 px-3 rounded-xl bg-slate-950/90 border border-slate-800 text-xs text-slate-100 placeholder:text-slate-500 focus:outline-none focus:border-sky-500"
                />
                <button
                  type="submit"
                  className="h-8 px-3 rounded-xl bg-slate-800 hover:bg-slate-700 text-xs font-medium text-slate-100 transition-colors cursor-pointer whitespace-nowrap shrink-0"
                >
                  เปิด
                </button>
              </form>

              <div className="flex items-center justify-between gap-2 pt-0.5 text-xs">
                <a
                  href="https://lumivaraonline.com/"
                  target="_blank"
                  rel="noopener noreferrer"
                  onClick={() => setOpen(false)}
                  className="min-h-[32px] px-2 rounded-lg text-slate-300 hover:text-white hover:bg-slate-800/70 flex items-center gap-1.5 whitespace-nowrap"
                >
                  <ExternalLink className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  <span>แท็บใหม่</span>
                </a>

                <button
                  type="button"
                  onClick={() => {
                    setOpen(false);
                    onOpenAndroidCode();
                  }}
                  className="min-h-[32px] px-2 rounded-lg text-sky-300 hover:text-sky-200 hover:bg-slate-800/70 flex items-center gap-1.5 cursor-pointer whitespace-nowrap"
                >
                  <Code2 className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  <span>โค้ด Android APK</span>
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    </>
  );
}
