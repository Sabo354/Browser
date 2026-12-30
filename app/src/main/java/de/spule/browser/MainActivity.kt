package de.spule.browser

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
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
import android.os.Environment
import android.provider.MediaStore
import android.util.Patterns
import android.util.Rational
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.URLUtil
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import de.spule.browser.databinding.ActivityMainBinding
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.net.URLEncoder

class MainActivity : ComponentActivity(), Tab.Host, PlayerView.Host {
    private lateinit var ui: ActivityMainBinding
    override lateinit var prompts: Prompts
    private val tabs = mutableListOf<Tab>()
    private var current: Tab? = null
    private var pageFullscreen = false
    private var playerPort: WebExtension.Port? = null
    private var inPopup = false
    private val prefs by lazy { getSharedPreferences("browser", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        ui = ActivityMainBinding.inflate(layoutInflater)
        setContentView(ui.root)
        prompts = Prompts(this)
        Engine.get(this)
        ui.player.host = this
        ContextCompat.registerReceiver(this, popupActions, IntentFilter(ACTION_POPUP), ContextCompat.RECEIVER_NOT_EXPORTED)

        ViewCompat.setOnApplyWindowInsetsListener(ui.root) { _, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            if (pageFullscreen) ui.browser.setPadding(0, 0, 0, 0) else ui.browser.setPadding(i.left, i.top, i.right, i.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setUpBar()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })

        restoreTabs()
        if (savedInstanceState == null) openFrom(intent)
        if (tabs.isEmpty()) openTab(HOME, private = false, load = true)
        else if (current == null) select(tabs[prefs.getInt("current", 0).coerceIn(tabs.indices)])
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    private fun openFrom(intent: Intent?) {
        val url = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return
        if (url.startsWith("http://", true) || url.startsWith("https://", true)) openTab(url, private = false, load = true)
    }

    // ---- Leiste ----
    private fun setUpBar() {
        ui.address.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_GO || event != null) {
                val text = ui.address.text.toString().trim()
                if (text.isNotEmpty()) current?.load(toUrl(text))
                leaveAddress()
                true
            } else false
        }
        ui.address.setOnFocusChangeListener { _, focused ->
            if (focused) ui.address.setText(current?.url?.takeIf { it != HOME }.orEmpty()) else current?.let(::changed)
        }
        ui.reload.setOnClickListener { current?.let { if (it.progress < 100) it.session.stop() else it.session.reload() } }
        ui.back.setOnClickListener { current?.session?.goBack() }
        ui.forward.setOnClickListener { current?.session?.goForward() }
        ui.tabs.setOnClickListener { showTabs() }
        ui.menu.setOnClickListener { showMenu() }
    }

    private fun leaveAddress() {
        ui.address.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(ui.address.windowToken, 0)
        ui.gecko.requestFocus()
    }

    private fun toUrl(text: String): String = when {
        text.contains("://") || text.startsWith("about:") -> text
        !text.contains(' ') && (Patterns.WEB_URL.matcher(text).matches() || text.startsWith("localhost")) -> "https://$text"
        else -> "https://duckduckgo.com/?q=" + URLEncoder.encode(text, "UTF-8")
    }

