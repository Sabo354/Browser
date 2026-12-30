"use strict";
// Läuft in jedem Frame. Das Video bleibt im Browser (dadurch funktionieren auch Streams ohne
// direkte Datei-Adresse), Bild und Bedienung übernimmt der Player der App.
(() => {
  const MIN_W = 180, MIN_H = 100;
  const known = new Set();
  let port = null;
  let video = null;      // Video im App-Player
  let fsEl = null;
  let fit = "contain";
  let hadControls = false;
  let original = false;  // Nutzer will den Player der Seite
  let ticker = 0;
  let shadowStyle = null;
  const id = Math.random().toString(36).slice(2); // mehrere Frames teilen sich eine Verbindung zur App
  let showButton = true;

  // ---- Verbindung zur App ----
  function connect() {
    if (port) return port;
    try {
      port = browser.runtime.connectNative("browser");
      port.onMessage.addListener(onCommand);
      port.onDisconnect.addListener(() => { port = null; });
    } catch (e) { port = null; }
    return port;
  }
  function send(msg) { const p = connect(); if (p) { try { p.postMessage({ id, ...msg }); } catch (e) { port = null; } } }

  const num = (v) => (Number.isFinite(v) ? v : -1);
  function state(type) {
    const v = video;
    if (!v) return;
    let buffered = 0;
    for (let i = 0; i < v.buffered.length; i++) {
      if (v.buffered.start(i) <= v.currentTime + 0.5) buffered = Math.max(buffered, v.buffered.end(i));
    }
    let start = 0, end = num(v.duration);
    const live = v.duration === Infinity;
    if (live && v.seekable.length) { start = v.seekable.start(0); end = v.seekable.end(v.seekable.length - 1); }
    const tracks = [...v.textTracks].filter((t) => t.kind === "subtitles" || t.kind === "captions");
    send({
      type, title: pageTitle(), paused: v.paused, ended: v.ended,
      waiting: !v.paused && v.readyState < 3,
      time: num(v.currentTime), start: num(start), duration: num(end), live, buffered: num(buffered),
      rate: v.playbackRate, muted: v.muted, width: v.videoWidth, height: v.videoHeight, fit,
      tracks: tracks.map((t, i) => t.label || t.language || "Untertitel " + (i + 1)),
      track: tracks.findIndex((t) => t.mode === "showing"),
    });
  }
  function pageTitle() {
    try {
      const m = navigator.mediaSession && navigator.mediaSession.metadata;
      if (m && m.title) return m.title;
    } catch (e) {}
    return document.title || location.hostname;
  }

  // ---- Suche nach Videos, auch in Shadow DOM ----
  const shadow = (el) => el.openOrClosedShadowRoot || el.shadowRoot || null;
  function videosIn(root) {
    const out = [];
    if (root.nodeName === "VIDEO") out.push(root);
    const own = root.nodeType === 1 && shadow(root);
    if (own) out.push(...videosIn(own));
    for (const el of root.querySelectorAll("*")) {
      if (el.nodeName === "VIDEO") out.push(el);
      else { const s = shadow(el); if (s) out.push(...videosIn(s)); }
    }
    return out;
  }
  function best(root) {
    let top = null, score = -1;
    for (const v of videosIn(root)) {
      const r = v.getBoundingClientRect();
      const s = r.width * r.height * (v.paused ? 1 : 4) * (v.readyState > 0 ? 2 : 1);
      if (s > score) { top = v; score = s; }
    }
    return top;
  }

  // ---- Übernahme des Vollbilds ----
  function dress(v) {
    hadControls = v.controls;
    v.controls = false;
    v.setAttribute("data-spule-video", fit);
    for (let n = v; n && n !== fsEl; ) {
      n = n.parentNode || n.host;
      if (n && n.nodeType === 11) n = n.host;
      if (n && n.nodeType === 1) n.setAttribute("data-spule-anc", "");
    }
    if (fsEl !== v) fsEl.setAttribute("data-spule-fs", "");
    const root = v.getRootNode();
    if (root !== document && root.nodeType === 11) {
      shadowStyle = document.createElement("style");
      shadowStyle.textContent =
        "*{visibility:hidden!important}" +
        "video[data-spule-video][data-spule-video]{visibility:visible!important;position:fixed!important;inset:0!important;" +
        "width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;" +
        "transform:none!important;background:#000!important;z-index:2147483647!important}" +
        ["contain", "cover", "fill"].map((f) =>
          `video[data-spule-video="${f}"][data-spule-video]{object-fit:${f}!important}`).join("");
      root.appendChild(shadowStyle);
    }
  }
  function undress() {
    if (video) {
      video.removeAttribute("data-spule-video");
      if (hadControls) video.controls = true;
      for (let n = video; n; ) {
        n = n.parentNode || n.host;
        if (n && n.nodeType === 11) n = n.host;
        if (n && n.nodeType === 1) n.removeAttribute("data-spule-anc");
      }
    }
    if (fsEl) fsEl.removeAttribute("data-spule-fs");
    if (shadowStyle) { shadowStyle.remove(); shadowStyle = null; }
  }
  const EVENTS = ["play", "pause", "seeking", "seeked", "ratechange", "volumechange", "durationchange",
    "waiting", "playing", "ended", "resize", "loadedmetadata"];
  const onEvent = () => state("state");

  function enter(el, v) {
    fsEl = el; video = v;
    dress(v);
    EVENTS.forEach((e) => v.addEventListener(e, onEvent));
    state("enter");
    clearInterval(ticker);
    ticker = setInterval(tick, 250);
    placeButtons();
  }
  function leave() {
    if (!video) return;
    clearInterval(ticker);
    EVENTS.forEach((e) => video.removeEventListener(e, onEvent));
    undress();
    video = null; fsEl = null;
    send({ type: "exit" });
    placeButtons();
  }
  function tick() {
    if (!video) return;
    if (!video.isConnected) { // Seite hat das Video ausgetauscht (z. B. nächste Folge)
      const el = document.fullscreenElement;
      const next = el && best(el);
      if (next) { leave(); enter(el, next); } else leave();
      return;
    }
    state("state");
  }
  document.addEventListener("fullscreenchange", () => {
    const el = document.fullscreenElement;
    if (!el) { original = false; leave(); return; }
    if (el.nodeName === "IFRAME") { leave(); return; } // Das Skript im iframe übernimmt
    if (video && el === fsEl) return;
    leave();
    if (original) return;
    const v = best(el);
    if (v) enter(el, v);
  }, true);

  // Seiten erfahren nicht, dass die App im Hintergrund ist, und spielen weiter
  let background = false;
  for (const e of ["visibilitychange", "webkitvisibilitychange"]) {
    window.addEventListener(e, (ev) => { if (background && document.hidden) ev.stopImmediatePropagation(); }, true);
  }

  function onCommand(m) {
    if (m.type === "config") { showButton = m.button; background = m.background; placeButtons(); return; }
    const v = video;
    if (m.type === "exit") {
      if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
      return;
    }
    if (!v) return;
    switch (m.type) {
      case "play": v.play().catch(() => {}); break;
      case "pause": v.pause(); break;
      case "seek": {
        let max = Number.isFinite(v.duration) ? v.duration
          : v.seekable.length ? v.seekable.end(v.seekable.length - 1) : v.currentTime;
        v.currentTime = Math.min(Math.max(0, m.time), max);
        break;
      }
      case "rate": v.preservesPitch = true; v.playbackRate = m.rate; break;
      case "mute": v.muted = m.muted; if (!m.muted && v.volume === 0) v.volume = 1; break;
      case "fit": fit = m.fit; v.setAttribute("data-spule-video", fit); break;
      case "track": {
        const tracks = [...v.textTracks].filter((t) => t.kind === "subtitles" || t.kind === "captions");
        tracks.forEach((t, i) => { t.mode = i === m.index ? "showing" : "disabled"; });
        break;
      }
      case "original": original = true; leave(); return;
    }
    state("state");
  }

  // ---- Knopf auf dem Video ----
  const buttons = new Map();
  function makeButton(v) {
    const host = document.createElement("div");
    host.style.cssText = "all:initial;position:fixed;z-index:2147483647;display:none";
    const root = host.attachShadow({ mode: "closed" });
    const b = document.createElement("button");
    b.setAttribute("aria-label", "Im App-Player öffnen");
    b.style.cssText = "all:initial;display:flex;align-items:center;justify-content:center;width:44px;height:44px;" +
      "border-radius:22px;background:rgba(0,0,0,.65);cursor:pointer";
    const ns = "http://www.w3.org/2000/svg";
    const svg = document.createElementNS(ns, "svg");
    svg.setAttribute("viewBox", "0 0 24 24"); svg.setAttribute("width", "26"); svg.setAttribute("height", "26");
    const ring = document.createElementNS(ns, "circle");
    ring.setAttribute("cx", "12"); ring.setAttribute("cy", "12"); ring.setAttribute("r", "9.5");
    ring.setAttribute("fill", "none"); ring.setAttribute("stroke", "#fff"); ring.setAttribute("stroke-width", "2");
    const tri = document.createElementNS(ns, "path");
    tri.setAttribute("d", "M9.8 7.8v8.4l6.6-4.2z"); tri.setAttribute("fill", "#FF7A5C");
    svg.append(ring, tri); b.append(svg); root.append(b);
    for (const t of ["pointerdown", "pointerup", "touchstart", "touchend", "mousedown", "mouseup"]) {
      host.addEventListener(t, (e) => e.stopPropagation());
    }
    host.addEventListener("click", (e) => {
      e.stopPropagation(); e.preventDefault();
      if (!e.isTrusted) return;
      original = false;
      if (v.paused) v.play().catch(() => {});
      v.requestFullscreen().catch(() => send({ type: "blocked" }));
    });
    (document.body || document.documentElement).appendChild(host);
    return host;
  }
  function placeButtons() {
    for (const v of known) {
      if (!v.isConnected) { drop(v); continue; }
      const r = v.getBoundingClientRect();
      const show = showButton && !document.fullscreenElement && r.width >= MIN_W && r.height >= MIN_H &&
        r.bottom > 48 && r.top < innerHeight - 20 && r.right > 48 && r.left < innerWidth &&
        (v.readyState > 0 || !v.paused) && !(v.muted && v.loop && !v.controls); // keine Deko-Videos
      let h = buttons.get(v);
      if (!show) { if (h) h.style.display = "none"; continue; }
      if (!h || !h.isConnected) { h = makeButton(v); buttons.set(v, h); }
      h.style.display = "block";
      h.style.left = Math.min(r.right, innerWidth) - 52 + "px";
      h.style.top = Math.max(r.top, 0) + 8 + "px";
    }
  }
  function drop(v) { known.delete(v); const h = buttons.get(v); if (h) h.remove(); buttons.delete(v); }
  function note(v) {
    if (known.has(v)) return;
    known.add(v);
    connect();
    if (known.size === 1) setInterval(placeButtons, 400);
  }
  for (const e of ["play", "playing", "loadedmetadata"]) {
    // Medien-Ereignisse steigen nicht auf, sind aber in der Capture-Phase sichtbar
    document.addEventListener(e, (ev) => { if (ev.target.nodeName === "VIDEO") { note(ev.target); placeButtons(); } }, true);
  }
  addEventListener("scroll", placeButtons, { passive: true, capture: true });
  const scan = () => { if (document.documentElement) videosIn(document).forEach(note); };
  document.addEventListener("DOMContentLoaded", scan);
  addEventListener("load", () => { scan(); setTimeout(scan, 2500); });
})();
