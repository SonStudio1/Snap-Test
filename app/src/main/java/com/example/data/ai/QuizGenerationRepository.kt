package com.example.data.ai

import com.example.domain.model.PdfDocumentInfo
import com.example.domain.model.QuestionType
import com.example.domain.model.QuizGenerationResult
import com.example.domain.model.QuizQuestion
import com.example.domain.model.QuizSettings
import kotlinx.coroutines.delay

/**
 * Single AI generation abstraction so real Firebase AI Logic or sample mode
 * can be swapped cleanly without touching ViewModel or UI code.
 */
interface QuizGenerationRepository {
    suspend fun generateQuiz(
        pdf: PdfDocumentInfo,
        settings: QuizSettings,
    ): Result<QuizGenerationResult>
}

/**
 * Placeholder repository used when Firebase setup is not enabled.
 * Generates clearly labeled sample quiz items respecting the user's PDF metadata
 * and quiz configuration so every flow remains testable end-to-end.
 */
class SampleQuizGenerationRepository : QuizGenerationRepository {

    override suspend fun generateQuiz(
        pdf: PdfDocumentInfo,
        settings: QuizSettings,
    ): Result<QuizGenerationResult> {
        delay(450)

        val types = settings.selectedTypes.ifEmpty {
            setOf(QuestionType.MULTIPLE_CHOICE)
        }.toList()

        val focusLabel = settings.topicFocus.trim().ifBlank {
            pdf.fileName.substringBeforeLast('.')
        }

        val snippet = pdf.extractedPreviewText
            .takeIf { it.length >= 24 }
            ?.take(110)
            ?.let { "\"$it…\"" }

        val questions = (0 until settings.questionCount).map { idx ->
            val type = types[idx % types.size]
            val qNumber = idx + 1
            val diffTag = settings.difficulty.label

            when (type) {
                QuestionType.MULTIPLE_CHOICE -> QuizQuestion(
                    id = "sample_mcq_$qNumber",
                    index = idx,
                    type = QuestionType.MULTIPLE_CHOICE,
                    prompt = "[Sample $diffTag Q$qNumber] Based on \"$focusLabel\" (${pdf.pageCount} pages), which study strategy best reinforces core definitions during a quick review?",
                    options = listOf(
                        "Active recall with self-testing and concise explanations",
                        "Passive rereading of headings without checking comprehension",
                        "Skipping practice questions until after the exam",
                        "Memorizing page numbers instead of underlying concepts",
                    ),
                    correctAnswer = "Active recall with self-testing and concise explanations",
                    explanation = "Sample explanation: Active recall tests retrieval directly and highlights weak spots immediately. Connect Firebase AI Logic to generate questions directly from your PDF text" +
                        (snippet?.let { " (detected excerpt: $it)." } ?: "."),
                    sourceNote = "Sample Mode · ${pdf.fileName}",
                    isSample = true,
                )

                QuestionType.TRUE_FALSE -> {
                    val isTrueExpected = idx % 2 == 0
                    QuizQuestion(
                        id = "sample_tf_$qNumber",
                        index = idx,
                        type = QuestionType.TRUE_FALSE,
                        prompt = if (isTrueExpected) {
                            "[Sample $diffTag Q$qNumber] True or False: Reviewing wrong answers with immediate explanations improves retention for \"$focusLabel\"."
                        } else {
                            "[Sample $diffTag Q$qNumber] True or False: Guessing without checking explanations is enough to verify mastery of \"$focusLabel\"."
                        },
                        options = listOf("True", "False"),
                        correctAnswer = if (isTrueExpected) "True" else "False",
                        explanation = if (isTrueExpected) {
                            "Sample explanation: Immediate feedback closes misconceptions right after each attempt. Enable Firebase AI Logic to ground every True/False item in \"${pdf.fileName}\"."
                        } else {
                            "Sample explanation: Checking why an answer is wrong is essential for mastery. Enable Firebase AI Logic to verify statements directly against your uploaded PDF."
                        },
                        sourceNote = "Sample Mode · ${pdf.fileName}",
                        isSample = true,
                    )
                }

                QuestionType.SHORT_ANSWER -> QuizQuestion(
                    id = "sample_sa_$qNumber",
                    index = idx,
                    type = QuestionType.SHORT_ANSWER,
                    prompt = "[Sample $diffTag Q$qNumber] In one short phrase, what key study technique helps you spot gaps before test day when reviewing \"$focusLabel\"? (Hint: active recall)",
                    options = emptyList(),
                    correctAnswer = "Active recall",
                    acceptedKeywords = listOf("active", "recall", "self", "test", "practice"),
                    explanation = "Sample explanation: Active recall (or self-testing) exposes knowledge gaps fast. Enable Firebase AI Logic to grade concept checks against your PDF notes.",
                    sourceNote = "Sample Mode · ${pdf.fileName}",
                    isSample = true,
                )
            }
        }

        return Result.success(
            QuizGenerationResult(
                questions = questions,
                isSampleMode = true,
                noticeMessage = "Sample Mode: AI quiz generation from PDF content requires Firebase AI Logic. Showing clearly labeled sample questions.",
            )
        )
    }
}