    private fun showMenu() {
        val tab = current ?: return
        val saved = bookmarks()
        val isSaved = saved.any { it.second == tab.url }
        PopupMenu(this, ui.menu).apply {
            menu.add(0, 1, 0, "Neuer Tab")
            menu.add(0, 2, 1, "Neuer privater Tab")
            menu.add(0, 3, 2, "Lesezeichen")
            menu.add(0, 4, 3, if (isSaved) "Lesezeichen entfernen" else "Lesezeichen setzen")
            menu.add(0, 5, 4, "Teilen")
            menu.add(0, 6, 5, "Desktop-Version").setCheckable(true).isChecked = tab.desktop
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> openTab(HOME, private = false, load = true)
                    2 -> openTab(HOME, private = true, load = true)
                    3 -> showBookmarks()
                    4 -> saveBookmarks(if (isSaved) saved.filter { b -> b.second != tab.url } else saved + (tab.title.ifBlank { tab.url } to tab.url))
                    5 -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, tab.url), null))
                    6 -> tab.setDesktop(!tab.desktop)
                }
                true
            }
        }.show()
    }

    // ---- Lesezeichen ----
    private fun bookmarks(): List<Pair<String, String>> {
        val a = JSONArray(prefs.getString("bookmarks", "[]"))
        return List(a.length()) { a.getJSONObject(it).let { o -> o.getString("title") to o.getString("url") } }
    }
    private fun saveBookmarks(list: List<Pair<String, String>>) =
        prefs.edit().putString("bookmarks", JSONArray(list.map { JSONObject().put("title", it.first).put("url", it.second) }).toString()).apply()

    private fun showBookmarks() {
        val list = bookmarks()
        val dialog = MaterialAlertDialogBuilder(this).setTitle("Lesezeichen").setPositiveButton("Schließen", null)
        if (list.isEmpty()) dialog.setMessage("Noch keine Lesezeichen. Öffne eine Seite und wähle im Menü „Lesezeichen setzen“.")
        else dialog.setItems(list.map { it.first }.toTypedArray()) { _, i -> current?.load(list[i].second) }
        dialog.show()
    }

    // ---- Tabs ----
    override fun openTab(url: String?, private: Boolean, load: Boolean): Tab {
        val tab = Tab(private, this)
        tabs.add(if (current == null) tabs.size else tabs.indexOf(current) + 1, tab)
        if (load) {
            tab.pendingUrl = url
            select(tab)
        } else selectWhenOpen(tab, 40)
        return tab
    }

    /** Von Seiten geöffnete Fenster öffnet Gecko selbst, vorher darf die App sie nicht anfassen. */
    private fun selectWhenOpen(tab: Tab, tries: Int) {
        ui.root.postDelayed({
            if (tab.session.isOpen) select(tab)
            else if (tries > 0) selectWhenOpen(tab, tries - 1)
            else { tabs.remove(tab); current?.let(::changed) }
        }, 50)
    }

    private fun select(tab: Tab) {
        if (tab !in tabs) return
        if (tab !== current) {
            if (pageFullscreen) current?.session?.exitFullScreen()
            closePlayer()
            current?.session?.setActive(false)
            ui.gecko.releaseSession()
            current = tab
        }
        if (!tab.session.isOpen) tab.session.open(Engine.get(this))
        if (ui.gecko.session !== tab.session) ui.gecko.setSession(tab.session)
        tab.session.setActive(true)
        tab.pendingUrl?.let(tab::load)
        changed(tab)
    }

    override fun closeTab(tab: Tab) {
        val i = tabs.indexOf(tab)
        if (i < 0) return
        val wasCurrent = tab === current
        if (wasCurrent) {
            closePlayer()
            setPageFullscreen(false)
            ui.gecko.releaseSession()
            current = null
        }
        tabs.removeAt(i)
        tab.session.close()
        when {
            tabs.isEmpty() -> openTab(HOME, private = false, load = true)
            wasCurrent -> select(tabs[i.coerceAtMost(tabs.lastIndex)])
        }
        current?.let(::changed)
    }

    private fun showTabs() {
        val labels = tabs.map { t ->
            (if (t === current) "● " else "") + (if (t.private) "Privat: " else "") + t.title.ifBlank { (t.pendingUrl ?: t.url).ifBlank { "Neuer Tab" } }
        }.toTypedArray()
        MaterialAlertDialogBuilder(this).setTitle("Tabs")
            .setItems(labels) { _, i -> tabs.getOrNull(i)?.let(::select) }
            .setPositiveButton("Neuer Tab") { _, _ -> openTab(HOME, private = false, load = true) }
            .setNegativeButton("Diesen Tab schließen") { _, _ -> current?.let(::closeTab) }
            .show()
    }

    private fun saveTabs() {
        val keep = tabs.filter { !it.private && (it.pendingUrl ?: it.url).startsWith("http") }
        prefs.edit()
            .putString("tabs", JSONArray(keep.map { JSONObject().put("url", it.pendingUrl ?: it.url).put("title", it.title) }).toString())
            .putInt("current", keep.indexOf(current).coerceAtLeast(0)).apply()
    }

    private fun restoreTabs() {
        val a = JSONArray(prefs.getString("tabs", "[]"))
        for (i in 0 until a.length()) tabs += Tab(false, this).apply {
            pendingUrl = a.getJSONObject(i).getString("url"); title = a.getJSONObject(i).optString("title")
        }
    }

    override fun changed(tab: Tab) {
        if (tab !== current) return
        if (tab.pendingUrl != null && !tab.session.isOpen) { select(tab); return } // Seite war abgestürzt
        ui.tabCount.text = tabs.size.toString()
        ui.back.isEnabled = tab.canGoBack; ui.back.alpha = if (tab.canGoBack) 1f else .35f
        ui.forward.isEnabled = tab.canGoForward; ui.forward.alpha = if (tab.canGoForward) 1f else .35f
        ui.secure.setImageResource(if (tab.secure) R.drawable.ic_https else R.drawable.ic_web)
        ui.reload.setImageResource(if (tab.progress < 100) R.drawable.ic_close else R.drawable.ic_refresh)
        ui.progress.isInvisible = tab.progress >= 100
        ui.progress.setProgressCompat(tab.progress, false)
        if (!ui.address.hasFocus()) {
            ui.address.setText(if (tab.url == HOME || tab.url.startsWith("data:")) "" else (Uri.parse(tab.url).host?.removePrefix("www.") ?: tab.url))
        }
    }

    private fun goBack() {
        when {
            ui.player.isVisible && ui.player.isLocked -> ui.player.showUnlock()
            pageFullscreen -> current?.session?.exitFullScreen()
            ui.address.hasFocus() -> leaveAddress()
            current?.canGoBack == true -> current?.session?.goBack()
            tabs.size > 1 -> current?.let(::closeTab)
            else -> moveTaskToBack(true)
        }
    }

    override fun external(url: String) {
        val intent = runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return
        // Webseiten dürfen nur öffentlich angebotene Ziele öffnen
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        MaterialAlertDialogBuilder(this).setMessage("Diese Seite möchte eine andere App öffnen.")
            .setPositiveButton("Öffnen") { _, _ ->
                runCatching { startActivity(intent) }.onFailure {
                    val fallback = intent.getStringExtra("browser_fallback_url")
                    if (fallback?.startsWith("https://") == true) current?.load(fallback) else toast("Keine passende App gefunden")
                }
            }.setNegativeButton("Abbrechen", null).show()
    }

    override fun linkMenu(tab: Tab, url: String) {
        MaterialAlertDialogBuilder(this).setTitle(url.take(120)).setItems(arrayOf("In neuem Tab öffnen", "In privatem Tab öffnen", "Link kopieren")) { _, i ->
            when (i) {
                0 -> openTab(url, tab.private, load = true)
                1 -> openTab(url, private = true, load = true)
                2 -> getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Link", url))
            }
        }.show()
    }

    override fun download(response: WebResponse) {
        val body = response.body ?: return
        val headers = response.headers.mapKeys { it.key.lowercase() }
        val mime = headers["content-type"]?.substringBefore(';')?.trim()
        val name = URLUtil.guessFileName(response.uri, headers["content-disposition"], mime)
        MaterialAlertDialogBuilder(this).setTitle("Herunterladen?").setMessage(name)
            .setPositiveButton("Herunterladen") { _, _ ->
                toast("Download gestartet")
                Thread {
                    val ok = runCatching { body.use { save(it, name, mime) } }.isSuccess
                    runOnUiThread { toast(if (ok) "Gespeichert: $name" else "Download fehlgeschlagen: $name") }
                }.start()
            }
            .setNegativeButton("Abbrechen") { d, _ -> d.cancel() }
            .setOnCancelListener { Thread { runCatching { body.close() } }.start() }.show()
    }

    private fun save(input: java.io.InputStream, name: String, mime: String?) {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                mime?.let { put(MediaStore.Downloads.MIME_TYPE, it) }
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
            try {
                contentResolver.openOutputStream(uri)!!.use { input.copyTo(it) }
                contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) { contentResolver.delete(uri, null, null); throw e }
        } else {
            File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name).outputStream().use { input.copyTo(it) }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // ---- Vollbild und Player ----
    override fun fullscreen(tab: Tab, on: Boolean) {
        if (tab !== current) return
        setPageFullscreen(on)
        if (!on) closePlayer()
    }

    private fun setPageFullscreen(on: Boolean) {
        if (pageFullscreen == on) return
        pageFullscreen = on
        ui.bar.isVisible = !on
        ui.progress.visibility = if (on) View.GONE else View.INVISIBLE
        applySystemBars()
        ui.root.setBackgroundColor(if (on) 0xFF000000.toInt() else getColor(R.color.bar))
        ViewCompat.requestApplyInsets(ui.root)
        if (!on) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            current?.let(::changed)
        }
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

    override fun playerMessage(tab: Tab, port: WebExtension.Port, message: JSONObject) {
        if (tab !== current) return
        when (message.optString("type")) {
            "enter" -> {
                playerPort = port
                val s = VideoState.from(message)
                ui.player.open(s)
                orient(s)
                if (inPopup) ui.player.setPopup(true)
                updatePopup()
            }
            "state" -> if (port === playerPort) {
                val old = ui.player.state
                val s = VideoState.from(message)
                ui.player.update(s)
                if (old?.width != s.width || old.height != s.height) orient(s)
                if (old?.paused != s.paused || old.width != s.width || old.height != s.height) updatePopup()
            }
            "exit" -> if (port === playerPort) closePlayer()
            "blocked" -> toast("Diese Seite erlaubt für das Video kein Vollbild")
        }
    }

    override fun playerGone(tab: Tab, port: WebExtension.Port) { if (port === playerPort) closePlayer() }

    private fun orient(s: VideoState) {
        if (inPopup || s.width == 0 || s.height == 0) return
        requestedOrientation = if (s.width > s.height) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    private fun closePlayer() {
        if (playerPort == null && !ui.player.isVisible) return
        playerPort = null
        ui.player.closeView()
        updatePopup()
    }

    override fun send(command: JSONObject) { playerPort?.postMessage(command) }
    override val playerWindow get() = window
    override fun close() { current?.session?.exitFullScreen() }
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
            if (Build.VERSION.SDK_INT >= 31) { setAutoEnterEnabled(s != null && !s.paused); setSeamlessResizeEnabled(true) }
        }.build()
    }

    private fun updatePopup() { if (canPopup) runCatching { setPictureInPictureParams(popupParams()) } }

    override fun popup() {
        val ok = canPopup && runCatching { enterPictureInPictureMode(popupParams()) }.getOrDefault(false)
        if (!ok) toast("Pop-up-Fenster ist auf diesem Gerät nicht erlaubt")
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && ui.player.state?.paused == false) popup()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPopup = isInPictureInPictureMode
        ui.player.setPopup(inPopup)
    }

    // ---- Lebenszyklus ----
    override fun onStart() { super.onStart(); current?.session?.takeIf { it.isOpen }?.setActive(true) }

    override fun onStop() {
        super.onStop()
        saveTabs()
        if (isChangingConfigurations) return
        tabs.forEach { it.pauseMedia() }
        if (playerPort != null) ui.player.pause()
        current?.session?.takeIf { it.isOpen }?.setActive(false)
    }

    override fun onDestroy() {
        unregisterReceiver(popupActions)
        ui.gecko.releaseSession()
        tabs.forEach { it.session.close() }
        super.onDestroy()
    }

    companion object {
        private const val HOME = "https://duckduckgo.com/"
        private const val ACTION_POPUP = "de.spule.browser.POPUP"
    }
}
