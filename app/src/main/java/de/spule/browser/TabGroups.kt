package de.spule.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class TabGroup(val id: String, val name: String, val color: Int, val private: Boolean = false)

/**
 * Gruppen für Tabs. Gemerkt wird nur, welcher Tab zu welcher Gruppe gehört, die Tabs selbst bleiben im Store.
 * Geschlossene Tabs behalten ihre Gruppe bis zum nächsten Start, damit „Rückgängig“ sie dorthin zurückbringt.
 * Private Gruppen landen nie im Speicher des Handys.
 */
class TabGroups(saved: String?, private val save: (String) -> Unit) {
    private data class Data(val groups: List<TabGroup> = emptyList(), val members: Map<String, String> = emptyMap())
    private var data by mutableStateOf(parse(saved))

    val all get() = data.groups
    fun find(id: String?) = data.groups.find { it.id == id }
    fun of(tabId: String?) = data.members[tabId]?.let(::find)

    @Synchronized
    fun create(name: String, color: Int, private: Boolean, tabs: Collection<String>): TabGroup {
        val group = TabGroup(UUID.randomUUID().toString(), name, color, private)
        update(Data(data.groups + group, data.members + tabs.associateWith { group.id }))
        return group
    }

    /** Ordnet Tabs einer Gruppe zu, ohne Gruppe werden sie herausgenommen. */
    @Synchronized
    fun assign(tabs: Collection<String>, group: String?) =
        update(data.copy(members = if (group == null) data.members - tabs.toSet() else data.members + tabs.associateWith { group }))

    @Synchronized
    fun edit(id: String, name: String, color: Int) =
        update(data.copy(groups = data.groups.map { if (it.id == id) it.copy(name = name, color = color) else it }))

    /** Löst die Gruppe auf, die Tabs bleiben offen. */
    @Synchronized
    fun dissolve(id: String) = update(Data(data.groups.filter { it.id != id }, data.members.filterValues { it != id }))

    /** Vergisst alles, was zu keinem offenen Tab mehr gehört. */
    @Synchronized
    fun retain(open: Set<String>) {
        val members = data.members.filterKeys { it in open }
        val used = members.values.toSet()
        update(Data(data.groups.filter { it.id in used }, members))
    }

    @Synchronized
    fun clear() = update(Data())

    /** Nächster Tab derselben Gruppe, damit man nach dem Schließen beim Thema bleibt. */
    fun neighbour(tabs: List<String>, id: String): String? {
        val same = tabs.filter { of(it)?.id == of(id)?.id }
        val i = same.indexOf(id)
        return if (i < 0) null else same.getOrNull(i + 1) ?: same.getOrNull(i - 1)
    }

    fun nextColor(private: Boolean): Int {
        val used = all.filter { it.private == private }.map { it.color }
        return (0 until COLORS).minBy { c -> used.count { it == c } }
    }

    /** Links, die aus einem Tab der Gruppe in einem neuen Tab aufgehen, gehören auch zur Gruppe. */
    val middleware = object : Middleware<BrowserState, BrowserAction> {
        override fun invoke(store: Store<BrowserState, BrowserAction>, next: (BrowserAction) -> Unit, action: BrowserAction) {
            next(action)
            if (action is TabListAction.AddTabAction) of(action.tab.parentId)?.let {
                if (it.private == action.tab.content.private) assign(listOf(action.tab.id), it.id)
            }
        }
    }

    private fun update(new: Data) {
        if (new == data) return
        data = new
        val groups = new.groups.filter { !it.private }
        val ids = groups.map { it.id }.toSet()
        save(JSONObject()
            .put("groups", JSONArray(groups.map { JSONObject().put("id", it.id).put("name", it.name).put("color", it.color) }))
            .put("tabs", JSONObject(new.members.filterValues { it in ids })).toString())
    }

    private fun parse(text: String?): Data = runCatching {
        val o = JSONObject(text!!)
        val groups = o.getJSONArray("groups").let { a -> List(a.length()) { i -> a.getJSONObject(i).let { TabGroup(it.getString("id"), it.getString("name"), it.getInt("color")) } } }
        val tabs = o.getJSONObject("tabs")
        Data(groups, tabs.keys().asSequence().associateWith { tabs.getString(it) })
    }.getOrDefault(Data())

    companion object { const val COLORS = 8 }
}
