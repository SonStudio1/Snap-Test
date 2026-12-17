package com.example.data.ai

import com.example.domain.model.QuestionType
import com.example.domain.model.QuizQuestion
import org.json.JSONArray
import org.json.JSONObject

/**
 * Sanitizes and parses structured JSON quiz payloads safely without crashing on
 * malformed fields, unexpected code fences, or partial items.
 */
object QuizResponseParser {

    fun parse(rawPayload: String): Result<List<QuizQuestion>> {
        val cleaned = sanitizeJsonPayload(rawPayload)
        if (cleaned.isBlank()) {
            return Result.failure(IllegalStateException("Received an empty quiz response."))
        }

        return try {
            val root = JSONObject(cleaned)
            val array = root.optJSONArray("questions")
                ?: return Result.failure(IllegalStateException("Quiz payload missing 'questions' array."))

            val parsed = mutableListOf<QuizQuestion>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val question = parseQuestion(item, parsed.size) ?: continue
                parsed.add(question)
            }

            if (parsed.isEmpty()) {
                Result.failure(IllegalStateException("No valid quiz questions could be parsed."))
            } else {
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Could not parse quiz response cleanly: ${e.message}"))
        }
    }

    private fun parseQuestion(obj: JSONObject, index: Int): QuizQuestion? {
        val prompt = obj.optString("prompt").trim()
        val correctAnswer = obj.optString("correctAnswer").trim()
        val explanation = obj.optString("explanation").trim()
        if (prompt.isBlank() || correctAnswer.isBlank()) return null

        val type = when (obj.optString("type").trim().uppercase()) {
            "TRUE_FALSE", "TRUE/FALSE", "BOOLEAN" -> QuestionType.TRUE_FALSE
            "SHORT_ANSWER", "SHORT", "CONCEPT_CHECK" -> QuestionType.SHORT_ANSWER
            else -> QuestionType.MULTIPLE_CHOICE
        }

        val options = when (type) {
            QuestionType.TRUE_FALSE -> listOf("True", "False")
            QuestionType.SHORT_ANSWER -> emptyList()
            QuestionType.MULTIPLE_CHOICE -> {
                val opts = jsonArrayToList(obj.optJSONArray("options"))
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                if (opts.size < 2) return null
                if (opts.none { it.equals(correctAnswer, ignoreCase = true) }) {
                    (opts.take(3) + correctAnswer).distinct()
                } else {
                    opts
                }
            }
        }

        val keywords = jsonArrayToList(obj.optJSONArray("acceptedKeywords"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        return QuizQuestion(
            id = obj.optString("id").ifBlank { "q_${index + 1}" },
            index = index,
            type = type,
            prompt = prompt,
            options = options,
            correctAnswer = correctAnswer,
            acceptedKeywords = keywords,
            explanation = explanation.ifBlank { "Review the relevant section in your uploaded PDF." },
            sourceNote = obj.optString("sourceNote").trim(),
            isSample = obj.optBoolean("isSample", false),
        )
    }

    private fun jsonArrayToList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { idx ->
            array.optString(idx)?.takeIf { it.isNotBlank() }
        }
    }

    fun sanitizeJsonPayload(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        return trimmed
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }
}
