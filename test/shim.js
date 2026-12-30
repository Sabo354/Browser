// Ersetzt im Test die Verbindung zur App: Nachrichten landen in Attributen von <html>.
{ const l = []; const log = [];
  browser.runtime.connectNative = undefined;
  globalThis.browser = { runtime: { connectNative: () => ({
    onMessage: { addListener: (f) => l.push(f) }, onDisconnect: { addListener() {} },
    postMessage: (m) => { if (m.type !== "state") log.push(m.type); const d = document.documentElement;
      d.setAttribute("t-log", log.join()); d.setAttribute("t-last", JSON.stringify(m)); } }) } };
  document.addEventListener("t-cmd", (e) => l.forEach((f) => f(JSON.parse(e.detail)))); }
