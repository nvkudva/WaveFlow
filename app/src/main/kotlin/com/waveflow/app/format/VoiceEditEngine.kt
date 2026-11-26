package com.waveflow.app.format

enum class VoiceEditCommand {
    SEND,
    SEARCH,
    NEW_LINE,
    NEW_PARAGRAPH,
    STOP_LISTENING,
    UNDO,
    SCRATCH_LAST_WORD,
    SCRATCH_PHRASE,
    SCRATCH_THAT,
    CLEAR_ALL,
    BOLD,
    ITALIC,
    HIGHLIGHT,
    QUOTE,
    BULLET_LIST,
    NUMBERED_LIST,
    TITLE_CASE,
    UPPERCASE,
    LOWERCASE,
    SHORTER,
    FORMAL,
    CASUAL,
}

data class ParsedVoiceCommand(
    val command: VoiceEditCommand,
    val argument: String? = null,
)

data class VoiceEditResult(
    val text: String,
    val cursor: Int,
    val statusBanner: String,
)

/**
 * Wake-word gated ("Flow, ...") spoken action and formatting command parser.
 * Requiring the "Flow" prefix eliminates accidental triggers during normal dictation.
 */
object VoiceEditEngine {

    private val WAKE_PREFIX = Regex("""(?i)^(?:hey\s+|ok(?:ay)?\s+)?(?:flow|flo|wave\s*flow)\b[.,:;\-\s]+(.+)$""")
    private val PARTIAL_WAKE_PREFIX = Regex("""(?i)^(?:hey\s+|ok(?:ay)?\s+)?(?:flow|flo|wave\s*flow)(?:\b|[.,:;\-\s]|$)""")

    private val SMALL_TITLE_WORDS = setOf(
        "a", "an", "and", "as", "at", "but", "by", "for", "in", "nor", "of", "on", "or", "the", "to", "up",
    )

    private val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
    private val CODE_STYLE_PACKAGES = setOf("com.Slack", "com.discord", "com.openai.chatgpt", "com.anthropic.claude")

    fun looksLikeCommandPrefix(partial: String): Boolean {
        val trimmed = partial.trim()
        if (trimmed.isEmpty()) return false
        return PARTIAL_WAKE_PREFIX.containsMatchIn(trimmed)
    }

    fun detectCommand(spoken: String): ParsedVoiceCommand? {
        val trimmed = spoken.trim()
        val match = WAKE_PREFIX.find(trimmed) ?: return null
        val body = match.groupValues[1].trim().trimEnd('.', '!', '?').trim()
        if (body.isEmpty()) return null
        val norm = body.lowercase()

        exactCommand(norm)?.let { return ParsedVoiceCommand(it) }

        extractArgument(body, listOf("bold", "make bold"))?.let {
            return ParsedVoiceCommand(VoiceEditCommand.BOLD, it)
        }
        extractArgument(body, listOf("italicize", "italic"))?.let {
            return ParsedVoiceCommand(VoiceEditCommand.ITALIC, it)
        }
        extractArgument(body, listOf("highlight"))?.let {
            return ParsedVoiceCommand(VoiceEditCommand.HIGHLIGHT, it)
        }
        extractArgument(body, listOf("scratch", "delete", "remove"))?.let {
            return ParsedVoiceCommand(VoiceEditCommand.SCRATCH_PHRASE, it)
        }
        return null
    }

