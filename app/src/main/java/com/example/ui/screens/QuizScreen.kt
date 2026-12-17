package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.pdf.PdfTextExtractor
import com.example.domain.model.QuestionType
import com.example.domain.model.StudyLanguage
import com.example.ui.SnapTestScreenState
import com.example.ui.components.ResponsiveScreenContainer

@Composable
fun QuizScreen(
    state: SnapTestScreenState.InQuiz,
    onSelectOrTypeAnswer: (String) -> Unit,
    onSubmitAnswer: () -> Unit,
    onNextOrFinish: () -> Unit,
    onRequestExit: () -> Unit,
    onDismissExit: () -> Unit,
    onConfirmExitAndWipe: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onRequestExit)

    val question = state.currentQuestion
    val isSubmitted = state.submittedRecord != null
    val isArabicContent = state.detectedLanguage == StudyLanguage.ARABIC ||
        question.prompt.any(PdfTextExtractor::isArabicChar)
    val contentLayoutDir = if (isArabicContent) LayoutDirection.Rtl else LayoutDirection.Ltr

    val animatedProgress by animateFloatAsState(
        targetValue = state.progressFraction,
        label = "quiz_progress",
    )
    val scrollState = rememberScrollState()

    if (state.showExitConfirmation) {
        AlertDialog(
            onDismissRequest = onDismissExit,
            title = { Text("Exit & Wipe Session?") },
            text = {
                Text("Leaving now will wipe your uploaded PDF reference, questions, and current quiz progress from memory.")
            },
            confirmButton = {
                Button(
                    onClick = onConfirmExitAndWipe,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(stringResource(R.string.exit_quiz_button))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissExit) {
                    Text("Keep Going")
                }
            },
        )
    }

    ResponsiveScreenContainer(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.pdfFileName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Question ${state.currentIndex + 1} of ${state.questions.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onRequestExit,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("exit_quiz_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.exit_quiz_button))
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(99.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )

            Spacer(modifier = Modifier.height(14.dp))

            CompositionLocalProvider(LocalLayoutDirection provides contentLayoutDir) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = question.type.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                                if (question.sourceNote.isNotBlank()) {
                                    Text(
                                        text = question.sourceNote,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            Text(
                                text = question.prompt,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                    when (question.type) {
                        QuestionType.MULTIPLE_CHOICE,
                        QuestionType.TRUE_FALSE -> {
                            val letters = listOf("A", "B", "C", "D", "E")
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                question.options.forEachIndexed { idx, option ->
                                    val isSelected = state.draftAnswer == option
                                    val isCorrectOption = option.equals(question.correctAnswer, ignoreCase = true)
                                    val showCorrect = isSubmitted && isCorrectOption
                                    val showWrong = isSubmitted && isSelected && !isCorrectOption

                                    val containerColor = when {
                                        showCorrect -> MaterialTheme.colorScheme.tertiaryContainer
                                        showWrong -> MaterialTheme.colorScheme.errorContainer
                                        isSelected -> MaterialTheme.colorScheme.primaryContainer
                                        else -> MaterialTheme.colorScheme.surfaceContainer
                                    }
                                    val borderColor = when {
                                        showCorrect -> MaterialTheme.colorScheme.tertiary
                                        showWrong -> MaterialTheme.colorScheme.error
                                        isSelected -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.outlineVariant
                                    }
                                    val badgeColor = when {
                                        showCorrect -> MaterialTheme.colorScheme.tertiary
                                        showWrong -> MaterialTheme.colorScheme.error
                                        isSelected -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    }
                                    val badgeTextColor = when {
                                        showCorrect -> MaterialTheme.colorScheme.onTertiary
                                        showWrong -> MaterialTheme.colorScheme.onError
                                        isSelected -> MaterialTheme.colorScheme.onPrimary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }

                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(MaterialTheme.shapes.medium)
                                            .clickable(enabled = !isSubmitted) {
                                                onSelectOrTypeAnswer(option)
                                            }
                                            .testTag("option_$idx"),
                                        shape = MaterialTheme.shapes.medium,
                                        color = containerColor,
                                        border = BorderStroke(
                                            width = if (isSelected || showCorrect || showWrong) 1.5.dp else 1.dp,
                                            color = borderColor,
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(CircleShape)
                                                    .background(badgeColor),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                when {
                                                    showCorrect -> Icon(
                                                        imageVector = Icons.Rounded.Check,
                                                        contentDescription = stringResource(R.string.cd_correct_answer),
                                                        tint = badgeTextColor,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                    showWrong -> Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = stringResource(R.string.cd_wrong_answer),
                                                        tint = badgeTextColor,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                    else -> Text(
                                                        text = if (question.type == QuestionType.TRUE_FALSE) {
                                                            if (isArabicContent) "${idx + 1}" else option.first().toString()
                                                        } else {
                                                            letters.getOrElse(idx) { "${idx + 1}" }
                                                        },
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = badgeTextColor,
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Text(
                                                text = option,
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        QuestionType.SHORT_ANSWER -> {
                            OutlinedTextField(
                                value = state.draftAnswer,
                                onValueChange = onSelectOrTypeAnswer,
                                enabled = !isSubmitted,
                                placeholder = {
                                    Text(
                                        if (isArabicContent) "اكتب إجابتك القصيرة هنا…"
                                        else stringResource(R.string.short_answer_hint)
                                    )
                                },
                                minLines = 2,
                                maxLines = 4,
                                shape = MaterialTheme.shapes.medium,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("short_answer_input"),
                            )
                        }
                    }

                    AnimatedVisibility(visible = isSubmitted) {
                        val record = state.submittedRecord
                        if (record != null) {
                            val isRight = record.isCorrect
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                color = if (isRight) {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                },
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (isRight) {
                                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)
                                    } else {
                                        MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                                    },
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = if (isRight) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel,
                                            contentDescription = null,
                                            tint = if (isRight) {
                                                MaterialTheme.colorScheme.tertiary
                                            } else {
                                                MaterialTheme.colorScheme.error
                                            },
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (isRight) {
                                                if (isArabicContent) "إجابة صحيحة!" else "Correct!"
                                            } else {
                                                if (isArabicContent) "الإجابة الصحيحة: ${question.correctAnswer}" else "Not quite — Answer: ${question.correctAnswer}"
                                            },
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = if (isRight) {
                                                MaterialTheme.colorScheme.onTertiaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onErrorContainer
                                            },
                                        )
                                    }
                                    Text(
                                        text = question.explanation,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (isRight) {
                                            MaterialTheme.colorScheme.onTertiaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onErrorContainer
                                        },
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (!isSubmitted) {
                Button(
                    onClick = onSubmitAnswer,
                    enabled = state.draftAnswer.isNotBlank(),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("submit_answer_button"),
                ) {
                    Text(
                        text = stringResource(R.string.submit_answer_button),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            } else {
                Button(
                    onClick = onNextOrFinish,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("next_question_button"),
                ) {
                    Text(
                        text = if (state.isLastQuestion) {
                            stringResource(R.string.finish_quiz_button)
                        } else {
                            stringResource(R.string.next_question_button)
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
