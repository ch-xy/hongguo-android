// SPDX-License-Identifier: GPL-3.0-only
package com.hongguo.android

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Sequential prefetch queue for TV home playback. Keeps at most the next two prepared sources so
 * auto-advance and manual next/previous can start immediately while the user is watching.
 */
internal class HomePlaybackPreloads(
    private val scope: CoroutineScope,
    private val prepare: suspend (DramaCard, String) -> Pair<DramaDetail, PreparedVideo>,
    private val release: (PreparedVideo) -> Unit,
    private val warm: (suspend (PreparedVideo) -> Unit)? = null,
) {
    private class Slot(val card: DramaCard, val quality: String) {
        val result = CompletableDeferred<Pair<DramaDetail, PreparedVideo>?>()
        var cached: Pair<DramaDetail, PreparedVideo>? = null
        var claimed = false
        var dropped = false
    }

    private val slots = LinkedHashMap<Pair<String, String>, Slot>()
    private val jobs = mutableSetOf<Job>()
    private var generation = 0

    /** Prefetch [cards] in order, keeping an entry for [keepCardId] in case its consumer is still taking it. */
    fun prefetch(cards: List<DramaCard>, keepCardId: String?, quality: String) {
        generation++
        val targets = cards.distinctBy { it.id }.take(2)
        val wanted = targets.map { it.id to quality }.toSet()
        val keepKey = keepCardId?.let { it to quality }
        val iterator = slots.entries.iterator()
        while (iterator.hasNext()) {
            val (key, slot) = iterator.next()
            if (key !in wanted && key != keepKey) {
                iterator.remove()
                drop(slot)
            }
        }
        val myGeneration = generation
        val job = scope.launch {
            for (card in targets) {
                if (myGeneration != generation) break
                val key = card.id to quality
                val existing = slots[key]
                if (existing != null && !existing.dropped) continue
                val slot = Slot(card, quality)
                slots[key] = slot
                val prepared = try {
                    prepare(card, quality)
                } catch (cancelled: CancellationException) {
                    slot.result.complete(null)
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                when {
                    slot.claimed -> {
                        if (slot.dropped) {
                            prepared?.second?.let(release)
                            slot.result.complete(null)
                        } else {
                            slot.cached = prepared
                            slot.result.complete(prepared)
                        }
                    }
                    slot.dropped || slots[key] !== slot -> {
                        prepared?.second?.let(release)
                        slot.result.complete(null)
                    }
                    prepared == null -> {
                        slots.remove(key)
                        slot.result.complete(null)
                    }
                    else -> {
                        slot.cached = prepared
                        slot.result.complete(prepared)
                        warm?.let { warmVideo ->
                            scope.launch { runCatching { warmVideo(prepared.second) } }
                        }
                    }
                }
            }
        }
        jobs += job
        job.invokeOnCompletion { jobs.remove(job) }
    }

    /** Takes ownership of a cached or still-prefetching card; returns null when it is not in the queue. */
    suspend fun take(cardId: String, quality: String): Pair<DramaDetail, PreparedVideo>? {
        val slot = slots.remove(cardId to quality) ?: return null
        slot.claimed = true
        return try {
            slot.result.await()
        } catch (cancelled: CancellationException) {
            if (slot.result.isCompleted) {
                slot.cached?.second?.let(release)
            } else {
                slot.dropped = true
            }
            throw cancelled
        }
    }

    fun clear() {
        generation++
        jobs.toList().forEach { it.cancel() }
        jobs.clear()
        val values = slots.values.toList()
        slots.clear()
        values.forEach(::drop)
    }

    private fun drop(slot: Slot) {
        slot.dropped = true
        if (!slot.claimed) {
            slot.cached?.second?.let(release)
            slot.cached = null
        }
        if (!slot.result.isCompleted) slot.result.complete(null)
    }
}
