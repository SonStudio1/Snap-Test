package com.example.data.ai

import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.example.data.pdf.PdfDocumentInspector
import com.example.data.pdf.PdfTextExtractor
import com.example.domain.model.AppLanguage
import com.example.domain.model.GeneratingStage
import com.example.domain.model.LocalizedSnapException
import com.example.domain.model.LocalizedText
import com.example.domain.model.QuizGenerationResult
import com.example.domain.model.QuizSettings
import com.example.domain.model.StudyLanguage
import com.example.domain.model.StudyMaterial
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
        material: StudyMaterial,
        settings: QuizSettings,
        appLanguage: AppLanguage = AppLanguage.ENGLISH,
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
        private const val RETRY_TIMEOUT_MS = 32_000L
        private const val MAX_INLINE_PDF_BYTES = 10L * 1024L * 1024L
        private const val MAX_TEXT_PROMPT_CHARS = 18_000
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .retryOnConnectionFailure(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun generateQuiz(
        material: StudyMaterial,
        settings: QuizSettings,
        appLanguage: AppLanguage,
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

            val pdfBytes: ByteArray? = when (material) {
                is StudyMaterial.Pdf -> {
                    val pdf = material.info
                    val useExtractedTextOnly = pdf.hasRichExtractedText ||
                        (pdf.fileSizeBytes > MAX_INLINE_PDF_BYTES && pdf.extractedPreviewText.length >= 250)

                    val bytes = if (!useExtractedTextOnly && pdf.fileSizeBytes <= MAX_INLINE_PDF_BYTES) {
                        pdfInspector.readPdfBytesForUpload(pdf.uriString)
                    } else {
                        null
                    }

                    if (bytes == null && pdf.extractedPreviewText.length < 120) {
                        return@withContext Result.failure(
                            LocalizedSnapException(
                                LocalizedText(
                                    en = "Unable to extract enough readable content from this PDF. Try taking photos of the pages and picking them as images.",
                                    ar = "تعذر استخراج محتوى مقروء كافٍ من ملف PDF هذا. جرّب التقاط صور للصفحات واختيارها كصور.",
                                )
                            )
                        )
                    }
                    bytes
                }
                is StudyMaterial.Images -> {
                    if (material.items.isEmpty()) {
                        return@withContext Result.failure(
                            LocalizedSnapException(
                                LocalizedText(
                                    en = "Please attach at least one study image before generating a quiz.",
                                    ar = "يرجى إرفاق صورة دراسية واحدة على الأقل قبل إنشاء الاختبار.",
                                )
                            )
                        )
                    }
                    null
                }
            }

            onStageChanged(GeneratingStage.EXTRACTING_CONTENT)
            currentCoroutineContext().ensureActive()

            val requestJson = buildGeminiRequestBody(
                material = material,
                settings = settings,
                appLanguage = appLanguage,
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
                        en = "Connection timed out. Please check your network or try fewer questions, then tap Retry.",
                        ar = "انتهت مهلة الاتصال. يرجى التحقق من شبكة الإنترنت أو تقليل عدد الأسئلة ثم الضغط على إعادة المحاولة.",
                    )
                )
            )
        } catch (e: SocketTimeoutException) {
            Log.e(TAG, "Socket timeout during Gemini request", e)
            Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Network request timed out on a slow connection. Your files are still ready — tap Retry.",
                        ar = "انتهت مهلة الشبكة بسبب بطء الاتصال. ملفاتك ما زالت جاهزة — اضغط إعادة المحاولة.",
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
                        en = "Network connection error while reaching Gemini AI. Your selections are saved — tap Retry.",
                        ar = "تعذر الاتصال بالإنترنت أثناء التواصل مع Gemini AI. اختياراتك محفوظة — اضغط إعادة المحاولة.",
                    )
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected quiz generation error", e)
            Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = e.localizedMessage?.takeIf { it.isNotBlank() }
                            ?: "Failed to generate quiz from your study material. Please tap Retry.",
                        ar = "تعذر إنشاء الاختبار من المحتوى الدراسي. يرجى الضغط على إعادة المحاولة.",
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
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$MODEL_NAME hit transient I/O error; retrying once with $MODEL_NAME", e)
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
        material: StudyMaterial,
        settings: QuizSettings,
        appLanguage: AppLanguage = AppLanguage.ENGLISH,
        pdfBytes: ByteArray? = null,
    ): String {
        val typesList = settings.selectedTypes.joinToString(", ") { it.name }
        val focusClause = if (settings.topicFocus.isNotBlank()) {
            "Focus strictly on this topic/chapter if present in the material: \"${settings.topicFocus}\"."
        } else {
            "Cover the core subject-matter concepts, definitions, rules, events, dates, figures, causes/effects, and comparisons."
        }

        val strictArabicRequired = appLanguage == AppLanguage.ARABIC ||
            material.detectedLanguage == StudyLanguage.ARABIC

        val languagePolicy = if (strictArabicRequired) {
            """
            STRICT ARABIC OUTPUT POLICY (NON-NEGOTIABLE):
            - Arabic UI mode or Arabic study material is active.
            - You MUST write 100% of EVERY field ("prompt", every entry in "options", "correctAnswer", "acceptedKeywords", "explanation", "sourceNote", and "errorReason") strictly in natural, clear Arabic (العربية الفصحى المبسطة). NEVER write English sentences or English options.
            - Set "detectedLanguage" to "Arabic".
            - For TRUE_FALSE questions, "options" MUST be ["صحيح", "خطأ"] and "correctAnswer" MUST be "صحيح" or "خطأ".
            """.trimIndent()
        } else {
            """
            STRICT LANGUAGE MATCHING POLICY:
            - Inspect the uploaded PDF or images carefully for language.
            - If the study material contains Arabic text (or is predominantly Arabic), write 100% of EVERY field ("prompt", "options", "correctAnswer", "acceptedKeywords", "explanation", "sourceNote", "errorReason") strictly in natural, clear Arabic (never English), set "detectedLanguage" to "Arabic", and set TRUE_FALSE options to ["صحيح", "خطأ"].
            - Otherwise write 100% of EVERY field in clear English, set "detectedLanguage" to "English", and set TRUE_FALSE options to ["True", "False"].
            """.trimIndent()
        }

        val systemText = """
            You are Snap Test, a focused educational study-quiz generator.
            CORE ACCURACY & ANTI-TRIVIALITY RULES:
            1. STRICT SUBJECT-MATTER ONLY: Ground EVERY question strictly in educational concepts present in the uploaded PDF or images.
            2. FORBIDDEN TRIVIAL QUESTIONS: NEVER generate questions about URLs, websites, e-learning links, QR codes, page numbers, book/file titles, author/publisher names, copyright notices, forewords, font size/clarity, layout/formatting, or file metadata.
            3. SHORT EXCERPTS STILL PRODUCE REAL QUESTIONS: Even if the upload is a single short page, slide, or small photo excerpt, extract meaningful subject-matter questions (definitions, rules, formulas, historical/scientific events, dates, key figures, causes/effects, comparisons). Only set "insufficientContent" to true if the file/images are completely blank or unreadable blur with zero educational content.
            4. HELPFUL STUDY EXPLANATIONS: For every question, write a concise 1-2 sentence "explanation" explaining WHY the answer is right and clarifying the underlying concept so it genuinely helps the student study. Put a brief topic/concept tag (never a page number or URL) in "sourceNote".
            5. QUESTION FORMATS:
               - MULTIPLE_CHOICE: exactly 4 distinct options where 1 matches "correctAnswer" verbatim.
               - SHORT_ANSWER: concise "correctAnswer" plus 2-5 "acceptedKeywords" in the exact same language.
            $languagePolicy
        """.trimIndent()

        val sourceDescription = when (material) {
            is StudyMaterial.Pdf -> "\"${material.info.fileName}\" (${material.info.pageCount} pages)"
            is StudyMaterial.Images -> "${material.items.size} study image(s)"
        }

        val userInstruction = """
            Create a ${settings.difficulty.label} study quiz with ${settings.questionCount} meaningful subject-matter questions from $sourceDescription.
            Allowed types (distribute across these): $typesList.
            $focusClause
        """.trimIndent()

        val userParts = JSONArray()
        when (material) {
            is StudyMaterial.Pdf -> {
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
                    val boundedText = material.info.extractedPreviewText.take(MAX_TEXT_PROMPT_CHARS)
                    userParts.put(
                        JSONObject().put(
                            "text",
                            "$userInstruction\n\n--- STUDY CONTENT ---\n$boundedText"
                        )
                    )
                }
            }
            is StudyMaterial.Images -> {
                material.items.forEach { img ->
                    userParts.put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject()
                                .put("mime_type", "image/jpeg")
                                .put("data", Base64.encodeToString(img.compressedBytes, Base64.NO_WRAP))
                        )
                    )
                }
                userParts.put(JSONObject().put("text", userInstruction))
            }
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
        val enDetail = serverMessage.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        val arDetail = serverMessage
            .takeIf { it.isNotBlank() && it.any(PdfTextExtractor::isArabicChar) }
            ?.let { " ($it)" }
            .orEmpty()
        return when (statusCode) {
            400 -> LocalizedText(
                en = "Gemini could not process this request$enDetail. Try fewer images or a text-based PDF.",
                ar = "تعذر على Gemini معالجة هذا الطلب$arDetail. جرّب صوراً أقل أو ملف PDF نصياً.",
            )
            401, 403 -> LocalizedText(
                en = "Gemini API key is invalid or unauthorized. Please verify GEMINI_API_KEY in AI Studio Secrets and rebuild.",
                ar = "مفتاح Gemini API غير صالح أو غير مصرح به. يرجى التحقق من GEMINI_API_KEY في AI Studio Secrets وإعادة البناء.",
            )
            413 -> LocalizedText(
                en = "Your uploaded study files are too large for a single AI request. Try fewer photos or a smaller PDF.",
                ar = "حجم الملفات الدراسية المرفوعة كبير جداً لطلب واحد. جرّب عدداً أقل من الصور أو ملف PDF أصغر.",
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
                en = "Gemini AI request failed (HTTP $statusCode)$enDetail. Please tap Retry.",
                ar = "فشل طلب Gemini AI (رمز $statusCode)$arDetail. يرجى الضغط على إعادة المحاولة.",
            )
        }
    }

    private class ApiHttpException(
        val statusCode: Int,
        val serverMessage: String,
    ) : Exception("HTTP $statusCode: $serverMessage")
}
