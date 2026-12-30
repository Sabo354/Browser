package de.spule.browser

import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.content.blocking.TrackingProtectionException
import mozilla.components.concept.engine.permission.SitePermissions
import mozilla.components.concept.storage.Login

private val ASK = listOf("ask" to "Jedes Mal fragen", "block" to "Immer blockieren", "allow" to "Immer erlauben")

/** Alle Einstellungen. Aufbau und Umfang folgen Firefox für Android. */
@Composable
fun SettingsPage(a: MainActivity, page: String) {
    val nav = a.nav
    fun go(name: String): () -> Unit = { nav.open(Screen.Config(name)) }
    DisposableEffect(page) { onDispose { a.settingsChanged() } }
    when (page) {
        "main" -> MainSettings(a, ::go)
        "search" -> SearchSettings(a)
        "tabs" -> TabSettings(a)
        "home" -> HomeSettings(a)
        "look" -> LookSettings(a)
        "player" -> PlayerSettings(a)
        "access" -> AccessSettings(a)
        "translate" -> TranslateSettings(a)
        "passwords" -> PasswordSettings(a, ::go)
        "logins" -> LoginsPage(a)
        "private" -> PrivateSettings(a)
        "https" -> HttpsSettings(a)
        "dns" -> DnsSettings(a)
        "tracking" -> TrackingSettings(a, ::go)
        "exceptions" -> ExceptionsPage(a)
        "permissions" -> PermissionSettings(a, ::go)
        "sites" -> SitesPage(a)
        "clear" -> ClearPage(a)
        "about" -> AboutPage(a)
    }
}

@Composable
private fun MainSettings(a: MainActivity, go: (String) -> () -> Unit) {
    val c = a.components
    val s = c.settings
    Page("Einstellungen", a.nav::back) {
        item { Heading("Allgemein") }
        item { Entry("Suche", s.searchEngine, R.drawable.ic_search, onClick = go("search")) }
        item { Entry("Tabs", "Unbegrenzt viele, alte Tabs schlafen", R.drawable.ic_tab, onClick = go("tabs")) }
        item { Entry("Startseite", icon = R.drawable.ic_home, onClick = go("home")) }
        item { Entry("Aussehen", icon = R.drawable.ic_palette, onClick = go("look")) }
        item { Entry("Videoplayer", icon = R.drawable.ic_video_settings, onClick = go("player")) }
        item { Entry("Passwörter", icon = R.drawable.ic_key, onClick = go("passwords")) }
        item { Entry("Barrierefreiheit", "Schriftgröße und Zoom", R.drawable.ic_accessibility_new, onClick = go("access")) }
        item { Entry("Übersetzen", icon = R.drawable.ic_translate, onClick = go("translate")) }
        item { Entry("Als Standardbrowser festlegen", icon = R.drawable.ic_open_in_new) { defaultBrowser(a) } }

        item { Heading("Datenschutz und Sicherheit") }
        item { Entry("Schutz vor Aktivitätenverfolgung", TRACKING.first { it.first == s.tracking }.second, R.drawable.ic_shield, onClick = go("tracking")) }
        item { Entry("Privates Surfen", icon = R.drawable.ic_visibility_off, onClick = go("private")) }
        item { Entry("Nur-HTTPS-Modus", HTTPS.first { it.first == s.httpsOnly }.second, R.drawable.ic_lock, onClick = go("https")) }
        item { Entry("DNS über HTTPS", DOH.first { it.first == s.doh }.second, R.drawable.ic_dns, onClick = go("dns")) }
        item { Entry("Website-Berechtigungen", icon = R.drawable.ic_tune, onClick = go("permissions")) }
        item { Toggle("Websites sagen, meine Daten nicht zu verkaufen", "Sendet das Signal „Global Privacy Control“.", s.globalPrivacyControl) { s.globalPrivacyControl = it } }
        item { Toggle("Vor gefährlichen Seiten und Downloads warnen", "Nutzt die Listen von Google Safe Browsing, wie Firefox.", s.safeBrowsing) { s.safeBrowsing = it } }
        item { Toggle("Verlauf speichern", checked = s.saveHistory) { s.saveHistory = it } }
        item { Entry("Browserdaten löschen", icon = R.drawable.ic_delete, onClick = go("clear")) }
        item { Toggle("Beim Beenden alles löschen", "Im Menü erscheint dann „Beenden und Daten löschen“.", s.clearOnExit) { s.clearOnExit = it } }

        item { Heading("Erweitert") }
        item { Entry("Erweiterungen", icon = R.drawable.ic_extension) { a.nav.open(Screen.Addons) } }
        item { Choice("Links in Apps öffnen", listOf("ask" to "Vorher fragen", "always" to "Immer", "never" to "Nie"), s.openInApps) { s.openInApps = it } }
        item { Toggle("Immer Desktop-Version anfordern", "Gilt für neue Tabs.", s.desktopDefault) {
            s.desktopDefault = it
            if (c.store.state.desktopMode != it) c.store.dispatch(mozilla.components.browser.state.action.DefaultDesktopModeAction.DesktopModeUpdated(it))
        } }
        item { Toggle("JavaScript", "Ohne JavaScript funktionieren viele Seiten nicht.", s.javascript) { s.javascript = it; c.sessions.reload() } }
        item { Toggle("Zertifikate anderer Anbieter verwenden", "Vertraut Zertifikaten aus dem Android-Speicher.", s.userCerts) { s.userCerts = it } }
        item { Toggle("Externes Debugging über USB", checked = s.remoteDebugging) { s.remoteDebugging = it } }
        item { Entry("Alle Einstellungen von Firefox", "Öffnet about:config. Falsche Werte können den Browser stören.", R.drawable.ic_code) { a.nav.home(); c.tabs.addTab("about:config") } }
        item { Entry("Android-Einstellungen dieser App", icon = R.drawable.ic_settings) { a.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.packageName, null))) } }
        item { Entry("Über", "Version ${BuildConfig.VERSION_NAME}", R.drawable.ic_info, onClick = go("about")) }
    }
}

