package com.example.ui.localization

import androidx.compose.runtime.staticCompositionLocalOf
import com.example.domain.model.AppLanguage
import com.example.domain.model.DifficultyLevel
import com.example.domain.model.GeneratingStage
import com.example.domain.model.QuestionType
import com.example.domain.model.StudyLanguage

data class SnapStrings(
    val language: AppLanguage,
    val zeroLoginBadge: String,
    val brandTagline: String,
    val uploadPdfTitle: String,
    val uploadPdfSubtitle: String,
    val pickPdfButton: String,
    val swapPdfButton: String,
    val clearFileCd: String,
    val validatingPdfStatus: String,
    val pdfReadyStatus: String,
    val quizSettingsTitle: String,
    val questionCountLabel: String,
    val customCountHint: String,
    val difficultyLabel: String,
    val questionTypesLabel: String,
    val topicFocusLabel: String,
    val topicFocusPlaceholder: String,
    val generateQuizButton: String,
    val privacyWipeNotice: String,
    val sessionWipedBanner: String,
    val dismissCd: String,
    val retryButton: String,
    val generatingSubtitle: String,
    val cancelButton: String,
    val exitWipeButton: String,
    val exitDialogTitle: String,
    val exitDialogBody: String,
    val keepGoingButton: String,
    val checkAnswerButton: String,
    val nextQuestionButton: String,
    val viewResultsButton: String,
    val shortAnswerHint: String,
    val correctFeedbackTitle: String,
    val incorrectPrefix: String,
    val resultsTitle: String,
    val resultsBreakdownTitle: String,
    val finishAndWipeButton: String,
    val newQuizClearButton: String,
    val rightBadge: String,
    val wrongBadge: String,
    val yourAnswerPrefix: String,
    val correctAnswerPrefix: String,
    val pdfMissingError: String,
    val pdfTimeoutError: String,
    val pdfGenericError: String,
    val generationTimeoutError: String,
    val generationEmptyError: String,
    val generationGenericError: String,
    val cdBrandLogo: String,
    val cdPdfStatusIcon: String,
    val cdCorrectAnswer: String,
    val cdWrongAnswer: String,
    val languageToggleCd: String,
) {
    fun pageCountLabel(count: Int): String = when (language) {
        AppLanguage.ENGLISH -> if (count == 1) "1 page" else "$count pages"
        AppLanguage.ARABIC -> when (count) {
            1 -> "صفحة واحدة"
            2 -> "صفحتان"
            in 3..10 -> "$count صفحات"
            else -> "$count صفحة"
        }
    }

    fun questionProgress(current: Int, total: Int): String = when (language) {
        AppLanguage.ENGLISH -> "Question $current of $total"
        AppLanguage.ARABIC -> "السؤال $current من $total"
    }

    fun questionsCountChip(count: Int): String = when (language) {
        AppLanguage.ENGLISH -> "$count questions"
        AppLanguage.ARABIC -> if (count in 3..10) "$count أسئلة" else "$count سؤالاً"
    }

    fun focusChip(topic: String): String = when (language) {
        AppLanguage.ENGLISH -> "Focus: $topic"
        AppLanguage.ARABIC -> "التركيز: $topic"
    }

    fun scoreFraction(correct: Int, total: Int): String = when (language) {
        AppLanguage.ENGLISH -> "$correct / $total correct"
        AppLanguage.ARABIC -> "$correct / $total إجابة صحيحة"
    }

    fun scoreSummary(percentage: Int): String = when (language) {
        AppLanguage.ENGLISH -> when {
            percentage >= 90 -> "Crushed it! Sharp recall."
            percentage >= 75 -> "Strong run! Almost locked in."
            percentage >= 50 -> "Solid progress — review the misses below."
            else -> "Good warm-up — check the explanations below."
        }
        AppLanguage.ARABIC -> when {
            percentage >= 90 -> "أداء ممتاز! استيعاب متقن."
            percentage >= 75 -> "نتيجة رائعة! اقتربت من الإتقان."
            percentage >= 50 -> "تقدم جيد — راجع الأخطاء بالأسفل."
            else -> "بداية جيدة — راجع الشروحات بالأسفل."
        }
    }

    fun difficultyLabel(level: DifficultyLevel): String = when (language) {
        AppLanguage.ENGLISH -> level.label
        AppLanguage.ARABIC -> level.arabicLabel
    }

    fun questionTypeLabel(type: QuestionType): String = when (language) {
        AppLanguage.ENGLISH -> type.label
        AppLanguage.ARABIC -> type.arabicLabel
    }

    fun questionTypeShortLabel(type: QuestionType): String = when (language) {
        AppLanguage.ENGLISH -> type.shortLabel
        AppLanguage.ARABIC -> type.arabicShortLabel
    }

    fun studyLanguageLabel(studyLanguage: StudyLanguage): String = when (language) {
        AppLanguage.ENGLISH -> studyLanguage.label
        AppLanguage.ARABIC -> studyLanguage.arabicLabel
    }

    fun stageLabel(stage: GeneratingStage): String = when (language) {
        AppLanguage.ENGLISH -> stage.label
        AppLanguage.ARABIC -> stage.arabicLabel
    }
}

