package dev.infraops.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Platform terminal surface. The remote session remains owned by InfraOpsApp. */
@Composable
internal expect fun InteractiveTerminalSurface(
    sessionKey: String,
    output: String,
    inputEnabled: Boolean,
    keyboardRequest: Int,
    keyboardDismissRequest: Int,
    pasteRequest: Int,
    pasteText: String?,
    onInput: (String) -> Unit,
    onResize: (columns: Int, rows: Int) -> Unit,
    modifier: Modifier = Modifier,
)

/** Removes terminal controls for the plain-text iOS fallback. */
internal fun terminalPlainText(value: String): String = value
    .replace(Regex("\\u001B\\[[0-?]*[ -/]*[@-~]"), "")
    .replace(Regex("\\u001B\\].*?(?:\\u0007|\\u001B\\\\)"), "")
    .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), "")
    .replace("\r\n", "\n")
    .replace('\r', '\n')