private fun defaultBrowser(a: MainActivity) {
    val roles = if (Build.VERSION.SDK_INT >= 29) a.getSystemService(RoleManager::class.java) else null
    if (Build.VERSION.SDK_INT >= 29 && roles != null && roles.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
        if (roles.isRoleHeld(RoleManager.ROLE_BROWSER)) { a.toast("Ist schon dein Standardbrowser"); return }
        @Suppress("DEPRECATION") a.startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER), 72)
    } else runCatching { a.startActivity(Intent(ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
}

@Composable
private fun SearchSettings(a: MainActivity) {
    val s = a.components.settings
    var add by remember { mutableStateOf(false) }
    val engines = s.engines
    Page("Suche", a.nav::back) {
        item { Choice("Standard-Suchmaschine", engines.map { it.name to it.name }, s.searchEngine) { s.searchEngine = it } }
        item { Choice("In privaten Tabs", listOf("" to "Wie oben") + engines.map { it.name to it.name }, s.privateSearchEngine) { s.privateSearchEngine = it } }
        item { Entry("Eigene Suchmaschine hinzufügen", icon = R.drawable.ic_add) { add = true } }
        items(engines.filter { it.custom }) { e -> Entry(e.name, e.url, leading = { SiteIcon(e.url.substringBefore('?')) }, trailing = { IconBtn(R.drawable.ic_delete, "Entfernen") { s.removeEngine(e.name) } }) }
        item { Heading("Vorschläge beim Tippen") }
        item { Toggle("Suchvorschläge", "Deine Eingabe geht dafür an die Suchmaschine.", s.searchSuggestions) { s.searchSuggestions = it } }
        item { Toggle("Suchvorschläge in privaten Tabs", checked = s.searchSuggestionsPrivate, enabled = s.searchSuggestions) { s.searchSuggestionsPrivate = it } }
        item { Toggle("Verlauf durchsuchen", checked = s.suggestHistory) { s.suggestHistory = it } }
        item { Toggle("Lesezeichen durchsuchen", checked = s.suggestBookmarks) { s.suggestBookmarks = it } }
        item { Toggle("Offene Tabs durchsuchen", checked = s.suggestTabs) { s.suggestTabs = it } }
        item { Toggle("Einfügen aus der Zwischenablage anbieten", checked = s.suggestClipboard) { s.suggestClipboard = it } }
    }
    if (add) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        AlertDialog({ add = false }, title = { Text("Suchmaschine hinzufügen") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("Adresse mit %s") }, placeholder = { Text("https://beispiel.de/suche?q=%s") }, singleLine = true,
                    supportingText = { Text("%s steht für deinen Suchbegriff.") })
            }
        }, confirmButton = { TextButton({ s.addEngine(name.trim(), url.trim()); add = false }, enabled = name.isNotBlank() && "%s" in url && url.startsWith("http")) { Text("Hinzufügen") } },
            dismissButton = { TextButton({ add = false }) { Text("Abbrechen") } })
    }
}