val EnglishSnapStrings = SnapStrings(
    language = AppLanguage.ENGLISH,
    zeroLoginBadge = "Zero login · Ephemeral session",
    brandTagline = "PDF to practice quiz in seconds. Wiped clean when done.",
    uploadPdfTitle = "Drop in your study PDF",
    uploadPdfSubtitle = "Tap to pick a PDF from your device (max 15 MB)",
    pickPdfButton = "Choose PDF",
    swapPdfButton = "Swap PDF",
    clearFileCd = "Clear file",
    validatingPdfStatus = "Reading & validating PDF…",
    pdfReadyStatus = "PDF validated & ready",
    quizSettingsTitle = "Quiz Settings",
    questionCountLabel = "Questions",
    customCountHint = "Custom (3–25)",
    difficultyLabel = "Difficulty",
    questionTypesLabel = "Question Types",
    topicFocusLabel = "Topic or Chapter Focus (Optional)",
    topicFocusPlaceholder = "e.g., Chapter 4, Photosynthesis, Equations…",
    generateQuizButton = "Generate Quiz",
    privacyWipeNotice = "All PDF references, questions, answers, and scores are held only in volatile memory and wiped completely when you finish.",
    sessionWipedBanner = "Previous session wiped — zero files or answers retained.",
    dismissCd = "Dismiss notification",
    retryButton = "Retry",
    generatingSubtitle = "Grounds every question in your uploaded PDF and matches its language.",
    cancelButton = "Cancel",
    exitWipeButton = "Exit & Wipe",
    exitDialogTitle = "Exit & Wipe Session?",
    exitDialogBody = "Leaving now will wipe your uploaded PDF reference, questions, and current quiz progress from memory.",
    keepGoingButton = "Keep Going",
    checkAnswerButton = "Check Answer",
    nextQuestionButton = "Next Question",
    viewResultsButton = "View Results",
    shortAnswerHint = "Type your short answer…",
    correctFeedbackTitle = "Correct!",
    incorrectPrefix = "Not quite — Answer:",
    resultsTitle = "Quiz Complete",
    resultsBreakdownTitle = "Question Breakdown",
    finishAndWipeButton = "Finish & Wipe Session",
    newQuizClearButton = "New Quiz (Clear Data)",
    rightBadge = "Right",
    wrongBadge = "Wrong",
    yourAnswerPrefix = "Your answer:",
    correctAnswerPrefix = "Correct answer:",
    pdfMissingError = "Please upload a valid PDF study file first.",
    pdfTimeoutError = "Reading this PDF took too long. Please try a smaller or less complex PDF.",
    pdfGenericError = "Failed to inspect the selected PDF.",
    generationTimeoutError = "Quiz generation timed out. Try a smaller PDF or fewer questions, then tap Retry.",
    generationEmptyError = "No questions could be generated from this PDF. Try adjusting your topic focus or file.",
    generationGenericError = "Failed to generate quiz questions. Please tap Retry.",
    cdBrandLogo = "Snap Test app mark",
    cdPdfStatusIcon = "PDF status indicator",
    cdCorrectAnswer = "Correct answer",
    cdWrongAnswer = "Incorrect answer",
    languageToggleCd = "Switch interface language",
)

