package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.QuizGenerationRepository
import com.example.data.ai.SampleQuizGenerationRepository
import com.example.data.pdf.PdfDocumentInspector
import com.example.data.pdf.PdfValidationResult
import com.example.domain.QuizGrader
import com.example.domain.model.DifficultyLevel
import com.example.domain.model.PdfDocumentInfo
import com.example.domain.model.QuestionType
import com.example.domain.model.QuizQuestion
import com.example.domain.model.QuizSettings
import com.example.domain.model.UserAnswerRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

sealed interface SnapTestScreenState {
    data class Setup(
        val selectedPdf: PdfDocumentInfo? = null,
        val isInspectingPdf: Boolean = false,
        val pdfErrorMessage: String? = null,
        val generationErrorMessage: String? = null,
        val settings: QuizSettings = QuizSettings(),
        val customCountText: String = "",
        val sessionJustWiped: Boolean = false,
    ) : SnapTestScreenState

    data class Generating(
        val pdf: PdfDocumentInfo,
        val settings: QuizSettings,
    ) : SnapTestScreenState

    data class InQuiz(
        val pdfFileName: String,
        val questions: List<QuizQuestion>,
        val currentIndex: Int = 0,
        val draftAnswer: String = "",
        val submittedRecord: UserAnswerRecord? = null,
        val completedRecords: List<UserAnswerRecord> = emptyList(),
        val isSampleMode: Boolean = false,
        val noticeMessage: String? = null,
        val showExitConfirmation: Boolean = false,
    ) : SnapTestScreenState {
        val currentQuestion: QuizQuestion get() = questions[currentIndex]
        val isLastQuestion: Boolean get() = currentIndex == questions.lastIndex
        val progressFraction: Float
            get() = if (questions.isEmpty()) 0f else (currentIndex + if (submittedRecord != null) 1 else 0).toFloat() / questions.size.toFloat()
    }

    data class Results(
        val pdfFileName: String,
        val records: List<UserAnswerRecord>,
        val correctCount: Int,
        val totalCount: Int,
        val percentageScore: Int,
        val isSampleMode: Boolean = false,
        val noticeMessage: String? = null,
    ) : SnapTestScreenState
}

