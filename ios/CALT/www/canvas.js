/**
 * MathCanvas ink engine — iPad-first.
 *
 * - Dual layers: paper (grid) + ink (strokes). Eraser clears ink only
 *   (destination-out), never "paints white" over the page.
 * - perfect-freehand for pressure / velocity tapering.
 * - Low latency: desynchronized canvas, coalesced + predicted points,
 *   pointerrawupdate when available, rAF live stroke.
 *
 * Version: ipad-ink-10
 *
 * Fast handwriting path + Pencil tip double-tap → toggle eraser.
 * (Safari cannot receive Apple Pencil *barrel* double-tap — native-only API.
 *  Tip double-tap on the canvas is the web-compatible equivalent.)
 *
 * ipad-ink-10: stamp every stroke immediately (no post-letter delay),
 * stronger palm / text-selection lock, erase first tip-tap on double-tap.
 */

class MathCanvas {
  constructor(canvasElement, options = {}) {
    this.canvas = canvasElement;
    // Prefer low-latency compositor path (Safari / Chrome on iPad)
    this.ctx = this.canvas.getContext('2d', {
      alpha: true,
      desynchronized: true,
      willReadFrequently: false,
    }) || this.canvas.getContext('2d', { alpha: true });

    this.tool = options.tool || 'pen';
    this._toolBeforeEraser = 'pen';
    this.color = options.color || '#0f172a';
    this.size = Number(options.size) || 2.5;
    this.gridType = options.gridType || 'blank';
    this.isDarkMode = options.isDarkMode || false;
    this._onToolChange = typeof options.onToolChange === 'function' ? options.onToolChange : null;

    // Pencil tip double-tap → eraser (barrel double-tap is not exposed to Safari)
    this._lastPenTap = null; // { t, x, y, pts }
    this._suppressStroke = false;
    this._strokeStart = null; // { t, x, y }

    this.isDrawing = false;
    this.activePointerId = null;
    this._penDown = false;

    // Offscreen ink layer (strokes only — eraser punches holes here)
    this.inkCanvas = document.createElement('canvas');
    this.inkCtx = this.inkCanvas.getContext('2d', { alpha: true });
    // Cached paper/grid — redraw only on resize / theme / grid change
    this.paperCanvas = document.createElement('canvas');
    this.paperCtx = this.paperCanvas.getContext('2d', { alpha: false });
    this._paperDirty = true;

    // Live stroke points: [x, y, pressure]
    this.strokePoints = [];
    this._raf = 0;
    this._needsPaint = false;
    this._predictedTail = [];

    this.history = [];
    this.historyStep = -1;
    this.maxHistory = 16;
    this._saveTimer = 0;
    this._pendingCommit = null;

    // Palm rejection — Excalidraw-style pen mode
    this.penDetected = !!options.penDetected;
    const storedPen = localStorage.getItem('mathcanvas_pen_mode');
    this.penMode = options.penMode != null ? !!options.penMode : storedPen === '1';
    // Auto-enable pen mode the first time Apple Pencil / stylus is seen
    this._autoPenMode = options.autoPenMode !== false;
    this._penSeenAt = 0;
    this._palmRejectMs = 4000; // keep palm dead after Pencil lift
    this._minTouchForce = 0.08;
    this._maxTouchRadius = 22;
    this._onPenModeChange = typeof options.onPenModeChange === 'function'
      ? options.onPenModeChange
      : null;

    // Manual finger-scroll (disabled under Pencil — palm was scrolling the page)
    this._scrollDrag = null;
    // Scribble / text-select steal lock — held for entire penMode session
    this._scribbleLocked = [];
    this._selectionGuardUntil = 0;
    this._onDocSelectStart = (e) => {
      if (this._shouldBlockSelection()) e.preventDefault();
    };
    this._onSelectionChange = () => {
      if (!this._shouldBlockSelection()) return;
      try {
        const sel = window.getSelection && window.getSelection();
        if (sel && sel.rangeCount) sel.removeAllRanges();
      } catch (_) {}
    };
    // Capture-phase: palm on problem text / OCR fields must not start Safari selection
    this._onPalmTouchCapture = (e) => {
      if (!this._shouldBlockSelection()) return;
      const t = e.target;
      if (!t || !t.closest) return;
      // Canvas / scroll surface — always absorb
      if (t.closest('#math-canvas, #canvas-scroll, #workspace-canvas-panel')) {
        if (e.cancelable) e.preventDefault();
        return;
      }
      // Still allow deliberate taps on real controls (not text selection)
      if (t.closest('button, a, input, textarea, select, label, [role="button"]')) return;
      if (e.cancelable) e.preventDefault();
    };

    this.pageHeightCss = 0;
    this.scrollEl = this.canvas.parentElement;
    this._dpr = 1;
    this._cssW = 0;
    this._cssH = 0;

    this.init();
  }

