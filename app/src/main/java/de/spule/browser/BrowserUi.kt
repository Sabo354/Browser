package de.spule.browser

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.storage.FrecencyThresholdOption
import mozilla.components.concept.storage.TopFrecentSiteInfo
import java.util.Calendar
import kotlin.math.sin

sealed interface Screen {
    data object Tabs : Screen
    data class Config(val page: String) : Screen
    data object Addons : Screen
    data class AddonDetail(val id: String) : Screen
    data object Bookmarks : Screen
    data object History : Screen
    data object Downloads : Screen
}
enum class Sheet { MENU, SHIELD, TRANSLATE }

/** Welche Ansicht gerade über der Webseite liegt. */
class Navigation {
    val stack = mutableStateListOf<Screen>()
    var sheet by mutableStateOf<Sheet?>(null)
    var searching by mutableStateOf(false)
    var finding by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var privateUnlocked by mutableStateOf(false)
    var privateTray by mutableStateOf(false)
    /** Geöffnete Gruppe in der Tab-Übersicht */
    var trayGroup by mutableStateOf<String?>(null)
    /** Markierte Tabs in der Übersicht, null heißt: es wird nicht markiert */
    var marked by mutableStateOf<Set<String>?>(null)
    /** Suchtext in der Übersicht */
    var trayQuery by mutableStateOf("")
    /** Tabs, für die gerade eine Gruppe gewählt wird */
    var grouping by mutableStateOf<Set<String>?>(null)

    fun open(screen: Screen) { sheet = null; stack.add(screen) }
    fun back() { stack.removeLastOrNull() }
    fun home() { stack.clear(); marked = null; sheet = null; searching = false }
}

val TabSessionState.isHome get() = content.url == HOME && parentId == null

