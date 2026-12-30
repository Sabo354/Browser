package de.spule.browser

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.base.images.ImageLoadRequest

/** Alle offenen Tabs und Gruppen. Nur sichtbare Karten werden aufgebaut, deshalb sind auch sehr viele Tabs kein Problem. */
@Composable
fun TabTray(a: MainActivity) {
    val c = a.components
    val nav = a.nav
    val private = nav.privateTray
    val list = c.settings.tabsAsList
    val all = c.store.observe { it.tabs }
    val selected = c.store.observe { it.selectedTabId }
    val undo = c.store.observe { it.undoHistory.tabs.isNotEmpty() }
    val query = nav.trayQuery
    var closing by remember { mutableStateOf<List<TabSessionState>?>(null) }
    var newGroup by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var dissolving by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf<String?>(null) }

    val here = all.filter { it.content.private == private }
    val members = here.groupBy { c.groups.of(it.id) }
    val group = c.groups.find(nav.trayGroup)?.takeIf { it in members }
    val searching = query.isNotBlank()
    // Oben stehen Gruppen und lose Tabs, die Suche findet dort auch Tabs in Gruppen
    val base = when { group != null -> members[group].orEmpty(); searching -> here; else -> members[null].orEmpty() }
    val tabs = if (searching) base.filter { it.content.title.contains(query.trim(), true) || it.content.url.contains(query.trim(), true) } else base
    val groups = if (group != null) emptyList() else c.groups.all.filter { it in members && (!searching || it.name.contains(query.trim(), true)) }
    val marked = nav.marked?.let { m -> m intersect here.map { it.id }.toSet() }

    val topState = rememberLazyGridState(if (group == null) (tabs.indexOfFirst { it.id == selected }.takeIf { it >= 0 }?.plus(groups.size) ?: 0) else 0)
    val groupState = key(group?.id) { rememberLazyGridState(tabs.indexOfFirst { it.id == selected }.coerceAtLeast(0)) }

    fun show(id: String?) { nav.trayGroup = id; nav.marked = null; nav.trayQuery = ""; last = null }
    fun mark(id: String) { nav.marked = marked.orEmpty().let { if (id in it) it - id else it + id }; last = id }
    /** Lange drücken beginnt das Markieren, danach markiert es alles bis zum zuletzt angetippten Tab. */
    fun hold(id: String) {
        val from = tabs.indexOfFirst { it.id == last }
        val to = tabs.indexOfFirst { it.id == id }
        if (marked.isNullOrEmpty() || from < 0) { nav.marked = marked.orEmpty() + id }
        else nav.marked = marked + tabs.subList(minOf(from, to), maxOf(from, to) + 1).map { it.id }
        last = id
    }

    BackHandler(group != null) { show(null) }
    BackHandler(marked != null) { nav.marked = null }

    BrowserTheme(c.settings, private) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clickable(false) {}.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (marked != null) {
                    IconBtn(R.drawable.ic_close, "Markieren beenden") { nav.marked = null }
                    Text(if (marked.isEmpty()) "Tabs antippen" else "${marked.size} markiert", Modifier.weight(1f).padding(start = 6.dp), fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    val shown = tabs.map { it.id }.toSet()
                    val full = shown.isNotEmpty() && marked.containsAll(shown)
                    TextButton({ nav.marked = if (full) marked - shown else marked + shown }) { Text(if (full) "Keine" else "Alle") }
                } else {
                    if (group != null) {
                        IconBtn(R.drawable.ic_arrow_back, "Alle Tabs und Gruppen") { show(null) }
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Gruppe bearbeiten") { editing = true }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            GroupDot(group.color)
                            Text(group.name, Modifier.weight(1f, false).padding(horizontal = 10.dp), fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${base.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Row(Modifier.clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp)) {
                            Segment("${all.count { !it.content.private }} Tabs", !private) { show(null); nav.privateTray = false }
                            Segment("${all.count { it.content.private }} Privat", private) { show(null); nav.privateTray = true }
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    IconBtn(if (list) R.drawable.ic_grid_view else R.drawable.ic_list, if (list) "Als Kacheln" else "Als Liste") { c.settings.tabsAsList = !list }
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        fun run(action: () -> Unit) { menu = false; action() }
                        IconBtn(R.drawable.ic_more_vert, "Mehr") { menu = true }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Tabs markieren") }, { run { last = null; nav.marked = emptySet() } }, enabled = tabs.isNotEmpty())
                            if (group == null) DropdownMenuItem({ Text("Neue Gruppe") }, { run { newGroup = true } })
                            else {
                                DropdownMenuItem({ Text("Name und Farbe ändern") }, { run { editing = true } })
                                DropdownMenuItem({ Text("Gruppe auflösen") }, { run { dissolving = true } })
                                DropdownMenuItem({ Text("Gruppe schließen") }, { run { closing = members[group] } })
                            }
                            DropdownMenuItem({ Text("Zuletzt geschlossene Tabs öffnen") }, { run { c.tabs.undo() } }, enabled = undo)
                            if (group == null) DropdownMenuItem({ Text(if (private) "Alle privaten Tabs schließen" else "Alle Tabs schließen") }, { run { closing = here } }, enabled = here.isNotEmpty())
                            DropdownMenuItem({ Text("Tab-Einstellungen") }, { run { nav.open(Screen.Config("tabs")) } })
                        }
                    }
                }
            }
            if ((if (group != null) base else here).size > 6 || searching) Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp, 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Sym(R.drawable.ic_search, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 19.dp)
                BasicTextField(query, { nav.trayQuery = it }, Modifier.weight(1f).padding(start = 10.dp), singleLine = true, textStyle = TextStyle(LocalContentColor.current, 15.sp), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { if (query.isEmpty()) Text(if (group != null) "In dieser Gruppe suchen" else "Tabs durchsuchen", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp); it() })
            }
            Box(Modifier.weight(1f)) {
                if (tabs.isEmpty() && groups.isEmpty()) Empty(if (searching) "Kein Tab passt zu „$query“." else if (private) "Keine privaten Tabs offen." else "Keine Tabs offen.")
                LazyVerticalGrid(
                    if (list) GridCells.Fixed(1) else GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), if (group != null) groupState else topState, PaddingValues(12.dp, 8.dp, 12.dp, 90.dp),
                    verticalArrangement = Arrangement.spacedBy(if (list) 6.dp else 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(groups, key = { "g" + it.id }) { g ->
                        val inside = members[g].orEmpty()
                        val active = inside.any { it.id == selected }
                        Box(Modifier.animateItem().alpha(if (marked != null) .4f else 1f)) {
                            if (list) GroupRow(g, inside, active, marked == null) { show(g.id) } else GroupCard(c, g, inside, active, marked == null) { show(g.id) }
                        }
                    }
                    items(tabs, key = { it.id }) { tab ->
                        val open = { if (marked != null) mark(tab.id) else { c.tabs.selectTab(tab.id); nav.home() } }
                        val close = { closeTab(c, tab) }
                        val state = CardState(tab.id == selected, marked?.contains(tab.id), if (group == null) c.groups.of(tab.id) else null)
                        Box(Modifier.animateItem()) { if (list) TabRow(tab, state, open, { hold(tab.id) }, close) else TabCard(c, tab, state, open, { hold(tab.id) }, close) }
                    }
                }
                if (marked == null) FloatingActionButton(
                    { c.newTab(private, group); nav.home() }, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                    shape = RoundedCornerShape(28.dp), containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                ) { Sym(R.drawable.ic_add, if (group != null) "Neuer Tab in dieser Gruppe" else "Neuer Tab") }
            }
            if (marked != null) Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp, 10.dp)) {
                Text("Weiteren Tab lange drücken: alle dazwischen markieren", Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                    Button({ nav.grouping = marked }, Modifier.weight(1f), enabled = marked.isNotEmpty()) { Text("In Gruppe") }
                    OutlinedButton({ closing = here.filter { it.id in marked } }, Modifier.weight(1f), enabled = marked.isNotEmpty()) { Text("Schließen") }
                }
            }
        }
        closing?.let { list ->
            val whole = list.size == here.size && members.keys.any { it != null }
            Confirm(
                if (list.size == 1) "Tab schließen?" else "${list.size} Tabs schließen?",
                (if (whole) "Das schließt auch alle Gruppen. " else "") + if (private) "Private Tabs lassen sich nicht wiederherstellen." else "Du kannst sie 10 Minuten lang über das Menü wieder öffnen.",
                "Schließen", { closing = null },
            ) {
                nav.marked = null
                c.tabs.removeTabs(list.map { it.id })
                if (c.store.state.tabs.none { !it.content.private }) { c.tabs.addTab(HOME); if (!private) nav.home() }
                if (c.store.state.tabs.none { it.content.private == private }) nav.privateTray = false
            }
        }
        if (newGroup) GroupDialog("Neue Gruppe", "Erstellen", "", c.groups.nextColor(private), "Gruppe ${members.keys.count { it != null } + 1}", { newGroup = false }) { name, color ->
            // Eine Gruppe besteht aus Tabs, deshalb beginnt sie mit einem neuen
            c.newTab(private, c.groups.create(name, color, private, emptyList()))
            nav.home()
        }
        if (editing && group != null) GroupDialog("Gruppe bearbeiten", "Speichern", group.name, group.color, group.name, { editing = false }) { name, color -> c.groups.edit(group.id, name, color) }
        if (dissolving && group != null) Confirm("Gruppe „${group.name}“ auflösen?", "Die Tabs bleiben offen und stehen dann wieder einzeln in der Übersicht.", "Auflösen", { dissolving = false }) { c.groups.dissolve(group.id); show(null) }
    }
}

