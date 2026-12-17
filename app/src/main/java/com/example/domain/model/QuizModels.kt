package com.example.domain.model

import java.util.Locale

enum class DifficultyLevel(val label: String) {
    EASY("Easy"),
    MEDIUM("Medium"),
    HARD("Hard"),
    MIXED("Mixed"),
}

enum class QuestionType(val label: String, val shortLabel: String) {
    MULTIPLE_CHOICE("Multiple Choice", "MCQ"),
    TRUE_FALSE("True / False", "T/F"),
    SHORT_ANSWER("Short Answer", "Concept"),
}

enum class StudyLanguage(val label: String) {
    ARABIC("Arabic"),
    ENGLISH("English"),
    AUTO("Auto"),
}

enum class GeneratingStage(val stepNumber: Int, val label: String) {
    READING_FILE(1, "Reading PDF file…"),
    EXTRACTING_CONTENT(2, "Extracting study content…"),
    GENERATING_QUESTIONS(3, "Generating grounded questions…"),
}

data class QuizSettings(
    val questionCount: Int = 5,
    val difficulty: DifficultyLevel = DifficultyLevel.MEDIUM,
    val selectedTypes: Set<QuestionType> = setOf(
        QuestionType.MULTIPLE_CHOICE,
        QuestionType.TRUE_FALSE,
    ),
    val topicFocus: String = "",
) {
    companion object {
        const val MIN_QUESTIONS = 3
        const val MAX_QUESTIONS = 25
        val PRESET_COUNTS = listOf(5, 10, 15, 20)
    }
}

data class PdfDocumentInfo(
    val uriString: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val pageCount: Int,
    val extractedPreviewText: String,
    val hasSelectableText: Boolean,
    val detectedLanguage: StudyLanguage = StudyLanguage.AUTO,
) {
    val formattedSize: String
        get() = formatByteSize(fileSizeBytes)

    val hasRichExtractedText: Boolean
        get() = extractedPreviewText.length >= 350
}

fun formatByteSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.2f MB", mb)
}

data class QuizQuestion(
    val id: String,
    val index: Int,
    val type: QuestionType,
    val prompt: String,
    val options: List<String>,
    val correctAnswer: String,
    val acceptedKeywords: List<String> = emptyList(),
    val explanation: String,
    val sourceNote: String = "",
)

data class UserAnswerRecord(
    val question: QuizQuestion,
    val userAnswer: String,
    val isCorrect: Boolean,
)

data class QuizGenerationResult(
    val questions: List<QuizQuestion>,
    val detectedLanguage: StudyLanguage = StudyLanguage.AUTO,
)
