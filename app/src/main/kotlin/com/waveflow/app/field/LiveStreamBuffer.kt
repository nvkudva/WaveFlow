package com.waveflow.app.field

import com.vboard.core.text.CommitPlanner

/**
 * Tracks a live dictation stream anchored inside a text field so that:
 *  - partial speech updates replace only the live streaming span;
 *  - committed utterances lock in cleanly with smart spacing;
 *  - late LLM refinements verify the committed substring still exists at its
 *    recorded offset before replacing it (never clobbering later user edits).
 */
class LiveStreamBuffer {

    data class TextSnapshot(
        val text: String,
        val cursor: Int,
    )

    private data class CommittedSpan(
        val start: Int,
        val text: String,
    )

    private var prefix: String = ""
    private var livePartial: String = ""
    private var suffix: String = ""
    private val committedSpans = LinkedHashMap<Int, CommittedSpan>()
    private var lastCommittedIndex: Int? = null

    fun anchor(fullText: String, selectionStart: Int, selectionEnd: Int) {
        val safeStart = selectionStart.coerceIn(0, fullText.length)
        val safeEnd = selectionEnd.coerceIn(safeStart, fullText.length)
        prefix = fullText.substring(0, safeStart)
        livePartial = ""
        suffix = fullText.substring(safeEnd)
        committedSpans.clear()
        lastCommittedIndex = null
    }

    fun hasActivePartial(): Boolean = livePartial.isNotEmpty()

    fun clearPartial(): TextSnapshot {
        livePartial = ""
        return currentSnapshot()
    }

    fun precedingText(): String = prefix

    fun currentSnapshot(): TextSnapshot {
        val separatorBeforeSuffix = if (
            suffix.isNotEmpty() &&
            !suffix.first().isWhitespace() &&
            suffix.first() !in setOf('.', ',', '!', '?', ';', ':', ')', ']', '"', '\'') &&
            (livePartial.isNotEmpty() || prefix.isNotEmpty()) &&
            !(livePartial.lastOrNull() ?: prefix.lastOrNull() ?: ' ').isWhitespace()
        ) {
            " "
        } else {
            ""
        }
        val combined = buildString(prefix.length + livePartial.length + separatorBeforeSuffix.length + suffix.length) {
            append(prefix)
            append(livePartial)
            append(separatorBeforeSuffix)
            append(suffix)
        }
        return TextSnapshot(text = combined, cursor = prefix.length + livePartial.length)
    }

    fun updatePartial(partial: String): TextSnapshot {
        val trimmed = partial.trim()
        livePartial = if (trimmed.isEmpty()) {
            ""
        } else {
            CommitPlanner.joinForInsertion(prefix, trimmed)
        }
        return currentSnapshot()
    }

    fun commitUtterance(index: Int, finalText: String): TextSnapshot {
        livePartial = ""
        val trimmed = finalText.trim()
        if (trimmed.isEmpty()) return currentSnapshot()

        val joined = CommitPlanner.joinForInsertion(prefix, trimmed)
        val startOffset = prefix.length
        prefix += joined
        committedSpans[index] = CommittedSpan(start = startOffset, text = joined)
        lastCommittedIndex = index
        return currentSnapshot()
    }

    /**
     * Safely replaces a previously committed utterance in [currentFieldText]
     * only if the exact committed text is still intact at its recorded offset.
     * Returns null if the user already modified that region.
     */
    fun replaceUtterance(index: Int, newText: String, currentFieldText: String): TextSnapshot? {
        val span = committedSpans[index] ?: return null
        val trimmed = newText.trim()
        if (trimmed.isEmpty()) return null

        val end = span.start + span.text.length
        if (span.start < 0 || end > currentFieldText.length) return null
        val actual = currentFieldText.substring(span.start, end)
        if (actual != span.text) return null

        val precedingBeforeSpan = currentFieldText.substring(0, span.start)
        val replacement = CommitPlanner.joinForInsertion(precedingBeforeSpan, trimmed)
        val updatedText = currentFieldText.substring(0, span.start) +
            replacement +
            currentFieldText.substring(end)

        val delta = replacement.length - span.text.length
        committedSpans[index] = CommittedSpan(start = span.start, text = replacement)

        // Shift offsets of any spans recorded after this one.
        for ((otherIdx, otherSpan) in committedSpans.entries.toList()) {
            if (otherIdx != index && otherSpan.start >= end) {
                committedSpans[otherIdx] = otherSpan.copy(start = otherSpan.start + delta)
            }
        }

        // Keep internal prefix/suffix synchronized if the field still aligns.
        if (prefix.length >= end && prefix.substring(span.start, end) == span.text) {
            prefix = prefix.substring(0, span.start) + replacement + prefix.substring(end)
        }

        val newCursor = (span.start + replacement.length).coerceIn(0, updatedText.length)
        return TextSnapshot(text = updatedText, cursor = newCursor)
    }

    fun deleteLastUtterance(currentFieldText: String): TextSnapshot? {
        val index = lastCommittedIndex ?: return null
        val span = committedSpans.remove(index) ?: return null
        lastCommittedIndex = committedSpans.keys.lastOrNull()

        val end = span.start + span.text.length
        if (span.start < 0 || end > currentFieldText.length) return null
        if (currentFieldText.substring(span.start, end) != span.text) return null

        val updatedText = currentFieldText.substring(0, span.start) + currentFieldText.substring(end)
        if (prefix.length >= end && prefix.substring(span.start, end) == span.text) {
            prefix = prefix.substring(0, span.start) + prefix.substring(end)
        }
        return TextSnapshot(text = updatedText, cursor = span.start.coerceIn(0, updatedText.length))
    }

    fun reset() {
        prefix = ""
        livePartial = ""
        suffix = ""
        committedSpans.clear()
        lastCommittedIndex = null
    }
}
