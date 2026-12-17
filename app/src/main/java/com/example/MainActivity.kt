package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.media.StudyImageInspector
import com.example.domain.model.AppLanguage
import com.example.ui.SnapTestScreenState
import com.example.ui.SnapTestViewModel
import com.example.ui.localization.LocalSnapStrings
import com.example.ui.localization.stringsFor
import com.example.ui.screens.GeneratingScreen
import com.example.ui.screens.QuizScreen
import com.example.ui.screens.ResultsScreen
import com.example.ui.screens.SetupScreen
import com.example.ui.theme.SnapBackground
import com.example.ui.theme.SnapTestTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(SnapBackground.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(SnapBackground.toArgb()),
        )
        setContent {
            SnapTestTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    SnapTestApp()
                }
            }
        }
    }
}

@Composable
fun SnapTestApp(
    viewModel: SnapTestViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val appLanguage by viewModel.appLanguage.collectAsStateWithLifecycle()
    val strings = stringsFor(appLanguage)
    val layoutDirection = if (appLanguage == AppLanguage.ARABIC) {
        LayoutDirection.Rtl
    } else {
        LayoutDirection.Ltr
    }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        viewModel.onPdfSelected(uri)
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(
            maxItems = StudyImageInspector.MAX_IMAGES,
        ),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.onImagesSelected(uris)
        }
    }

    val launchImagePicker = {
        imagePickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalSnapStrings provides strings,
    ) {
        AnimatedContent(
            targetState = uiState,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            contentKey = { state -> state::class },
            label = "snap_test_screen_transition",
        ) { state ->
            when (state) {
                is SnapTestScreenState.Setup -> {
                    SetupScreen(
                        state = state,
                        onToggleLanguage = viewModel::toggleAppLanguage,
                        onPickPdf = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                        onPickImages = launchImagePicker,
                        onRemoveImage = viewModel::removeImage,
                        onClearMaterial = viewModel::clearSelectedMaterial,
                        onSelectPresetCount = viewModel::selectPresetQuestionCount,
                        onCustomCountChanged = viewModel::onCustomQuestionCountChanged,
                        onSelectDifficulty = viewModel::selectDifficulty,
                        onToggleQuestionType = viewModel::toggleQuestionType,
                        onTopicFocusChanged = viewModel::onTopicFocusChanged,
                        onDismissWipedBanner = viewModel::dismissSessionWipedBanner,
                        onStartQuiz = viewModel::startQuizGeneration,
                    )
                }

                is SnapTestScreenState.Generating -> {
                    GeneratingScreen(
                        state = state,
                        onToggleLanguage = viewModel::toggleAppLanguage,
                        onCancel = viewModel::cancelGeneration,
                    )
                }

                is SnapTestScreenState.InQuiz -> {
                    QuizScreen(
                        state = state,
                        onToggleLanguage = viewModel::toggleAppLanguage,
                        onSelectOrTypeAnswer = viewModel::updateDraftAnswer,
                        onSubmitAnswer = viewModel::submitCurrentAnswer,
                        onNextOrFinish = viewModel::advanceToNextOrResults,
                        onRequestExit = viewModel::requestExitQuiz,
                        onDismissExit = viewModel::dismissExitQuiz,
                        onConfirmExitAndWipe = { viewModel.wipeSessionAndReset(showWipedConfirmation = true) },
                    )
                }

                is SnapTestScreenState.Results -> {
                    ResultsScreen(
                        state = state,
                        onToggleLanguage = viewModel::toggleAppLanguage,
                        onFinishAndWipe = { viewModel.wipeSessionAndReset(showWipedConfirmation = true) },
                    )
                }
            }
        }
    }
}