val ArabicSnapStrings = SnapStrings(
    language = AppLanguage.ARABIC,
    zeroLoginBadge = "بدون تسجيل دخول · جلسة مؤقتة",
    brandTagline = "حوّل ملف PDF إلى اختبار تدريبي في ثوانٍ، ويُمسح بالكامل عند الانتهاء.",
    uploadPdfTitle = "أضف ملف الدراسة PDF",
    uploadPdfSubtitle = "اضغط لاختيار ملف PDF من جهازك (الحد الأقصى 15 ميجابايت)",
    pickPdfButton = "اختيار ملف PDF",
    swapPdfButton = "تغيير الملف",
    clearFileCd = "إزالة الملف",
    validatingPdfStatus = "جاري قراءة وفحص ملف PDF…",
    pdfReadyStatus = "ملف PDF جاهز ومُتحقق منه",
    quizSettingsTitle = "إعدادات الاختبار",
    questionCountLabel = "عدد الأسئلة",
    customCountHint = "مخصص (3–25)",
    difficultyLabel = "مستوى الصعوبة",
    questionTypesLabel = "أنواع الأسئلة",
    topicFocusLabel = "التركيز على موضوع أو فصل (اختياري)",
    topicFocusPlaceholder = "مثال: الفصل الرابع، البناء الضوئي، المعادلات…",
    generateQuizButton = "إنشاء الاختبار",
    privacyWipeNotice = "جميع مراجع PDF والأسئلة والإجابات والنتائج تبقى في الذاكرة المؤقتة فقط وتُمسح بالكامل عند الانتهاء.",
    sessionWipedBanner = "تم مسح الجلسة السابقة بالكامل — لم يُحتفظ بأي ملفات أو إجابات.",
    dismissCd = "إغلاق التنبيه",
    retryButton = "إعادة المحاولة",
    generatingSubtitle = "يتم استخراج كل سؤال بدقة من ملف PDF المرفوع وبنفس لغته.",
    cancelButton = "إلغاء",
    exitWipeButton = "خروج ومسح",
    exitDialogTitle = "إنهاء ومسح الجلسة؟",
    exitDialogBody = "سيؤدي الخروج الآن إلى مسح مرجع ملف PDF والأسئلة وتقدم الاختبار الحالي من الذاكرة.",
    keepGoingButton = "متابعة الاختبار",
    checkAnswerButton = "تحقق من الإجابة",
    nextQuestionButton = "السؤال التالي",
    viewResultsButton = "عرض النتائج",
    shortAnswerHint = "اكتب إجابتك القصيرة هنا…",
    correctFeedbackTitle = "إجابة صحيحة!",
    incorrectPrefix = "إجابة غير دقيقة — الصحيح:",
    resultsTitle = "اكتمل الاختبار",
    resultsBreakdownTitle = "تفصيل الأسئلة",
    finishAndWipeButton = "إنهاء ومسح الجلسة",
    newQuizClearButton = "اختبار جديد (مسح البيانات)",
    rightBadge = "صحيح",
    wrongBadge = "خطأ",
    yourAnswerPrefix = "إجابتك:",
    correctAnswerPrefix = "الإجابة الصحيحة:",
    pdfMissingError = "يرجى رفع ملف دراسة PDF صالح أولاً.",
    pdfTimeoutError = "استغرقت قراءة ملف PDF وقتاً طويلاً. يرجى تجربة ملف أصغر أو أبسط.",
    pdfGenericError = "تعذر فحص ملف PDF المحدد.",
    generationTimeoutError = "انتهت مهلة إنشاء الاختبار. جرّب ملفاً أصغر أو عدداً أقل من الأسئلة ثم اضغط إعادة المحاولة.",
    generationEmptyError = "تعذر إنشاء أسئلة من هذا الملف. جرّب تعديل الموضوع أو اختيار ملف آخر.",
    generationGenericError = "تعذر إنشاء أسئلة الاختبار. يرجى الضغط على إعادة المحاولة.",
    cdBrandLogo = "شعار Snap Test",
    cdPdfStatusIcon = "مؤشر حالة ملف PDF",
    cdCorrectAnswer = "إجابة صحيحة",
    cdWrongAnswer = "إجابة خاطئة",
    languageToggleCd = "تبديل لغة الواجهة",
)

fun stringsFor(language: AppLanguage): SnapStrings = when (language) {
    AppLanguage.ENGLISH -> EnglishSnapStrings
    AppLanguage.ARABIC -> ArabicSnapStrings
}

val LocalSnapStrings = staticCompositionLocalOf { EnglishSnapStrings }
