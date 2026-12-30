"""Prüft player.js in echtem Firefox. Aufruf: python3 run.py FIREFOX GECKODRIVER BILDORDNER"""
import sys, json, time, shutil, tempfile, threading, functools, os, http.server, zipfile
from selenium import webdriver
from selenium.webdriver.common.by import By
from selenium.webdriver.firefox.options import Options
from selenium.webdriver.firefox.service import Service
here = os.path.dirname(os.path.abspath(__file__)); ff, gd, shots = sys.argv[1:4]; os.makedirs(shots, exist_ok=True)
class H(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *a): pass
srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(H, directory=here + "/site"))
threading.Thread(target=srv.serve_forever, daemon=True).start()
ext = here + "/../app/src/main/assets/player"
m = json.load(open(ext + "/manifest.json")); m["content_scripts"][0]["js"].insert(0, "shim.js"); m["permissions"] = ["<all_urls>"]
xpi = tempfile.mktemp(".xpi")
with zipfile.ZipFile(xpi, "w") as z:
    z.writestr("manifest.json", json.dumps(m)); z.write(here + "/shim.js", "shim.js")
    for f in ("player.js", "player.css"): z.write(f"{ext}/{f}", f)
o = Options(); o.binary_location = ff; o.add_argument("-headless"); o.set_preference("media.autoplay.default", 0)
d = webdriver.Firefox(options=o, service=Service(gd)); d.set_window_size(800, 1500); d.set_script_timeout(10)
fails = 0
def check(name, ok, info=""):
    global fails; fails += not ok; print("OK  " if ok else "FEHL", name, info if not ok else "")
attr = lambda n: d.execute_script("return document.documentElement.getAttribute(arguments[0])", n) or ""
last = lambda: json.loads(attr("t-last") or "{}")
def cmd(**k): d.execute_script("document.dispatchEvent(new CustomEvent('t-cmd',{detail:arguments[0]}))", json.dumps(k)); time.sleep(.4)
def at(x, y):
    a = webdriver.ActionChains(d, duration=0); a.w3c_actions.pointer_action.move_to_location(int(x), int(y)); a.click().perform()
def rect(js): return d.execute_script(f"const r=({js}).getBoundingClientRect();return [r.left,r.top,r.right,r.bottom,innerWidth,innerHeight]")
def tap(js):
    d.execute_script(f"({js}).scrollIntoView({{block:'center'}})"); time.sleep(.6)
    r = rect(js); at(min(r[2], r[4]) - 30, r[1] + 30); time.sleep(.9)
def full(js):
    r = rect(js); return abs(r[0]) < 1 and abs(r[1]) < 1 and abs(r[2]-r[4]) < 1 and abs(r[3]-r[5]) < 1
def leave(js, name):
    cmd(type="exit"); time.sleep(.5)
    check(name + ": beendet, Seite wieder normal", d.execute_script("return !document.fullscreenElement && !document.querySelector('[data-spule-fs],[data-spule-anc],[data-spule-video]')") and attr("t-log").endswith("exit") and not full(js), attr("t-log"))
