package de.spule.browser

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.app.SearchManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager.Authenticators
import androidx.biometric.BiometricPrompt
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import de.spule.browser.databinding.ActivityMainBinding
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.engine.gecko.GeckoEngineView
import mozilla.components.browser.icons.IconRequest
import mozilla.components.browser.state.action.WebExtensionAction
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.extension.WebExtensionPromptRequest
import mozilla.components.browser.thumbnails.BrowserThumbnails
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.webextension.PermissionPromptResponse
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtensionInstallException
import mozilla.components.feature.addons.Addon
import mozilla.components.feature.addons.ui.AddonFilePicker
import mozilla.components.feature.addons.ui.AddonInstallationDialogFragment
import mozilla.components.feature.addons.ui.PermissionsDialogFragment
import mozilla.components.feature.addons.ui.PermissionsDialogMode
import mozilla.components.feature.app.links.AppLinksFeature
import mozilla.components.feature.contextmenu.ContextMenuCandidate
import mozilla.components.feature.contextmenu.ContextMenuFeature
import mozilla.components.feature.downloads.DownloadsFeature
import mozilla.components.feature.prompts.PromptFeature
import mozilla.components.feature.readerview.ReaderViewFeature
import mozilla.components.feature.session.SessionFeature
import mozilla.components.feature.session.SwipeRefreshFeature
import mozilla.components.feature.sitepermissions.SitePermissionsFeature
import mozilla.components.feature.tabs.WindowFeature
import mozilla.components.feature.webauthn.WebAuthnFeature
import mozilla.components.feature.prompts.login.LoginDelegate
import mozilla.components.service.sync.logins.DefaultLoginValidationDelegate
import mozilla.components.support.base.feature.LifecycleAwareFeature
import mozilla.components.support.base.feature.PermissionsFeature
import mozilla.components.ui.widgets.VerticalSwipeRefreshLayout
import org.json.JSONObject

class MainActivity : AppCompatActivity(), PlayerView.Host, PlayerBridge.Listener {
    private lateinit var ui: ActivityMainBinding
    private val c by lazy { components }
    val engineView by lazy { GeckoEngineView(this) }
    val page by lazy {
        VerticalSwipeRefreshLayout(this, null).apply {
            addView(engineView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }
    val nav = Navigation()

    private lateinit var sessionFeature: SessionFeature
    private lateinit var promptFeature: PromptFeature
    private lateinit var permissionFeature: SitePermissionsFeature
    private lateinit var webAuthn: WebAuthnFeature
    lateinit var reader: ReaderViewFeature
    lateinit var thumbnails: BrowserThumbnails
    val addonFiles by lazy { AddonFilePicker(this, c.addons) }
    private val permissionOwners = mutableListOf<PermissionsFeature>()

    private var pageFullscreen = false
    private var playerPort: Port? = null
    private var playerFrame: String? = null
    private var inPopup = false
    val logins = LoginSuggestions()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(null) // Dialoge der Seiten entstehen neu, alte Fragmente nicht wiederherstellen
        ui = ActivityMainBinding.inflate(layoutInflater)
        setContentView(ui.root)
        engineView.setActivityContext(this)
        ui.player.host = this
        c.player.listener = this
        ContextCompat.registerReceiver(this, popupActions, IntentFilter(ACTION_POPUP), ContextCompat.RECEIVER_NOT_EXPORTED)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        addonFiles.registerForResults(this)
        setUpFeatures()
        ui.chrome.setContent { BrowserUi(this) }
        observe()
        if (savedInstanceState == null) openFrom(intent)
    }

    // ---- Bausteine von Mozilla ----
    private fun setUpFeatures() {
        fun <T : LifecycleAwareFeature> use(feature: T) = feature.also {
            lifecycle.addObserver(it)
            if (it is PermissionsFeature) permissionOwners += it
        }
        val ask = { permissions: Array<String> -> ActivityCompat.requestPermissions(this, permissions, REQUEST_PERMISSIONS) }
        val s = c.settings
        sessionFeature = use(SessionFeature(c.store, c.sessions.goBack, c.sessions.goForward, engineView))
        use(WindowFeature(c.store, c.tabs))
        use(SwipeRefreshFeature(c.store, c.sessions.reload, page))
        thumbnails = use(BrowserThumbnails(this, engineView, c.store))
        promptFeature = use(PromptFeature(
            activity = this, store = c.store, fragmentManager = supportFragmentManager, tabsUseCases = c.tabs,
            loginValidationDelegate = DefaultLoginValidationDelegate(lazy { c.logins }),
            isSaveLoginEnabled = { s.savePasswords && c.store.state.selectedTab?.content?.private == false },
            isLoginAutofillEnabled = { s.autofillPasswords },
            loginDelegate = object : LoginDelegate {
                override val loginPickerView = logins
                override val onManageLogins = { nav.open(Screen.Config("logins")) }
            },
            hideUpdateFragmentAfterSavingGeneratedPassword = { _, _ -> false },
            isSuggestEmailMaskEnabled = { false }, isEmailMaskFeatureEnabled = { false },
            fileUploadsDirCleaner = c.uploads, onNeedToRequestPermissions = ask,
        ))
        use(DownloadsFeature(
            applicationContext, c.store, c.downloads, onNeedToRequestPermissions = ask, downloadFileUtils = c.downloadFiles,
            fragmentManager = supportFragmentManager,
            onDownloadStopped = { state, _, status ->
                toast(if (status == mozilla.components.browser.state.state.content.DownloadState.Status.COMPLETED) "Gespeichert: ${state.fileName}" else "Download fehlgeschlagen: ${state.fileName}")
            },
        ))
        permissionFeature = use(SitePermissionsFeature(
            context = this, storage = c.permissions, sitePermissionsRules = s.permissionRules(), fragmentManager = supportFragmentManager,
            onNeedToRequestPermissions = ask, onShouldShowRequestPermissionRationale = { shouldShowRequestPermissionRationale(it) },
            store = c.store, coroutineScope = lifecycleScope,
        ))
        use(ContextMenuFeature(
            supportFragmentManager, c.store,
            ContextMenuCandidate.defaultCandidates(this, c.tabs, c.contextMenu, ui.root, downloadsLocation = { android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).path }),
            engineView, c.contextMenu,
        ))
        use(AppLinksFeature(
            this, c.store, supportFragmentManager, launchInApp = { s.openInApps != "never" }, useCases = c.appLinks,
            loadUrlUseCase = c.sessions.loadUrl, shouldPrompt = { s.openInApps == "ask" },
            failedToLaunchAction = { fallback -> fallback?.let { c.sessions.loadUrl(it) } },
        ))
        webAuthn = use(WebAuthnFeature(c.engine, this, { c.sessions.exitFullscreen(it) }, { c.store.state.selectedTabId }))
        reader = use(ReaderViewFeature(this, c.engine, c.store, ui.reader))
    }