    private fun exactCommand(norm: String): VoiceEditCommand? = when (norm) {
        "send", "send this", "send it", "send message", "submit" -> VoiceEditCommand.SEND
        "search", "search this", "search it" -> VoiceEditCommand.SEARCH
        "new line", "next line" -> VoiceEditCommand.NEW_LINE
        "new paragraph", "next paragraph" -> VoiceEditCommand.NEW_PARAGRAPH
        "stop", "stop listening", "pause", "sleep" -> VoiceEditCommand.STOP_LISTENING
        "undo", "undo that" -> VoiceEditCommand.UNDO
        "scratch last word", "delete last word", "remove last word", "scratch this word", "delete this word" ->
            VoiceEditCommand.SCRATCH_LAST_WORD
        "scratch that", "delete that", "scratch last sentence", "delete last sentence" ->
            VoiceEditCommand.SCRATCH_THAT
        "clear all", "delete all", "clear everything" -> VoiceEditCommand.CLEAR_ALL
        "bold", "bold that", "bold this", "make it bold", "make that bold" -> VoiceEditCommand.BOLD
        "italic", "italicize", "italicize that", "italicize this", "make it italic", "make that italic" ->
            VoiceEditCommand.ITALIC
        "highlight", "highlight that", "highlight this" -> VoiceEditCommand.HIGHLIGHT
        "quote", "quote that", "quote this" -> VoiceEditCommand.QUOTE
        "turn that into bullet points", "make that bullet points", "bullet that", "make that a bullet list" ->
            VoiceEditCommand.BULLET_LIST
        "turn that into a numbered list", "number that", "make that a numbered list" ->
            VoiceEditCommand.NUMBERED_LIST
        "make that title case", "title case that" -> VoiceEditCommand.TITLE_CASE
        "make that uppercase", "uppercase that", "all caps that" -> VoiceEditCommand.UPPERCASE
        "make that lowercase", "lowercase that" -> VoiceEditCommand.LOWERCASE
        "make that shorter", "make it shorter", "shorten that", "summarize that" -> VoiceEditCommand.SHORTER
        "make that formal", "make it formal", "make it professional" -> VoiceEditCommand.FORMAL
        "make that casual", "make it casual", "make it friendly" -> VoiceEditCommand.CASUAL
        else -> null
    }

    private fun extractArgument(body: String, verbs: List<String>): String? {
        val lower = body.lowercase()
        for (verb in verbs) {
            val prefix = "$verb "
            if (lower.startsWith(prefix)) {
                val arg = body.substring(prefix.length).trim()
                if (arg.isNotEmpty() && arg.lowercase() !in setOf("it", "that", "this", "the", "word")) {
                    return arg
                }
            }
        }
        return null
    }

    fun applyEdit(
        parsed: ParsedVoiceCommand,
        text: String,
        selectionStart: Int = text.length,
        selectionEnd: Int = text.length,
        packageName: String = "",
    ): VoiceEditResult? {
        val safeStart = selectionStart.coerceIn(0, text.length)
        val safeEnd = selectionEnd.coerceIn(safeStart, text.length)

        return when (parsed.command) {
            VoiceEditCommand.NEW_LINE -> {
                val updated = text.substring(0, safeStart) + "\n" + text.substring(safeEnd)
                VoiceEditResult(updated, safeStart + 1, "Inserted new line")
            }
            VoiceEditCommand.NEW_PARAGRAPH -> {
                val updated = text.substring(0, safeStart) + "\n\n" + text.substring(safeEnd)
                VoiceEditResult(updated, safeStart + 2, "Inserted new paragraph")
            }
            VoiceEditCommand.CLEAR_ALL -> {
                if (text.isEmpty()) return null
                VoiceEditResult("", 0, "Cleared text")
            }
            VoiceEditCommand.SCRATCH_LAST_WORD -> scratchLastWord(text, safeStart, safeEnd)
            VoiceEditCommand.SCRATCH_PHRASE -> {
                val arg = parsed.argument ?: return null
                scratchPhrase(text, arg)
            }
            VoiceEditCommand.BOLD -> {
                val marker = if (packageName in WHATSAPP_PACKAGES || packageName == "com.Slack") "*" else "**"
                wrapTarget(text, safeStart, safeEnd, parsed.argument, marker, marker, "Bolded text")
            }
            VoiceEditCommand.ITALIC -> {
                val marker = if (packageName in WHATSAPP_PACKAGES) "_" else "*"
                wrapTarget(text, safeStart, safeEnd, parsed.argument, marker, marker, "Italicized text")
            }
            VoiceEditCommand.HIGHLIGHT -> {
                val marker = if (packageName in CODE_STYLE_PACKAGES || packageName in WHATSAPP_PACKAGES) "`" else "=="
                wrapTarget(text, safeStart, safeEnd, parsed.argument, marker, marker, "Highlighted text")
            }
            VoiceEditCommand.QUOTE -> {
                wrapTarget(text, safeStart, safeEnd, parsed.argument, "\"", "\"", "Quoted text")
            }
            VoiceEditCommand.BULLET_LIST,
            VoiceEditCommand.NUMBERED_LIST,
            VoiceEditCommand.TITLE_CASE,
            VoiceEditCommand.UPPERCASE,
            VoiceEditCommand.LOWERCASE,
            VoiceEditCommand.SHORTER,
            VoiceEditCommand.FORMAL,
            VoiceEditCommand.CASUAL,
            -> {
                val transformed = applyDeterministic(parsed.command, text)
                if (transformed == text) null else VoiceEditResult(transformed, transformed.length, "Applied voice edit")
            }
            VoiceEditCommand.SCRATCH_THAT,
            VoiceEditCommand.SEND,
            VoiceEditCommand.SEARCH,
            VoiceEditCommand.STOP_LISTENING,
            VoiceEditCommand.UNDO,
            -> null
        }
    }

