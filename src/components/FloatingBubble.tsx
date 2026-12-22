import React, { useEffect, useRef, useState } from 'react';
import {
  Code2,
  ExternalLink,
  Maximize2,
  MoreHorizontal,
  PictureInPicture2,
  RotateCw,
  X,
} from 'lucide-react';
import type { InstanceSummary } from './QuickMenu';

const BUBBLE_SIZE = 60;
const EDGE_MARGIN = 16;

interface FloatingBubbleProps {
  instances: InstanceSummary[];
  activeInstanceId: string;
  elapsedText: string;
  liveTickCount: number | null;
  miniPreview: boolean;
  pipSupported: boolean;
  pipActive: boolean;
  onRestore: () => void;
  onSwitchInstance: (id: string) => void;
  onToggleMiniPreview: () => void;
  onTogglePip: () => void;
  onReload: () => void;
  onOpenAndroidCode: () => void;
}

const STORAGE_KEY = 'lumimulti_bubble_pos_v1';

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
          y: Math.min(Math.max(EDGE_MARGIN, parsed.y), Math.max(EDGE_MARGIN, vh - BUBBLE_SIZE - 64)),
        };
      }
    }
  } catch {
    // ignore storage errors
  }
  return {
    x: Math.max(EDGE_MARGIN, vw - BUBBLE_SIZE - EDGE_MARGIN),
    y: Math.min(Math.max(120, Math.round(vh * 0.34)), vh - BUBBLE_SIZE - 80),
  };
}

