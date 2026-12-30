package de.spule.browser

import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

class Tab(val private: Boolean, private val host: Host) {
    interface Host {
        fun changed(tab: Tab)
        fun openTab(url: String?, private: Boolean, load: Boolean): Tab
        fun closeTab(tab: Tab)
        fun fullscreen(tab: Tab, on: Boolean)
        fun playerMessage(tab: Tab, port: WebExtension.Port, message: JSONObject)
        fun playerGone(tab: Tab, port: WebExtension.Port)
        fun external(url: String)
        fun download(response: WebResponse)
        fun linkMenu(tab: Tab, url: String)
        val prompts: Prompts
    }

    var url = ""
    var title = ""
    var progress = 100
    var secure = false
    var canGoBack = false
    var canGoForward = false
    var desktop = false
        private set
    /** Noch nicht geladene Adresse eines wiederhergestellten Tabs. */
    var pendingUrl: String? = null
    private var media: MediaSession? = null

    val session = GeckoSession(
        GeckoSessionSettings.Builder().usePrivateMode(private).useTrackingProtection(true).suspendMediaWhenInactive(false).build()
    ).also(::attach)

    fun load(target: String) { pendingUrl = null; url = target; session.loadUri(target); host.changed(this) }

    fun pauseMedia() { media?.pause() }

    fun setDesktop(on: Boolean) {
        desktop = on
        session.settings.userAgentMode = if (on) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        session.settings.viewportMode = if (on) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        session.reload()
    }

    private fun attach(s: GeckoSession) {
        Engine.extension.accept { ext -> if (ext != null) s.webExtensionController.setMessageDelegate(ext, messages, "browser") }
        s.promptDelegate = host.prompts
        s.permissionDelegate = host.prompts
        s.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, mediaSession: MediaSession) { media = mediaSession }
            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) { media = null }
        }
        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(session: GeckoSession, newUrl: String?, perms: MutableList<ContentPermission>, hasUserGesture: Boolean) {
                if (newUrl == "about:blank" && url.isNotEmpty()) return
                url = newUrl.orEmpty(); host.changed(this@Tab)
            }
            override fun onCanGoBack(session: GeckoSession, can: Boolean) { canGoBack = can; host.changed(this@Tab) }
            override fun onCanGoForward(session: GeckoSession, can: Boolean) { canGoForward = can; host.changed(this@Tab) }
            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
                val scheme = request.uri.substringBefore(':').lowercase()
                if (scheme in WEB_SCHEMES) return GeckoResult.allow()
                if (request.hasUserGesture) host.external(request.uri)
                return GeckoResult.deny()
            }
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? =
                GeckoResult.fromValue(host.openTab(null, private, load = false).session)
            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                val text = when (error.category) {
                    WebRequestError.ERROR_CATEGORY_NETWORK, WebRequestError.ERROR_CATEGORY_URI -> "Die Seite ist nicht erreichbar. Prüfe die Adresse und deine Internetverbindung."
                    WebRequestError.ERROR_CATEGORY_SECURITY -> "Die Verbindung zu dieser Seite ist nicht sicher und wurde deshalb nicht aufgebaut."
                    WebRequestError.ERROR_CATEGORY_SAFEBROWSING -> "Diese Seite wurde als gefährlich gemeldet und deshalb blockiert."
                    else -> "Die Seite konnte nicht geladen werden."
                }
                val page = "<meta charset=utf-8><meta name=viewport content='width=device-width'><meta name=color-scheme content='light dark'>" +
                    "<title>Fehler</title><body style='font:17px/1.5 sans-serif;margin:20vh 28px'><h1 style='font-size:22px'>Seite nicht geladen</h1><p>$text"
                return GeckoResult.fromValue("data:text/html;charset=utf-8," + android.net.Uri.encode(page))
            }
        }
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, u: String) { progress = 5; secure = false; host.changed(this@Tab) }
            override fun onPageStop(session: GeckoSession, success: Boolean) { progress = 100; host.changed(this@Tab) }
            override fun onProgressChange(session: GeckoSession, p: Int) { progress = p; host.changed(this@Tab) }
            override fun onSecurityChange(session: GeckoSession, info: GeckoSession.ProgressDelegate.SecurityInformation) {
                secure = info.isSecure; host.changed(this@Tab)
            }
        }
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, t: String?) { title = t.orEmpty(); host.changed(this@Tab) }
            override fun onFullScreen(session: GeckoSession, on: Boolean) = host.fullscreen(this@Tab, on)
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) = host.download(response)
            override fun onCloseRequest(session: GeckoSession) = host.closeTab(this@Tab)
            override fun onContextMenu(session: GeckoSession, x: Int, y: Int, element: GeckoSession.ContentDelegate.ContextElement) {
                element.linkUri?.let { host.linkMenu(this@Tab, it) }
            }
            override fun onCrash(session: GeckoSession) = revive()
            override fun onKill(session: GeckoSession) = revive()
        }
    }

    private fun revive() {
        host.fullscreen(this, false)
        pendingUrl = url
        host.changed(this)
    }

    private val messages = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    (message as? JSONObject)?.let { host.playerMessage(this@Tab, port, it) }
                }
                override fun onDisconnect(port: WebExtension.Port) = host.playerGone(this@Tab, port)
            })
        }
    }

    companion object {
        private val WEB_SCHEMES = setOf("http", "https", "about", "data", "blob", "javascript", "resource", "moz-extension", "view-source")
    }
}