    fun applyDeterministic(command: VoiceEditCommand, text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return trimmed
        return when (command) {
            VoiceEditCommand.BULLET_LIST -> toList(trimmed, numbered = false)
            VoiceEditCommand.NUMBERED_LIST -> toList(trimmed, numbered = true)
            VoiceEditCommand.TITLE_CASE -> toTitleCase(trimmed)
            VoiceEditCommand.UPPERCASE -> trimmed.uppercase()
            VoiceEditCommand.LOWERCASE -> trimmed.lowercase()
            VoiceEditCommand.SHORTER -> shorten(trimmed)
            VoiceEditCommand.FORMAL -> formalize(trimmed)
            VoiceEditCommand.CASUAL -> casualize(trimmed)
            VoiceEditCommand.SCRATCH_THAT, VoiceEditCommand.CLEAR_ALL -> ""
            else -> text
        }
    }

    private fun scratchLastWord(text: String, selStart: Int, selEnd: Int): VoiceEditResult? {
        if (text.isEmpty()) return null
        if (selEnd > selStart) {
            val updated = (text.substring(0, selStart) + text.substring(selEnd)).replace(Regex(" {2,}"), " ")
            return VoiceEditResult(updated, selStart.coerceIn(0, updated.length), "Removed selection")
        }
        val before = text.substring(0, selStart)
        val after = text.substring(selStart)
        val trimmedBefore = before.trimEnd()
        if (trimmedBefore.isEmpty()) return null
        val lastSpace = trimmedBefore.lastIndexOfAny(charArrayOf(' ', '\n', '\t'))
        val newBefore = if (lastSpace < 0) "" else trimmedBefore.substring(0, lastSpace + 1).trimEnd(' ')
        val separator = if (newBefore.isNotEmpty() && after.isNotEmpty() && !after.first().isWhitespace()) " " else ""
        val updated = newBefore + separator + after
        return VoiceEditResult(updated, newBefore.length.coerceIn(0, updated.length), "Removed last word")
    }

    private fun scratchPhrase(text: String, phrase: String): VoiceEditResult? {
        val pattern = Regex("""(?i)\b${Regex.escape(phrase)}\b""")
        val lastMatch = pattern.findAll(text).lastOrNull() ?: return null
        val before = text.substring(0, lastMatch.range.first).trimEnd(' ')
        val after = text.substring(lastMatch.range.last + 1).trimStart(' ')
        val join = if (before.isNotEmpty() && after.isNotEmpty() && after.first() !in setOf('.', ',', '!', '?')) " " else ""
        val updated = before + join + after
        return VoiceEditResult(updated, before.length.coerceIn(0, updated.length), "Removed \"$phrase\"")
    }

