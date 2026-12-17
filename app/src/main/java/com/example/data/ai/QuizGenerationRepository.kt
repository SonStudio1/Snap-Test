package com.example.data.ai

import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.example.data.pdf.PdfDocumentInspector
import com.example.domain.model.GeneratingStage
import com.example.domain.model.LocalizedSnapException
import com.example.domain.model.LocalizedText
import com.example.domain.model.PdfDocumentInfo
import com.example.domain.model.QuizGenerationResult
import com.example.domain.model.QuizSettings
import com.example.domain.model.StudyLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

interface QuizGenerationRepository {
    suspend fun generateQuiz(
        pdf: PdfDocumentInfo,
        settings: QuizSettings,
        onStageChanged: (GeneratingStage) -> Unit = {},
    ): Result<QuizGenerationResult>
}

/**
 * Direct Gemini Developer API repository powered by BuildConfig.GEMINI_API_KEY
 * using gemini-3.5-flash-lite exclusively (primary and transient retry).
 */
class GeminiQuizGenerationRepository(
    private val pdfInspector: PdfDocumentInspector,
    private val apiKeyProvider: () -> String = { BuildConfig.GEMINI_API_KEY },
    private val baseUrl: String = DEFAULT_BASE_URL,
) : QuizGenerationRepository {

    companion object {
        private const val TAG = "GeminiQuizRepo"
        private const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        const val MODEL_NAME = "gemini-3.5-flash-lite"
        private const val PRIMARY_TIMEOUT_MS = 35_000L
        private const val RETRY_TIMEOUT_MS = 30_000L
        private const val MAX_INLINE_PDF_BYTES = 10L * 1024L * 1024L
        private const val MAX_TEXT_PROMPT_CHARS = 28_000
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun generateQuiz(
        pdf: PdfDocumentInfo,
        settings: QuizSettings,
        onStageChanged: (GeneratingStage) -> Unit,
    ): Result<QuizGenerationResult> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isBlank() || apiKey == "MY_GEMINI_API_KEY" || apiKey.equals("null", ignoreCase = true)) {
            return@withContext Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Gemini API key is missing. Add GEMINI_API_KEY in AI Studio Secrets, rebuild the app, and tap Retry.",
                        ar = "مفتاح Gemini API مفقود. أضف GEMINI_API_KEY في إعدادات Secrets في AI Studio وأعد البناء ثم اضغط إعادة المحاولة.",
                    )
                )
            )
        }

        try {
            onStageChanged(GeneratingStage.READING_FILE)
            currentCoroutineContext().ensureActive()

            val useExtractedTextOnly = pdf.hasRichExtractedText &&
                (pdf.fileSizeBytes > MAX_INLINE_PDF_BYTES || (pdf.detectedLanguage == StudyLanguage.ENGLISH && pdf.extractedPreviewText.length >= 1200))

            val pdfBytes: ByteArray? = if (!useExtractedTextOnly && pdf.fileSizeBytes <= MAX_INLINE_PDF_BYTES) {
                pdfInspector.readPdfBytesForUpload(pdf.uriString)
            } else {
                null
            }

            if (pdfBytes == null && pdf.extractedPreviewText.length < 120) {
                return@withContext Result.failure(
                    LocalizedSnapException(
                        LocalizedText(
                            en = "Unable to extract enough readable content from this PDF. It may be scanned/image-only or too large to process on device.",
                            ar = "تعذر استخراج محتوى مقروء كافٍ من ملف PDF هذا. قد يكون ممسوحاً ضوئياً (صور فقط) أو كبيراً جداً للمعالجة.",
                        )
                    )
                )
            }

            onStageChanged(GeneratingStage.EXTRACTING_CONTENT)
            currentCoroutineContext().ensureActive()

            val requestJson = buildGeminiRequestBody(
                pdf = pdf,
                settings = settings,
                pdfBytes = pdfBytes,
            )

            onStageChanged(GeneratingStage.GENERATING_QUESTIONS)
            currentCoroutineContext().ensureActive()

            val rawModelText = executeWithTransientRetry(
                apiKey = apiKey,
                requestJson = requestJson,
            )

            QuizResponseParser.parse(rawModelText)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Quiz generation timed out", e)
            Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Quiz generation timed out. Check your connection or try a smaller PDF / fewer questions, then tap Retry.",
                        ar = "انتهت مهلة إنشاء الاختبار. تحقق من اتصالك أو جرّب ملفاً أصغر أو عدداً أقل من الأسئلة ثم اضغط إعادة المحاولة.",
                    )
                )
            )
        } catch (e: SocketTimeoutException) {
            Log.e(TAG, "Socket timeout during Gemini request", e)
            Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Network request timed out while reading your PDF. Please check your connection and tap Retry.",
                        ar = "انتهت مهلة الاتصال أثناء قراءة الملف. يرجى التحقق من الإنترنت والضغط على إعادة المحاولة.",
                    )
                )
            )
        } catch (e: ApiHttpException) {
            Log.e(TAG, "Gemini HTTP ${e.statusCode}: ${e.message}")
            Result.failure(LocalizedSnapException(mapHttpError(e.statusCode, e.serverMessage)))
        } catch (e: LocalizedSnapException) {
            Result.failure(e)
        } catch (e: IOException) {
            Log.e(TAG, "Network I/O error during quiz generation", e)
            Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Network connection failed while reaching Gemini AI. Please check your internet connection and tap Retry.",
                        ar = "فشل الاتصال بالشبكة أثناء الوصول إلى Gemini AI. يرجى التحقق من الإنترنت ثم الضغط على إعادة المحاولة.",
                    )
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected quiz generation error", e)
            Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = e.localizedMessage ?: "Failed to generate quiz from your PDF. Please tap Retry.",
                        ar = e.localizedMessage ?: "تعذر إنشاء الاختبار من ملف PDF. يرجى الضغط على إعادة المحاولة.",
                    )
                )
            )
        }
    }

    private suspend fun executeWithTransientRetry(
        apiKey: String,
        requestJson: String,
    ): String {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) {
                callModel(MODEL_NAME, apiKey, requestJson)
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$MODEL_NAME timed out after ${PRIMARY_TIMEOUT_MS}ms; retrying once with $MODEL_NAME")
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiHttpException) {
            if (e.statusCode !in setOf(408, 429, 500, 503, 504)) {
                throw e
            }
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$MODEL_NAME hit transient HTTP ${e.statusCode}; retrying once with $MODEL_NAME")
        } catch (e: SocketTimeoutException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$MODEL_NAME hit socket timeout; retrying once with $MODEL_NAME")
        }

        return withTimeout(RETRY_TIMEOUT_MS) {
            callModel(MODEL_NAME, apiKey, requestJson)
        }
    }

    private fun callModel(
        modelName: String,
        apiKey: String,
        requestJson: String,
    ): String {
        val url = "$baseUrl/models/$modelName:generateContent"
        val body = requestJson.toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(body)
            .build()

        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val serverMessage = runCatching {
                    JSONObject(responseBody).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("")
                throw ApiHttpException(response.code, serverMessage)
            }
            return extractCandidateText(responseBody)
        }
    }

    private fun extractCandidateText(responseBody: String): String {
        val root = JSONObject(responseBody)
        val candidates = root.optJSONArray("candidates")
            ?: throw LocalizedSnapException(
                LocalizedText(
                    en = "Gemini returned no quiz candidates. Please tap Retry.",
                    ar = "لم يُرجع Gemini أي أسئلة. يرجى الضغط على إعادة المحاولة.",
                )
            )
        val first = candidates.optJSONObject(0)
            ?: throw LocalizedSnapException(
                LocalizedText(
                    en = "Gemini returned an empty response. Please tap Retry.",
                    ar = "أرجع Gemini استجابة فارغة. يرجى الضغط على إعادة المحاولة.",
                )
            )
        val content = first.optJSONObject("content")
            ?: throw LocalizedSnapException(
                LocalizedText(
                    en = "Gemini response did not include content. Please tap Retry.",
                    ar = "لم تتضمن استجابة Gemini محتوى. يرجى الضغط على إعادة المحاولة.",
                )
            )
        val parts = content.optJSONArray("parts")
            ?: throw LocalizedSnapException(
                LocalizedText(
                    en = "Gemini response parts were empty. Please tap Retry.",
                    ar = "أجزاء استجابة Gemini فارغة. يرجى الضغط على إعادة المحاولة.",
                )
            )

        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val text = parts.optJSONObject(i)?.optString("text").orEmpty()
            if (text.isNotEmpty()) sb.append(text)
        }
        return sb.toString()
    }

    internal fun buildGeminiRequestBody(
        pdf: PdfDocumentInfo,
        settings: QuizSettings,
        pdfBytes: ByteArray?,
    ): String {
        val typesList = settings.selectedTypes.joinToString(", ") { it.name }
        val focusClause = if (settings.topicFocus.isNotBlank()) {
            "Focus strictly on this topic or chapter if present in the material: \"${settings.topicFocus}\"."
        } else {
            "Cover the most important concepts, definitions, and facts across the material."
        }

        val languageHintClause = when (pdf.detectedLanguage) {
            StudyLanguage.ARABIC ->
                "Detected hint: The study material is likely Arabic. Verify from the document and if Arabic, generate 100% of every field in Arabic."
            StudyLanguage.ENGLISH ->
                "Detected hint: The study material is likely English. Verify from the document and generate in the document's exact language (Arabic if Arabic, English if English)."
            StudyLanguage.AUTO ->
                "Detect the primary language of the document carefully (Arabic or English) and generate 100% of the quiz in that exact language."
        }

        val systemText = """
            You are Snap Test, a precise educational quiz generator for students.
            STRICT RULES:
            1. Ground EVERY question, option, correctAnswer, and explanation strictly in facts explicitly present in the provided PDF study material. NEVER invent facts, citations, or outside trivia.
            2. LANGUAGE MATCHING (CRITICAL): Automatically detect the language of the study material (Arabic or English).
               - If the study material is in Arabic (or predominantly Arabic), you MUST write ALL questions, ALL options, correctAnswer, acceptedKeywords, explanation, and sourceNote completely in Arabic. For TRUE_FALSE questions in Arabic, options MUST be ["صحيح", "خطأ"] and correctAnswer MUST be "صحيح" or "خطأ".
               - If the study material is in English, write ALL fields completely in English. For TRUE_FALSE questions in English, options MUST be ["True", "False"] and correctAnswer MUST be "True" or "False".
               - Set "detectedLanguage" to "Arabic" or "English".
            3. If the PDF is blank, unreadable, scanned image without decipherable text, or has no usable study content, set "insufficientContent" to true and explain why concisely in "errorReason".
            4. For MULTIPLE_CHOICE, provide exactly 4 distinct options where 1 matches correctAnswer verbatim.
            5. For SHORT_ANSWER, provide a concise correctAnswer plus 2-5 acceptedKeywords in the same language.
        """.trimIndent()

        val userInstruction = """
            Create a ${settings.difficulty.label} quiz with exactly ${settings.questionCount} questions from "${pdf.fileName}" (${pdf.pageCount} pages).
            Allowed question types (distribute across these): $typesList.
            $focusClause
            $languageHintClause
        """.trimIndent()

        val userParts = JSONArray()
        if (pdfBytes != null) {
            userParts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "application/pdf")
                        .put("data", Base64.encodeToString(pdfBytes, Base64.NO_WRAP))
                )
            )
            userParts.put(JSONObject().put("text", userInstruction))
        } else {
            val boundedText = pdf.extractedPreviewText.take(MAX_TEXT_PROMPT_CHARS)
            userParts.put(
                JSONObject().put(
                    "text",
                    "$userInstruction\n\n--- EXTRACTED PDF STUDY CONTENT ---\n$boundedText"
                )
            )
        }

        val responseSchema = JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject()
                    .put("insufficientContent", JSONObject().put("type", "BOOLEAN"))
                    .put("errorReason", JSONObject().put("type", "STRING"))
                    .put("detectedLanguage", JSONObject().put("type", "STRING"))
                    .put(
                        "questions",
                        JSONObject()
                            .put("type", "ARRAY")
                            .put(
                                "items",
                                JSONObject()
                                    .put("type", "OBJECT")
                                    .put(
                                        "properties",
                                        JSONObject()
                                            .put("id", JSONObject().put("type", "STRING"))
                                            .put(
                                                "type",
                                                JSONObject()
                                                    .put("type", "STRING")
                                                    .put("enum", JSONArray(listOf("MULTIPLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER")))
                                            )
                                            .put("prompt", JSONObject().put("type", "STRING"))
                                            .put(
                                                "options",
                                                JSONObject()
                                                    .put("type", "ARRAY")
                                                    .put("items", JSONObject().put("type", "STRING"))
                                            )
                                            .put("correctAnswer", JSONObject().put("type", "STRING"))
                                            .put(
                                                "acceptedKeywords",
                                                JSONObject()
                                                    .put("type", "ARRAY")
                                                    .put("items", JSONObject().put("type", "STRING"))
                                            )
                                            .put("explanation", JSONObject().put("type", "STRING"))
                                            .put("sourceNote", JSONObject().put("type", "STRING"))
                                    )
                                    .put("required", JSONArray(listOf("id", "type", "prompt", "correctAnswer", "explanation")))
                            )
                    )
            )
            .put("required", JSONArray(listOf("detectedLanguage", "questions")))

        val generationConfig = JSONObject()
            .put("temperature", 0.2)
            .put("maxOutputTokens", 8192)
            .put("responseMimeType", "application/json")
            .put("responseSchema", responseSchema)
            .put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL"))

        return JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", userParts)
                )
            )
            .put("generationConfig", generationConfig)
            .toString()
    }

    private fun mapHttpError(statusCode: Int, serverMessage: String): LocalizedText {
        val detail = serverMessage.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        return when (statusCode) {
            400 -> LocalizedText(
                en = "Gemini could not process this PDF request$detail. Try a smaller or text-based PDF.",
                ar = "تعذر على Gemini معالجة طلب ملف PDF هذا$detail. جرّب ملفاً أصغر أو ملفاً نصياً.",
            )
            401, 403 -> LocalizedText(
                en = "Gemini API key is invalid or unauthorized. Please verify GEMINI_API_KEY in AI Studio Secrets and rebuild.",
                ar = "مفتاح Gemini API غير صالح أو غير مصرح به. يرجى التحقق من GEMINI_API_KEY في AI Studio Secrets وإعادة البناء.",
            )
            413 -> LocalizedText(
                en = "This PDF is too large for a single AI request. Please split it into smaller chapters (under 10 MB).",
                ar = "ملف PDF هذا كبير جداً لطلب واحد. يرجى تقسيمه إلى فصول أصغر (أقل من 10 ميجابايت).",
            )
            429 -> LocalizedText(
                en = "Gemini API rate limit reached. Please wait a few seconds and tap Retry.",
                ar = "تم الوصول إلى حد الطلبات المؤقت لـ Gemini API. انتظر بضع ثوانٍ ثم اضغط إعادة المحاولة.",
            )
            500, 503, 504 -> LocalizedText(
                en = "Gemini AI service is temporarily busy. Please tap Retry in a moment.",
                ar = "خدمة Gemini AI مشغولة مؤقتاً. يرجى الضغط على إعادة المحاولة بعد لحظات.",
            )
            else -> LocalizedText(
                en = "Gemini AI request failed (HTTP $statusCode)$detail. Please tap Retry.",
                ar = "فشل طلب Gemini AI (HTTP $statusCode)$detail. يرجى الضغط على إعادة المحاولة.",
            )
        }
    }

    private class ApiHttpException(
        val statusCode: Int,
        val serverMessage: String,
    ) : Exception("HTTP $statusCode: $serverMessage")
}
