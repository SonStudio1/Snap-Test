package com.example.data.ai

import com.example.data.pdf.PdfTextExtractor
import com.example.domain.model.LocalizedSnapException
import com.example.domain.model.LocalizedText
import com.example.domain.model.QuestionType
import com.example.domain.model.QuizGenerationResult
import com.example.domain.model.QuizQuestion
import com.example.domain.model.StudyLanguage
import org.json.JSONArray
import org.json.JSONObject

/**
 * Sanitizes and parses structured Gemini JSON quiz payloads safely without
 * crashing on malformed fields, unexpected code fences, or partial items.
 */
object QuizResponseParser {

    fun parse(rawPayload: String): Result<QuizGenerationResult> {
        val cleaned = sanitizeJsonPayload(rawPayload)
        if (cleaned.isBlank()) {
            return Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Gemini returned an empty response. Please tap Retry.",
                        ar = "أرجع Gemini استجابة فارغة. يرجى الضغط على إعادة المحاولة.",
                    )
                )
            )
        }

        return try {
            val root = JSONObject(cleaned)

            if (root.optBoolean("insufficientContent", false)) {
                val reason = root.optString("errorReason").trim()
                return Result.failure(
                    if (reason.isNotBlank()) {
                        IllegalStateException(reason)
                    } else {
                        LocalizedSnapException(
                            LocalizedText(
                                en = "This PDF does not contain enough readable text to generate a grounded quiz.",
                                ar = "لا يحتوي ملف PDF هذا على نص مقروء كافٍ لإنشاء اختبار موثق.",
                            )
                        )
                    }
                )
            }

            val languageLabel = root.optString("detectedLanguage").trim().lowercase()
            var detectedLanguage = when {
                languageLabel.contains("arab") || languageLabel == "ar" || languageLabel.contains("عرب") -> StudyLanguage.ARABIC
                languageLabel.contains("eng") || languageLabel == "en" || languageLabel.contains("إنجل") -> StudyLanguage.ENGLISH
                else -> StudyLanguage.AUTO
            }

            val array = root.optJSONArray("questions")
                ?: return Result.failure(
                    LocalizedSnapException(
                        LocalizedText(
                            en = "Quiz response was incomplete. Please tap Retry.",
                            ar = "استجابة الاختبار غير مكتملة. يرجى الضغط على إعادة المحاولة.",
                        )
                    )
                )

            val parsed = mutableListOf<QuizQuestion>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val question = parseQuestion(item, parsed.size, detectedLanguage) ?: continue
                parsed.add(question)
            }

            if (parsed.isEmpty()) {
                return Result.failure(
                    LocalizedSnapException(
                        LocalizedText(
                            en = "No valid questions could be built from this PDF. Try adjusting your settings or file.",
                            ar = "تعذر إنشاء أسئلة صالحة من هذا الملف. جرّب تعديل الإعدادات أو اختيار ملف آخر.",
                        )
                    )
                )
            }

            if (detectedLanguage == StudyLanguage.AUTO) {
                val samplePrompt = parsed.joinToString(" ") { it.prompt }
                detectedLanguage = PdfTextExtractor.detectLanguage(samplePrompt)
            }

            Result.success(
                QuizGenerationResult(
                    questions = parsed,
                    detectedLanguage = detectedLanguage,
                )
            )
        } catch (e: Exception) {
            Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Could not read the generated quiz format (${e.message}). Please tap Retry.",
                        ar = "تعذرت قراءة تنسيق الاختبار المُنشأ (${e.message}). يرجى الضغط على إعادة المحاولة.",
                    )
                )
            )
        }
    }

    private fun parseQuestion(
        obj: JSONObject,
        index: Int,
        detectedLanguage: StudyLanguage,
    ): QuizQuestion? {
        val prompt = obj.optString("prompt").trim()
        val correctAnswerRaw = obj.optString("correctAnswer").trim()
        val explanation = obj.optString("explanation").trim()
        if (prompt.isBlank() || correctAnswerRaw.isBlank()) return null

        val type = when (obj.optString("type").trim().uppercase()) {
            "TRUE_FALSE", "TRUE/FALSE", "BOOLEAN" -> QuestionType.TRUE_FALSE
            "SHORT_ANSWER", "SHORT", "CONCEPT_CHECK" -> QuestionType.SHORT_ANSWER
            else -> QuestionType.MULTIPLE_CHOICE
        }

        val isArabicQuestion = detectedLanguage == StudyLanguage.ARABIC ||
            prompt.any(PdfTextExtractor::isArabicChar) ||
            correctAnswerRaw.any(PdfTextExtractor::isArabicChar)

        val (options, normalizedCorrect) = when (type) {
            QuestionType.TRUE_FALSE -> {
                if (isArabicQuestion) {
                    val ans = if (correctAnswerRaw.lowercase() in setOf("false", "خطأ", "خطا", "غلط")) "خطأ" else "صحيح"
                    listOf("صحيح", "خطأ") to ans
                } else {
                    val ans = if (correctAnswerRaw.lowercase() in setOf("false", "خطأ", "خطا", "غلط")) "False" else "True"
                    listOf("True", "False") to ans
                }
            }
            QuestionType.SHORT_ANSWER -> emptyList<String>() to correctAnswerRaw
            QuestionType.MULTIPLE_CHOICE -> {
                val opts = jsonArrayToList(obj.optJSONArray("options"))
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                if (opts.size < 2) return null
                val finalOpts = if (opts.none { it.equals(correctAnswerRaw, ignoreCase = true) }) {
                    (opts.take(3) + correctAnswerRaw).distinct()
                } else {
                    opts
                }
                finalOpts to correctAnswerRaw
            }
        }

        val keywords = jsonArrayToList(obj.optJSONArray("acceptedKeywords"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val defaultExplanation = if (isArabicQuestion) {
            "راجع الجزء المرتبط بهذا المفهوم في ملف الدراسة."
        } else {
            "Review the related section in your uploaded PDF."
        }

        return QuizQuestion(
            id = obj.optString("id").ifBlank { "q_${index + 1}" },
            index = index,
            type = type,
            prompt = prompt,
            options = options,
            correctAnswer = normalizedCorrect,
            acceptedKeywords = keywords,
            explanation = explanation.ifBlank { defaultExplanation },
            sourceNote = obj.optString("sourceNote").trim(),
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
