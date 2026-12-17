package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.QuizGenerationRepository
import com.example.domain.model.DifficultyLevel
import com.example.domain.model.PdfDocumentInfo
import com.example.domain.model.QuestionType
import com.example.domain.model.QuizGenerationResult
import com.example.domain.model.QuizQuestion
import com.example.domain.model.QuizSettings
import com.example.ui.SnapTestScreenState
import com.example.ui.SnapTestViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SnapTestViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun samplePdf() = PdfDocumentInfo(
        uriString = "content://test/biology.pdf",
        fileName = "biology_notes.pdf",
        fileSizeBytes = 1024L * 250L,
        pageCount = 12,
        extractedPreviewText = "Cellular respiration produces ATP.",
        hasSelectableText = true,
    )

    private fun fakeSuccessRepo(): QuizGenerationRepository = object : QuizGenerationRepository {
        override suspend fun generateQuiz(
            pdf: PdfDocumentInfo,
            settings: QuizSettings,
        ): Result<QuizGenerationResult> {
            return Result.success(
                QuizGenerationResult(
                    questions = listOf(
                        QuizQuestion(
                            id = "q1",
                            index = 0,
                            type = QuestionType.MULTIPLE_CHOICE,
                            prompt = "Question 1",
                            options = listOf("A", "B", "C", "D"),
                            correctAnswer = "A",
                            explanation = "A is right.",
                        ),
                        QuizQuestion(
                            id = "q2",
                            index = 1,
                            type = QuestionType.TRUE_FALSE,
                            prompt = "Question 2",
                            options = listOf("True", "False"),
                            correctAnswer = "True",
                            explanation = "True is right.",
                        ),
                    ),
                    isSampleMode = true,
                    noticeMessage = "Sample mode",
                )
            )
        }
    }

    @Test
    fun `setup prevents deselecting last question type and clamps custom count`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SnapTestViewModel(app, repository = fakeSuccessRepo())

        vm.toggleQuestionType(QuestionType.TRUE_FALSE)
        vm.toggleQuestionType(QuestionType.MULTIPLE_CHOICE) // Cannot remove the final remaining type

        val setup = vm.uiState.value as SnapTestScreenState.Setup
        assertEquals(setOf(QuestionType.MULTIPLE_CHOICE), setup.settings.selectedTypes)

        vm.onCustomQuestionCountChanged("99")
        val updated = vm.uiState.value as SnapTestScreenState.Setup
        assertEquals(QuizSettings.MAX_QUESTIONS, updated.settings.questionCount)

        vm.selectDifficulty(DifficultyLevel.HARD)
        assertEquals(DifficultyLevel.HARD, (vm.uiState.value as SnapTestScreenState.Setup).settings.difficulty)
    }

    @Test
    fun `full quiz flow grades answers deterministically and wipes session completely`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SnapTestViewModel(app, repository = fakeSuccessRepo())

        // Inject a validated PDF into Setup via reflection-free test helper: verify start requires PDF first
        vm.startQuizGeneration()
        val missingPdfSetup = vm.uiState.value as SnapTestScreenState.Setup
        assertTrue(missingPdfSetup.pdfErrorMessage != null)

        // Simulate valid PDF via repository + Setup state using field-level flow check via Sample repo?
        // Let's verify startQuizGeneration transitions properly when PDF is present by setting Setup via package-accessible test path or testing direct state transitions:
        val field = SnapTestViewModel::class.java.getDeclaredField("_uiState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<SnapTestScreenState>
        flow.value = SnapTestScreenState.Setup(selectedPdf = samplePdf())

        vm.startQuizGeneration()
        assertTrue(vm.uiState.value is SnapTestScreenState.Generating)

        advanceUntilIdle()
        val q1State = vm.uiState.value as SnapTestScreenState.InQuiz
        assertEquals(0, q1State.currentIndex)

        // Answer Q1 correctly and verify double-submit guard
        vm.updateDraftAnswer("A")
        vm.submitCurrentAnswer()
        vm.submitCurrentAnswer() // Ignored because already submitted
        val q1Submitted = vm.uiState.value as SnapTestScreenState.InQuiz
        assertEquals(1, q1Submitted.completedRecords.size)
        assertTrue(q1Submitted.submittedRecord?.isCorrect == true)

        // Advance to Q2 and answer wrong
        vm.advanceToNextOrResults()
        val q2State = vm.uiState.value as SnapTestScreenState.InQuiz
        assertEquals(1, q2State.currentIndex)
        vm.updateDraftAnswer("False")
        vm.submitCurrentAnswer()
        vm.advanceToNextOrResults()

        // Results state check
        val results = vm.uiState.value as SnapTestScreenState.Results
        assertEquals(1, results.correctCount)
        assertEquals(2, results.totalCount)
        assertEquals(50, results.percentageScore)

        // Wipe session completely
        vm.wipeSessionAndReset()
        val wipedSetup = vm.uiState.value as SnapTestScreenState.Setup
        assertNull(wipedSetup.selectedPdf)
        assertTrue(wipedSetup.sessionJustWiped)
        assertEquals(5, wipedSetup.settings.questionCount)
    }
}
