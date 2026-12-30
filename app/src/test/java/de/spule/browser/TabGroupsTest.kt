package de.spule.browser

import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.action.UndoAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.createTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.browser.state.state.recover.toRecoverableTab
import org.junit.Assert.*
import org.junit.Test

class TabGroupsTest {
    private var saved: String? = null
    private fun groups() = TabGroups(saved) { saved = it }

    @Test fun `50 Tabs je Thema überstehen einen Neustart`() {
        val a = (1..50).map { "a$it" }
        val b = (1..50).map { "b$it" }
        groups().run { create("Thema A", 0, false, a); create("Thema „B“", 3, false, b) }
        val after = groups()
        after.retain((a + b + "lose").toSet())
        assertEquals(listOf("Thema A", "Thema „B“"), after.all.map { it.name })
        assertTrue(a.all { after.of(it)?.name == "Thema A" })
        assertTrue(b.all { after.of(it)?.color == 3 })
        assertNull(after.of("lose"))
    }

    @Test fun `private Gruppen werden nicht gespeichert`() {
        groups().run { create("Geheim", 1, true, listOf("p1")); create("Offen", 0, false, listOf("n1")) }
        assertFalse(saved!!.contains("Geheim"))
        assertFalse(saved!!.contains("p1"))
        assertEquals(listOf("Offen"), groups().all.map { it.name })
    }

    @Test fun `verschieben, umbenennen, auflösen und aufräumen`() {
        val g = groups()
        val a = g.create("A", 0, false, listOf("1", "2"))
        val b = g.create("B", 1, false, listOf("3"))
        g.assign(listOf("2"), b.id)
        assertEquals("B", g.of("2")?.name)
        g.assign(listOf("3"), null)
        assertNull(g.of("3"))
        g.edit(b.id, "Neu", 5)
        assertEquals("Neu" to 5, g.of("2")!!.let { it.name to it.color })
        g.dissolve(a.id)
        assertNull(g.of("1"))
        g.retain(setOf("1"))
        assertTrue(g.all.isEmpty())
    }

    @Test fun `nach dem Schließen folgt ein Tab derselben Gruppe`() {
        val g = groups()
        g.create("A", 0, false, listOf("1", "3", "5"))
        val order = listOf("1", "2", "3", "4", "5")
        assertEquals("3", g.neighbour(order, "1"))
        assertEquals("3", g.neighbour(order, "5"))
        assertEquals("4", g.neighbour(order, "2"))
        assertNull(g.neighbour(listOf("1", "2"), "1"))
    }

    @Test fun `Links aus einer Gruppe landen in derselben Gruppe`() {
        val g = groups()
        val store = BrowserStore(BrowserState(listOf(createTab("https://a.example", id = "1"), createTab("https://b.example", id = "2"))), listOf(g.middleware))
        val a = g.create("A", 0, false, listOf("1"))
        fun add(id: String, parent: String, private: Boolean = false) = store.dispatch(TabListAction.AddTabAction(createTab("https://c.example", id = id, private = private, parent = store.state.tabs.find { it.id == parent })))
        add("3", "1"); add("4", "2"); add("5", "1", private = true)
        assertEquals(a, g.of("3"))
        assertNull(g.of("4"))
        assertNull(g.of("5"))
    }

    @Test fun `nur normale Tabs lassen sich zurückholen`() {
        val store = BrowserStore(BrowserState(), listOf(NoPrivateUndo))
        fun closed(vararg tabs: TabSessionState) = store.dispatch(UndoAction.AddRecoverableTabs("t", tabs.map { it.toRecoverableTab() }, null))
        val normal = createTab("https://a.example", id = "1")
        val private = createTab("https://b.example", id = "2", private = true)
        closed(private)
        assertTrue(store.state.undoHistory.tabs.isEmpty())
        closed(normal, private)
        assertEquals(listOf("1"), store.state.undoHistory.tabs.map { it.state.id })
    }

    @Test fun `kaputte Daten verhindern den Start nicht`() {
        for (text in listOf("", "{", "{\"groups\":3}")) assertTrue(TabGroups(text) {}.all.isEmpty())
    }
}