try:
    d.install_addon(xpi, temporary=True); d.get(f"http://127.0.0.1:{srv.server_port}/index.html"); time.sleep(2)
    # 1. einfaches Video, Knopf auf dem Video
    tap("plain"); s = last()
    check("Einfach: Player öffnet und spielt", "enter" in attr("t-log") and not s.get("paused", True) and full("plain"), s)
    check("Einfach: Seitenleiste des Videos ist aus", not d.execute_script("return plain.controls"))
    check("Einfach: Daten stimmen", s.get("width") == 640 and abs(s.get("duration", 0) - 60) < 1 and s.get("title") == "Testseite", s)
    cmd(type="seek", time=30); check("Spulen", 29.5 < last()["time"] < 32, last())
    cmd(type="rate", rate=2); check("Tempo", d.execute_script("return plain.playbackRate") == 2)
    cmd(type="pause"); check("Pause", last()["paused"]); cmd(type="play"); check("Weiter", not last()["paused"])
    cmd(type="mute", muted=True); check("Stumm", d.execute_script("return plain.muted"))
    cmd(type="fit", fit="cover"); check("Bildformat", d.execute_script("return getComputedStyle(plain).objectFit") == "cover")
    cmd(type="fit", fit="contain")
    leave("plain", "Einfach"); check("Einfach: Bedienung der Seite zurück", d.execute_script("return plain.controls"))
    d.execute_script("plain.pause()")
    # 2. eigener Player der Seite mit eigenem Vollbild-Knopf
    d.execute_script("custom.scrollIntoView()"); d.find_element(By.ID, "fs").click(); time.sleep(1)
    check("Seitenplayer: übernommen", full("cv") and not last()["paused"], rect("cv"))
    check("Seitenplayer: Bedienung der Seite unsichtbar", d.execute_script("return getComputedStyle(document.querySelector('.c')).visibility") == "hidden")
    d.save_screenshot(shots + "/seitenplayer.png")
    cmd(type="original"); check("Seitenplayer: auf Wunsch zurück zur Seite", d.execute_script("return !!document.fullscreenElement && getComputedStyle(document.querySelector('.c')).visibility=='visible'"))
    cmd(type="exit"); d.execute_script("document.exitFullscreen().catch(()=>{});cv.pause()"); time.sleep(.5)
    # 3. Shadow DOM
    time.sleep(1); d.execute_script("sh.scrollIntoView({block:'center'})"); time.sleep(.6); r = rect("sh.r.querySelector('button')"); at(r[0] + 20, r[1] + 8); time.sleep(1)
    check("Shadow DOM: übernommen", full("sh.v") and not last()["paused"], [rect("sh.v"), attr("t-log"), d.execute_script("return [String(document.fullscreenElement), sh.outerHTML, sh.v.outerHTML, sh.v.paused, getComputedStyle(sh.v).cssText.length, getComputedStyle(sh.v).position]")]); d.save_screenshot(shots + "/shadow.png")
    leave("sh.v", "Shadow DOM"); d.execute_script("sh.v.pause()")
    # 4. Stream ohne Datei-Adresse
    tap("mse"); check("Stream (MSE): übernommen", full("mse") and not last()["paused"], last())
    cmd(type="seek", time=20); check("Stream (MSE): Spulen", 19.5 < last()["time"] < 22, last()); leave("mse", "Stream (MSE)"); d.execute_script("mse.pause()")
    # 5. eingebettete Seite
    d.execute_script("fr.scrollIntoView({block:'center'})"); time.sleep(.3); f = rect("fr"); d.switch_to.frame("fr"); time.sleep(.6); r = rect("document.querySelector('video')")
    d.switch_to.default_content(); at(f[0] + 2 + r[2] - 30, f[1] + 2 + r[1] + 30); time.sleep(1); d.switch_to.frame("fr")
    check("Eingebettet: übernommen", "enter" in attr("t-log") and full("document.querySelector('video')"), attr("t-log")); leave("document.querySelector('video')", "Eingebettet")
    d.switch_to.default_content()
    # 6. eingebettete Seite ohne Vollbild-Erlaubnis
    d.execute_script("nofs.scrollIntoView({block:'center'})"); time.sleep(.3); f = rect("nofs"); d.switch_to.frame("nofs"); time.sleep(.6); r = rect("document.querySelector('video')")
    d.switch_to.default_content(); at(f[0] + 2 + r[2] - 30, f[1] + 2 + r[1] + 30); time.sleep(1); d.switch_to.frame("nofs")
    check("Vollbild verboten: wird gemeldet", "blocked" in attr("t-log"), attr("t-log"))
finally: d.quit()
print("Fehler:", fails); sys.exit(fails > 0)
