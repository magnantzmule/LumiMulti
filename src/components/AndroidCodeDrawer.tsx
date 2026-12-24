import React, { useEffect, useState } from 'react';
import JSZip from 'jszip';
import { Check, Copy, Download, FileCode2, FolderArchive, X } from 'lucide-react';
import { ANDROID_BINARY_ICONS, ANDROID_PROJECT_FILES } from '../data/androidProject';

interface AndroidCodeDrawerProps {
  open: boolean;
  onClose: () => void;
}

export function AndroidCodeDrawer({ open, onClose }: AndroidCodeDrawerProps) {
  const [selectedIndex, setSelectedIndex] = useState(0);
  const [copied, setCopied] = useState(false);
  const [zipping, setZipping] = useState(false);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [open, onClose]);

  if (!open) return null;

  const activeFile = ANDROID_PROJECT_FILES[selectedIndex];

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(activeFile.content);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      // clipboard fallback omitted
    }
  };

  const handleDownloadSingle = () => {
    const blob = new Blob([activeFile.content], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = activeFile.label;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
  };

  const handleDownloadZip = async () => {
    setZipping(true);
    try {
      const zip = new JSZip();
      for (const file of ANDROID_PROJECT_FILES) {
        zip.file(`LumiMulti/${file.path}`, file.content);
      }
      await Promise.all(
        ANDROID_BINARY_ICONS.map(async (asset) => {
          const res = await fetch(asset.publicUrl);
          if (!res.ok) {
            throw new Error(`โหลดไฟล์ไอคอนไม่สำเร็จ: ${asset.publicUrl}`);
          }
          const buffer = await res.arrayBuffer();
          zip.file(`LumiMulti/${asset.zipPath}`, buffer);
        })
      );
      const blob = await zip.generateAsync({ type: 'blob' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = 'LumiMulti-Android-Kotlin.zip';
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
    } finally {
      setZipping(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-[70] flex justify-end bg-black/65 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-label="ซอร์สโค้ดโปรเจกต์ Android Kotlin"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="relative h-full w-full max-w-4xl bg-[#080e1c] border-l border-slate-800 flex flex-col shadow-2xl">
        {/* Header */}
        <div className="flex items-center justify-between gap-4 px-5 py-4 border-b border-slate-800 shrink-0">
          <div className="flex items-center gap-3 min-w-0">
            <img
              src="/assets/android-icons/mipmap-xxxhdpi/ic_launcher_round.png"
              alt="LumiMulti App Icon"
              className="h-10 w-10 rounded-full shrink-0 border border-sky-400/50"
            />
            <div className="min-w-0">
              <h2 className="text-base sm:text-lg font-semibold text-slate-100 truncate">
                LumiMulti v0.2.1 — Android Kotlin (GeckoView 140)
              </h2>
              <p className="text-xs text-slate-400 mt-0.5 truncate">
                แยกเซสชันด้วย contextId · อัปเดตผ่าน GitHub Releases · เปลี่ยนชื่อบัญชีได้
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={handleDownloadZip}
              disabled={zipping}
              className="min-h-[44px] px-4 rounded-xl bg-blue-600 hover:bg-blue-500 disabled:opacity-60 text-white text-xs sm:text-sm font-medium flex items-center gap-2 transition-colors cursor-pointer whitespace-nowrap shrink-0"
            >
              <FolderArchive className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{zipping ? 'กำลังแพ็กไฟล์...' : 'ดาวน์โหลด ZIP'}</span>
            </button>

            <button
              type="button"
              onClick={onClose}
              aria-label="ปิดหน้าต่างโค้ด"
              className="h-11 w-11 rounded-xl bg-slate-900 hover:bg-slate-800 border border-slate-800 text-slate-300 flex items-center justify-center transition-colors cursor-pointer shrink-0"
            >
              <X className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>
        </div>

        {/* Body */}
        <div className="flex-1 min-h-0 flex flex-col md:flex-row">
          {/* File list */}
          <aside className="md:w-64 border-b md:border-b-0 md:border-r border-slate-800 bg-[#060b16] overflow-x-auto md:overflow-y-auto shrink-0 code-scroll">
            <div className="flex md:flex-col p-2 gap-1">
              {ANDROID_PROJECT_FILES.map((file, idx) => {
                const active = idx === selectedIndex;
                return (
                  <button
                    key={file.path}
                    type="button"
                    onClick={() => {
                      setSelectedIndex(idx);
                      setCopied(false);
                    }}
                    className={`min-h-[42px] px-3 py-2 rounded-lg text-left text-xs flex items-center gap-2 transition-colors cursor-pointer whitespace-nowrap shrink-0 ${
                      active
                        ? 'bg-slate-800 text-white font-medium'
                        : 'text-slate-400 hover:bg-slate-900 hover:text-slate-200'
                    }`}
                  >
                    <FileCode2
                      className={`h-3.5 w-3.5 shrink-0 ${active ? 'text-sky-400' : 'text-slate-500'}`}
                      aria-hidden="true"
                    />
                    <span className="truncate">{file.label}</span>
                  </button>
                );
              })}
            </div>
          </aside>

          {/* Code view */}
          <div className="flex-1 min-w-0 min-h-0 flex flex-col bg-[#0a1120]">
            <div className="px-4 py-3 border-b border-slate-800/80 flex flex-wrap items-center justify-between gap-2 shrink-0">
              <div className="min-w-0">
                <div className="font-mono text-xs text-slate-200 truncate">{activeFile.path}</div>
                <div className="text-xs text-slate-400 mt-0.5 line-clamp-2">
                  {activeFile.description}
                </div>
              </div>

              <div className="flex items-center gap-2 shrink-0">
                <button
                  type="button"
                  onClick={handleCopy}
                  className="h-9 px-3 rounded-lg bg-slate-800 hover:bg-slate-700 text-xs text-slate-200 flex items-center gap-1.5 transition-colors cursor-pointer whitespace-nowrap"
                >
                  {copied ? (
                    <>
                      <Check className="h-3.5 w-3.5 text-sky-400" aria-hidden="true" />
                      <span>คัดลอกแล้ว</span>
                    </>
                  ) : (
                    <>
                      <Copy className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>คัดลอก</span>
                    </>
                  )}
                </button>
                <button
                  type="button"
                  onClick={handleDownloadSingle}
                  className="h-9 px-3 rounded-lg bg-slate-800 hover:bg-slate-700 text-xs text-slate-200 flex items-center gap-1.5 transition-colors cursor-pointer whitespace-nowrap"
                >
                  <Download className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>โหลดไฟล์</span>
                </button>
              </div>
            </div>

            <div className="flex-1 min-h-0 overflow-auto p-4 code-scroll">
              <pre className="font-mono text-[12.5px] leading-6 text-slate-200 whitespace-pre">
                <code>{activeFile.content}</code>
              </pre>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
