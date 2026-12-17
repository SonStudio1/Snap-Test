package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.GeminiQuizGenerationRepository
import com.example.data.ai.QuizGenerationRepository
import com.example.data.media.ImageBatchValidationResult
import com.example.data.media.StudyImageInspector
import com.example.data.pdf.PdfDocumentInspector
import com.example.data.pdf.PdfTextExtractor
import com.example.data.pdf.PdfValidationResult
import com.example.domain.QuizGrader
import com.example.domain.model.AppLanguage
import com.example.domain.model.DifficultyLevel
import com.example.domain.model.GeneratingStage
import com.example.domain.model.LocalizedSnapException
import com.example.domain.model.LocalizedText
import com.example.domain.model.QuestionType
import com.example.domain.model.QuizQuestion
import com.example.domain.model.QuizSettings
import com.example.domain.model.StudyLanguage
import com.example.domain.model.StudyMaterial
import com.example.domain.model.UserAnswerRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.Locale
import kotlin.math.roundToInt

sealed interface SnapTestScreenState {
    data class Setup(
        val selectedMaterial: StudyMaterial? = null,
        val isInspectingMaterial: Boolean = false,
        val inspectingImages: Boolean = false,
        val materialError: LocalizedText? = null,
        val generationError: LocalizedText? = null,
        val settings: QuizSettings = QuizSettings(),
        val customCountText: String = "",
        val sessionJustWiped: Boolean = false,
    ) : SnapTestScreenState

    data class Generating(
        val material: StudyMaterial,
        val settings: QuizSettings,
        val stage: GeneratingStage = GeneratingStage.READING_FILE,
    ) : SnapTestScreenState

    data class InQuiz(
        val sourceTitle: String,
        val questions: List<QuizQuestion>,
        val currentIndex: Int = 0,
        val draftAnswer: String = "",
        val submittedRecord: UserAnswerRecord? = null,
        val completedRecords: List<UserAnswerRecord> = emptyList(),
        val detectedLanguage: StudyLanguage = StudyLanguage.AUTO,
        val showExitConfirmation: Boolean = false,
    ) : SnapTestScreenState {
        val currentQuestion: QuizQuestion get() = questions[currentIndex]
        val isLastQuestion: Boolean get() = currentIndex == questions.lastIndex
        val progressFraction: Float
            get() = if (questions.isEmpty()) 0f else (currentIndex + if (submittedRecord != null) 1 else 0).toFloat() / questions.size.toFloat()
    }

    data class Results(
        val sourceTitle: String,
        val records: List<UserAnswerRecord>,
        val correctCount: Int,
        val totalCount: Int,
        val percentageScore: Int,
        val detectedLanguage: StudyLanguage = StudyLanguage.AUTO,
    ) : SnapTestScreenState
}