/** @param marked null, wenn gerade nicht markiert wird */
private class CardState(val active: Boolean, val marked: Boolean?, val group: TabGroup?) {
    val strong get() = marked ?: active
}

@Composable
private fun CloseOrMark(state: CardState, onClose: () -> Unit) {
    if (state.marked == null) IconButton(onClose, Modifier.size(40.dp)) { Sym(R.drawable.ic_close, "Tab schließen", size = 18.dp) }
    else Box(Modifier.size(40.dp), Alignment.Center) {
        val on = state.marked
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                .border(2.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, CircleShape), Alignment.Center,
        ) { if (on) Sym(R.drawable.ic_check, "Markiert", tint = MaterialTheme.colorScheme.onPrimary, size = 16.dp) }
    }
}

@Composable
private fun GroupCard(c: Components, group: TabGroup, tabs: List<TabSessionState>, active: Boolean, enabled: Boolean, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(if (active) 2.dp else 1.dp, if (active) groupColor(group.color) else MaterialTheme.colorScheme.outlineVariant, shape).clickable(enabled, onClick = onOpen),
    ) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            GroupDot(group.color)
            Text(group.name, Modifier.weight(1f).padding(horizontal = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${tabs.size}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        Column(Modifier.fillMaxWidth().aspectRatio(.82f).background(groupColor(group.color).copy(alpha = .22f)).padding(8.dp), Arrangement.spacedBy(8.dp)) {
            for (row in 0..1) Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                for (i in row * 2..row * 2 + 1) Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = if (i < tabs.size) 1f else .35f)), Alignment.Center) {
                    if (i == 3 && tabs.size > 4) Text("+${tabs.size - 3}", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else tabs.getOrNull(i)?.let { key(it.id) { Preview(c, it, false, 240, 24.dp) } }
                }
            }
        }
    }
}