@Composable
fun BrowserUi(a: MainActivity) {
    val c = a.components
    val nav = a.nav
    val tab = c.store.observe { it.selectedTab }
    val private = tab?.content?.private == true
    val dark = private || isDark(c.settings) || nav.fullscreen
    val view = LocalView.current
    LaunchedEffect(dark, nav.fullscreen) {
        WindowCompat.getInsetsController(a.window, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
    BrowserTheme(c.settings, private) {
        val bars = !nav.fullscreen
        Box(Modifier.fillMaxSize().background(if (bars) MaterialTheme.colorScheme.background else Color.Black)) {
            Column(Modifier.fillMaxSize().then(if (bars) Modifier.safeDrawingPadding() else Modifier)) {
                if (bars && !c.settings.toolbarBottom) TopArea(a, tab)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // Die Webansicht bleibt immer eingehängt, sonst verliert Gecko die Sitzung
                    AndroidView({ _ -> a.page }, Modifier.fillMaxSize())
                    if (bars && tab != null) {
                        if (tab.isHome) HomePage(a, tab)
                        if (tab.engineState.crashed) CrashPage(a, tab)
                    }
                    if (private && c.settings.privateLock && !nav.privateUnlocked) PrivateLock(a)
                }
                if (bars) LoginBar(a.logins)
                if (bars && tab != null) TranslateOffer(a, tab)
                if (bars && c.settings.toolbarBottom) TopArea(a, tab)
                if (bars && !WindowInsets.isImeVisible) BottomBar(a, tab)
            }
            nav.stack.lastOrNull()?.let { screen ->
                BackHandler { nav.back() }
                key(screen) {
                    when (screen) {
                        Screen.Tabs -> TabTray(a)
                        is Screen.Config -> SettingsPage(a, screen.page)
                        Screen.Addons -> AddonsPage(a)
                        is Screen.AddonDetail -> AddonDetailPage(a, screen.id)
                        Screen.Bookmarks -> BookmarksPage(a)
                        Screen.History -> HistoryPage(a)
                        Screen.Downloads -> DownloadsPage(a)
                    }
                }
            }
            if (nav.searching) { BackHandler { nav.searching = false }; SearchPage(a, tab) }
            when (nav.sheet) {
                Sheet.MENU -> MenuSheet(a, tab)
                Sheet.SHIELD -> ShieldSheet(a, tab)
                Sheet.TRANSLATE -> TranslateSheet(a, tab)
                null -> {}
            }
            ExtensionPopup(a)
            nav.grouping?.let { GroupPicker(a, it) }
        }
    }
}

// ---- Leisten ----
@Composable
private fun TopArea(a: MainActivity, tab: TabSessionState?) = Column(Modifier.background(MaterialTheme.colorScheme.background)) {
    if (a.nav.finding && tab != null) FindBar(a, tab) else AddressBar(a, tab)
    val progress = tab?.content?.progress ?: 100
    Box(Modifier.fillMaxWidth().height(2.dp)) {
        if (tab?.content?.loading == true && !tab.isHome) LinearProgressIndicator({ progress / 100f }, Modifier.fillMaxSize(), trackColor = Color.Transparent, drawStopIndicator = {})
    }
}

@Composable
private fun AddressBar(a: MainActivity, tab: TabSessionState?) {
    val c = a.components
    val url = tab?.content?.url.orEmpty()
    val home = tab == null || tab.isHome
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).height(46.dp).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { a.nav.searching = true },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(14.dp))
        when {
            home -> Sym(R.drawable.ic_search, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 20.dp)
            tab!!.content.securityInfo.isSecure -> Sym(R.drawable.ic_lock, "Sichere Verbindung", tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 17.dp)
            url.startsWith("http:") -> Sym(R.drawable.ic_error_outline, "Unsichere Verbindung", tint = MaterialTheme.colorScheme.error, size = 19.dp)
            else -> Sym(R.drawable.ic_public, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
        }
        Text(
            when { home -> "Suchen oder Adresse eingeben"; tab!!.readerState.active -> hostOf(tab.readerState.activeUrl ?: url); c.settings.fullAddress -> url; else -> hostOf(url) },
            Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp,
            color = if (home) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        if (tab != null && !home) {
            if (tab.readerState.readerable || tab.readerState.active) IconButton({ if (tab.readerState.active) a.reader.hideReaderView() else a.reader.showReaderView() }, Modifier.size(40.dp)) {
                Sym(R.drawable.ic_menu_book, "Leseansicht", tint = if (tab.readerState.active) MaterialTheme.colorScheme.primary else LocalContentColor.current, size = 21.dp)
            }
            IconButton({ if (tab.content.loading) c.sessions.stopLoading() else c.sessions.reload() }, Modifier.size(40.dp)) {
                Sym(if (tab.content.loading) R.drawable.ic_close else R.drawable.ic_refresh, if (tab.content.loading) "Laden abbrechen" else "Neu laden", size = 21.dp)
            }
            ShieldButton(tab, c.settings.tracking == "off") { a.nav.sheet = Sheet.SHIELD }
        }
    }
}