class SnapTestViewModel @JvmOverloads constructor(
    application: Application,
    private val pdfInspector: PdfDocumentInspector = PdfDocumentInspector(application),
    private val imageInspector: StudyImageInspector = StudyImageInspector(application),
    private val repository: QuizGenerationRepository = GeminiQuizGenerationRepository(pdfInspector),
) : AndroidViewModel(application) {

    companion object {
        private const val OVERALL_GENERATION_TIMEOUT_MS = 75_000L

        private fun defaultDeviceLanguage(): AppLanguage =
            if (Locale.getDefault().language.startsWith("ar", ignoreCase = true)) {
                AppLanguage.ARABIC
            } else {
                AppLanguage.ENGLISH
            }
    }

    private val _uiState = MutableStateFlow<SnapTestScreenState>(SnapTestScreenState.Setup())
    val uiState: StateFlow<SnapTestScreenState> = _uiState.asStateFlow()

    private val _appLanguage = MutableStateFlow(defaultDeviceLanguage())
    val appLanguage: StateFlow<AppLanguage> = _appLanguage.asStateFlow()

    private var userOverrodeLanguage = false
    private var materialInspectionJob: Job? = null
    private var generationJob: Job? = null

    fun toggleAppLanguage() {
        userOverrodeLanguage = true
        _appLanguage.value = when (_appLanguage.value) {
            AppLanguage.ENGLISH -> AppLanguage.ARABIC
            AppLanguage.ARABIC -> AppLanguage.ENGLISH
        }
    }

    fun onPdfSelected(uri: Uri?) {
        if (uri == null) return
        materialInspectionJob?.cancel()
        generationJob?.cancel()

        val currentSetup = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
        _uiState.value = currentSetup.copy(
            isInspectingMaterial = true,
            inspectingImages = false,
            materialError = null,
            generationError = null,
            sessionJustWiped = false,
        )

        materialInspectionJob = viewModelScope.launch {
            try {
                when (val result = withTimeout(15_000L) { pdfInspector.inspect(uri) }) {
                    is PdfValidationResult.Valid -> {
                        applyDetectedStudyLanguage(result.info.detectedLanguage)
                        val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                        _uiState.value = latest.copy(
                            selectedMaterial = StudyMaterial.Pdf(result.info),
                            isInspectingMaterial = false,
                            inspectingImages = false,
                            materialError = null,
                            generationError = null,
                        )
                    }

                    is PdfValidationResult.Invalid -> {
                        val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                        _uiState.value = latest.copy(
                            isInspectingMaterial = false,
                            inspectingImages = false,
                            materialError = result.localizedMessage,
                        )
                    }
                }
            } catch (_: TimeoutCancellationException) {
                val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                _uiState.value = latest.copy(
                    isInspectingMaterial = false,
                    inspectingImages = false,
                    materialError = LocalizedText(
                        en = "Reading this PDF took too long. Please try a smaller or less complex PDF.",
                        ar = "استغرقت قراءة ملف PDF وقتاً طويلاً. يرجى تجربة ملف أصغر أو أبسط.",
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                _uiState.value = latest.copy(
                    isInspectingMaterial = false,
                    inspectingImages = false,
                    materialError = toLocalizedError(
                        throwable = e,
                        fallback = LocalizedText(
                            en = "Failed to inspect the selected PDF.",
                            ar = "تعذر فحص ملف PDF المحدد.",
                        ),
                    ),
                )
            }
        }
    }

    fun onImagesSelected(uris: List<Uri>) {
        if (uris.isEmpty()) return
        materialInspectionJob?.cancel()
        generationJob?.cancel()

        val currentSetup = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
        val existingImages = (currentSetup.selectedMaterial as? StudyMaterial.Images)?.items.orEmpty()

        _uiState.value = currentSetup.copy(
            isInspectingMaterial = true,
            inspectingImages = true,
            materialError = null,
            generationError = null,
            sessionJustWiped = false,
        )

        materialInspectionJob = viewModelScope.launch {
            try {
                when (val result = withTimeout(20_000L) { imageInspector.inspectBatch(uris, existingImages) }) {
                    is ImageBatchValidationResult.Valid -> {
                        val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                        _uiState.value = latest.copy(
                            selectedMaterial = if (result.items.isNotEmpty()) {
                                StudyMaterial.Images(result.items)
                            } else {
                                latest.selectedMaterial
                            },
                            isInspectingMaterial = false,
                            inspectingImages = false,
                            materialError = null,
                            generationError = null,
                        )
                    }
                    is ImageBatchValidationResult.Invalid -> {
                        val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                        _uiState.value = latest.copy(
                            isInspectingMaterial = false,
                            inspectingImages = false,
                            materialError = result.localizedMessage,
                        )
                    }
                }
            } catch (_: TimeoutCancellationException) {
                val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                _uiState.value = latest.copy(
                    isInspectingMaterial = false,
                    inspectingImages = false,
                    materialError = LocalizedText(
                        en = "Preparing these photos took too long. Please pick fewer photos.",
                        ar = "استغرق تجهيز هذه الصور وقتاً طويلاً. يرجى اختيار عدد أقل من الصور.",
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                _uiState.value = latest.copy(
                    isInspectingMaterial = false,
                    inspectingImages = false,
                    materialError = toLocalizedError(
                        throwable = e,
                        fallback = LocalizedText(
                            en = "Could not process the selected photos.",
                            ar = "تعذرت معالجة الصور المحددة.",
                        ),
                    ),
                )
            }
        }
    }

    fun removeImage(imageId: String) {
        val setup = (_uiState.value as? SnapTestScreenState.Setup) ?: return
        val images = (setup.selectedMaterial as? StudyMaterial.Images)?.items ?: return
        val remaining = images.filterNot { it.id == imageId }
        _uiState.value = setup.copy(
            selectedMaterial = if (remaining.isEmpty()) null else StudyMaterial.Images(remaining),
            materialError = null,
            generationError = null,
        )
    }

    fun clearSelectedMaterial() {
        materialInspectionJob?.cancel()
        val setup = (_uiState.value as? SnapTestScreenState.Setup) ?: return
        _uiState.value = setup.copy(
            selectedMaterial = null,
            isInspectingMaterial = false,
            inspectingImages = false,
            materialError = null,
            generationError = null,
        )
    }

    fun selectPresetQuestionCount(count: Int) {
        updateSetup { setup ->
            setup.copy(
                settings = setup.settings.copy(
                    questionCount = count.coerceIn(QuizSettings.MIN_QUESTIONS, QuizSettings.MAX_QUESTIONS)
                ),
                customCountText = "",
                generationError = null,
            )
        }
    }

    fun onCustomQuestionCountChanged(input: String) {
        val digitsOnly = input.filter { it.isDigit() }.take(2)
        val parsed = digitsOnly.toIntOrNull()
        updateSetup { setup ->
            val updatedCount = if (parsed != null) {
                parsed.coerceIn(QuizSettings.MIN_QUESTIONS, QuizSettings.MAX_QUESTIONS)
            } else {
                setup.settings.questionCount
            }
            setup.copy(
                customCountText = digitsOnly,
                settings = setup.settings.copy(questionCount = updatedCount),
                generationError = null,
            )
        }
    }

    fun selectDifficulty(difficulty: DifficultyLevel) {
        updateSetup { setup ->
            setup.copy(
                settings = setup.settings.copy(difficulty = difficulty),
                generationError = null,
            )
        }
    }

    fun toggleQuestionType(type: QuestionType) {
        updateSetup { setup ->
            val current = setup.settings.selectedTypes
            val updated = if (type in current) {
                if (current.size > 1) current - type else current
            } else {
                current + type
            }
            setup.copy(
                settings = setup.settings.copy(selectedTypes = updated),
                generationError = null,
            )
        }
    }

    fun onTopicFocusChanged(topic: String) {
        updateSetup { setup ->
            setup.copy(
                settings = setup.settings.copy(topicFocus = topic.take(120)),
                generationError = null,
            )
        }
    }

    fun dismissSessionWipedBanner() {
        updateSetup { setup -> setup.copy(sessionJustWiped = false) }
    }

    fun startQuizGeneration() {
        val setup = _uiState.value as? SnapTestScreenState.Setup ?: return
        val material = setup.selectedMaterial ?: run {
            _uiState.value = setup.copy(
                materialError = LocalizedText(
                    en = "Please upload a PDF or pick at least one study photo first.",
                    ar = "يرجى اختيار ملف PDF أو صورة دراسية واحدة على الأقل أولاً.",
                )
            )
            return
        }
        if (setup.isInspectingMaterial) return

        val safeCount = (setup.customCountText.toIntOrNull() ?: setup.settings.questionCount)
            .coerceIn(QuizSettings.MIN_QUESTIONS, QuizSettings.MAX_QUESTIONS)
        val normalizedSettings = setup.settings.copy(
            questionCount = safeCount,
            topicFocus = setup.settings.topicFocus.trim(),
        )

        val currentLanguage = _appLanguage.value
        generationJob?.cancel()
        _uiState.value = SnapTestScreenState.Generating(
            material = material,
            settings = normalizedSettings,
            stage = GeneratingStage.READING_FILE,
        )

        generationJob = viewModelScope.launch {
            try {
                val result = withTimeout(OVERALL_GENERATION_TIMEOUT_MS) {
                    repository.generateQuiz(
                        material = material,
                        settings = normalizedSettings,
                        appLanguage = currentLanguage,
                        onStageChanged = { stage ->
                            val current = _uiState.value as? SnapTestScreenState.Generating
                            if (current != null) {
                                _uiState.value = current.copy(stage = stage)
                            }
                        },
                    )
                }
                result.fold(
                    onSuccess = { generated ->
                        if (generated.questions.isEmpty()) {
                            _uiState.value = setup.copy(
                                settings = normalizedSettings,
                                generationError = LocalizedText(
                                    en = "No questions could be generated from this study material. Try adjusting your focus or files.",
                                    ar = "تعذر إنشاء أسئلة من هذا المحتوى الدراسي. جرّب تعديل الموضوع أو اختيار ملفات أخرى.",
                                ),
                            )
                        } else {
                            applyDetectedStudyLanguage(generated.detectedLanguage)
                            val activeLang = _appLanguage.value
                            _uiState.value = SnapTestScreenState.InQuiz(
                                sourceTitle = material.displayTitle(activeLang),
                                questions = generated.questions,
                                currentIndex = 0,
                                detectedLanguage = generated.detectedLanguage,
                            )
                        }
                    },
                    onFailure = { error ->
                        _uiState.value = setup.copy(
                            settings = normalizedSettings,
                            generationError = toLocalizedError(
                                throwable = error,
                                fallback = LocalizedText(
                                    en = "Failed to generate quiz questions. Please tap Retry.",
                                    ar = "تعذر إنشاء أسئلة الاختبار. يرجى الضغط على إعادة المحاولة.",
                                ),
                            ),
                        )
                    },
                )
            } catch (_: TimeoutCancellationException) {
                _uiState.value = setup.copy(
                    settings = normalizedSettings,
                    generationError = LocalizedText(
                        en = "Quiz generation timed out. Your selections are preserved — tap Retry.",
                        ar = "انتهت مهلة إنشاء الاختبار. اختياراتك ما زالت محفوظة — اضغط إعادة المحاولة.",
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = setup.copy(
                    settings = normalizedSettings,
                    generationError = toLocalizedError(
                        throwable = e,
                        fallback = LocalizedText(
                            en = "Unexpected error while generating your quiz. Please tap Retry.",
                            ar = "حدث خطأ غير متوقع أثناء إنشاء الاختبار. يرجى الضغط على إعادة المحاولة.",
                        ),
                    ),
                )
            }
        }
    }

    fun cancelGeneration() {
        val generating = _uiState.value as? SnapTestScreenState.Generating ?: return
        generationJob?.cancel()
        _uiState.value = SnapTestScreenState.Setup(
            selectedMaterial = generating.material,
            settings = generating.settings,
        )
    }

    fun updateDraftAnswer(answer: String) {
        val quiz = _uiState.value as? SnapTestScreenState.InQuiz ?: return
        if (quiz.submittedRecord != null) return
        _uiState.value = quiz.copy(draftAnswer = answer)
    }

    fun submitCurrentAnswer() {
        val quiz = _uiState.value as? SnapTestScreenState.InQuiz ?: return
        if (quiz.submittedRecord != null) return
        val answer = quiz.draftAnswer.trim()
        if (answer.isBlank()) return

        val question = quiz.currentQuestion
        val isCorrect = QuizGrader.isAnswerCorrect(question, answer)
        val record = UserAnswerRecord(
            question = question,
            userAnswer = answer,
            isCorrect = isCorrect,
        )
        _uiState.value = quiz.copy(
            submittedRecord = record,
            completedRecords = quiz.completedRecords + record,
        )
    }

    fun advanceToNextOrResults() {
        val quiz = _uiState.value as? SnapTestScreenState.InQuiz ?: return
        if (quiz.submittedRecord == null) return

        if (quiz.isLastQuestion) {
            val total = quiz.completedRecords.size.coerceAtLeast(1)
            val correct = quiz.completedRecords.count { it.isCorrect }
            val percentage = ((correct.toFloat() / total.toFloat()) * 100f).roundToInt()
            _uiState.value = SnapTestScreenState.Results(
                sourceTitle = quiz.sourceTitle,
                records = quiz.completedRecords,
                correctCount = correct,
                totalCount = quiz.completedRecords.size,
                percentageScore = percentage,
                detectedLanguage = quiz.detectedLanguage,
            )
        } else {
            _uiState.value = quiz.copy(
                currentIndex = quiz.currentIndex + 1,
                draftAnswer = "",
                submittedRecord = null,
            )
        }
    }

    fun requestExitQuiz() {
        val quiz = _uiState.value as? SnapTestScreenState.InQuiz ?: return
        _uiState.value = quiz.copy(showExitConfirmation = true)
    }

    fun dismissExitQuiz() {
        val quiz = _uiState.value as? SnapTestScreenState.InQuiz ?: return
        _uiState.value = quiz.copy(showExitConfirmation = false)
    }

    fun wipeSessionAndReset(showWipedConfirmation: Boolean = true) {
        materialInspectionJob?.cancel()
        generationJob?.cancel()
        userOverrodeLanguage = false
        _appLanguage.value = defaultDeviceLanguage()
        runCatching {
            getApplication<Application>().cacheDir?.listFiles()?.forEach { file ->
                file.deleteRecursively()
            }
        }
        _uiState.value = SnapTestScreenState.Setup(
            selectedMaterial = null,
            isInspectingMaterial = false,
            inspectingImages = false,
            materialError = null,
            generationError = null,
            settings = QuizSettings(),
            customCountText = "",
            sessionJustWiped = showWipedConfirmation,
        )
    }

    private fun applyDetectedStudyLanguage(detected: StudyLanguage) {
        when (detected) {
            StudyLanguage.ARABIC -> {
                if (!userOverrodeLanguage || _appLanguage.value != AppLanguage.ARABIC) {
                    _appLanguage.value = AppLanguage.ARABIC
                    userOverrodeLanguage = false
                }
            }
            StudyLanguage.ENGLISH -> {
                if (!userOverrodeLanguage) {
                    _appLanguage.value = AppLanguage.ENGLISH
                }
            }
            StudyLanguage.AUTO -> Unit
        }
    }

    private fun toLocalizedError(throwable: Throwable, fallback: LocalizedText): LocalizedText {
        if (throwable is LocalizedSnapException) return throwable.localized
        val msg = throwable.localizedMessage?.takeIf { it.isNotBlank() } ?: return fallback
        val hasArabic = msg.any(PdfTextExtractor::isArabicChar)
        return LocalizedText(
            en = if (hasArabic) fallback.en else msg,
            ar = if (hasArabic) msg else fallback.ar,
        )
    }

    private inline fun updateSetup(transform: (SnapTestScreenState.Setup) -> SnapTestScreenState.Setup) {
        val current = _uiState.value as? SnapTestScreenState.Setup ?: return
        _uiState.value = transform(current)
    }

    override fun onCleared() {
        materialInspectionJob?.cancel()
        generationJob?.cancel()
        super.onCleared()
    }
}
