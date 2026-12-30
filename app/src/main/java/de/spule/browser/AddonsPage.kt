package de.spule.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mozilla.components.concept.engine.webextension.InstallationMethod
import mozilla.components.concept.fetch.Request
import mozilla.components.feature.addons.Addon
import mozilla.components.feature.addons.ui.translateName
import mozilla.components.feature.addons.ui.translateSummary

const val ADDON_STORE = "https://addons.mozilla.org/de/android/"
private const val UBLOCK = "uBlock0@raymondhill.net"

@Composable
private fun AddonIcon(addon: Addon, size: Int = 36) {
    val client = LocalContext.current.components.client
    val icon by produceState<Bitmap?>(null, addon.id, addon.isInstalled()) {
        value = addon.provideIcon() ?: withContext(Dispatchers.IO) {
            runCatching { client.fetch(Request(addon.iconUrl)).use { r -> r.body.useStream { BitmapFactory.decodeStream(it) } } }.getOrNull()
        }
    }
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(8.dp)), Alignment.Center) {
        icon?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) } ?: Sym(R.drawable.ic_extension, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Erweiterungen aus dem Add-on-Verzeichnis von Mozilla. Hier und auf addons.mozilla.org installierbar. */
@Composable
fun AddonsPage(a: MainActivity) {
    val c = a.components
    val installed = c.store.observe { s -> s.extensions.values.filter { !it.isBuiltIn }.map { it.id to it.enabled } }
    var addons by remember { mutableStateOf<List<Addon>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(installed) {
        addons = runCatching { c.addons.getAddons() }.getOrDefault(emptyList()).sortedByDescending { it.id == UBLOCK }
    }
    Page("Erweiterungen", a.nav::back) {
        val list = addons
        if (list == null) { item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { CircularProgressIndicator() } }; return@Page }
        val mine = list.filter { it.isInstalled() }
        val more = list.filter { !it.isInstalled() }
        if (mine.isNotEmpty()) {
            item { Heading("Installiert") }
            items(mine, { it.id }) { addon ->
                Entry(addon.translateName(a), if (addon.isEnabled()) addon.translateSummary(a) else "Ausgeschaltet", leading = { AddonIcon(addon) }, trailing = { Sym(R.drawable.ic_chevron_right) }) { a.nav.open(Screen.AddonDetail(addon.id)) }
            }
        }
        item { Heading("Empfohlen von Mozilla") }
        if (more.isEmpty()) item { Empty("Die Empfehlungen konnten nicht geladen werden. Prüfe deine Verbindung.") }
        items(more, { it.id }) { addon ->
            Entry(addon.translateName(a), addon.translateSummary(a), leading = { AddonIcon(addon) }, trailing = {
                if (busy == addon.id) CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 3.dp)
                else FilledTonalButton({
                    busy = addon.id
                    c.addons.installAddon(addon.downloadUrl, InstallationMethod.MANAGER, { busy = null }, { busy = null })
                }, enabled = busy == null, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Hinzufügen") }
            })
        }
        item { Entry("Alle Erweiterungen durchsuchen", "addons.mozilla.org öffnen und dort direkt installieren", R.drawable.ic_open_in_new) { a.nav.home(); c.tabs.addTab(ADDON_STORE) } }
        item { Entry("Aus einer Datei installieren", "Eine von Mozilla signierte .xpi-Datei auswählen", R.drawable.ic_folder) { a.addonFiles.launch() } }
    }
}

@Composable
fun AddonDetailPage(a: MainActivity, id: String) {
    val c = a.components
    val state = c.store.observe { it.extensions[id]?.let { e -> e.enabled to e.allowedInPrivateBrowsing } }
    var addon by remember { mutableStateOf<Addon?>(null) }
    var remove by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(id, state, version) { addon = runCatching { c.addons.getAddonByID(id) }.getOrNull() }
    fun failed() { a.toast("Das hat nicht geklappt"); version++ }
    val it = addon
    Page(it?.translateName(a) ?: "Erweiterung", a.nav::back) {
        if (it == null) return@Page
        item {
            Row(Modifier.padding(20.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                AddonIcon(it, 52)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(it.translateName(a), fontSize = 18.sp)
                    Text(listOfNotNull(it.author?.name?.ifBlank { null }, "Version ${it.installedState?.version ?: it.version}").joinToString(", "), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
            }
        }
        if (it.isDisabledAsUnsupported() || it.isDisabledAsBlocklisted() || it.isDisabledAsNotCorrectlySigned() || it.isDisabledAsIncompatible()) item {
            Text(when {
                it.isDisabledAsBlocklisted() -> "Mozilla hat diese Erweiterung gesperrt."
                it.isDisabledAsNotCorrectlySigned() -> "Diese Erweiterung ist nicht richtig signiert und bleibt aus."
                else -> "Diese Erweiterung passt nicht zu dieser Version und bleibt aus."
            }, Modifier.padding(20.dp, 8.dp), color = MaterialTheme.colorScheme.error)
        }
        item { Toggle("Eingeschaltet", checked = it.isEnabled(), icon = R.drawable.ic_power_settings_new) { on ->
            if (on) c.addons.enableAddon(it, onSuccess = { version++ }, onError = { failed() }) else c.addons.disableAddon(it, onSuccess = { version++ }, onError = { failed() })
        } }
        item { Toggle("In privaten Tabs erlauben", "Die Erweiterung sieht dann auch, was du privat ansiehst.", it.isAllowedInPrivateBrowsing(), R.drawable.ic_visibility_off, it.isEnabled()) { on ->
            c.addons.setAddonAllowedInPrivateBrowsing(it, on, { version++ }, { failed() })
        } }
        it.installedState?.optionsPageUrl?.takeIf { u -> u.isNotEmpty() }?.let { url ->
            item { Entry("Einstellungen der Erweiterung", icon = R.drawable.ic_settings, enabled = it.isEnabled()) { a.nav.home(); c.tabs.addTab(url) } }
        }
        val permissions = it.translatePermissions(a)
        if (permissions.isNotEmpty()) {
            item { Heading("Berechtigungen") }
            items(permissions) { p -> Entry(p, icon = R.drawable.ic_check) }
        }
        item { Heading("Mehr") }
        if (it.detailUrl.isNotEmpty()) item { Entry("Seite im Add-on-Verzeichnis", icon = R.drawable.ic_open_in_new) { a.nav.home(); c.tabs.addTab(it.detailUrl) } }
        item { Entry("Erweiterung entfernen", icon = R.drawable.ic_delete) { remove = true } }
    }
    if (remove && it != null) Confirm("${it.translateName(a)} entfernen?", "Auch die Einstellungen der Erweiterung werden gelöscht.", "Entfernen", { remove = false }) {
        c.addons.uninstallAddon(it, { a.nav.back() }, { _, _ -> failed() })
    }
}
