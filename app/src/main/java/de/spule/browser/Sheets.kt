package de.spule.browser

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import mozilla.components.browser.engine.gecko.GeckoEngineView
import mozilla.components.browser.state.action.WebExtensionAction
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy.TrackingCategory
import mozilla.components.concept.engine.permission.SitePermissions
import mozilla.components.concept.engine.permission.SitePermissions.Status

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(a: MainActivity, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    { a.nav.sheet = null }, sheetState = rememberModalBottomSheetState(true), containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
) { Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), content = content) }

// ---- Hauptmenü ----
@Composable
fun MenuSheet(a: MainActivity, tab: TabSessionState?) = Sheet(a) {
    val c = a.components
    val nav = a.nav
    val page = tab != null && !tab.isHome
    val url = tab?.content?.url.orEmpty()
    val scope = rememberCoroutineScope()
    var marked by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(url) { if (page) marked = c.bookmarks.getBookmarksWithUrl(url).getOrNull()?.firstOrNull()?.guid }
    fun run(action: () -> Unit) { nav.sheet = null; action() }

    if (page) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp)) {
            Quick(R.drawable.ic_arrow_forward, "Vorwärts", tab!!.content.canGoForward, Modifier.weight(1f)) { run { c.sessions.goForward() } }
            Quick(if (marked != null) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border, if (marked != null) "Gemerkt" else "Merken", true, Modifier.weight(1f)) {
                scope.launch {
                    val old = marked
                    if (old != null) { c.bookmarks.deleteNode(old); marked = null }
                    else marked = c.bookmarks.addItem(BOOKMARKS_ROOT, url, tab.content.title.ifBlank { hostOf(url) }, null).getOrNull()
                }
            }
            Quick(R.drawable.ic_share, "Teilen", true, Modifier.weight(1f)) { run { a.share(url, tab.content.title) } }
            Quick(R.drawable.ic_refresh, "Neu laden", true, Modifier.weight(1f)) { run { c.sessions.reload() } }
        }
        Spacer(Modifier.height(10.dp))
    }
    val group = c.groups.of(tab?.id)
    if (group != null) Entry("Neuer Tab in „${group.name}“", leading = { GroupDot(group.color, 24.dp) }) { run { c.newTab(group.private, group) } }
    Entry(if (group != null) "Neuer Tab ohne Gruppe" else "Neuer Tab", icon = R.drawable.ic_add) { run { c.tabs.addTab(HOME) } }
    Entry("Neuer privater Tab", icon = R.drawable.ic_visibility_off) { run { c.tabs.addTab(HOME, private = true) } }
    if (tab != null) Entry(if (group != null) "Tab in andere Gruppe verschieben" else "Tab zu einer Gruppe hinzufügen", icon = R.drawable.ic_folder) { run { nav.grouping = setOf(tab.id) } }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Entry("Lesezeichen", icon = R.drawable.ic_bookmarks) { nav.open(Screen.Bookmarks) }
    Entry("Verlauf", icon = R.drawable.ic_history) { nav.open(Screen.History) }
    Entry("Downloads", icon = R.drawable.ic_download) { nav.open(Screen.Downloads) }
    Entry("Passwörter", icon = R.drawable.ic_key) { nav.open(Screen.Config("logins")) }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    ExtensionActions(a, tab)
    Entry("Erweiterungen", "uBlock Origin und andere Add-ons von Firefox", R.drawable.ic_extension) { nav.open(Screen.Addons) }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    if (page) {
        Entry("Auf der Seite suchen", icon = R.drawable.ic_find_in_page) { run { nav.finding = true } }
        Toggle("Desktop-Version", checked = tab!!.content.desktopMode, icon = R.drawable.ic_desktop_windows) { run { c.sessions.requestDesktopSite(it) } }
        Entry(if (tab.translationsState.isTranslated) "Übersetzung" else "Seite übersetzen", icon = R.drawable.ic_translate) { nav.sheet = Sheet.TRANSLATE }
        if (tab.readerState.readerable || tab.readerState.active) Entry(if (tab.readerState.active) "Leseansicht beenden" else "Leseansicht", icon = R.drawable.ic_menu_book) {
            run { if (tab.readerState.active) a.reader.hideReaderView() else a.reader.showReaderView() }
        }
        if (tab.readerState.active) Entry("Schrift der Leseansicht", icon = R.drawable.ic_tune) { run { a.reader.showControls() } }
        Entry("Zum Startbildschirm hinzufügen", icon = R.drawable.ic_add_to_home_screen) { run { a.addToHomeScreen(tab) } }
        Entry("Als PDF speichern", icon = R.drawable.ic_folder) { run { c.sessions.saveToPdf() } }
        Entry("Drucken", icon = R.drawable.ic_print) { run { c.sessions.printContent() } }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    Entry("Einstellungen", icon = R.drawable.ic_settings) { nav.open(Screen.Config("main")) }
    if (c.settings.clearOnExit) Entry("Beenden und Daten löschen", icon = R.drawable.ic_power_settings_new) { run { a.quit() } }
}

