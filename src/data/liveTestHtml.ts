/**
 * Generates an interactive HTML5 canvas & script execution page loaded inside
 * each isolated persistent iframe instance so users can verify simultaneous
 * multi-instance background execution and separate session tokens.
 */
export function buildLiveTestHtml(
  instanceId: string,
  instanceName: string,
  profileKey: string
): string {
  const safeName = instanceName.replace(/[<>&"']/g, (c) => {
    switch (c) {
      case '<': return '&lt;';
      case '>': return '&gt;';
      case '&': return '&amp;';
      case '"': return '&quot;';
      default: return '&#39;';
    }
  });
  const safeIdJson = JSON.stringify(instanceId);
  const safeProfileJson = JSON.stringify(profileKey);
  const storageKeyJson = JSON.stringify(`lumimulti_test_session_${profileKey}`);

  return `<!doctype html>
<html lang="th">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no" />
  <title>LumiMulti Test — ${safeName}</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    html, body {
      width: 100%;
      height: 100%;
      overflow: hidden;
      background: #060911;
      color: #f1f5f9;
      font-family: "Plus Jakarta Sans", "Noto Sans Thai", system-ui, sans-serif;
      user-select: none;
    }
    canvas {
      position: fixed;
      inset: 0;
      width: 100%;
      height: 100%;
      display: block;
    }
    .hud {
      position: relative;
      z-index: 2;
      width: 100%;
      height: 100%;
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      padding: 24px;
      pointer-events: none;
      text-align: center;
    }
    .panel {
      pointer-events: auto;
      max-width: 460px;
      width: 100%;
      background: rgba(10, 15, 28, 0.78);
      border: 1px solid rgba(125, 211, 252, 0.22);
      backdrop-filter: blur(18px);
      border-radius: 20px;
      padding: 26px 24px;
      box-shadow: 0 24px 60px rgba(0, 0, 0, 0.5);
    }
    .kicker {
      font-size: 12px;
      color: #7dd3fc;
      letter-spacing: 0.02em;
      margin-bottom: 8px;
    }
    h1 {
      font-size: 22px;
      font-weight: 600;
      line-height: 1.3;
      color: #f8fafc;
      margin-bottom: 8px;
    }
    p.desc {
      font-size: 13.5px;
      line-height: 1.6;
      color: #94a3b8;
      margin-bottom: 18px;
    }
    .metrics {
      display: grid;
      grid-template-columns: repeat(3, 1fr);
      gap: 12px;
      border-top: 1px solid rgba(148, 163, 184, 0.14);
      border-bottom: 1px solid rgba(148, 163, 184, 0.14);
      padding: 15px 0;
      margin-bottom: 18px;
    }
    .metric-label {
      font-size: 11px;
      color: #94a3b8;
      margin-bottom: 4px;
    }
    .metric-val {
      font-family: ui-monospace, SFMono-Regular, monospace;
      font-size: 18px;
      font-weight: 600;
      font-variant-numeric: tabular-nums;
      color: #f8fafc;
    }
    .account-row {
      display: flex;
      gap: 8px;
      margin-bottom: 16px;
    }
    .account-row input {
      flex: 1;
      min-width: 0;
      height: 40px;
      border-radius: 10px;
      border: 1px solid rgba(148, 163, 184, 0.25);
      background: rgba(2, 6, 23, 0.72);
      color: #f8fafc;
      padding: 0 12px;
      font-size: 13px;
      font-family: inherit;
    }
    .account-row input:focus {
      outline: none;
      border-color: #38bdf8;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: 10px;
      justify-content: center;
    }
    button {
      cursor: pointer;
      border: 1px solid rgba(148, 163, 184, 0.22);
      background: rgba(30, 41, 59, 0.78);
      color: #f8fafc;
      font-family: inherit;
      font-size: 13px;
      font-weight: 500;
      padding: 9px 16px;
      min-height: 40px;
      border-radius: 12px;
      transition: background 150ms ease, transform 120ms ease;
    }
    button:hover { background: rgba(51, 65, 85, 0.9); }
    button:active { transform: scale(0.97); }
    button.primary {
      background: #2563eb;
      border-color: #3b82f6;
      color: #ffffff;
    }
    button.primary:hover { background: #1d4ed8; }
    .session-id {
      margin-top: 14px;
      font-family: ui-monospace, SFMono-Regular, monospace;
      font-size: 11px;
      color: #7dd3fc;
    }
    .tip {
      margin-top: 10px;
      font-size: 12px;
      color: #94a3b8;
      line-height: 1.5;
    }
  </style>
</head>
<body>
  <canvas id="scene"></canvas>
  <div class="hud">
    <div class="panel">
      <div class="kicker">LumiMulti · โหมดทดสอบแยกเซสชัน (${safeName})</div>
      <h1>${safeName} กำลังทำงานต่อเนื่อง</h1>
      <p class="desc">ลองเพิ่ม Instance ใหม่ในเมนูลอย แล้วตั้งชื่อตัวละครแยกกัน จากนั้นสลับไปมาหรือย่อแอป — แต่ละจอจะมี Session Token แยกกันและเดินเวลาต่อไปพร้อมกัน</p>

      <div class="account-row">
        <input id="charInput" type="text" placeholder="ตั้งชื่อบัญชี/ตัวละครของจอนี้" />
        <button class="primary" id="saveCharBtn">บันทึก</button>
      </div>

      <div class="metrics">
        <div>
          <div class="metric-label">เวลาต่อเนื่อง</div>
          <div class="metric-val" id="elapsed">00:00</div>
        </div>
        <div>
          <div class="metric-label">รอบสคริปต์</div>
          <div class="metric-val" id="ticks">0</div>
        </div>
        <div>
          <div class="metric-label">คะแนนออโต้</div>
          <div class="metric-val" id="score">0</div>
        </div>
      </div>

      <div class="actions">
        <button class="primary" id="burstBtn">เพิ่มพลังงาน +25</button>
        <button id="audioBtn">เสียงติ๊ก: ปิด</button>
      </div>

      <div class="session-id">Profile: <span id="profileLabel">—</span> · Token: <span id="token">—</span></div>
      <div class="tip" id="savedNotice">ถ้าสลับจอแล้วตัวเลขและ Token ยังเดินต่อ แปลว่าไม่เคยโหลดใหม่</div>
    </div>
  </div>

  <script>
    const instanceId = ${safeIdJson};
    const profileKey = ${safeProfileJson};
    const storageKey = ${storageKeyJson};
    const token = Math.random().toString(36).slice(2, 8).toUpperCase();

    document.getElementById('token').textContent = token;
    document.getElementById('profileLabel').textContent = profileKey;

    const charInput = document.getElementById('charInput');
    const savedNotice = document.getElementById('savedNotice');
    try {
      const saved = localStorage.getItem(storageKey);
      if (saved) {
        charInput.value = saved;
        savedNotice.textContent = 'เซสชันแยก: ล็อกอินในชื่อ "' + saved + '"';
      }
    } catch (e) {}

    document.getElementById('saveCharBtn').addEventListener('click', () => {
      const val = charInput.value.trim();
      try {
        if (val) {
          localStorage.setItem(storageKey, val);
          savedNotice.textContent = 'เซสชันแยก: ล็อกอินในชื่อ "' + val + '"';
        } else {
          localStorage.removeItem(storageKey);
          savedNotice.textContent = 'ล้างชื่อตัวละครของเซสชันนี้แล้ว';
        }
      } catch (e) {}
    });

    const canvas = document.getElementById('scene');
    const ctx = canvas.getContext('2d');
    let w = 0, h = 0, dpr = Math.min(window.devicePixelRatio || 1, 2);

    function resize() {
      w = window.innerWidth;
      h = window.innerHeight;
      canvas.width = w * dpr;
      canvas.height = h * dpr;
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    }
    resize();
    window.addEventListener('resize', resize);

    let hash = 0;
    for (let i = 0; i < profileKey.length; i++) {
      hash = (hash * 31 + profileKey.charCodeAt(i)) % 360;
    }
    const baseHue = 195 + (hash % 45);

    const stars = Array.from({ length: 80 }, (_, i) => ({
      angle: Math.random() * Math.PI * 2,
      radius: 70 + (i % 16) * 28 + Math.random() * 14,
      speed: (0.002 + Math.random() * 0.005) * (i % 2 === 0 ? 1 : -1),
      size: 1 + Math.random() * 1.9,
      alpha: 0.25 + Math.random() * 0.65,
      hue: baseHue + Math.random() * 24
    }));

    const startTime = Date.now();
    let ticks = 0;
    let score = 0;
    let pulseBoost = 0;
    let audioEnabled = false;
    let audioCtx = null;

    function fmt(ms) {
      const s = Math.floor(ms / 1000);
      const m = Math.floor(s / 60);
      return String(m).padStart(2, '0') + ':' + String(s % 60).padStart(2, '0');
    }

    function playChime() {
      if (!audioEnabled) return;
      try {
        if (!audioCtx) audioCtx = new (window.AudioContext || window.webkitAudioContext)();
        const osc = audioCtx.createOscillator();
        const gain = audioCtx.createGain();
        osc.type = 'sine';
        osc.frequency.value = 528;
        gain.gain.setValueAtTime(0.03, audioCtx.currentTime);
        gain.gain.exponentialRampToValueAtTime(0.0001, audioCtx.currentTime + 0.18);
        osc.connect(gain);
        gain.connect(audioCtx.destination);
        osc.start();
        osc.stop(audioCtx.currentTime + 0.2);
      } catch (e) {}
    }

    function postTick() {
      const elapsedMs = Date.now() - startTime;
      window.parent.postMessage({
        type: 'webview-live-tick',
        instanceId,
        elapsedMs,
        ticks,
        score,
        token
      }, '*');
    }

    setInterval(() => {
      ticks += 1;
      score += 5;
      const elapsedMs = Date.now() - startTime;
      document.getElementById('elapsed').textContent = fmt(elapsedMs);
      document.getElementById('ticks').textContent = String(ticks);
      document.getElementById('score').textContent = String(score);
      if (ticks % 2 === 0) playChime();
      postTick();
    }, 1000);

    document.getElementById('burstBtn').addEventListener('click', () => {
      score += 25;
      pulseBoost = 1;
      document.getElementById('score').textContent = String(score);
      postTick();
    });

    document.getElementById('audioBtn').addEventListener('click', (e) => {
      audioEnabled = !audioEnabled;
      e.currentTarget.textContent = audioEnabled ? 'เสียงติ๊ก: เปิด' : 'เสียงติ๊ก: ปิด';
      if (audioEnabled) playChime();
    });

    function frame() {
      const cx = w / 2;
      const cy = h / 2;
      const grad = ctx.createRadialGradient(cx, cy, 40, cx, cy, Math.max(w, h) * 0.7);
      grad.addColorStop(0, '#0a254d');
      grad.addColorStop(0.55, '#070f22');
      grad.addColorStop(1, '#04070e');
      ctx.fillStyle = grad;
      ctx.fillRect(0, 0, w, h);

      ctx.strokeStyle = 'rgba(56, 189, 248, 0.14)';
      ctx.lineWidth = 1;
      for (let r = 150; r <= 420; r += 90) {
        ctx.beginPath();
        ctx.arc(cx, cy, r + pulseBoost * 18, 0, Math.PI * 2);
        ctx.stroke();
      }
      pulseBoost *= 0.92;

      for (const s of stars) {
        s.angle += s.speed;
        const x = cx + Math.cos(s.angle) * s.radius;
        const y = cy + Math.sin(s.angle) * s.radius * 0.72;
        ctx.fillStyle = 'hsla(' + s.hue + ', 85%, 78%, ' + s.alpha + ')';
        ctx.beginPath();
        ctx.arc(x, y, s.size, 0, Math.PI * 2);
        ctx.fill();
      }

      requestAnimationFrame(frame);
    }
    requestAnimationFrame(frame);
  </script>
</body>
</html>`;
}
