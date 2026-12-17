package com.example

import com.example.data.ai.QuizResponseParser
import com.example.data.pdf.PdfTextExtractor
import com.example.domain.QuizGrader
import com.example.domain.model.QuestionType
import com.example.domain.model.QuizQuestion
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
    fun `pdf extractor extracts literal Tj text operators`() {
        val fakePdf = "%PDF-1.4\n1 0 obj << /Type /Font >> endobj\nBT (Photosynthesis converts light energy) Tj ET".toByteArray()
        val summary = PdfTextExtractor.inspectBytes(fakePdf)
        assertTrue(summary.hasPdfHeader)
        assertTrue(summary.hasTextOperators)
        assertTrue(summary.extractedText.contains("Photosynthesis"))
    }

    @Test
    fun `quiz response parser parses valid json and strips code fences`() {
        val payload = """
            ```json
            {
              "questions": [
                {
                  "id": "q1",
                  "type": "MULTIPLE_CHOICE",
                  "prompt": "What is the powerhouse of the cell?",
                  "options": ["Mitochondria", "Nucleus", "Ribosome", "Golgi"],
                  "correctAnswer": "Mitochondria",
                  "explanation": "Mitochondria generate ATP."
                },
                {
                  "id": "q2",
                  "type": "TRUE_FALSE",
                  "prompt": "Water boils at 100C at sea level.",
                  "correctAnswer": "True",
                  "explanation": "Standard boiling point is 100C."
                }
              ]
            }
            ```
        """.trimIndent()

        val result = QuizResponseParser.parse(payload)
        assertTrue(result.isSuccess)
        val questions = result.getOrThrow()
        assertEquals(2, questions.size)
        assertEquals(QuestionType.MULTIPLE_CHOICE, questions[0].type)
        assertEquals(QuestionType.TRUE_FALSE, questions[1].type)
        assertEquals(listOf("True", "False"), questions[1].options)
    }

    @Test
    fun `quiz response parser fails cleanly on malformed json`() {
        val result = QuizResponseParser.parse("{ not valid json")
        assertTrue(result.isFailure)
    }

    @Test
    fun `quiz grader grades short answer using accepted keywords`() {
        val sa = QuizQuestion(
            id = "sa1",
            index = 0,
            type = QuestionType.SHORT_ANSWER,
            prompt = "Name the study method.",
            options = emptyList(),
            correctAnswer = "Active recall",
            acceptedKeywords = listOf("active", "recall"),
            explanation = "Tests memory retrieval.",
        )

        assertTrue(QuizGrader.isAnswerCorrect(sa, "I use active recall!"))
        assertFalse(QuizGrader.isAnswerCorrect(sa, "   "))
        assertFalse(QuizGrader.isAnswerCorrect(sa, "passive highlighting"))
    }
}
