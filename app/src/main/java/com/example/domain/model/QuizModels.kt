package com.example.domain.model

import java.util.Locale

enum class AppLanguage(val code: String, val toggleLabel: String) {
    ENGLISH("en", "العربية"),
    ARABIC("ar", "EN"),
}

data class LocalizedText(
    val en: String,
    val ar: String,
) {
    fun resolve(language: AppLanguage): String = when (language) {
        AppLanguage.ENGLISH -> en
        AppLanguage.ARABIC -> ar
    }
}

class LocalizedSnapException(
    val localized: LocalizedText,
) : IllegalStateException(localized.en)

enum class DifficultyLevel(val label: String, val arabicLabel: String) {
    EASY("Easy", "سهل"),
    MEDIUM("Medium", "متوسط"),
    HARD("Hard", "صعب"),
    MIXED("Mixed", "متنوع"),
}

enum class QuestionType(
    val label: String,
    val arabicLabel: String,
    val shortLabel: String,
    val arabicShortLabel: String,
) {
    MULTIPLE_CHOICE("Multiple Choice", "اختيار من متعدد", "MCQ", "اختيار"),
    TRUE_FALSE("True / False", "صح / خطأ", "T/F", "صح/خطأ"),
    SHORT_ANSWER("Short Answer", "إجابة قصيرة", "Concept", "مفهوم"),
}

enum class StudyLanguage(val label: String, val arabicLabel: String) {
    ARABIC("Arabic", "العربية"),
    ENGLISH("English", "الإنجليزية"),
    AUTO("Auto", "تلقائي"),
}

enum class GeneratingStage(val stepNumber: Int, val label: String, val arabicLabel: String) {
    READING_FILE(1, "Reading PDF file…", "قراءة ملف PDF…"),
    EXTRACTING_CONTENT(2, "Extracting study content…", "استخراج المحتوى الدراسي…"),
    GENERATING_QUESTIONS(3, "Generating grounded questions…", "إنشاء الأسئلة المعتمدة…"),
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
