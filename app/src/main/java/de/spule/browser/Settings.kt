package de.spule.browser

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.mutableIntStateOf
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy.CookiePolicy
import mozilla.components.concept.engine.EngineSession.TrackingProtectionPolicy.TrackingCategory
import mozilla.components.concept.engine.mediaquery.PreferredColorScheme
import mozilla.components.feature.sitepermissions.SitePermissionsRules
import mozilla.components.feature.sitepermissions.SitePermissionsRules.Action
import mozilla.components.feature.sitepermissions.SitePermissionsRules.AutoplayAction
import org.json.JSONArray
import org.json.JSONObject
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

data class SearchEngine(val name: String, val url: String, val suggest: String? = null, val custom: Boolean = false)

/** Alle Einstellungen der App. Änderungen aktualisieren die Oberfläche und die Engine sofort. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val tick = mutableIntStateOf(0)
    var onChange: () -> Unit = {}

    private inner class Pref<T>(val key: String, val default: T) : ReadWriteProperty<Any?, T> {
        @Suppress("UNCHECKED_CAST")
        override fun getValue(thisRef: Any?, property: KProperty<*>): T {
            tick.intValue // macht die Einstellung für Compose beobachtbar
            return when (default) {
                is Boolean -> prefs.getBoolean(key, default)
                is Int -> prefs.getInt(key, default)
                else -> prefs.getString(key, default as String)
            } as T
        }
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            prefs.edit().apply {
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    else -> putString(key, value as String)
                }
            }.apply()
            tick.intValue++
            onChange()
        }
    }

    // Suche
    var searchEngine by Pref("search_engine", "DuckDuckGo")
    var privateSearchEngine by Pref("search_engine_private", "")
    var searchSuggestions by Pref("search_suggestions", true)
    var searchSuggestionsPrivate by Pref("search_suggestions_private", false)
    var suggestHistory by Pref("suggest_history", true)
    var suggestBookmarks by Pref("suggest_bookmarks", true)
    var suggestTabs by Pref("suggest_tabs", true)
    var suggestClipboard by Pref("suggest_clipboard", true)
    private var customEngines by Pref("custom_engines", "[]")

    val engines: List<SearchEngine>
        get() = BUILT_IN + JSONArray(customEngines).let { a ->
            List(a.length()) { a.getJSONObject(it).let { o -> SearchEngine(o.getString("name"), o.getString("url"), custom = true) } }
        }
    fun engine(private: Boolean = false): SearchEngine {
        val name = privateSearchEngine.takeIf { private && it.isNotEmpty() } ?: searchEngine
        return engines.find { it.name == name } ?: BUILT_IN[0]
    }
    fun addEngine(name: String, url: String) = saveCustom(engines.filter { it.custom && it.name != name } + SearchEngine(name, url, custom = true))
    fun removeEngine(name: String) {
        saveCustom(engines.filter { it.custom && it.name != name })
        if (searchEngine == name) searchEngine = BUILT_IN[0].name
        if (privateSearchEngine == name) privateSearchEngine = ""
    }
    private fun saveCustom(list: List<SearchEngine>) {
        customEngines = JSONArray(list.map { JSONObject().put("name", it.name).put("url", it.url) }).toString()
    }

    // Tabs
    var tabsAsList by Pref("tabs_as_list", false)
    var sleepAfterMinutes by Pref("sleep_after", 15)
    var closeTabsAfterDays by Pref("close_after", 0)

    // Startseite
    var homeStats by Pref("home_stats", true)
    var homeFavorites by Pref("home_favorites", true)
    var homeBackground by Pref("home_background", true)
    var startWith by Pref("start_with", "last") // last, home

    // Anpassen
    var theme by Pref("theme", "system") // system, light, dark, black
    var toolbarBottom by Pref("toolbar_bottom", false)
    var pullToRefresh by Pref("pull_to_refresh", true)
    var fullAddress by Pref("full_address", false)

    // Player
    var playerButton by Pref("player_button", true)
    var playerRotate by Pref("player_rotate", true)
    var playerPopup by Pref("player_popup", true)
    var backgroundPlayback by Pref("background_playback", false)

    // Datenschutz
    var tracking by Pref("tracking", "strict") // off, standard, strict, custom
    var customCookies by Pref("tp_cookies", "isolate")
    var customContent by Pref("tp_content", true)
    var customMiners by Pref("tp_miners", true)
    var customFingerprinters by Pref("tp_fingerprinters", true)
    var customSocial by Pref("tp_social", true)
    var fingerprinting by Pref("fingerprinting", true)
    var stripParameters by Pref("strip_parameters", true)
    var globalPrivacyControl by Pref("gpc", true)
    var httpsOnly by Pref("https_only", "all") // off, private, all
    var doh by Pref("doh", "default") // default, increased, max, off
    var dohUrl by Pref("doh_url", "https://mozilla.cloudflare-dns.com/dns-query")
    var safeBrowsing by Pref("safe_browsing", true)
    var javascript by Pref("javascript", true)
    var privateScreenshots by Pref("private_screenshots", false)
    var privateLock by Pref("private_lock", false)
    var externalLinksPrivate by Pref("external_private", false)
    var clearOnExit by Pref("clear_on_exit", false)
    var saveHistory by Pref("save_history", true)

    // Berechtigungen: ask, block, allow
    var permCamera by Pref("perm_camera", "ask")
    var permMicrophone by Pref("perm_microphone", "ask")
    var permLocation by Pref("perm_location", "ask")
    var permNotification by Pref("perm_notification", "ask")
    var permStorage by Pref("perm_storage", "ask")
    var permCrossStorage by Pref("perm_cross_storage", "ask")
    var permLocalNetwork by Pref("perm_local_network", "ask")
    var permDrm by Pref("perm_drm", "allow")
    var autoplay by Pref("autoplay", "audio") // allow, audio (nur Ton blockieren), block

    // Passwörter
    var savePasswords by Pref("save_passwords", true)
    var autofillPasswords by Pref("autofill_passwords", true)

    // Barrierefreiheit
    var fontAuto by Pref("font_auto", true)
    var fontPercent by Pref("font_percent", 100)
    var forceZoom by Pref("force_zoom", false)

    // Übersetzen
    var translateOffer by Pref("translate_offer", true)
    var translateTo by Pref("translate_to", "de")

    // Erweitert
    var openInApps by Pref("open_in_apps", "ask") // ask, always, never
    var desktopDefault by Pref("desktop_default", false)
    var remoteDebugging by Pref("remote_debugging", false)
    var userCerts by Pref("user_certs", false)

    var legacyImported by Pref("legacy_imported", false)
    private var hiddenSites by Pref("hidden_sites", "[]")
    val hidden: Set<String> get() = JSONArray(hiddenSites).let { a -> List(a.length()) { a.getString(it) }.toSet() }
    fun hideSite(url: String) { hiddenSites = JSONArray((hidden + url).toList()).toString() }

    fun trackingPolicy(): TrackingProtectionPolicy = when (tracking) {
        "off" -> TrackingProtectionPolicy.none()
        "standard" -> TrackingProtectionPolicy.recommended()
        "strict" -> TrackingProtectionPolicy.strict()
        else -> TrackingProtectionPolicy.select(
            trackingCategories = buildList {
                add(TrackingCategory.AD); add(TrackingCategory.ANALYTICS); add(TrackingCategory.MOZILLA_SOCIAL)
                if (customContent) add(TrackingCategory.SCRIPTS_AND_SUB_RESOURCES)
                if (customMiners) add(TrackingCategory.CRYPTOMINING)
                if (customFingerprinters) add(TrackingCategory.FINGERPRINTING)
                if (customSocial) add(TrackingCategory.SOCIAL)
            }.toTypedArray(),
            cookiePolicy = when (customCookies) {
                "none" -> CookiePolicy.ACCEPT_ALL
                "trackers" -> CookiePolicy.ACCEPT_NON_TRACKERS
                "third" -> CookiePolicy.ACCEPT_ONLY_FIRST_PARTY
                "all" -> CookiePolicy.ACCEPT_NONE
                else -> CookiePolicy.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
            },
        )
    }

    fun colorScheme(): PreferredColorScheme = when (theme) {
        "light" -> PreferredColorScheme.Light
        "dark", "black" -> PreferredColorScheme.Dark
        else -> PreferredColorScheme.System
    }

    fun httpsMode() = when (httpsOnly) {
        "all" -> Engine.HttpsOnlyMode.ENABLED
        "private" -> Engine.HttpsOnlyMode.ENABLED_PRIVATE_ONLY
        else -> Engine.HttpsOnlyMode.DISABLED
    }

    fun dohMode() = when (doh) {
        "increased" -> Engine.DohSettingsMode.INCREASED
        "max" -> Engine.DohSettingsMode.MAX
        "off" -> Engine.DohSettingsMode.OFF
        else -> Engine.DohSettingsMode.DEFAULT
    }

    fun permissionRules(): SitePermissionsRules {
        fun rule(value: String) = when (value) { "allow" -> Action.ALLOWED; "block" -> Action.BLOCKED; else -> Action.ASK_TO_ALLOW }
        return SitePermissionsRules(
            camera = rule(permCamera), location = rule(permLocation), notification = rule(permNotification), microphone = rule(permMicrophone),
            autoplayAudible = if (autoplay == "allow") AutoplayAction.ALLOWED else AutoplayAction.BLOCKED,
            autoplayInaudible = if (autoplay == "block") AutoplayAction.BLOCKED else AutoplayAction.ALLOWED,
            persistentStorage = rule(permStorage), mediaKeySystemAccess = rule(permDrm), crossOriginStorageAccess = rule(permCrossStorage),
            localDeviceAccess = rule(permLocalNetwork), localNetworkAccess = rule(permLocalNetwork),
        )
    }

    fun applyTheme() = AppCompatDelegate.setDefaultNightMode(
        when (theme) {
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            "dark", "black" -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
    )

    companion object {
        val BUILT_IN = listOf(
            SearchEngine("DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/ac/?type=list&q=%s"),
            SearchEngine("Google", "https://www.google.com/search?q=%s", "https://www.google.com/complete/search?client=firefox&q=%s"),
            SearchEngine("Brave Search", "https://search.brave.com/search?q=%s", "https://search.brave.com/api/suggest?q=%s"),
            SearchEngine("Startpage", "https://www.startpage.com/sp/search?query=%s"),
            SearchEngine("Ecosia", "https://www.ecosia.org/search?q=%s", "https://ac.ecosia.org/autocomplete?type=list&q=%s"),
            SearchEngine("Qwant", "https://www.qwant.com/?q=%s"),
            SearchEngine("Bing", "https://www.bing.com/search?q=%s", "https://www.bing.com/osjson.aspx?query=%s"),
            SearchEngine("Wikipedia", "https://de.wikipedia.org/w/index.php?search=%s", "https://de.wikipedia.org/w/api.php?action=opensearch&search=%s"),
        )
    }
}
