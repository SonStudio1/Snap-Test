package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.GeminiQuizGenerationRepository
import com.example.data.ai.QuizResponseParser
import com.example.data.pdf.PdfDocumentInspector
import com.example.data.pdf.PdfTextExtractor
import com.example.domain.QuizGrader
import com.example.domain.model.AppLanguage
import com.example.domain.model.LocalizedSnapException
import com.example.domain.model.PdfDocumentInfo
import com.example.domain.model.QuestionType
import com.example.domain.model.QuizQuestion
import com.example.domain.model.QuizSettings
import com.example.domain.model.StudyImageInfo
import com.example.domain.model.StudyLanguage
import com.example.domain.model.StudyMaterial
import com.example.ui.localization.stringsFor
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SnapTestUnitTests {

    @Test
    fun `gemini repository uses gemini-3_5-flash-lite exclusively`() {
        assertEquals("gemini-3.5-flash-lite", GeminiQuizGenerationRepository.MODEL_NAME)
    }

    @Test
    fun `pdf extractor rejects non-pdf bytes`() {
        val summary = PdfTextExtractor.inspectBytes("hello world".toByteArray())
        assertFalse(summary.hasPdfHeader)
    }

    @Test
    fun `pdf extractor detects encrypted pdf`() {
        val fakeEncrypted = "%PDF-1.7\n1 0 obj << /Filter /Standard /O (abc) /U (def) /Encrypt 2 0 R >> endobj".toByteArray()
        val summary = PdfTextExtractor.inspectBytes(fakeEncrypted)
        assertTrue(summary.hasPdfHeader)
        assertTrue(summary.isEncrypted)
    }

    @Test
    fun `pdf extractor extracts literal Tj text and detects English`() {
        val fakePdf = "%PDF-1.4\n1 0 obj << /Type /Font >> endobj\nBT (Photosynthesis converts light energy into chemical energy) Tj ET".toByteArray()
        val summary = PdfTextExtractor.inspectBytes(fakePdf)
        assertTrue(summary.hasPdfHeader)
        assertTrue(summary.hasTextOperators)
        assertTrue(summary.extractedText.contains("Photosynthesis"))
        assertEquals(StudyLanguage.ENGLISH, summary.detectedLanguage)
    }

    @Test
    fun `pdf extractor detects Arabic from UTF-16BE hex string or filename`() {
        val arabicHex = "062706440641064A0632064A06270621002006270644062D062F064A062B0629"
        val fakePdf = "%PDF-1.5\n1 0 obj << /Type /Font >> endobj\nBT <FEFF$arabicHex> Tj ET".toByteArray()
        val summary = PdfTextExtractor.inspectBytes(fakePdf)
        assertTrue(summary.hasPdfHeader)
        assertEquals(StudyLanguage.ARABIC, summary.detectedLanguage)
    }

    @Test
    fun `pdf extractor handles large 4MB byte payload quickly without regex hang`() {
        val header = "%PDF-1.5\n1 0 obj << /Type /Font >> endobj\nBT (Biology study guide) Tj ET\n".toByteArray()
        val largeBytes = ByteArray(4 * 1024 * 1024) { '['.code.toByte() }
        System.arraycopy(header, 0, largeBytes, 0, header.size)

        val startMs = System.currentTimeMillis()
        val summary = PdfTextExtractor.inspectBytes(largeBytes)
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue(summary.hasPdfHeader)
        assertTrue("Expected fast extraction under 1500ms, took ${elapsedMs}ms", elapsedMs < 1500L)
    }

    @Test
    fun `isCleanReadableText distinguishes clean study text from short or garbled text`() {
        val longStudy = "Photosynthesis is the biochemical process in chloroplasts that transforms light energy into chemical energy stored in glucose molecules. ".repeat(5)
        assertTrue(PdfTextExtractor.isCleanReadableText(longStudy))
        assertFalse(PdfTextExtractor.isCleanReadableText("Too short"))
    }

    @Test
    fun `quiz response parser parses Arabic quiz with Arabic True False options`() {
        val payload = """
            ```json
            {
              "detectedLanguage": "Arabic",
              "questions": [
                {
                  "id": "q1",
                  "type": "TRUE_FALSE",
                  "prompt": "عملية البناء الضوئي تحدث في البلاستيدات الخضراء.",
                  "correctAnswer": "صحيح",
                  "explanation": "تتم عملية البناء الضوئي داخل البلاستيدات الخضراء."
                }
              ]
            }
            ```
        """.trimIndent()

        val result = QuizResponseParser.parse(payload)
        assertTrue(result.isSuccess)
        val parsed = result.getOrThrow()
        assertEquals(StudyLanguage.ARABIC, parsed.detectedLanguage)
        assertEquals(listOf("صحيح", "خطأ"), parsed.questions.first().options)
        assertEquals("صحيح", parsed.questions.first().correctAnswer)
    }

    @Test
    fun `quiz response parser surfaces insufficientContent error without English leakage into Arabic`() {
        val payload = """
            {
              "insufficientContent": true,
              "errorReason": "This file contains only a blank cover.",
              "detectedLanguage": "English",
              "questions": []
            }
        """.trimIndent()

        val result = QuizResponseParser.parse(payload)
        assertTrue(result.isFailure)
        val ex = result.exceptionOrNull() as? LocalizedSnapException
        assertTrue(ex != null)
        assertTrue(ex!!.localized.en.contains("blank cover"))
        assertFalse(ex.localized.ar.contains("blank cover"))
        assertTrue(ex.localized.ar.any(PdfTextExtractor::isArabicChar))
    }

    @Test
    fun `gemini request body includes anti-triviality rules, strict Arabic policy, and multi-image parts`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GeminiQuizGenerationRepository(PdfDocumentInspector(context))
        val images = StudyMaterial.Images(
            listOf(
                StudyImageInfo(
                    id = "1",
                    uriString = "content://img/1",
                    fileName = "page1.jpg",
                    originalSizeBytes = 1000L,
                    compressedBytes = byteArrayOf(1, 2, 3),
                    width = 800,
                    height = 600,
                    thumbnailBytes = byteArrayOf(1),
                ),
                StudyImageInfo(
                    id = "2",
                    uriString = "content://img/2",
                    fileName = "page2.jpg",
                    originalSizeBytes = 1200L,
                    compressedBytes = byteArrayOf(4, 5, 6),
                    width = 800,
                    height = 600,
                    thumbnailBytes = byteArrayOf(2),
                ),
            )
        )

        val bodyJson = repo.buildGeminiRequestBody(
            material = images,
            settings = QuizSettings(questionCount = 5),
            appLanguage = AppLanguage.ARABIC,
        )
        val root = JSONObject(bodyJson)
        val systemText = root.getJSONObject("systemInstruction")
            .getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue(systemText.contains("FORBIDDEN TRIVIAL QUESTIONS"))
        assertTrue(systemText.contains("STRICT ARABIC OUTPUT POLICY"))

        val parts = root.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals(3, parts.length())
        assertEquals("image/jpeg", parts.getJSONObject(0).getJSONObject("inline_data").getString("mime_type"))
        assertEquals("image/jpeg", parts.getJSONObject(1).getJSONObject("inline_data").getString("mime_type"))
    }

    @Test
    fun `quiz grader grades Arabic short answer and Arabic true false accurately`() {
        val sa = QuizQuestion(
            id = "sa_ar",
            index = 0,
            type = QuestionType.SHORT_ANSWER,
            prompt = "ما العضية المسؤولة عن إنتاج الطاقة في الخلية؟",
            options = emptyList(),
            correctAnswer = "الميتوكوندريا",
            acceptedKeywords = listOf("الميتوكوندريا", "ميتوكوندريا"),
            explanation = "الميتوكوندريا تنتج جزيئات ATP.",
        )
        assertTrue(QuizGrader.isAnswerCorrect(sa, "الميتوكوندريا"))
        assertFalse(QuizGrader.isAnswerCorrect(sa, "النواة"))

        val tf = QuizQuestion(
            id = "tf_ar",
            index = 1,
            type = QuestionType.TRUE_FALSE,
            prompt = "سؤال تجريبي",
            options = listOf("صحيح", "خطأ"),
            correctAnswer = "صحيح",
            explanation = "شرح",
        )
        assertTrue(QuizGrader.isAnswerCorrect(tf, "صحيح"))
        assertFalse(QuizGrader.isAnswerCorrect(tf, "خطأ"))
    }

    @Test
    fun `gemini repository returns localized error when API key is missing`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GeminiQuizGenerationRepository(
            pdfInspector = PdfDocumentInspector(context),
            apiKeyProvider = { "MY_GEMINI_API_KEY" },
        )
        val pdf = StudyMaterial.Pdf(
            PdfDocumentInfo(
                uriString = "content://test/doc.pdf",
                fileName = "doc.pdf",
                fileSizeBytes = 1024L,
                pageCount = 2,
                extractedPreviewText = "Sample chemistry study notes",
                hasSelectableText = true,
                detectedLanguage = StudyLanguage.ENGLISH,
            )
        )

        val result = repo.generateQuiz(pdf, QuizSettings(), AppLanguage.ARABIC)
        assertTrue(result.isFailure)
        val ex = result.exceptionOrNull() as? LocalizedSnapException
        assertTrue(ex != null)
        assertTrue(ex!!.localized.en.contains("API key", ignoreCase = true))
        assertTrue(ex.localized.ar.contains("GEMINI_API_KEY"))
    }

    @Test
    fun `bilingual strings resolve Arabic and English labels cleanly`() {
        val en = stringsFor(AppLanguage.ENGLISH)
        val ar = stringsFor(AppLanguage.ARABIC)
        assertEquals("Generate Quiz", en.generateQuizButton)
        assertEquals("إنشاء الاختبار", ar.generateQuizButton)
        assertEquals("Pick Photos", en.pickImagesButton)
        assertEquals("اختيار صور", ar.pickImagesButton)
        assertEquals("Q1", en.questionNumberTag(1))
        assertEquals("س1", ar.questionNumberTag(1))
    }
}
