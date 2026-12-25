package com.calt.focus.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.calt.focus.ui.theme.MutedText

@Composable
fun JournalScreen(
    text: String,
    contentPadding: PaddingValues,
    onChange: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = contentPadding.calculateTopPadding() + 12.dp,
                bottom = contentPadding.calculateBottomPadding() + 16.dp,
            ),
    ) {
        Text(
            "Today’s journal. It saves on this phone as you type.",
            color = MutedText,
            style = MaterialTheme.typography.bodyMedium,
        )
        VoiceJournal { draft ->
            onChange(if (text.isBlank()) draft else text.trimEnd() + "\n" + draft)
        }
        OutlinedTextField(
            value = text,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp),
            placeholder = { Text("What happened, what to fix tomorrow") },
        )
    }
}
