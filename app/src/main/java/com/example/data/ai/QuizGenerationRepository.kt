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

class GeminiQuizGenerationRepository(
    private val pdfInspector: PdfDocumentInspector,
    private val apiKeyProvider: () -> String = { BuildConfig.GEMINI_API_KEY },
    private val baseUrl: String = DEFAULT_BASE_URL,
) : QuizGenerationRepository {

    companion object {
        private const val TAG = "GeminiQuizRepo"
        private const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        const val MODEL_NAME = "gemini-3.5-flash-lite"
        private const val PRIMARY_TIMEOUT_MS = 28_000L
        private const val RETRY_TIMEOUT_MS = 25_000L
        private const val MAX_INLINE_PDF_BYTES = 8L * 1024L * 1024L
        private const val MAX_TEXT_PROMPT_CHARS = 14_000
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .retryOnConnectionFailure(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(32, TimeUnit.SECONDS)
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
                    val cleanExtractedText = sanitizeExtractedPdfText(pdf.extractedPreviewText)
                    val isExtractedTextClean = cleanExtractedText.length >= 180 &&
                        !looksGarbled(cleanExtractedText)

                    val bytes = if (pdf.fileSizeBytes <= MAX_INLINE_PDF_BYTES && !isExtractedTextClean) {
                        pdfInspector.readPdfBytesForUpload(pdf.uriString)
                    } else if (pdf.fileSizeBytes <= MAX_INLINE_PDF_BYTES && cleanExtractedText.length < 180) {
                        pdfInspector.readPdfBytesForUpload(pdf.uriString)
                    } else {
                        null
                    }

                    if (bytes == null && cleanExtractedText.length < 80) {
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

            val parsedResult = QuizResponseParser.parse(rawModelText)
            parsedResult.map { result ->
                val filtered = result.questions.filter { q ->
                    !isTrivialOrMetaQuestion(q.prompt) &&
                        (appLanguage != AppLanguage.ARABIC || q.prompt.any(PdfTextExtractor::isArabicChar))
                }
                if (filtered.isNotEmpty()) {
                    result.copy(
                        questions = filtered.take(settings.questionCount.coerceAtLeast(1))
                            .mapIndexed { idx, item -> item.copy(index = idx) },
                        detectedLanguage = if (appLanguage == AppLanguage.ARABIC) StudyLanguage.ARABIC else result.detectedLanguage,
                    )
                } else {
                    result.copy(
                        questions = result.questions.take(settings.questionCount.coerceAtLeast(1))
                            .mapIndexed { idx, item -> item.copy(index = idx) },
                        detectedLanguage = if (appLanguage == AppLanguage.ARABIC) StudyLanguage.ARABIC else result.detectedLanguage,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Quiz generation timed out", e)
            Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Connection timed out. Please check your network or try fewer questions, then tap Retry.",
                        ar = "انتهت مهلة الاتصال. تحقق من الإنترنت أو قلل عدد الأسئلة ثم اضغط إعادة المحاولة.",
                    )
                )
            )
        } catch (e: SocketTimeoutException) {
            Log.e(TAG, "Socket timeout during Gemini request", e)
            Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Network request timed out on a slow connection. Your files are still ready — tap Retry.",
                        ar = "انتهت مهلة الشبكة بسبب بطء الاتصال. ملفاتك محفوظة — اضغط إعادة المحاولة.",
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

    private fun sanitizeExtractedPdfText(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .lines()
            .filterNot { line ->
                val trimmed = line.trim()
                trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true) ||
                    trimmed.contains("e-learning", ignoreCase = true) ||
                    trimmed.equals("e-learning", ignoreCase = true)
            }
            .joinToString("\n")
            .trim()
    }

    private fun looksGarbled(text: String): Boolean {
        val nonWhitespace = text.filterNot { it.isWhitespace() }
        if (nonWhitespace.isEmpty()) return true
        val weirdCount = nonWhitespace.count { ch ->
            !ch.isLetterOrDigit() && ch !in setOf('.', ',', '،', ':', '؛', '-', '(', ')', '/', 'ـ', '«', '»', '"', '\'')
        }
        return (weirdCount.toDouble() / nonWhitespace.length) > 0.25
    }

    private fun isTrivialOrMetaQuestion(prompt: String): Boolean {
        val lower = prompt.lowercase()
        val forbiddenTokens = listOf(
            "extracted text", "garbled", "url", "website", "link", "page number",
            "book title", "file name", "font", "format", "metadata", "pdf",
            "الرابط", "الموقع", "رقم الصفحة", "اسم الكتاب", "اسم الملف", "الخط",
            "النص المستخرج", "جودة الملف", "وضوح الخط", "المؤلف"
        )
        return forbiddenTokens.any { lower.contains(it) }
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
            Log.w(TAG, "$MODEL_NAME timed out after ${PRIMARY_TIMEOUT_MS}ms; retrying once")
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiHttpException) {
            if (e.statusCode !in setOf(408, 429, 500, 503, 504)) {
                throw e
            }
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$MODEL_NAME hit transient HTTP ${e.statusCode}; retrying once")
        } catch (e: SocketTimeoutException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$MODEL_NAME hit socket timeout; retrying once")
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$MODEL_NAME hit transient I/O error; retrying once", e)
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
            "Cover core academic concepts, definitions, principles, historical/scientific events, dates, figures, causes/effects, and comparisons."
        }

        val strictArabicRequired = appLanguage == AppLanguage.ARABIC ||
            material.detectedLanguage == StudyLanguage.ARABIC

        val languagePolicy = if (strictArabicRequired) {
            """
            STRICT ARABIC OUTPUT POLICY (NON-NEGOTIABLE):
            - You MUST write 100% of EVERY field ("prompt", every entry in "options", "correctAnswer", "acceptedKeywords", "explanation", "sourceNote", and "errorReason") strictly in natural, clear Arabic. NEVER write English sentences, English options, or English meta-questions.
            - Set "detectedLanguage" to "Arabic".
            - For TRUE_FALSE questions, "options" MUST be ["صحيح", "خطأ"] and "correctAnswer" MUST be "صحيح" or "خطأ".
            """.trimIndent()
        } else {
            """
            STRICT LANGUAGE MATCHING POLICY:
            - If the study material contains Arabic text, write 100% of EVERY field strictly in natural Arabic, set "detectedLanguage" to "Arabic", and set TRUE_FALSE options to ["صحيح", "خطأ"].
            - Otherwise write 100% of EVERY field in clear English, set "detectedLanguage" to "English", and set TRUE_FALSE options to ["True", "False"].
            """.trimIndent()
        }

        val systemText = """
            You are Snap Test, an academic study-quiz generator.
            STRICT RULES:
            1. ACADEMIC SUBJECT MATTER ONLY: Every question must test genuine educational facts, definitions, concepts, events, dates, figures, rules, or comparisons from the study material.
            2. ZERO TRIVIAL / META QUESTIONS: NEVER ask about URLs, websites, e-learning links, page numbers, book/file titles, author/publisher forewords, font clarity, formatting, or extracted text quality.
            3. EVEN SHORT OR SINGLE-PAGE INPUTS: Generate real subject-matter questions from whatever educational content is present, even on a single page or short excerpt.
            4. HELPFUL EXPLANATIONS: Include a concise 1-2 sentence "explanation" clarifying why the answer is correct.
            $languagePolicy
        """.trimIndent()

        val targetCount = settings.questionCount.coerceAtLeast(1)
        val userInstruction = """
            Create a ${settings.difficulty.label} quiz with exactly $targetCount meaningful subject-matter questions.
            Allowed types: $typesList.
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
                    val boundedText = sanitizeExtractedPdfText(material.info.extractedPreviewText)
                        .take(MAX_TEXT_PROMPT_CHARS)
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
