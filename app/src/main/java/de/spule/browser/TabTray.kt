package de.spule.browser

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.base.images.ImageLoadRequest

/** Alle offenen Tabs. Nur sichtbare Karten werden aufgebaut, deshalb sind auch sehr viele Tabs kein Problem. */
@Composable
fun TabTray(a: MainActivity) {
    val c = a.components
    val private = a.nav.privateTray
    val list = c.settings.tabsAsList
    val all = c.store.observe { it.tabs }
    val selected = c.store.observe { it.selectedTabId }
    val undo = c.store.observe { it.undoHistory.tabs.isNotEmpty() }
    var query by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var closeAll by remember { mutableStateOf(false) }
    val tabs = all.filter { it.content.private == private && (query.isBlank() || it.content.title.contains(query, true) || it.content.url.contains(query, true)) }
    val state = rememberLazyGridState(tabs.indexOfFirst { it.id == selected }.coerceAtLeast(0))

    BrowserTheme(c.settings, private) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clickable(false) {}.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp)) {
                    Segment("${all.count { !it.content.private }} Tabs", !private) { a.nav.privateTray = false }
                    Segment("${all.count { it.content.private }} Privat", private) { a.nav.privateTray = true }
                }
                Spacer(Modifier.weight(1f))
                IconBtn(if (list) R.drawable.ic_grid_view else R.drawable.ic_list, if (list) "Als Kacheln" else "Als Liste") { c.settings.tabsAsList = !list }
                Box {
                    IconBtn(R.drawable.ic_more_vert, "Mehr") { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Zuletzt geschlossenen Tab öffnen") }, { menu = false; c.tabs.undo() }, enabled = undo)
                        DropdownMenuItem({ Text(if (private) "Alle privaten Tabs schließen" else "Alle Tabs schließen") }, { menu = false; closeAll = true }, enabled = tabs.isNotEmpty())
                        DropdownMenuItem({ Text("Tab-Einstellungen") }, { menu = false; a.nav.open(Screen.Config("tabs")) })
                    }
                }
            }
            if (all.count { it.content.private == private } > 6) Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp, 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Sym(R.drawable.ic_search, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 19.dp)
                BasicTextField(query, { query = it }, Modifier.weight(1f).padding(start = 10.dp), singleLine = true, textStyle = TextStyle(LocalContentColor.current, 15.sp), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { if (query.isEmpty()) Text("Tabs durchsuchen", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp); it() })
            }
            Box(Modifier.weight(1f)) {
                if (tabs.isEmpty()) Empty(if (query.isNotBlank()) "Kein Tab passt zu „$query“." else if (private) "Keine privaten Tabs offen." else "Keine Tabs offen.")
                LazyVerticalGrid(
                    if (list) GridCells.Fixed(1) else GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), state, PaddingValues(12.dp, 8.dp, 12.dp, 90.dp),
                    verticalArrangement = Arrangement.spacedBy(if (list) 6.dp else 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(tabs, key = { it.id }) { tab ->
                        val open = { c.tabs.selectTab(tab.id); a.nav.home() }
                        val close = { closeTab(c, tab) }
                        Box(Modifier.animateItem()) { if (list) TabRow(tab, tab.id == selected, open, close) else TabCard(c, tab, tab.id == selected, open, close) }
                    }
                }
                FloatingActionButton(
                    { c.tabs.addTab(HOME, private = private); a.nav.home() }, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                    shape = RoundedCornerShape(28.dp), containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                ) { Sym(R.drawable.ic_add, "Neuer Tab") }
            }
        }
        if (closeAll) Confirm("${tabs.size} Tabs schließen?", "Du kannst sie direkt danach über das Menü wieder öffnen.".takeIf { !private } ?: "Private Tabs lassen sich nicht wiederherstellen.", "Schließen", { closeAll = false }) {
            if (private) c.tabs.removePrivateTabs() else c.tabs.removeNormalTabs()
            if (c.store.state.tabs.none { !it.content.private }) { c.tabs.addTab(HOME); if (!private) a.nav.home() }
            a.nav.privateTray = false
        }
    }
}

@Composable
private fun Segment(text: String, active: Boolean, onClick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(19.dp)).background(if (active) MaterialTheme.colorScheme.background else androidx.compose.ui.graphics.Color.Transparent)
        .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
) { Text(text, fontSize = 14.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
private fun TabCard(c: Components, tab: TabSessionState, active: Boolean, onOpen: () -> Unit, onClose: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val picture by produceState<Bitmap?>(null, tab.id, active) { if (!tab.isHome) value = runCatching { c.thumbnails.loadThumbnail(ImageLoadRequest(tab.id, 480, tab.content.private)).await() }.getOrNull() }
    Column(
        Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(if (active) 2.dp else 1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape).clickable(onClick = onOpen),
    ) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!tab.isHome) SiteIcon(tab.content.url, 17.dp, tab.content.private)
            Text(titleOf(tab.content.title, tab.content.url), Modifier.weight(1f).padding(start = 8.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClose, Modifier.size(40.dp)) { Sym(R.drawable.ic_close, "Tab schließen", size = 18.dp) }
        }
        Box(Modifier.fillMaxWidth().aspectRatio(.82f).background(MaterialTheme.colorScheme.surfaceContainerLow), Alignment.Center) {
            val p = picture
            if (p != null) Image(p.asImageBitmap(), null, Modifier.fillMaxSize(), Alignment.TopCenter, ContentScale.Crop)
            else if (tab.isHome) Sym(R.drawable.ic_home, tint = MaterialTheme.colorScheme.outline, size = 34.dp)
            else SiteIcon(tab.content.url, 38.dp, tab.content.private)
        }
    }
}

@Composable
private fun TabRow(tab: TabSessionState, active: Boolean, onOpen: () -> Unit, onClose: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
        .clickable(onClick = onOpen).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically,
) {
    if (tab.isHome) Sym(R.drawable.ic_home) else SiteIcon(tab.content.url, 24.dp, tab.content.private)
    Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(titleOf(tab.content.title, tab.content.url), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!tab.isHome) Text(hostOf(tab.content.url), fontSize = 12.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    IconBtn(R.drawable.ic_close, "Tab schließen", onClick = onClose)
}