@Composable
private fun Quick(icon: Int, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(enabled, onClick = onClick).padding(vertical = 12.dp).alpha(if (enabled) 1f else .4f),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Sym(icon)
    Text(label, Modifier.padding(top = 4.dp), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
}

/** Schaltflächen der Erweiterungen, zum Beispiel das Fenster von uBlock Origin. */
@Composable
private fun ExtensionActions(a: MainActivity, tab: TabSessionState?) {
    val extensions = a.components.store.observe { it.extensions.values.filter { e -> e.enabled && !e.isBuiltIn } }
    extensions.forEach { ext ->
        if (tab?.content?.private == true && !ext.allowedInPrivateBrowsing) return@forEach
        val action = (ext.browserAction ?: ext.pageAction)?.let { it.copyWithOverride(tab?.extensionState?.get(ext.id)?.let { t -> t.browserAction ?: t.pageAction }) } ?: return@forEach
        val icon by produceState<Bitmap?>(null, action) { value = runCatching { action.loadIcon?.invoke(72) }.getOrNull() }
        Entry(
            action.title?.ifBlank { null } ?: ext.name ?: ext.id, enabled = action.enabled != false,
            leading = { icon?.let { Image(it.asImageBitmap(), null, Modifier.size(24.dp)) } ?: Sym(R.drawable.ic_extension) },
            trailing = action.badgeText?.takeIf { it.isNotBlank() }?.let { b -> { Badge { Text(b) } } },
        ) { a.nav.sheet = null; action.onClick() }
    }
}

/** Das kleine Fenster, das eine Erweiterung öffnet. */
@Composable
fun ExtensionPopup(a: MainActivity) {
    val store = a.components.store
    val ext = store.observe { s -> s.extensions.values.find { it.popupSession != null } } ?: return
    val session = ext.popupSession ?: return
    fun close() { store.dispatch(WebExtensionAction.UpdatePopupSessionAction(ext.id, popupSession = null)); session.close() }
    Dialog(::close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().clickable(onClick = ::close).safeDrawingPadding(), Alignment.BottomCenter) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(.72f).clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).clickable(false) {}) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ext.name ?: "Erweiterung", Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconBtn(R.drawable.ic_settings, "Details") { close(); a.nav.open(Screen.AddonDetail(ext.id)) }
                    IconBtn(R.drawable.ic_close, "Schließen") { close() }
                }
                AndroidView({ GeckoEngineView(it).apply { render(session) } }, Modifier.fillMaxSize(), onRelease = { it.release() })
            }
        }
    }
}

