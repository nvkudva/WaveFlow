package com.waveflow.app.format

import com.vboard.core.text.SpokenFormats

enum class AppTone {
    EMAIL,
    CHAT,
    NOTES,
    DEFAULT,
}

data class DictionaryEntry(
    val spoken: String,
    val written: String,
) {
    companion object {
        fun parse(line: String): DictionaryEntry? {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return null
            val arrowIdx = trimmed.indexOf("->")
            return if (arrowIdx > 0) {
                val left = trimmed.substring(0, arrowIdx).trim()
                val right = trimmed.substring(arrowIdx + 2).trim()
                if (left.isNotEmpty() && right.isNotEmpty()) DictionaryEntry(left, right) else null
            } else {
                DictionaryEntry(spoken = trimmed, written = trimmed)
            }
        }
    }

    fun serialize(): String = if (spoken.equals(written, ignoreCase = true)) written else "$spoken -> $written"
}

data class FormatOptions(
    val smartListsAndParagraphs: Boolean = true,
    val appAwareFormatting: Boolean = true,
    val dictionary: List<DictionaryEntry> = emptyList(),
    val snippets: List<DictionaryEntry> = emptyList(),
)

/**
 * Wispr Flow-style post-cleanup structural formatter:
 *  1. Personal dictionary exact/case replacements
 *  2. Auto-bulleted / numbered lists from natural speech ("first ... second ... third ...")
 *  3. Auto-paragraph breaks on long multi-topic dictation
 *  4. App-aware tone & layout (Email greeting/sign-off layout vs casual Chat vs Notes)
 */
object SmartFormatter {

    private val EMAIL_PACKAGES = setOf(
        "com.google.android.gm",
        "com.microsoft.office.outlook",
        "com.samsung.android.email.provider",
        "com.yahoo.mobile.client.android.mail",
        "me.proton.android.mail",
        "com.readdle.spark",
        "com.superhuman.mail",
    )