  init() {
    this.resize();
    window.addEventListener('resize', () => this.resize(true));

    const opts = { passive: false };
    this.canvas.addEventListener('pointerdown', (e) => this.handlePointerDown(e), opts);
    this.canvas.addEventListener('pointermove', (e) => this.handlePointerMove(e), opts);
    this.canvas.addEventListener('pointerup', (e) => this.handlePointerUp(e), opts);
    this.canvas.addEventListener('pointercancel', (e) => this.handlePointerUp(e), opts);
    // Do NOT end strokes on pointerleave — Pencil hover / tilt fires leave mid-glyph
    // and makes letters "instant finish". pointerup / cancel / lostcapture are enough.
    this.canvas.addEventListener('lostpointercapture', (e) => {
      if (this.isDrawing && e.pointerId === this.activePointerId) this.handlePointerUp(e);
    }, opts);

    // Higher-rate stylus samples on supporting browsers (Chrome / some WebKit)
    this.canvas.addEventListener('pointerrawupdate', (e) => this.handlePointerMove(e), opts);

    // Stop Safari from turning Pencil / palm into text selection / Copy·Look Up
    const blockSelect = (e) => { e.preventDefault(); };
    this.canvas.addEventListener('selectstart', blockSelect);
    this.canvas.addEventListener('gesturestart', blockSelect);
    this.canvas.addEventListener('gesturechange', blockSelect);
    this.canvas.addEventListener('gestureend', blockSelect);
    this.canvas.addEventListener('contextmenu', blockSelect);
    this.canvas.addEventListener('touchforcechange', (e) => {
      if (this.penMode || this._penDown) e.preventDefault();
    }, { passive: false });
    document.addEventListener('selectstart', this._onDocSelectStart, true);
    document.addEventListener('selectionchange', this._onSelectionChange);
    document.addEventListener('touchstart', this._onPalmTouchCapture, { capture: true, passive: false });
    document.addEventListener('touchmove', this._onPalmTouchCapture, { capture: true, passive: false });
    document.addEventListener('pointerdown', this._onPalmTouchCapture, { capture: true, passive: false });
    if (this.scrollEl) {
      this.scrollEl.addEventListener('selectstart', blockSelect);
      this.scrollEl.addEventListener('contextmenu', (e) => {
        if (this._shouldBlockSelection()) e.preventDefault();
      });
      this.scrollEl.style.webkitUserSelect = 'none';
      this.scrollEl.style.userSelect = 'none';
      this.scrollEl.style.webkitTouchCallout = 'none';
      this.scrollEl.style.webkitTapHighlightColor = 'transparent';
    }
    const panel = this.canvas.closest('#workspace-canvas-panel');
    if (panel) {
      panel.addEventListener('selectstart', blockSelect);
      panel.addEventListener('contextmenu', (e) => {
        if (this._shouldBlockSelection()) e.preventDefault();
      });
      panel.style.webkitUserSelect = 'none';
      panel.style.userSelect = 'none';
      panel.style.webkitTouchCallout = 'none';
      panel.style.webkitTapHighlightColor = 'transparent';
    }

    this.canvas.style.cursor = 'crosshair';
    this.canvas.style.webkitUserSelect = 'none';
    this.canvas.style.userSelect = 'none';
    this.canvas.style.webkitTouchCallout = 'none';
    this.canvas.style.webkitTapHighlightColor = 'transparent';
    this.canvas.setAttribute('tabindex', '-1');
    this.canvas.setAttribute('aria-hidden', 'false');
    // Hint iPadOS Scribble to leave this surface alone
    this.canvas.setAttribute('autocomplete', 'off');
    this.canvas.setAttribute('autocorrect', 'off');
    this.canvas.setAttribute('spellcheck', 'false');
    this._syncTouchAction();

    // Restore pen mode preference (auto-on after prior pen use)
    if (localStorage.getItem('mathcanvas_pen_mode') === '1' || this.penMode) {
      this.setPenMode(true, { persist: false });
    } else {
      this._emitPenMode();
    }
    this.saveState();
    this.paint();
  }

  _syncTouchAction() {
    // ALWAYS none — CSS pan-y makes Apple Pencil scroll the page on Safari/iPadOS.
    // Finger scroll in penMode is handled in JS (_scrollDrag).
    this.canvas.style.touchAction = 'none';
    this.canvas.classList.toggle('pen-mode', this.penMode);
  }

  setPenMode(on, { persist = true } = {}) {
    this.penMode = !!on;
    if (this.penMode) this.penDetected = true;
    if (persist) localStorage.setItem('mathcanvas_pen_mode', this.penMode ? '1' : '0');
    document.body.classList.toggle('mc-pen-mode', this.penMode);
    document.body.classList.toggle('mc-drawing', this.penMode || this.isDrawing);
    this._syncTouchAction();
    if (this.penMode) this._suppressTextSteal();
    else this._restoreTextSteal({ force: true });
    this._emitPenMode();
  }

  togglePenMode() {
    this.setPenMode(!this.penMode);
    return this.penMode;
  }

