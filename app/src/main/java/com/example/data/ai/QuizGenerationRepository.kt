package com.example.data.ai

import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.example.data.pdf.PdfDocumentInspector
import com.example.domain.model.GeneratingStage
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
 * Direct Gemini Developer API repository powered by BuildConfig.GEMINI_API_KEY.
 * Sends either bounded extracted text or inline application/pdf bytes (essential for
 * Arabic/CID-encoded PDFs) with strict timeouts, automatic failover, and zero sample fallback.
 */
class GeminiQuizGenerationRepository(
    private val pdfInspector: PdfDocumentInspector,
    private val apiKeyProvider: () -> String = { BuildConfig.GEMINI_API_KEY },
    private val baseUrl: String = DEFAULT_BASE_URL,
) : QuizGenerationRepository {

    companion object {
        private const val TAG = "GeminiQuizRepo"
        private const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private const val PRIMARY_MODEL = "gemini-2.5-flash"
        private const val FALLBACK_MODEL = "gemini-2.5-flash-lite"
        private const val PRIMARY_TIMEOUT_MS = 35_000L
        private const val FALLBACK_TIMEOUT_MS = 30_000L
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
                IllegalStateException(
                    "Gemini API key is missing. Add GEMINI_API_KEY in AI Studio Secrets, rebuild the app, and tap Retry."
                )
            )
        }

        try {
            onStageChanged(GeneratingStage.READING_FILE)
            currentCoroutineContext().ensureActive()

            // Prefer extracted text when rich & already clear (especially for larger files),
            // and use inline PDF upload for <= 10 MB files when CID/Arabic text isn't plain ASCII.
            val useExtractedTextOnly = pdf.hasRichExtractedText &&
                (pdf.fileSizeBytes > MAX_INLINE_PDF_BYTES || pdf.detectedLanguage == StudyLanguage.ENGLISH && pdf.extractedPreviewText.length >= 1200)

            val pdfBytes: ByteArray? = if (!useExtractedTextOnly && pdf.fileSizeBytes <= MAX_INLINE_PDF_BYTES) {
                pdfInspector.readPdfBytesForUpload(pdf.uriString)
            } else {
                null
            }

            if (pdfBytes == null && pdf.extractedPreviewText.length < 120) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Unable to extract enough readable content from this PDF. It may be scanned/image-only or too large to process on device."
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

            val rawModelText = executeWithFailover(
                apiKey = apiKey,
                requestJson = requestJson,
            )

            QuizResponseParser.parse(rawModelText)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Quiz generation timed out", e)
            Result.failure(
                IllegalStateException(
                    "Quiz generation timed out. Check your network connection or try a smaller PDF / fewer questions, then tap Retry."
                )
            )
        } catch (e: SocketTimeoutException) {
            Log.e(TAG, "Socket timeout during Gemini request", e)
            Result.failure(
                IllegalStateException(
                    "Network request timed out while reading your PDF. Please check your connection and tap Retry."
                )
            )
        } catch (e: ApiHttpException) {
            Log.e(TAG, "Gemini HTTP ${e.statusCode}: ${e.message}")
            Result.failure(IllegalStateException(mapHttpError(e.statusCode, e.serverMessage)))
        } catch (e: IOException) {
            Log.e(TAG, "Network I/O error during quiz generation", e)
            Result.failure(
                IllegalStateException(
                    "Network connection failed while reaching Gemini AI. Please check your internet connection and tap Retry."
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected quiz generation error", e)
            Result.failure(
                IllegalStateException(
                    e.localizedMessage ?: "Failed to generate quiz from your PDF. Please tap Retry."
                )
            )
        }
    }

    private suspend fun executeWithFailover(
        apiKey: String,
        requestJson: String,
    ): String {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) {
                callModel(PRIMARY_MODEL, apiKey, requestJson)
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over to $FALLBACK_MODEL")
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiHttpException) {
            if (e.statusCode !in setOf(408, 429, 500, 503, 504)) {
                throw e
            }
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model hit transient HTTP ${e.statusCode}; failing over to $FALLBACK_MODEL")
        } catch (e: SocketTimeoutException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model hit socket timeout; failing over to $FALLBACK_MODEL")
        }

        return withTimeout(FALLBACK_TIMEOUT_MS) {
            callModel(FALLBACK_MODEL, apiKey, requestJson)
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
            ?: throw IllegalStateException("Gemini returned no quiz candidates. Please tap Retry.")
        val first = candidates.optJSONObject(0)
            ?: throw IllegalStateException("Gemini returned an empty response. Please tap Retry.")
        val content = first.optJSONObject("content")
            ?: throw IllegalStateException("Gemini response did not include content. Please tap Retry.")
        val parts = content.optJSONArray("parts")
            ?: throw IllegalStateException("Gemini response parts were empty. Please tap Retry.")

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
            3. If the PDF is blank, unreadable, scanned image without decipherable text, or has no usable study content, set "insufficientContent" to true and explain why concisely in "errorReason" in the user's language (or English).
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
            .put("thinkingConfig", JSONObject().put("thinkingBudget", 0))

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

    private fun mapHttpError(statusCode: Int, serverMessage: String): String {
        val detail = serverMessage.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        return when (statusCode) {
            400 -> "Gemini could not process this PDF request$detail. Try a smaller or text-based PDF."
            401, 403 -> "Gemini API key is invalid or unauthorized. Please verify GEMINI_API_KEY in AI Studio Secrets and rebuild."
            413 -> "This PDF is too large for a single AI request. Please split it into smaller chapters (under 10 MB)."
            429 -> "Gemini API rate limit reached. Please wait a few seconds and tap Retry."
            500, 503, 504 -> "Gemini AI service is temporarily busy. Please tap Retry in a moment."
            else -> "Gemini AI request failed (HTTP $statusCode)$detail. Please tap Retry."
        }
    }

    private class ApiHttpException(
        val statusCode: Int,
        val serverMessage: String,
    ) : Exception("HTTP $statusCode: $serverMessage")
}