class SnapTestViewModel @JvmOverloads constructor(
    application: Application,
    private val repository: QuizGenerationRepository = SampleQuizGenerationRepository(),
    private val pdfInspector: PdfDocumentInspector = PdfDocumentInspector(application),
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow<SnapTestScreenState>(SnapTestScreenState.Setup())
    val uiState: StateFlow<SnapTestScreenState> = _uiState.asStateFlow()

    private var pdfInspectionJob: Job? = null
    private var generationJob: Job? = null

    fun onPdfSelected(uri: Uri?) {
        if (uri == null) return
        pdfInspectionJob?.cancel()
        generationJob?.cancel()

        val currentSetup = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
        _uiState.value = currentSetup.copy(
            isInspectingPdf = true,
            pdfErrorMessage = null,
            generationErrorMessage = null,
            sessionJustWiped = false,
        )

        pdfInspectionJob = viewModelScope.launch {
            try {
                when (val result = pdfInspector.inspect(uri)) {
                    is PdfValidationResult.Valid -> {
                        val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                        _uiState.value = latest.copy(
                            selectedPdf = result.info,
                            isInspectingPdf = false,
                            pdfErrorMessage = null,
                            generationErrorMessage = null,
                        )
                    }

                    is PdfValidationResult.Invalid -> {
                        val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                        _uiState.value = latest.copy(
                            selectedPdf = null,
                            isInspectingPdf = false,
                            pdfErrorMessage = result.message,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val latest = (_uiState.value as? SnapTestScreenState.Setup) ?: SnapTestScreenState.Setup()
                _uiState.value = latest.copy(
                    selectedPdf = null,
                    isInspectingPdf = false,
                    pdfErrorMessage = e.localizedMessage ?: "Failed to inspect the selected PDF.",
                )
            }
        }
    }

    fun clearSelectedPdf() {
        pdfInspectionJob?.cancel()
        val setup = (_uiState.value as? SnapTestScreenState.Setup) ?: return
        _uiState.value = setup.copy(
            selectedPdf = null,
            isInspectingPdf = false,
            pdfErrorMessage = null,
            generationErrorMessage = null,
        )
    }

    fun selectPresetQuestionCount(count: Int) {
        updateSetup { setup ->
            setup.copy(
                settings = setup.settings.copy(
                    questionCount = count.coerceIn(QuizSettings.MIN_QUESTIONS, QuizSettings.MAX_QUESTIONS)
                ),
                customCountText = "",
                generationErrorMessage = null,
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
                generationErrorMessage = null,
            )
        }
    }

    fun selectDifficulty(difficulty: DifficultyLevel) {
        updateSetup { setup ->
            setup.copy(
                settings = setup.settings.copy(difficulty = difficulty),
                generationErrorMessage = null,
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
                generationErrorMessage = null,
            )
        }
    }

    fun onTopicFocusChanged(topic: String) {
        updateSetup { setup ->
            setup.copy(
                settings = setup.settings.copy(topicFocus = topic.take(120)),
                generationErrorMessage = null,
            )
        }
    }

    fun dismissSessionWipedBanner() {
        updateSetup { setup -> setup.copy(sessionJustWiped = false) }
    }

    fun startQuizGeneration() {
        val setup = _uiState.value as? SnapTestScreenState.Setup ?: return
        val pdf = setup.selectedPdf ?: run {
            _uiState.value = setup.copy(
                pdfErrorMessage = "Please upload a valid PDF study file first."
            )
            return
        }
        if (setup.isInspectingPdf) return

        // Normalize custom count into safe bounds before generating
        val safeCount = (setup.customCountText.toIntOrNull() ?: setup.settings.questionCount)
            .coerceIn(QuizSettings.MIN_QUESTIONS, QuizSettings.MAX_QUESTIONS)
        val normalizedSettings = setup.settings.copy(
            questionCount = safeCount,
            topicFocus = setup.settings.topicFocus.trim(),
        )

        generationJob?.cancel()
        _uiState.value = SnapTestScreenState.Generating(
            pdf = pdf,
            settings = normalizedSettings,
        )

        generationJob = viewModelScope.launch {
            try {
                val result = repository.generateQuiz(pdf, normalizedSettings)
                result.fold(
                    onSuccess = { generated ->
                        if (generated.questions.isEmpty()) {
                            _uiState.value = setup.copy(
                                settings = normalizedSettings,
                                generationErrorMessage = "No questions could be generated from this PDF. Try adjusting your topic focus or question count.",
                            )
                        } else {
                            _uiState.value = SnapTestScreenState.InQuiz(
                                pdfFileName = pdf.fileName,
                                questions = generated.questions,
                                currentIndex = 0,
                                isSampleMode = generated.isSampleMode,
                                noticeMessage = generated.noticeMessage,
                            )
                        }
                    },
                    onFailure = { error ->
                        _uiState.value = setup.copy(
                            settings = normalizedSettings,
                            generationErrorMessage = error.localizedMessage
                                ?: "Failed to generate quiz questions. Please try again.",
                        )
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = setup.copy(
                    settings = normalizedSettings,
                    generationErrorMessage = e.localizedMessage
                        ?: "Unexpected error while generating your quiz. Please retry.",
                )
            }
        }
    }

    fun cancelGeneration() {
        val generating = _uiState.value as? SnapTestScreenState.Generating ?: return
        generationJob?.cancel()
        _uiState.value = SnapTestScreenState.Setup(
            selectedPdf = generating.pdf,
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
                pdfFileName = quiz.pdfFileName,
                records = quiz.completedRecords,
                correctCount = correct,
                totalCount = quiz.completedRecords.size,
                percentageScore = percentage,
                isSampleMode = quiz.isSampleMode,
                noticeMessage = quiz.noticeMessage,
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

    /**
     * Deterministic ephemeral cleanup: wipes all PDF references, generated questions,
     * user answers, scores, and any temporary cache files, resetting to a clean Setup state.
     */
    fun wipeSessionAndReset(showWipedConfirmation: Boolean = true) {
        pdfInspectionJob?.cancel()
        generationJob?.cancel()
        runCatching {
            getApplication<Application>().cacheDir?.listFiles()?.forEach { file ->
                file.deleteRecursively()
            }
        }
        _uiState.value = SnapTestScreenState.Setup(
            selectedPdf = null,
            isInspectingPdf = false,
            pdfErrorMessage = null,
            generationErrorMessage = null,
            settings = QuizSettings(),
            customCountText = "",
            sessionJustWiped = showWipedConfirmation,
        )
    }

    private inline fun updateSetup(transform: (SnapTestScreenState.Setup) -> SnapTestScreenState.Setup) {
        val current = _uiState.value as? SnapTestScreenState.Setup ?: return
        _uiState.value = transform(current)
    }

    override fun onCleared() {
        pdfInspectionJob?.cancel()
        generationJob?.cancel()
        super.onCleared()
    }
}