  _emitPenMode() {
    if (this._onPenModeChange) {
      try {
        this._onPenModeChange({
          penMode: this.penMode,
          penDetected: this.penDetected,
        });
      } catch (_) {}
    }
  }

  _shouldBlockSelection() {
    if (this.penMode || this.isDrawing || this._penDown) return true;
    return performance.now() < this._selectionGuardUntil
      || (this._penSeenAt > 0 && performance.now() - this._penSeenAt < this._palmRejectMs);
  }

  _markPenSeen() {
    this._penSeenAt = performance.now();
    this._selectionGuardUntil = this._penSeenAt + this._palmRejectMs;
    const first = !this.penDetected;
    this.penDetected = true;
    if (this._autoPenMode && !this.penMode) {
      this.setPenMode(true);
    } else if (first) {
      this._emitPenMode();
    }
  }

  /** Kill iPadOS Scribble / text selection that steals Pencil from the canvas. */
  _suppressTextSteal() {
    document.body.classList.add('mc-drawing');
    if (this.penMode) document.body.classList.add('mc-pen-mode');
    this._selectionGuardUntil = performance.now() + this._palmRejectMs;

    // Cheap path when already locked for penMode — avoid DOM thrash every letter
    if (this._scribbleLocked.length) {
      const ae = document.activeElement;
      if (ae && ae !== this.canvas) {
        const tag = (ae.tagName || '').toLowerCase();
        if (tag === 'input' || tag === 'textarea' || ae.isContentEditable) {
          try { ae.blur(); } catch (_) {}
        }
      }
      try {
        const sel = window.getSelection && window.getSelection();
        if (sel && sel.rangeCount) sel.removeAllRanges();
      } catch (_) {}
      return;
    }

    try {
      const sel = window.getSelection && window.getSelection();
      if (sel && sel.rangeCount) sel.removeAllRanges();
    } catch (_) {}

    const ae = document.activeElement;
    if (ae && ae !== this.canvas && typeof ae.blur === 'function') {
      const tag = (ae.tagName || '').toLowerCase();
      if (tag === 'input' || tag === 'textarea' || ae.isContentEditable) {
        try { ae.blur(); } catch (_) {}
      }
    }

    const nodes = document.querySelectorAll(
      '#ocr-latex-output, #practice-chat-input, #quiz-answer, #import-paste-area, textarea, input[type="text"]'
    );
    nodes.forEach((el) => {
      if (!el || el.dataset.mcScribbleLock === '1') return;
      el.dataset.mcScribbleLock = '1';
      el.dataset.mcWasReadonly = el.readOnly ? '1' : '0';
      try { el.readOnly = true; } catch (_) {}
      this._scribbleLocked.push(el);
    });

    if (document.activeElement !== this.canvas) {
      try { this.canvas.focus({ preventScroll: true }); } catch (_) {
        try { this.canvas.focus(); } catch (__) {}
      }
    }
  }

  _restoreTextSteal({ force = false } = {}) {
    // Keep lock for whole penMode session — no per-letter unlock work
    if (this.penMode && !force) return;
    document.body.classList.remove('mc-drawing');
    document.body.classList.remove('mc-pen-mode');
    const locked = this._scribbleLocked.splice(0);
    locked.forEach((el) => {
      try {
        if (el.dataset.mcWasReadonly !== '1') el.readOnly = false;
      } catch (_) {}
      delete el.dataset.mcScribbleLock;
      delete el.dataset.mcWasReadonly;
    });
    try {
      const sel = window.getSelection && window.getSelection();
      if (sel && sel.rangeCount) sel.removeAllRanges();
    } catch (_) {}
  }

  getStrokeFn() {
    return (typeof getStroke === 'function' && getStroke)
      || (window.PerfectFreehand && window.PerfectFreehand.getStroke)
      || null;
  }

  addPage(extraCss = 700) {
    const viewH = this.scrollEl ? this.scrollEl.clientHeight : 480;
    this.pageHeightCss = Math.max(this.pageHeightCss || viewH, viewH) + Math.max(400, extraCss);
    this.resize(true);
    if (this.scrollEl) {
      this.scrollEl.scrollTo({ top: this.scrollEl.scrollHeight, behavior: 'smooth' });
    }
  }

  maybeExtendForY(yCss) {
    if (!this.pageHeightCss) return;
    // Never resize mid-stroke — that hitch kills handwriting speed.
    // Queue extend and apply on pointerup / idle.
    if (yCss > this.pageHeightCss - 140) {
      this._pendingExtend = true;
    }
  }

  _flushPageExtend() {
    if (!this._pendingExtend || this.isDrawing) return;
    this._pendingExtend = false;
    this.pageHeightCss += 500;
    this.resize(true);
  }