@Composable
private fun GroupRow(group: TabGroup, tabs: List<TabSessionState>, active: Boolean, enabled: Boolean, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(groupColor(group.color).copy(alpha = if (active) .34f else .18f)).clickable(enabled, onClick = onOpen)
        .heightIn(min = 58.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
) {
    GroupDot(group.color, 24.dp)
    Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(group.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (tabs.size == 1) "1 Tab" else "${tabs.size} Tabs", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Sym(R.drawable.ic_chevron_right, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Bild der Seite, ersatzweise ihr Symbol. */
@Composable
private fun Preview(c: Components, tab: TabSessionState, active: Boolean, size: Int, icon: Dp) {
    val picture by produceState<Bitmap?>(null, tab.id, active) { if (!tab.isHome) value = runCatching { c.thumbnails.loadThumbnail(ImageLoadRequest(tab.id, size, tab.content.private)).await() }.getOrNull() }
    val p = picture
    if (p != null) Image(p.asImageBitmap(), null, Modifier.fillMaxSize(), Alignment.TopCenter, ContentScale.Crop)
    else if (tab.isHome) Sym(R.drawable.ic_home, tint = MaterialTheme.colorScheme.outline, size = icon)
    else SiteIcon(tab.content.url, icon, tab.content.private)
}

@Composable
private fun Segment(text: String, active: Boolean, onClick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(19.dp)).background(if (active) MaterialTheme.colorScheme.background else Color.Transparent)
        .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
) { Text(text, fontSize = 14.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
private fun TabCard(c: Components, tab: TabSessionState, state: CardState, onOpen: () -> Unit, onHold: () -> Unit, onClose: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(if (state.strong) 2.dp else 1.dp, if (state.strong) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape).combinedClickable(onLongClick = onHold, onClick = onOpen),
    ) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            state.group?.let { GroupDot(it.color); Spacer(Modifier.width(6.dp)) }
            if (!tab.isHome) SiteIcon(tab.content.url, 17.dp, tab.content.private)
            Text(titleOf(tab.content.title, tab.content.url), Modifier.weight(1f).padding(start = 8.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            CloseOrMark(state, onClose)
        }
        Box(Modifier.fillMaxWidth().aspectRatio(.82f).background(MaterialTheme.colorScheme.surfaceContainerLow), Alignment.Center) { Preview(c, tab, state.active, 480, 36.dp) }
    }
}

@Composable
private fun TabRow(tab: TabSessionState, state: CardState, onOpen: () -> Unit, onHold: () -> Unit, onClose: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (state.strong) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
        .combinedClickable(onLongClick = onHold, onClick = onOpen).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    if (tab.isHome) Sym(R.drawable.ic_home) else SiteIcon(tab.content.url, 24.dp, tab.content.private)
    Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(titleOf(tab.content.title, tab.content.url), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val detail = listOfNotNull(state.group?.name, hostOf(tab.content.url).takeIf { !tab.isHome }).joinToString(" · ")
        if (detail.isNotEmpty()) Text(detail, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    CloseOrMark(state, onClose)
}
