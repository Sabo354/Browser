package de.spule.browser

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val GROUP_COLORS = listOf(
    "Blau" to Color(0xFF5B8DEF), "Grün" to Color(0xFF3FA66B), "Gelb" to Color(0xFFE0A526), "Rot" to Color(0xFFE5534B),
    "Violett" to Color(0xFF9A6BE0), "Türkis" to Color(0xFF2FA8B5), "Rosa" to Color(0xFFE06AA6), "Grau" to Color(0xFF8A90A2),
)
fun groupColor(i: Int) = GROUP_COLORS[i.mod(GROUP_COLORS.size)].second

@Composable
fun GroupDot(color: Int, size: Dp = 14.dp) = Box(Modifier.size(size), Alignment.Center) { Box(Modifier.size(minOf(size, 16.dp)).clip(CircleShape).background(groupColor(color))) }

/** Name und Farbe für eine neue oder vorhandene Gruppe. */
@Composable
fun GroupDialog(title: String, action: String, name: String, color: Int, fallback: String, onDismiss: () -> Unit, onSave: (String, Int) -> Unit) {
    var text by remember { mutableStateOf(name) }
    var picked by remember { mutableIntStateOf(color) }
    val focus = remember { FocusRequester() }
    fun save() { onDismiss(); onSave(text.trim().ifEmpty { fallback }, picked) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    text, { text = it.take(60) }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, label = { Text("Name") }, placeholder = { Text(fallback) },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { save() },
                )
                Spacer(Modifier.height(16.dp))
                GROUP_COLORS.withIndex().chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        row.forEach { (i, c) ->
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).clickable { picked = i }.semantics { contentDescription = c.first; selected = picked == i }, Alignment.Center,
                            ) { Box(Modifier.size(34.dp).clip(CircleShape).background(c.second), Alignment.Center) { if (picked == i) Sym(R.drawable.ic_check, tint = Color.White, size = 20.dp) } }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(::save) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

/** Fragt, in welche Gruppe die Tabs sollen. */
@Composable
fun GroupPicker(a: MainActivity, ids: Set<String>) {
    val c = a.components
    val open = c.store.observe { it.tabs }
    val tabs = open.filter { it.id in ids }
    fun close() { a.nav.grouping = null }
    if (tabs.isEmpty()) { LaunchedEffect(ids) { close() }; return }
    val private = tabs.first().content.private
    val sizes = open.filter { it.content.private == private }.mapNotNull { c.groups.of(it.id)?.id }.groupingBy { it }.eachCount()
    val inside = tabs.map { c.groups.of(it.id)?.id }.toSet()
    // Die eigene Gruppe steht nicht zur Wahl, wenn alle Tabs schon darin sind
    val choices = c.groups.all.filter { it.private == private && it.id in sizes && inside != setOf(it.id) }
    val grouped = inside.any { it != null }
    var new by remember { mutableStateOf(choices.isEmpty() && !grouped) }
    fun ready() { a.nav.marked = null; a.nav.trayQuery = "" }
    fun done(group: String?) { c.groups.assign(ids, group); ready(); close() }

    BrowserTheme(c.settings, private) {
        if (new) GroupDialog("Neue Gruppe", "Erstellen", "", c.groups.nextColor(private), "Gruppe ${sizes.size + 1}", ::close) { name, color ->
            c.groups.create(name, color, private, ids)
            ready()
        } else AlertDialog(
            onDismissRequest = ::close, title = { Text(if (tabs.size == 1) "Tab verschieben" else "${tabs.size} Tabs verschieben") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Line("Neue Gruppe", { Sym(R.drawable.ic_add) }) { new = true }
                    choices.forEach { g -> Line(g.name, { GroupDot(g.color, 24.dp) }, "${sizes[g.id]}") { done(g.id) } }
                    if (grouped) Line("Aus der Gruppe nehmen", { Sym(R.drawable.ic_close) }) { done(null) }
                }
            },
            confirmButton = { TextButton(::close) { Text("Abbrechen") } },
        )
    }
}

@Composable
private fun Line(text: String, icon: @Composable () -> Unit, end: String? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
) {
    icon()
    Text(text, Modifier.weight(1f).padding(horizontal = 14.dp), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    if (end != null) Text(end)
}
