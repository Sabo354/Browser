package de.spule.browser

import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store
import org.json.JSONObject
import java.util.WeakHashMap

/** Verbindet die Player-Erweiterung in jeder Seite mit dem Player der App. */
class PlayerBridge {
    fun interface Listener { fun onPlayerMessage(session: EngineSession, port: Port, message: JSONObject) }

    var listener: Listener? = null
    private var extension: WebExtension? = null
    private val ports = WeakHashMap<EngineSession, MutableList<Port>>()
    private var button = true
    private var background = false

    /** Hängt sich an jede neue Sitzung, auch an aufgewachte Tabs. */
    val middleware = object : Middleware<BrowserState, BrowserAction> {
        override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
            next(action)
            if (action is EngineAction.LinkEngineSessionAction) attach(action.engineSession)
        }
    }

    fun ready(ext: WebExtension, sessions: List<EngineSession>) {
        extension = ext
        sessions.forEach(::attach)
    }

    fun configure(button: Boolean, background: Boolean) {
        if (this.button == button && this.background == background) return
        this.button = button
        this.background = background
        ports.values.flatten().forEach(::configure)
    }

    private fun configure(port: Port) {
        runCatching { port.postMessage(JSONObject().put("type", "config").put("button", button).put("background", background)) }
    }

    private fun attach(session: EngineSession) {
        val ext = extension ?: return
        if (ext.hasContentMessageHandler(session, "browser")) return
        ext.registerContentMessageHandler(session, "browser", object : MessageHandler {
            override fun onPortConnected(port: Port) {
                // Beim Seitenwechsel meldet Gecko nicht jeden Port ab, deshalb nur die neuesten behalten
                ports.getOrPut(session) { mutableListOf() }.apply { add(port); if (size > 40) removeAt(0) }
                configure(port)
            }
            override fun onPortMessage(message: Any, port: Port) {
                (message as? JSONObject)?.let { listener?.onPlayerMessage(session, port, it) }
            }
        })
    }
}