export function FloatingBubble({
  instances,
  activeInstanceId,
  elapsedText,
  liveTickCount,
  miniPreview,
  pipSupported,
  pipActive,
  onRestore,
  onSwitchInstance,
  onToggleMiniPreview,
  onTogglePip,
  onReload,
  onOpenAndroidCode,
}: FloatingBubbleProps) {
  const [pos, setPos] = useState<{ x: number; y: number }>(loadInitialPos);
  const [dragging, setDragging] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const [imgFailed, setImgFailed] = useState(false);

  const dragRef = useRef<{
    pointerId: number;
    startX: number;
    startY: number;
    originX: number;
    originY: number;
    moved: boolean;
  } | null>(null);

  useEffect(() => {
    const handleResize = () => {
      const vw = window.innerWidth;
      const vh = window.innerHeight;
      setPos((prev) => {
        const snapLeft = prev.x + BUBBLE_SIZE / 2 < vw / 2;
        return {
          x: snapLeft ? EDGE_MARGIN : Math.max(EDGE_MARGIN, vw - BUBBLE_SIZE - EDGE_MARGIN),
          y: Math.min(Math.max(EDGE_MARGIN, prev.y), Math.max(EDGE_MARGIN, vh - BUBBLE_SIZE - 64)),
        };
      });
    };
    window.addEventListener('resize', handleResize);
    return () => window.removeEventListener('resize', handleResize);
  }, []);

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
      setMenuOpen(false);
    }
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    setPos({
      x: Math.min(Math.max(8, d.originX + dx), Math.max(8, vw - BUBBLE_SIZE - 8)),
      y: Math.min(Math.max(8, d.originY + dy), Math.max(8, vh - BUBBLE_SIZE - 48)),
    });
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLButtonElement>) => {
    const d = dragRef.current;
    if (!d || d.pointerId !== e.pointerId) return;
    dragRef.current = null;
    setDragging(false);

    if (!d.moved) {
      onRestore();
      return;
    }

    const vw = window.innerWidth;
    const vh = window.innerHeight;
    const snapLeft = pos.x + BUBBLE_SIZE / 2 < vw / 2;
    const snapped = {
      x: snapLeft ? EDGE_MARGIN : Math.max(EDGE_MARGIN, vw - BUBBLE_SIZE - EDGE_MARGIN),
      y: Math.min(Math.max(EDGE_MARGIN, pos.y), Math.max(EDGE_MARGIN, vh - BUBBLE_SIZE - 64)),
    };
    setPos(snapped);
    persistPos(snapped);
  };

  const isOnLeft = pos.x + BUBBLE_SIZE / 2 < (typeof window !== 'undefined' ? window.innerWidth : 1280) / 2;

  return (
    <div
      className="fixed top-0 left-0 z-50 select-none"
      style={{
        transform: `translate3d(${pos.x}px, ${pos.y}px, 0)`,
        transition: dragging ? 'none' : 'transform 220ms cubic-bezier(0.16, 1, 0.3, 1)',
      }}
    >
      <div className="relative flex flex-col items-center">
        <div className="relative">
          <button
            type="button"
            onPointerDown={handlePointerDown}
            onPointerMove={handlePointerMove}
            onPointerUp={handlePointerUp}
            onPointerCancel={handlePointerUp}
            aria-label="แตะเพื่อขยาย LumiMulti เต็มจอ หรือลากเพื่อย้ายตำแหน่ง"
            title="แตะเพื่อกลับสู่เต็มจอ · ลากเพื่อย้ายตำแหน่ง"
            className="group relative h-[60px] w-[60px] rounded-full overflow-hidden border-2 border-sky-300/75 bg-[#0b2a5b] shadow-[0_14px_36px_rgba(0,0,0,0.6),0_0_0_1px_rgba(56,189,248,0.3)] touch-none cursor-grab active:cursor-grabbing active:scale-95 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-sky-400 transition-transform duration-150"
          >
            {!imgFailed ? (
              <img
                src="/assets/android-icons/mipmap-xxxhdpi/ic_launcher_round.png"
                alt="LumiMulti Icon"
                referrerPolicy="no-referrer"
                draggable={false}
                onError={() => setImgFailed(true)}
                className="h-full w-full object-cover pointer-events-none"
              />
            ) : (
              <div className="h-full w-full flex items-center justify-center bg-gradient-to-br from-blue-600 to-slate-950 text-white text-sm font-semibold">
                LM
              </div>
            )}
            <span className="sr-only">เปิด WebView เต็มจอ</span>
          </button>

          <span
            aria-hidden="true"
            className="pointer-events-none absolute -top-0.5 -right-0.5 h-5 min-w-[20px] px-1 rounded-full bg-blue-600 border border-sky-300/80 text-[10px] font-bold text-white flex items-center justify-center shadow-md tabular-nums"
          >
            {instances.filter((i) => !i.isSleeping).length}
          </span>
        </div>

        <button
          type="button"
          onClick={() => setMenuOpen((v) => !v)}
          aria-label={menuOpen ? 'ปิดเมนูลอย' : 'เปิดเมนูลอย'}
          className="mt-1.5 h-7 px-2.5 rounded-full bg-slate-950/88 backdrop-blur-md border border-slate-700/80 text-[11px] font-mono tabular-nums text-slate-200 hover:bg-slate-900 hover:text-white flex items-center gap-1 shadow-lg cursor-pointer whitespace-nowrap shrink-0 focus-visible:outline-2 focus-visible:outline-sky-400"
        >
          <span>{liveTickCount !== null ? `#${liveTickCount}` : elapsedText}</span>
          {menuOpen ? (
            <X className="h-3 w-3 text-slate-400" aria-hidden="true" />
          ) : (
            <MoreHorizontal className="h-3 w-3 text-slate-400" aria-hidden="true" />
          )}
        </button>

        {menuOpen && (
          <div
            className={`absolute top-0 w-60 rounded-2xl bg-[#0c1426]/95 backdrop-blur-xl border border-slate-700/70 shadow-[0_20px_50px_rgba(0,0,0,0.65)] p-2 flex flex-col gap-1 ${
              isOnLeft ? 'left-[72px]' : 'right-[72px]'
            }`}
          >
            <div className="px-3 py-1.5 text-[11px] text-sky-300 border-b border-slate-800/80 mb-0.5 tabular-nums font-mono">
              LumiMulti · เปิด {instances.filter((i) => !i.isSleeping).length}/{instances.length} จอ
            </div>

            {instances.length > 1 && (
              <div className="px-1 py-1 flex flex-col gap-1 border-b border-slate-800/80 mb-0.5 max-h-32 overflow-y-auto code-scroll">
                {instances.map((inst) => {
                  const active = inst.id === activeInstanceId && !inst.isSleeping;
                  return (
                    <button
                      key={inst.id}
                      type="button"
                      onClick={() => {
                        setMenuOpen(false);
                        onSwitchInstance(inst.id);
                        onRestore();
                      }}
                      className={`flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-lg text-xs cursor-pointer transition-colors ${
                        inst.isSleeping
                          ? 'text-slate-400 hover:bg-slate-800/80'
                          : active
                            ? 'bg-blue-500/20 text-white font-medium'
                            : 'text-slate-300 hover:bg-slate-800/80'
                      }`}
                    >
                      <span className="truncate">
                        {inst.name}
                        {inst.isSleeping ? ' (พัก)' : ''}
                      </span>
                      <span className="font-mono text-[10.5px] text-slate-400 tabular-nums">
                        {inst.isSleeping
                          ? 'RAM -'
                          : inst.fps !== null && inst.ticks !== null
                            ? `${inst.fps}fps #${inst.ticks}`
                            : inst.ticks !== null
                              ? `#${inst.ticks}`
                              : inst.elapsedText}
                      </span>
                    </button>
                  );
                })}
              </div>
            )}

            <button
              type="button"
              onClick={() => {
                setMenuOpen(false);
                onRestore();
              }}
              className="flex items-center gap-2.5 min-h-[42px] px-3 rounded-xl text-sm font-medium text-white bg-blue-600/90 hover:bg-blue-600 transition-colors cursor-pointer whitespace-nowrap shrink-0"
            >
              <Maximize2 className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>ขยายเต็มจอ</span>
            </button>

            <button
              type="button"
              onClick={onToggleMiniPreview}
              className={`flex items-center gap-2.5 min-h-[40px] px-3 rounded-xl text-sm transition-colors cursor-pointer whitespace-nowrap shrink-0 ${
                miniPreview
                  ? 'bg-slate-800 text-sky-300'
                  : 'text-slate-200 hover:bg-slate-800/80'
              }`}
            >
              <PictureInPicture2 className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{miniPreview ? 'ซ่อนหน้าต่างย่อสด' : 'แสดงหน้าต่างย่อสด'}</span>
            </button>

            {pipSupported && (
              <button
                type="button"
                onClick={() => {
                  setMenuOpen(false);
                  onTogglePip();
                }}
                className="flex items-center gap-2.5 min-h-[40px] px-3 rounded-xl text-sm text-slate-200 hover:bg-slate-800/80 transition-colors cursor-pointer whitespace-nowrap shrink-0"
              >
                <ExternalLink className="h-4 w-4 shrink-0" aria-hidden="true" />
                <span>{pipActive ? 'ปิดหน้าต่างลอยนอกจอ' : 'ลอยนอกหน้าต่างเบราว์เซอร์'}</span>
              </button>
            )}

            <button
              type="button"
              onClick={() => {
                setMenuOpen(false);
                onReload();
              }}
              className="flex items-center gap-2.5 min-h-[40px] px-3 rounded-xl text-sm text-slate-200 hover:bg-slate-800/80 transition-colors cursor-pointer whitespace-nowrap shrink-0"
            >
              <RotateCw className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>รีเฟรชบัญชีนี้</span>
            </button>

            <button
              type="button"
              onClick={() => {
                setMenuOpen(false);
                onOpenAndroidCode();
              }}
              className="flex items-center gap-2.5 min-h-[40px] px-3 rounded-xl text-sm text-slate-200 hover:bg-slate-800/80 transition-colors cursor-pointer whitespace-nowrap shrink-0"
            >
              <Code2 className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>โค้ด Android Kotlin</span>
            </button>
          </div>
        )}
      </div>
    </div>
  );
}