    private val CHAT_PACKAGES = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "com.Slack",
        "com.discord",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.instagram.android",
        "com.facebook.orca",
        "org.thoughtcrime.securesms",
    )

    private val NOTES_PACKAGES = setOf(
        "com.google.android.keep",
        "notion.id",
        "md.obsidian",
        "com.google.android.apps.docs",
        "com.samsung.android.app.notes",
        "com.evernote",
    )

    private val ORDINAL_MARKERS = listOf(
        Regex("""(?i)\b(?:first|firstly|number one|point one|item one)\b[:,]?\s+"""),
        Regex("""(?i)\b(?:second|secondly|number two|point two|item two)\b[:,]?\s+"""),
        Regex("""(?i)\b(?:third|thirdly|number three|point three|item three)\b[:,]?\s+"""),
        Regex("""(?i)\b(?:fourth|fourthly|number four|point four|item four)\b[:,]?\s+"""),
        Regex("""(?i)\b(?:fifth|fifthly|number five|point five|item five)\b[:,]?\s+"""),
    )

    private val BULLET_MARKER = Regex("""(?i)\b(?:bullet point|bullet|dash)\b[:,]?\s+""")

    private val STEP_NUMBER_MARKER = Regex("""(?i)\bstep\s+(\d+|one|two|three|four|five|six)\b[:,]?\s+""")

    private val SPOKEN_EMAIL = Regex(
        """(?i)\b([a-z0-9]+(?:\s+(?:dot|underscore|dash)\s+[a-z0-9]+)*)\s+at\s+([a-z0-9]+(?:\s+dot\s+[a-z0-9]+)*)\s+dot\s+(com|org|net|io|co|ai|edu|gov|in|uk|dev|app)\b""",
    )

    private val IMPLICIT_OPTIONS_INTRO = Regex(
        """(?i)(.+?\b(?:(?:two|three|four|five|six|2|3|4|5|6)\s+(?:options|items|steps|things|points|buttons|choices|ways|reasons|tasks|goals)|following\s+(?:options|items|steps|things|points|buttons|tasks|items)))\s*[:,]?\s+(.+)""",
    )

    private val IMPLICIT_PHRASE_LIST_INTRO = Regex(
        """(?i)(.+?\b(?:such as|including|action items|to-?do|steps are|reasons are|goals are|tasks are|features are|needs are))\s*[:,]?\s+(.+)""",
    )

    private val COLON_LIST_INTRO = Regex(
        """^([^:\n]{3,80}):\s+(.+)$""",
    )

    private val FOR_EXAMPLE_INTRO = Regex(
        """(?i)(.*?)\b(For example|For instance|Specifically)\b[,:]?\s+(.+)""",
        RegexOption.DOT_MATCHES_ALL,
    )

    private val PARAGRAPH_TRANSITIONS = Regex(
        """(?i)^(?:Also|On another note|Separately|Moving on|By the way|Anyway|Another thing|One more thing|In addition|Next|Finally|In summary|To summarize|However|Meanwhile)[,\s]""",
    )

    private val EMAIL_GREETING = Regex(
        """(?i)^((?:Hi|Hey|Hello|Dear)\s+[A-Z][a-zA-Z'-]+(?:\s+[A-Z][a-zA-Z'-]+)?)[,\s]+(.+)$""",
        RegexOption.DOT_MATCHES_ALL,
    )

    private val EMAIL_SIGNOFF = Regex(
        """(?i)(.+?[.!?])\s+((?:Thanks|Thank you|Best|Best regards|Kind regards|Regards|Cheers|Sincerely|Warm regards))[,\s]+([A-Z][a-zA-Z'-]+)\.?$""",
        RegexOption.DOT_MATCHES_ALL,
    )

    fun toneForPackage(packageName: String): AppTone = when (packageName) {
        in EMAIL_PACKAGES -> AppTone.EMAIL
        in CHAT_PACKAGES -> AppTone.CHAT
        in NOTES_PACKAGES -> AppTone.NOTES
        else -> AppTone.DEFAULT
    }

    fun format(
        text: String,
        packageName: String = "",
        options: FormatOptions = FormatOptions(),
    ): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return trimmed

        var result = trimmed
        if (options.snippets.isNotEmpty()) {
            result = applyDictionary(result, options.snippets)
        }
        if (options.dictionary.isNotEmpty()) {
            result = applyDictionary(result, options.dictionary)
        }
        if (options.smartListsAndParagraphs) {
            result = SpokenFormats.apply(result)
            result = formatSpokenEmails(result)
            result = formatSpokenNumbers(result)
            result = formatSpokenBullets(result)
            result = formatStepLists(result)
            result = formatOrdinalLists(result)
            result = formatImplicitLists(result)
            result = formatParagraphs(result)
        }
        if (options.appAwareFormatting) {
            result = applyAppTone(result, toneForPackage(packageName))
        }
        return result.trim()
    }

    fun applyDictionary(text: String, entries: List<DictionaryEntry>): String {
        var out = text
        for (entry in entries) {
            if (entry.spoken.isBlank()) continue
            val pattern = Regex("""(?i)\b${Regex.escape(entry.spoken)}\b""")
            out = pattern.replace(out, Regex.escapeReplacement(entry.written))
        }
        return out
    }

    fun formatSpokenBullets(text: String): String {
        val matches = BULLET_MARKER.findAll(text).toList()
        if (matches.size < 2) return text

        val leadIn = text.substring(0, matches.first().range.first).trim().trimEnd(',', ';')
        val items = matches.mapIndexed { idx, match ->
            val start = match.range.last + 1
            val end = if (idx + 1 < matches.size) matches[idx + 1].range.first else text.length
            cleanListItem(text.substring(start, end))
        }.filter { it.isNotEmpty() }

        if (items.size < 2) return text

        return buildString {
            if (leadIn.isNotEmpty()) {
                append(ensureLeadInColon(leadIn))
                append("\n")
            }
            items.forEachIndexed { idx, item ->
                if (idx > 0) append("\n")
                append("- ")
                append(item)
            }
        }
    }

    fun formatOrdinalLists(text: String): String {
        val found = mutableListOf<MatchResult>()
        var searchFrom = 0
        for (marker in ORDINAL_MARKERS) {
            val match = marker.find(text, searchFrom) ?: break
            found.add(match)
            searchFrom = match.range.last + 1
        }
        if (found.size < 2) return text

        val leadIn = text.substring(0, found.first().range.first).trim().trimEnd(',', ';')
        val items = found.mapIndexed { idx, match ->
            val start = match.range.last + 1
            val end = if (idx + 1 < found.size) found[idx + 1].range.first else text.length
            cleanListItem(text.substring(start, end))
        }.filter { it.isNotEmpty() }

        if (items.size < 2) return text

        return buildString {
            if (leadIn.isNotEmpty()) {
                append(ensureLeadInColon(leadIn))
                append("\n")
            }
            items.forEachIndexed { idx, item ->
                if (idx > 0) append("\n")
                append("${idx + 1}. ")
                append(item)
            }
        }
    }

    fun formatSpokenEmails(text: String): String {
        return SPOKEN_EMAIL.replace(text) { m ->
            val local = m.groupValues[1]
                .replace(Regex("""(?i)\s+dot\s+"""), ".")
                .replace(Regex("""(?i)\s+underscore\s+"""), "_")
                .replace(Regex("""(?i)\s+dash\s+"""), "-")
                .lowercase()
            val domain = m.groupValues[2]
                .replace(Regex("""(?i)\s+dot\s+"""), ".")
                .lowercase()
            val tld = m.groupValues[3].lowercase()
            "$local@$domain.$tld"
        }
    }

    fun formatSpokenNumbers(text: String): String = SpokenNumberFormatter.format(text)

    fun formatStepLists(text: String): String {
        val matches = STEP_NUMBER_MARKER.findAll(text).toList()
        if (matches.size < 2) return text

        val leadIn = text.substring(0, matches.first().range.first).trim().trimEnd(',', ';')
        val items = matches.mapIndexed { idx, match ->
            val start = match.range.last + 1
            val end = if (idx + 1 < matches.size) matches[idx + 1].range.first else text.length
            cleanListItem(text.substring(start, end))
        }.filter { it.isNotEmpty() }

        if (items.size < 2) return text

        return buildString {
            if (leadIn.isNotEmpty()) {
                append(ensureLeadInColon(leadIn))
                append("\n")
            }
            items.forEachIndexed { idx, item ->
                if (idx > 0) append("\n")
                append("${idx + 1}. ")
                append(item)
            }
        }
    }

    /**
     * Wispr Flow-style implicit bullet formatting without explicit "bullet" commands:
     *  - Enumerated options/items: "...give three options: Call Now, WhatsApp, and Email button."
     *  - Phrase/colon lists: "Action items: fix login, update docs, and ship build."
     *  - Parallel examples: "...For example, the call button should.... The WhatsApp button should...."
     */
    fun formatImplicitLists(text: String): String {
        val paragraphs = text.split("\n\n")
        return paragraphs.joinToString("\n\n") { block ->
            if (block.lines().any { it.trimStart().startsWith("- ") || it.trimStart().matches(Regex("^\\d+\\.\\s+.*")) }) {
                block
            } else {
                var out = formatImplicitOptionsSentence(block)
                out = formatPhraseOrColonList(out)
                out = formatForExampleList(out)
                out
            }
        }
    }

    private fun formatPhraseOrColonList(block: String): String {
        if (block.contains("\n- ")) return block
        val sentences = splitSentences(block)
        if (sentences.isEmpty()) return block
        var changed = false
        val formatted = sentences.map { sentence ->
            val match = IMPLICIT_PHRASE_LIST_INTRO.find(sentence) ?: COLON_LIST_INTRO.find(sentence)
                ?: return@map sentence
            val leadIn = match.groupValues[1].trim()
            val tail = match.groupValues[2].trim().trimEnd('.')
            val rawItems = tail
                .split(Regex("""\s*,\s*and\s+|\s*,\s+|\s+and\s+""", RegexOption.IGNORE_CASE))
                .map { cleanListItem(it) }
                .filter { it.isNotEmpty() }
            // Require at least 3 items for uncounted intros so normal prose ("such as X and Y") stays inline.
            if (rawItems.size in 3..7 && rawItems.all { it.length <= 60 }) {
                changed = true
                buildString {
                    append(ensureLeadInColon(leadIn))
                    rawItems.forEach { item ->
                        append("\n- ")
                        append(item)
                    }
                }
            } else {
                sentence
            }
        }
        return if (!changed) block else formatted.joinToString("\n\n")
    }

    private fun formatImplicitOptionsSentence(block: String): String {
        val sentences = splitSentences(block)
        if (sentences.isEmpty()) return block
        var changed = false
        val formatted = sentences.map { sentence ->
            val match = IMPLICIT_OPTIONS_INTRO.find(sentence) ?: return@map sentence
            val leadIn = match.groupValues[1].trim()
            val tail = match.groupValues[2].trim().trimEnd('.')
            val rawItems = tail
                .split(Regex("""\s*,\s*and\s+|\s*,\s+|\s+and\s+""", RegexOption.IGNORE_CASE))
                .map { cleanListItem(it) }
                .filter { it.isNotEmpty() }
            if (rawItems.size in 2..6 && rawItems.all { it.length <= 60 }) {
                changed = true
                buildString {
                    append(ensureLeadInColon(leadIn))
                    rawItems.forEach { item ->
                        append("\n- ")
                        append(item)
                    }
                }
            } else {
                sentence
            }
        }
        return if (!changed) block else formatted.joinToString("\n\n")
    }

    private fun formatForExampleList(block: String): String {
        val match = FOR_EXAMPLE_INTRO.find(block) ?: return block
        val before = match.groupValues[1].trim()
        val marker = capitalizeFirst(match.groupValues[2].trim().lowercase())
        val after = match.groupValues[3].trim()
        val afterSentences = splitSentences(after)
        if (afterSentences.size < 2) return block

        // Keep any trailing closing sentence (e.g. "Let me know what you think...") outside the bullets.
        val closingHints = Regex("""(?i)^(?:Let me know|Please let me|Tell me|What do you think|Thoughts\?)""")
        val lastIsClosing = afterSentences.size >= 3 && closingHints.containsMatchIn(afterSentences.last())
        val bulletSentences = if (lastIsClosing) afterSentences.dropLast(1) else afterSentences
        val closingSentence = if (lastIsClosing) afterSentences.last() else null

        if (bulletSentences.size < 2) return block

        return buildString {
            if (before.isNotEmpty()) {
                append(before)
                append(" ")
            }
            append(marker)
            append(":")
            bulletSentences.forEach { item ->
                append("\n- ")
                append(capitalizeFirst(item.trim()))
            }
            if (closingSentence != null) {
                append("\n\n")
                append(closingSentence)
            }
        }
    }

    fun formatParagraphs(text: String): String {
        // Don't re-paragraph text that already has intentional line breaks or lists.
        if (text.contains('\n') || text.length < 120) return text

        val sentences = splitSentences(text)
        if (sentences.size < 3) return text

        val paragraphs = mutableListOf<MutableList<String>>()
        var current = mutableListOf<String>()
        for (sentence in sentences) {
            val startsNewTopic = current.isNotEmpty() && PARAGRAPH_TRANSITIONS.containsMatchIn(sentence)
            val currentTooLong = current.size >= 3 && current.sumOf { it.length } >= 180
            if (startsNewTopic || currentTooLong) {
                paragraphs.add(current)
                current = mutableListOf(sentence)
            } else {
                current.add(sentence)
            }
        }
        if (current.isNotEmpty()) paragraphs.add(current)

        return if (paragraphs.size <= 1) {
            text
        } else {
            paragraphs.joinToString("\n\n") { it.joinToString(" ") }
        }
    }

    fun applyAppTone(text: String, tone: AppTone): String = when (tone) {
        AppTone.EMAIL -> formatEmail(text)
        AppTone.CHAT -> formatChat(text)
        AppTone.NOTES, AppTone.DEFAULT -> text
    }

    private fun formatEmail(text: String): String {
        var out = text
        val greetingMatch = EMAIL_GREETING.find(out)
        if (greetingMatch != null) {
            val greeting = greetingMatch.groupValues[1].trim()
            val body = greetingMatch.groupValues[2].trim()
            if (body.isNotEmpty() && !body.startsWith("\n")) {
                out = "$greeting,\n\n${capitalizeFirst(body)}"
            }
        }
        val signoffMatch = EMAIL_SIGNOFF.find(out)
        if (signoffMatch != null) {
            val body = signoffMatch.groupValues[1].trim()
            val closing = capitalizeFirst(signoffMatch.groupValues[2].trim())
            val name = signoffMatch.groupValues[3].trim()
            out = "$body\n\n$closing,\n$name"
        }
        return out
    }

    private fun formatChat(text: String): String {
        if (text.contains('\n')) return text
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        // In casual chat apps, drop the trailing period on short single-sentence replies.
        val sentenceEnders = text.count { it == '.' || it == '!' || it == '?' }
        if (words.size <= 8 && sentenceEnders == 1 && text.endsWith('.') && !text.endsWith("...")) {
            return text.dropLast(1)
        }
        return text
    }

    private fun cleanListItem(raw: String): String {
        val stripped = raw.trim()
            .removePrefix("and ")
            .removePrefix("And ")
            .trim()
            .trimEnd(',', ';', '.')
            .trim()
        return capitalizeFirst(stripped)
    }

    private fun ensureLeadInColon(leadIn: String): String {
        val base = leadIn.trimEnd('.', ':', ';', ',')
        return if (base.isEmpty()) "" else "$base:"
    }

    private fun capitalizeFirst(s: String): String {
        if (s.isEmpty()) return s
        return s[0].uppercaseChar() + s.substring(1)
    }

    private fun splitSentences(text: String): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if ((c == '.' || c == '!' || c == '?') &&
                (i + 1 == text.length || text[i + 1].isWhitespace())
            ) {
                val sentence = text.substring(start, i + 1).trim()
                if (sentence.isNotEmpty()) result.add(sentence)
                i++
                while (i < text.length && text[i].isWhitespace()) i++
                start = i
            } else {
                i++
            }
        }
        if (start < text.length) {
            val tail = text.substring(start).trim()
            if (tail.isNotEmpty()) result.add(tail)
        }
        return result
    }
}
