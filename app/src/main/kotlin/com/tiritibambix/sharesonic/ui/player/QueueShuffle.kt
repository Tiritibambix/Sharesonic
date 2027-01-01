package com.tiritibambix.sharesonic.ui.player

import com.tiritibambix.sharesonic.data.api.models.EntryDto

// Shuffle and its undo, as new orders of the queue. The current track keeps its place, so
// the player never has to be interrupted. [wholeQueue] is for a queue that repeats: every
// other track is still to come, not only the ones below the current one.

/** [queue] with the tracks still to play in a random order. */
internal fun shuffledQueue(queue: List<EntryDto>, current: Int, wholeQueue: Boolean): List<EntryDto> {
    val played = queue.subList(0, current)
    val upcoming = queue.subList(current + 1, queue.size)
    if (!wholeQueue) return played + queue[current] + upcoming.shuffled()
    val others = (played + upcoming).shuffled()
    return others.take(current) + queue[current] + others.drop(current)
}

/**
 * [queue] with the tracks still to play back in the order of [original], a list of ids.
 * Tracks queued since the shuffle stay next when they were at the top ("Play next"), else
 * they go last. When the queue repeats, it goes on from the current track's own place.
 */
internal fun unshuffledQueue(
    queue: List<EntryDto>,
    current: Int,
    original: List<String>,
    wholeQueue: Boolean,
): List<EntryDto> {
    // The same song can be queued twice: each copy takes one of its places.
    val places = HashMap<String, ArrayDeque<Int>>()
    original.forEachIndexed { place, id -> places.getOrPut(id) { ArrayDeque() }.add(place) }
    val rank = queue.map { places[it.id]?.removeFirstOrNull() }
    fun inOrder(indices: List<Int>): List<Int> = indices.sortedBy { rank[it] ?: Int.MAX_VALUE }

    val order = if (wholeQueue) {
        val cycle = inOrder(queue.indices.toList())
        val start = cycle.indexOf(current) - current
        queue.indices.map { cycle[Math.floorMod(start + it, cycle.size)] }
    } else {
        val upcoming = (current + 1..queue.lastIndex).toList()
        val playNext = upcoming.takeWhile { rank[it] == null }
        (0..current).toList() + playNext + inOrder(upcoming.drop(playNext.size))
    }
    return order.map { queue[it] }
}
