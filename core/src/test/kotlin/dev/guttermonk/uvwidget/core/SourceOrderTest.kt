package dev.guttermonk.uvwidget.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class SourceOrderTest {

    private val a = SourceId.OPEN_METEO
    private val b = SourceId.CURRENT_UV_INDEX
    private val c = SourceId.MET_NO
    private val order = listOf(a, b, c)

    @Test
    fun `moving an entry down swaps it with its successor`() {
        assertEquals(listOf(b, a, c), SourceOrder.moved(order, from = 0, to = 1))
        assertEquals(listOf(a, c, b), SourceOrder.moved(order, from = 1, to = 2))
    }

    @Test
    fun `moving an entry up swaps it with its predecessor`() {
        assertEquals(listOf(a, c, b), SourceOrder.moved(order, from = 2, to = 1))
        assertEquals(listOf(b, a, c), SourceOrder.moved(order, from = 1, to = 0))
    }

    @Test
    fun `moving across the whole list keeps the others in sequence`() {
        assertEquals(listOf(b, c, a), SourceOrder.moved(order, from = 0, to = 2))
        assertEquals(listOf(c, a, b), SourceOrder.moved(order, from = 2, to = 0))
    }

    @Test
    fun `an out-of-range target leaves the order untouched`() {
        // Tapping "up" on the primary, or "down" on the last entry, lands here constantly.
        assertSame(order, SourceOrder.moved(order, from = 0, to = -1))
        assertSame(order, SourceOrder.moved(order, from = 2, to = 3))
        assertSame(order, SourceOrder.moved(order, from = -1, to = 0))
        assertSame(order, SourceOrder.moved(order, from = 3, to = 0))
    }

    @Test
    fun `moving an entry onto itself is a no-op`() {
        assertSame(order, SourceOrder.moved(order, from = 1, to = 1))
    }

    @Test
    fun `every source survives a move`() {
        // The chain must never lose or duplicate a source: either would silently change
        // which upstreams are reachable at all.
        for (from in order.indices) {
            for (to in order.indices) {
                val moved = SourceOrder.moved(order, from, to)
                assertEquals(order.toSet(), moved.toSet(), "from=$from to=$to")
                assertEquals(order.size, moved.size, "from=$from to=$to")
            }
        }
    }

    @Test
    fun `a single-entry order is stable`() {
        val single = listOf(a)
        assertSame(single, SourceOrder.moved(single, from = 0, to = 0))
        assertSame(single, SourceOrder.moved(single, from = 0, to = 1))
    }
}
