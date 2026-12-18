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
                val hasArabicReason = reason.any(PdfTextExtractor::isArabicChar)
                val localized = when {
                    reason.isNotBlank() && hasArabicReason -> LocalizedText(
                        en = "The uploaded material does not contain enough clear educational content to build a quiz.",
                        ar = reason,
                    )
                    reason.isNotBlank() -> LocalizedText(
                        en = reason,
                        ar = "لا يحتوي المحتوى المرفوع على نص أو صور تعليمية واضحة بما يكفي لإنشاء اختبار.",
                    )
                    else -> LocalizedText(
                        en = "The uploaded study material does not contain enough readable educational content to build a quiz.",
                        ar = "لا يحتوي المحتوى الدراسي المرفوع على مادة تعليمية مقروءة كافية لإنشاء اختبار.",
                    )
                }
                return Result.failure(LocalizedSnapException(localized))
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
                if (isMetaOrTrivialPrompt(question.prompt)) continue
                parsed.add(question)
            }

            if (parsed.isEmpty()) {
                return Result.failure(
                    LocalizedSnapException(
                        LocalizedText(
                            en = "No valid subject-matter questions could be built from this study material. Try another file or adjust settings.",
                            ar = "تعذر إنشاء أسئلة علمية صالحة من هذا المحتوى الدراسي. جرّب ملفاً آخر أو عدّل الإعدادات.",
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
                    questions = parsed.mapIndexed { idx, q -> q.copy(index = idx) },
                    detectedLanguage = detectedLanguage,
                )
            )
        } catch (e: Exception) {
            Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Could not read the generated quiz format (${e.message}). Please tap Retry.",
                        ar = "تعذرت قراءة تنسيق الاختبار المُنشأ. يرجى الضغط على إعادة المحاولة.",
                    )
                )
            )
        }
    }

    private fun isMetaOrTrivialPrompt(prompt: String): Boolean {
        val lower = prompt.lowercase()
        val blocked = listOf(
            "extracted text", "garbled", "url", "website", "link", "page number",
            "book title", "file name", "font", "format", "metadata",
            "الرابط", "الموقع", "رقم الصفحة", "اسم الكتاب", "اسم الملف", "الخط",
            "النص المستخرج", "جودة الملف", "وضوح الخط"
        )
        return blocked.any { lower.contains(it) }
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
            "تؤكد المادة الدراسية المرفوعة هذه الإجابة بناءً على المفهوم الأساسي الوارد في المحتوى."
        } else {
            "This answer is supported directly by the core concept in your uploaded study material."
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
