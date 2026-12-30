package de.spule.browser

import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.fetch.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

private data class Hit(val title: String, val detail: String, val icon: Int?, val url: String?, val tabId: String? = null)

/** Suche und Adresseingabe über den ganzen Bildschirm. */
@Composable
fun SearchPage(a: MainActivity, tab: TabSessionState?) {
    val c = a.components
    val s = c.settings
    val private = tab?.content?.private == true
    val current = tab?.takeUnless { it.isHome }?.content?.url.orEmpty()
    var engine by remember { mutableStateOf(s.engine(private)) }
    var text by remember { mutableStateOf(TextFieldValue(current, TextRange(0, current.length))) }
    var hits by remember { mutableStateOf(emptyList<Hit>()) }
    var words by remember { mutableStateOf(emptyList<String>()) }
    var pick by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val query = text.text.trim()
    val clipboard = remember { a.getSystemService(ClipboardManager::class.java) }
    val canPaste = remember { clipboard.hasPrimaryClip() && clipboard.primaryClipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true }

    fun go(url: String) {
        a.nav.searching = false
        if (tab == null) c.tabs.addTab(url, private = private) else c.sessions.loadUrl(url)
    }
    fun submit(value: String) { if (value.isNotBlank()) go(toUrl(value.trim(), engine)) }

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query, engine) {
        if (query.isEmpty() || query == current) { hits = emptyList(); words = emptyList(); return@LaunchedEffect }
        hits = withContext(Dispatchers.IO) {
            buildList {
                if (s.suggestTabs) c.store.state.tabs.filter { it.id != tab?.id && !it.isHome && it.content.private == private && (it.content.title.contains(query, true) || it.content.url.contains(query, true)) }
                    .take(3).forEach { add(Hit(titleOf(it.content.title, it.content.url), "Zu offenem Tab wechseln", R.drawable.ic_tab, it.content.url, it.id)) }
                if (s.suggestBookmarks) c.bookmarks.searchBookmarks(query, 4).getOrNull().orEmpty().forEach { b -> b.url?.let { add(Hit(b.title?.ifBlank { null } ?: hostOf(it), it, R.drawable.ic_bookmark, it)) } }
                if (s.suggestHistory) c.history.getSuggestions(query, 6).sortedByDescending { it.score }.forEach { add(Hit(it.title?.ifBlank { null } ?: hostOf(it.url), it.url, null, it.url)) }
            }.distinctBy { it.tabId ?: it.url }.take(8)
        }
    }
    LaunchedEffect(query, engine) {
        val template = engine.suggest
        // Adressen gehen nie an die Suchmaschine
        if (query.isEmpty() || query == current || template == null || !s.searchSuggestions || private && !s.searchSuggestionsPrivate || query.contains("://")) { words = emptyList(); return@LaunchedEffect }
        delay(180)
        words = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request(template.replace("%s", URLEncoder.encode(query, "UTF-8")), connectTimeout = 4L to TimeUnit.SECONDS, readTimeout = 4L to TimeUnit.SECONDS, cookiePolicy = Request.CookiePolicy.OMIT, private = private)
                c.client.fetch(request).use { r -> JSONArray(r.body.string()).getJSONArray(1).let { l -> List(l.length()) { l.getString(it) } } }
            }.getOrDefault(emptyList()).filter { !it.equals(query, true) }.take(6)
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clickable(false) {}.safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp, 6.dp).heightIn(min = 50.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Row(Modifier.clickable { pick = true }.padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SiteIcon(engine.url.substringBefore('?'), 22.dp)
                    Sym(R.drawable.ic_keyboard_arrow_down, "Suchmaschine wechseln, jetzt ${engine.name}", size = 18.dp)
                }
                DropdownMenu(pick, { pick = false }) {
                    s.engines.forEach { e -> DropdownMenuItem({ Text(e.name) }, { engine = e; pick = false }, leadingIcon = { SiteIcon(e.url.substringBefore('?'), 22.dp) }) }
                    HorizontalDivider()
                    DropdownMenuItem({ Text("Sucheinstellungen") }, { pick = false; a.nav.searching = false; a.nav.open(Screen.Config("search")) }, leadingIcon = { Sym(R.drawable.ic_settings) })
                }
            }
            BasicTextField(
                text, { text = it }, Modifier.weight(1f).padding(horizontal = 6.dp).focusRequester(focus), singleLine = true,
                textStyle = TextStyle(LocalContentColor.current, 16.sp), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Uri, ImeAction.Go), keyboardActions = KeyboardActions { submit(text.text) },
                decorationBox = { if (text.text.isEmpty()) Text("Suchen oder Adresse eingeben", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp, maxLines = 1); it() },
            )
            if (text.text.isNotEmpty()) IconBtn(R.drawable.ic_close, "Eingabe löschen") { text = TextFieldValue("") }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (query.isEmpty() && canPaste && s.suggestClipboard) item {
                Entry("Einfügen und öffnen", "Aus der Zwischenablage", R.drawable.ic_content_paste) { clipboard.primaryClip?.getItemAt(0)?.coerceToText(a)?.toString()?.let(::submit) }
            }
            if (current.isNotEmpty() && query == current) item {
                Entry(titleOf(tab?.content?.title.orEmpty(), current), current, leading = { SiteIcon(current) }, trailing = {
                    Row {
                        IconBtn(R.drawable.ic_content_copy, "Adresse kopieren") { clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Adresse", current)); a.nav.searching = false }
                        IconBtn(R.drawable.ic_share, "Teilen") { a.nav.searching = false; a.share(current, tab?.content?.title.orEmpty()) }
                    }
                })
            }
            if (query.isNotEmpty() && query != current) item { Entry(query, if (toUrl(query, engine) == engine.url.replace("%s", URLEncoder.encode(query, "UTF-8"))) "Mit ${engine.name} suchen" else "Adresse öffnen", R.drawable.ic_search) { submit(query) } }
            items(words) { word ->
                Entry(word, icon = R.drawable.ic_search, trailing = { IconBtn(R.drawable.ic_north_west, "Übernehmen") { text = TextFieldValue("$word ", TextRange(word.length + 1)) } }) { go(engine.url.replace("%s", URLEncoder.encode(word, "UTF-8"))) }
            }
            items(hits) { hit ->
                Entry(hit.title, hit.detail, hit.icon, leading = if (hit.icon == null) ({ SiteIcon(hit.url!!) }) else null) {
                    if (hit.tabId != null) { a.nav.searching = false; c.tabs.selectTab(hit.tabId) } else hit.url?.let(::go)
                }
            }
        }
    }
}
