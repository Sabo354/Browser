package de.spule.browser

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.browser.engine.gecko.GeckoEngine
import mozilla.components.browser.engine.gecko.autofill.GeckoAutocompleteStorageDelegate
import mozilla.components.browser.engine.gecko.fetch.GeckoViewFetchClient
import mozilla.components.browser.icons.BrowserIcons
import mozilla.components.browser.session.storage.SessionStorage
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.action.SystemAction
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.UndoAction
import mozilla.components.browser.state.engine.EngineMiddleware
import mozilla.components.browser.state.engine.middleware.SessionPrioritizationMiddleware
import mozilla.components.browser.state.engine.middleware.TranslationsMiddleware
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.browser.storage.sync.PlacesBookmarksStorage
import mozilla.components.browser.storage.sync.PlacesHistoryStorage
import mozilla.components.browser.thumbnails.ThumbnailsMiddleware
import mozilla.components.browser.thumbnails.storage.ThumbnailStorage
import mozilla.components.concept.engine.DefaultSettings
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.history.HistoryTrackingDelegate
import mozilla.components.concept.engine.mediasession.MediaSession

import mozilla.components.feature.addons.AddonManager
import mozilla.components.feature.addons.amo.AMOAddonsProvider
import mozilla.components.feature.addons.update.DefaultAddonUpdater
import mozilla.components.feature.addons.update.GlobalAddonDependencyProvider
import mozilla.components.feature.app.links.AppLinksUseCases
import mozilla.components.feature.contextmenu.ContextMenuUseCases
import mozilla.components.feature.downloads.DownloadMiddleware
import mozilla.components.feature.downloads.DownloadsUseCases
import mozilla.components.feature.media.MediaSessionFeature
import mozilla.components.feature.media.middleware.LastMediaAccessMiddleware
import mozilla.components.feature.media.middleware.RecordingDevicesMiddleware
import mozilla.components.feature.prompts.file.FileUploadsDirCleaner
import mozilla.components.feature.prompts.file.FileUploadsDirCleanerMiddleware
import mozilla.components.feature.readerview.ReaderViewMiddleware
import mozilla.components.feature.session.HistoryDelegate
import mozilla.components.feature.session.SessionUseCases
import mozilla.components.feature.session.TrackingProtectionUseCases
import mozilla.components.feature.session.middleware.LastAccessMiddleware
import mozilla.components.feature.session.middleware.undo.UndoMiddleware
import mozilla.components.feature.sitepermissions.OnDiskSitePermissionsStorage
import mozilla.components.feature.tabs.TabsUseCases
import mozilla.components.feature.webcompat.WebCompatFeature
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store
import mozilla.components.lib.dataprotect.SecureAbove22Preferences
import mozilla.components.service.sync.autofill.AutofillCreditCardsAddressesStorage
import mozilla.components.service.sync.autofill.GeckoCreditCardsAddressesStorageDelegate
import mozilla.components.service.sync.logins.GeckoLoginStorageDelegate
import mozilla.components.service.sync.logins.SyncableLoginsStorage
import mozilla.components.support.base.android.NotificationsDelegate
import mozilla.components.support.ktx.android.content.isMainProcess
import mozilla.components.support.utils.DefaultDownloadFileUtils
import mozilla.components.support.webextensions.WebExtensionSupport
import org.json.JSONArray
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import java.util.concurrent.TimeUnit

const val HOME = "about:blank"
const val BOOKMARKS_ROOT = "mobile______" // Ordner „Mobil“ von Firefox

class BrowserApp : Application() {
    val components by lazy { Components(this) }

    override fun onCreate() {
        super.onCreate()
        // Gecko startet weitere Prozesse mit derselben Klasse, dort gibt es nichts zu tun
        if (!isMainProcess()) return
        mozilla.appservices.init_rust_components.initialize() // ohne das stürzt der Passwortspeicher ab
        components.settings.applyTheme()
        components.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!isMainProcess()) return
        components.store.dispatch(SystemAction.LowMemoryAction(level))
        components.icons.onTrimMemory(level)
    }
}

val Context.components get() = (applicationContext as BrowserApp).components

/** Verbindet die Firefox-Bausteine von Mozilla zu einem Browser. */
class Components(private val context: Application) {
    val scope: CoroutineScope = MainScope()
    val settings = Settings(context)

    private val runtime: GeckoRuntime by lazy {
        GeckoRuntime.create(
            context,
            GeckoRuntimeSettings.Builder()
                .aboutConfigEnabled(true)
                .extensionsProcessEnabled(true)
                .extensionsWebAPIEnabled(true) // Installieren direkt auf addons.mozilla.org
                .build(),
        ).also {
            it.autocompleteStorageDelegate = GeckoAutocompleteStorageDelegate(
                GeckoCreditCardsAddressesStorageDelegate(lazy { AutofillCreditCardsAddressesStorage(context, securePrefs) }),
                GeckoLoginStorageDelegate(lazy { logins }, isLoginAutofillEnabled = { settings.autofillPasswords }),
                scope,
            )
        }
    }

