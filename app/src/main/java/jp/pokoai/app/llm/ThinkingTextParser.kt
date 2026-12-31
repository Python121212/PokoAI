package jp.pokoai.app.llm

data class ParsedText(val thinking: String, val answer: String)

/** Splits streamed <think>...</think> output without requiring token-aligned tags. */
class ThinkingTextParser {
    private var raw = ""
    private var emittedThinking = 0
    private var emittedAnswer = 0

    fun push(token: String): ParsedText {
        raw += token
        val parts = split(raw)
        val newThinking = parts.thinking.drop(emittedThinking.coerceAtMost(parts.thinking.length))
        val newAnswer = parts.answer.drop(emittedAnswer.coerceAtMost(parts.answer.length))
        emittedThinking = parts.thinking.length
        emittedAnswer = parts.answer.length
        return ParsedText(newThinking, newAnswer)
    }

    private fun split(value: String): ParsedText {
        val open = value.indexOf("<think>")
        val close = value.indexOf("</think>")
        return when {
            open < 0 -> {
                val held = value.suffixPrefix("<think>")
                ParsedText("", value.dropLast(held))
            }
            close < 0 -> {
                val thinkingWithPartial = value.substring(open + "<think>".length)
                val held = thinkingWithPartial.suffixPrefix("</think>")
                ParsedText(
                    thinking = thinkingWithPartial.dropLast(held),
                    answer = value.substring(0, open),
                )
            }
            else -> ParsedText(
                thinking = value.substring(open + "<think>".length, close),
                answer = value.substring(0, open) + value.substring(close + "</think>".length),
            )
        }
    }

    private fun String.suffixPrefix(prefix: String): Int {
        val max = minOf(length, prefix.length - 1)
        for (size in max downTo 1) {
            if (endsWith(prefix.substring(0, size))) return size
        }
        return 0
    }
}