  shouldIgnorePointer(e) {
    const type = e.pointerType || 'mouse';
    const now = performance.now();

    if (type === 'pen') {
      this._penSeenAt = now;
      return false;
    }

    // Mouse always allowed (desktop)
    if (type === 'mouse') return false;

    if (type !== 'touch') return false;

    // Excalidraw penMode: touch never draws — finger is for scroll / UI
    if (this.penMode) return true;

    // PixelForge / WeaveJS: reject palm while a pen stroke is active / recently ended
    if (this._penDown) return true;
    if (now - this._penSeenAt < this._palmRejectMs) return true;

    // Contact-size palm heuristic (Excalidraw capacitive gate)
    const rx = e.width || 0;
    const ry = e.height || 0;
    if (Math.max(rx, ry) >= this._maxTouchRadius) return true;

    if (typeof e.pressure === 'number' && e.pressure > 0 && e.pressure < this._minTouchForce) {
      return true;
    }
    if (this.isDrawing && this.activePointerId != null && e.pointerId !== this.activePointerId) {
      return true;
    }
    return false;
  }

  resize(preserveContent = false) {
    let oldInk = null;
    if (preserveContent && this.inkCanvas.width > 0) {
      oldInk = document.createElement('canvas');
      oldInk.width = this.inkCanvas.width;
      oldInk.height = this.inkCanvas.height;
      oldInk.getContext('2d').drawImage(this.inkCanvas, 0, 0);
    }

    this.scrollEl = this.canvas.parentElement;
    const viewW = this.scrollEl ? this.scrollEl.clientWidth : 320;
    const viewH = this.scrollEl ? this.scrollEl.clientHeight : 480;
    const dpr = Math.min(window.devicePixelRatio || 1, 3);
    this._dpr = dpr;
    const width = Math.max(320, Math.floor(viewW));
    if (!this.pageHeightCss || this.pageHeightCss < viewH) {
      this.pageHeightCss = Math.max(Math.floor(viewH * 1.75), 1100);
    }
    const height = Math.max(viewH, Math.floor(this.pageHeightCss));
    this.pageHeightCss = height;
    this._cssW = width;
    this._cssH = height;

    const bw = Math.floor(width * dpr);
    const bh = Math.floor(height * dpr);
    this.canvas.width = bw;
    this.canvas.height = bh;
    this.canvas.style.width = `${width}px`;
    this.canvas.style.height = `${height}px`;

    this.inkCanvas.width = bw;
    this.inkCanvas.height = bh;
    this.paperCanvas.width = bw;
    this.paperCanvas.height = bh;
    this._paperDirty = true;

    this.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    this.inkCtx.setTransform(dpr, 0, 0, dpr, 0, 0);
    this.paperCtx.setTransform(dpr, 0, 0, dpr, 0, 0);

    if (oldInk) {
      const destW = Math.min(width, oldInk.width / dpr);
      const destH = Math.min(height, oldInk.height / dpr);
      this.inkCtx.drawImage(
        oldInk,
        0, 0, Math.min(oldInk.width, destW * dpr), Math.min(oldInk.height, destH * dpr),
        0, 0, destW, destH,
      );
    }

    this.paint();
  }

  setTool(tool, { emit = true } = {}) {
    if (tool !== 'eraser' && tool) this._toolBeforeEraser = tool;
    this.tool = tool;
    if (emit && this._onToolChange) {
      try { this._onToolChange(tool); } catch (_) {}
    }
  }

  /** Toggle eraser ↔ last ink tool (pen / highlighter). */
  toggleEraser() {
    if (this.tool === 'eraser') {
      this.setTool(this._toolBeforeEraser || 'pen');
    } else {
      this._toolBeforeEraser = this.tool || 'pen';
      this.setTool('eraser');
    }
    return this.tool;
  }

  setColor(color) {
    this.color = color;
    if (this.tool === 'eraser') this.tool = 'pen';
  }

  setSize(size) {
    this.size = Number(size) || 2.5;
  }

  setGridType(type) {
    this.gridType = type;
    this._paperDirty = true;
    this.paint();
  }

  setDarkMode(isDark) {
    this.isDarkMode = isDark;
    if (isDark && (this.color === '#1e293b' || this.color === '#0f172a' || this.color === '#000000')) {
      this.color = '#f8fafc';
    } else if (!isDark && this.color === '#f8fafc') {
      this.color = '#0f172a';
    }
    this._paperDirty = true;
    this.paint();
  }

  getPointerPos(e) {
    const rect = this.canvas.getBoundingClientRect();
    return {
      x: e.clientX - rect.left,
      y: e.clientY - rect.top,
      pressure: this._pressure(e),
    };
  }

  _pressure(e) {
    // Apple Pencil reports 0–1; mouse often reports 0.5 or 0
    let p = typeof e.pressure === 'number' ? e.pressure : 0.5;
    if ((e.pointerType || '') === 'mouse' && (p === 0 || p === 0.5)) p = 0.5;
    if ((e.pointerType || '') === 'pen' && p <= 0) p = 0.2;
    return Math.max(0.01, Math.min(1, p));
  }

