# Browser (Arbeitstitel „Spule“)

**Download:** [neueste Version unter Releases](https://github.com/Sabo354/Browser/releases/latest) (Android 9 oder neuer, 64-Bit-ARM).

**Updates mit Obtainium:** „App hinzufügen“ und `https://github.com/Sabo354/Browser` eintragen.
Android-Browser auf Basis von GeckoView (Firefox) mit eigenem Videoplayer nach dem Vorbild des Videoassistenten von Samsung Internet.

- `app/src/main/assets/player/`: mitgelieferte Erweiterung. Findet Videos auf Seiten, zeigt den Knopf darauf und führt Befehle aus.
- `PlayerView.kt`: Bedienoberfläche (Wischgesten, Tempo, Sperre, Bildformat, Untertitel).
- `MainActivity.kt`: Browser, Tabs, Vollbild und Pop-up-Fenster. `Tab.kt`: eine Gecko-Sitzung. `Prompts.kt`: Dialoge von Webseiten.

Das Video bleibt in der Firefox-Engine. Deshalb gehen auch Streams ohne direkte Datei-Adresse (MSE).

Bauen: `./gradlew :app:assembleRelease` (Android SDK 37.2, JDK 17+). Emulator: `-Pabi=x86_64`.
Player-Test in Firefox: `python3 test/run.py FIREFOX GECKODRIVER BILDORDNER` (braucht `selenium`).

## Neue Version veröffentlichen
In `app/build.gradle.kts` `versionName` ändern **und** `versionCode` erhöhen, dann auf `main` pushen. Die Action `Release` testet, baut, signiert und veröffentlicht. Bei gleichem oder kleinerem `versionCode` bricht sie ab.

## Signatur
Der private Schlüssel liegt nur in den GitHub-Secrets `KEYSTORE_BASE64` und `KEYSTORE_PASSWORD`, nie im Repo. `signing/lineage.bin` ist öffentlich und beweist den Wechsel vom Debug-Schlüssel der Versionen 0.1 und 0.2. APKs mit dem alten Schlüssel nimmt Android danach nicht mehr als Update an.