    // Daten
    val history by lazy { PlacesHistoryStorage(context) }
    val bookmarks by lazy { PlacesBookmarksStorage(context) }
    private val securePrefs = lazy { SecureAbove22Preferences(context, "secure") }
    val logins by lazy { SyncableLoginsStorage(context, securePrefs) }
    val permissions by lazy { OnDiskSitePermissionsStorage(context, scope, engine) }
    val thumbnails by lazy { ThumbnailStorage(context) }

    val engine by lazy {
        GeckoEngine(
            context,
            DefaultSettings(
                requestInterceptor = Interceptor(context, settings),
                historyTrackingDelegate = ConditionalHistory(settings, HistoryDelegate(lazy { history })),
                trackingProtectionPolicy = settings.trackingPolicy(),
                useContentBlockingDatabase = true, // zählt blockierte Tracker für die Startseite
                supportMultipleWindows = true,
                suspendMediaWhenInactive = false,
                getDesktopMode = { store.state.desktopMode },
            ),
            runtime,
        )
    }
    val client by lazy { GeckoViewFetchClient(context, runtime) }
    val icons by lazy { BrowserIcons(context, client) }
    val downloadFiles by lazy { DefaultDownloadFileUtils(context) }
    val notifications by lazy { NotificationsDelegate(NotificationManagerCompat.from(context)) }
    val uploads by lazy { FileUploadsDirCleaner(scope) { context.cacheDir } }
    val player = PlayerBridge()
    val groups by lazy {
        val prefs = context.getSharedPreferences("tab_groups", Context.MODE_PRIVATE)
        TabGroups(prefs.getString("groups", null)) { prefs.edit().putString("groups", it).apply() }
    }

    val store: BrowserStore by lazy {
        BrowserStore(
            BrowserState(desktopMode = settings.desktopDefault),
            listOf(
                DownloadMiddleware(context, DownloadService::class.java, { false }, downloadFiles),
                ReaderViewMiddleware(),
                ThumbnailsMiddleware(thumbnails),
                UndoMiddleware(TimeUnit.MINUTES.toMillis(10)), // sonst ist eine ganze Gruppe nach 5 Sekunden weg
                NoPrivateUndo,
                LastAccessMiddleware(),
                LastMediaAccessMiddleware(),
                SessionPrioritizationMiddleware(),
                RecordingDevicesMiddleware(context, notifications, scope),
                FileUploadsDirCleanerMiddleware(uploads),
                TranslationsMiddleware(engine, scope, isTranslationsEnabled = { true }),
                player.middleware,
                groups.middleware,
            ) + EngineMiddleware.create(engine),
        ).also { icons.install(engine, it) }
    }

    val tabs by lazy { TabsUseCases(store) }
    val sessions by lazy { SessionUseCases(store) }
    val tracking by lazy { TrackingProtectionUseCases(store, engine) }
    val downloads by lazy { DownloadsUseCases(store, downloadFiles) }
    val contextMenu by lazy { ContextMenuUseCases(store) }
    val appLinks by lazy { AppLinksUseCases(context, { settings.openInApps != "never" }) }
    val sessionStorage by lazy { SessionStorage(context, engine, applicationScope = scope) }

    // Erweiterungen
    private val addonUpdater by lazy { DefaultAddonUpdater(context, store = store) }
    val addons by lazy { AddonManager(store, engine, AMOAddonsProvider(context, client, maxCacheAgeInMinutes = 24 * 60), addonUpdater) }

    /** Neuer Tab mit Startseite, auf Wunsch in einer Gruppe. */
    fun newTab(private: Boolean, group: TabGroup? = null) {
        val id = tabs.addTab(HOME, private = private)
        if (group != null && group.private == private) groups.assign(listOf(id), group.id)
    }

    /** Schließt alle Tabs endgültig, auch die gerade geschlossenen. */
    fun forgetTabs() {
        tabs.removeAllTabs(false)
        groups.clear()
        store.dispatch(UndoAction.ClearRecoverableTabs(store.state.undoHistory.tag))
    }

    fun start() {
        applySettings()
        settings.onChange = ::applySettings
        WebCompatFeature.install(engine)
        engine.installBuiltInWebExtension(
            "player@spule.app", "resource://android/assets/player/",
            onSuccess = { ext -> player.ready(ext, store.state.tabs.mapNotNull { it.engineState.engineSession }) },
            onError = { Log.e("Spule", "Player-Erweiterung nicht geladen", it) },
        )
        GlobalAddonDependencyProvider.initialize(addons, addonUpdater) { Log.w("Spule", "Add-on-Update", it) }
        WebExtensionSupport.initialize(
            engine, store,
            isInPrivateBrowsingMode = { store.state.selectedTab?.content?.private == true },
            onUpdatePermissionRequest = addonUpdater::onUpdatePermissionRequest,
            onExtensionsLoaded = { list -> list.filterNot { it.isBuiltIn() }.forEach { addonUpdater.registerForFutureUpdates(it.id) } },
        )
        MediaSessionFeature(context, MediaService::class.java, store).start()
        scope.launch {
            restoreTabs()
            downloads.restoreDownloads()
            sessionStorage.autoSave(store).periodicallyInForeground(30, TimeUnit.SECONDS).whenGoingToBackground().whenSessionsChange()
            sleepInactiveTabs()
        }
    }