  strokeSize() {
    const base = this.size || 2.5;
    if (this.tool === 'eraser') return Math.max(22, base * 8);
    if (this.tool === 'highlighter') return Math.max(18, base * 6);
    // Pen: perfect-freehand size in CSS px
    return Math.max(3.5, base * 2.2);
  }

  freehandOptions(last = false) {
    const size = this.strokeSize();
    if (this.tool === 'eraser') {
      return {
        size,
        thinning: 0.1,
        smoothing: 0.4,
        streamline: 0.35,
        simulatePressure: false,
        last,
      };
    }
    if (this.tool === 'highlighter') {
      return {
        size,
        thinning: 0.15,
        smoothing: 0.55,
        streamline: 0.45,
        simulatePressure: true,
        last,
      };
    }
    return {
      size,
      thinning: 0.55,
      smoothing: 0.55,
      streamline: 0.45,
      easing: (t) => t,
      start: { taper: 12, cap: true },
      end: { taper: 12, cap: true },
      simulatePressure: true,
      last,
    };
  }

  /** Draw a freehand outline polygon onto a 2d context (CSS-pixel space). */
  fillOutline(ctx, outline, { color, alpha = 1, eraser = false } = {}) {
    if (!outline || outline.length < 2) return;
    ctx.save();
    ctx.globalAlpha = alpha;
    if (eraser) {
      ctx.globalCompositeOperation = 'destination-out';
      ctx.fillStyle = '#000';
    } else {
      ctx.globalCompositeOperation = 'source-over';
      ctx.fillStyle = color;
    }
    ctx.beginPath();
    ctx.moveTo(outline[0][0], outline[0][1]);
    for (let i = 1; i < outline.length; i++) {
      const [x0, y0] = outline[i];
      const [x1, y1] = outline[(i + 1) % outline.length];
      ctx.quadraticCurveTo(x0, y0, (x0 + x1) / 2, (y0 + y1) / 2);
    }
    ctx.closePath();
    ctx.fill();
    ctx.restore();
  }

  /** Fallback when perfect-freehand is missing — round polyline. */
  strokeFallback(ctx, points, { color, alpha = 1, eraser = false, width = 4 } = {}) {
    if (!points.length) return;
    ctx.save();
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';
    ctx.lineWidth = width;
    ctx.globalAlpha = alpha;
    if (eraser) {
      ctx.globalCompositeOperation = 'destination-out';
      ctx.strokeStyle = '#000';
    } else {
      ctx.globalCompositeOperation = 'source-over';
      ctx.strokeStyle = color;
    }
    ctx.beginPath();
    ctx.moveTo(points[0][0], points[0][1]);
    for (let i = 1; i < points.length; i++) {
      ctx.lineTo(points[i][0], points[i][1]);
    }
    ctx.stroke();
    // Dot for single point
    if (points.length === 1) {
      ctx.beginPath();
      ctx.arc(points[0][0], points[0][1], width / 2, 0, Math.PI * 2);
      ctx.fillStyle = eraser ? '#000' : color;
      ctx.fill();
    }
    ctx.restore();
  }

  renderStrokeInto(ctx, points, { last = false, predicted = [], forceEraser = false } = {}) {
    const pts = predicted.length ? points.concat(predicted) : points;
    if (!pts.length) return;
    const getStroke = this.getStrokeFn();
    const eraser = forceEraser || this.tool === 'eraser';
    const alpha = (!forceEraser && this.tool === 'highlighter') ? 0.35 : 1;
    const color = this.color;
    const opts = forceEraser
      ? {
          size: Math.max(14, this.strokeSize()),
          thinning: 0.1,
          smoothing: 0.35,
          streamline: 0.3,
          simulatePressure: false,
          last,
        }
      : this.freehandOptions(last);

    if (getStroke) {
      const outline = getStroke(pts, opts);
      this.fillOutline(ctx, outline, { color, alpha, eraser });
    } else {
      this.strokeFallback(ctx, pts, {
        color,
        alpha,
        eraser,
        width: (forceEraser ? Math.max(14, this.strokeSize()) : this.strokeSize())
          * (pts[pts.length - 1]?.[2] || 0.5),
      });
    }
  }

  schedulePaint() {
    this._needsPaint = true;
    if (this._raf) return;
    this._raf = requestAnimationFrame(() => {
      this._raf = 0;
      if (this._needsPaint) {
        this._needsPaint = false;
        this.paint();
      }
    });
  }

  _ensurePaper() {
    if (!this._paperDirty) return;
    const w = this._cssW;
    const h = this._cssH;
    this.drawPaper(this.paperCtx, w, h);
    this._paperDirty = false;
  }