@Composable
private fun ShieldButton(tab: TabSessionState, disabled: Boolean, onClick: () -> Unit) {
    val off = tab.trackingProtection.ignoredOnTrackingProtection || disabled
    val count = tab.trackingProtection.blockedTrackers.size
    Row(
        Modifier.fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerHighest).clickable(onClick = onClick).padding(horizontal = 11.dp)
            .semantics(true) { contentDescription = if (off) "Schutz ist aus" else "Schutz, $count Tracker blockiert" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sym(R.drawable.ic_shield, tint = if (off) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .5f) else MaterialTheme.colorScheme.primary, size = 22.dp)
        if (!off && count > 0) Text(if (count > 99) "99+" else "$count", Modifier.padding(start = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BottomBar(a: MainActivity, tab: TabSessionState?) {
    val c = a.components
    val private = tab?.content?.private == true
    val group = c.groups.of(tab?.id)
    val count = c.store.observe(private) { s -> s.tabs.count { it.content.private == private } }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).height(54.dp), Arrangement.SpaceAround, Alignment.CenterVertically) {
        if (tab == null || tab.isHome || !tab.content.canGoBack) IconBtn(R.drawable.ic_home, "Startseite") { if (tab?.isHome == false) c.sessions.loadUrl(HOME) }
        else IconBtn(R.drawable.ic_arrow_back, "Zurück") { c.sessions.goBack() }
        if (tab?.content?.canGoForward == true) IconBtn(R.drawable.ic_arrow_forward, "Vorwärts") { c.sessions.goForward() }
        else IconBtn(R.drawable.ic_bookmarks, "Lesezeichen") { a.nav.open(Screen.Bookmarks) }
        Box(
            Modifier.size(width = 58.dp, height = 38.dp).clip(RoundedCornerShape(19.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .combinedClickable(onLongClick = { c.tabs.addTab(HOME, private = !private) }) { if (tab?.isHome == true) a.nav.searching = true else c.newTab(private, group) },
            Alignment.Center,
        ) { if (tab?.isHome == true) Sym(R.drawable.ic_search, "Suchen") else Sym(R.drawable.ic_add, "Neuer Tab") }
        Box(
            Modifier.size(48.dp).clip(CircleShape).combinedClickable(onLongClick = { tab?.let { closeTab(c, it) } }) {
                if (tab?.isHome == false) a.thumbnails.requestScreenshot("tray")
                a.nav.privateTray = private
                a.nav.trayGroup = group?.id
                a.nav.marked = null
                a.nav.trayQuery = ""
                a.nav.open(Screen.Tabs)
            }.semantics(true) { contentDescription = "$count Tabs" + (group?.let { ", Gruppe ${it.name}" } ?: "") }, Alignment.Center,
        ) {
            Box(Modifier.size(23.dp).border(2.dp, group?.let { groupColor(it.color) } ?: LocalContentColor.current, RoundedCornerShape(6.dp)), Alignment.Center) {
                Text(if (count > 99) "∞" else "$count", fontSize = 11.sp, fontWeight = FontWeight.Bold, lineHeight = 11.sp)
            }
        }
        IconBtn(R.drawable.ic_more_horiz, "Menü") { a.nav.sheet = Sheet.MENU }
    }
}

fun closeTab(c: Components, tab: TabSessionState) {
    val last = c.store.state.tabs.none { it.id != tab.id && it.content.private == tab.content.private }
    // Beim Thema bleiben: Nach dem Schließen folgt ein Tab derselben Gruppe
    val parent = tab.parentId?.let { c.store.state.findTab(it) }
    if (tab.id == c.store.state.selectedTabId && (parent == null || c.groups.of(parent.id) != c.groups.of(tab.id)))
        c.groups.neighbour(c.store.state.tabs.filter { it.content.private == tab.content.private }.map { it.id }, tab.id)?.let { c.tabs.selectTab(it) }
    c.tabs.removeTab(tab.id, selectParentIfExists = true)
    if (last && c.store.state.tabs.none { !it.content.private }) c.tabs.addTab(HOME)
}

@Composable
private fun FindBar(a: MainActivity, tab: TabSessionState) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val session = tab.engineState.engineSession
    val result = tab.content.findResults.lastOrNull()
    fun close() { session?.clearFindMatches(); a.nav.finding = false }
    BackHandler { close() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            text, { text = it; if (it.isEmpty()) session?.clearFindMatches() else session?.findAll(it) },
            Modifier.weight(1f).padding(start = 12.dp).focusRequester(focus), singleLine = true, textStyle = TextStyle(LocalContentColor.current, 16.sp),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions { session?.findNext(true) },
            decorationBox = { if (text.isEmpty()) Text("Auf der Seite suchen", color = MaterialTheme.colorScheme.onSurfaceVariant); it() },
        )
        if (text.isNotEmpty() && result != null) Text(if (result.numberOfMatches > 0) "${result.activeMatchOrdinal + 1}/${result.numberOfMatches}" else "0", color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconBtn(R.drawable.ic_keyboard_arrow_up, "Vorheriger Treffer") { session?.findNext(false) }
        IconBtn(R.drawable.ic_keyboard_arrow_down, "Nächster Treffer") { session?.findNext(true) }
        IconBtn(R.drawable.ic_close, "Suche schließen") { close() }
    }
}

// ---- Startseite ----
private data class Stats(val total: Int = 0, val today: Int = 0)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomePage(a: MainActivity, tab: TabSessionState) {
    val c = a.components
    val s = c.settings
    val private = tab.content.private
    var stats by remember { mutableStateOf(Stats()) }
    var sites by remember { mutableStateOf(emptyList<TopFrecentSiteInfo>()) }
    val hidden = s.hidden
    LaunchedEffect(tab.id, hidden) {
        c.engine.sumAllTrackingProtectionEvents({ stats = stats.copy(total = it) })
        val now = System.currentTimeMillis()
        val midnight = Calendar.getInstance().apply { listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND).forEach { set(it, 0) } }.timeInMillis
        c.engine.getTrackingProtectionEventsByDateRange(midnight, now, { e -> stats = stats.copy(today = e.sumOf { it.count }) })
        if (!private) sites = c.history.getTopFrecentSites(24, FrecencyThresholdOption.NONE).filter { it.url !in hidden }.distinctBy { hostOf(it.url) }.take(8)
    }
    val scenic = s.homeBackground
    val ink = if (scenic) Color.White else MaterialTheme.colorScheme.onSurface
    val soft = if (scenic) Color.White.copy(alpha = .78f) else MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clickable(false) {}) {
        if (scenic) Scenery(private)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 22.dp)) {
            if (private) {
                Sym(R.drawable.ic_visibility_off, tint = ink, size = 34.dp)
                Spacer(Modifier.height(12.dp))
                Text("Privates Surfen", color = ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text("Verlauf, Cookies und Eingaben verschwinden, sobald du alle privaten Tabs schließt. Dein Anbieter und die Websites können dich trotzdem sehen.", Modifier.padding(top = 6.dp), color = soft, lineHeight = 21.sp)
            } else {
                if (s.homeStats) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
                    Stat(number(stats.total), "Tracker\nblockiert", Color(0xFFFF9A80), soft, Modifier.weight(1f))
                    Stat(number(stats.today), "davon\nheute", Color(0xFFB9C6FF), soft, Modifier.weight(1f))
                    Stat(duration(stats.total), "Zeit gespart\n(geschätzt)", ink, soft, Modifier.weight(1f))
                }
                if (s.homeFavorites && sites.isNotEmpty()) {
                    Spacer(Modifier.height(30.dp))
                    sites.chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                            row.forEach { site ->
                                var menu by remember { mutableStateOf(false) }
                                Column(
                                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).combinedClickable(onLongClick = { menu = true }) { c.sessions.loadUrl(site.url) }.padding(vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)).background(if (scenic) Color.White.copy(alpha = .92f) else MaterialTheme.colorScheme.surfaceContainerHigh), Alignment.Center) { SiteIcon(site.url, 30.dp) }
                                    Text(hostOf(site.url).substringBeforeLast('.'), Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp), color = ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                                    DropdownMenu(menu, { menu = false }) {
                                        DropdownMenuItem({ Text("In neuem Tab öffnen") }, { menu = false; c.tabs.addTab(site.url) })
                                        DropdownMenuItem({ Text("In privatem Tab öffnen") }, { menu = false; c.tabs.addTab(site.url, private = true) })
                                        DropdownMenuItem({ Text("Von der Startseite entfernen") }, { menu = false; s.hideSite(site.url) })
                                    }
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, color: Color, soft: Color, modifier: Modifier) = Column(modifier) {
    Text(value, color = color, fontSize = 27.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    Text(label, color = soft, fontSize = 13.sp, lineHeight = 17.sp)
}

private fun number(n: Int) = "%,d".format(java.util.Locale.GERMANY, n)
/** Schätzung wie bei anderen Browsern: rund 50 Millisekunden je blockiertem Tracker. */
private fun duration(trackers: Int): String { val s = trackers / 20; return when { s >= 3600 -> "${s / 3600} Std."; s >= 60 -> "${s / 60} Min."; else -> "$s Sek." } }

/** Gezeichnete Abendlandschaft, damit die App kein Foto mitbringen muss. */
@Composable
private fun Scenery(private: Boolean) = Canvas(Modifier.fillMaxSize()) {
    val sky = if (private) listOf(Color(0xFF120B24), Color(0xFF2A1B52), Color(0xFF5A3C8E)) else listOf(Color(0xFF141B33), Color(0xFF3B2F55), Color(0xFFA6544F), Color(0xFFF0936A))
    drawRect(Brush.verticalGradient(sky, endY = size.height * .8f))
    if (!private) drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE0B8), Color(0x66FFB98A), Color.Transparent), Offset(size.width * .7f, size.height * .62f), size.width * .42f), size.width * .42f, Offset(size.width * .7f, size.height * .62f))
    val hills = if (private) listOf(Color(0xFF3B2768), Color(0xFF281A4A), Color(0xFF170E2D)) else listOf(Color(0xFF7A4256), Color(0xFF43304F), Color(0xFF1B1C30))
    hills.forEachIndexed { i, color ->
        val base = size.height * (.64f + i * .11f)
        drawPath(Path().apply {
            moveTo(0f, size.height)
            for (step in 0..60) {
                val x = step / 60f
                val y = base - size.height * (.07f - i * .012f) * (sin(x * (5.3f + i * 2.1f) + i * 2.4f) + .45f * sin(x * (13f - i * 2f) + i * 1.3f))
                lineTo(x * size.width, y)
            }
            lineTo(size.width, size.height); close()
        }, color)
    }
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .28f), Color.Transparent), endY = size.height * .5f))
}