@Composable
private fun TabSettings(a: MainActivity) {
    val c = a.components
    val s = c.settings
    val total = c.store.observe { it.tabs.size }
    val asleep = c.store.observe { st -> st.tabs.count { it.engineState.engineSession == null } }
    Page("Tabs", a.nav::back) {
        item { Note("Du kannst beliebig viele Tabs offen lassen. Tabs, die du länger nicht ansiehst, schlafen und brauchen dann kaum Arbeitsspeicher. Beim Antippen laden sie mit Verlauf und Position wieder.") }
        item { Entry("Gerade offen", "$total Tabs, davon schlafen $asleep") }
        item { Choice("Tabs schlafen legen nach", listOf("5" to "5 Minuten", "15" to "15 Minuten", "60" to "1 Stunde", "360" to "6 Stunden", "0" to "Nur bei wenig Speicher"), "${s.sleepAfterMinutes}") { s.sleepAfterMinutes = it.toInt() } }
        item { Choice("Tabs automatisch schließen", listOf("0" to "Nie", "1" to "Nach einem Tag", "7" to "Nach einer Woche", "30" to "Nach einem Monat"), "${s.closeTabsAfterDays}") { s.closeTabsAfterDays = it.toInt() } }
        item { Choice("Ansicht", listOf("false" to "Kacheln mit Vorschau", "true" to "Liste"), "${s.tabsAsList}") { s.tabsAsList = it.toBoolean() } }
        item { Choice("Beim Start der App", listOf("last" to "Letzten Tab zeigen", "home" to "Startseite zeigen"), s.startWith) { s.startWith = it } }
    }
}

@Composable
private fun HomeSettings(a: MainActivity) {
    val s = a.components.settings
    Page("Startseite", a.nav::back) {
        item { Toggle("Hintergrundbild", checked = s.homeBackground) { s.homeBackground = it } }
        item { Toggle("Zahlen zum Schutz", "Blockierte Tracker und gesparte Zeit", s.homeStats) { s.homeStats = it } }
        item { Toggle("Häufig besuchte Seiten", checked = s.homeFavorites) { s.homeFavorites = it } }
    }
}

@Composable
private fun LookSettings(a: MainActivity) {
    val s = a.components.settings
    Page("Aussehen", a.nav::back) {
        item { Choice("Design", listOf("system" to "Wie das Handy", "light" to "Hell", "dark" to "Dunkel", "black" to "Schwarz (für OLED)"), s.theme) { s.theme = it; s.applyTheme() } }
        item { Choice("Adressleiste", listOf("false" to "Oben", "true" to "Unten"), "${s.toolbarBottom}") { s.toolbarBottom = it.toBoolean() } }
        item { Toggle("Ganze Adresse zeigen", "Sonst erscheint nur der Name der Website.", s.fullAddress) { s.fullAddress = it } }
        item { Toggle("Zum Aktualisieren herunterziehen", checked = s.pullToRefresh) { s.pullToRefresh = it } }
    }
}

@Composable
private fun PlayerSettings(a: MainActivity) {
    val s = a.components.settings
    Page("Videoplayer", a.nav::back) {
        item { Toggle("Knopf auf Videos zeigen", "Öffnet das Video direkt im Player der App. Der Vollbildknopf der Seite geht immer.", s.playerButton) { s.playerButton = it } }
        item { Toggle("Automatisch drehen", "Querformat für breite Videos", s.playerRotate) { s.playerRotate = it } }
        item { Toggle("Pop-up-Fenster beim Verlassen der App", "Das Video läuft klein weiter.", s.playerPopup) { s.playerPopup = it } }
        item { Toggle("Im Hintergrund weiterspielen", "Der Ton läuft bei ausgeschaltetem Bildschirm weiter. Steuern kannst du ihn über die Benachrichtigung.", s.backgroundPlayback) { s.backgroundPlayback = it } }
        item { Choice("Automatische Wiedergabe auf Websites", listOf("allow" to "Ton und Video erlauben", "audio" to "Nur Ton blockieren", "block" to "Ton und Video blockieren"), s.autoplay) { s.autoplay = it } }
        item { Heading("Gesten im Player") }
        item { Note("Doppeltippen links oder rechts springt 10 Sekunden. Wischen zur Seite spult, je weiter du wischst, desto mehr. Links hoch und runter ändert die Helligkeit, rechts die Lautstärke. Gedrückt halten spielt doppelt so schnell. Zwei Finger füllen das Bild.") }
    }
}

