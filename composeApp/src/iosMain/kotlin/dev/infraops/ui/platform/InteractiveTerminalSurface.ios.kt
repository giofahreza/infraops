package dev.infraops.ui.platform

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal actual fun InteractiveTerminalSurface(
    sessionKey: String,
    output: String,
    inputEnabled: Boolean,
    keyboardRequest: Int,
    keyboardDismissRequest: Int,
    pasteRequest: Int,
    pasteText: String?,
    onInput: (String) -> Unit,
    onResize: (columns: Int, rows: Int) -> Unit,
    modifier: Modifier,
) {
    val scrollState = rememberScrollState()
    val currentOnInput by rememberUpdatedState(onInput)
    val keyboardController = LocalSoftwareKeyboardController.current
    val inputFocusRequester = remember(sessionKey) { FocusRequester() }
    var command by remember(sessionKey) { mutableStateOf("") }
    LaunchedEffect(keyboardRequest) {
        if (keyboardRequest > 0) inputFocusRequester.requestFocus()
    }
    LaunchedEffect(keyboardDismissRequest) {
        if (keyboardDismissRequest > 0) keyboardController?.hide()
    }
    LaunchedEffect(pasteRequest) {
        if (pasteRequest > 0) pasteText?.takeIf(String::isNotEmpty)?.let(currentOnInput)
    }
    LaunchedEffect(output) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SelectionContainer(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scrollState),
        ) {
            Text(
                terminalPlainText(output),
                color = Color(0xFFF1F1F1),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.fillMaxWidth().padding(10.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                enabled = inputEnabled,
                singleLine = true,
                placeholder = { Text("Command") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    if (command.isNotEmpty()) currentOnInput(command + "\r")
                    command = ""
                }),
                modifier = Modifier.weight(1f).focusRequester(inputFocusRequester),
            )
            TextButton(
                enabled = inputEnabled && command.isNotEmpty(),
                onClick = {
                    currentOnInput(command + "\r")
                    command = ""
                },
            ) { Text("Send") }
        }
    }
}