/** Kleiner Hinweis, wenn die Seite in einer anderen Sprache ist. */
@Composable
private fun TranslateOffer(a: MainActivity, tab: TabSessionState) {
    val c = a.components
    val t = tab.translationsState
    val from = t.translationEngineState?.detectedLanguages?.documentLangTag ?: return
    var dismissed by remember { mutableStateOf(emptySet<String>()) }
    val key = tab.id + hostOf(tab.content.url)
    val name = c.store.observe(from) { s -> s.translationEngine.supportedLanguages?.fromLanguages?.find { it.code == from }?.localizedDisplayName } ?: return
    val target = c.settings.translateTo
    if (!c.settings.translateOffer || tab.isHome || !t.isExpectedTranslate || t.isTranslated || from == target || key in dismissed) return
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Die Seite ist auf $name", Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextButton({ c.sessions.translate(fromLanguage = from, toLanguage = target, options = null) }, enabled = !t.isTranslateProcessing) { Text(if (t.isTranslateProcessing) "Übersetzt …" else "Übersetzen") }
        IconBtn(R.drawable.ic_close, "Nicht übersetzen") { dismissed = dismissed + key }
    }
}

@Composable
private fun CrashPage(a: MainActivity, tab: TabSessionState) = Column(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clickable(false) {}.padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Text("Diese Seite ist abgestürzt", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    Text("Deine anderen Tabs sind nicht betroffen.", Modifier.padding(top = 6.dp, bottom = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button({ a.components.sessions.crashRecovery.invoke(listOf(tab.id)) }) { Text("Tab wiederherstellen") }
}

@Composable
private fun PrivateLock(a: MainActivity) = Column(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clickable(false) {}.padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Sym(R.drawable.ic_lock, size = 36.dp)
    Text("Private Tabs sind gesperrt", Modifier.padding(top = 14.dp, bottom = 20.dp), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    Button({ a.authenticate("Private Tabs entsperren") { a.nav.privateUnlocked = true } }) { Text("Entsperren") }
}
