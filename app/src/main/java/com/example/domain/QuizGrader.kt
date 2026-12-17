package com.example.domain

import com.example.domain.model.QuestionType
import com.example.domain.model.QuizQuestion

object QuizGrader {

    private val NON_WORD_REGEX = Regex("[^\\p{L}\\p{N}\\s]")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val ARABIC_DIACRITICS_REGEX = Regex("[\\u064B-\\u065F\\u0670\\u06D6-\\u06ED]")

    fun isAnswerCorrect(question: QuizQuestion, rawUserAnswer: String): Boolean {
        val user = normalize(rawUserAnswer)
        if (user.isBlank()) return false

        val expected = normalize(question.correctAnswer)
        return when (question.type) {
            QuestionType.MULTIPLE_CHOICE -> user == expected

            QuestionType.TRUE_FALSE -> normalizeBooleanToken(user) == normalizeBooleanToken(expected)

            QuestionType.SHORT_ANSWER -> {
                if (user == expected) return true
                if (expected.isNotBlank() && (user.contains(expected) || (expected.contains(user) && user.length >= 3))) {
                    return true
                }
                val normalizedKeywords = question.acceptedKeywords
                    .map(::normalize)
                    .filter { it.isNotBlank() }
                if (normalizedKeywords.isEmpty()) return false
                val matched = normalizedKeywords.count { keyword -> user.contains(keyword) }
                val requiredMatches = ((normalizedKeywords.size + 1) / 2).coerceAtLeast(1)
                matched >= requiredMatches
            }
        }
    }

    private fun normalizeBooleanToken(token: String): String {
        return when (token) {
            "true", "صحيح", "صح" -> "true"
            "false", "خطا", "خطأ", "غلط" -> "false"
            else -> token
        }
    }

    internal fun normalize(value: String): String {
        val stripped = ARABIC_DIACRITICS_REGEX.replace(value.trim(), "")
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ى', 'ي')
            .replace('ة', 'ه')
            .lowercase()

        return NON_WORD_REGEX.replace(stripped, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }
}
