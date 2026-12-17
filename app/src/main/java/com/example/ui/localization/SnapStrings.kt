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
    val pickImagesButton: String,
    val addMoreImagesButton: String,
    val swapPdfButton: String,
    val clearFileCd: String,
    val removeImageCd: String,
    val validatingPdfStatus: String,
    val validatingImagesStatus: String,
    val pdfReadyStatus: String,
    val imagesReadyStatus: String,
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
    val studyTipLabel: String,
    val resultsTitle: String,
    val resultsBreakdownTitle: String,
    val finishAndWipeButton: String,
    val newQuizClearButton: String,
    val rightBadge: String,
    val wrongBadge: String,
    val yourAnswerPrefix: String,
    val correctAnswerPrefix: String,
    val pdfMissingError: String,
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

    fun imageBatchSummary(count: Int, formattedSize: String): String = when (language) {
        AppLanguage.ENGLISH -> {
            val noun = if (count == 1) "1 photo" else "$count photos"
            "$noun · $formattedSize"
        }
        AppLanguage.ARABIC -> {
            val noun = when (count) {
                1 -> "صورة واحدة"
                2 -> "صورتان"
                in 3..10 -> "$count صور"
                else -> "$count صورة"
            }
            "$noun · $formattedSize"
        }
    }

    fun questionProgress(current: Int, total: Int): String = when (language) {
        AppLanguage.ENGLISH -> "Question $current of $total"
        AppLanguage.ARABIC -> "السؤال $current من $total"
    }

    fun questionNumberTag(number: Int): String = when (language) {
        AppLanguage.ENGLISH -> "Q$number"
        AppLanguage.ARABIC -> "س$number"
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
    brandTagline = "Turn PDFs or study photos into a quiz in seconds. Wiped clean when done.",
    uploadPdfTitle = "Add study PDF or photos",
    uploadPdfSubtitle = "Pick a PDF (max 15 MB) or up to 8 photos of pages, slides, or notes",
    pickPdfButton = "Choose PDF",
    pickImagesButton = "Pick Photos",
    addMoreImagesButton = "Add Photos",
    swapPdfButton = "Swap PDF",
    clearFileCd = "Clear selected material",
    removeImageCd = "Remove image",
    validatingPdfStatus = "Reading & optimizing PDF…",
    validatingImagesStatus = "Optimizing selected photos…",
    pdfReadyStatus = "PDF validated & ready",
    imagesReadyStatus = "Photos optimized & ready",
    quizSettingsTitle = "Quiz Settings",
    questionCountLabel = "Questions",
    customCountHint = "Custom (3–25)",
    difficultyLabel = "Difficulty",
    questionTypesLabel = "Question Types",
    topicFocusLabel = "Topic or Chapter Focus (Optional)",
    topicFocusPlaceholder = "e.g., Chapter 4, Photosynthesis, Equations…",
    generateQuizButton = "Generate Quiz",
    privacyWipeNotice = "All file references, photos, questions, answers, and scores live only in volatile memory and are wiped completely when you finish.",
    sessionWipedBanner = "Previous session wiped — zero files, photos, or answers retained.",
    dismissCd = "Dismiss notification",
    retryButton = "Retry",
    generatingSubtitle = "Builds meaningful study questions directly from your material and matches its language.",
    cancelButton = "Cancel",
    exitWipeButton = "Exit & Wipe",
    exitDialogTitle = "Exit & Wipe Session?",
    exitDialogBody = "Leaving now will wipe your uploaded files, photos, questions, and current quiz progress from memory.",
    keepGoingButton = "Keep Going",
    checkAnswerButton = "Check Answer",
    nextQuestionButton = "Next Question",
    viewResultsButton = "View Results",
    shortAnswerHint = "Type your short answer…",
    correctFeedbackTitle = "Correct!",
    incorrectPrefix = "Not quite — Answer:",
    studyTipLabel = "Study note",
    resultsTitle = "Quiz Complete",
    resultsBreakdownTitle = "Question Breakdown",
    finishAndWipeButton = "Finish & Wipe Session",
    newQuizClearButton = "New Quiz (Clear Data)",
    rightBadge = "Right",
    wrongBadge = "Wrong",
    yourAnswerPrefix = "Your answer:",
    correctAnswerPrefix = "Correct answer:",
    pdfMissingError = "Please upload a PDF or pick at least one study photo first.",
    cdBrandLogo = "Snap Test app mark",
    cdPdfStatusIcon = "Study file status indicator",
    cdCorrectAnswer = "Correct answer",
    cdWrongAnswer = "Incorrect answer",
    languageToggleCd = "Switch interface language",
)