    private fun wrapTarget(
        text: String,
        selStart: Int,
        selEnd: Int,
        argument: String?,
        open: String,
        close: String,
        banner: String,
    ): VoiceEditResult? {
        if (text.isBlank()) return null

        // 1. Targeted word/phrase argument ("Flow, bold tomorrow")
        if (argument != null) {
            val pattern = Regex("""(?i)\b${Regex.escape(argument)}\b""")
            val match = pattern.findAll(text).lastOrNull() ?: return null
            val target = text.substring(match.range.first, match.range.last + 1)
            val updated = text.substring(0, match.range.first) + open + target + close + text.substring(match.range.last + 1)
            val newCursor = match.range.first + open.length + target.length + close.length
            return VoiceEditResult(updated, newCursor, banner)
        }

        // 2. Active user selection ("Flow, make it bold" with text highlighted)
        if (selEnd > selStart) {
            val selected = text.substring(selStart, selEnd)
            val updated = text.substring(0, selStart) + open + selected + close + text.substring(selEnd)
            val newCursor = selStart + open.length + selected.length + close.length
            return VoiceEditResult(updated, newCursor, banner)
        }

        // 3. Fallback: last sentence/clause before cursor
        val before = text.substring(0, selStart)
        val after = text.substring(selStart)
        val trimmedBefore = before.trimEnd()
        if (trimmedBefore.isEmpty()) return null
        val trailingSpaces = before.substring(trimmedBefore.length)
        val boundary = findLastSentenceStart(trimmedBefore)
        val head = trimmedBefore.substring(0, boundary)
        val chunk = trimmedBefore.substring(boundary).trim()
        if (chunk.isEmpty()) return null
        val updated = head + open + chunk + close + trailingSpaces + after
        val newCursor = (head.length + open.length + chunk.length + close.length + trailingSpaces.length)
            .coerceIn(0, updated.length)
        return VoiceEditResult(updated, newCursor, banner)
    }

    private fun findLastSentenceStart(text: String): Int {
        for (i in text.length - 2 downTo 0) {
            val c = text[i]
            if (c == '\n') return i + 1
            if ((c == '.' || c == '!' || c == '?') && text[i + 1].isWhitespace()) {
                var start = i + 1
                while (start < text.length && text[start] == ' ') start++
                return start
            }
        }
        return 0
    }

    private fun toList(text: String, numbered: Boolean): String {
        val parts = text
            .split(Regex("""(?:\n+|(?<=[.!?])\s+|,\s+and\s+|,\s+)"""))
            .map { it.trim().removePrefix("- ").replace(Regex("""^\d+\.\s*"""), "").trimEnd('.', ';') }
            .filter { it.isNotEmpty() }
        if (parts.isEmpty()) return text
        return parts.mapIndexed { idx, item ->
            val cap = item.replaceFirstChar { it.uppercaseChar() }
            if (numbered) "${idx + 1}. $cap" else "- $cap"
        }.joinToString("\n")
    }

    private fun toTitleCase(text: String): String {
        val words = text.split(Regex("\\s+"))
        return words.mapIndexed { idx, w ->
            val lower = w.lowercase()
            if (idx > 0 && idx < words.lastIndex && lower in SMALL_TITLE_WORDS) {
                lower
            } else {
                lower.replaceFirstChar { it.uppercaseChar() }
            }
        }.joinToString(" ")
    }

    private fun shorten(text: String): String {
        val fillers = Regex(
            """(?i)\b(?:basically|actually|really|very|just|kind of|sort of|in order to|literally|honestly)\b\s*""",
        )
        return fillers.replace(text, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
            .replaceFirstChar { it.uppercaseChar() }
    }

    private fun formalize(text: String): String {
        val replacements = listOf(
            Regex("""(?i)\bhey\b""") to "Hello",
            Regex("""(?i)\bhi\b""") to "Hello",
            Regex("""(?i)\bthanks\b""") to "Thank you",
            Regex("""(?i)\bthx\b""") to "Thank you",
            Regex("""(?i)\bgonna\b""") to "going to",
            Regex("""(?i)\bwanna\b""") to "want to",
            Regex("""(?i)\bcan't\b""") to "cannot",
            Regex("""(?i)\bwon't\b""") to "will not",
            Regex("""(?i)\bdon't\b""") to "do not",
        )
        var out = text
        for ((pat, rep) in replacements) {
            out = pat.replace(out, rep)
        }
        return out.trim().let { if (it.endsWith(".") || it.endsWith("!") || it.endsWith("?")) it else "$it." }
    }

    private fun casualize(text: String): String {
        var out = text
            .replace(Regex("""(?i)\bHello\b"""), "Hey")
            .replace(Regex("""(?i)\bThank you\b"""), "Thanks")
            .replace(Regex("""(?i)\bcannot\b"""), "can't")
            .replace(Regex("""(?i)\bdo not\b"""), "don't")
            .trim()
        if (out.endsWith(".") && !out.endsWith("...") && out.count { it == '.' } == 1) {
            out = out.dropLast(1)
        }
        return out
    }
}
