package com.example.domain

import com.example.domain.model.QuestionType
import com.example.domain.model.QuizQuestion

object QuizGrader {

    fun isAnswerCorrect(question: QuizQuestion, rawUserAnswer: String): Boolean {
        val user = normalize(rawUserAnswer)
        if (user.isBlank()) return false

        val expected = normalize(question.correctAnswer)
        return when (question.type) {
            QuestionType.MULTIPLE_CHOICE,
            QuestionType.TRUE_FALSE -> user == expected

            QuestionType.SHORT_ANSWER -> {
                if (user == expected) return true
                if (expected.isNotBlank() && (user.contains(expected) || expected.contains(user) && user.length >= 4)) {
                    return true
                }
                val normalizedKeywords = question.acceptedKeywords
                    .map(::normalize)
                    .filter { it.isNotBlank() }
                if (normalizedKeywords.isEmpty()) return false
                val matched = normalizedKeywords.count { keyword -> user.contains(keyword) }
                // Require at least half of expected keywords (minimum 1) to match
                val requiredMatches = ((normalizedKeywords.size + 1) / 2).coerceAtLeast(1)
                matched >= requiredMatches
            }
        }
    }

    private fun normalize(value: String): String {
        return value
            .trim()
            .lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
