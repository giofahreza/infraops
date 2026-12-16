package dev.infraops.ui.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.terminal.RemoteTerminalTransport
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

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
    val currentOnInput by rememberUpdatedState(onInput)
    val currentOnResize by rememberUpdatedState(onResize)
    var terminalView by remember(sessionKey) { mutableStateOf<InfraOpsTerminalView?>(null) }

    LaunchedEffect(sessionKey, keyboardRequest) {
        if (keyboardRequest > 0) terminalView?.showKeyboard()
    }
    LaunchedEffect(sessionKey, keyboardDismissRequest) {
        if (keyboardDismissRequest > 0) terminalView?.hideKeyboard()
    }
    LaunchedEffect(sessionKey, pasteRequest) {
        if (pasteRequest > 0) terminalView?.pasteText(pasteText.orEmpty())
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            InfraOpsTerminalView(context).also { view ->
                terminalView = view
                view.onInput = { currentOnInput(it) }
                view.onResize = { columns, rows -> currentOnResize(columns, rows) }
                view.setInputEnabled(inputEnabled)
                view.updateOutput(output)
            }
        },
        update = { view ->
            terminalView = view
            view.onInput = { currentOnInput(it) }
            view.onResize = { columns, rows -> currentOnResize(columns, rows) }
            view.setInputEnabled(inputEnabled)
            view.updateOutput(output)
        },
    )
}

private class InfraOpsTerminalView(context: Context) : FrameLayout(context),
    TerminalViewClient,
    TerminalSessionClient {

    var onInput: ((String) -> Unit)? = null
    var onResize: ((columns: Int, rows: Int) -> Unit)? = null

    private val terminalView = TerminalView(context, null)
    private var transcript = ""
    private var inputEnabled = false
    private var textSizePx = (DEFAULT_TEXT_SIZE_SP * resources.displayMetrics.scaledDensity).toInt()
    private val session = TerminalSession(
        MAX_TRANSCRIPT_ROWS,
        this,
        object : RemoteTerminalTransport {
            override fun write(data: ByteArray, offset: Int, count: Int) {
                if (inputEnabled && count > 0) {
                    onInput?.invoke(String(data, offset, count, Charsets.UTF_8))
                }
            }

            override fun resize(columns: Int, rows: Int, cellWidthPixels: Int, cellHeightPixels: Int) {
                onResize?.invoke(columns, rows)
            }

            override fun close() = Unit
        },
    )

    init {
        setBackgroundColor(TERMINAL_BACKGROUND)
        terminalView.apply {
            setBackgroundColor(TERMINAL_BACKGROUND)
            setSoftKeyboardEnabled(false)
            isFocusable = false
            isFocusableInTouchMode = false
            setTerminalViewClient(this@InfraOpsTerminalView)
            setTextSize(textSizePx)
            setTypeface(Typeface.MONOSPACE)
            setTerminalCursorBlinkerRate(CURSOR_BLINK_MS)
            attachSession(session)
        }
        addView(
            terminalView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
    }

    fun updateOutput(value: String) {
        if (value == transcript) return
        if (value.startsWith(transcript)) {
            val appended = value.substring(transcript.length).toByteArray(Charsets.UTF_8)
            session.appendRemoteOutput(appended, 0, appended.size)
        } else {
            session.replaceRemoteOutput(value.toByteArray(Charsets.UTF_8))
        }
        transcript = value
    }

    fun setInputEnabled(enabled: Boolean) {
        inputEnabled = enabled
        terminalView.setSoftKeyboardEnabled(enabled)
        terminalView.isFocusable = enabled
        terminalView.isFocusableInTouchMode = enabled
        if (!enabled) {
            terminalView.clearFocus()
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(terminalView.windowToken, 0)
        }
    }

    fun showKeyboard() {
        if (!inputEnabled) return
        terminalView.requestFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.showSoftInput(terminalView, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hideKeyboard() {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(terminalView.windowToken, 0)
    }

    fun pasteText(value: String) {
        if (inputEnabled && value.isNotEmpty()) session.emulator?.paste(value)
    }

    override fun onScale(scale: Float): Float {
        if (scale in 0.9f..1.1f) return scale
        val direction = if (scale > 1f) 1 else -1
        val step = resources.displayMetrics.scaledDensity.toInt().coerceAtLeast(1)
        textSizePx = (textSizePx + direction * step).coerceIn(
            (MIN_TEXT_SIZE_SP * resources.displayMetrics.scaledDensity).toInt(),
            (MAX_TEXT_SIZE_SP * resources.displayMetrics.scaledDensity).toInt(),
        )
        terminalView.setTextSize(textSizePx)
        return 1f
    }

    override fun onSingleTapUp(event: MotionEvent) = showKeyboard()
    override fun shouldBackButtonBeMappedToEscape() = false
    override fun shouldEnforceCharBasedInput() = false
    override fun shouldUseCtrlSpaceWorkaround() = false
    override fun isTerminalViewSelected() = terminalView.hasFocus()
    override fun copyModeChanged(copyMode: Boolean) = Unit
    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession) = false
    override fun onKeyUp(keyCode: Int, e: KeyEvent) = false
    override fun onLongPress(event: MotionEvent) = false
    override fun readControlKey() = false
    override fun readAltKey() = false
    override fun readShiftKey() = false
    override fun readFnKey() = false
    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession) = false
    override fun onEmulatorSet() = terminalView.setTerminalCursorBlinkerState(true, true)
    override fun onTextChanged(changedSession: TerminalSession) = terminalView.onScreenUpdated()
    override fun onTitleChanged(changedSession: TerminalSession) = Unit
    override fun onSessionFinished(finishedSession: TerminalSession) = Unit

    override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Terminal", text))
    }

    override fun onPasteTextFromClipboard(session: TerminalSession?) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val value = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (value.isNotEmpty()) (session ?: this.session).emulator?.paste(value)
    }

    override fun onBell(session: TerminalSession) {
        terminalView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    override fun onColorsChanged(changedSession: TerminalSession) = terminalView.onScreenUpdated()
    override fun onTerminalCursorStateChange(state: Boolean) = terminalView.setTerminalCursorBlinkerState(state, true)
    override fun setTerminalShellPid(session: TerminalSession, pid: Int) = Unit
    override fun getTerminalCursorStyle() = TerminalEmulator.DEFAULT_TERMINAL_CURSOR_STYLE
    override fun logError(tag: String, message: String) { Log.e(tag, message) }
    override fun logWarn(tag: String, message: String) { Log.w(tag, message) }
    override fun logInfo(tag: String, message: String) { Log.i(tag, message) }
    override fun logDebug(tag: String, message: String) { Log.d(tag, message) }
    override fun logVerbose(tag: String, message: String) = Unit
    override fun logStackTraceWithMessage(tag: String, message: String, error: Exception) { Log.e(tag, message, error) }
    override fun logStackTrace(tag: String, error: Exception) { Log.e(tag, error.message, error) }

    private companion object {
        const val MAX_TRANSCRIPT_ROWS = 10_000
        const val DEFAULT_TEXT_SIZE_SP = 14
        const val MIN_TEXT_SIZE_SP = 8
        const val MAX_TEXT_SIZE_SP = 28
        const val CURSOR_BLINK_MS = 500
        const val TERMINAL_BACKGROUND = 0xff000000.toInt()
    }
}
