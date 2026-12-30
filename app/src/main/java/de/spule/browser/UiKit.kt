package de.spule.browser

import android.graphics.Bitmap
import android.util.Patterns
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import mozilla.components.browser.icons.IconRequest
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.store.BrowserStore
import java.net.URLEncoder

private val Coral = Color(0xFFFF7A5C)
private val Dark = darkColorScheme(
    primary = Coral, onPrimary = Color(0xFF2A0D06), background = Color(0xFF12141C), surface = Color(0xFF12141C),
    surfaceContainerLow = Color(0xFF181B25), surfaceContainer = Color(0xFF1D202C), surfaceContainerHigh = Color(0xFF262A38), surfaceContainerHighest = Color(0xFF313647),
    onSurface = Color(0xFFECEDF2), onBackground = Color(0xFFECEDF2), onSurfaceVariant = Color(0xFF9A9FB0), outline = Color(0xFF4A5064), outlineVariant = Color(0xFF2B3040),
    secondaryContainer = Color(0xFF4A2A25), onSecondaryContainer = Color(0xFFFFD9CF), primaryContainer = Color(0xFF4A2A25), onPrimaryContainer = Color(0xFFFFD9CF),
)
private val Black = Dark.copy(background = Color.Black, surface = Color.Black, surfaceContainerLow = Color(0xFF0B0C11), surfaceContainer = Color(0xFF12141B))
private val Light = lightColorScheme(
    primary = Color(0xFFC93F22), onPrimary = Color.White, background = Color.White, surface = Color.White,
    surfaceContainerLow = Color(0xFFF7F8FA), surfaceContainer = Color(0xFFF1F2F6), surfaceContainerHigh = Color(0xFFE9EBF1), surfaceContainerHighest = Color(0xFFDFE2EA),
    onSurface = Color(0xFF1B1E29), onBackground = Color(0xFF1B1E29), onSurfaceVariant = Color(0xFF5F6576), outline = Color(0xFFA9AEBD), outlineVariant = Color(0xFFE1E4EB),
    secondaryContainer = Color(0xFFFFDFD7), onSecondaryContainer = Color(0xFF441307), primaryContainer = Color(0xFFFFDFD7), onPrimaryContainer = Color(0xFF441307),
)
/** Privates Surfen ist immer dunkel und violett, damit man es sofort erkennt. */
private val Private = Dark.copy(
    primary = Color(0xFFB79BFF), onPrimary = Color(0xFF1D0F3D), background = Color(0xFF1C1530), surface = Color(0xFF1C1530),
    surfaceContainerLow = Color(0xFF221A39), surfaceContainer = Color(0xFF291F45), surfaceContainerHigh = Color(0xFF342856), surfaceContainerHighest = Color(0xFF423369),
    onSurfaceVariant = Color(0xFFB2A6CC), outlineVariant = Color(0xFF3A2D5E), secondaryContainer = Color(0xFF4B3A7A), onSecondaryContainer = Color(0xFFE9DFFF),
)

@Composable fun isDark(settings: Settings) = when (settings.theme) { "light" -> false; "dark", "black" -> true; else -> isSystemInDarkTheme() }

@Composable
fun BrowserTheme(settings: Settings, private: Boolean, content: @Composable () -> Unit) {
    val scheme = when { private -> Private; !isDark(settings) -> Light; settings.theme == "black" -> Black; else -> Dark }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalTextStyle provides LocalTextStyle.current.copy(letterSpacing = 0.sp), content = content)
    }
}

@Composable
fun <T> BrowserStore.observe(vararg keys: Any?, select: (BrowserState) -> T): T {
    val flow = remember(this, *keys) { stateFlow.map(select).distinctUntilChanged() }
    return flow.collectAsStateWithLifecycle(select(state)).value
}

// ---- Adressen ----
fun hostOf(url: String): String = url.toUri().host?.removePrefix("www.") ?: url

fun toUrl(text: String, engine: SearchEngine): String = when {
    text.contains("://") || text.startsWith("about:") || text.startsWith("data:") -> text
    !text.contains(' ') && (Patterns.WEB_URL.matcher(text).matches() || Regex("^localhost(:\\d+)?(/.*)?$").matches(text)) -> "https://$text"
    else -> engine.url.replace("%s", URLEncoder.encode(text, "UTF-8"))
}

fun titleOf(title: String, url: String) = when { url == HOME -> "Neuer Tab"; title.isNotBlank() -> title; else -> hostOf(url) }

// ---- Bauteile ----
@Composable
fun Sym(@DrawableRes id: Int, description: String? = null, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current, size: Dp = 24.dp) =
    Icon(painterResource(id), description, modifier.size(size), tint)

@Composable
fun IconBtn(@DrawableRes id: Int, description: String, enabled: Boolean = true, tint: Color = LocalContentColor.current, onClick: () -> Unit) =
    IconButton(onClick, enabled = enabled) { Sym(id, description, Modifier.alpha(if (enabled) 1f else .35f), tint) }

/** Symbol einer Website aus dem Zwischenspeicher oder von der Seite. */
@Composable
fun SiteIcon(url: String, size: Dp = 24.dp, private: Boolean = false) {
    val icons = LocalContext.current.components.icons
    val bitmap by produceState<Bitmap?>(null, url) { value = runCatching { icons.loadIcon(IconRequest(url, isPrivate = private, waitOnNetworkLoad = false)).await().bitmap }.getOrNull() }
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 5))) {
        bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
            ?: Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest))
    }
}

/** Ganze Seite mit Titelzeile, zum Beispiel Einstellungen oder Verlauf. */
@Composable
fun Page(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, content: LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clickable(false) {}.safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(R.drawable.ic_arrow_back, "Zurück", onClick = onBack)
            Text(title, Modifier.weight(1f).padding(start = 8.dp), fontSize = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp), content = content)
    }
}

@Composable
fun Heading(text: String) = Text(
    text, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 6.dp),
    color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
)

@Composable
fun Entry(
    title: String, summary: String? = null, @DrawableRes icon: Int? = null, enabled: Boolean = true, leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null,
) = Row(
    Modifier.fillMaxWidth().then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier)
        .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 10.dp).alpha(if (enabled) 1f else .45f),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (leading != null) { leading(); Spacer(Modifier.width(18.dp)) }
    else if (icon != null) { Sym(icon, tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(18.dp)) }
    Column(Modifier.weight(1f)) {
        Text(title, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!summary.isNullOrBlank()) Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 5, overflow = TextOverflow.Ellipsis)
    }
    if (trailing != null) { Spacer(Modifier.width(12.dp)); trailing() }
}

@Composable
fun Toggle(title: String, summary: String? = null, checked: Boolean, icon: Int? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    Entry(title, summary, icon, enabled, trailing = { Switch(checked, if (enabled) onChange else null, enabled = enabled) }) { onChange(!checked) }

/** Zeile, die eine Auswahl in einem Dialog öffnet. */
@Composable
fun Choice(title: String, options: List<Pair<String, String>>, value: String, icon: Int? = null, enabled: Boolean = true, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Entry(title, options.find { it.first == value }?.second ?: value, icon, enabled) { open = true }
    if (open) AlertDialog(
        onDismissRequest = { open = false }, title = { Text(title) },
        text = {
            LazyColumn {
                items(options.size) { i ->
                    val (key, label) = options[i]
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onChange(key); open = false }.heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(key == value, { onChange(key); open = false })
                        Text(label, fontSize = 16.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text("Abbrechen") } },
    )
}

@Composable
fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(action) } },
    dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
)

@Composable
fun Empty(text: String) = Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}