  /** Composite paper + ink + live stroke onto the visible canvas. */
  paint() {
    const w = this._cssW;
    const h = this._cssH;
    const ctx = this.ctx;
    this._ensurePaper();

    // Cached paper (no per-frame grid rebuild)
    ctx.save();
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.drawImage(this.paperCanvas, 0, 0);
    ctx.drawImage(this.inkCanvas, 0, 0);
    ctx.restore();
    ctx.setTransform(this._dpr, 0, 0, this._dpr, 0, 0);

    // Live stroke — eraser previews as real holes (destination-out on a temp ink copy)
    if (this.strokePoints.length) {
      if (this.tool === 'eraser') {
        if (!this._erasePreview) {
          this._erasePreview = document.createElement('canvas');
          this._erasePreviewCtx = this._erasePreview.getContext('2d', { alpha: true });
        }
        const ep = this._erasePreview;
        const epx = this._erasePreviewCtx;
        if (ep.width !== this.inkCanvas.width || ep.height !== this.inkCanvas.height) {
          ep.width = this.inkCanvas.width;
          ep.height = this.inkCanvas.height;
        }
        epx.setTransform(1, 0, 0, 1, 0, 0);
        epx.clearRect(0, 0, ep.width, ep.height);
        epx.drawImage(this.inkCanvas, 0, 0);
        epx.setTransform(this._dpr, 0, 0, this._dpr, 0, 0);
        this.renderStrokeInto(epx, this.strokePoints, {
          last: false,
          predicted: this._predictedTail,
        });
        ctx.save();
        ctx.setTransform(1, 0, 0, 1, 0, 0);
        ctx.drawImage(this.paperCanvas, 0, 0);
        ctx.drawImage(ep, 0, 0);
        ctx.restore();
        ctx.setTransform(this._dpr, 0, 0, this._dpr, 0, 0);
      } else {
        this.renderStrokeInto(ctx, this.strokePoints, {
          last: false,
          predicted: this._predictedTail,
        });
      }
    }
  }

  drawPaper(ctx, w, h) {
    ctx.save();
    ctx.setTransform(this._dpr, 0, 0, this._dpr, 0, 0);
    ctx.globalCompositeOperation = 'source-over';
    ctx.globalAlpha = 1;
    ctx.fillStyle = this.isDarkMode ? '#0f172a' : '#ffffff';
    ctx.fillRect(0, 0, w, h);

    if (this.gridType === 'grid') {
      ctx.strokeStyle = this.isDarkMode ? 'rgba(255,255,255,0.06)' : 'rgba(148, 163, 184, 0.25)';
      ctx.lineWidth = 1;
      ctx.beginPath();
      for (let x = 0; x < w; x += 24) {
        ctx.moveTo(x, 0);
        ctx.lineTo(x, h);
      }
      for (let y = 0; y < h; y += 24) {
        ctx.moveTo(0, y);
        ctx.lineTo(w, y);
      }
      ctx.stroke();
    } else if (this.gridType === 'lined') {
      ctx.strokeStyle = this.isDarkMode ? 'rgba(56, 189, 248, 0.15)' : 'rgba(59, 130, 246, 0.2)';
      ctx.lineWidth = 1;
      ctx.beginPath();
      for (let y = 40; y < h; y += 32) {
        ctx.moveTo(0, y);
        ctx.lineTo(w, y);
      }
      ctx.stroke();
      ctx.strokeStyle = this.isDarkMode ? 'rgba(244, 63, 94, 0.2)' : 'rgba(244, 63, 94, 0.3)';
      ctx.beginPath();
      ctx.moveTo(48, 0);
      ctx.lineTo(48, h);
      ctx.stroke();
    }
    ctx.restore();
  }

  _appendPoint(pos) {
    const last = this.strokePoints[this.strokePoints.length - 1];
    if (last) {
      const dx = pos.x - last[0];
      const dy = pos.y - last[1];
      // Slightly larger threshold → fewer freehand points → faster live ink
      if (dx * dx + dy * dy < 1.0) {
        last[2] = pos.pressure;
        return;
      }
    }
    this.strokePoints.push([pos.x, pos.y, pos.pressure]);
    this.maybeExtendForY(pos.y);
  }

