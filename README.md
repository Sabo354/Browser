# Browser (Arbeitstitel „Spule“)

**Download:** [Spule-0.1.apk](https://github.com/Sabo354/Browser/raw/download/Spule-0.1.apk) (Android 8 oder neuer, 64-Bit-ARM). Die APKs liegen im Branch `download`.
Android-Browser auf Basis von GeckoView (Firefox) mit eigenem Videoplayer nach dem Vorbild des Videoassistenten von Samsung Internet.

- `app/src/main/assets/player/`: mitgelieferte Erweiterung. Findet Videos auf Seiten, zeigt den Knopf darauf und führt Befehle aus.
- `PlayerView.kt`: Bedienoberfläche (Wischgesten, Tempo, Sperre, Bildformat, Untertitel).
- `MainActivity.kt`: Browser, Tabs, Vollbild und Pop-up-Fenster. `Tab.kt`: eine Gecko-Sitzung. `Prompts.kt`: Dialoge von Webseiten.

Das Video bleibt in der Firefox-Engine. Deshalb gehen auch Streams ohne direkte Datei-Adresse (MSE).

Bauen: `./gradlew :app:assembleRelease` (Android SDK 37.2, JDK 17+). Emulator: `-Pabi=x86_64`.
Player-Test in Firefox: `python3 test/run.py FIREFOX GECKODRIVER BILDORDNER` (braucht `selenium`).
