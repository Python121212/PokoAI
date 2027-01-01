package jp.pokoai.app.llm

data class ParsedText(val thinking: String, val answer: String)

/** Splits streamed <think>...</think> output without requiring token-aligned tags. */
class ThinkingTextParser {
    private val openTag = "<think>"
    private val closeTag = "</think>"
    private var raw = ""
    private var emittedThinking = 0
    private var emittedAnswer = 0

    fun push(token: String): ParsedText = pushInternal(token, holdIncomplete = true)

    /** Flushes a trailing partial tag when the stream is complete. */
    fun finish(): ParsedText = pushInternal("", holdIncomplete = false)

    private fun pushInternal(token: String, holdIncomplete: Boolean): ParsedText {
        raw += token
        val parts = parse(holdIncomplete)
        val newThinking = parts.thinking.drop(emittedThinking.coerceAtMost(parts.thinking.length))
        val newAnswer = parts.answer.drop(emittedAnswer.coerceAtMost(parts.answer.length))
        emittedThinking = parts.thinking.length
        emittedAnswer = parts.answer.length
        return ParsedText(newThinking, newAnswer)
    }

    private fun parse(holdIncomplete: Boolean): ParsedText {
        val thinking = StringBuilder()
        val answer = StringBuilder()
        var index = 0
        var inThinking = false

        while (index < raw.length) {
            if (!inThinking) {
                val open = raw.indexOf(openTag, index)
                if (open < 0) {
                    val end = if (holdIncomplete) {
                        raw.length - trailingPrefixLength(raw, index, openTag)
                    } else {
                        raw.length
                    }
                    answer.append(raw.substring(index, end))
                    break
                }
                answer.append(raw.substring(index, open))
                index = open + openTag.length
                inThinking = true
            } else {
                val close = raw.indexOf(closeTag, index)
                if (close < 0) {
                    val end = if (holdIncomplete) {
                        raw.length - trailingPrefixLength(raw, index, closeTag)
                    } else {
                        raw.length
                    }
                    thinking.append(raw.substring(index, end))
                    break
                }
                thinking.append(raw.substring(index, close))
                index = close + closeTag.length
                inThinking = false
            }
        }
        return ParsedText(thinking.toString(), answer.toString())
    }

    private fun trailingPrefixLength(value: String, start: Int, prefix: String): Int {
        val max = minOf(value.length - start, prefix.length - 1)
        for (size in max downTo 1) {
            if (value.regionMatches(value.length - size, prefix, 0, size)) return size
        }
        return 0
    }
}