    private fun observe() {
        fun <T> on(select: (mozilla.components.browser.state.state.BrowserState) -> T, action: (T) -> Unit) = lifecycleScope.launch {
            c.store.stateFlow.map(select).distinctUntilChanged().collect { action(it) }
        }
        on({ it.selectedTab?.content?.fullScreen == true }) { setPageFullscreen(it); if (!it) closePlayer() }
        on({ it.selectedTabId }) { closePlayer(); nav.finding = false }
        on({ it.selectedTab?.content?.private == true }) { updateSecure() }
        on({ it.webExtensionPromptRequest }) { it?.let(::extensionPrompt) }
        // Einstellungsseiten von Erweiterungen öffnen sich als normaler Tab
        on({ s -> s.extensions.values.firstNotNullOfOrNull { e -> e.activeOptionsPage?.let { e.id to it.url } } }) {
            it?.let { (id, url) -> c.tabs.addTab(url); nav.home(); c.store.dispatch(WebExtensionAction.ClearOptionsPageSession(id)) }
        }
    }

    /** Nach Änderungen in den Einstellungen */
    fun settingsChanged() {
        permissionFeature.sitePermissionsRules = c.settings.permissionRules()
        page.isEnabled = c.settings.pullToRefresh
        updateSecure()
    }

    private fun updateSecure() {
        val secure = c.store.state.selectedTab?.content?.private == true && !c.settings.privateScreenshots
        if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Deprecated("Die Bausteine von Mozilla nutzen noch diesen Weg")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        promptFeature.onActivityResult(requestCode, data, resultCode) || webAuthn.onActivityResult(requestCode, data, resultCode)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) permissionOwners.forEach { it.onPermissionsResult(permissions, grantResults) }
    }

    // ---- Erweiterungen installieren ----
    private fun extensionPrompt(request: WebExtensionPromptRequest) {
        fun done() = c.store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
        when (request) {
            is WebExtensionPromptRequest.AfterInstallation.Permissions.Required -> PermissionsDialogFragment.newInstance(
                addon = Addon.newFromWebExtension(request.extension, c.addons.toInstalledState(request.extension)),
                permissions = request.permissions, origins = request.origins, dataCollectionPermissions = request.dataCollectionPermissions,
                onPositiveButtonClicked = { _, private, data -> request.onConfirm(PermissionPromptResponse(true, private, data)); done() },
                onNegativeButtonClicked = { request.onConfirm(PermissionPromptResponse(false)); done() },
            ).show(supportFragmentManager, "ext")
            is WebExtensionPromptRequest.AfterInstallation.Permissions.Optional -> PermissionsDialogFragment.newInstance(
                addon = Addon.newFromWebExtension(request.extension, c.addons.toInstalledState(request.extension)),
                permissions = request.permissions, origins = request.origins, dataCollectionPermissions = request.dataCollectionPermissions,
                mode = PermissionsDialogMode.OPTIONAL,
                onPositiveButtonClicked = { _, _, _ -> request.onConfirm(true); done() },
                onNegativeButtonClicked = { request.onConfirm(false); done() },
            ).show(supportFragmentManager, "ext")
            is WebExtensionPromptRequest.AfterInstallation.PostInstallation -> AddonInstallationDialogFragment.newInstance(
                addon = Addon.newFromWebExtension(request.extension, c.addons.toInstalledState(request.extension)),
                onDismissed = { done() }, onConfirmButtonClicked = { done() },
            ).show(supportFragmentManager, "ext")
            is WebExtensionPromptRequest.BeforeInstallation.InstallationFailed -> {
                when (request.exception) {
                    is WebExtensionInstallException.UserCancelled -> {}
                    is WebExtensionInstallException.NetworkFailure -> toast("Erweiterung nicht geladen. Prüfe deine Verbindung.")
                    is WebExtensionInstallException.Incompatible -> toast("Diese Erweiterung passt nicht zu dieser Version.")
                    is WebExtensionInstallException.NotSigned -> toast("Diese Erweiterung ist nicht von Mozilla signiert.")
                    is WebExtensionInstallException.Blocklisted -> toast("Mozilla hat diese Erweiterung gesperrt.")
                    else -> toast("Erweiterung konnte nicht installiert werden.")
                }
                done()
            }
            else -> {}
        }
    }

    // ---- Öffnen aus anderen Apps ----
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    private fun openFrom(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { t -> Regex("https?://\\S+").find(t)?.value ?: t }
            Intent.ACTION_WEB_SEARCH -> intent.getStringExtra(SearchManager.QUERY)
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val private = c.settings.externalLinksPrivate
        nav.home()
        c.tabs.addTab(toUrl(text, c.settings.engine(private)), private = private, source = SessionState.Source.External.ActionView(null))
    }

    // ---- Aktionen für die Oberfläche ----
    fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    fun share(url: String, title: String) = startActivity(
        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url).putExtra(Intent.EXTRA_SUBJECT, title), null)
    )

    fun addToHomeScreen(tab: TabSessionState) = lifecycleScope.launch {
        val icon = runCatching { c.icons.loadIcon(IconRequest(tab.content.url, IconRequest.Size.LAUNCHER)).await().bitmap }.getOrNull()
        val title = tab.content.title.ifBlank { hostOf(tab.content.url) }
        val ok = ShortcutManagerCompat.requestPinShortcut(
            this@MainActivity,
            ShortcutInfoCompat.Builder(this@MainActivity, tab.content.url).setShortLabel(title.take(24)).setLongLabel(title)
                .setIcon(icon?.let { IconCompat.createWithBitmap(it) } ?: IconCompat.createWithResource(this@MainActivity, R.mipmap.ic_launcher))
                .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(tab.content.url), this@MainActivity, MainActivity::class.java)).build(),
            null,
        )
        if (!ok) toast("Dein Startbildschirm unterstützt das nicht")
    }

    /** Fragt Fingerabdruck, Gesicht oder Gerätesperre ab. */
    fun authenticate(title: String, onSuccess: () -> Unit) {
        val locked = getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure
        if (!locked) { onSuccess(); return }
        BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
        }).authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle(title)
                .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL).build()
        )
    }

    fun quit() {
        clearEverything(c) { runOnUiThread { finishAndRemoveTask() } }
    }

    private fun goBack() {
        val tab = c.store.state.selectedTab
        when {
            ui.player.isVisible && ui.player.isLocked -> ui.player.showUnlock()
            pageFullscreen -> c.sessions.exitFullscreen()
            reader.onBackPressed() -> {}
            sessionFeature.onBackPressed() -> {}
            tab != null && (tab.parentId != null || tab.source is SessionState.Source.External) -> {
                val external = tab.source is SessionState.Source.External
                c.tabs.removeTab(tab.id, selectParentIfExists = true)
                if (external) moveTaskToBack(true)
                if (c.store.state.tabs.isEmpty()) c.tabs.addTab(HOME)
            }
            else -> moveTaskToBack(true)
        }
    }

    // ---- Vollbild und Player ----
    private fun setPageFullscreen(on: Boolean) {
        if (pageFullscreen == on) return
        pageFullscreen = on
        nav.fullscreen = on
        applySystemBars()
        if (!on) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    private fun applySystemBars() = WindowCompat.getInsetsController(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (pageFullscreen) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android blendet die Leisten nach Pop-up-Fenster und Dialogen wieder ein
        if (hasFocus && pageFullscreen) applySystemBars()
    }

    override fun onPlayerMessage(session: EngineSession, port: Port, message: JSONObject) {
        val tab = c.store.state.selectedTab ?: return
        if (c.store.state.findTab(session)?.id != tab.id) return
        val frame = message.optString("id")
        when (message.optString("type")) {
            "enter" -> {
                playerPort = port
                playerFrame = frame
                val s = VideoState.from(message)
                ui.player.open(s)
                orient(s)
                if (inPopup) ui.player.setPopup(true)
                updatePopup()
            }
            "state" -> if (frame == playerFrame) {
                val old = ui.player.state
                val s = VideoState.from(message)
                ui.player.update(s)
                if (old?.width != s.width || old.height != s.height) orient(s)
                if (old?.paused != s.paused || old.width != s.width || old.height != s.height) updatePopup()
            }
            "exit" -> if (frame == playerFrame) closePlayer()
            "blocked" -> toast("Diese Seite erlaubt für das Video kein Vollbild")
        }
    }

    private fun orient(s: VideoState) {
        if (!c.settings.playerRotate || inPopup || s.width == 0 || s.height == 0) return
        requestedOrientation = if (s.width > s.height) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    private fun closePlayer() {
        if (playerPort == null && !ui.player.isVisible) return
        playerPort = null
        playerFrame = null
        ui.player.closeView()
        updatePopup()
    }

    override fun send(command: JSONObject) { playerPort?.postMessage(command) }
    override val playerWindow get() = window
    override fun close() { c.sessions.exitFullscreen() }
    override fun rotate() {
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    // ---- Pop-up-Fenster (Bild im Bild) ----
    private val canPopup by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
    private val popupActions = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra("action", 0)) {
                1 -> ui.player.skip(-10)
                2 -> ui.player.togglePlay()
                3 -> ui.player.skip(10)
            }
        }
    }

    private fun popupParams(): PictureInPictureParams {
        val s = ui.player.state
        fun action(id: Int, icon: Int, label: Int) = RemoteAction(
            Icon.createWithResource(this, icon), getString(label), getString(label),
            PendingIntent.getBroadcast(this, id, Intent(ACTION_POPUP).setPackage(packageName).putExtra("action", id), PendingIntent.FLAG_IMMUTABLE)
        )
        return PictureInPictureParams.Builder().apply {
            if (s != null && s.width > 0 && s.height > 0) {
                val ratio = (s.width.toDouble() / s.height).coerceIn(0.42, 2.38) // Grenzen von Android
                setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
            }
            val paused = s?.paused == true
            setActions(listOf(
                action(1, R.drawable.ic_replay_10, R.string.rewind),
                action(2, if (paused) R.drawable.ic_play_arrow else R.drawable.ic_pause, if (paused) R.string.play else R.string.pause),
                action(3, R.drawable.ic_forward_10, R.string.skip),
            ))
            if (Build.VERSION.SDK_INT >= 31) { setAutoEnterEnabled(c.settings.playerPopup && s != null && !s.paused); setSeamlessResizeEnabled(true) }
        }.build()
    }

    private fun updatePopup() { if (canPopup) runCatching { setPictureInPictureParams(popupParams()) } }

    override fun popup() {
        val ok = canPopup && runCatching { enterPictureInPictureMode(popupParams()) }.getOrDefault(false)
        if (!ok) toast("Pop-up-Fenster ist auf diesem Gerät nicht erlaubt")
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && c.settings.playerPopup && ui.player.state?.paused == false) popup()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPopup = isInPictureInPictureMode
        ui.player.setPopup(inPopup)
    }

    // ---- Lebenszyklus ----
    override fun onStart() { super.onStart(); engineView.onStart() }
    override fun onResume() { super.onResume(); engineView.onResume(); settingsChanged() }
    override fun onPause() { engineView.onPause(); super.onPause() }

    override fun onStop() {
        super.onStop()
        engineView.onStop()
        nav.privateUnlocked = false
        if (!isChangingConfigurations && playerPort != null && !c.settings.backgroundPlayback) ui.player.pause()
    }

    override fun onDestroy() {
        unregisterReceiver(popupActions)
        if (c.player.listener === this) c.player.listener = null
        engineView.setActivityContext(null)
        engineView.onDestroy()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_POPUP = "de.spule.browser.POPUP"
        private const val REQUEST_PERMISSIONS = 71
    }
}

/** Löscht Tabs, Verlauf, Cookies, Cache, Berechtigungen und die Download-Liste. */
fun clearEverything(c: Components, done: () -> Unit) {
    c.tabs.removeAllTabs(false)
    c.groups.clear()
    c.downloads.removeAllDownloads()
    c.scope.launch {
        c.history.deleteEverything()
        c.permissions.removeAll()
        c.thumbnails.clearThumbnails()
        c.icons.clear()
        c.engine.clearData(Engine.BrowsingData.all(), onSuccess = done, onError = { done() })
    }
}
