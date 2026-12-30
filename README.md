# Browser (Arbeitstitel „Spule“)

**Download:** [neueste Version unter Releases](https://github.com/Sabo354/Browser/releases/latest) (Android 9 oder neuer, 64-Bit-ARM).

**Updates mit Obtainium:** „App hinzufügen“ und `https://github.com/Sabo354/Browser` eintragen.

Android-Browser auf Basis von Gecko und den [Android Components](https://mozac.org) von Firefox. Mit Firefox-Erweiterungen wie uBlock Origin, unbegrenzt vielen Tabs und eigenem Videoplayer nach dem Vorbild des Videoassistenten von Samsung Internet. Kein Produkt von Mozilla.

Code in `app/src/main/java/de/spule/browser/`:

- `Components.kt`: verbindet Engine, Tabs, Verlauf, Passwörter und Erweiterungen, legt alte Tabs schlafen. `Settings.kt`: alle Einstellungen.
- `MainActivity.kt`: Dialoge, Berechtigungen, Vollbild, Pop-up-Fenster. `PlayerView.kt` und `PlayerBridge.kt`: Videoplayer und Verbindung zur Seite.
- `TabGroups.kt` (merkt sich, welcher Tab zu welcher Gruppe gehört) und `GroupUi.kt` (Dialoge): Tab-Gruppen.
- `BrowserUi.kt` (Leisten, Startseite), `TabTray.kt`, `SearchPage.kt`, `Sheets.kt` (Menü, Schutz, Übersetzen), `Library.kt` (Lesezeichen, Verlauf, Downloads), `AddonsPage.kt`, `SettingsPage.kt`: Oberfläche in Compose.
- `app/src/main/assets/player/`: mitgelieferte Erweiterung. Findet Videos auf Seiten, zeigt den Knopf darauf und führt Befehle aus.

Das Video bleibt in der Firefox-Engine. Deshalb gehen auch Streams ohne direkte Datei-Adresse (MSE).

Bauen: `./gradlew :app:assembleRelease` (Android SDK 37.2, JDK 17+). Emulator: `-Pabi=x86_64`.
Test der Tab-Gruppen: `./gradlew :app:testDebugUnitTest`.
Player-Test in Firefox: `python3 test/run.py FIREFOX GECKODRIVER BILDORDNER` (braucht `selenium`).

## Neue Version veröffentlichen
In `app/build.gradle.kts` `versionName` ändern **und** `versionCode` erhöhen, dann auf `main` pushen. Die Action `Release` testet, baut, signiert und veröffentlicht. Bei gleichem oder kleinerem `versionCode` bricht sie ab.

## Signatur
Der private Schlüssel liegt nur in den GitHub-Secrets `KEYSTORE_BASE64` und `KEYSTORE_PASSWORD`, nie im Repo. `signing/lineage.bin` ist öffentlich und beweist den Wechsel vom Debug-Schlüssel der Versionen 0.1 und 0.2. APKs mit dem alten Schlüssel nimmt Android danach nicht mehr als Update an.
