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

    private val WORD_OR_SEP = Regex("""[A-Za-z]+|[^A-Za-z]+""")

    private val NUMBER_UNITS = mapOf(
        "zero" to 0L, "one" to 1L, "two" to 2L, "three" to 3L, "four" to 4L,
        "five" to 5L, "six" to 6L, "seven" to 7L, "eight" to 8L, "nine" to 9L,
    )

    private val NUMBER_TEENS = mapOf(
        "ten" to 10L, "eleven" to 11L, "twelve" to 12L, "thirteen" to 13L,
        "fourteen" to 14L, "fifteen" to 15L, "sixteen" to 16L, "seventeen" to 17L,
        "eighteen" to 18L, "nineteen" to 19L,
    )

    private val NUMBER_TENS = mapOf(
        "twenty" to 20L, "thirty" to 30L, "forty" to 40L, "fifty" to 50L,
        "sixty" to 60L, "seventy" to 70L, "eighty" to 80L, "ninety" to 90L,
    )

    private val SCALE_WORDS = setOf("hundred", "thousand", "million")
    private val NUMBER_START_WORDS = NUMBER_UNITS.keys + NUMBER_TEENS.keys + NUMBER_TENS.keys
    private val NUMBER_CONTINUE_WORDS = NUMBER_START_WORDS + SCALE_WORDS

    private val DECIMAL_DIGITS = mapOf(
        "zero" to '0', "oh" to '0', "one" to '1', "two" to '2', "three" to '3',
        "four" to '4', "five" to '5', "six" to '6', "seven" to '7', "eight" to '8', "nine" to '9',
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

    /**
     * Converts spoken English numbers into digits:
     *  - Compound & >= 10 numbers: "thirty-two" / "thirty two" -> "32", "two hundred fifty" -> "250"
     *  - Decimals & percentages: "three point five" -> "3.5", "five percent" -> "5%"
     *  - Standalone single-digit utterances: "five." -> "5."
     * Keeps 0..9 as words inside normal prose ("three options", "one more thing").
     */
    fun formatSpokenNumbers(text: String): String {
        val tokens = WORD_OR_SEP.findAll(text).map { it.value }.toList()
        if (tokens.isEmpty()) return text

        val wordIndices = tokens.indices.filter { tokens[it][0].isLetter() }
        val out = StringBuilder(text.length)
        var i = 0
        while (i < tokens.size) {
            val prevIsHyphen = i > 0 && tokens[i - 1] == "-"
            val parsed = if (!prevIsHyphen && tokens[i][0].isLetter()) {
                parseSpokenNumberAt(tokens, i)
            } else {
                null
            }
            val nextIsHyphenWord = parsed != null &&
                parsed.nextIndex + 1 < tokens.size &&
                tokens[parsed.nextIndex] == "-" &&
                tokens[parsed.nextIndex + 1][0].isLetter()

            if (parsed != null && !nextIsHyphenWord) {
                val isStandalone = wordIndices.firstOrNull() == i &&
                    wordIndices.lastOrNull() == parsed.lastWordIndex
                if (parsed.hasDecimal || parsed.hasPercent || parsed.value >= 10L || isStandalone) {
                    out.append(parsed.formatted)
                    i = parsed.nextIndex
                    continue
                }
            }
            out.append(tokens[i])
            i++
        }
        return out.toString()
    }

    private data class ParsedNumber(
        val value: Long,
        val formatted: String,
        val nextIndex: Int,
        val lastWordIndex: Int,
        val hasDecimal: Boolean,
        val hasPercent: Boolean,
    )

    private fun parseSpokenNumberAt(tokens: List<String>, start: Int): ParsedNumber? {
        val firstWord = tokens[start].lowercase()
        if (firstWord == "a") {
            val afterA = nextWordIfSpace(tokens, start) ?: return null
            if (tokens[afterA].lowercase() !in SCALE_WORDS) return null
        } else if (firstWord !in NUMBER_START_WORDS) {
            return null
        }

        var idx = start
        var total = 0L
        var group = 0L
        var consumedAny = false
        var lastWordIdx = start
        var usedScale = 0L // prevent duplicate scales like "thousand thousand"

        while (idx < tokens.size) {
            val w = tokens[idx].lowercase()
            when {
                w == "a" && !consumedAny -> {
                    group = 1L
                    consumedAny = true
                    lastWordIdx = idx
                }
                w in NUMBER_TENS && group % 100L == 0L -> {
                    group += NUMBER_TENS.getValue(w)
                    consumedAny = true
                    lastWordIdx = idx
                    val afterTens = nextWordIfSpaceOrHyphen(tokens, idx)
                    if (afterTens != null) {
                        val unitVal = NUMBER_UNITS[tokens[afterTens].lowercase()]
                        if (unitVal != null && unitVal in 1L..9L) {
                            group += unitVal
                            idx = afterTens
                            lastWordIdx = idx
                        }
                    }
                }
                w in NUMBER_TEENS && group % 100L == 0L -> {
                    group += NUMBER_TEENS.getValue(w)
                    consumedAny = true
                    lastWordIdx = idx
                }
                w in NUMBER_UNITS && group == 0L -> {
                    group += NUMBER_UNITS.getValue(w)
                    consumedAny = true
                    lastWordIdx = idx
                }
                w in NUMBER_UNITS && group >= 100L && group % 100L == 0L -> {
                    group += NUMBER_UNITS.getValue(w)
                    consumedAny = true
                    lastWordIdx = idx
                }
                w == "hundred" && consumedAny && group in 1L..99L -> {
                    group *= 100L
                    lastWordIdx = idx
                }
                (w == "thousand" || w == "million") && consumedAny && group > 0L -> {
                    val mult = if (w == "million") 1_000_000L else 1_000L
                    if (usedScale != 0L && mult >= usedScale) break
                    total += group * mult
                    group = 0L
                    usedScale = mult
                    lastWordIdx = idx
                }
                else -> break
            }

            val nextWord = nextWordIfSpace(tokens, idx) ?: break
            val nextLower = tokens[nextWord].lowercase()
            if (nextLower == "and" && (group >= 100L || total > 0L)) {
                val afterAnd = nextWordIfSpace(tokens, nextWord) ?: break
                val afterAndLower = tokens[afterAnd].lowercase()
                if (afterAndLower in NUMBER_UNITS || afterAndLower in NUMBER_TEENS || afterAndLower in NUMBER_TENS) {
                    idx = afterAnd
                    continue
                }
                break
            }
            if (nextLower in NUMBER_CONTINUE_WORDS) {
                idx = nextWord
            } else {
                break
            }
        }

        if (!consumedAny) return null
        val value = total + group
        var endIdx = lastWordIdx + 1
        val formatted = StringBuilder(value.toString())
        var hasDecimal = false
        var hasPercent = false

        // Optional decimal: "point five", "point zero two"
        val pointWord = nextWordIfSpace(tokens, lastWordIdx)
        if (pointWord != null && tokens[pointWord].lowercase() == "point") {
            val decDigits = StringBuilder()
            var decIdx: Int = pointWord
            while (true) {
                val dWord = nextWordIfSpace(tokens, decIdx) ?: break
                val d = DECIMAL_DIGITS[tokens[dWord].lowercase()] ?: break
                decDigits.append(d)
                decIdx = dWord
            }
            if (decDigits.isNotEmpty()) {
                formatted.append('.').append(decDigits)
                hasDecimal = true
                lastWordIdx = decIdx
                endIdx = lastWordIdx + 1
            }
        }

        // Optional percent: "percent" / "per cent"
        val pctWord = nextWordIfSpace(tokens, lastWordIdx)
        if (pctWord != null) {
            val pctLower = tokens[pctWord].lowercase()
            if (pctLower == "percent") {
                formatted.append('%')
                hasPercent = true
                lastWordIdx = pctWord
                endIdx = lastWordIdx + 1
            } else if (pctLower == "per") {
                val centWord = nextWordIfSpace(tokens, pctWord)
                if (centWord != null && tokens[centWord].lowercase() == "cent") {
                    formatted.append('%')
                    hasPercent = true
                    lastWordIdx = centWord
                    endIdx = lastWordIdx + 1
                }
            }
        }

        return ParsedNumber(
            value = value,
            formatted = formatted.toString(),
            nextIndex = endIdx,
            lastWordIndex = lastWordIdx,
            hasDecimal = hasDecimal,
            hasPercent = hasPercent,
        )
    }

    private fun nextWordIfSpace(tokens: List<String>, wordIdx: Int): Int? {
        if (wordIdx + 2 >= tokens.size) return null
        return if (tokens[wordIdx + 1] == " " && tokens[wordIdx + 2][0].isLetter()) wordIdx + 2 else null
    }

    private fun nextWordIfSpaceOrHyphen(tokens: List<String>, wordIdx: Int): Int? {
        if (wordIdx + 2 >= tokens.size) return null
        val sep = tokens[wordIdx + 1]
        return if ((sep == " " || sep == "-") && tokens[wordIdx + 2][0].isLetter()) wordIdx + 2 else null
    }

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