  handlePointerDown(e) {
    const type = e.pointerType || 'mouse';

    // Always claim pen/mouse — stops Safari selection / Scribble steal
    if (type === 'pen' || type === 'mouse') {
      e.preventDefault();
      this._suppressTextSteal();
    }

    // Pen mode + palm/finger on canvas: ABSORB — do not scroll.
    // (Previously palm started a scroll-drag under the Pencil → felt like lag.)
    if (type === 'touch' && this.penMode) {
      e.preventDefault();
      this._scrollDrag = null;
      return;
    }

    if (this.shouldIgnorePointer(e)) {
      e.preventDefault();
      return;
    }
    if (this.isDrawing && e.pointerId !== this.activePointerId) {
      e.preventDefault();
      return;
    }

    e.preventDefault();
    this._scrollDrag = null;
    this._suppressTextSteal();
    // A pointer may already be inactive when WebKit dispatches the event.
    // Keep drawing on the canvas even when capture outside it is unavailable.
    try { this.canvas.setPointerCapture(e.pointerId); } catch (_) {}
    this.isDrawing = true;
    this.activePointerId = e.pointerId;
    this._penDown = type === 'pen';
    this._suppressStroke = false;
    if (type === 'pen') this._markPenSeen();

    const pos = this.getPointerPos(e);
    const now = performance.now();

    // Tip double-tap (web stand-in for Pencil barrel double-tap): toggle eraser
    if (type === 'pen' && this._lastPenTap) {
      const dt = now - this._lastPenTap.t;
      const dx = pos.x - this._lastPenTap.x;
      const dy = pos.y - this._lastPenTap.y;
      if (dt > 30 && dt < 420 && (dx * dx + dy * dy) < 36 * 36) {
        // First tap was already stamped — punch it out so writing stays clean
        const prev = this._lastPenTap;
        this._lastPenTap = null;
        if (prev.pts && prev.pts.length) {
          this.renderStrokeInto(this.inkCtx, prev.pts, {
            last: false,
            predicted: [],
            forceEraser: true,
          });
        }
        this.toggleEraser();
        this._suppressStroke = true; // don't leave a second tap-dot
        this.strokePoints = [];
        this._predictedTail = [];
        this._strokeStart = { t: now, x: pos.x, y: pos.y };
        this.schedulePaint();
        return;
      }
    }

    this._strokeStart = { t: now, x: pos.x, y: pos.y };
    this.strokePoints = [[pos.x, pos.y, pos.pressure]];
    this._predictedTail = [];
    this.schedulePaint();
  }

  handlePointerMove(e) {
    // Leftover scroll-drag from older builds — cancel if any
    if (this._scrollDrag) {
      this._scrollDrag = null;
    }

    if (!this.isDrawing || e.pointerId !== this.activePointerId) return;
    if (e.pointerType === 'touch' && this.penMode) return;
    e.preventDefault();

    const coalesced = (typeof e.getCoalescedEvents === 'function' && e.getCoalescedEvents().length)
      ? e.getCoalescedEvents()
      : [e];

    for (const ev of coalesced) {
      this._appendPoint(this.getPointerPos(ev));
    }

    // Predicted points — draw ahead of the tip (Apple Notes trick); discarded next frame
    this._predictedTail = [];
    if (typeof e.getPredictedEvents === 'function') {
      try {
        const preds = e.getPredictedEvents();
        for (const ev of preds) {
          const p = this.getPointerPos(ev);
          this._predictedTail.push([p.x, p.y, p.pressure]);
        }
      } catch (_) {}
    }

    this.schedulePaint();
  }

  handlePointerUp(e) {
    if (this._scrollDrag && (!e || e.pointerId === this._scrollDrag.id)) {
      try {
        if (this._scrollDrag.id != null) this.canvas.releasePointerCapture(this._scrollDrag.id);
      } catch (_) {}
      this._scrollDrag = null;
      return;
    }

    if (!this.isDrawing || (e && e.pointerId != null && e.pointerId !== this.activePointerId)) return;

    // Free Pencil FIRST — next letter can start immediately
    const pts = this.strokePoints;
    const suppressed = this._suppressStroke;
    const start = this._strokeStart;
    const wasPen = this._penDown;
    this.isDrawing = false;
    this._penDown = false;
    this._suppressStroke = false;
    const pid = this.activePointerId;
    this.activePointerId = null;
    this.strokePoints = [];
    this._predictedTail = [];
    this._strokeStart = null;
    try {
      if (pid != null) this.canvas.releasePointerCapture(pid);
    } catch (_) {}

    // Double-tap second hit — no ink
    if (suppressed) {
      this.schedulePaint();
      this.scheduleSaveState();
      return;
    }

    // Stamp ink immediately — no post-letter delay (faster handwriting)
    if (pts.length) {
      this.renderStrokeInto(this.inkCtx, pts, { last: false, predicted: [] });
    }

    // Remember tip taps for double-tap → eraser (ink already stamped; 2nd tap punches it out)
    if (wasPen && start && pts.length) {
      const end = pts[pts.length - 1];
      const dur = performance.now() - start.t;
      let travel = 0;
      for (let i = 1; i < pts.length; i++) {
        const dx = pts[i][0] - pts[i - 1][0];
        const dy = pts[i][1] - pts[i - 1][1];
        travel += Math.hypot(dx, dy);
      }
      const span = Math.hypot(end[0] - start.x, end[1] - start.y);
      if (dur < 240 && travel < 16 && span < 14) {
        this._lastPenTap = {
          t: performance.now(),
          x: start.x,
          y: start.y,
          pts: pts.slice(),
        };
      } else {
        this._lastPenTap = null;
      }
    }

    this.schedulePaint();
    // Coalesce undo after a writing pause (not after every letter)
    this.scheduleSaveState();
    // Page grow only after the stroke — never mid-letter
    if (this._pendingExtend) {
      setTimeout(() => this._flushPageExtend(), 0);
    }
  }