    private suspend fun restoreTabs() {
        val timeout = settings.closeTabsAfterDays.takeIf { it > 0 }?.let { TimeUnit.DAYS.toMillis(it.toLong()) } ?: Long.MAX_VALUE
        tabs.restore(sessionStorage, timeout)
        groups.retain(store.state.tabs.map { it.id }.toSet())
        if (!settings.legacyImported) importLegacy()
        val current = store.state.selectedTab
        if (current == null || settings.startWith == "home" && current.content.url != HOME) tabs.addTab(HOME)
    }

    /** Tabs und Lesezeichen aus den Versionen bis 0.3 übernehmen. */
    private suspend fun importLegacy() {
        val old = context.getSharedPreferences("browser", Context.MODE_PRIVATE)
        val marks = JSONArray(old.getString("bookmarks", "[]"))
        for (i in 0 until marks.length()) marks.getJSONObject(i).let {
            bookmarks.addItem(BOOKMARKS_ROOT, it.getString("url"), it.optString("title"), null)
        }
        val oldTabs = JSONArray(old.getString("tabs", "[]"))
        for (i in 0 until oldTabs.length()) oldTabs.getJSONObject(i).let {
            if (it.optString("url").isNotEmpty()) tabs.addTab(it.getString("url"), selectTab = i == old.getInt("current", 0), startLoading = false, title = it.optString("title"))
        }
        settings.legacyImported = true
    }

    /**
     * Es gibt keine Obergrenze für Tabs. Wer lange nicht angesehen wurde, gibt seine Engine-Sitzung frei
     * und wird beim nächsten Öffnen mit Verlauf und Scrollposition wiederhergestellt.
     */
    private suspend fun sleepInactiveTabs() {
        while (true) {
            delay(60_000)
            val minutes = settings.sleepAfterMinutes
            if (minutes <= 0) continue
            val limit = System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(minutes.toLong())
            store.state.tabs.filter { it.canSleep(limit) }.forEach { store.dispatch(EngineAction.SuspendEngineSessionAction(it.id)) }
        }
    }

    private fun TabSessionState.canSleep(limit: Long) = id != store.state.selectedTabId && engineState.engineSession != null &&
        maxOf(lastAccess, createdAt) < limit && !content.loading && !content.hasFormData && content.recordingDevices.isEmpty() &&
        mediaSessionState?.playbackState != MediaSession.PlaybackState.PLAYING

    fun applySettings() {
        val s = settings
        engine.settings.apply {
            trackingProtectionPolicy = s.trackingPolicy()
            javascriptEnabled = s.javascript
            preferredColorScheme = s.colorScheme()
            httpsOnlyMode = s.httpsMode()
            dohSettingsMode = s.dohMode()
            dohProviderUrl = s.dohUrl
            globalPrivacyControlEnabled = s.globalPrivacyControl
            queryParameterStripping = s.stripParameters
            queryParameterStrippingPrivateBrowsing = s.stripParameters
            fingerprintingProtection = s.fingerprinting
            fingerprintingProtectionPrivateBrowsing = s.fingerprinting
            safeBrowsingPolicy = arrayOf(if (s.safeBrowsing) EngineSession.SafeBrowsingPolicy.RECOMMENDED else EngineSession.SafeBrowsingPolicy.NONE)
            automaticFontSizeAdjustment = s.fontAuto
            if (!s.fontAuto) fontSizeFactor = s.fontPercent / 100f
            forceUserScalableContent = s.forceZoom
            remoteDebuggingEnabled = s.remoteDebugging
            enterpriseRootsEnabled = s.userCerts
            loginAutofillEnabled = s.autofillPasswords
        }
        player.configure(s.playerButton, s.backgroundPlayback)
    }
}

/** Geschlossene private Tabs lassen sich nicht zurückholen. */
object NoPrivateUndo : Middleware<BrowserState, BrowserAction> {
    override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
        if (action !is UndoAction.AddRecoverableTabs) return next(action)
        val tabs = action.tabs.filter { !it.state.private }
        if (tabs.isNotEmpty()) next(action.copy(tabs = tabs))
    }
}

/** Verlauf nur speichern, wenn es eingeschaltet ist. */
private class ConditionalHistory(
    private val settings: Settings,
    private val real: HistoryTrackingDelegate,
) : HistoryTrackingDelegate by real {
    override fun shouldStoreUri(uri: String) = settings.saveHistory && real.shouldStoreUri(uri)
}
