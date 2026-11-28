package com.waveflow.app.format

/**
 * Converts spoken English numbers into digits:
 *  - Compound & >= 10 numbers: "thirty-two" / "thirty two" -> "32", "two hundred fifty" -> "250"
 *  - Decimals & percentages: "three point five" -> "3.5", "five percent" -> "5%"
 *  - Standalone single-digit utterances: "five." -> "5."
 * Keeps 0..9 as words inside normal prose ("three options", "one more thing").
 */
object SpokenNumberFormatter {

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

    private data class ParsedNumber(
        val value: Long,
        val formatted: String,
        val nextIndex: Int,
        val lastWordIndex: Int,
        val hasDecimal: Boolean,
        val hasPercent: Boolean,
    )

    fun format(text: String): String {
        val tokens = WORD_OR_SEP.findAll(text).map { it.value }.toList()
        if (tokens.isEmpty()) return text

        val wordIndices = tokens.indices.filter { tokens[it][0].isLetter() }
        val out = StringBuilder(text.length)
        var i = 0
        while (i < tokens.size) {
            val prevIsHyphen = i > 0 && tokens[i - 1] == "-"
            val parsed = if (!prevIsHyphen && tokens[i][0].isLetter()) {
                parseAt(tokens, i)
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

    private fun parseAt(tokens: List<String>, start: Int): ParsedNumber? {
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
        var usedScale = 0L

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
}
