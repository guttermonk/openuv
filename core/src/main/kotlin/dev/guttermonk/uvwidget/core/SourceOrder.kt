package dev.guttermonk.uvwidget.core

/**
 * Reordering the fallback chain.
 *
 * Lives here, away from the UI, because remove-then-insert index arithmetic is the kind of
 * thing that is easy to get subtly wrong and impossible to notice by eye — a chain that
 * reorders itself incorrectly would quietly change which source the widget trusts first.
 */
object SourceOrder {

    /**
     * [order] with the entry at [from] moved to [to], or unchanged if either index is out
     * of bounds. Out-of-range is the normal result of tapping "up" on the first row.
     */
    fun moved(order: List<SourceId>, from: Int, to: Int): List<SourceId> {
        if (from !in order.indices || to !in order.indices) return order
        if (from == to) return order
        return order.toMutableList().apply { add(to, removeAt(from)) }
    }
}