val ArabicSnapStrings = SnapStrings(
    language = AppLanguage.ARABIC,
    zeroLoginBadge = "بدون تسجيل دخول · جلسة مؤقتة",
    brandTagline = "حوّل ملفات PDF أو صور الصفحات والملاحظات إلى اختبار سريع، ويُمسح كل شيء عند الانتهاء.",
    uploadPdfTitle = "أضف ملف PDF أو صور الدراسة",
    uploadPdfSubtitle = "اختر ملف PDF (حتى 15 ميجابايت) أو حتى 8 صور للصفحات والشرائح والملاحظات",
    pickPdfButton = "اختيار PDF",
    pickImagesButton = "اختيار صور",
    addMoreImagesButton = "إضافة صور",
    swapPdfButton = "تغيير الملف",
    clearFileCd = "إزالة المحتوى المحدد",
    removeImageCd = "حذف الصورة",
    validatingPdfStatus = "جاري قراءة وفحص ملف PDF…",
    validatingImagesStatus = "جاري تجهيز وضغط الصور المختارة…",
    pdfReadyStatus = "ملف PDF جاهز ومُتحقق منه",
    imagesReadyStatus = "الصور جاهزة ومضغوطة للإرسال السريع",
    quizSettingsTitle = "إعدادات الاختبار",
    questionCountLabel = "عدد الأسئلة",
    customCountHint = "مخصص (3–25)",
    difficultyLabel = "مستوى الصعوبة",
    questionTypesLabel = "أنواع الأسئلة",
    topicFocusLabel = "التركيز على موضوع أو فصل (اختياري)",
    topicFocusPlaceholder = "مثال: الفصل الرابع، البناء الضوئي، المعادلات…",
    generateQuizButton = "إنشاء الاختبار",
    privacyWipeNotice = "جميع مراجع الملفات والصور والأسئلة والإجابات والنتائج تبقى في الذاكرة المؤقتة فقط وتُمسح بالكامل عند الانتهاء.",
    sessionWipedBanner = "تم مسح الجلسة السابقة بالكامل — لم يُحتفظ بأي ملفات أو صور أو إجابات.",
    dismissCd = "إغلاق التنبيه",
    retryButton = "إعادة المحاولة",
    generatingSubtitle = "يتم استخراج أسئلة تعليمية دقيقة من المحتوى المرفوع مع توضيح الإجابة وبنفس اللغة.",
    cancelButton = "إلغاء",
    exitWipeButton = "خروج ومسح",
    exitDialogTitle = "إنهاء ومسح الجلسة؟",
    exitDialogBody = "سيؤدي الخروج الآن إلى مسح الملفات والصور والأسئلة وتقدم الاختبار الحالي من الذاكرة.",
    keepGoingButton = "متابعة الاختبار",
    checkAnswerButton = "تحقق من الإجابة",
    nextQuestionButton = "السؤال التالي",
    viewResultsButton = "عرض النتائج",
    shortAnswerHint = "اكتب إجابتك القصيرة هنا…",
    correctFeedbackTitle = "إجابة صحيحة!",
    incorrectPrefix = "إجابة غير دقيقة — الصحيح:",
    studyTipLabel = "معلومة تعليمية",
    resultsTitle = "اكتمل الاختبار",
    resultsBreakdownTitle = "تفصيل الأسئلة",
    finishAndWipeButton = "إنهاء ومسح الجلسة",
    newQuizClearButton = "اختبار جديد (مسح البيانات)",
    rightBadge = "صحيح",
    wrongBadge = "خطأ",
    yourAnswerPrefix = "إجابتك:",
    correctAnswerPrefix = "الإجابة الصحيحة:",
    pdfMissingError = "يرجى اختيار ملف PDF أو صورة دراسية واحدة على الأقل أولاً.",
    cdBrandLogo = "شعار Snap Test",
    cdPdfStatusIcon = "مؤشر حالة ملف الدراسة",
    cdCorrectAnswer = "إجابة صحيحة",
    cdWrongAnswer = "إجابة خاطئة",
    languageToggleCd = "تبديل لغة الواجهة",
)

fun stringsFor(language: AppLanguage): SnapStrings = when (language) {
    AppLanguage.ENGLISH -> EnglishSnapStrings
    AppLanguage.ARABIC -> ArabicSnapStrings
}

val LocalSnapStrings = staticCompositionLocalOf { EnglishSnapStrings }