@Composable
private fun AccessSettings(a: MainActivity) {
    val s = a.components.settings
    var percent by remember { mutableFloatStateOf(s.fontPercent.toFloat()) }
    Page("Barrierefreiheit", a.nav::back) {
        item { Toggle("Schriftgröße wie im System", checked = s.fontAuto) { s.fontAuto = it } }
        item {
            Column(Modifier.padding(20.dp, 8.dp)) {
                Text("Schriftgröße auf Websites: ${percent.toInt()} %")
                Slider(percent, { percent = (it / 5).toInt() * 5f }, enabled = !s.fontAuto, valueRange = 50f..200f, onValueChangeFinished = { s.fontPercent = percent.toInt() })
                Text("So groß erscheint Text auf Websites.", fontSize = if (s.fontAuto) 16.sp else (16 * percent / 100).sp, lineHeight = if (s.fontAuto) 22.sp else (22 * percent / 100).sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { Toggle("Zoom auf allen Websites", "Auch auf Seiten, die Vergrößern verhindern.", s.forceZoom) { s.forceZoom = it } }
    }
}

@Composable
private fun TranslateSettings(a: MainActivity) {
    val c = a.components
    val s = c.settings
    val support = c.store.observe { it.translationEngine.supportedLanguages }
    val languages = support?.toLanguages.orEmpty().map { it.code to (it.localizedDisplayName ?: it.code) }.sortedBy { it.second }.ifEmpty { listOf("de" to "Deutsch") }
    Page("Übersetzen", a.nav::back) {
        item { Note("Übersetzt wird mit Firefox Translations direkt auf dem Handy. Kein Text wird verschickt.") }
        item { Choice("Zielsprache", languages, s.translateTo) { s.translateTo = it } }
        item { Toggle("Übersetzung anbieten", "Zeigt einen Hinweis, wenn eine Seite in einer anderen Sprache ist.", s.translateOffer) { s.translateOffer = it } }
    }
}

// ---- Passwörter ----
@Composable
private fun PasswordSettings(a: MainActivity, go: (String) -> () -> Unit) {
    val s = a.components.settings
    Page("Passwörter", a.nav::back) {
        item { Toggle("Speichern anbieten", checked = s.savePasswords) { s.savePasswords = it } }
        item { Toggle("Automatisch ausfüllen", "In Anmeldefeldern der Website", s.autofillPasswords) { s.autofillPasswords = it } }
        item { Entry("Gespeicherte Passwörter", icon = R.drawable.ic_key, onClick = go("logins")) }
    }
}

@Composable
private fun LoginsPage(a: MainActivity) {
    val c = a.components
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var logins by remember { mutableStateOf<List<Login>?>(null) }
    var shown by remember { mutableStateOf<Login?>(null) }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { a.authenticate("Passwörter anzeigen") { open = true } }
    LaunchedEffect(open, version) { if (open) logins = runCatching { c.logins.list() }.getOrDefault(emptyList()).sortedBy { hostOf(it.origin) } }
    DisposableEffect(open) {
        val flag = android.view.WindowManager.LayoutParams.FLAG_SECURE
        a.window.addFlags(flag)
        onDispose { a.settingsChanged() }
    }
    Page("Gespeicherte Passwörter", a.nav::back) {
        if (!open) { item { Box(Modifier.fillMaxWidth().padding(40.dp), androidx.compose.ui.Alignment.Center) { Button({ a.authenticate("Passwörter anzeigen") { open = true } }) { Text("Entsperren") } } }; return@Page }
        if (logins?.isEmpty() == true) item { Empty("Noch keine Passwörter. Wenn du dich auf einer Seite anmeldest, bietet der Browser das Speichern an.") }
        items(logins.orEmpty(), { it.guid }) { l -> Entry(hostOf(l.origin), l.username.ifBlank { "Ohne Benutzername" }, leading = { SiteIcon(l.origin) }) { shown = l } }
    }
    shown?.let { l ->
        var visible by remember(l) { mutableStateOf(false) }
        fun copy(label: String, text: String) {
            val clip = ClipData.newPlainText(label, text).apply { description.extras = PersistableBundle().apply { putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) } }
            a.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        }
        AlertDialog({ shown = null }, title = { Text(hostOf(l.origin)) }, text = {
            Column {
                Entry(l.username.ifBlank { "Ohne Benutzername" }, "Benutzername", trailing = { IconBtn(R.drawable.ic_content_copy, "Kopieren") { copy("Benutzername", l.username) } })
                Entry(if (visible) l.password else "••••••••", "Passwort", trailing = {
                    Row {
                        IconBtn(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility, if (visible) "Verbergen" else "Anzeigen") { visible = !visible }
                        IconBtn(R.drawable.ic_content_copy, "Kopieren") { copy("Passwort", l.password) }
                    }
                })
            }
        }, confirmButton = { TextButton({ shown = null }) { Text("Schließen") } },
            dismissButton = { TextButton({ scope.launch { c.logins.delete(l.guid); shown = null; version++ } }) { Text("Löschen") } })
    }
}

// ---- Datenschutz ----
@Composable
private fun PrivateSettings(a: MainActivity) {
    val s = a.components.settings
    Page("Privates Surfen", a.nav::back) {
        item { Toggle("Links aus anderen Apps privat öffnen", checked = s.externalLinksPrivate) { s.externalLinksPrivate = it } }
        item { Toggle("Private Tabs sperren", "Nach dem Verlassen der App brauchst du Fingerabdruck, Gesicht oder PIN.", s.privateLock) { s.privateLock = it } }
        item { Toggle("Screenshots in privaten Tabs erlauben", "Dann ist auch die Vorschau in der App-Übersicht sichtbar.", s.privateScreenshots) { s.privateScreenshots = it } }
    }
}

private val HTTPS = listOf("all" to "In allen Tabs", "private" to "Nur in privaten Tabs", "off" to "Aus")

@Composable
private fun HttpsSettings(a: MainActivity) {
    val s = a.components.settings
    Page("Nur-HTTPS-Modus", a.nav::back) {
        item { Note("Der Browser verbindet sich verschlüsselt und warnt dich, wenn eine Seite das nicht kann.") }
        radios(HTTPS, s.httpsOnly) { s.httpsOnly = it }
    }
}

private val DOH = listOf("default" to "Standard", "increased" to "Erhöhter Schutz", "max" to "Maximaler Schutz", "off" to "Aus")
private val DNS = listOf(
    "https://mozilla.cloudflare-dns.com/dns-query" to "Cloudflare", "https://firefox.dns.nextdns.io/" to "NextDNS",
    "https://dns.quad9.net/dns-query" to "Quad9", "https://dns.adguard-dns.com/dns-query" to "AdGuard (blockiert Werbung)",
)

@Composable
private fun DnsSettings(a: MainActivity) {
    val s = a.components.settings
    var custom by remember { mutableStateOf(s.dohUrl.takeIf { u -> DNS.none { it.first == u } }.orEmpty()) }
    Page("DNS über HTTPS", a.nav::back) {
        item { Note("Verschlüsselt die Anfrage, welche Website du öffnest. Dein Internetanbieter sieht sie dann nicht mehr.") }
        radios(DOH, s.doh, mapOf(
            "default" to "Wird genutzt, wo es verfügbar ist.", "increased" to "Immer verschlüsselt, bei Problemen wie gewohnt.",
            "max" to "Immer verschlüsselt. Klappt das nicht, lädt die Seite nicht.", "off" to "Nutzt den DNS-Server deines Netzes.",
        )) { s.doh = it }
        if (s.doh == "increased" || s.doh == "max") {
            item { Heading("Anbieter") }
            radios(DNS, s.dohUrl) { s.dohUrl = it }
            item {
                OutlinedTextField(custom, { custom = it.trim() }, Modifier.fillMaxWidth().padding(20.dp, 8.dp), label = { Text("Eigener Anbieter") }, placeholder = { Text("https://") }, singleLine = true,
                    trailingIcon = { IconBtn(R.drawable.ic_check, "Übernehmen", custom.startsWith("https://")) { s.dohUrl = custom; a.toast("Übernommen") } })
            }
        }
    }
}

private val TRACKING = listOf("standard" to "Standard", "strict" to "Streng", "custom" to "Benutzerdefiniert", "off" to "Aus")

@Composable
private fun TrackingSettings(a: MainActivity, go: (String) -> () -> Unit) {
    val s = a.components.settings
    Page("Schutz vor Aktivitätenverfolgung", a.nav::back) {
        radios(TRACKING, s.tracking, mapOf(
            "standard" to "Ausgewogen. Seiten laden normal, einige Tracker bleiben erlaubt.",
            "strict" to "Blockiert mehr Tracker, Werbung und Skripte. Manche Seiten können haken.",
            "custom" to "Du bestimmst, was blockiert wird.", "off" to "Kein Schutz durch den Browser.",
        )) { s.tracking = it }
        if (s.tracking == "custom") {
            item { Heading("Blockieren") }
            item { Choice("Cookies", listOf("isolate" to "Pro Website trennen", "trackers" to "Von Trackern", "third" to "Alle von Dritten", "all" to "Alle (Seiten funktionieren oft nicht)", "none" to "Keine"), s.customCookies) { s.customCookies = it } }
            item { Toggle("Inhalte zur Aktivitätenverfolgung", checked = s.customContent) { s.customContent = it } }
            item { Toggle("Soziale Netzwerke", checked = s.customSocial) { s.customSocial = it } }
            item { Toggle("Krypto-Schürfer", checked = s.customMiners) { s.customMiners = it } }
            item { Toggle("Bekannte Identifizierer", checked = s.customFingerprinters) { s.customFingerprinters = it } }
        }
        item { Heading("Zusätzlich") }
        item { Toggle("Digitalen Fingerabdruck erschweren", "Gibt Seiten weniger Merkmale deines Geräts.", s.fingerprinting, R.drawable.ic_fingerprint) { s.fingerprinting = it } }
        item { Toggle("Tracking-Teile aus Adressen entfernen", "Zum Beispiel fbclid oder gclid", s.stripParameters, R.drawable.ic_public) { s.stripParameters = it } }
        item { Entry("Ausnahmen", "Seiten, für die du den Schutz ausgeschaltet hast", R.drawable.ic_list, onClick = go("exceptions")) }
    }
}

@Composable
private fun ExceptionsPage(a: MainActivity) {
    val c = a.components
    var list by remember { mutableStateOf(emptyList<TrackingProtectionException>()) }
    fun load() = c.tracking.fetchExceptions { list = it }
    LaunchedEffect(Unit) { load() }
    Page("Ausnahmen", a.nav::back) {
        if (list.isEmpty()) item { Empty("Keine Ausnahmen. Du kannst den Schutz pro Seite über das Schild in der Adressleiste ausschalten.") }
        items(list) { e -> Entry(hostOf(e.url), leading = { SiteIcon(e.url) }, trailing = { IconBtn(R.drawable.ic_delete, "Entfernen") { c.tracking.removeException(e); list = list - e } }) }
        if (list.size > 1) item { TextButton({ c.tracking.removeAllExceptions { load() } }, Modifier.fillMaxWidth()) { Text("Alle entfernen") } }
    }
}

@Composable
private fun PermissionSettings(a: MainActivity, go: (String) -> () -> Unit) {
    val s = a.components.settings
    Page("Website-Berechtigungen", a.nav::back) {
        item { Note("Das gilt für Seiten, bei denen du noch nichts entschieden hast.") }
        item { Choice("Kamera", ASK, s.permCamera, R.drawable.ic_camera_alt) { s.permCamera = it } }
        item { Choice("Mikrofon", ASK, s.permMicrophone, R.drawable.ic_mic) { s.permMicrophone = it } }
        item { Choice("Standort", ASK, s.permLocation, R.drawable.ic_location_on) { s.permLocation = it } }
        item { Choice("Benachrichtigungen", ASK, s.permNotification, R.drawable.ic_notifications) { s.permNotification = it } }
        item { Choice("Dauerhafter Speicher", ASK, s.permStorage, R.drawable.ic_folder) { s.permStorage = it } }
        item { Choice("Cookies über Websites hinweg", ASK, s.permCrossStorage, R.drawable.ic_cookie) { s.permCrossStorage = it } }
        item { Choice("Geräte im Heimnetz", ASK, s.permLocalNetwork, R.drawable.ic_dns) { s.permLocalNetwork = it } }
        item { Choice("Kopiergeschützte Inhalte", ASK, s.permDrm, R.drawable.ic_play_arrow) { s.permDrm = it } }
        item { Entry("Entscheidungen pro Website", icon = R.drawable.ic_list, onClick = go("sites")) }
    }
}

@Composable
private fun SitesPage(a: MainActivity) {
    val c = a.components
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(emptyList<SitePermissions>()) }
    LaunchedEffect(Unit) { list = c.permissions.all() }
    Page("Entscheidungen pro Website", a.nav::back) {
        if (list.isEmpty()) item { Empty("Noch keine Entscheidungen gespeichert.") }
        items(list) { p ->
            val named = listOf("Kamera" to p.camera, "Mikrofon" to p.microphone, "Standort" to p.location, "Benachrichtigungen" to p.notification, "Speicher" to p.localStorage)
            fun names(status: SitePermissions.Status) = named.filter { it.second == status }.joinToString(", ") { it.first }
            val text = listOf("Erlaubt: " to names(SitePermissions.Status.ALLOWED), "Blockiert: " to names(SitePermissions.Status.BLOCKED)).filter { it.second.isNotEmpty() }.joinToString("\n") { it.first + it.second }
            Entry(hostOf(p.origin), text, leading = { SiteIcon(p.origin) }, trailing = { IconBtn(R.drawable.ic_delete, "Zurücksetzen") { scope.launch { c.permissions.remove(p, false); list = list - p } } })
        }
    }
}

@Composable
private fun ClearPage(a: MainActivity) {
    val c = a.components
    val scope = rememberCoroutineScope()
    val names = listOf("Offene Tabs", "Verlauf", "Cookies und Website-Daten", "Bilder und Dateien im Cache", "Website-Berechtigungen", "Download-Liste")
    val on = remember { mutableStateListOf(false, true, true, true, false, false) }
    var ask by remember { mutableStateOf(false) }
    Page("Browserdaten löschen", a.nav::back) {
        items(names.size) { i ->
            Entry(names[i], if (i == 2) "Du wirst auf den meisten Seiten abgemeldet." else if (i == 5) "Die Dateien bleiben auf dem Handy." else null, trailing = { Checkbox(on[i], { on[i] = it }) }) { on[i] = !on[i] }
        }
        item { Button({ ask = true }, Modifier.fillMaxWidth().padding(20.dp), enabled = on.any { it }) { Text("Daten löschen") } }
    }
    if (ask) Confirm("Daten löschen?", "Das lässt sich nicht rückgängig machen.", "Löschen", { ask = false }) {
        scope.launch {
            val data = Engine.BrowsingData
            if (on[1]) c.history.deleteEverything()
            if (on[4]) { c.permissions.removeAll(); c.engine.clearData(data.select(data.PERMISSIONS)) }
            if (on[2]) c.engine.clearData(data.select(data.COOKIES, data.DOM_STORAGES, data.AUTH_SESSIONS))
            if (on[3]) { c.engine.clearData(data.allCaches()); c.icons.clear() }
            if (on[5]) c.downloads.removeAllDownloads()
            if (on[0]) { c.tabs.removeAllTabs(false); c.groups.clear(); c.tabs.addTab(HOME); a.nav.home() }
            a.toast("Daten gelöscht")
        }
    }
}

@Composable
private fun AboutPage(a: MainActivity) {
    val c = a.components
    fun open(url: String) { a.nav.home(); c.tabs.addTab(url) }
    Page("Über", a.nav::back) {
        item { Entry("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})") }
        item { Entry("Browser-Engine", "Gecko ${org.mozilla.geckoview.BuildConfig.MOZILLA_VERSION}, dieselbe wie in Firefox ${org.mozilla.geckoview.BuildConfig.MOZ_APP_VERSION}") }
        item { Entry("Quellcode und Updates", "github.com/Sabo354/Browser", R.drawable.ic_open_in_new) { open("https://github.com/Sabo354/Browser") } }
        item { Entry("Lizenzen", "Gecko und die Bausteine von Mozilla stehen unter der Mozilla Public License 2.0.", R.drawable.ic_open_in_new) { open("about:license") } }
        item { Note("Dies ist kein Produkt von Mozilla. Firefox ist eine Marke der Mozilla Foundation.") }
    }
}

// ---- Bauteile ----
@Composable
private fun Note(text: String) = Text(text, Modifier.padding(20.dp, 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp)

private fun LazyListScope.radios(options: List<Pair<String, String>>, value: String, notes: Map<String, String> = emptyMap(), onChange: (String) -> Unit) =
    items(options) { (key, label) -> Entry(label, notes[key], leading = { RadioButton(key == value, { onChange(key) }) }) { onChange(key) } }