// ---- Schutz pro Seite ----
@Composable
fun ShieldSheet(a: MainActivity, tab: TabSessionState?) = Sheet(a) {
    if (tab == null) return@Sheet
    val c = a.components
    val scope = rememberCoroutineScope()
    val url = tab.content.url
    val host = hostOf(url)
    val origin = url.toUri().let { "${it.scheme}://${it.authority}" }
    val off = tab.trackingProtection.ignoredOnTrackingProtection
    val blocked = tab.trackingProtection.blockedTrackers
    var details by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var permissions by remember { mutableStateOf<SitePermissions?>(null) }
    LaunchedEffect(origin) { permissions = c.permissions.findSitePermissionsBy(origin, private = tab.content.private) }

    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        SiteIcon(url, 34.dp, tab.content.private)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(host, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (off) "Schutz ist für diese Seite aus" else "Schutz ist an", color = if (off) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, fontSize = 14.sp)
        }
        Switch(!off, { on -> if (on) c.tracking.removeException(tab.id) else c.tracking.addException(tab.id); c.sessions.reload() }, enabled = c.settings.tracking != "off")
    }
    Row(
        Modifier.fillMaxWidth().padding(20.dp, 16.dp, 20.dp, 6.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(blocked.isNotEmpty()) { details = !details }.padding(18.dp, 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${blocked.size}", fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        Text("Tracker auf dieser Seite blockiert", Modifier.weight(1f).padding(horizontal = 14.dp), fontSize = 14.sp)
        if (blocked.isNotEmpty()) Sym(if (details) R.drawable.ic_keyboard_arrow_up else R.drawable.ic_keyboard_arrow_down, "Einzelheiten")
    }
    if (details) blocked.groupBy { label(it.trackingCategories.firstOrNull()) }.forEach { (name, list) ->
        Entry(name, list.map { hostOf(it.url) }.distinct().joinToString(", "), trailing = { Text("${list.size}", color = MaterialTheme.colorScheme.onSurfaceVariant) })
    }
    if (off) Text("Falls die Seite jetzt funktioniert, hatte der Schutz sie gestört.", Modifier.padding(20.dp, 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)

    val security = tab.content.securityInfo
    Entry(
        if (security.isSecure) "Verbindung ist verschlüsselt" else "Verbindung ist nicht verschlüsselt",
        if (security.isSecure) security.issuer.takeIf { it.isNotBlank() }?.let { "Bestätigt von $it" } else "Gib hier keine Passwörter oder Zahlungsdaten ein.",
        if (security.isSecure) R.drawable.ic_lock else R.drawable.ic_error_outline,
    )
    permissions?.let { p ->
        fun save(new: SitePermissions) { permissions = new; scope.launch { c.permissions.update(new, tab.content.private); c.sessions.reload() } }
        if (p.camera != Status.NO_DECISION) Toggle("Kamera", checked = p.camera.isAllowed(), icon = R.drawable.ic_camera_alt) { save(p.copy(camera = p.camera.toggle())) }
        if (p.microphone != Status.NO_DECISION) Toggle("Mikrofon", checked = p.microphone.isAllowed(), icon = R.drawable.ic_mic) { save(p.copy(microphone = p.microphone.toggle())) }
        if (p.location != Status.NO_DECISION) Toggle("Standort", checked = p.location.isAllowed(), icon = R.drawable.ic_location_on) { save(p.copy(location = p.location.toggle())) }
        if (p.notification != Status.NO_DECISION) Toggle("Benachrichtigungen", checked = p.notification.isAllowed(), icon = R.drawable.ic_notifications) { save(p.copy(notification = p.notification.toggle())) }
    }
    Entry("Cookies und Daten dieser Seite löschen", "Du wirst dort abgemeldet.", R.drawable.ic_cookie) { clear = true }
    Entry("Schutz für alle Seiten einstellen", icon = R.drawable.ic_tune) { a.nav.open(Screen.Config("tracking")) }
    if (clear) Confirm("Daten von $host löschen?", "Cookies, Anmeldungen und gespeicherte Dateien dieser Seite werden entfernt.", "Löschen", { clear = false }) {
        c.engine.clearData(Engine.BrowsingData.select(Engine.BrowsingData.ALL_SITE_DATA), host, onSuccess = { c.sessions.reload(tab.id) })
        a.nav.sheet = null
    }
}

private fun label(category: TrackingCategory?) = when (category) {
    TrackingCategory.AD -> "Werbung"
    TrackingCategory.ANALYTICS -> "Statistik"
    TrackingCategory.SOCIAL, TrackingCategory.MOZILLA_SOCIAL -> "Soziale Netzwerke"
    TrackingCategory.CRYPTOMINING -> "Krypto-Schürfer"
    TrackingCategory.FINGERPRINTING -> "Digitaler Fingerabdruck"
    else -> "Inhalte zur Aktivitätenverfolgung"
}

// ---- Übersetzen ----
@Composable
fun TranslateSheet(a: MainActivity, tab: TabSessionState?) = Sheet(a) {
    if (tab == null) return@Sheet
    val c = a.components
    val support = c.store.observe { it.translationEngine.supportedLanguages }
    val t = tab.translationsState
    val detected = t.translationEngineState?.detectedLanguages?.documentLangTag
    val from = support?.fromLanguages.orEmpty().map { it.code to (it.localizedDisplayName ?: it.code) }.sortedBy { it.second }
    val to = support?.toLanguages.orEmpty().map { it.code to (it.localizedDisplayName ?: it.code) }.sortedBy { it.second }
    var source by remember(detected) { mutableStateOf(t.translationEngineState?.requestedTranslationPair?.fromLanguage ?: detected.orEmpty()) }
    var target by remember { mutableStateOf(c.settings.translateTo) }
    Text("Seite übersetzen", Modifier.padding(horizontal = 20.dp), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    Text("Die Übersetzung läuft auf deinem Handy. Die Texte verlassen es nicht, nur das Sprachpaket wird einmal geladen.", Modifier.padding(20.dp, 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp)
    if (from.isEmpty()) {
        Text("Die Sprachliste ist noch nicht geladen. Prüfe deine Verbindung und versuche es gleich noch einmal.", Modifier.padding(20.dp, 10.dp))
        return@Sheet
    }
    Choice("Von", from, source, onChange = { source = it })
    Choice("Nach", to, target, onChange = { target = it; c.settings.translateTo = it })
    if (t.translationError != null) Text("Übersetzen hat nicht geklappt. Für dieses Sprachpaar gibt es vielleicht noch kein Paket.", Modifier.padding(20.dp, 8.dp), color = MaterialTheme.colorScheme.error)
    Row(Modifier.fillMaxWidth().padding(20.dp, 12.dp), Arrangement.spacedBy(12.dp)) {
        if (t.isTranslated) OutlinedButton({ c.sessions.translateRestore(); a.nav.sheet = null }, Modifier.weight(1f)) { Text("Original zeigen") }
        Button({ c.sessions.translate(fromLanguage = source, toLanguage = target, options = null) }, Modifier.weight(1f), enabled = source.isNotEmpty() && source != target && !t.isTranslateProcessing) {
            Text(if (t.isTranslateProcessing) "Übersetzt …" else "Übersetzen")
        }
    }
}
