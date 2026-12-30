package de.spule.browser

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.concept.storage.BookmarkInfo
import mozilla.components.concept.storage.BookmarkNode
import mozilla.components.concept.storage.BookmarkNodeType
import mozilla.components.concept.storage.VisitInfo
import mozilla.components.concept.storage.VisitType
import java.text.DateFormat
import java.util.Date

private fun MainActivity.visit(url: String, newTab: Boolean = false, private: Boolean = false) {
    val current = components.store.state.selectedTabId
    nav.home()
    if (newTab || current == null) components.tabs.addTab(url, private = private) else components.sessions.loadUrl(url)
}

@Composable
private fun LinkMenu(a: MainActivity, url: String, title: String, extra: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconBtn(R.drawable.ic_more_vert, "Mehr") { open = true }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("In neuem Tab öffnen") }, { open = false; a.visit(url, true) })
            DropdownMenuItem({ Text("In privatem Tab öffnen") }, { open = false; a.visit(url, true, true) })
            DropdownMenuItem({ Text("Teilen") }, { open = false; a.share(url, title) })
            extra { open = false }
        }
    }
}

// ---- Lesezeichen ----
@Composable
fun BookmarksPage(a: MainActivity) {
    val c = a.components
    val scope = rememberCoroutineScope()
    val path = remember { mutableStateListOf(BOOKMARKS_ROOT to "Lesezeichen") }
    var nodes by remember { mutableStateOf<List<BookmarkNode>?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<BookmarkNode?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    val (folder, name) = path.last()
    LaunchedEffect(folder, version) { nodes = c.bookmarks.getTree(folder).getOrNull()?.children.orEmpty().sortedBy { it.type != BookmarkNodeType.FOLDER } }
    fun back() { if (path.size > 1) path.removeAt(path.lastIndex) else a.nav.back() }
    androidx.activity.compose.BackHandler(path.size > 1) { back() }

    Page(name, ::back, { IconBtn(R.drawable.ic_folder, "Neuer Ordner") { newFolder = true } }) {
        val list = nodes ?: return@Page
        if (list.isEmpty()) item { Empty("Hier ist noch nichts. Öffne eine Seite und tippe im Menü auf „Merken“.") }
        items(list, { it.guid }) { node ->
            when (node.type) {
                BookmarkNodeType.FOLDER -> Entry(node.title.orEmpty(), icon = R.drawable.ic_folder, trailing = {
                    Row {
                        IconBtn(R.drawable.ic_edit, "Bearbeiten") { editing = node }
                        IconBtn(R.drawable.ic_delete, "Ordner löschen") { scope.launch { c.bookmarks.deleteNode(node.guid); version++ } }
                    }
                }) { path += node.guid to node.title.orEmpty() }
                BookmarkNodeType.ITEM -> Entry(node.title?.ifBlank { null } ?: node.url.orEmpty(), node.url?.let(::hostOf), leading = { SiteIcon(node.url.orEmpty()) }, trailing = {
                    LinkMenu(a, node.url.orEmpty(), node.title.orEmpty()) { close ->
                        DropdownMenuItem({ Text("Bearbeiten") }, { close(); editing = node })
                        DropdownMenuItem({ Text("Löschen") }, { close(); scope.launch { c.bookmarks.deleteNode(node.guid); version++ } })
                    }
                }) { node.url?.let { a.visit(it) } }
                else -> {}
            }
        }
    }
    editing?.let { node ->
        var title by remember(node) { mutableStateOf(node.title.orEmpty()) }
        var url by remember(node) { mutableStateOf(node.url.orEmpty()) }
        AlertDialog({ editing = null }, title = { Text("Bearbeiten") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Name") }, singleLine = true)
                if (node.url != null) OutlinedTextField(url, { url = it }, label = { Text("Adresse") }, singleLine = true)
            }
        }, confirmButton = {
            TextButton({ scope.launch { c.bookmarks.updateNode(node.guid, BookmarkInfo(node.parentGuid, node.position, title, node.url?.let { url })); version++; editing = null } }) { Text("Speichern") }
        }, dismissButton = { TextButton({ editing = null }) { Text("Abbrechen") } })
    }
    if (newFolder) {
        var title by remember { mutableStateOf("") }
        AlertDialog({ newFolder = false }, title = { Text("Neuer Ordner") }, text = { OutlinedTextField(title, { title = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton({ scope.launch { c.bookmarks.addFolder(folder, title); version++; newFolder = false } }, enabled = title.isNotBlank()) { Text("Anlegen") } },
            dismissButton = { TextButton({ newFolder = false }) { Text("Abbrechen") } })
    }
}

// ---- Verlauf ----
@Composable
fun HistoryPage(a: MainActivity) {
    val c = a.components
    val scope = rememberCoroutineScope()
    var visits by remember { mutableStateOf<List<VisitInfo>>(emptyList()) }
    var limit by remember { mutableIntStateOf(200) }
    var version by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    val hidden = remember { listOf(VisitType.DOWNLOAD, VisitType.REDIRECT_TEMPORARY, VisitType.REDIRECT_PERMANENT, VisitType.RELOAD, VisitType.EMBED, VisitType.FRAMED_LINK) }
    LaunchedEffect(limit, version) { visits = c.history.getVisitsPaginated(0, limit.toLong(), hidden); loaded = true }
    Page("Verlauf", a.nav::back, { IconBtn(R.drawable.ic_delete, "Verlauf löschen", visits.isNotEmpty()) { clear = true } }) {
        if (loaded && visits.isEmpty()) item { Empty("Hier erscheinen Seiten, die du besucht hast. Private Tabs hinterlassen keinen Verlauf.") }
        visits.groupBy { DateFormat.getDateInstance(DateFormat.FULL).format(Date(it.visitTime)) }.forEach { (day, list) ->
            item(day) { Heading(if (DateUtils.isToday(list[0].visitTime)) "Heute" else if (DateUtils.isToday(list[0].visitTime + DateUtils.DAY_IN_MILLIS)) "Gestern" else day) }
            items(list) { v ->
                Entry(v.title?.ifBlank { null } ?: hostOf(v.url), "${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(v.visitTime))}  ${hostOf(v.url)}", leading = { SiteIcon(v.url) }, trailing = {
                    LinkMenu(a, v.url, v.title.orEmpty()) { close -> DropdownMenuItem({ Text("Aus dem Verlauf löschen") }, { close(); scope.launch { c.history.deleteVisit(v.url, v.visitTime); version++ } }) }
                }) { a.visit(v.url) }
            }
        }
        if (visits.size >= limit) item { TextButton({ limit += 200 }, Modifier.fillMaxWidth()) { Text("Ältere anzeigen") } }
    }
    if (clear) {
        fun wipe(since: Long?) { clear = false; scope.launch { if (since == null) c.history.deleteEverything() else c.history.deleteVisitsSince(since); version++ } }
        AlertDialog({ clear = false }, title = { Text("Verlauf löschen") }, text = {
            Column {
                TextButton({ wipe(System.currentTimeMillis() - DateUtils.HOUR_IN_MILLIS) }) { Text("Letzte Stunde") }
                TextButton({ wipe(System.currentTimeMillis() - DateUtils.DAY_IN_MILLIS) }) { Text("Letzte 24 Stunden") }
                TextButton({ wipe(null) }) { Text("Gesamter Verlauf") }
            }
        }, confirmButton = { TextButton({ clear = false }) { Text("Abbrechen") } })
    }
}

// ---- Downloads ----
@Composable
fun DownloadsPage(a: MainActivity) {
    val c = a.components
    val downloads = c.store.observe { s -> s.downloads.values.filter { !it.private }.sortedByDescending { it.createdTime } }
    var remove by remember { mutableStateOf<DownloadState?>(null) }
    Page("Downloads", a.nav::back) {
        if (downloads.isEmpty()) item { Empty("Noch keine Downloads.") }
        items(downloads, { it.id }) { d ->
            val size = d.contentLength?.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(a, it) }
            val state = when (d.status) {
                DownloadState.Status.COMPLETED -> size ?: "Fertig"
                DownloadState.Status.FAILED -> "Fehlgeschlagen"
                DownloadState.Status.PAUSED -> "Angehalten"
                DownloadState.Status.CANCELLED -> "Abgebrochen"
                else -> d.progress?.let { "${(it * 100).toInt()} % von $size" } ?: "Lädt"
            }
            Entry(d.fileName ?: hostOf(d.url), "$state, ${hostOf(d.url)}", R.drawable.ic_download, trailing = { IconBtn(R.drawable.ic_delete, "Entfernen") { remove = d } }) {
                if (d.status == DownloadState.Status.COMPLETED && !c.downloadFiles.openFile(d.fileName, d.directoryPath, d.contentType)) a.toast("Keine App kann diese Datei öffnen")
            }
        }
    }
    remove?.let { d ->
        AlertDialog({ remove = null }, title = { Text("Download entfernen?") }, text = { Text(d.fileName ?: d.url) },
            confirmButton = { TextButton({ c.downloads.removeDownload(d.id, true); remove = null }) { Text("Datei löschen") } },
            dismissButton = { TextButton({ c.downloads.removeDownload(d.id, false); remove = null }) { Text("Nur aus der Liste") } })
    }
}