  /** GPU canvas clone — far cheaper than getImageData on retina iPads. */
  _cloneInk() {
    const snap = document.createElement('canvas');
    snap.width = this.inkCanvas.width;
    snap.height = this.inkCanvas.height;
    const sctx = snap.getContext('2d');
    if (sctx) sctx.drawImage(this.inkCanvas, 0, 0);
    return snap;
  }

  _restoreInk(snap) {
    this.inkCtx.save();
    this.inkCtx.setTransform(1, 0, 0, 1, 0, 0);
    this.inkCtx.clearRect(0, 0, this.inkCanvas.width, this.inkCanvas.height);
    if (snap) this.inkCtx.drawImage(snap, 0, 0);
    this.inkCtx.restore();
    this.inkCtx.setTransform(this._dpr, 0, 0, this._dpr, 0, 0);
  }

  _cancelSaveTimer() {
    if (!this._saveTimer) return;
    if (this._saveTimerKind === 'idle' && typeof cancelIdleCallback === 'function') {
      cancelIdleCallback(this._saveTimer);
    } else {
      clearTimeout(this._saveTimer);
    }
    this._saveTimer = 0;
  }

  scheduleSaveState() {
    this._cancelSaveTimer();
    // Wait for a pause in writing (~0.5s) so fast letters aren't cloning the
    // full ink bitmap between every glyph.
    const run = () => {
      this._saveTimer = 0;
      this.saveState();
    };
    this._saveTimer = setTimeout(run, 480);
    this._saveTimerKind = 'timeout';
  }

  saveState() {
    // If a stroke started again, wait — don't hitch mid-glyph
    if (this.isDrawing) {
      this.scheduleSaveState();
      return;
    }
    this.historyStep++;
    if (this.historyStep < this.history.length) {
      this.history.length = this.historyStep;
    }
    this.history.push(this._cloneInk());
    if (this.history.length > this.maxHistory) {
      this.history.shift();
      this.historyStep--;
    }
  }

  undo() {
    if (this._saveTimer) {
      this._cancelSaveTimer();
      this.saveState();
    }
    if (this.historyStep > 0) {
      this.historyStep--;
      this._restoreInk(this.history[this.historyStep]);
      this.paint();
    }
  }

  redo() {
    if (this.historyStep < this.history.length - 1) {
      this.historyStep++;
      this._restoreInk(this.history[this.historyStep]);
      this.paint();
    }
  }

  clear() {
    this.inkCtx.save();
    this.inkCtx.setTransform(1, 0, 0, 1, 0, 0);
    this.inkCtx.clearRect(0, 0, this.inkCanvas.width, this.inkCanvas.height);
    this.inkCtx.restore();
    this.inkCtx.setTransform(this._dpr, 0, 0, this._dpr, 0, 0);
    this.paint();
    this.saveState();
  }

  redrawAll() {
    this.paint();
  }

  /**
   * Export PNG for OCR — paper + ink, crop to ink bbox + padding.
   */
  getImageDataUrl({ cropToInk = true, padding = 28 } = {}) {
    // Flatten to an offscreen bitmap at device pixels
    const flat = document.createElement('canvas');
    flat.width = this.canvas.width;
    flat.height = this.canvas.height;
    const fctx = flat.getContext('2d');
    // White paper for OCR (ignore dark mode / grid noise for recognition)
    fctx.fillStyle = '#ffffff';
    fctx.fillRect(0, 0, flat.width, flat.height);
    fctx.drawImage(this.inkCanvas, 0, 0);

    const w = flat.width;
    const h = flat.height;
    const src = fctx.getImageData(0, 0, w, h);
    let minX = w;
    let minY = h;
    let maxX = 0;
    let maxY = 0;
    const data = src.data;
    for (let y = 0; y < h; y++) {
      for (let x = 0; x < w; x++) {
        const i = (y * w + x) * 4;
        const r = data[i];
        const g = data[i + 1];
        const b = data[i + 2];
        const a = data[i + 3];
        if (a < 8) continue;
        if (r > 245 && g > 245 && b > 245) continue;
        if (x < minX) minX = x;
        if (y < minY) minY = y;
        if (x > maxX) maxX = x;
        if (y > maxY) maxY = y;
      }
    }

    let sx = 0;
    let sy = 0;
    let sw = w;
    let sh = h;
    if (cropToInk && maxX >= minX && maxY >= minY) {
      sx = Math.max(0, minX - padding);
      sy = Math.max(0, minY - padding);
      sw = Math.min(w - sx, maxX - minX + 1 + padding * 2);
      sh = Math.min(h - sy, maxY - minY + 1 + padding * 2);
    }

    const out = document.createElement('canvas');
    out.width = Math.max(1, sw);
    out.height = Math.max(1, sh);
    const octx = out.getContext('2d');
    octx.fillStyle = '#ffffff';
    octx.fillRect(0, 0, out.width, out.height);
    octx.drawImage(flat, sx, sy, sw, sh, 0, 0, sw, sh);
    return out.toDataURL('image/png');
  }
}

MathCanvas.INK_VERSION = 'ipad-ink-10';
