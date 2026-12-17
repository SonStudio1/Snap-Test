package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.QuizGenerationRepository
import com.example.data.pdf.PdfDocumentInspector
import com.example.domain.model.AppLanguage
import com.example.domain.model.DifficultyLevel
import com.example.domain.model.GeneratingStage
import com.example.domain.model.LocalizedSnapException
import com.example.domain.model.LocalizedText
import com.example.domain.model.PdfDocumentInfo
import com.example.domain.model.QuestionType
import com.example.domain.model.QuizGenerationResult
import com.example.domain.model.QuizQuestion
import com.example.domain.model.QuizSettings
import com.example.domain.model.StudyLanguage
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
        detectedLanguage = StudyLanguage.ENGLISH,
    )

    private fun fakeSuccessRepo(lang: StudyLanguage = StudyLanguage.ENGLISH): QuizGenerationRepository =
        object : QuizGenerationRepository {
            override suspend fun generateQuiz(
                pdf: PdfDocumentInfo,
                settings: QuizSettings,
                onStageChanged: (GeneratingStage) -> Unit,
            ): Result<QuizGenerationResult> {
                onStageChanged(GeneratingStage.GENERATING_QUESTIONS)
                return Result.success(
                    QuizGenerationResult(
                        questions = listOf(
                            QuizQuestion(
                                id = "q1",
                                index = 0,
                                type = QuestionType.MULTIPLE_CHOICE,
                                prompt = if (lang == StudyLanguage.ARABIC) "سؤال 1" else "Question 1",
                                options = listOf("A", "B", "C", "D"),
                                correctAnswer = "A",
                                explanation = "A is right.",
                            ),
                            QuizQuestion(
                                id = "q2",
                                index = 1,
                                type = QuestionType.TRUE_FALSE,
                                prompt = if (lang == StudyLanguage.ARABIC) "سؤال 2" else "Question 2",
                                options = if (lang == StudyLanguage.ARABIC) listOf("صحيح", "خطأ") else listOf("True", "False"),
                                correctAnswer = if (lang == StudyLanguage.ARABIC) "صحيح" else "True",
                                explanation = "True is right.",
                            ),
                        ),
                        detectedLanguage = lang,
                    )
                )
            }
        }

    private fun fakeFailureRepo(): QuizGenerationRepository = object : QuizGenerationRepository {
        override suspend fun generateQuiz(
            pdf: PdfDocumentInfo,
            settings: QuizSettings,
            onStageChanged: (GeneratingStage) -> Unit,
        ): Result<QuizGenerationResult> {
            return Result.failure(
                LocalizedSnapException(
                    LocalizedText(
                        en = "Request timed out.",
                        ar = "انتهت مهلة الطلب.",
                    )
                )
            )
        }
    }

    @Test
    fun `setup prevents deselecting last question type and clamps custom count`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SnapTestViewModel(
            application = app,
            pdfInspector = PdfDocumentInspector(app),
            repository = fakeSuccessRepo(),
        )

        vm.toggleQuestionType(QuestionType.TRUE_FALSE)
        vm.toggleQuestionType(QuestionType.MULTIPLE_CHOICE)

        val setup = vm.uiState.value as SnapTestScreenState.Setup
        assertEquals(setOf(QuestionType.MULTIPLE_CHOICE), setup.settings.selectedTypes)

        vm.onCustomQuestionCountChanged("99")
        val updated = vm.uiState.value as SnapTestScreenState.Setup
        assertEquals(QuizSettings.MAX_QUESTIONS, updated.settings.questionCount)

        vm.selectDifficulty(DifficultyLevel.HARD)
        assertEquals(DifficultyLevel.HARD, (vm.uiState.value as SnapTestScreenState.Setup).settings.difficulty)
    }

    @Test
    fun `language toggle and Arabic PDF detection switch appLanguage cleanly`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SnapTestViewModel(
            application = app,
            pdfInspector = PdfDocumentInspector(app),
            repository = fakeSuccessRepo(StudyLanguage.ARABIC),
        )

        assertEquals(AppLanguage.ENGLISH, vm.appLanguage.value)
        vm.toggleAppLanguage()
        assertEquals(AppLanguage.ARABIC, vm.appLanguage.value)
        vm.toggleAppLanguage()
        assertEquals(AppLanguage.ENGLISH, vm.appLanguage.value)

        val field = SnapTestViewModel::class.java.getDeclaredField("_uiState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<SnapTestScreenState>
        flow.value = SnapTestScreenState.Setup(selectedPdf = samplePdf())

        vm.startQuizGeneration()
        advanceUntilIdle()

        // Detecting Arabic quiz content switches UI language to Arabic automatically
        assertEquals(AppLanguage.ARABIC, vm.appLanguage.value)
    }

    @Test
    fun `failed generation returns cleanly to setup with bilingual error for retry`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SnapTestViewModel(
            application = app,
            pdfInspector = PdfDocumentInspector(app),
            repository = fakeFailureRepo(),
        )

        val field = SnapTestViewModel::class.java.getDeclaredField("_uiState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<SnapTestScreenState>
        flow.value = SnapTestScreenState.Setup(selectedPdf = samplePdf())

        vm.startQuizGeneration()
        advanceUntilIdle()

        val setup = vm.uiState.value as SnapTestScreenState.Setup
        assertEquals("Request timed out.", setup.generationError?.resolve(AppLanguage.ENGLISH))
        assertEquals("انتهت مهلة الطلب.", setup.generationError?.resolve(AppLanguage.ARABIC))
        assertEquals("biology_notes.pdf", setup.selectedPdf?.fileName)
    }

    @Test
    fun `full quiz flow grades answers deterministically and wipes session completely`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SnapTestViewModel(
            application = app,
            pdfInspector = PdfDocumentInspector(app),
            repository = fakeSuccessRepo(),
        )

        vm.startQuizGeneration()
        val missingPdfSetup = vm.uiState.value as SnapTestScreenState.Setup
        assertTrue(missingPdfSetup.pdfError != null)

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

        vm.updateDraftAnswer("A")
        vm.submitCurrentAnswer()
        vm.submitCurrentAnswer()
        val q1Submitted = vm.uiState.value as SnapTestScreenState.InQuiz
        assertEquals(1, q1Submitted.completedRecords.size)
        assertTrue(q1Submitted.submittedRecord?.isCorrect == true)

        vm.advanceToNextOrResults()
        val q2State = vm.uiState.value as SnapTestScreenState.InQuiz
        assertEquals(1, q2State.currentIndex)
        vm.updateDraftAnswer("False")
        vm.submitCurrentAnswer()
        vm.advanceToNextOrResults()

        val results = vm.uiState.value as SnapTestScreenState.Results
        assertEquals(1, results.correctCount)
        assertEquals(2, results.totalCount)
        assertEquals(50, results.percentageScore)

        vm.wipeSessionAndReset()
        val wipedSetup = vm.uiState.value as SnapTestScreenState.Setup
        assertNull(wipedSetup.selectedPdf)
        assertTrue(wipedSetup.sessionJustWiped)
        assertEquals(5, wipedSetup.settings.questionCount)
    }
}
