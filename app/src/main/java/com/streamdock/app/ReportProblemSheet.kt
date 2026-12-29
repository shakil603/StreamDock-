package com.streamdock.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Manual, copyable problem report. No network request is made. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportProblemSheet(
    initialDescription: String = "",
    initialError: String? = null,
    sourceUrl: String? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var description by remember(initialDescription) { mutableStateOf(initialDescription) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val report = remember(context, description, initialError, sourceUrl) {
        ProblemReport.build(context, description, initialError, sourceUrl)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.White
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                "Report a problem",
                color = SDColors.Ink,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Describe what happened. Copy the report or share it to any app (WhatsApp, Gmail, …); StreamDock never sends it automatically. " +
                    "If the app crashed before, the saved crash details are included automatically.",
                color = SDColors.GrayText,
                fontSize = 13.5.sp,
                lineHeight = 19.sp
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("What went wrong?") },
                placeholder = { Text("For example: the download stopped at 80%") },
                shape = RoundedCornerShape(16.dp),
                maxLines = 6,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White,
                    focusedBorderColor = SDColors.BrandRed,
                    unfocusedBorderColor = SDColors.Divider,
                    cursorColor = SDColors.BrandRed,
                    focusedTextColor = SDColors.Ink,
                    unfocusedTextColor = SDColors.Ink
                )
            )
            Spacer(Modifier.height(14.dp))
            Text(
                "REPORT PREVIEW • app, device, network, storage and recent error log included",
                color = SDColors.LightGray,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            )
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, SDColors.Divider, RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                SelectionContainer {
                    Text(
                        report,
                        color = SDColors.GrayText,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(50.dp)
                        .clip(RoundedCornerShape(25.dp))
                        .border(1.dp, SDColors.BrandRed, RoundedCornerShape(25.dp))
                        .clickable {
                            ProblemReport.copy(context, report)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Copy",
                        color = SDColors.BrandRed,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(50.dp)
                        .clip(RoundedCornerShape(25.dp))
                        .border(1.dp, SDColors.BrandRed, RoundedCornerShape(25.dp))
                        .clickable {
                            ProblemReport.share(context, report)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Share…",
                        color = SDColors.BrandRed,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(50.dp)
                        .clip(RoundedCornerShape(25.dp))
                        .background(SDColors.BrandGradientDiagonal)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Done",
                        color = Color.White,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

