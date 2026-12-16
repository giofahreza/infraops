package dev.infraops.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.Canvas as ImageCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.infraops.shared.integration.ConnectionUseCases
import dev.infraops.shared.integration.FeatureContent
import dev.infraops.shared.integration.FeatureItem
import dev.infraops.shared.integration.InfraResult
import dev.infraops.shared.integration.OperationState
import dev.infraops.shared.integration.KubernetesManifestParser
import dev.infraops.shared.integration.KubernetesPodLogStreamSession
import dev.infraops.shared.integration.KubernetesPodExecEvent
import dev.infraops.shared.integration.KubernetesPodExecStreamSession
import dev.infraops.shared.integration.KubernetesPodOutputChannel
import dev.infraops.shared.integration.KubernetesPortForwardSession
import dev.infraops.shared.integration.KubernetesPortForwardStatus
import dev.infraops.shared.integration.PanelAction
import dev.infraops.shared.integration.IntegrationRegistry
import dev.infraops.shared.integration.ProxmoxAdapter
import dev.infraops.shared.integration.ProxmoxTerminalSession
import dev.infraops.shared.integration.ProxmoxVncEvent
import dev.infraops.shared.integration.ProxmoxVncFramebuffer
import dev.infraops.shared.integration.ProxmoxVncSession
import dev.infraops.shared.integration.KubernetesAdapter
import dev.infraops.shared.integration.CloudflareAdapter
import dev.infraops.shared.integration.PanelicaAdapter
import dev.infraops.shared.integration.PleskAdapter
import dev.infraops.shared.integration.CpanelAdapter
import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.ConnectionHealth
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.DataValue
import dev.infraops.shared.model.MachineSummary
import dev.infraops.shared.model.ProductCategory
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.model.ProductSummary
import dev.infraops.shared.model.SummarySnapshot
import dev.infraops.shared.platform.currentEpochMillis
import dev.infraops.shared.platform.PlatformLifecycle
import dev.infraops.shared.storage.AppSettingsRepository
import dev.infraops.shared.storage.ConnectionDraft
import dev.infraops.shared.storage.ConnectionRepository
import dev.infraops.ui.platform.InteractiveTerminalSurface
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.collect
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val Ink = Color(0xFF0B1215)
private val Panel = Color(0xFF142126)
private val Raised = Color(0xFF1B2A30)
private val Mint = Color(0xFF72E0B5)
private val Paper = Color(0xFFE9F2EE)
private val Muted = Color(0xFF9BAEAA)
private val Amber = Color(0xFFF2B66D)
private val Red = Color(0xFFFF8077)
private val TerminalScreenBackground = Color(0xFF1E1E1E)
private val TerminalToolbarBackground = Color(0xFF252526)
private val TerminalToolbarBorder = Color(0xFF3E3E3E)
private val TerminalToolbarActiveBackground = Color(0xFF564026)
private val TerminalToolbarActiveBorder = Color(0xFF80582F)
private val TerminalToolbarActiveText = Color(0xFFF2E7D5)
private val TerminalText = Color(0xFFD4D4D4)
private val TerminalMuted = Color(0xFF808080)
private val ProxmoxBackground = Color(0xFF242424)
private val ProxmoxCard = Color(0xFF191919)
private val ProxmoxRaised = Color(0xFF373737)
private val ProxmoxBorder = Color(0xFF333333)
private val ProxmoxAccent = Color(0xFFF57C17)
private val ProxmoxGreen = Color(0xFF10B981)
private val ProxmoxText = Color(0xFFF5F5F5)
private val ProxmoxMuted = Color(0xFFA3A3A3)
private val KubernetesResourceCategories = listOf("Workloads", "Network", "Config", "Storage", "Cluster", "Access Control", "Custom Resources")

private val infraOpsColors = darkColorScheme(
    primary = Mint,
    onPrimary = Ink,
    secondary = Amber,
    background = Ink,
    onBackground = Paper,
    surface = Panel,
    onSurface = Paper,
    surfaceVariant = Raised,
    onSurfaceVariant = Muted,
    error = Red,
)

private enum class Page { HUB, PICK_PRODUCT, CONNECTION_FORM, PRODUCT_HOME, FEATURE, SETTINGS }

private data class ManifestReview(
    val pending: PendingActionUi,
    val values: Map<String, String>,
    val lines: List<String>,
)

private data class TrackedOperationUi(
    val profile: ConnectionProfile,
    val operationId: String,
    val operationType: String,
    val metadata: Map<String, String>,
    val state: OperationState = OperationState.PENDING,
    val message: String? = null,
    val details: Map<String, String> = emptyMap(),
)

/** Shared Android/iOS operator UI: calm, high-contrast and dense enough for infrastructure status. */
@Composable
fun InfraOpsApp(
    onSystemBackHandlerChanged: (Boolean, () -> Unit) -> Unit = { _, _ -> },
    onImmersiveTerminalChanged: (Boolean) -> Unit = {},
    supportsAndroidFullscreenTerminal: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current
    val isForeground by PlatformLifecycle.isForeground.collectAsState()
    val repository = remember { ConnectionRepository() }
    val settings = remember { AppSettingsRepository() }
    val registry = remember { defaultRegistry() }
    val useCases = remember { ConnectionUseCases(repository, settings, registry) }

    var page by remember { mutableStateOf(Page.HUB) }
    var profiles by remember { mutableStateOf(emptyList<ConnectionProfile>()) }
    var active by remember { mutableStateOf<ConnectionProfile?>(null) }
    var selectedProduct by remember { mutableStateOf<ProductId?>(null) }
    var editingProfile by remember { mutableStateOf<ConnectionProfile?>(null) }
    var editingCredentials by remember { mutableStateOf<CredentialPayload?>(null) }
    var featureId by remember { mutableStateOf("overview") }
    var featureHistory by remember { mutableStateOf(emptyList<String>()) }
    var featureContent by remember { mutableStateOf<FeatureContent?>(null) }
    var addError by remember { mutableStateOf<String?>(null) }
    var appError by remember { mutableStateOf<String?>(null) }
    var operationNotice by remember { mutableStateOf<String?>(null) }
    var actionResult by remember { mutableStateOf<String?>(null) }
    var oneTimeSecret by remember { mutableStateOf<String?>(null) }
    var operationRoute by remember { mutableStateOf<String?>(null) }
    var trackedOperations by remember { mutableStateOf(emptyList<TrackedOperationUi>()) }
    var busy by remember { mutableStateOf(false) }
    var summaryRefreshing by remember { mutableStateOf(false) }
    var readOnly by remember { mutableStateOf(false) }
    var deleteCandidate by remember { mutableStateOf<ConnectionProfile?>(null) }
    var credentialRevokeCandidate by remember { mutableStateOf<ConnectionProfile?>(null) }
    var credentialRevokeBusy by remember { mutableStateOf(false) }
    var credentialRevokeError by remember { mutableStateOf<String?>(null) }
    var credentialRevokeResult by remember { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<PendingActionUi?>(null) }
    var manifestReview by remember { mutableStateOf<ManifestReview?>(null) }
    var actionBusy by remember { mutableStateOf(false) }
    var featureLoading by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchExpanded by remember { mutableStateOf(false) }
    var notifyOperations by remember { mutableStateOf(true) }
    var notifySuccess by remember { mutableStateOf(false) }
    var notifyFailure by remember { mutableStateOf(true) }
    var proxmoxTerminal by remember { mutableStateOf<ProxmoxTerminalSession?>(null) }
    var proxmoxVnc by remember { mutableStateOf<ProxmoxVncSession?>(null) }
    var proxmoxVncFramebuffer by remember { mutableStateOf<ProxmoxVncFramebuffer?>(null) }
    var proxmoxVncPhase by remember { mutableStateOf("Closed") }
    var proxmoxVncError by remember { mutableStateOf<String?>(null) }
    var terminalOutput by remember { mutableStateOf("") }
    var terminalPhase by remember { mutableStateOf("Closed") }
    var remoteSessionAttempt by remember { mutableStateOf(0) }
    var kubernetesLogOutput by remember { mutableStateOf("") }
    var kubernetesLogPhase by remember { mutableStateOf("Closed") }
    var kubernetesLogError by remember { mutableStateOf<String?>(null) }
    var kubernetesLogAttempt by remember { mutableStateOf(0) }
    var kubernetesSelectedContainer by remember { mutableStateOf<String?>(null) }
    var kubernetesTerminalOutput by remember { mutableStateOf("") }
    var kubernetesTerminalPhase by remember { mutableStateOf("Closed") }
    var kubernetesTerminalError by remember { mutableStateOf<String?>(null) }
    var kubernetesTerminalAttempt by remember { mutableStateOf(0) }
    var kubernetesTerminal by remember { mutableStateOf<KubernetesPodExecStreamSession?>(null) }
    var kubernetesPortForward by remember { mutableStateOf<KubernetesPortForwardSession?>(null) }
    var kubernetesPortForwardStatus by remember { mutableStateOf<KubernetesPortForwardStatus?>(null) }
    var kubernetesPortForwardTarget by remember { mutableStateOf<String?>(null) }
    var kubernetesPortForwardRemotePort by remember { mutableStateOf<Int?>(null) }
    var kubernetesPortForwardError by remember { mutableStateOf<String?>(null) }
    val proxmoxVncPointerMutex = remember { kotlinx.coroutines.sync.Mutex() }
    val terminalSessionIoMutex = remember { kotlinx.coroutines.sync.Mutex() }
    val snapshots = remember { mutableStateMapOf<String, SummarySnapshot>() }

    suspend fun refreshSummary(profile: ConnectionProfile) {
        val previous = snapshots[profile.id]
        val previousValue = previous?.value
        val latest = useCases.loadSummary(profile)
        snapshots[profile.id] = if (latest.value == null && previousValue != null) {
            previous.copy(
                value = staleSummary(previousValue, previous.refreshedAtEpochMillis ?: profile.createdAtEpochMillis),
                health = latest.health,
                error = latest.error,
            )
        } else latest
    }

    suspend fun reloadConnections() {
        profiles = repository.profiles()
        active = repository.activeProfile()
        profiles.forEach { profile ->
            refreshSummary(profile)
        }
    }

    LaunchedEffect(Unit) {
        readOnly = settings.isReadOnly()
        notifyOperations = settings.showOperationNotifications()
        notifySuccess = settings.notifySuccessfulOperations()
        notifyFailure = settings.notifyFailedOperations()
        reloadConnections()
    }

    LaunchedEffect(active?.id, featureId, isForeground) { oneTimeSecret = null }

    LaunchedEffect(page, active?.id, featureId, isForeground, notifyOperations, notifySuccess, notifyFailure, operationRoute, operationNotice) {
        val profile = active ?: return@LaunchedEffect
        val isProxmoxHome = page == Page.PRODUCT_HOME || (page == Page.FEATURE && featureId == "overview")
        if (!isProxmoxHome || profile.product != ProductId.PROXMOX || profile.isDemo || !isForeground) return@LaunchedEffect
        var knownStates = emptyMap<String, String?>()
        var initialized = false
        while (
            isForeground &&
            (page == Page.PRODUCT_HOME || (page == Page.FEATURE && featureId == "overview")) &&
            active?.id == profile.id
        ) {
            when (val result = useCases.loadFeature(profile, "tasks")) {
                is InfraResult.Success -> {
                    val current = result.value.items.associateBy { it.id }
                    if (initialized) {
                        current.forEach { (id, task) ->
                            val oldState = knownStates[id]
                            val newState = task.status
                            val route = task.fields["Feature route"]
                            val isPendingAction = route != null && route == operationRoute && operationNotice?.startsWith("Pending ·") == true
                            val completed = (oldState == "running" || isPendingAction) && newState in setOf("OK", "failed")
                            val shouldNotify = notifyOperations && when (newState) {
                                "OK" -> notifySuccess
                                "failed" -> notifyFailure
                                else -> false
                            }
                            if (completed && shouldNotify) {
                                val outcome = if (newState == "OK") "completed" else "failed"
                                val detail = task.fields["Result"]?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                                operationNotice = "Proxmox task $outcome · ${task.title}${task.subtitle?.let { " · $it" }.orEmpty()}$detail"
                                operationRoute = route
                            }
                        }
                    }
                    knownStates = current.mapValues { it.value.status }
                    initialized = true
                }
                is InfraResult.Failure -> Unit
            }
            delay(30_000)
        }
    }

    LaunchedEffect(page, active?.id, featureId, isForeground, notifyOperations, notifySuccess, notifyFailure, operationRoute, operationNotice) {
        val profile = active ?: return@LaunchedEffect
        val route = featureId
        if (!isForeground || page != Page.FEATURE || profile.product != ProductId.PROXMOX || profile.isDemo) return@LaunchedEffect
        when {
            route.startsWith("task:") -> {
                var previousState = featureContent?.fields?.get("State")
                while (isForeground && previousState !in setOf("succeeded", "failed")) {
                    delay(5_000)
                    if (!isForeground || page != Page.FEATURE || active?.id != profile.id || featureId != route) break
                    when (val result = useCases.loadFeature(profile, route)) {
                        is InfraResult.Success -> {
                            val next = result.value.fields["State"]
                            featureContent = result.value
                            appError = null
                            val notifyTask = notifyOperations && when (next) {
                                "succeeded" -> notifySuccess
                                "failed" -> notifyFailure
                                else -> false
                            }
                            val isPendingAction = route == operationRoute && operationNotice?.startsWith("Pending ·") == true
                            if ((previousState == "running" || isPendingAction) && next in setOf("succeeded", "failed") && notifyTask) {
                                val task = result.value.fields["Target"] ?: result.value.fields["UPID"] ?: "Proxmox task"
                                val outcome = if (next == "succeeded") "completed" else "failed"
                                operationNotice = "Proxmox operation $outcome · $task${result.value.fields["Result"]?.let { " · $it" }.orEmpty()}"
                            }
                            previousState = next
                        }
                        is InfraResult.Failure -> appError = "Task status refresh failed: ${result.error.message}"
                    }
                }
            }
            route.startsWith("node:") || route.startsWith("guest:") -> {
                while (isForeground) {
                    delay(30_000)
                    if (!isForeground || page != Page.FEATURE || active?.id != profile.id || featureId != route) break
                    when (val result = useCases.loadFeature(profile, route)) {
                        is InfraResult.Success -> {
                            featureContent = result.value
                            appError = null
                        }
                        is InfraResult.Failure -> appError = "Live metrics refresh failed: ${result.error.message}"
                    }
                }
            }
        }
    }

    LaunchedEffect(active?.id, isForeground, trackedOperations.map { it.operationId }) {
        val profile = active ?: return@LaunchedEffect
        while (isForeground && active?.id == profile.id) {
            val pending = trackedOperations.filter {
                it.profile.id == profile.id && it.state in setOf(OperationState.PENDING, OperationState.RUNNING)
            }
            if (pending.isEmpty()) break
            pending.forEach { operation ->
                when (val result = useCases.pollOperation(
                    profile = operation.profile,
                    operationId = operation.operationId,
                    operationType = operation.operationType,
                    metadata = operation.metadata,
                )) {
                    is InfraResult.Success -> {
                        val status = result.value
                        trackedOperations = trackedOperations.map { current ->
                            if (current.operationId == operation.operationId && current.profile.id == profile.id) {
                                current.copy(state = status.state, message = status.message, details = status.details)
                            } else current
                        }
                        if (status.state in setOf(OperationState.SUCCEEDED, OperationState.FAILED, OperationState.UNKNOWN)) {
                            val outcome = when (status.state) {
                                OperationState.SUCCEEDED -> "completed"
                                OperationState.FAILED -> "failed"
                                else -> "status unknown"
                            }
                            val includeNotice = notifyOperations && when (status.state) {
                                OperationState.SUCCEEDED -> notifySuccess
                                OperationState.FAILED, OperationState.UNKNOWN -> notifyFailure
                                else -> false
                            }
                            if (includeNotice) {
                                val detail = status.message?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
                                operationNotice = "${profile.product.label} operation $outcome · ${operation.operationId}$detail"
                            }
                        }
                    }
                    is InfraResult.Failure -> {
                        if (!result.error.retryable) {
                            trackedOperations = trackedOperations.map { current ->
                                if (current.operationId == operation.operationId && current.profile.id == profile.id) {
                                    current.copy(state = OperationState.UNKNOWN, message = "Status unavailable · ${result.error.message}")
                                } else current
                            }
                            if (notifyOperations) operationNotice = "Could not check ${profile.product.label} operation ${operation.operationId} · ${result.error.message}"
                        }
                    }
                }
            }
            delay(5_000)
        }
    }

    suspend fun openFeature(
        profile: ConnectionProfile,
        id: String,
        pushHistory: Boolean = page == Page.FEATURE,
        preserveContent: Boolean = false,
    ) {
        // Operation feedback belongs to the screen where the action ran. Keep it
        // through a same-screen refresh, but don't carry it into another feature
        // or connection.
        if (page != Page.FEATURE || active?.id != profile.id || featureId != id) {
            operationNotice = null
            actionResult = null
        }
        if (kubernetesPodIdentity(featureId) != kubernetesPodIdentity(id)) {
            kubernetesSelectedContainer = null
        }
        if (pushHistory && featureId != id) featureHistory = featureHistory + featureId
        else if (!pushHistory && page != Page.FEATURE) featureHistory = emptyList()
        featureId = id
        featureLoading = true
        if (!preserveContent) featureContent = null
        page = Page.FEATURE
        when (val result = useCases.loadFeature(profile, id)) {
            is InfraResult.Success -> featureContent = result.value
            is InfraResult.Failure -> appError = result.error.message
        }
        featureLoading = false
    }

    suspend fun openConnectionHome(profile: ConnectionProfile) {
        featureHistory = emptyList()
        appError = null
        if (profile.product == ProductId.PROXMOX) {
            openFeature(profile, "overview", pushHistory = false)
        } else {
            featureContent = null
            featureLoading = false
            page = Page.PRODUCT_HOME
        }
    }

    LaunchedEffect(page, active?.id, featureId, isForeground, kubernetesLogAttempt, kubernetesSelectedContainer, featureContent?.fields?.get("Selected container")) {
        val profile = active
        val route = featureId.split(':', limit = 3)
        if (profile != null && page == Page.FEATURE && profile.product == ProductId.KUBERNETES &&
            !profile.isDemo && isForeground && route.size == 3 && route[0] == "pod"
        ) {
            kubernetesLogOutput = ""
            kubernetesLogError = null
            kubernetesLogPhase = "Connecting"
            when (val result = useCases.openKubernetesPodLogStream(
                profile = profile,
                namespace = route[1],
                podName = route[2],
                container = kubernetesSelectedContainer ?: featureContent?.fields?.get("Selected container"),
            )) {
                is InfraResult.Success -> {
                    val session: KubernetesPodLogStreamSession = result.value
                    kubernetesLogPhase = "Streaming"
                    try {
                        while (true) {
                            val text = session.receiveText() ?: break
                            kubernetesLogOutput = (kubernetesLogOutput + text).takeLast(120_000)
                        }
                        kubernetesLogPhase = "Ended"
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        kubernetesLogError = error.message ?: "The Kubernetes log stream was interrupted"
                        kubernetesLogPhase = "Stream interrupted"
                    } finally {
                        session.close()
                    }
                }
                is InfraResult.Failure -> {
                    kubernetesLogError = result.error.message
                    kubernetesLogPhase = "Unavailable"
                }
            }
        } else {
            kubernetesLogOutput = ""
            kubernetesLogError = null
            kubernetesLogPhase = if (profile?.isDemo == true && page == Page.FEATURE && featureId.startsWith("pod:")) "Sample data" else "Closed"
        }
    }

    LaunchedEffect(kubernetesPortForward) {
        val session = kubernetesPortForward ?: return@LaunchedEffect
        session.status.collect { status ->
            kubernetesPortForwardStatus = status
            kubernetesPortForwardError = status.lastError
        }
    }

    LaunchedEffect(page, active?.id, featureId, readOnly, isForeground, kubernetesPortForward) {
        val session = kubernetesPortForward ?: return@LaunchedEffect
        val profile = active
        if (page != Page.FEATURE || profile?.product != ProductId.KUBERNETES || profile.isDemo ||
            featureId != kubernetesPortForwardTarget || readOnly || !isForeground
        ) {
            val reason = when {
                !isForeground -> "The port forward closed when InfraOps left the foreground. Reopen it when the app is active."
                readOnly -> "The port forward closed because the read-only lock was enabled."
                else -> null
            }
            session.close()
            if (kubernetesPortForward === session) {
                kubernetesPortForward = null
                kubernetesPortForwardStatus = null
                kubernetesPortForwardRemotePort = null
                if (reason != null) kubernetesPortForwardError = reason
            }
        }
    }

    LaunchedEffect(page, active?.id, featureId, readOnly, isForeground, kubernetesTerminalAttempt, kubernetesSelectedContainer) {
        val profile = active
        val route = featureId.removePrefix("pod-terminal:").split(':', limit = 3)
        if (profile != null && page == Page.FEATURE && profile.product == ProductId.KUBERNETES &&
            featureId.startsWith("pod-terminal:") && route.size >= 2 && !readOnly && !profile.isDemo && isForeground
        ) {
            kubernetesTerminalOutput = ""
            kubernetesTerminalError = null
            kubernetesTerminalPhase = "Connecting"
            when (val result = useCases.openKubernetesPodExecStream(
                profile = profile,
                namespace = route[0],
                podName = route[1],
                container = kubernetesSelectedContainer ?: featureContent?.fields?.get("Selected container"),
            )) {
                is InfraResult.Success -> {
                    val session = result.value
                    kubernetesTerminal = session
                    kubernetesTerminalPhase = "Connected"
                    try {
                        session.resize(columns = 80, rows = 24)
                        while (true) {
                            when (val event = session.receiveEvent()) {
                                null -> {
                                    kubernetesTerminalPhase = "Connection closed"
                                    break
                                }
                                is KubernetesPodExecEvent.Output -> {
                                    kubernetesTerminalOutput = (kubernetesTerminalOutput + event.text).takeLast(24_000)
                                }
                                is KubernetesPodExecEvent.Status -> {
                                    if (event.status != null && event.status != "Success") {
                                        kubernetesTerminalError = event.message ?: event.reason ?: "The Kubernetes command failed"
                                        kubernetesTerminalPhase = "Process ended"
                                    } else {
                                        kubernetesTerminalPhase = "Process ended"
                                    }
                                    break
                                }
                                is KubernetesPodExecEvent.ProtocolIssue -> {
                                    kubernetesTerminalError = event.message
                                    kubernetesTerminalPhase = "Protocol issue"
                                }
                            }
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        kubernetesTerminalError = error.message ?: "The Kubernetes terminal stream was interrupted"
                        kubernetesTerminalPhase = "Connection lost"
                    } finally {
                        session.close()
                        if (kubernetesTerminal === session) kubernetesTerminal = null
                    }
                }
                is InfraResult.Failure -> {
                    kubernetesTerminalPhase = "Unavailable"
                    kubernetesTerminalError = result.error.message
                }
            }
        } else if (page == Page.FEATURE && featureId.startsWith("pod-terminal:")) {
            kubernetesTerminalOutput = ""
            kubernetesTerminalError = null
            kubernetesTerminalPhase = when {
                readOnly -> "Read-only lock is on"
                active?.isDemo == true -> "Demo terminal preview"
                !isForeground -> "Closed while app is in the background"
                else -> "Unavailable"
            }
        } else {
            kubernetesTerminalOutput = ""
            kubernetesTerminalError = null
            kubernetesTerminalPhase = "Closed"
        }
    }

    LaunchedEffect(page, active?.id, featureId, readOnly, isForeground, remoteSessionAttempt) {
        val profile = active
        if (profile != null && isForeground && page == Page.FEATURE && !readOnly && !profile.isDemo &&
            profile.product == ProductId.PROXMOX && featureId.startsWith("terminal:")
        ) {
            terminalOutput = ""
            terminalPhase = "Connecting"
            when (val result = useCases.openProxmoxTerminal(profile, featureId)) {
                is InfraResult.Success -> {
                    val session = result.value
                    proxmoxTerminal = session
                    terminalPhase = "Connected"
                    try {
                        session.resize(columns = 80, rows = 24)
                        while (true) {
                            val text = session.receiveText() ?: break
                            terminalOutput = (terminalOutput + text).takeLast(24_000)
                        }
                        terminalPhase = "Connection closed"
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        terminalPhase = error.message?.let { "Connection lost · $it" } ?: "Connection lost"
                    } finally {
                        session.close()
                        if (proxmoxTerminal === session) proxmoxTerminal = null
                    }
                }
                is InfraResult.Failure -> terminalPhase = result.error.message
            }
        } else if (page == Page.FEATURE && featureId.startsWith("terminal:")) {
            terminalOutput = ""
            terminalPhase = when {
                readOnly -> "Read-only lock is on"
                active?.isDemo == true -> "Interactive terminal is disabled in demo mode"
                !isForeground -> "Closed while app is in the background"
                else -> "Unavailable"
            }
        } else {
            terminalPhase = "Closed"
            terminalOutput = ""
        }
    }

    LaunchedEffect(page, active?.id, featureId, readOnly, isForeground, remoteSessionAttempt) {
        val profile = active
        if (profile != null && isForeground && page == Page.FEATURE && !readOnly && !profile.isDemo &&
            profile.product == ProductId.PROXMOX && featureId.startsWith("console:qemu:")
        ) {
            proxmoxVncFramebuffer = null
            proxmoxVncError = null
            proxmoxVncPhase = "Connecting"
            when (val result = useCases.openProxmoxVnc(profile, featureId)) {
                is InfraResult.Success -> {
                    val session = result.value
                    proxmoxVnc = session
                    proxmoxVncPhase = "Connected"
                    try {
                        while (true) {
                            when (val event = session.receive()) {
                                is ProxmoxVncEvent.Framebuffer -> proxmoxVncFramebuffer = event.value
                                ProxmoxVncEvent.Bell -> Unit
                                is ProxmoxVncEvent.Clipboard -> Unit
                                is ProxmoxVncEvent.PointerPosition -> Unit
                                is ProxmoxVncEvent.Disconnected -> {
                                    proxmoxVncPhase = "Connection closed"
                                    proxmoxVncError = event.reason
                                    break
                                }
                            }
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        proxmoxVncPhase = "Connection lost"
                        proxmoxVncError = error.message ?: "The VM console connection was interrupted"
                    } finally {
                        session.close()
                        if (proxmoxVnc === session) proxmoxVnc = null
                    }
                }
                is InfraResult.Failure -> {
                    proxmoxVncPhase = "Unavailable"
                    proxmoxVncError = result.error.message
                }
            }
        } else if (page == Page.FEATURE && featureId.startsWith("console:")) {
            proxmoxVncFramebuffer = null
            proxmoxVncError = null
            proxmoxVncPhase = when {
                readOnly -> "Read-only lock is on"
                active?.isDemo == true -> "Live console unavailable in demo"
                !isForeground -> "Closed while app is in the background"
                else -> "Unavailable"
            }
        } else {
            proxmoxVncFramebuffer = null
            proxmoxVncError = null
            proxmoxVncPhase = "Closed"
        }
    }

    suspend fun backFeature(profile: ConnectionProfile) {
        val previous = featureHistory.lastOrNull()
        if (previous == null) {
            featureHistory = emptyList()
            page = if (profile.product == ProductId.PROXMOX && featureId == "overview") Page.HUB else Page.PRODUCT_HOME
            appError = null
            operationNotice = null
            actionResult = null
        } else {
            featureHistory = featureHistory.dropLast(1)
            openFeature(profile, previous, pushHistory = false)
        }
    }

    val navigateBack: () -> Unit = {
        when (page) {
            Page.FEATURE -> active?.let { profile -> scope.launch { backFeature(profile) } }
            Page.CONNECTION_FORM -> {
                if (editingProfile != null) {
                    page = Page.HUB
                    editingProfile = null
                    editingCredentials = null
                } else {
                    page = Page.PICK_PRODUCT
                }
            }
            Page.PRODUCT_HOME, Page.PICK_PRODUCT, Page.SETTINGS -> {
                page = Page.HUB
                operationNotice = null
                actionResult = null
            }
            Page.HUB -> Unit
        }
        appError = null
    }
    val currentNavigateBack = rememberUpdatedState(navigateBack)
    val stableNavigateBack = remember { { currentNavigateBack.value() } }
    SideEffect {
        onSystemBackHandlerChanged(page != Page.HUB, stableNavigateBack)
    }

    suspend fun runAction(pending: PendingActionUi, values: Map<String, String>, exactConfirmation: String) {
        val profile = pending.profile
        val spec = pending.spec
        val item = pending.item
        if (active?.id != profile.id) {
            appError = "The active connection changed. Reopen this action on the intended connection."
            pendingAction = null
            manifestReview = null
            return
        }
        val targetId = actionTarget(profile, pending.featureId, item)
        if (spec.exactTarget || spec.confirmationValue != null) {
            val expected = spec.confirmationValue ?: if (profile.product == ProductId.PROXMOX && targetId?.contains(':') == true) targetId.substringAfterLast(':') else targetId
            if (expected.isNullOrBlank() || exactConfirmation.trim() != expected) {
                appError = "Type the requested confirmation text exactly."
                return
            }
        }
        val fixedParameters = actionFixedParameters(profile, pending.featureId, item, spec, pending.content)
        val actionValues = values.toMutableMap()
        var actionTargetId = targetId
        if (profile.product == ProductId.PROXMOX && spec.id == "backup.create") {
            val selectedGuest = actionValues.remove("guest").orEmpty()
            val guestParts = selectedGuest.split(':', limit = 3)
            if (guestParts.size != 3 || guestParts[0] !in setOf("qemu", "lxc") || guestParts.any(String::isBlank)) {
                appError = "Select a valid VM or container to back up."
                return
            }
            val storageParts = actionValues["storage"].orEmpty().split(':', limit = 2)
            if (storageParts.size != 2 || storageParts.any(String::isBlank)) {
                appError = "Select a valid backup storage target."
                return
            }
            if (storageParts[0] != guestParts[1]) {
                appError = "Choose backup storage on the selected guest's current node."
                return
            }
            actionValues["kind"] = guestParts[0]
            actionValues["node"] = guestParts[1]
            actionValues["vmid"] = guestParts[2]
            actionValues["storage"] = storageParts[1]
            actionTargetId = selectedGuest
        }
        val parameters = buildJsonObject {
            fixedParameters.forEach { (key, value) -> put(key, JsonPrimitive(value)) }
            actionValues.forEach { (key, value) ->
            val input = spec.inputs.firstOrNull { it.key == key }
                if (profile.product == ProductId.PLESK && key == "domain_names") {
                    val domains = value.split(',', '\n').map(String::trim).filter(String::isNotBlank).distinct()
                    if (domains.isNotEmpty()) put(key, JsonArray(domains.map { JsonPrimitive(it) }))
                } else if (profile.product == ProductId.CPANEL && key == "source_paths") {
                    val paths = value.lineSequence().map(String::trim).filter(String::isNotBlank).distinct().toList()
                    if (paths.isNotEmpty()) put(key, JsonArray(paths.map { JsonPrimitive(it) }))
                } else if (profile.product == ProductId.CLOUDFLARE && spec.id == "cache.purge" && key in setOf("files", "tags", "hosts", "prefixes")) {
                    val entries = value.split(',', '\n').map(String::trim).filter(String::isNotBlank).distinct()
                    if (entries.isNotEmpty()) put(key, JsonArray(entries.map { JsonPrimitive(it) }))
                } else if (profile.product == ProductId.CLOUDFLARE && spec.id == "warp-device.tags.update" && key == "tags") {
                    put(key, JsonPrimitive(value))
                } else when (input?.kind) {
                    InputKind.BOOLEAN -> put(key, JsonPrimitive(value.equals("true", ignoreCase = true)))
                    InputKind.OPTIONAL_BOOLEAN -> if (value.isNotBlank()) put(key, JsonPrimitive(value.equals("true", ignoreCase = true)))
                    InputKind.MULTI_SELECT -> {
                        val selected = value.lineSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
                        put(key, JsonArray(selected.map(::JsonPrimitive)))
                    }
                    else -> if (
                        value.isNotBlank() ||
                        (profile.product == ProductId.PROXMOX && spec.id == "snapshot.update" && key == "description") ||
                        (profile.product == ProductId.CLOUDFLARE &&
                            spec.id in setOf("access.policy.create", "access.policy.update", "access.reusable-policy.create", "access.reusable-policy.update") &&
                            key in setOf("includeJson", "excludeJson", "requireJson"))
                    ) {
                        put(key, JsonPrimitive(value))
                    }
                }
            }
            if ((spec.exactTarget || spec.confirmationValue != null) && exactConfirmation.isNotBlank()) {
                put("confirmTarget", JsonPrimitive(exactConfirmation.trim()))
            }
        }
        val action = PanelAction(
            id = spec.id,
            targetId = actionTargetId,
            parameters = parameters,
            requiresConfirmation = spec.confirmation || spec.destructive,
            destructive = spec.destructive,
        )
        actionBusy = true
        appError = null
        actionResult = null
        oneTimeSecret = null
        when (val result = useCases.performAction(profile, profile.id, action, confirmed = spec.confirmation || spec.destructive)) {
            is InfraResult.Success -> {
                val receipt = result.value
                oneTimeSecret = receipt.oneTimeSecret?.takeIf(String::isNotBlank)
                val operationId = receipt.operationId
                val operationType = receipt.operationType
                // Demo screens already carry a persistent "actions simulated" hint.
                // Repeating that state in every receipt makes the feedback noisy.
                actionResult = receipt.message
                if (!receipt.completed && !operationId.isNullOrBlank() && !operationType.isNullOrBlank()) {
                    val tracked = TrackedOperationUi(
                        profile = profile,
                        operationId = operationId,
                        operationType = operationType,
                        metadata = receipt.operationMetadata,
                    )
                    trackedOperations = (trackedOperations.filterNot {
                        it.profile.id == profile.id && it.operationId == tracked.operationId
                    } + tracked).takeLast(50)
                }
                operationRoute = if (profile.product == ProductId.PROXMOX && !receipt.completed && !operationId.isNullOrBlank()) {
                    val taskId = operationId
                    val node = fixedParameters["node"] ?: actionValues["node"] ?: taskId.removePrefix("UPID:").substringBefore(':').takeIf { it.isNotBlank() }
                    node?.let { "task:$it:$taskId" }
                } else null
                operationNotice = null
                if (notifyOperations && (result.value.completed && notifySuccess || !result.value.completed)) {
                    val operation = result.value.operationId?.let { " · operation $it" }.orEmpty()
                    val simulated = if (result.value.simulated) "Demo · simulated · " else ""
                    operationNotice = if (result.value.completed) "$simulated${result.value.message}$operation" else "${simulated}Pending · ${result.value.message}$operation"
                }
                pendingAction = null
                if (active?.id == profile.id) {
                    val testId = result.value.operationId?.takeIf {
                        spec.id in setOf("access.policy-test.run", "access.policy-test.run-reusable")
                    }
                    val accountId = pending.featureId.substringAfter(':', "").substringBefore(':')
                    val destination = if (!testId.isNullOrBlank() && accountId.isNotBlank()) {
                        "access-policy-test:$accountId:$testId"
                    } else pending.featureId
                    openFeature(profile, destination, pushHistory = destination != pending.featureId)
                }
            }
            is InfraResult.Failure -> {
                actionResult = "Action failed · ${result.error.message}"
                appError = result.error.message
                operationNotice = null
            }
        }
        actionBusy = false
    }

    MaterialTheme(colorScheme = infraOpsColors) {
        val isProxmoxNodeScreen = page == Page.FEATURE && active?.product == ProductId.PROXMOX && featureId.startsWith("node:")
        val isProxmoxGuestScreen = page == Page.FEATURE && active?.product == ProductId.PROXMOX && featureId.startsWith("guest:")
        val isProxmoxDetailScreen = isProxmoxNodeScreen || isProxmoxGuestScreen
        val immersiveTerminalRoute = supportsAndroidFullscreenTerminal && page == Page.FEATURE && when (active?.product) {
            ProductId.PROXMOX -> featureId.startsWith("terminal:")
            ProductId.KUBERNETES -> featureId.startsWith("pod-terminal:")
            else -> false
        }
        val screenBackground = if (isProxmoxDetailScreen) ProxmoxBackground else Ink
        SideEffect { onImmersiveTerminalChanged(immersiveTerminalRoute) }
        val topBarRefreshLabel = when {
            page == Page.HUB -> "Refresh connections"
            page == Page.PRODUCT_HOME -> "Refresh summary"
            page == Page.FEATURE && featureId.startsWith("node:") -> "Refresh node"
            page == Page.FEATURE && featureId.startsWith("guest:") -> "Refresh guest details"
            page == Page.FEATURE && featureId.startsWith("console:") -> "Reconnect VM console"
            page == Page.FEATURE && featureId.startsWith("terminal:") -> "Reconnect terminal"
            page == Page.FEATURE -> "Refresh ${featureContent?.title ?: "feature"}"
            else -> "Refresh"
        }
        val topBarRefreshing = when (page) {
            Page.HUB -> busy
            Page.PRODUCT_HOME -> summaryRefreshing
            Page.FEATURE -> when {
                featureId.startsWith("console:") -> proxmoxVncPhase == "Connecting"
                featureId.startsWith("terminal:") -> terminalPhase == "Connecting"
                featureId.startsWith("pod-terminal:") -> kubernetesTerminalPhase == "Connecting"
                featureId.startsWith("pod:") -> kubernetesLogPhase == "Connecting"
                else -> featureLoading
            }
            else -> false
        }
        Surface(modifier = Modifier.fillMaxSize(), color = screenBackground) {
            Scaffold(containerColor = screenBackground) { padding ->
                BoxWithConstraints(
                    modifier = Modifier.fillMaxSize()
                        .then(if (immersiveTerminalRoute) Modifier else Modifier.padding(padding))
                        .imePadding().padding(horizontal = when {
                        immersiveTerminalRoute -> 0.dp
                        isProxmoxDetailScreen -> 12.dp
                        else -> 20.dp
                    }),
                ) {
                    // On a short viewport, let the focused field use the space normally occupied by the app header.
                    // Keep the search close action reachable while the keyboard is open on short screens.
                    val hideTopBar = maxHeight < 280.dp && !searchExpanded
                    val nodeHeaderProfile = active?.takeIf {
                        page == Page.FEATURE && it.product == ProductId.PROXMOX && featureId.startsWith("node:")
                    }
                    val nodeHeaderName = nodeHeaderProfile?.let { featureId.removePrefix("node:").substringBefore(':') }
                    val nodeHeaderActions = nodeHeaderProfile?.let { globalActions(it, featureId, featureContent) }.orEmpty()
                    val guestHeaderName = active?.takeIf {
                        page == Page.FEATURE && it.product == ProductId.PROXMOX && featureId.startsWith("guest:")
                    }?.let {
                        featureContent?.fields?.get("Name")?.takeIf(String::isNotBlank)
                            ?: featureContent?.title?.removeSuffix(" details")?.takeIf(String::isNotBlank)
                            ?: featureId.substringAfterLast(':')
                    }
                    Column(Modifier.fillMaxSize()) {
                        if (!hideTopBar && !immersiveTerminalRoute) {
                            TopBar(
                                active = active,
                                titleOverride = when (page) {
                                    Page.HUB -> "Connections"
                                    Page.PRODUCT_HOME -> "Dashboard"
                                    else -> null
                                },
                                canGoBack = page != Page.HUB,
                                showHubActions = page == Page.HUB,
                                showRefresh = page in setOf(Page.HUB, Page.PRODUCT_HOME, Page.FEATURE),
                                refreshLabel = topBarRefreshLabel,
                                searchExpanded = searchExpanded,
                                refreshing = topBarRefreshing,
                                onToggleSearch = {
                                    if (searchExpanded) {
                                        searchExpanded = false
                                        searchQuery = ""
                                    } else {
                                        searchExpanded = true
                                    }
                                },
                                onRefresh = {
                                    when (page) {
                                        Page.HUB -> scope.launch {
                                            busy = true
                                            appError = null
                                            try {
                                                reloadConnections()
                                            } finally {
                                                busy = false
                                            }
                                        }
                                        Page.PRODUCT_HOME -> active?.let { profile -> scope.launch {
                                            summaryRefreshing = true
                                            try {
                                                refreshSummary(profile)
                                            } finally {
                                                summaryRefreshing = false
                                            }
                                        } }
                                        Page.FEATURE -> active?.let { profile ->
                                            when {
                                                profile.product == ProductId.PROXMOX && (featureId.startsWith("terminal:") || featureId.startsWith("console:")) -> remoteSessionAttempt++
                                                profile.product == ProductId.KUBERNETES && featureId.startsWith("pod-terminal:") && !profile.isDemo -> kubernetesTerminalAttempt++
                                                profile.product == ProductId.KUBERNETES && featureId.startsWith("pod:") && !profile.isDemo -> kubernetesLogAttempt++
                                                else -> scope.launch { openFeature(profile, featureId, pushHistory = false, preserveContent = true) }
                                            }
                                        }
                                        else -> Unit
                                    }
                                },
                                onSettings = { page = Page.SETTINGS; appError = null },
                                onBack = navigateBack,
                                proxmoxNodeName = nodeHeaderName,
                                proxmoxGuestName = guestHeaderName,
                                proxmoxNodeOnline = featureContent?.fields?.get("Status") == "online",
                                proxmoxDemo = nodeHeaderProfile?.isDemo == true,
                                readOnly = readOnly,
                                nodeActions = nodeHeaderActions,
                                onOpenNodeTerminal = {
                                    val profile = nodeHeaderProfile
                                    val node = nodeHeaderName
                                    if (profile != null && node != null) scope.launch { openFeature(profile, "terminal:node:$node") }
                                },
                                onNodeAction = { spec ->
                                    val profile = nodeHeaderProfile
                                    if (profile != null) pendingAction = PendingActionUi(profile, featureId, null, spec, featureContent)
                                },
                            )
                        }

                        when (page) {
                        Page.HUB -> HubPage(
                            profiles = profiles,
                            active = active,
                            snapshots = snapshots,
                            searchQuery = searchQuery,
                            searchExpanded = searchExpanded,
                            error = appError,
                            onAdd = { page = Page.PICK_PRODUCT; appError = null },
                            onEdit = { profile ->
                                scope.launch {
                                    editingProfile = profile
                                    selectedProduct = profile.product
                                    editingCredentials = repository.credentials(profile)
                                    addError = null
                                    page = Page.CONNECTION_FORM
                                }
                            },
                            onSearch = { searchQuery = it },
                            onOpen = { profile ->
                                scope.launch {
                                    repository.setActive(profile.id)
                                    active = profile
                                    operationNotice = null
                                    actionResult = null
                                    operationRoute = null
                                    openConnectionHome(profile)
                                }
                            },
                            onDelete = { deleteCandidate = it },
                        )
                        Page.PICK_PRODUCT -> ProductPickerPage(
                            onSelect = { product -> editingProfile = null; editingCredentials = null; selectedProduct = product; page = Page.CONNECTION_FORM; addError = null },
                        )
                        Page.CONNECTION_FORM -> selectedProduct?.let { product ->
                            ConnectionFormPage(
                                product = product,
                                existingProfile = editingProfile,
                                existingProxmoxAuthType = editingCredentials?.proxmoxAuthType
                                    ?: CredentialPayload.PROXMOX_AUTH_API_TOKEN,
                                existingProxmoxAuthRealm = editingCredentials?.proxmoxAuthRealm ?: "pam",
                                existingAccessHeaders = editingCredentials?.let {
                                    it.cloudflareAccessClientId.isNotBlank() || it.cloudflareAccessClientSecret.isNotBlank()
                                } == true,
                                readOnly = readOnly,
                                busy = busy,
                                error = addError,
                                onRevoke = { profile ->
                                    credentialRevokeCandidate = profile
                                    credentialRevokeError = null
                                    credentialRevokeResult = null
                                },
                                onDemo = {
                                    scope.launch {
                                        busy = true
                                        try {
                                            active = useCases.addDemo(product)
                                            reloadConnections()
                                            actionResult = null
                                            operationRoute = null
                                            operationNotice = null
                                            val demoProfile = repository.activeProfile()
                                            active = demoProfile
                                            if (demoProfile != null) openConnectionHome(demoProfile) else page = Page.PRODUCT_HOME
                                        } catch (error: Throwable) {
                                            addError = error.message ?: "Could not open demo"
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                                onConnect = { displayName, endpoint, token, username, password, proxmoxAuthType, proxmoxAuthRealm, accessId, accessSecret, allowSelfSigned, clearAccessHeaders ->
                                    scope.launch {
                                        busy = true
                                        addError = null
                                        try {
                                            val draft = ConnectionDraft(
                                                displayName = displayName,
                                                product = product,
                                                endpoint = endpoint,
                                                allowSelfSignedCertificate = allowSelfSigned,
                                            )
                                            val oldCredentials = editingCredentials
                                            val credentials = CredentialPayload(
                                                apiToken = if (product == ProductId.PROXMOX && proxmoxAuthType != CredentialPayload.PROXMOX_AUTH_API_TOKEN) {
                                                    ""
                                                } else token.ifBlank { oldCredentials?.apiToken.orEmpty() },
                                                apiSecret = oldCredentials?.apiSecret.orEmpty(),
                                                username = when {
                                                    product == ProductId.PROXMOX && proxmoxAuthType == CredentialPayload.PROXMOX_AUTH_PASSWORD ->
                                                        username.ifBlank {
                                                            oldCredentials?.takeIf { it.proxmoxAuthType == proxmoxAuthType }?.username.orEmpty()
                                                        }
                                                    product in setOf(ProductId.PLESK, ProductId.CPANEL) -> username.ifBlank { oldCredentials?.username.orEmpty() }
                                                    else -> oldCredentials?.username.orEmpty()
                                                },
                                                password = when {
                                                    product == ProductId.PROXMOX && proxmoxAuthType == CredentialPayload.PROXMOX_AUTH_PASSWORD ->
                                                        password.ifBlank {
                                                            oldCredentials?.takeIf { it.proxmoxAuthType == proxmoxAuthType }?.password.orEmpty()
                                                        }
                                                    product in setOf(ProductId.PLESK, ProductId.CPANEL) -> password.ifBlank { oldCredentials?.password.orEmpty() }
                                                    else -> oldCredentials?.password.orEmpty()
                                                },
                                                proxmoxAuthType = if (product == ProductId.PROXMOX) proxmoxAuthType
                                                    else oldCredentials?.proxmoxAuthType ?: CredentialPayload.PROXMOX_AUTH_API_TOKEN,
                                                proxmoxAuthRealm = if (product == ProductId.PROXMOX) proxmoxAuthRealm
                                                    else oldCredentials?.proxmoxAuthRealm ?: "pam",
                                                cloudflareAccessClientId = if (clearAccessHeaders) "" else accessId.ifBlank { oldCredentials?.cloudflareAccessClientId.orEmpty() },
                                                cloudflareAccessClientSecret = if (clearAccessHeaders) "" else accessSecret.ifBlank { oldCredentials?.cloudflareAccessClientSecret.orEmpty() },
                                            )
                                            val result = editingProfile?.let { existing ->
                                                useCases.updateVerified(existing, draft, credentials)
                                            } ?: useCases.addVerified(draft, credentials)
                                            when (result) {
                                                is InfraResult.Success -> {
                                                    // This is an explicit connect action: persist the profile that was just verified
                                                    // before reloading, otherwise the previously active profile can be reopened.
                                                    repository.setActive(result.value.id)
                                                    reloadConnections()
                                                    val connectedProfile = repository.activeProfile() ?: result.value
                                                    active = connectedProfile
                                                    editingProfile = null
                                                    editingCredentials = null
                                                    openConnectionHome(connectedProfile)
                                                }
                                                is InfraResult.Failure -> addError = result.error.message
                                            }
                                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                            throw cancelled
                                        } catch (error: Throwable) {
                                            addError = error.message ?: "Could not connect to ${product.label}"
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                            )
                        }
                        Page.PRODUCT_HOME -> active?.let { profile ->
                            ProductHomePage(
                                profile = profile,
                                snapshot = snapshots[profile.id],
                                operationNotice = operationNotice,
                                actionResult = actionResult,
                                operationRoute = operationRoute,
                                onFeature = { id -> scope.launch { openFeature(profile, id, pushHistory = false) } },
                                onOpenOperation = { route -> scope.launch { openFeature(profile, route, pushHistory = false) } },
                                onSwitch = { page = Page.HUB; operationNotice = null; actionResult = null },
                                onDismissNotice = { operationNotice = null },
                                onDismissActionResult = {
                                    if (actionResult?.startsWith("Action failed ·") == true) appError = null
                                    actionResult = null
                                },
                            )
                        } ?: HubPage(
                            profiles = profiles,
                            active = active,
                            snapshots = snapshots,
                            searchQuery = searchQuery,
                            searchExpanded = searchExpanded,
                            error = appError,
                            onAdd = { page = Page.PICK_PRODUCT },
                            onEdit = {},
                            onSearch = { searchQuery = it },
                            onOpen = {},
                            onDelete = {},
                        )
                        Page.FEATURE -> active?.let { profile ->
                            FeaturePage(
                                profile = profile,
                                featureId = featureId,
                                fullscreenTerminal = immersiveTerminalRoute,
                                onBack = navigateBack,
                                onReconnectTerminal = {
                                    if (!profile.isDemo && !readOnly) {
                                        if (profile.product == ProductId.PROXMOX) remoteSessionAttempt++
                                        else if (profile.product == ProductId.KUBERNETES) kubernetesTerminalAttempt++
                                    }
                                },
                                content = featureContent,
                                loading = featureLoading,
                                readOnly = readOnly,
                                error = appError,
                                operationNotice = operationNotice,
                                actionResult = actionResult,
                                onDismissActionResult = {
                                    if (actionResult?.startsWith("Action failed ·") == true) appError = null
                                    actionResult = null
                                },
                                operationRoute = operationRoute,
                                terminalOutput = terminalOutput,
                                terminalPhase = terminalPhase,
                                proxmoxVncFramebuffer = proxmoxVncFramebuffer,
                                proxmoxVncPhase = proxmoxVncPhase,
                                proxmoxVncError = proxmoxVncError,
                                kubernetesLogOutput = kubernetesLogOutput,
                                kubernetesLogPhase = kubernetesLogPhase,
                                kubernetesLogError = kubernetesLogError,
                                kubernetesSelectedContainer = kubernetesSelectedContainer,
                                kubernetesTerminalOutput = kubernetesTerminalOutput,
                                kubernetesTerminalPhase = kubernetesTerminalPhase,
                                kubernetesTerminalError = kubernetesTerminalError,
                                kubernetesPortForward = if (kubernetesPortForwardTarget == featureId) kubernetesPortForward else null,
                                kubernetesPortForwardStatus = if (kubernetesPortForwardTarget == featureId) kubernetesPortForwardStatus else null,
                                kubernetesPortForwardRemotePort = if (kubernetesPortForwardTarget == featureId) kubernetesPortForwardRemotePort else null,
                                kubernetesPortForwardError = if (kubernetesPortForwardTarget == featureId) kubernetesPortForwardError else null,
                                onOpenOperation = { route -> scope.launch { openFeature(profile, route) } },
                                onOpenFeature = { id -> scope.launch { openFeature(profile, id) } },
                                onTerminalWrite = { text ->
                                    val session = proxmoxTerminal
                                    if (session != null) scope.launch {
                                        try {
                                            terminalSessionIoMutex.withLock { session.write(text) }
                                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                            throw cancelled
                                        } catch (error: Throwable) {
                                            terminalPhase = error.message ?: "Could not write to the terminal"
                                        }
                                    }
                                },
                                onTerminalResize = { columns, rows ->
                                    val session = proxmoxTerminal
                                    if (session != null) scope.launch {
                                        try {
                                            terminalSessionIoMutex.withLock { session.resize(columns, rows) }
                                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                            throw cancelled
                                        } catch (error: Throwable) {
                                            terminalPhase = error.message ?: "Could not resize the terminal"
                                        }
                                    }
                                },
                                onSelectKubernetesContainer = { kubernetesSelectedContainer = it },
                                onOpenKubernetesTerminal = { route -> scope.launch { openFeature(profile, route) } },
                                onOpenKubernetesPortForward = { remotePort ->
                                    scope.launch {
                                        kubernetesPortForward?.close()
                                        kubernetesPortForward = null
                                        kubernetesPortForwardStatus = null
                                        kubernetesPortForwardTarget = featureId
                                        kubernetesPortForwardRemotePort = remotePort
                                        kubernetesPortForwardError = null
                                        when (val result = useCases.openKubernetesPortForward(
                                            profile = profile,
                                            namespace = featureId.removePrefix("pod:").substringBefore(':'),
                                            podName = featureId.removePrefix("pod:").substringAfter(':', ""),
                                            remotePort = remotePort,
                                        )) {
                                            is InfraResult.Success -> {
                                                kubernetesPortForward = result.value
                                                kubernetesPortForwardStatus = result.value.status.value
                                            }
                                            is InfraResult.Failure -> kubernetesPortForwardError = result.error.message
                                        }
                                    }
                                },
                                onCloseKubernetesPortForward = {
                                    scope.launch {
                                        kubernetesPortForward?.close()
                                        kubernetesPortForward = null
                                        kubernetesPortForwardStatus = null
                                        kubernetesPortForwardRemotePort = null
                                    }
                                },
                                onKubernetesTerminalWrite = { text ->
                                    val session = kubernetesTerminal
                                    if (session != null) scope.launch {
                                        try {
                                            terminalSessionIoMutex.withLock { session.write(text) }
                                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                            throw cancelled
                                        } catch (error: Throwable) {
                                            kubernetesTerminalError = error.message ?: "Could not write to the Kubernetes terminal"
                                        }
                                    }
                                },
                                onKubernetesTerminalResize = { columns, rows ->
                                    val session = kubernetesTerminal
                                    if (session != null) scope.launch {
                                        try {
                                            terminalSessionIoMutex.withLock { session.resize(columns, rows) }
                                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                            throw cancelled
                                        } catch (error: Throwable) {
                                            kubernetesTerminalError = error.message ?: "Could not resize the Kubernetes terminal"
                                        }
                                    }
                                },
                                onVncPressKey = { keySym ->
                                    val session = proxmoxVnc
                                    if (session != null) scope.launch {
                                        runCatching {
                                            session.sendKey(keySym, down = true)
                                            session.sendKey(keySym, down = false)
                                        }.onFailure { proxmoxVncError = it.message ?: "Could not send VM keyboard input" }
                                    }
                                },
                                onVncText = { value ->
                                    val session = proxmoxVnc
                                    if (session != null) scope.launch {
                                        runCatching {
                                            value.forEach { character ->
                                                val keySym = vncKeySym(character)
                                                session.sendKey(keySym, down = true)
                                                session.sendKey(keySym, down = false)
                                            }
                                        }.onFailure { proxmoxVncError = it.message ?: "Could not send VM text input" }
                                    }
                                },
                                onVncCtrlC = {
                                    val session = proxmoxVnc
                                    if (session != null) scope.launch {
                                        runCatching {
                                            session.sendKey(0xffe3, down = true)
                                            session.sendKey('c'.code, down = true)
                                            session.sendKey('c'.code, down = false)
                                            session.sendKey(0xffe3, down = false)
                                        }.onFailure { proxmoxVncError = it.message ?: "Could not send VM shortcut" }
                                    }
                                },
                                onVncCtrlAltDelete = {
                                    val session = proxmoxVnc
                                    if (session != null) scope.launch {
                                        runCatching { session.sendCtrlAltDelete() }
                                            .onFailure { proxmoxVncError = it.message ?: "Could not send Ctrl+Alt+Del" }
                                    }
                                },
                                onVncPointer = { buttons, x, y ->
                                    val session = proxmoxVnc
                                    if (session != null) scope.launch {
                                        runCatching { proxmoxVncPointerMutex.withLock { session.sendPointer(buttons, x, y) } }
                                            .onFailure { proxmoxVncError = it.message ?: "Could not send VM pointer input" }
                                    }
                                },
                                onVncResize = { width, height ->
                                    val session = proxmoxVnc
                                    if (session != null) scope.launch {
                                        runCatching { session.resize(width, height) }
                                            .onFailure { proxmoxVncError = it.message ?: "The guest did not accept display resizing" }
                                    }
                                },
                                onAction = { item, spec ->
                                    val route = featureForNavigationAction(profile, featureId, spec.id, item, featureContent)
                                    if (route != null) scope.launch { openFeature(profile, route) }
                                    else {
                                        val pending = PendingActionUi(profile, featureId, item, spec, featureContent)
                                        if (spec.inputs.isEmpty() && !spec.confirmation && !spec.destructive) {
                                            scope.launch { runAction(pending, emptyMap(), "") }
                                        } else pendingAction = pending
                                    }
                                },
                                onGlobalAction = { spec ->
                                    val route = featureForNavigationAction(profile, featureId, spec.id, null, featureContent)
                                    if (route != null) scope.launch { openFeature(profile, route) }
                                    else pendingAction = PendingActionUi(profile, featureId, null, spec, featureContent)
                                },
                            )
                        }
                        Page.SETTINGS -> SettingsPage(
                            readOnly = readOnly,
                            notifications = notifyOperations,
                            notifySuccess = notifySuccess,
                            notifyFailure = notifyFailure,
                            onReadOnly = { value ->
                                readOnly = value
                                scope.launch { settings.setReadOnly(value) }
                            },
                            onNotifications = { value ->
                                notifyOperations = value
                                scope.launch { settings.setShowOperationNotifications(value) }
                            },
                            onNotifySuccess = { value ->
                                notifySuccess = value
                                scope.launch { settings.setNotifySuccessfulOperations(value) }
                            },
                            onNotifyFailure = { value ->
                                notifyFailure = value
                                scope.launch { settings.setNotifyFailedOperations(value) }
                            },
                        )
                        }
                    }
                }
            }
        }
    }

    MaterialTheme(colorScheme = infraOpsColors) {
    deleteCandidate?.let { profile ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("Remove ${profile.displayName}?") },
            text = { Text("This removes the saved connection and its local credentials.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repository.remove(profile.id)
                        registry.discardDemoState(profile)
                        snapshots.remove(profile.id)
                        deleteCandidate = null
                        reloadConnections()
                        page = Page.HUB
                    }
                }) { Text("Remove", color = Red) }
            },
            dismissButton = { TextButton(onClick = { deleteCandidate = null }) { Text("Cancel") } },
        )
    }

    credentialRevokeCandidate?.let { profile ->
        AlertDialog(
            onDismissRequest = { if (!credentialRevokeBusy) {
                credentialRevokeCandidate = null
                credentialRevokeError = null
                credentialRevokeResult = null
            } },
            title = { Text(if (credentialRevokeResult != null) "Token revoked" else "Revoke this API token?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(credentialRevokeResult ?: "This revokes the saved ${profile.product.label} API token remotely, then removes this connection and its local secret. This cannot be undone.")
                    credentialRevokeError?.let { ErrorBanner(it) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !credentialRevokeBusy,
                    onClick = {
                        if (credentialRevokeResult != null) {
                            credentialRevokeCandidate = null
                            credentialRevokeError = null
                            credentialRevokeResult = null
                            page = Page.HUB
                        } else scope.launch {
                            credentialRevokeBusy = true
                            credentialRevokeError = null
                            try {
                                when (val result = useCases.revokeSavedCredential(profile)) {
                                    is InfraResult.Success -> {
                                        credentialRevokeResult = result.value
                                        reloadConnections()
                                        page = Page.HUB
                                    }
                                    is InfraResult.Failure -> credentialRevokeError = result.error.message
                                }
                            } catch (error: Throwable) {
                                credentialRevokeError = error.message ?: "Could not revoke the saved credential"
                            } finally {
                                credentialRevokeBusy = false
                            }
                        }
                    },
                ) {
                    Text(
                        if (credentialRevokeResult != null) "Done" else if (credentialRevokeBusy) "Revoking…" else "Revoke and remove",
                        color = if (credentialRevokeBusy) Muted else Red,
                    )
                }
            },
            dismissButton = {
                if (credentialRevokeResult == null) TextButton(
                    enabled = !credentialRevokeBusy,
                    onClick = {
                        credentialRevokeCandidate = null
                        credentialRevokeError = null
                    },
                ) { Text("Cancel") }
            },
        )
    }

    oneTimeSecret?.let { secret ->
        AlertDialog(
            onDismissRequest = { oneTimeSecret = null },
            title = { Text("One-time secret", color = Paper) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Copy and store this value now. It will be cleared when you leave this screen or background the app.", color = Muted)
                    SelectionContainer {
                        Text(secret, color = Paper, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { clipboardManager.setText(AnnotatedString(secret)) }) {
                    Text("Copy", color = Mint)
                }
            },
            dismissButton = {
                TextButton(onClick = { oneTimeSecret = null }) { Text("Done", color = Muted) }
            },
            containerColor = Panel,
        )
    }

    pendingAction?.let { pending ->
        ActionDialog(
            pending = pending,
            busy = actionBusy,
            error = appError,
            onDismiss = {
                if (!actionBusy) {
                    if (appError != null && actionResult == "Action failed · $appError") appError = null
                    pendingAction = null
                }
            },
            onSubmit = { values, exact ->
                if (pending.profile.product == ProductId.KUBERNETES && pending.spec.id == "k8s.manifest.apply") {
                    val parsed = KubernetesManifestParser.parse(
                        source = values["manifest"].orEmpty(),
                        defaultNamespace = values["namespace"]?.ifBlank { "default" } ?: "default",
                    )
                    if (!parsed.isValid) {
                        appError = parsed.errors.joinToString("\n")
                    } else {
                        appError = null
                        manifestReview = ManifestReview(pending, values, parsed.previewLines())
                        pendingAction = null
                    }
                } else scope.launch { runAction(pending, values, exact) }
            },
        )
    }

    manifestReview?.let { review ->
        ManifestReviewDialog(
            review = review,
            busy = actionBusy,
            onDismiss = { if (!actionBusy) manifestReview = null },
            onApply = {
                manifestReview = null
                scope.launch { runAction(review.pending, review.values, "") }
            },
        )
    }
    }
}

@Composable
private fun TopBar(
    active: ConnectionProfile?,
    titleOverride: String? = null,
    canGoBack: Boolean,
    showHubActions: Boolean,
    showRefresh: Boolean,
    refreshLabel: String,
    searchExpanded: Boolean,
    refreshing: Boolean,
    onToggleSearch: () -> Unit,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit,
    proxmoxNodeName: String? = null,
    proxmoxGuestName: String? = null,
    proxmoxNodeOnline: Boolean = false,
    proxmoxDemo: Boolean = false,
    readOnly: Boolean = false,
    nodeActions: List<ActionSpec> = emptyList(),
    onOpenNodeTerminal: () -> Unit = {},
    onNodeAction: (ActionSpec) -> Unit = {},
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxHeight < 560.dp || maxWidth < 360.dp
        val compactNodeHeader = maxWidth < 390.dp
        val compactNodeIdentity = maxWidth < 350.dp
        val wideNodeHeader = maxWidth >= 420.dp
        val showNodeTerminalShortcut = maxWidth >= 320.dp
        val navigationTitle = titleOverride ?: active?.let { profile ->
            if (profile.isDemo && LocalDensity.current.fontScale > 1.2f) {
                profile.product.label.removeSuffix(" VE").substringBefore(" /")
            } else {
                profile.displayName
            }
        } ?: "Infrastructure console"
        var nodeMenuExpanded by remember(proxmoxNodeName) { mutableStateOf(false) }
        Row(
            modifier = Modifier.fillMaxWidth().padding(
                top = if (compact || proxmoxNodeName != null || proxmoxGuestName != null) 4.dp else 18.dp,
                bottom = if (compact || proxmoxNodeName != null || proxmoxGuestName != null) 4.dp else 22.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (proxmoxGuestName != null) {
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = "Back" },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                ) {
                    Text("‹", color = ProxmoxText, fontSize = 30.sp, lineHeight = 32.sp)
                }
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp)
                        .semantics(mergeDescendants = true) { contentDescription = proxmoxGuestName },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        proxmoxGuestName,
                        color = ProxmoxText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (showRefresh) {
                    IconActionButton(
                        label = if (refreshing) "Refreshing guest" else refreshLabel,
                        icon = ToolbarIcon.REFRESH,
                        enabled = !refreshing,
                        showProgress = refreshing,
                        iconTint = ProxmoxText,
                        containerColor = Color(0xFF333333),
                        onClick = onRefresh,
                    )
                }
                IconActionButton("Settings", ToolbarIcon.SETTINGS, onClick = onSettings)
            } else if (proxmoxNodeName != null) {
                if (canGoBack) {
                    Row(
                        Modifier.then(
                            if (compactNodeHeader) Modifier.size(48.dp)
                            else Modifier.widthIn(min = 76.dp).heightIn(min = 48.dp),
                        ).clip(CircleShape)
                            .background(Color(0xFF333333)).clickable(role = Role.Button, onClick = onBack)
                            .semantics { contentDescription = "Back" }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Canvas(Modifier.size(18.dp)) {
                            val unit = size.minDimension / 24f
                            val stroke = Stroke(width = 2.5f * unit, cap = StrokeCap.Round)
                            drawLine(ProxmoxText, Offset(15f * unit, 4f * unit), Offset(7f * unit, 12f * unit), stroke.width, cap = StrokeCap.Round)
                            drawLine(ProxmoxText, Offset(7f * unit, 12f * unit), Offset(15f * unit, 20f * unit), stroke.width, cap = StrokeCap.Round)
                        }
                        if (!compactNodeHeader) {
                            Spacer(Modifier.width(6.dp))
                            Text("Back", color = ProxmoxText, fontSize = 14.sp, maxLines = 1)
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(15.dp)).background(ProxmoxCard)
                        .padding(horizontal = if (compactNodeIdentity) 6.dp else 10.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = buildString {
                                append("Proxmox node $proxmoxNodeName, ")
                                append(if (proxmoxNodeOnline) "online" else "offline or unavailable")
                                if (proxmoxDemo) append(", demo data")
                                if (readOnly) append(", read only")
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (!compactNodeIdentity) {
                        Canvas(Modifier.size(24.dp)) {
                            val unit = size.minDimension / 24f
                            val line = Stroke(width = 1.9f * unit)
                            drawOval(ProxmoxAccent, Offset(4f * unit, 3f * unit), Size(16f * unit, 6f * unit), style = line)
                            drawLine(ProxmoxAccent, Offset(4f * unit, 6f * unit), Offset(4f * unit, 18f * unit), line.width)
                            drawLine(ProxmoxAccent, Offset(20f * unit, 6f * unit), Offset(20f * unit, 18f * unit), line.width)
                            drawArc(ProxmoxAccent, 0f, 180f, false, Offset(4f * unit, 9f * unit), Size(16f * unit, 6f * unit), style = line)
                            drawArc(ProxmoxAccent, 0f, 180f, false, Offset(4f * unit, 15f * unit), Size(16f * unit, 6f * unit), style = line)
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(proxmoxNodeName, color = ProxmoxText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if ((proxmoxDemo || readOnly) && !compact && wideNodeHeader) {
                        Spacer(Modifier.width(7.dp))
                        Text(
                            if (readOnly && !proxmoxDemo) "LOCKED" else "DEMO",
                            color = if (proxmoxDemo) ProxmoxGreen else ProxmoxAccent,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                            modifier = Modifier.background((if (proxmoxDemo) ProxmoxGreen else ProxmoxAccent).copy(alpha = .12f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 4.dp),
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                if (showNodeTerminalShortcut) {
                    IconActionButton(
                        label = "Open host terminal",
                        icon = ToolbarIcon.TERMINAL,
                        enabled = proxmoxNodeOnline && !readOnly,
                        iconTint = ProxmoxAccent,
                        containerColor = Color(0xFF1D1D1D),
                        onClick = onOpenNodeTerminal,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Box {
                    IconActionButton("More node actions", ToolbarIcon.MORE, iconTint = ProxmoxText, containerColor = Color(0xFF333333), onClick = { nodeMenuExpanded = true })
                    DropdownMenu(expanded = nodeMenuExpanded, onDismissRequest = { nodeMenuExpanded = false }) {
                        if (!showNodeTerminalShortcut) DropdownMenuItem(
                            text = { Text("Open host terminal", color = Paper) },
                            enabled = proxmoxNodeOnline && !readOnly,
                            onClick = { nodeMenuExpanded = false; onOpenNodeTerminal() },
                        )
                        nodeActions.filter { it.id != "nav.terminal" }.forEach { action ->
                            DropdownMenuItem(
                                text = { Text(action.label, color = if (action.destructive) Red else Paper) },
                                enabled = proxmoxNodeOnline && !readOnly,
                                onClick = { nodeMenuExpanded = false; onNodeAction(action) },
                            )
                        }
                    }
                }
                if (showRefresh) {
                    IconActionButton(
                        label = if (refreshing) "Refreshing node" else refreshLabel,
                        icon = ToolbarIcon.REFRESH,
                        enabled = !refreshing,
                        showProgress = refreshing,
                        iconTint = ProxmoxText,
                        containerColor = Color(0xFF333333),
                        onClick = onRefresh,
                    )
                }
                IconActionButton("Settings", ToolbarIcon.SETTINGS, onClick = onSettings)
            } else {
                if (canGoBack) {
                    TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("‹  Back", color = Muted) }
                    Spacer(Modifier.width(6.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("INFRAOPS", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Mint, letterSpacing = 2.sp)
                    Text(navigationTitle, fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (showHubActions) {
                    IconActionButton(
                        label = if (searchExpanded) "Close connection search" else "Search connections",
                        icon = if (searchExpanded) ToolbarIcon.CLOSE else ToolbarIcon.SEARCH,
                        onClick = onToggleSearch,
                    )
                }
                if (showRefresh) {
                    IconActionButton(
                        label = if (refreshing) "Refreshing" else refreshLabel,
                        icon = ToolbarIcon.REFRESH,
                        enabled = !refreshing,
                        showProgress = refreshing,
                        onClick = onRefresh,
                    )
                }
                IconActionButton("Settings", ToolbarIcon.SETTINGS, onClick = onSettings)
            }
        }
    }
}

private enum class ToolbarIcon { SEARCH, CLOSE, REFRESH, SETTINGS, TERMINAL, MORE, FILTER, ADD }

@Composable
private fun IconActionButton(
    label: String,
    icon: ToolbarIcon,
    enabled: Boolean = true,
    showProgress: Boolean = false,
    iconTint: Color? = null,
    containerColor: Color? = null,
    roundedSquare: Boolean = false,
    buttonSize: androidx.compose.ui.unit.Dp = 48.dp,
    onClick: () -> Unit,
) {
    val shape = if (roundedSquare) RoundedCornerShape(14.dp) else CircleShape
    Box(
        modifier = Modifier
            .size(buttonSize)
            .clip(shape)
            .background(containerColor ?: Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (showProgress) {
            CircularProgressIndicator(modifier = Modifier.size(19.dp), color = Mint, strokeWidth = 2.dp)
        } else {
            Canvas(Modifier.size(22.dp)) {
                val unit = size.minDimension / 24f
                val tint = iconTint ?: if (enabled) Mint else Muted
                val line = Stroke(width = 1.9f * unit, cap = StrokeCap.Round)
                fun point(x: Float, y: Float) = Offset(x * unit, y * unit)
                when (icon) {
                    ToolbarIcon.SEARCH -> {
                        drawCircle(tint, radius = 6.5f * unit, center = point(10f, 10f), style = line)
                        drawLine(tint, point(15f, 15f), point(20.5f, 20.5f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                    }
                    ToolbarIcon.CLOSE -> {
                        drawLine(tint, point(6f, 6f), point(18f, 18f), strokeWidth = 2f * unit, cap = StrokeCap.Round)
                        drawLine(tint, point(18f, 6f), point(6f, 18f), strokeWidth = 2f * unit, cap = StrokeCap.Round)
                    }
                    ToolbarIcon.REFRESH -> {
                        drawArc(tint, 48f, 292f, false, point(3f, 3f), Size(18f * unit, 18f * unit), style = line)
                        drawLine(tint, point(18.5f, 4.5f), point(18.5f, 10f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                        drawLine(tint, point(18.5f, 4.5f), point(13f, 4.5f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                    }
                    ToolbarIcon.SETTINGS -> {
                        val spokes = listOf(
                            point(12f, 1.5f) to point(12f, 5f), point(12f, 19f) to point(12f, 22.5f),
                            point(1.5f, 12f) to point(5f, 12f), point(19f, 12f) to point(22.5f, 12f),
                            point(4.5f, 4.5f) to point(7f, 7f), point(17f, 17f) to point(19.5f, 19.5f),
                            point(19.5f, 4.5f) to point(17f, 7f), point(7f, 17f) to point(4.5f, 19.5f),
                        )
                        spokes.forEach { (from, to) -> drawLine(tint, from, to, strokeWidth = 2.2f * unit, cap = StrokeCap.Round) }
                        drawCircle(tint, radius = 6.6f * unit, center = point(12f, 12f), style = line)
                        drawCircle(tint, radius = 2.4f * unit, center = point(12f, 12f), style = line)
                    }
                    ToolbarIcon.TERMINAL -> {
                        drawRoundRect(tint, topLeft = point(2f, 3f), size = Size(20f * unit, 18f * unit), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f * unit), style = line)
                        drawLine(tint, point(6f, 8f), point(9f, 11f), strokeWidth = 2f * unit, cap = StrokeCap.Round)
                        drawLine(tint, point(9f, 11f), point(6f, 14f), strokeWidth = 2f * unit, cap = StrokeCap.Round)
                        drawLine(tint, point(12f, 14f), point(17f, 14f), strokeWidth = 2f * unit, cap = StrokeCap.Round)
                    }
                    ToolbarIcon.MORE -> listOf(6f, 12f, 18f).forEach { x -> drawCircle(tint, radius = 1.8f * unit, center = point(x, 12f)) }
                    ToolbarIcon.FILTER -> {
                        drawLine(tint, point(3f, 6f), point(21f, 6f), strokeWidth = 1.8f * unit, cap = StrokeCap.Round)
                        drawLine(tint, point(3f, 12f), point(21f, 12f), strokeWidth = 1.8f * unit, cap = StrokeCap.Round)
                        drawLine(tint, point(3f, 18f), point(21f, 18f), strokeWidth = 1.8f * unit, cap = StrokeCap.Round)
                        drawCircle(Ink, radius = 2.7f * unit, center = point(8f, 6f))
                        drawCircle(tint, radius = 2.5f * unit, center = point(8f, 6f), style = line)
                        drawCircle(Ink, radius = 2.7f * unit, center = point(16f, 12f))
                        drawCircle(tint, radius = 2.5f * unit, center = point(16f, 12f), style = line)
                        drawCircle(Ink, radius = 2.7f * unit, center = point(10f, 18f))
                        drawCircle(tint, radius = 2.5f * unit, center = point(10f, 18f), style = line)
                    }
                    ToolbarIcon.ADD -> {
                        drawLine(tint, point(12f, 4f), point(12f, 20f), strokeWidth = 2.4f * unit, cap = StrokeCap.Round)
                        drawLine(tint, point(4f, 12f), point(20f, 12f), strokeWidth = 2.4f * unit, cap = StrokeCap.Round)
                    }
                }
            }
        }
    }
}

@Composable
private fun HubPage(
    profiles: List<ConnectionProfile>,
    active: ConnectionProfile?,
    snapshots: Map<String, SummarySnapshot>,
    searchQuery: String,
    searchExpanded: Boolean,
    error: String?,
    onAdd: () -> Unit,
    onEdit: (ConnectionProfile) -> Unit,
    onSearch: (String) -> Unit,
    onOpen: (ConnectionProfile) -> Unit,
    onDelete: (ConnectionProfile) -> Unit,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val searchFocusRequester = remember { FocusRequester() }
    val hasLiveConnections = profiles.any { !it.isDemo }
    var ageClock by remember { mutableStateOf(currentEpochMillis()) }
    LaunchedEffect(hasLiveConnections) {
        if (!hasLiveConnections) return@LaunchedEffect
        while (true) {
            delay(60_000)
            ageClock = currentEpochMillis()
        }
    }
    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            searchFocusRequester.requestFocus()
            keyboardController?.show()
        } else {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }
    val visibleProfiles = profiles.filter { profile ->
        val query = searchQuery.trim()
        query.isBlank() || profile.displayName.contains(query, ignoreCase = true) ||
            profile.product.label.contains(query, ignoreCase = true) || profile.endpoint.contains(query, ignoreCase = true)
    }
    Column(Modifier.fillMaxSize()) {
        if (error != null) {
            ErrorBanner(error)
            Spacer(Modifier.height(8.dp))
        }
        if (searchExpanded) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearch,
                label = { Text("Search connections") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus(); keyboardController?.hide() }),
                modifier = Modifier.fillMaxWidth().focusRequester(searchFocusRequester),
            )
            Spacer(Modifier.height(8.dp))
        } else {
            Spacer(Modifier.height(4.dp))
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (profiles.isEmpty()) {
                item(key = "empty-connections") { EmptyConnections(onAdd) }
            } else {
                items(visibleProfiles, key = { it.id }) { profile ->
                    ConnectionCard(
                        profile = profile,
                        summary = snapshots[profile.id],
                        ageClock = ageClock,
                        showFreshness = !profile.isDemo,
                        selected = active?.id == profile.id,
                        onOpen = { onOpen(profile) },
                        onEdit = { onEdit(profile) },
                        onDelete = { onDelete(profile) },
                    )
                }
                if (visibleProfiles.isEmpty()) item(key = "no-match") {
                    Text("No connections match '$searchQuery'.", color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                }
                item(key = "add-connection") {
                    Button(
                        onClick = onAdd,
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
                    ) { Text("＋   Add connection", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

@Composable
private fun EmptyConnections(onAdd: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 30.dp, bottom = 18.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("GET STARTED", color = Mint, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        Text("Your systems,\nin one view.", color = Paper, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        Text("Connect a server, or explore a demo.", color = Muted, fontSize = 15.sp, lineHeight = 22.sp)
        Spacer(Modifier.height(20.dp))
        EmptyUsagePreview()
        Spacer(Modifier.height(20.dp))
        OutlinedButton(onClick = onAdd, shape = RoundedCornerShape(12.dp)) { Text("Add connection", color = Mint) }
    }
}

@Composable
private fun EmptyUsagePreview() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Raised),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("RESOURCE USAGE", color = Muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.sp)
            listOf("CPU", "Memory", "Storage").forEach { label ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = Muted, fontSize = 12.sp)
                        Spacer(Modifier.weight(1f))
                        Text("—", color = Muted, fontSize = 12.sp)
                    }
                    Box(
                        Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(5.dp)).background(Raised),
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionCardActions(
    profile: ConnectionProfile,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    var expanded by remember(profile.id) { mutableStateOf(false) }
    Box {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = { expanded = true })
                .semantics { contentDescription = "More actions for ${profile.displayName}" },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(18.dp)) {
                val radius = 1.5.dp.toPx()
                val spacing = 5.dp.toPx()
                val centerY = size.height / 2f
                listOf(-spacing, 0f, spacing).forEach { offsetX ->
                    drawCircle(
                        color = Muted,
                        radius = radius,
                        center = Offset(size.width / 2f + offsetX, centerY),
                    )
                }
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (!profile.isDemo) {
                DropdownMenuItem(
                    text = { Text("Edit connection") },
                    onClick = {
                        expanded = false
                        onEdit()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Remove connection", color = Red) },
                onClick = {
                    expanded = false
                    onRemove()
                },
            )
        }
    }
}

@Composable
private fun ConnectionCard(
    profile: ConnectionProfile,
    summary: SummarySnapshot?,
    ageClock: Long,
    showFreshness: Boolean,
    selected: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).selectable(
            selected = selected,
            role = Role.Button,
            onClick = onOpen,
        ).border(
            if (selected) 1.dp else 0.dp,
            if (selected) Mint.copy(alpha = .65f) else Color.Transparent,
            RoundedCornerShape(18.dp),
        ),
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(healthColor(summary?.health)))
                Spacer(Modifier.width(9.dp))
                if (profile.isDemo) {
                    Text("DEMO", color = Mint, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.background(Mint.copy(alpha = .12f), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 4.dp))
                    Spacer(Modifier.weight(1f))
                } else {
                    Text(profile.product.label.uppercase(), fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Muted, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                }
                if (selected) {
                    Canvas(Modifier.size(18.dp).semantics { contentDescription = "Active connection" }) {
                        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(Mint, Offset(size.width * .16f, size.height * .52f), Offset(size.width * .40f, size.height * .75f), stroke.width, cap = StrokeCap.Round)
                        drawLine(Mint, Offset(size.width * .40f, size.height * .75f), Offset(size.width * .85f, size.height * .25f), stroke.width, cap = StrokeCap.Round)
                    }
                    Spacer(Modifier.width(4.dp))
                }
                ConnectionCardActions(profile, onEdit, onDelete)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (profile.isDemo) profile.product.label else profile.displayName,
                color = Paper,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
            )
            if (!profile.isDemo) {
                Text(profile.endpoint, color = Muted, fontSize = 12.sp, maxLines = 1)
            }
            Spacer(Modifier.height(12.dp))
            SummaryLine(summary, ageClock, showFreshness)
        }
    }
}

private data class ResourceMetric(
    val label: String,
    val value: String,
    val detail: String? = null,
    val progress: Float? = null,
)

private fun machineResourceMetrics(summary: MachineSummary): List<ResourceMetric> = buildList {
    val cpuDetail = if (summary.cpuLabel is DataValue.Missing) null else formatData(summary.cpuLabel) { it }
    val cpu = when (val value = summary.cpuPercent) {
        is DataValue.Available -> ResourceMetric("CPU", formatPercent(value.value), cpuDetail, (value.value / 100.0).toFloat().coerceIn(0f, 1f))
        is DataValue.Stale -> ResourceMetric("CPU", "${formatPercent(value.value)} · stale", cpuDetail, (value.value / 100.0).toFloat().coerceIn(0f, 1f))
        is DataValue.Unavailable -> ResourceMetric("CPU", "Unavailable", cpuDetail)
        DataValue.Missing -> null
    }
    cpu?.let(::add)
    byteMetric("Memory", summary.memoryUsedBytes, summary.memoryTotalBytes)?.let(::add)
    byteMetric("Disk", summary.diskUsedBytes, summary.diskTotalBytes)?.let(::add)
}

private fun byteMetric(label: String, used: DataValue<Long>, total: DataValue<Long>): ResourceMetric? {
    if (used is DataValue.Missing && total is DataValue.Missing) return null
    val usedValue = when (used) {
        is DataValue.Available -> used.value
        is DataValue.Stale -> used.value
        is DataValue.Unavailable, DataValue.Missing -> null
    }
    val totalValue = when (total) {
        is DataValue.Available -> total.value
        is DataValue.Stale -> total.value
        is DataValue.Unavailable, DataValue.Missing -> null
    }
    val stale = used is DataValue.Stale || total is DataValue.Stale
    val unavailable = used is DataValue.Unavailable || total is DataValue.Unavailable
    val progress = if (usedValue != null && totalValue != null && totalValue > 0L && usedValue >= 0L) {
        (usedValue.toDouble() / totalValue.toDouble()).toFloat().coerceIn(0f, 1f)
    } else null
    val value = when {
        progress != null -> "${formatPercent(progress * 100.0)}${if (stale) " · stale" else ""}"
        unavailable -> "Unavailable"
        else -> "—"
    }
    val detail = if (usedValue != null && totalValue != null) {
        formatBytePair(usedValue, totalValue)
    } else null
    return ResourceMetric(label, value, detail, progress)
}

private fun formatPercent(value: Double): String {
    val tenths = (value.coerceIn(0.0, 100.0) * 10.0).roundToInt()
    return if (tenths % 10 == 0) {
        "${tenths / 10}%"
    } else {
        "${tenths / 10}.${tenths % 10}%"
    }
}

private fun formatTrafficRate(bytesPerSecond: Double): String {
    if (!bytesPerSecond.isFinite() || bytesPerSecond < 0.0) return "Unavailable"
    val (value, unit) = when {
        bytesPerSecond >= 1024.0 * 1024.0 -> bytesPerSecond / (1024.0 * 1024.0) to "MiB/s"
        bytesPerSecond >= 1024.0 -> bytesPerSecond / 1024.0 to "KiB/s"
        else -> bytesPerSecond to "B/s"
    }
    val rounded = (value * 10.0).roundToInt() / 10.0
    return "$rounded $unit"
}

@Composable
private fun ResourceMetricBar(metric: ResourceMetric, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(metric.label, color = Muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(metric.value, color = metric.progress?.let(::metricColor) ?: Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Raised)
                .semantics {
                    contentDescription = "${metric.label} ${metric.value}"
                    metric.progress?.let { progressBarRangeInfo = ProgressBarRangeInfo(it, 0f..1f) }
                },
        ) {
            metric.progress?.let { progress ->
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(metricColor(progress)),
                )
            }
        }
    }
}

private fun metricColor(progress: Float): Color = when {
    progress >= .8f -> Red
    progress >= .6f -> Amber
    else -> Mint
}

@Composable
private fun SummaryLine(snapshot: SummarySnapshot?, ageClock: Long, showFreshness: Boolean) {
    val summaryValue = snapshot?.value
    val snapshotError = snapshot?.error
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        when {
            snapshot == null || snapshot.health == ConnectionHealth.CHECKING -> {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                    color = Mint,
                    trackColor = Raised,
                )
                Text("Checking connection…", color = Muted, fontSize = 12.sp)
            }
            summaryValue is ProductSummary.Account -> {
                val account = summaryValue.summary
                Text("${dataText(account.zones)} zones  ·  ${dataText(account.accounts)} accounts", color = Paper, fontSize = 13.sp)
            }
            summaryValue is ProductSummary.Machine -> {
                val metrics = machineResourceMetrics(summaryValue.summary)
                if (metrics.isNotEmpty()) {
                    if (LocalDensity.current.fontScale > 1.2f) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            metrics.take(3).forEach { metric -> ResourceMetricBar(metric, Modifier.fillMaxWidth()) }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            metrics.take(3).forEach { metric -> ResourceMetricBar(metric, Modifier.weight(1f)) }
                        }
                    }
                } else {
                    val counts = summaryValue.summary.counts.joinToString("  ·  ") { "${it.label} ${dataText(it.value)}" }
                    Text(counts.ifBlank { snapshotError ?: "No usage metrics available" }, color = if (snapshotError != null) Red else Muted, fontSize = 12.sp, maxLines = 2)
                }
            }
            snapshotError != null -> Text(snapshotError, color = Red, fontSize = 12.sp, maxLines = 2)
            snapshot.health == ConnectionHealth.UNREACHABLE || snapshot.health == ConnectionHealth.AUTHENTICATION_REJECTED -> Text("Not responding", color = Red, fontSize = 12.sp)
            else -> Text("Status unavailable", color = Muted, fontSize = 12.sp)
        }
        if (snapshotError != null && summaryValue != null) {
            Text("Refresh failed · showing last successful data", color = Amber, fontSize = 11.sp, maxLines = 1)
        }
        if (showFreshness) {
            snapshot?.refreshedAtEpochMillis?.let { refreshedAt ->
                ageLabel(refreshedAt, ageClock).takeUnless { it == "just now" }?.let { age ->
                    Text("Updated $age", color = Muted, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun ProductPickerPage(onSelect: (ProductId) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Eyebrow("ADD CONNECTION")
        Text("Choose a product", fontSize = 28.sp, color = Paper, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text("Connect a service or try its demo.", color = Muted, fontSize = 14.sp)
        Spacer(Modifier.height(20.dp))
        ProductCategory.entries.forEach { category ->
            val products = ProductId.entries.filter { it.category == category }
            if (products.isNotEmpty()) {
                Text(categoryTitle(category), fontFamily = FontFamily.Monospace, color = Muted, fontSize = 11.sp, letterSpacing = 1.sp, modifier = Modifier.padding(top = 12.dp, bottom = 3.dp))
                products.forEach { product ->
                    ProductCard(product, onClick = { onSelect(product) })
                    Spacer(Modifier.height(9.dp))
                }
            }
        }
    }
}

@Composable
private fun ProductCard(product: ProductId, onClick: () -> Unit) {
    Card(onClick = onClick, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(product.label, color = Paper, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text("›", color = Mint, fontSize = 24.sp)
        }
    }
}

@Composable
private fun ConnectionFormPage(
    product: ProductId,
    existingProfile: ConnectionProfile?,
    existingProxmoxAuthType: String,
    existingProxmoxAuthRealm: String,
    existingAccessHeaders: Boolean,
    readOnly: Boolean,
    busy: Boolean,
    error: String?,
    onRevoke: (ConnectionProfile) -> Unit,
    onDemo: () -> Unit,
    onConnect: (String, String, String, String, String, String, String, String, String, Boolean, Boolean) -> Unit,
) {
    var name by remember(product, existingProfile) { mutableStateOf(existingProfile?.displayName.orEmpty()) }
    var endpoint by remember(product, existingProfile) { mutableStateOf(existingProfile?.endpoint.orEmpty()) }
    var token by remember(product, existingProfile) { mutableStateOf("") }
    var username by remember(product, existingProfile) { mutableStateOf("") }
    var password by remember(product, existingProfile) { mutableStateOf("") }
    var proxmoxAuthType by remember(product, existingProfile, existingProxmoxAuthType) {
        mutableStateOf(existingProxmoxAuthType)
    }
    val knownProxmoxRealms = setOf("pam", "pve")
    var proxmoxRealmChoice by remember(product, existingProfile, existingProxmoxAuthRealm) {
        mutableStateOf(existingProxmoxAuthRealm.takeIf { it in knownProxmoxRealms } ?: "custom")
    }
    var customProxmoxRealm by remember(product, existingProfile, existingProxmoxAuthRealm) {
        mutableStateOf(existingProxmoxAuthRealm.takeUnless { it in knownProxmoxRealms }.orEmpty())
    }
    var proxmoxAuthMenuExpanded by remember(product, existingProfile) { mutableStateOf(false) }
    var proxmoxRealmMenuExpanded by remember(product, existingProfile) { mutableStateOf(false) }
    var accessId by remember(product) { mutableStateOf("") }
    var accessSecret by remember(product) { mutableStateOf("") }
    var accessHeadersExpanded by remember(product, existingProfile, existingAccessHeaders) {
        mutableStateOf(existingProfile != null && existingAccessHeaders)
    }
    var clearAccessHeaders by remember(product, existingProfile) { mutableStateOf(false) }
    var allowSelfSigned by remember(product, existingProfile) { mutableStateOf(existingProfile?.allowSelfSignedCertificate ?: false) }
    val tokenFirst = product in setOf(ProductId.PROXMOX, ProductId.KUBERNETES, ProductId.CLOUDFLARE)
    val accountProduct = product == ProductId.CLOUDFLARE
    val endpointRequired = !accountProduct

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Eyebrow(if (existingProfile == null) "CONNECT · ${product.label.uppercase()}" else "EDIT CONNECTION · ${product.label.uppercase()}")
        Text(if (existingProfile == null) "Add ${product.label}" else "Edit ${existingProfile.displayName}", fontSize = 28.sp, color = Paper, fontWeight = FontWeight.SemiBold)
        Text(
            if (existingProfile == null) connectionHelp(product) else "Verified before saving. Leave credentials blank to keep saved values.",
            color = Muted,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            modifier = Modifier.padding(top = 6.dp, bottom = 18.dp),
        )
        if (existingProfile == null) {
            Card(
                onClick = onDemo,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(13.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Try the demo", color = Paper, fontWeight = FontWeight.Medium, maxLines = 1)
                        Text("Sample data · no server needed", color = Muted, fontSize = 12.sp, maxLines = 1)
                    }
                    Text("Open", color = Mint, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        ConnectionInputField("Display name (optional)", name, { name = it }, connectionNamePlaceholder(product))
        if (endpointRequired) {
            Spacer(Modifier.height(10.dp))
            ConnectionInputField(connectionEndpointLabel(product), endpoint, { endpoint = it }, connectionEndpointPlaceholder(product))
        }
        if (product == ProductId.PROXMOX) {
            Spacer(Modifier.height(10.dp))
            ConnectionFieldTitle("Authentication method")
            Box(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = if (proxmoxAuthType == CredentialPayload.PROXMOX_AUTH_API_TOKEN) "API token" else "Username and password",
                    onValueChange = {},
                    readOnly = true,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Box(
                    Modifier.matchParentSize().clickable(role = Role.Button) { proxmoxAuthMenuExpanded = true },
                )
                DropdownMenu(expanded = proxmoxAuthMenuExpanded, onDismissRequest = { proxmoxAuthMenuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("API token") },
                        onClick = {
                            proxmoxAuthType = CredentialPayload.PROXMOX_AUTH_API_TOKEN
                            proxmoxAuthMenuExpanded = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Username and password") },
                        onClick = {
                            proxmoxAuthType = CredentialPayload.PROXMOX_AUTH_PASSWORD
                            proxmoxAuthMenuExpanded = false
                        },
                    )
                }
            }
            if (proxmoxAuthType == CredentialPayload.PROXMOX_AUTH_API_TOKEN) {
                Spacer(Modifier.height(10.dp))
                ConnectionInputField(
                    title = tokenLabel(product),
                    value = token,
                    onValueChange = { token = it },
                    placeholder = connectionTokenPlaceholder(product),
                    secret = true,
                    visibilityKey = product to existingProfile,
                )
            } else {
                Spacer(Modifier.height(10.dp))
                ConnectionInputField("Proxmox username", username, { username = it }, "root")
                Spacer(Modifier.height(10.dp))
                ConnectionFieldTitle("Authentication realm")
                Box(Modifier.fillMaxWidth()) {
                    val realmLabel = when (proxmoxRealmChoice) {
                        "pam" -> "PAM (pam)"
                        "pve" -> "Proxmox VE (pve)"
                        else -> "Custom realm"
                    }
                    OutlinedTextField(
                        value = realmLabel,
                        onValueChange = {},
                        readOnly = true,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Box(
                        Modifier.matchParentSize().clickable(role = Role.Button) { proxmoxRealmMenuExpanded = true },
                    )
                    DropdownMenu(expanded = proxmoxRealmMenuExpanded, onDismissRequest = { proxmoxRealmMenuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("PAM (pam)") },
                            onClick = { proxmoxRealmChoice = "pam"; proxmoxRealmMenuExpanded = false },
                        )
                        DropdownMenuItem(
                            text = { Text("Proxmox VE (pve)") },
                            onClick = { proxmoxRealmChoice = "pve"; proxmoxRealmMenuExpanded = false },
                        )
                        DropdownMenuItem(
                            text = { Text("Custom realm…") },
                            onClick = { proxmoxRealmChoice = "custom"; proxmoxRealmMenuExpanded = false },
                        )
                    }
                }
                if (proxmoxRealmChoice == "custom") {
                    Spacer(Modifier.height(10.dp))
                    ConnectionInputField("Custom realm ID", customProxmoxRealm, { customProxmoxRealm = it }, "ldap-company")
                }
                Spacer(Modifier.height(10.dp))
                ConnectionInputField(
                    title = "Proxmox password",
                    value = password,
                    onValueChange = { password = it },
                    placeholder = "Enter password",
                    secret = true,
                    visibilityKey = product to existingProfile,
                )
                Text(
                    "Username and realm are sent to Proxmox.",
                    color = Muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
        } else if (tokenFirst || product == ProductId.PANELICA) {
            Spacer(Modifier.height(10.dp))
            ConnectionInputField(
                title = tokenLabel(product),
                value = token,
                onValueChange = { token = it },
                placeholder = connectionTokenPlaceholder(product),
                secret = true,
                visibilityKey = product to existingProfile,
            )
        }
        if (product in setOf(ProductId.PLESK, ProductId.CPANEL)) {
            Spacer(Modifier.height(10.dp))
            ConnectionInputField(
                title = if (product == ProductId.PLESK) "Plesk administrator username" else "WHM administrator username",
                value = username,
                onValueChange = { username = it },
                placeholder = if (product == ProductId.PLESK) "admin" else "root",
            )
            Spacer(Modifier.height(10.dp))
            ConnectionInputField(
                title = if (product == ProductId.PLESK) "Plesk administrator password" else "WHM administrator password",
                value = password,
                onValueChange = { password = it },
                placeholder = "Enter password",
                secret = true,
                visibilityKey = product to existingProfile,
            )
        }
        if (product != ProductId.CLOUDFLARE) {
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 48.dp).toggleable(
                    value = allowSelfSigned,
                    role = Role.Switch,
                    onValueChange = { allowSelfSigned = it },
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Allow self-signed certificate", color = Paper, fontSize = 14.sp)
                    Text("Only for this connection · reduces certificate verification", color = Muted, fontSize = 12.sp)
                }
                Switch(checked = allowSelfSigned, onCheckedChange = null)
            }
        }
        if (product == ProductId.PROXMOX) {
            Spacer(Modifier.height(16.dp))
            InfraOpsExpandableSection(
                title = "Cloudflare Access",
                detail = if (existingAccessHeaders) "Configured" else "Optional",
                expanded = accessHeadersExpanded,
                onClick = { accessHeadersExpanded = !accessHeadersExpanded },
            )
            if (accessHeadersExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConnectionInputField(
                        title = "CF-Access-Client-Id",
                        value = accessId,
                        onValueChange = { value ->
                            accessId = value
                            if (value.isNotBlank()) clearAccessHeaders = false
                        },
                        placeholder = "service-token-id.access",
                        enabled = !clearAccessHeaders,
                    )
                    ConnectionInputField(
                        title = "CF-Access-Client-Secret",
                        value = accessSecret,
                        onValueChange = { value ->
                            accessSecret = value
                            if (value.isNotBlank()) clearAccessHeaders = false
                        },
                        placeholder = "Enter access secret",
                        enabled = !clearAccessHeaders,
                        secret = true,
                        visibilityKey = product to existingProfile,
                    )
                    if (existingProfile != null && existingAccessHeaders) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                                value = clearAccessHeaders,
                                role = Role.Switch,
                                onValueChange = { clearAccessHeaders = it },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Remove saved Access headers", color = Paper, fontSize = 13.sp)
                                Text("Save without these credentials.", color = Muted, fontSize = 11.sp)
                            }
                            Switch(checked = clearAccessHeaders, onCheckedChange = null)
                        }
                    }
                    Text(
                        "Enter both values. The secret stays secure and is sent only to this Proxmox server.",
                        color = Muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            ErrorBanner(error)
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                onConnect(
                    name,
                    endpoint,
                    token,
                    username,
                    password,
                    proxmoxAuthType,
                    if (proxmoxRealmChoice == "custom") customProxmoxRealm else proxmoxRealmChoice,
                    accessId,
                    accessSecret,
                    allowSelfSigned,
                    clearAccessHeaders,
                )
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(13.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Ink, strokeWidth = 2.dp)
            else Text(if (existingProfile == null) "Verify and connect" else "Verify and save", fontWeight = FontWeight.SemiBold)
        }
        if (existingProfile != null && (
                product == ProductId.CLOUDFLARE ||
                    (product == ProductId.PROXMOX && existingProxmoxAuthType == CredentialPayload.PROXMOX_AUTH_API_TOKEN)
                )
        ) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { onRevoke(existingProfile) }, enabled = !busy && !readOnly) {
                Text("Revoke saved API token and remove connection", color = if (busy || readOnly) Muted else Red)
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun ConnectionFieldTitle(title: String) {
    Text(title, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 5.dp))
}

@Composable
private fun ConnectionInputField(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean = true,
    secret: Boolean = false,
    visibilityKey: Any? = null,
) {
    var secretVisible by remember(visibilityKey, title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        ConnectionFieldTitle(title)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            enabled = enabled,
            visualTransformation = if (secret && !secretVisible) PasswordVisualTransformation() else VisualTransformation.None,
            trailingIcon = if (secret) ({
                SecretVisibilityToggle(title, secretVisible) { secretVisible = !secretVisible }
            }) else null,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = if (value.isBlank()) "$title. $placeholder" else title
            },
        )
    }
}

@Composable
private fun SecretVisibilityToggle(
    label: String,
    visible: Boolean,
    onToggle: () -> Unit,
) {
    TextButton(
        onClick = onToggle,
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = if (visible) "Hide $label" else "Show $label"
        },
    ) {
        Text(if (visible) "Hide" else "Show", color = Mint, fontSize = 12.sp)
    }
}

@Composable
private fun ProductHomePage(
    profile: ConnectionProfile,
    snapshot: SummarySnapshot?,
    operationNotice: String?,
    actionResult: String?,
    operationRoute: String?,
    onFeature: (String) -> Unit,
    onOpenOperation: (String) -> Unit,
    onSwitch: () -> Unit,
    onDismissNotice: () -> Unit,
    onDismissActionResult: () -> Unit,
) {
    val refreshScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val features = dev.infraops.shared.integration.featuresFor(profile.product).filterNot {
        profile.product == ProductId.PROXMOX && it.id == "overview"
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = if (maxWidth >= 310.dp && LocalDensity.current.fontScale <= 1.2f) 2 else 1
        val featureRows = remember(features, columns) { features.chunked(columns) }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp),
        ) {
            item(key = "connection-identity") { ConnectionIdentityCard(profile, snapshot, onSwitch) }
            operationNotice?.let { notice -> item(key = "operation-notice") { NoticeBanner(notice, onDismissNotice) } }
            actionResult?.let { result -> item(key = "action-result") { ActionResultBanner(result, onDismissActionResult) } }
            if (operationRoute != null) {
                item(key = "operation-route") {
                    TextButton(onClick = { onOpenOperation(operationRoute) }) { Text("View operation details", color = Mint) }
                }
            }
            item(key = "summary") {
                SummaryHero(
                    profile = profile,
                    snapshot = snapshot,
                    onFeature = onFeature,
                    onCollapseNotices = { refreshScope.launch { listState.animateScrollToItem(0) } },
                )
            }
            item(key = "manage-title") {
                Text("Explore", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
            items(featureRows, key = { row -> "feature-row:${row.first().id}" }) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { feature ->
                        Card(
                            onClick = { onFeature(feature.id) },
                            modifier = Modifier.weight(if (row.size == 1) 2f else 1f),
                            colors = CardDefaults.cardColors(containerColor = Panel),
                            shape = RoundedCornerShape(13.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 70.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    productHomeFeatureTitle(profile.product, feature.id, feature.title),
                                    color = Paper,
                                    fontSize = 14.sp,
                                    lineHeight = 18.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("›", color = Mint, fontSize = 20.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun productHomeFeatureTitle(product: ProductId, featureId: String, title: String): String = when (featureId) {
    "overview" -> "Overview"
    "guests" -> "VMs & containers"
    "resources" -> "Resources"
    "accounts" -> "Accounts"
    "security" -> "Security"
    "domains" -> if (product == ProductId.PANELICA) "Domains & SSL" else "Domains"
    "terminal" -> "Terminal"
    "helm" -> "Helm"
    else -> title
}

@Composable
private fun ConnectionIdentityCard(
    profile: ConnectionProfile,
    snapshot: SummarySnapshot?,
    onSwitch: () -> Unit,
) {
    val status = if (profile.isDemo) "DEMO" else when (snapshot?.health) {
        ConnectionHealth.HEALTHY -> "Connected"
        ConnectionHealth.DEGRADED -> "Connected · needs attention"
        ConnectionHealth.CHECKING, null -> "Checking connection"
        ConnectionHealth.UNREACHABLE -> "Not responding"
        ConnectionHealth.AUTHENTICATION_REJECTED -> "Authentication rejected"
        ConnectionHealth.UNKNOWN -> "Status unknown"
    }
    val statusColor = if (profile.isDemo) Mint else healthColor(snapshot?.health)
    Card(
        onClick = onSwitch,
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = buildString {
                append("Switch connection. ")
                if (profile.isDemo) append("Demo. ") else append("$status. ")
                append(profile.product.label)
                if (!profile.isDemo) {
                    append(". ${profile.displayName}")
                    append(". ${profile.endpoint.substringAfter("://").trimEnd('/')}")
                }
            }
        },
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
                    Text(status, color = statusColor, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!profile.isDemo) Text(profile.product.label.uppercase(), color = Muted, fontFamily = FontFamily.Monospace, fontSize = 9.sp, letterSpacing = .7.sp, maxLines = 1)
                }
                Text(
                    if (profile.isDemo) profile.product.label else profile.displayName,
                    color = Paper,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!profile.isDemo) {
                    Text(
                        profile.endpoint.substringAfter("://").trimEnd('/'),
                        color = Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text("›", color = Mint, fontSize = 26.sp, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun SummaryMetricTile(metric: ResourceMetric, modifier: Modifier = Modifier, compact: Boolean = false) {
    Column(
        modifier = modifier.background(Panel, RoundedCornerShape(12.dp)).padding(if (compact) 8.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
    ) {
        Text(metric.label, color = Muted, fontFamily = FontFamily.Monospace, fontSize = if (compact) 10.sp else 11.sp, letterSpacing = .5.sp, maxLines = 1)
        Text(
            metric.value,
            color = metric.progress?.let(::metricColor) ?: Paper,
            fontSize = if (compact) 16.sp else 19.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        metric.progress?.let { progress ->
            Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)).background(Raised)) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(metricColor(progress)),
                )
            }
        }
        metric.detail?.let {
            Text(it, color = Muted, fontSize = if (compact) 9.sp else 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } ?: if (compact) Spacer(Modifier.height(13.dp)) else Unit
    }
}

@Composable
private fun SummaryMetricRow(metric: ResourceMetric) {
    val progress = metric.progress
    val enlargedText = LocalDensity.current.fontScale > 1.2f
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .then(
                if (progress != null) {
                    Modifier.clearAndSetSemantics {
                        contentDescription = listOfNotNull(metric.label, metric.detail, metric.value).joinToString(", ")
                        progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f)
                    }
                } else Modifier,
            ),
        verticalArrangement = Arrangement.spacedBy(if (enlargedText) 6.dp else 4.dp),
    ) {
        if (enlargedText) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    metric.label,
                    color = Muted,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    metric.value,
                    color = metric.progress?.let(::metricColor) ?: Paper,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            metric.detail?.let {
                Text(it, color = Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(metric.label, color = Muted, fontSize = 12.sp, modifier = Modifier.widthIn(min = 52.dp))
                metric.detail?.let {
                    Text(
                        it,
                        color = Muted,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } ?: Spacer(Modifier.weight(1f))
                Text(
                    metric.value,
                    color = metric.progress?.let(::metricColor) ?: Paper,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        metric.progress?.let { progress ->
            Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)).background(Panel)) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(metricColor(progress)),
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SummaryHero(
    profile: ConnectionProfile,
    snapshot: SummarySnapshot?,
    onFeature: (String) -> Unit,
    onCollapseNotices: () -> Unit,
) {
    val snapshotError = snapshot?.error
    var showAllNotices by remember(profile.id) { mutableStateOf(false) }
    var showMoreDetails by remember(profile.id) { mutableStateOf(false) }
    var ageClock by remember(profile.id, snapshot?.refreshedAtEpochMillis) { mutableStateOf(currentEpochMillis()) }
    LaunchedEffect(profile.id, snapshot?.refreshedAtEpochMillis) {
        if (snapshot?.refreshedAtEpochMillis != null) {
            while (true) {
                delay(60_000)
                ageClock = currentEpochMillis()
            }
        }
    }
    val summaryAge = snapshot?.refreshedAtEpochMillis?.let { ageLabel(it, ageClock) }
    val summaryHeading = when (val value = snapshot?.value) {
        is ProductSummary.Account -> "Account"
        is ProductSummary.Machine -> when (profile.product) {
            ProductId.PROXMOX -> when (val label = value.summary.cpuLabel) {
                is DataValue.Available -> label.value
                is DataValue.Stale -> label.value
                is DataValue.Unavailable, DataValue.Missing -> "Cluster"
            }
            ProductId.KUBERNETES -> "Cluster"
            else -> "Resources"
        }
        null -> "Resources"
    }
    Card(colors = CardDefaults.cardColors(containerColor = Raised), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(summaryHeading, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!profile.isDemo && snapshotError == null && summaryAge != null && summaryAge != "just now") {
                    Text(summaryAge, color = Muted, fontSize = 10.sp, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                }
            }
            when (val value = snapshot?.value) {
                is ProductSummary.Account -> {
                    val zones = dataText(value.summary.zones).let { if (snapshotError != null) it.removeSuffix(" · stale") else it }
                    val accounts = dataText(value.summary.accounts).let { if (snapshotError != null) it.removeSuffix(" · stale") else it }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SummaryMetricTile(ResourceMetric("ZONES", zones), Modifier.weight(1f))
                        SummaryMetricTile(ResourceMetric("ACCOUNTS", accounts), Modifier.weight(1f))
                    }
                }
                is ProductSummary.Machine -> {
                    val summary = value.summary
                    val metrics = machineResourceMetrics(summary)
                    if (metrics.isEmpty()) {
                        Text("No resource data", color = Muted, fontSize = 12.sp)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            metrics.take(3).forEach { metric ->
                                val displayMetric = if (snapshotError != null) {
                                    metric.copy(
                                        value = metric.value.removeSuffix(" · stale"),
                                        detail = when {
                                            metric.label == "CPU" && profile.product == ProductId.PROXMOX -> null
                                            metric.label == "CPU" -> metric.detail?.removeSuffix(" · stale")
                                            else -> metric.detail
                                        },
                                    )
                                } else if (metric.label == "CPU" && profile.product == ProductId.PROXMOX) {
                                    metric.copy(detail = null)
                                } else if (metric.label == "CPU") {
                                    metric.copy(detail = metric.detail?.removeSuffix(" · stale"))
                                } else metric
                                SummaryMetricRow(displayMetric)
                            }
                        }
                    }
                    if (profile.product == ProductId.KUBERNETES) {
                        val nodeCountValue = summary.counts.firstOrNull { it.label == "Nodes" }?.value
                        val readyNodeCountValue = summary.counts.firstOrNull { it.label == "Ready nodes" }?.value
                        val nodeCount = nodeCountValue.knownCount()
                        val readyNodeCount = readyNodeCountValue.knownCount()
                        val nodeReadiness = if (
                            nodeCount != null && readyNodeCount != null &&
                            nodeCount > 0 && readyNodeCount in 0..nodeCount
                        ) readyNodeCount.toFloat() / nodeCount.toFloat() else null
                        val hasReadinessData = nodeCount != null || readyNodeCount != null ||
                            nodeCountValue is DataValue.Unavailable || readyNodeCountValue is DataValue.Unavailable
                        if (hasReadinessData) {
                            val readinessValue = when {
                                nodeReadiness != null -> "$readyNodeCount / $nodeCount ready" +
                                    if (nodeCountValue is DataValue.Stale || readyNodeCountValue is DataValue.Stale) " · stale" else ""
                                nodeCount == 0 && (readyNodeCount == null || readyNodeCount == 0) -> "No nodes"
                                else -> "Unavailable"
                            }
                            val readinessTint = when {
                                nodeReadiness == null -> Muted
                                nodeReadiness >= 1f -> Mint
                                nodeReadiness <= 0f -> Red
                                else -> Amber
                            }
                            val readinessDescription = when {
                                nodeReadiness != null -> "Node readiness: $readyNodeCount of $nodeCount nodes ready" +
                                    if (nodeCountValue is DataValue.Stale || readyNodeCountValue is DataValue.Stale) ", stale data" else ""
                                readinessValue == "No nodes" -> "Node readiness: no nodes"
                                else -> "Node readiness: unavailable"
                            }
                            Column(
                                Modifier.fillMaxWidth().clearAndSetSemantics {
                                    contentDescription = readinessDescription
                                    nodeReadiness?.let { progressBarRangeInfo = ProgressBarRangeInfo(it, 0f..1f) }
                                },
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Node readiness", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                    Text(readinessValue, color = readinessTint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                }
                                nodeReadiness?.let {
                                    CompactResourceMeter(fraction = it, color = readinessTint, trackColor = Panel)
                                }
                            }
                        }
                    }
                    val counts = summary.counts.filterNot {
                        it.value is DataValue.Missing ||
                            (profile.product == ProductId.KUBERNETES && it.label in setOf("Nodes", "Ready nodes"))
                    }
                    val primaryCounts = counts.take(3)
                    val secondaryCounts = counts.drop(3)
                    if (primaryCounts.isNotEmpty()) {
                        if (profile.product == ProductId.PROXMOX && summaryHeading != "Cluster") {
                            Text("Cluster", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            primaryCounts.forEach { count ->
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    val countValue = dataText(count.value).let { if (snapshotError != null) it.removeSuffix(" · stale") else it }
                                    Text(countValue, color = Paper, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    Text(summaryCountLabel(count.label, count.value), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    val extraMetrics = buildList {
                        if (summary.loadAverage !is DataValue.Missing) add("Load" to formatData(summary.loadAverage) { it })
                        if (summary.networkReceivedBytes !is DataValue.Missing) add("Network in" to formatData(summary.networkReceivedBytes, ::formatBytes))
                        if (summary.networkSentBytes !is DataValue.Missing) add("Network out" to formatData(summary.networkSentBytes, ::formatBytes))
                    }
                    if (extraMetrics.isNotEmpty() || secondaryCounts.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .semantics {
                                    contentDescription = if (showMoreDetails) "Hide stats" else "Show more stats"
                                }
                                .toggleable(value = showMoreDetails, role = Role.Button, onValueChange = { showMoreDetails = it }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (showMoreDetails) "Hide stats" else "More stats", color = Muted, fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            Text(if (showMoreDetails) "⌃" else "⌄", color = Muted, fontSize = 18.sp)
                        }
                        if (showMoreDetails) {
                            if (secondaryCounts.isNotEmpty()) {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    secondaryCounts.forEach { count ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            val countValue = dataText(count.value).let { if (snapshotError != null) it.removeSuffix(" · stale") else it }
                                            Text(countValue, color = Paper, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                            Text(summaryCountLabel(count.label, count.value), color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                            if (extraMetrics.isNotEmpty()) {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    extraMetrics.forEach { (label, metricValue) ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(label, color = Muted, fontSize = 10.sp, maxLines = 1)
                                            val valueText = if (snapshotError != null) metricValue.removeSuffix(" · stale") else metricValue
                                            Text(valueText, color = Paper, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                null -> {
                    if (snapshotError != null) Text("Couldn’t load summary · tap refresh to retry", color = Red, fontSize = 12.sp)
                    else {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp), color = Mint, trackColor = Panel)
                        Text("Loading…", color = Muted, fontSize = 12.sp)
                    }
                }
            }
            if (snapshotError != null && snapshot?.value != null) {
                val message = when (summaryAge) {
                    null -> "Refresh failed · showing saved data"
                    "just now" -> "Refresh failed · showing recent data"
                    else -> "Refresh failed · showing data from $summaryAge"
                }
                Text(message, color = Amber, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val notices = when (val value = snapshot?.value) {
                is ProductSummary.Account -> value.summary.attentionLinks.ifEmpty { value.summary.attention.map { dev.infraops.shared.model.SummaryNotice(it) } }
                is ProductSummary.Machine -> value.summary.attentionLinks.ifEmpty { value.summary.attention.map { dev.infraops.shared.model.SummaryNotice(it) } }
                null -> emptyList()
            }
            val visibleNotices = if (showAllNotices) notices else notices.take(1)
            visibleNotices.forEach { notice ->
                val featureId = notice.featureId
                if (featureId != null) {
                    val destination = dev.infraops.shared.integration.featuresFor(profile.product).firstOrNull { it.id == featureId }?.title
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(
                                role = Role.Button,
                                onClick = { onFeature(featureId) },
                            )
                            .clearAndSetSemantics {
                                contentDescription = "${notice.message}. Open ${destination ?: "destination"}"
                                onClick(label = "Open ${destination ?: "destination"}") {
                                    onFeature(featureId)
                                    true
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "!  ${notice.message}",
                            color = Amber,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("›", color = Mint, fontSize = 22.sp, modifier = Modifier.clearAndSetSemantics { })
                    }
                } else Text("!  ${notice.message}", color = Amber, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (notices.size > 1) {
                val hiddenCount = notices.size - 1
                val toggleLabel = if (showAllNotices) "Hide alerts" else "$hiddenCount more alert${if (hiddenCount == 1) "" else "s"}"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .semantics {
                            contentDescription = if (showAllNotices) {
                                "Show fewer alerts"
                            } else {
                                "Show $hiddenCount more ${if (hiddenCount == 1) "alert" else "alerts"}"
                            }
                        }
                        .toggleable(value = showAllNotices, role = Role.Button, onValueChange = {
                            showAllNotices = it
                            if (!it) onCollapseNotices()
                        }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(toggleLabel, color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text(if (showAllNotices) "⌃" else "⌄", color = Muted, fontSize = 18.sp)
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(
    readOnly: Boolean,
    notifications: Boolean,
    notifySuccess: Boolean,
    notifyFailure: Boolean,
    onReadOnly: (Boolean) -> Unit,
    onNotifications: (Boolean) -> Unit,
    onNotifySuccess: (Boolean) -> Unit,
    onNotifyFailure: (Boolean) -> Unit,
) {
    var coverageExpanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("Settings", color = Paper, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        PreferenceSwitch(
            title = "Read-only lock",
            description = "Blocks changes and consoles on live connections.",
            checked = readOnly,
            onCheckedChange = onReadOnly,
        )
        Spacer(Modifier.height(10.dp))
        PreferenceSwitch(
            title = "Operation notifications",
            description = "Show success and failure notices while the app is open.",
            checked = notifications,
            onCheckedChange = onNotifications,
        )
        if (notifications) {
            Spacer(Modifier.height(8.dp))
            PreferenceSwitch("Completed operations", "Show success notices.", notifySuccess, onNotifySuccess)
            Spacer(Modifier.height(8.dp))
            PreferenceSwitch("Failed operations", "Show failure notices.", notifyFailure, onNotifyFailure)
        }
        Spacer(Modifier.height(14.dp))
        Text("TLS and credentials are managed per connection. Edit a connection to change them.", color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics {
                    contentDescription = if (coverageExpanded) "Hide notification coverage" else "Show notification coverage"
                }
                .toggleable(value = coverageExpanded, role = Role.Button, onValueChange = { coverageExpanded = it }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Notification coverage", color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(if (coverageExpanded) "Hide  ⌃" else "Details  ⌄", color = Mint, fontSize = 12.sp)
        }
        if (coverageExpanded) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("Action success and failure: Panelica, cPanel, Plesk, Proxmox, Kubernetes, and Cloudflare.", color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
                Text("Proxmox task updates, including backups, refresh on the overview and task screens.", color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
                Text("Scheduled hosting backup jobs are not monitored.", color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("In-app only: keep InfraOps open. No background push.", color = Amber, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun PreferenceSwitch(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().toggleable(
            value = checked,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Paper, fontWeight = FontWeight.Medium)
                Text(description, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
            }
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeaturePage(
    profile: ConnectionProfile,
    featureId: String,
    fullscreenTerminal: Boolean,
    onBack: () -> Unit,
    onReconnectTerminal: () -> Unit,
    content: FeatureContent?,
    loading: Boolean,
    readOnly: Boolean,
    error: String?,
    operationNotice: String?,
    actionResult: String?,
    onDismissActionResult: () -> Unit,
    operationRoute: String?,
    terminalOutput: String,
    terminalPhase: String,
    proxmoxVncFramebuffer: ProxmoxVncFramebuffer?,
    proxmoxVncPhase: String,
    proxmoxVncError: String?,
    kubernetesLogOutput: String,
    kubernetesLogPhase: String,
    kubernetesLogError: String?,
    kubernetesSelectedContainer: String?,
    kubernetesTerminalOutput: String,
    kubernetesTerminalPhase: String,
    kubernetesTerminalError: String?,
    kubernetesPortForward: KubernetesPortForwardSession?,
    kubernetesPortForwardStatus: KubernetesPortForwardStatus?,
    kubernetesPortForwardRemotePort: Int?,
    kubernetesPortForwardError: String?,
    onOpenOperation: (String) -> Unit,
    onOpenFeature: (String) -> Unit,
    onTerminalWrite: (String) -> Unit,
    onTerminalResize: (columns: Int, rows: Int) -> Unit,
    onSelectKubernetesContainer: (String) -> Unit,
    onOpenKubernetesTerminal: (String) -> Unit,
    onOpenKubernetesPortForward: (remotePort: Int) -> Unit,
    onCloseKubernetesPortForward: () -> Unit,
    onKubernetesTerminalWrite: (String) -> Unit,
    onKubernetesTerminalResize: (columns: Int, rows: Int) -> Unit,
    onVncPressKey: (keySym: Int) -> Unit,
    onVncText: (String) -> Unit,
    onVncCtrlC: () -> Unit,
    onVncCtrlAltDelete: () -> Unit,
    onVncPointer: (buttons: Int, x: Int, y: Int) -> Unit,
    onVncResize: (width: Int, height: Int) -> Unit,
    onAction: (FeatureItem?, ActionSpec) -> Unit,
    onGlobalAction: (ActionSpec) -> Unit,
) {
    var itemQuery by remember(profile.id, featureId) { mutableStateOf("") }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var proxmoxStatusFilter by remember(profile.id, featureId) { mutableStateOf("all") }
    var proxmoxGuestNodeFilter by remember(profile.id, featureId) { mutableStateOf("all") }
    var proxmoxCreateMenuExpanded by remember(profile.id, featureId) { mutableStateOf(false) }
    var proxmoxGuestHistoryRange by remember(profile.id, featureId) { mutableStateOf("day") }
    var proxmoxNodeHistoryRange by remember(profile.id, featureId) { mutableStateOf("hour") }
    var proxmoxGuestHardwareExpanded by remember(profile.id, featureId) { mutableStateOf(false) }
    var kubernetesResourceDetailsExpanded by remember(profile.id, featureId) { mutableStateOf(false) }
    var cloudflareAnalyticsMetric by remember(profile.id, featureId) { mutableStateOf("Requests") }
    var cloudflareAnalyticsDetailsExpanded by remember(profile.id, featureId) { mutableStateOf(false) }
    var cloudflareAccessDecisionFilter by remember(profile.id, featureId) { mutableStateOf("all") }
    var cloudflareApplicationSettingsExpanded by remember(profile.id, featureId) { mutableStateOf(false) }
    var cloudflareApplicationTechnicalExpanded by remember(profile.id, featureId) { mutableStateOf(false) }
    var compactConsoleControlsRequest by remember(profile.id, featureId) { mutableStateOf(0) }
    val featureListState = remember(profile.id, featureId) { LazyListState() }
    val proxmoxGuestDetailScrollOffsets = remember(profile.id) { mutableStateMapOf<String, Pair<Int, Int>>() }
    val compactConsoleRoute =
        (profile.product == ProductId.PROXMOX && (featureId.startsWith("terminal:") || featureId.startsWith("console:"))) ||
            (profile.product == ProductId.KUBERNETES && featureId.startsWith("pod-terminal:"))
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactConsole = compactConsoleRoute && (maxHeight < 560.dp || maxWidth < 360.dp)
        val compactFeatureLayout = maxHeight < 560.dp
        val immersiveTerminalRoute = fullscreenTerminal && (
            (profile.product == ProductId.PROXMOX && featureId.startsWith("terminal:")) ||
                (profile.product == ProductId.KUBERNETES && featureId.startsWith("pod-terminal:"))
            )
        val compactPodLog = profile.product == ProductId.KUBERNETES && featureId.startsWith("pod:") &&
            (maxHeight < 560.dp || maxWidth < 400.dp)
        val proxmoxNodeDashboardRoute = profile.product == ProductId.PROXMOX && featureId.startsWith("node:")
        val proxmoxGuestDetailRoute = profile.product == ProductId.PROXMOX && featureId.startsWith("guest:")
        val proxmoxGuestListRoute = profile.product == ProductId.PROXMOX && featureId.substringBefore(':').substringBefore('?') == "guests"
        val cloudflareAnalyticsRoute = profile.product == ProductId.CLOUDFLARE &&
            featureId.substringBefore(':').substringBefore('?') == "analytics"
        val cloudflareZeroTrustDashboardRoute = profile.product == ProductId.CLOUDFLARE && featureId.startsWith("zero-trust:")
        val cloudflareAccessLogsRoute = profile.product == ProductId.CLOUDFLARE &&
            featureId.substringBefore(':').substringBefore('?') == "access-logs"
        val cloudflareJitRequestsRoute = profile.product == ProductId.CLOUDFLARE &&
            featureId.substringBefore(':').substringBefore('?') == "access-jit-requests"
        val cloudflareServiceTokensRoute = profile.product == ProductId.CLOUDFLARE &&
            featureId.substringBefore(':').substringBefore('?') == "service-tokens"
        val cloudflareDlpLimitsRoute = profile.product == ProductId.CLOUDFLARE &&
            featureId.substringBefore(':').substringBefore('?') == "dlp-limits"
        val cloudflarePolicyTestUsersRoute = profile.product == ProductId.CLOUDFLARE &&
            featureId.substringBefore(':').substringBefore('?') == "access-policy-test-users"
        val proxmoxOverviewInventoryRoute = profile.product == ProductId.PROXMOX && featureId == "overview" &&
            content?.items?.any { it.fields["Inventory section"] != null } == true
        val proxmoxNodeName = if (proxmoxNodeDashboardRoute) featureId.removePrefix("node:").substringBefore(':') else ""
        val proxmoxDemoTerminalPreview = profile.isDemo &&
            profile.product == ProductId.PROXMOX && featureId.startsWith("terminal:")
        LaunchedEffect(featureId, proxmoxGuestDetailRoute) {
            if (proxmoxGuestDetailRoute) {
                proxmoxGuestDetailScrollOffsets[featureId]?.let { (index, offset) ->
                    featureListState.scrollToItem(index, offset)
                }
            }
        }
        val openGuestDetailSection: (String) -> Unit = { route ->
            if (proxmoxGuestDetailRoute) {
                proxmoxGuestDetailScrollOffsets[featureId] =
                    featureListState.firstVisibleItemIndex to featureListState.firstVisibleItemScrollOffset
            }
            onOpenFeature(route)
        }
        val featureTitle = when {
            proxmoxGuestListRoute -> "VMs and containers"
            profile.product == ProductId.PROXMOX && featureId.startsWith("console:") -> if (profile.isDemo) {
                "VM console"
            } else "VM console · ${featureId.substringAfterLast(':')}"
            profile.product == ProductId.PROXMOX && featureId.startsWith("terminal:") -> {
                val target = featureId.removePrefix("terminal:")
                if (target.startsWith("node:")) {
                    if (proxmoxDemoTerminalPreview) "Host terminal" else "Host terminal · ${target.removePrefix("node:")}"
                } else {
                    if (proxmoxDemoTerminalPreview) "Container terminal" else "Container terminal · ${target.substringAfterLast(':')}"
                }
            }
            profile.product == ProductId.KUBERNETES && featureId.startsWith("pod-terminal:") -> if (profile.isDemo) {
                "Pod terminal"
            } else "Pod terminal · ${featureId.removePrefix("pod-terminal:").replace(':', '/')}"
            else -> content?.title ?: featureId.replaceFirstChar { it.uppercase() }
        }
        Column(Modifier.fillMaxSize()) {
        if (!immersiveTerminalRoute && !proxmoxNodeDashboardRoute && !proxmoxGuestDetailRoute) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                if (!compactConsole && !compactFeatureLayout && !proxmoxGuestListRoute && !profile.isDemo) {
                    Eyebrow(profile.product.label.uppercase())
                }
                Text(
                    featureTitle,
                    color = Paper,
                    fontSize = when {
                        compactConsole -> 20.sp
                        compactFeatureLayout -> 18.sp
                        else -> 22.sp
                    },
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = if (compactConsole || compactFeatureLayout) 22.sp else 26.sp,
                    maxLines = if (compactConsole) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (compactConsole && !proxmoxDemoTerminalPreview) {
                TextButton(
                    onClick = { compactConsoleControlsRequest++ },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("Controls ↓", color = Mint, fontSize = 11.sp)
                }
            }
        }
        if (!immersiveTerminalRoute) {
            Spacer(Modifier.height(if (compactConsole || compactPodLog || compactFeatureLayout || proxmoxNodeDashboardRoute || proxmoxGuestDetailRoute) 4.dp else 12.dp))
        }
        if (!compactConsole && !immersiveTerminalRoute) {
            if (profile.isDemo && !compactPodLog) {
                DemoActionHint()
            }
            if (!proxmoxNodeDashboardRoute && readOnly) NoticeBanner("Read-only lock is on · changes and consoles are disabled", null)
            if (profile.product == ProductId.KUBERNETES && featureId.startsWith("pod:") && !compactPodLog) {
                NoticeBanner(
                    if (profile.isDemo) "Sample pod logs · no Kubernetes connection is opened."
                    else "Live pod log stream · closes when you leave this screen.",
                    null,
                )
            }
            if (profile.product == ProductId.KUBERNETES && featureId.startsWith("pod-terminal:")) {
                NoticeBanner(
                    if (profile.isDemo) "Demo terminal preview · no Kubernetes connection is opened."
                    else "Interactive pod shell · closes when you leave this screen and is disabled by the read-only lock.",
                    null,
                )
            }
            if (profile.product == ProductId.PROXMOX && featureId.startsWith("console:")) {
                NoticeBanner(
                    if (profile.isDemo) "Demo VM console · live access requires a configured Proxmox connection."
                    else "Interactive console · input is sent directly to the selected virtual machine.",
                    null,
                )
            }
            operationNotice
                ?.takeUnless { compactPodLog && it == "Demo loaded · sample data only" }
                ?.let { NoticeBanner(it, null) }
            actionResult?.let { ActionResultBanner(it, onDismissActionResult) }
            if (operationRoute != null) {
                TextButton(onClick = { onOpenOperation(operationRoute) }) { Text("View operation details", color = Mint) }
            }
        }
        if (!immersiveTerminalRoute && error != null && actionResult != "Action failed · $error") ErrorBanner(error)
        if (profile.product == ProductId.PROXMOX && featureId.startsWith("terminal:")) {
            ProxmoxTerminalPanel(
                featureId = featureId,
                output = terminalOutput,
                phase = if (profile.isDemo) "Demo preview" else terminalPhase,
                readOnly = readOnly,
                demo = profile.isDemo,
                onBack = onBack,
                onReconnect = onReconnectTerminal,
                onWrite = onTerminalWrite,
                onResize = onTerminalResize,
                fullscreen = fullscreenTerminal,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else if (profile.product == ProductId.KUBERNETES && featureId.startsWith("pod-terminal:")) {
            KubernetesPodTerminalPanel(
                featureId = featureId,
                output = kubernetesTerminalOutput,
                phase = kubernetesTerminalPhase,
                error = kubernetesTerminalError,
                selectedContainer = kubernetesSelectedContainer ?: content?.fields?.get("Selected container"),
                readOnly = readOnly,
                demo = profile.isDemo,
                onBack = onBack,
                onReconnect = onReconnectTerminal,
                onWrite = onKubernetesTerminalWrite,
                onResize = onKubernetesTerminalResize,
                fullscreen = fullscreenTerminal,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else if (profile.product == ProductId.PROXMOX && featureId.startsWith("console:")) {
            ProxmoxVncPanel(
                featureId = featureId,
                framebuffer = proxmoxVncFramebuffer,
                phase = proxmoxVncPhase,
                error = proxmoxVncError,
                readOnly = readOnly,
                demo = profile.isDemo,
                compactLayout = compactConsole,
                controlsRequest = compactConsoleControlsRequest,
                onPressKey = onVncPressKey,
                onText = onVncText,
                onCtrlC = onVncCtrlC,
                onCtrlAltDelete = onVncCtrlAltDelete,
                onPointer = onVncPointer,
                onResize = onVncResize,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else if (loading && content == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Mint) }
        } else if (content == null) {
            Text("No section data is available yet.", color = Muted, modifier = Modifier.weight(1f))
        } else if (proxmoxNodeDashboardRoute) {
            ProxmoxNodeDashboard(
                profile = profile,
                node = proxmoxNodeName,
                content = content,
                loading = loading,
                readOnly = readOnly,
                operationNotice = operationNotice,
                actionResult = actionResult,
                onDismissActionResult = onDismissActionResult,
                operationRoute = operationRoute,
                onOpenOperation = onOpenOperation,
                onOpenFeature = onOpenFeature,
                onAction = onAction,
                onGlobalAction = onGlobalAction,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else if (profile.product == ProductId.KUBERNETES && featureId.startsWith("pod:")) {
            KubernetesPodLogPanel(
                content = content,
                output = if (profile.isDemo) content.fields["Recent log tail"].orEmpty() else kubernetesLogOutput,
                phase = if (profile.isDemo) "Sample data" else kubernetesLogPhase,
                error = if (profile.isDemo) null else kubernetesLogError,
                selectedContainer = kubernetesSelectedContainer ?: content.fields["Selected container"],
                portForward = kubernetesPortForward,
                portForwardStatus = kubernetesPortForwardStatus,
                portForwardRemotePort = kubernetesPortForwardRemotePort,
                portForwardError = kubernetesPortForwardError,
                readOnly = readOnly,
                demo = profile.isDemo,
                compactLayout = compactPodLog,
                onSelectContainer = onSelectKubernetesContainer,
                onOpenTerminal = { onOpenKubernetesTerminal("pod-terminal:${featureId.removePrefix("pod:")}") },
                onOpenPortForward = onOpenKubernetesPortForward,
                onClosePortForward = onCloseKubernetesPortForward,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else {
            LazyColumn(
                state = featureListState,
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(if (proxmoxGuestDetailRoute) 6.dp else 8.dp),
            ) {
                content.warning?.let { warning -> item(key = "warning") { NoticeBanner(warning, null) } }
                val featureBase = featureId.substringBefore(':').substringBefore('?')
                val cloudflareApplicationDetailRoute = profile.product == ProductId.CLOUDFLARE && featureBase == "access-application"
                val cloudflareApplicationListRoute = profile.product == ProductId.CLOUDFLARE && featureBase == "access-apps"
                val cloudflareAccessUserRoute = profile.product == ProductId.CLOUDFLARE && featureBase == "access-user"
                val cloudflareAccessUserSessionRoute = profile.product == ProductId.CLOUDFLARE && featureBase == "access-user-session"
                val cloudflarePolicyTesterRoute = profile.product == ProductId.CLOUDFLARE && featureBase == "access-policy-tests"
                if (cloudflareApplicationDetailRoute) {
                    item(key = "cloudflare-access-policy-flow") {
                        CloudflareAccessPolicyFlow(content.items)
                    }
                }
                if (cloudflareAccessUserRoute) {
                    item(key = "cloudflare-access-user-security") {
                        CloudflareAccessUserSecuritySummary(content.fields)
                    }
                }
                if (profile.product == ProductId.KUBERNETES && featureBase == "nodes" && content.items.isNotEmpty()) {
                    item(key = "kubernetes-node-readiness") {
                        KubernetesNodeReadinessSummary(content.items)
                    }
                }
                val isProxmoxGuestDetail = profile.product == ProductId.PROXMOX && featureBase == "guest"
                val isProxmoxStorageDetail = profile.product == ProductId.PROXMOX && featureBase == "storage" && featureId.startsWith("storage:")
                val isProxmoxDiskDetail = profile.product == ProductId.PROXMOX && featureBase == "disk"
                val guestBackupsRoute = profile.product == ProductId.PROXMOX && featureId.startsWith("backups:guest:")
                val guestTasksRoute = profile.product == ProductId.PROXMOX && featureId.startsWith("tasks:guest:")
                val guestContext = if (isProxmoxGuestDetail) proxmoxRouteContext(featureId, "guest") else null
                val guestItem = guestContext?.let { context ->
                    val kind = context.getValue("kind")
                    val node = context.getValue("node")
                    val vmid = context.getValue("vmid")
                    FeatureItem(
                        "$kind:$node:$vmid",
                        content.fields["Name"] ?: content.title.removeSuffix(" details"),
                        "${if (kind == "qemu") "VM" else "LXC"} · $node · $vmid",
                        content.fields["Status"],
                        content.fields,
                    )
                }
                val guestRowActions = guestItem?.let { itemActions(profile, "guests", it, content) }.orEmpty()
                val guestPrimaryActionIds = setOf("guest.start", "guest.shutdown", "guest.reboot", "guest.stop", "guest.resume")
                val guestPrimaryActions = guestRowActions.filter { it.id in guestPrimaryActionIds }
                val guestMoreActions = guestRowActions.filter {
                    it.id !in guestPrimaryActionIds && it.id !in setOf("nav.terminal", "nav.snapshots", "nav.firewall")
                }
                val guestConsoleAction = guestRowActions.firstOrNull { it.id == "nav.terminal" }
                val global = buildList {
                    addAll(globalActions(profile, featureId, content))
                    if (profile.product == ProductId.PROXMOX && featureBase == "guest") {
                        addAll(proxmoxGuestDetailActions(featureId, content))
                    }
                    if (profile.product == ProductId.PROXMOX && featureBase == "snapshots") {
                        val context = proxmoxRouteContext(featureId, "snapshots")
                        val guestStatus = content.fields["Guest status"]
                            ?: content.items.firstOrNull()?.fields?.get("Guest status")
                        if (context?.get("kind") == "qemu" && guestStatus == "running") {
                            val createIndex = indexOfFirst { it.id == "snapshot.create" }
                            if (createIndex >= 0) {
                                val create = this[createIndex]
                                this[createIndex] = create.copy(inputs = create.inputs + ActionInput(
                                    "vmstate",
                                    "Include VM memory state",
                                    required = false,
                                    initialValue = "false",
                                    kind = InputKind.BOOLEAN,
                                    hint = "Available only for a running QEMU VM; memory capture increases snapshot size.",
                                ))
                            }
                        }
                    }
                }
                val historyItems = if (profile.product == ProductId.PROXMOX && featureBase in setOf("node", "guest")) {
                    content.items.filter { it.fields["Range"] != null }
                } else emptyList()
                val proxmoxGuestNodeGroups = if (proxmoxGuestListRoute) {
                    content.items
                        .filter { it.id.substringBefore(':') in setOf("qemu", "lxc") }
                        .groupBy { it.fields["Node"].orEmpty() }
                        .filterKeys(String::isNotBlank)
                        .toSortedMap()
                } else emptyMap()
                val proxmoxGuestNodeStatuses = if (proxmoxGuestListRoute) {
                    content.fields["Guest node statuses"].orEmpty().split(',').mapNotNull { entry ->
                        val separator = entry.indexOf('=')
                        if (separator <= 0) null else entry.substring(0, separator).trim() to entry.substring(separator + 1).trim()
                    }.toMap()
                } else emptyMap()
                if (isProxmoxGuestDetail && guestItem != null) {
                    item(key = "proxmox-guest-controls") {
                        ProxmoxGuestControls(
                            item = guestItem,
                            primaryActions = guestPrimaryActions,
                            consoleAction = guestConsoleAction,
                            moreActions = guestMoreActions,
                            readOnly = readOnly,
                            onAction = { action -> onAction(guestItem, action) },
                        )
                    }
                    item(key = "proxmox-guest-resources") {
                        ProxmoxGuestUsagePanel(
                            fields = content.fields,
                            historyItems = historyItems,
                            unavailableHistoryRanges = content.fields["History unavailable ranges"].orEmpty()
                                .split(',').map(String::trim).filter(String::isNotBlank).toSet(),
                            selectedRange = proxmoxGuestHistoryRange,
                            onSelectRange = { proxmoxGuestHistoryRange = it },
                        )
                    }
                    val hardwareKeys = listOf(
                        "Assigned CPU", "sockets", "cores", "memory", "swap", "ostype", "bios", "machine",
                        "scsihw", "vga", "boot", "agent", "onboot", "Guest agent", "Start at boot",
                        "Attached disks", "Unused disks", "Network devices",
                    )
                    val hardwareFields = hardwareKeys.mapNotNull { key -> content.fields[key]?.let { key to it } }.toMap()
                    if (hardwareFields.isNotEmpty()) item(key = "proxmox-guest-hardware") {
                        ProxmoxGuestHardwareSection(
                            fields = hardwareFields,
                            expanded = proxmoxGuestHardwareExpanded,
                            onToggle = { proxmoxGuestHardwareExpanded = !proxmoxGuestHardwareExpanded },
                        )
                    }
                    guestContext?.let { context ->
                        val node = context.getValue("node")
                        val kind = context.getValue("kind")
                        val vmid = context.getValue("vmid")
                        listOf(
                            "FIREWALL" to "firewall:$node:$kind:$vmid",
                            "BACKUPS" to "backups:guest:$node:$kind:$vmid",
                            "SNAPSHOTS" to "snapshots:$node:$kind:$vmid",
                            "TASK HISTORY" to "tasks:guest:$node:$kind:$vmid",
                        ).forEach { (title, route) ->
                            item(key = "proxmox-guest-section:${title.lowercase().replace(' ', '-')}") {
                                val badge = when (title) {
                                    "FIREWALL" -> when (content.fields["Firewall status"]?.lowercase()) {
                                        "yes", "enabled", "on" -> "on"
                                        "no", "disabled", "off" -> "off"
                                        else -> null
                                    }
                                    "BACKUPS" -> content.fields["Backup archive count"]
                                    "SNAPSHOTS" -> content.fields["Snapshot count"]
                                    else -> content.fields["Task count"]
                                }
                                ProxmoxGuestSectionRow(title, badge) { openGuestDetailSection(route) }
                            }
                        }
                    }
                }
                if (isProxmoxStorageDetail) {
                    item(key = "proxmox-storage-summary") {
                        ProxmoxStorageUsagePanel(content.fields)
                    }
                }
                if (isProxmoxDiskDetail) {
                    item(key = "proxmox-disk-summary") {
                        ProxmoxDiskSummaryPanel(content.fields)
                    }
                }
                if (proxmoxOverviewInventoryRoute) {
                    item(key = "proxmox-overview-resource-summary") {
                        ProxmoxOverviewResourceSummary(content.items) {
                            onOpenFeature("nodes")
                        }
                    }
                }
                if ((profile.product == ProductId.KUBERNETES && featureBase in setOf("workloads", "resources", "resource")) ||
                    (profile.product == ProductId.PROXMOX && featureBase in setOf("guests", "updates", "tasks", "disks", "storage", "replication", "backups")) ||
                    (profile.product == ProductId.CLOUDFLARE && featureBase in setOf("zero-trust", "device-management", "warp-devices", "warp-registrations", "warp-device-profiles", "warp-device-profile", "warp-split-tunnel", "warp-fallback-domains", "access-users", "access-logs", "access-jit-requests", "service-tokens", "scim-users", "scim-groups", "scim-logs", "gateway-lists", "gateway-list")) ||
                    proxmoxOverviewInventoryRoute ||
                    (profile.product in setOf(ProductId.PANELICA, ProductId.PLESK, ProductId.CPANEL) && content.items.isNotEmpty())
                ) {
                    item(key = "resource-filter") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(
                                value = itemQuery,
                                onValueChange = { itemQuery = it },
                                label = { Text(if (proxmoxGuestListRoute) "Search guests" else if (proxmoxOverviewInventoryRoute) "Search resources" else "Search ${content.title.lowercase()}") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus(); keyboardController?.hide() }),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (cloudflareAccessLogsRoute) {
                                val allowedCount = content.items.count {
                                    it.status.equals("allowed", ignoreCase = true) || it.status.equals("allow", ignoreCase = true)
                                }
                                val deniedCount = content.items.count {
                                    it.status.equals("denied", ignoreCase = true) || it.status.equals("deny", ignoreCase = true)
                                }
                                val otherCount = (content.items.size - allowedCount - deniedCount).coerceAtLeast(0)
                                val decisions = listOf(
                                    Triple("all", "All", content.items.size),
                                    Triple("allowed", "Allowed", allowedCount),
                                    Triple("denied", "Denied", deniedCount),
                                    Triple("other", "Other", otherCount),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    decisions.forEach { (value, label, count) ->
                                        val selected = cloudflareAccessDecisionFilter == value
                                        Surface(
                                            modifier = Modifier.heightIn(min = 48.dp).toggleable(
                                                value = selected,
                                                role = Role.RadioButton,
                                                onValueChange = { if (it) cloudflareAccessDecisionFilter = value },
                                            ),
                                            color = if (selected) Mint.copy(alpha = 0.16f) else Raised,
                                            shape = CircleShape,
                                        ) {
                                            Text(
                                                "$label $count",
                                                color = if (selected) Mint else Muted,
                                                fontSize = 12.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            if (profile.product == ProductId.PROXMOX && featureBase == "guests") {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    TextButton(onClick = {
                                        proxmoxStatusFilter = when (proxmoxStatusFilter) {
                                            "all" -> "running"
                                            "running" -> "stopped"
                                            "stopped" -> "paused"
                                            "paused" -> "template"
                                            "template" -> "unknown"
                                            else -> "all"
                                        }
                                    }) {
                                        Text("State · ${proxmoxStatusFilter.replaceFirstChar { it.uppercase() }}", color = Mint, fontSize = 12.sp)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Box {
                                        IconActionButton(
                                            label = "Create virtual machine or container",
                                            icon = ToolbarIcon.ADD,
                                            iconTint = ProxmoxText,
                                            containerColor = ProxmoxRaised,
                                            onClick = { proxmoxCreateMenuExpanded = true },
                                        )
                                        DropdownMenu(expanded = proxmoxCreateMenuExpanded, onDismissRequest = { proxmoxCreateMenuExpanded = false }) {
                                            global.filter { it.id in setOf("guest.create-vm", "guest.create-lxc") }.forEach { action ->
                                                DropdownMenuItem(
                                                    text = { Text(if (action.id == "guest.create-vm") "Create VM" else "Create container", color = Paper) },
                                                    onClick = { proxmoxCreateMenuExpanded = false; onGlobalAction(action) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (proxmoxGuestListRoute && (proxmoxGuestNodeGroups.isNotEmpty() || proxmoxGuestNodeStatuses.isNotEmpty())) {
                                FlowRow(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    val nodeFilters = buildList<Pair<String, List<FeatureItem>>> {
                                        add("all" to emptyList())
                                        (proxmoxGuestNodeGroups.keys + proxmoxGuestNodeStatuses.keys).distinct().sorted().forEach { name ->
                                            add(name to proxmoxGuestNodeGroups[name].orEmpty())
                                        }
                                    }
                                    nodeFilters.forEach { (nodeName, nodeGuests) ->
                                        val selected = proxmoxGuestNodeFilter == nodeName
                                        val running = nodeGuests.count { it.status.equals("running", ignoreCase = true) }
                                        val guestCount = nodeGuests.count { !it.status.equals("template", ignoreCase = true) }
                                        val nodeStatus = proxmoxGuestNodeStatuses[nodeName]
                                        val guestCountLabel = "$guestCount ${if (guestCount == 1) "guest" else "guests"}"
                                        val nodeDetail = when {
                                            nodeName == "all" -> null
                                            nodeStatus != null && !nodeStatus.equals("online", ignoreCase = true) -> nodeStatus.replaceFirstChar { it.uppercase() }
                                            else -> "$running running · $guestCountLabel"
                                        }
                                        Column(
                                            Modifier.widthIn(min = 90.dp).heightIn(min = 56.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (selected) ProxmoxCard else ProxmoxBackground)
                                                .clickable(role = Role.Button) { proxmoxGuestNodeFilter = nodeName }
                                                .semantics {
                                                    contentDescription = when {
                                                        nodeName == "all" -> "Show guests from all nodes"
                                                        nodeStatus != null && !nodeStatus.equals("online", ignoreCase = true) -> "Show guests on $nodeName, $nodeStatus"
                                                        else -> "Show guests on $nodeName, $running running of $guestCount"
                                                    }
                                                }
                                                .padding(horizontal = 12.dp, vertical = 7.dp),
                                            verticalArrangement = Arrangement.Center,
                                        ) {
                                            Text(
                                                if (nodeName == "all") "All nodes" else nodeName,
                                                color = if (selected) ProxmoxAccent else ProxmoxText,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                            )
                                            if (nodeDetail != null) {
                                                Text(
                                                    nodeDetail,
                                                    color = ProxmoxMuted,
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                val matchesItemQuery: (FeatureItem) -> Boolean = { item ->
                    itemQuery.isBlank() || item.title.contains(itemQuery, ignoreCase = true) ||
                        item.subtitle.orEmpty().contains(itemQuery, ignoreCase = true) ||
                        item.fields.values.any { it.orEmpty().contains(itemQuery, ignoreCase = true) }
                }
                val kubernetesOverviewRoute = profile.product == ProductId.KUBERNETES && featureBase == "overview"
                val kubernetesResourceDetailRoute = profile.product == ProductId.KUBERNETES && featureBase == "resource"
                val kubernetesObjectDetailRoute = profile.product == ProductId.KUBERNETES && featureBase == "object"
                val visibleFields = when {
                    kubernetesOverviewRoute -> emptyMap()
                    isProxmoxGuestDetail || proxmoxGuestListRoute || isProxmoxStorageDetail || isProxmoxDiskDetail || proxmoxOverviewInventoryRoute ||
                        cloudflareAnalyticsRoute || cloudflareZeroTrustDashboardRoute ||
                        (profile.product == ProductId.KUBERNETES && featureBase in setOf("resources", "workloads")) -> emptyMap()
                    profile.product == ProductId.CLOUDFLARE && featureBase == "zero-trust" ->
                        content.fields.filterKeys { it == "Accounts" }.mapValues { content.items.count { item -> matchesItemQuery(item) }.toString() }
                    cloudflarePolicyTesterRoute -> content.fields.filterKeys { it == "Reusable policies" }
                    cloudflareAccessLogsRoute -> content.fields.filterKeys { it == "Account ID" }
                    cloudflareDlpLimitsRoute -> content.fields.filterKeys { it == "Account ID" }
                    profile.product == ProductId.CLOUDFLARE && featureBase == "organization" ->
                        cloudflareOrganizationSummaryFields(content.fields)
                    cloudflarePolicyTestUsersRoute -> content.fields.filterKeys { content.items.isEmpty() && it == "Users" }
                    cloudflareAccessUserRoute -> content.fields.filterKeys {
                        it in setOf("Email", "Seats", "Last seen identity", "Identity provider", "Last seen IP")
                    }
                    cloudflareAccessUserSessionRoute -> content.fields.filterKeys {
                        it in setOf("Email", "Status", "Application", "Identity provider", "IP address", "Authentication status", "Device posture", "WARP device", "Gateway connection")
                    }
                    cloudflareApplicationDetailRoute -> content.fields.filterKeys {
                        it !in setOf(
                            "Application ID", "Account ID", "Identity provider IDs", "Logo URL", "Short-lived CA ID",
                            "Short-lived CA audience", "Short-lived CA public key", "Sample data", "Application settings JSON",
                            "Advanced settings JSON", "Next policy precedence", "Reusable policy options",
                        )
                    }
                    kubernetesResourceDetailRoute -> content.fields.filterKeys { it in setOf("Object count", "API") }
                    kubernetesObjectDetailRoute -> content.fields.filterKeys { it != "YAML (JSON syntax)" }
                    else -> content.fields.filterKeys {
                        (profile.product != ProductId.CLOUDFLARE || it != "Sample data") &&
                            it !in setOf("Create options JSON", "Guest action options JSON", "Backup options JSON", "Feature route", "Guest node statuses", "Configuration JSON", "Edit payload JSON", "Reusable policy options")
                    }
                }
                if (visibleFields.isNotEmpty()) {
                    item(key = "fields") {
                        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
                            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                visibleFields.forEach { (key, value) ->
                                    Row(Modifier.fillMaxWidth()) {
                                        Text(key, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                        val deviceListField = key in setOf("Attached disks", "Unused disks", "Network devices")
                                        Text(
                                            value ?: "Unavailable",
                                            color = Paper,
                                            modifier = Modifier.weight(1.5f),
                                            maxLines = if (deviceListField) Int.MAX_VALUE else 3,
                                            overflow = if (deviceListField) TextOverflow.Clip else TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (profile.product == ProductId.KUBERNETES && featureBase == "workloads" && content.items.isNotEmpty()) {
                    item(key = "kubernetes-workload-counts") {
                        KubernetesWorkloadCounts(content.items)
                    }
                }
                if (kubernetesOverviewRoute) {
                    item(key = "kubernetes-overview-summary") {
                        KubernetesClusterOverviewSummary(
                            fields = content.fields,
                            onOpenNodes = { onOpenFeature("nodes") },
                            onOpenWorkloads = { onOpenFeature("workloads") },
                        )
                    }
                }
                if (cloudflareApplicationDetailRoute) {
                    val technicalFields = content.fields.filterKeys {
                        it in setOf(
                            "Application ID", "Account ID", "Identity provider IDs", "Logo URL", "Short-lived CA ID",
                            "Short-lived CA audience", "Short-lived CA public key",
                        )
                    }.filterValues { !it.isNullOrBlank() }
                    if (technicalFields.isNotEmpty()) item(key = "cloudflare-application-technical-details") {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            InfraOpsExpandableSection(
                                title = "Technical details",
                                detail = "${technicalFields.size} items",
                                expanded = cloudflareApplicationTechnicalExpanded,
                                onClick = { cloudflareApplicationTechnicalExpanded = !cloudflareApplicationTechnicalExpanded },
                            )
                            if (cloudflareApplicationTechnicalExpanded) {
                                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
                                    Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        technicalFields.forEach { (key, value) ->
                                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                                Text(key, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                                SelectionContainer(Modifier.weight(1.5f)) {
                                                    Text(value.orEmpty(), color = Paper, fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val configurationFields = content.fields.filterKeys {
                        it in setOf("Application settings JSON", "Advanced settings JSON")
                    }.filterValues { !it.isNullOrBlank() }
                    if (configurationFields.isNotEmpty()) item(key = "cloudflare-application-settings") {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            InfraOpsExpandableSection(
                                title = "Application settings",
                                detail = "${configurationFields.size} sections",
                                expanded = cloudflareApplicationSettingsExpanded,
                                onClick = { cloudflareApplicationSettingsExpanded = !cloudflareApplicationSettingsExpanded },
                            )
                            if (cloudflareApplicationSettingsExpanded) {
                                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
                                    Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        configurationFields.forEach { (key, value) ->
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(key.removeSuffix(" JSON"), color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                                SelectionContainer {
                                                    Text(
                                                        value.orEmpty(), color = Paper, fontFamily = FontFamily.Monospace,
                                                        fontSize = 11.sp, lineHeight = 16.sp,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (cloudflareAnalyticsRoute) {
                    item(key = "cloudflare-analytics-summary") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CloudflareAnalyticsSummary(content.fields)
                            CloudflareAnalyticsTrend(
                                items = content.items,
                                period = content.fields["Period"],
                                selectedMetric = cloudflareAnalyticsMetric,
                                onSelectMetric = { cloudflareAnalyticsMetric = it },
                            )
                        }
                    }
                }
                if (cloudflareJitRequestsRoute) {
                    item(key = "cloudflare-jit-request-status") {
                        CloudflareJitRequestSummary(content.items, content.fields["Window"])
                    }
                }
                if (cloudflareServiceTokensRoute) {
                    item(key = "cloudflare-service-token-status") {
                        CloudflareServiceTokenSummary(content.items)
                    }
                }
                if (cloudflareAccessLogsRoute || cloudflarePolicyTestUsersRoute) {
                    item(key = if (cloudflarePolicyTestUsersRoute) "cloudflare-policy-test-outcomes" else "cloudflare-access-decisions") {
                        CloudflareAccessDecisionSummary(
                            items = content.items,
                            window = if (cloudflarePolicyTestUsersRoute) "${content.items.size} tested" else content.fields["Window"],
                            title = when {
                                cloudflarePolicyTestUsersRoute -> "Test outcomes"
                                cloudflareAccessDecisionFilter == "all" -> "Access decisions"
                                else -> "All decisions"
                            },
                        )
                    }
                }
                if (kubernetesObjectDetailRoute) {
                    content.fields["YAML (JSON syntax)"]?.takeIf(String::isNotBlank)?.let { objectJson ->
                        item(key = "kubernetes-object-json") {
                            KubernetesObjectJsonPanel(objectJson)
                        }
                    }
                }
                if (kubernetesResourceDetailRoute) {
                    val apiDetailKeys = listOf("Resource path", "API group", "Version", "Namespaced", "API verbs", "Category", "Short names")
                    val apiDetails = apiDetailKeys.mapNotNull { key ->
                        content.fields[key]?.takeIf(String::isNotBlank)?.let { key to it }
                    }
                    if (apiDetails.isNotEmpty()) item(key = "kubernetes-resource-api-details") {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            ExpandableSectionRow(
                                title = "API details",
                                detail = content.fields["API"].orEmpty(),
                                expanded = kubernetesResourceDetailsExpanded,
                                onClick = { kubernetesResourceDetailsExpanded = !kubernetesResourceDetailsExpanded },
                            )
                            if (kubernetesResourceDetailsExpanded) {
                                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        apiDetails.forEach { (key, value) ->
                                            Row(Modifier.fillMaxWidth()) {
                                                Text(key, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                                Text(
                                                    value,
                                                    color = Paper,
                                                    fontSize = 12.sp,
                                                    modifier = Modifier.weight(1.5f),
                                                    maxLines = Int.MAX_VALUE,
                                                    overflow = TextOverflow.Clip,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (profile.product == ProductId.PROXMOX && featureBase == "node") {
                    val unavailableRanges = content.fields["History unavailable ranges"].orEmpty()
                        .split(',').map(String::trim).filter(String::isNotBlank).toSet()
                    item(key = "proxmox-history") {
                        ProxmoxHistoryCharts(
                            items = historyItems,
                            unavailableRanges = unavailableRanges,
                            selectedRange = proxmoxNodeHistoryRange,
                            onSelectRange = { proxmoxNodeHistoryRange = it },
                        )
                    }
                }
                val visibleActions = when {
                    isProxmoxGuestDetail -> emptyList()
                    proxmoxGuestListRoute -> emptyList()
                    guestBackupsRoute -> emptyList()
                    else -> global
                }
                if (visibleActions.isNotEmpty()) {
                    item(key = "actions") {
                        if (isProxmoxGuestDetail) Text("Manage", color = ProxmoxMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            visibleActions.forEach { action ->
                                val actionEnabled = !readOnly || (action.id.startsWith("nav.") && action.id !in setOf("nav.terminal", "nav.console"))
                                OutlinedButton(
                                    onClick = { onGlobalAction(action) },
                                    enabled = actionEnabled,
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    val actionLabel = if (proxmoxGuestListRoute && action.id == "guest.create-vm") "Create VM" else action.label
                                    Text(actionLabel, color = if (actionEnabled) Mint else Muted)
                                }
                            }
                        }
                    }
                }
                val snapshotTree = if (profile.product == ProductId.PROXMOX && featureBase == "snapshots") {
                    proxmoxSnapshotTree(content.items)
                } else emptyList()
                val snapshotDepthById = snapshotTree.associate { (item, depth) -> item.id to depth }
                val visibleItems = content.items
                    .filterNot { it.fields["Range"] != null }
                    .filter { item ->
                        val allowed = item.status.equals("allowed", ignoreCase = true) || item.status.equals("allow", ignoreCase = true)
                        val denied = item.status.equals("denied", ignoreCase = true) || item.status.equals("deny", ignoreCase = true)
                        val matchesDecision = !cloudflareAccessLogsRoute || when (cloudflareAccessDecisionFilter) {
                            "allowed" -> allowed
                            "denied" -> denied
                            "other" -> !allowed && !denied
                            else -> true
                        }
                        matchesDecision && matchesItemQuery(item) &&
                            (profile.product != ProductId.PROXMOX || featureBase != "guests" || proxmoxStatusFilter == "all" || when (proxmoxStatusFilter) {
                                "running" -> item.status.equals("running", ignoreCase = true)
                                "stopped" -> item.status.equals("stopped", ignoreCase = true)
                                "paused" -> item.status.equals("paused", ignoreCase = true)
                                "template" -> item.status.equals("template", ignoreCase = true)
                                else -> item.status.isNullOrBlank() || item.status !in setOf("running", "stopped", "paused", "template")
                            }) &&
                            (!proxmoxGuestListRoute || proxmoxGuestNodeFilter == "all" || item.fields["Node"] == proxmoxGuestNodeFilter)
                    }
                    .let { items ->
                        if (proxmoxOverviewInventoryRoute) {
                            val sectionOrder = mapOf("VMs and containers" to 0, "Nodes" to 1, "Storage" to 2, "Disks" to 3)
                            items.sortedWith(compareBy<FeatureItem> { sectionOrder[it.fields["Inventory section"]] ?: -1 }.thenBy { it.title.lowercase() })
                        } else if (profile.product == ProductId.PROXMOX && featureBase == "snapshots") {
                            val visibleIds = items.map { it.id }.toSet()
                            snapshotTree.filter { (item, _) -> item.id in visibleIds }.map { it.first }
                        } else if (profile.product == ProductId.CLOUDFLARE && featureBase in setOf("access-jit-requests", "access-jit-request")) {
                            items
                        } else if (cloudflareApplicationDetailRoute) {
                            orderCloudflareApplicationPolicies(items)
                        } else items.sortedBy { it.title.lowercase() }
                    }
                if (proxmoxGuestListRoute) {
                    item(key = "proxmox-guest-list-summary") {
                        ProxmoxGuestListSummary(visibleItems)
                    }
                }
                val renderFeatureItem: @Composable (FeatureItem) -> Unit = { item ->
                    val candidateRoute = openFeatureForItem(profile, featureId, item, content)
                    val route = candidateRoute?.takeUnless { readOnly && (it.startsWith("terminal:") || it.startsWith("console:")) }
                    val inventoryType = if (proxmoxOverviewInventoryRoute) item.fields["Inventory type"] else featureId
                    val actions = proxmoxSnapshotItemActions(profile, featureId, item, content)
                    if (proxmoxGuestListRoute || (proxmoxOverviewInventoryRoute && inventoryType == "guests")) {
                        ProxmoxNodeGuestCard(item, onOpen = { route?.let(onOpenFeature) })
                    } else if (profile.product == ProductId.KUBERNETES && featureBase == "resources") {
                        KubernetesResourceCard(
                            item = item,
                            openEnabled = route != null,
                            onOpen = { route?.let(onOpenFeature) },
                        )
                    } else if (profile.product == ProductId.KUBERNETES && featureBase == "workloads") {
                        KubernetesWorkloadCard(
                            item = item,
                            actions = actions,
                            actionsEnabled = !readOnly,
                            openEnabled = route != null,
                            onOpen = { route?.let(onOpenFeature) },
                            onAction = { action -> onAction(item, action) },
                        )
                    } else if (profile.product == ProductId.KUBERNETES && featureBase == "nodes") {
                        KubernetesNodeCard(
                            item = item,
                            openEnabled = route != null,
                            onOpen = { route?.let(onOpenFeature) },
                        )
                    } else if (profile.product == ProductId.PROXMOX && inventoryType in setOf("nodes", "storage", "disks")) {
                        ProxmoxInventoryCard(
                            featureId = inventoryType.orEmpty(),
                            item = item,
                            openEnabled = route != null,
                            onOpen = { route?.let(onOpenFeature) },
                        )
                    } else {
                        FeatureItemCard(
                            profile = profile,
                            featureId = featureId,
                            item = item,
                            openRoute = route,
                            actions = actions,
                            actionsEnabled = !readOnly,
                            onOpen = { route?.let(onOpenFeature) },
                            onAction = { action -> onAction(item, action) },
                            hierarchyPrefix = if (profile.product == ProductId.PROXMOX && featureBase == "snapshots") {
                                val depth = snapshotDepthById[item.id] ?: 0
                                if (depth == 0) null else "${"  ".repeat((depth - 1).coerceAtMost(5))}↳ "
                            } else null,
                        )
                    }
                }
                if (cloudflareZeroTrustDashboardRoute) {
                    item(key = "cloudflare-zero-trust-dashboard") {
                        CloudflareZeroTrustDashboard(visibleItems) { item ->
                            openFeatureForItem(profile, featureId, item, content)?.let(onOpenFeature)
                        }
                    }
                }
                if (cloudflareAnalyticsRoute) {
                    val analyticsDetails = visibleItems.filterNot {
                        it.id.startsWith("analytics:period:")
                    }
                    if (analyticsDetails.isNotEmpty()) item(key = "cloudflare-analytics-details") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ExpandableSectionRow(
                                title = "More analytics",
                                detail = "${analyticsDetails.size}",
                                expanded = cloudflareAnalyticsDetailsExpanded,
                                onClick = { cloudflareAnalyticsDetailsExpanded = !cloudflareAnalyticsDetailsExpanded },
                            )
                            if (cloudflareAnalyticsDetailsExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    analyticsDetails.forEach { item -> renderFeatureItem(item) }
                                }
                            }
                        }
                    }
                } else if (cloudflareZeroTrustDashboardRoute) {
                    Unit
                } else if (cloudflareDlpLimitsRoute) {
                    if (visibleItems.isNotEmpty()) item(key = "cloudflare-dlp-usage-limits") {
                        CloudflareDlpUsageLimits(visibleItems)
                    }
                } else if (cloudflareApplicationListRoute) {
                    if (visibleItems.isNotEmpty()) item(key = "cloudflare-application-type-summary") {
                        CloudflareApplicationTypeSummary(visibleItems)
                    }
                    items(visibleItems, key = { it.id }) { item -> renderFeatureItem(item) }
                } else if (proxmoxOverviewInventoryRoute) {
                    val otherItems = visibleItems.filter { it.fields["Inventory section"] == null }
                    items(otherItems, key = { "overview:other:${it.id}" }) { item -> renderFeatureItem(item) }
                    listOf("VMs and containers", "Nodes", "Storage", "Disks").forEach { section ->
                        val sectionItems = visibleItems.filter { it.fields["Inventory section"] == section }
                        if (sectionItems.isNotEmpty()) {
                            item(key = "overview:section:$section") {
                                Text(
                                    "$section · ${sectionItems.size}",
                                    color = ProxmoxAccent,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    letterSpacing = .5.sp,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 1.dp),
                                )
                            }
                            items(sectionItems, key = { "overview:${section}:${it.id}" }) { item -> renderFeatureItem(item) }
                        }
                    }
                } else if (profile.product == ProductId.KUBERNETES && featureBase == "resources") {
                    val byCategory = visibleItems.groupBy { it.fields["Category"] ?: "Cluster" }
                    KubernetesResourceCategories.forEach { category ->
                        val categoryItems = byCategory[category].orEmpty()
                        if (categoryItems.isNotEmpty()) {
                            item(key = "resource-category:$category") {
                                Text(
                                    "$category · ${categoryItems.size}",
                                    color = Mint,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    letterSpacing = 1.sp,
                                    modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                                )
                            }
                            items(categoryItems, key = { it.id }) { item -> renderFeatureItem(item) }
                        }
                    }
                } else {
                    items(visibleItems, key = { it.id }) { item -> renderFeatureItem(item) }
                }
                if ((content.items.isNotEmpty() && visibleItems.isEmpty() && historyItems.isEmpty()) ||
                    ((guestBackupsRoute || guestTasksRoute) && visibleItems.isEmpty()) ||
                    (profile.product == ProductId.CLOUDFLARE && featureBase == "access-user" && content.items.isEmpty()) ||
                    (profile.product == ProductId.CLOUDFLARE && featureBase in setOf("warp-devices", "warp-registrations", "warp-device-profiles", "warp-split-tunnel", "warp-fallback-domains", "access-logs", "access-jit-requests", "service-tokens", "dlp-profiles", "dlp-custom-entries", "dlp-data-classes", "dlp-limits") && content.items.isEmpty()) ||
                    (profile.product == ProductId.KUBERNETES && featureBase == "workloads" && visibleItems.isEmpty())
                ) {
                    item(key = "no-match") {
                        val emptyMessage = when {
                            profile.product == ProductId.KUBERNETES && featureBase == "workloads" ->
                                if (itemQuery.isBlank()) "No workloads found." else "No workloads match '$itemQuery'."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "access-user" -> if (content.warning == null) {
                                "No active sessions, failed sign-ins, or passkeys."
                            } else "No security records could be loaded. Check Access read permissions or refresh."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "warp-devices" && content.items.isEmpty() ->
                                "No WARP devices are registered for this account."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "warp-registrations" && content.items.isEmpty() ->
                                "No WARP registrations are available for this account."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "warp-device-profiles" && content.items.isEmpty() ->
                                if (itemQuery.isBlank()) "No WARP device settings profiles are available for this account." else "No results match '$itemQuery'."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "warp-split-tunnel" && content.items.isEmpty() ->
                                if (itemQuery.isBlank()) "This profile has no split tunnel routes." else "No results match '$itemQuery'."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "warp-fallback-domains" && content.items.isEmpty() ->
                                if (itemQuery.isBlank()) "This profile has no local domain fallback entries." else "No results match '$itemQuery'."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "access-logs" ->
                                when {
                                    content.items.isEmpty() -> "No access requests are available."
                                    cloudflareAccessDecisionFilter == "allowed" -> if (itemQuery.isBlank()) "No allowed requests in this window." else "No allowed requests match '$itemQuery'."
                                    cloudflareAccessDecisionFilter == "denied" -> if (itemQuery.isBlank()) "No denied requests in this window." else "No denied requests match '$itemQuery'."
                                    cloudflareAccessDecisionFilter == "other" -> if (itemQuery.isBlank()) "No other decisions in this window." else "No other decisions match '$itemQuery'."
                                    else -> "No access requests match '$itemQuery'."
                                }
                            profile.product == ProductId.CLOUDFLARE && featureBase == "access-jit-requests" ->
                                if (itemQuery.isBlank()) "No JIT requests in the past year." else "No JIT requests match '$itemQuery'."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "service-tokens" ->
                                if (itemQuery.isBlank()) "No service tokens yet." else "No service tokens match '$itemQuery'."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "dlp-profiles" ->
                                if (itemQuery.isBlank()) "No DLP profiles are available." else "No profiles match '$itemQuery'."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "dlp-custom-entries" ->
                                if (itemQuery.isBlank()) "No custom detections yet." else "No detections match '$itemQuery'."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "dlp-data-classes" ->
                                if (itemQuery.isBlank()) "No DLP data classes are available." else "No data classes match '$itemQuery'."
                            profile.product == ProductId.CLOUDFLARE && featureBase == "dlp-limits" ->
                                "DLP usage limits are unavailable for this account."
                            guestBackupsRoute && itemQuery.isBlank() -> "No backup archives found for this guest."
                            guestTasksRoute && itemQuery.isBlank() -> "No task history found for this guest."
                            guestBackupsRoute || guestTasksRoute -> "No results match '$itemQuery'."
                            proxmoxGuestListRoute -> when {
                            itemQuery.isNotBlank() -> "No guests match your search."
                            proxmoxGuestNodeStatuses[proxmoxGuestNodeFilter]?.equals("offline", ignoreCase = true) == true -> "$proxmoxGuestNodeFilter is offline and has no available guest data."
                            proxmoxGuestNodeFilter != "all" -> "No guests on $proxmoxGuestNodeFilter match this state."
                            proxmoxStatusFilter != "all" -> "No guests in this state."
                            else -> "No virtual machines or containers are available."
                            }
                            else -> "No resources match '$itemQuery'."
                        }
                        Text(emptyMessage, color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                    }
                }
                if (content.items.isEmpty() && content.fields.isEmpty() && content.warning == null && global.isEmpty()) {
                    item(key = "empty") { Text("No resources returned.", color = Muted, modifier = Modifier.padding(top = 18.dp)) }
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProxmoxNodeDashboard(
    profile: ConnectionProfile,
    node: String,
    content: FeatureContent,
    loading: Boolean,
    readOnly: Boolean,
    operationNotice: String?,
    actionResult: String?,
    onDismissActionResult: () -> Unit,
    operationRoute: String?,
    onOpenOperation: (String) -> Unit,
    onOpenFeature: (String) -> Unit,
    onAction: (FeatureItem?, ActionSpec) -> Unit,
    onGlobalAction: (ActionSpec) -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchExpanded by remember(profile.id, node) { mutableStateOf(false) }
    var searchQuery by remember(profile.id, node) { mutableStateOf("") }
    var statusFilter by remember(profile.id, node) { mutableStateOf("all") }
    var filterExpanded by remember(profile.id, node) { mutableStateOf(false) }
    var createExpanded by remember(profile.id, node) { mutableStateOf(false) }
    var nodeInfoExpanded by remember(profile.id, node) { mutableStateOf(false) }
    var historyExpanded by remember(profile.id, node) { mutableStateOf(false) }
    var historyRange by remember(profile.id, node) { mutableStateOf("hour") }
    var tasksExpanded by remember(profile.id, node) { mutableStateOf(false) }
    val searchFocusRequester = remember(profile.id, node) { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val listState = remember(profile.id, node) { LazyListState() }
    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            searchFocusRequester.requestFocus()
            keyboardController?.show()
        } else {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    val nodeOffline = content.fields["Status"].equals("offline", ignoreCase = true)
    val guestInventoryUnavailable = nodeOffline || content.warning?.contains("Virtual environments could not be loaded", ignoreCase = true) == true
    val nodeGuests = content.items.filter { item ->
        item.fields["Node"] == node && item.id.substringBefore(':') in setOf("qemu", "lxc")
    }
    val guests = nodeGuests.filter { item ->
        val query = searchQuery.trim()
        val matchesSearch = query.isBlank() || item.title.contains(query, ignoreCase = true) ||
            item.id.substringAfterLast(':').contains(query, ignoreCase = true) ||
            item.fields["Guest ID"].orEmpty().contains(query, ignoreCase = true)
        val state = (item.fields["Status"] ?: item.status).orEmpty().lowercase()
        val matchesState = when (statusFilter) {
            "all" -> true
            "other" -> state !in setOf("running", "stopped", "paused", "template")
            else -> state == statusFilter
        }
        matchesSearch && matchesState
    }
    val historyItems = content.items.filter { it.fields["Range"] != null }
    val selectedHistoryItems = remember(historyItems, historyRange) {
        historyItems.filter { it.fields["Range"] == historyRange }
    }
    val historyHasUsableData = remember(selectedHistoryItems) {
        proxmoxHistoryHasUsableMetrics(selectedHistoryItems)
    }
    val historyPreviewMetrics = remember(historyItems, historyRange) {
        proxmoxHistoryPreviewMetrics(historyItems, historyRange)
    }
    val unavailableHistoryRanges = content.fields["History unavailable ranges"].orEmpty()
        .split(',').map(String::trim).filter(String::isNotBlank).toSet()
    val taskItems = content.items.filter { it.id.startsWith("task:") }
    val fields = content.fields
    val cpuPercent = percentValue(fields["CPU utilization"])
    val cpuDetail = buildList {
        fields["CPU threads"]?.takeIf(String::isNotBlank)?.let { add("$it threads") }
        fields["CPU frequency MHz"]?.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { add(formatCpuFrequency(it)) }
        if (isEmpty()) fields["CPU cores"]?.takeIf(String::isNotBlank)?.let { add("$it cores") }
    }.joinToString(" · ").ifBlank { "Node processor" }
    val memoryUsed = parseByteValue(fields["Memory used"])
    val memoryTotal = parseByteValue(fields["Memory total"])
    val memoryProgress = byteProgress(memoryUsed, memoryTotal)
    val rootUsed = parseByteValue(fields["Root disk used"])
    val rootTotal = parseByteValue(fields["Root disk total"])
    val rootProgress = byteProgress(rootUsed, rootTotal)
    val latestNetworkSample = historyItems.maxByOrNull { it.fields["Time"]?.toLongOrNull() ?: Long.MIN_VALUE }
    val networkIn = latestNetworkSample?.fields?.get("Network in bytes/sec")?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
    val networkOut = latestNetworkSample?.fields?.get("Network out bytes/sec")?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
    val memoryMetric = ResourceMetric(
        label = "Memory",
        value = if (memoryProgress != null) formatPercent(memoryProgress * 100.0) else "Unavailable",
        detail = if (memoryUsed != null && memoryTotal != null) formatBytePair(memoryUsed, memoryTotal) else fields["Memory used"] ?: "Usage unavailable",
        progress = memoryProgress,
    )
    val diskMetric = ResourceMetric(
        label = "Storage",
        value = if (rootProgress != null) formatPercent(rootProgress * 100.0) else "Unavailable",
        detail = if (rootUsed != null && rootTotal != null) formatBytePair(rootUsed, rootTotal) else fields["Root disk used"] ?: "Usage unavailable",
        progress = rootProgress,
    )
    val uptimeSeconds = fields["Uptime seconds"]?.toLongOrNull()
    val loadDetail = fields["CPU load"]?.takeIf(String::isNotBlank)?.let { "CPU load $it" }
    val metrics = listOf(
        ResourceMetric("CPU", fields["CPU utilization"] ?: "Unavailable", cpuDetail, cpuPercent),
        memoryMetric,
        diskMetric,
        ResourceMetric("Uptime", formatCompactDuration(uptimeSeconds), loadDetail ?: "Load unavailable"),
        ResourceMetric(
            "Network",
            networkIn?.let { "RX ${formatTrafficRate(it)}" } ?: "Unavailable",
            networkOut?.let { "TX ${formatTrafficRate(it)} · latest sample" } ?: "Live rate unavailable",
        ),
    )
    val metricGlyphs = listOf(NodeMetricGlyph.CPU, NodeMetricGlyph.MEMORY, NodeMetricGlyph.STORAGE, NodeMetricGlyph.UPTIME, NodeMetricGlyph.NETWORK)
    val detailKeys = listOf(
        "Status", "Proxmox version", "Kernel version", "CPU model", "CPU cores", "CPU threads",
        "CPU frequency MHz", "CPU load", "Root disk available",
    )
    val createActions = globalActions(profile, "guests", content)
        .filter { it.id in setOf("guest.create-vm", "guest.create-lxc") }
        .map { action -> action.copy(inputs = action.inputs.map { input -> if (input.key == "node") input.copy(initialValue = node) else input }) }
    val hasVmStorage = createActions.firstOrNull { it.id == "guest.create-vm" }?.inputs?.any { it.key == "storage" && it.options.isNotEmpty() } == true
    val hasLxcOptions = createActions.firstOrNull { it.id == "guest.create-lxc" }?.inputs?.any { it.key == "ostemplate" && it.options.isNotEmpty() } == true &&
        createActions.firstOrNull { it.id == "guest.create-lxc" }?.inputs?.any { it.key == "storage" && it.options.isNotEmpty() } == true
    val canOpenCreateMenu = !readOnly && fields["Status"] == "online"

        BoxWithConstraints(modifier.background(ProxmoxBackground)) {
        val twoColumnMetrics = maxWidth >= 320.dp && LocalDensity.current.fontScale <= 1.2f
            val compactGuestToolbar = maxWidth < 430.dp || LocalDensity.current.fontScale > 1.2f
            Column(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                content.warning?.let { warning -> item(key = "node-warning") { NoticeBanner(warning, null) } }
                operationNotice?.let { notice -> item(key = "node-operation-notice") { NoticeBanner(notice, null) } }
                actionResult?.let { result -> item(key = "node-action-result") { ActionResultBanner(result, onDismissActionResult) } }
                if (operationRoute != null) item(key = "node-operation-route") {
                    TextButton(onClick = { onOpenOperation(operationRoute) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("View operation details", color = Mint)
                    }
                }
                item(key = "node-metrics") {
                    if (twoColumnMetrics) {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            metrics.indices.take(4).toList().chunked(2).forEach { row ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    row.forEach { index -> NodeMetricCard(metrics[index], metricGlyphs[index], Modifier.weight(1f)) }
                                }
                            }
                            NodeMetricCard(metrics[4], metricGlyphs[4], Modifier.fillMaxWidth())
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            metrics.forEachIndexed { index, metric -> NodeMetricCard(metric, metricGlyphs[index], Modifier.fillMaxWidth()) }
                        }
                    }
                    if (loading) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp), color = ProxmoxAccent, trackColor = ProxmoxRaised)
                    }
                }
                item(key = "node-history") {
                    val historyDetail = when {
                        historyHasUsableData ->
                            PROXMOX_HISTORY_RANGE_OPTIONS.firstOrNull { it.first == historyRange }?.second ?: historyRange
                        selectedHistoryItems.isNotEmpty() -> "No usable data"
                        historyRange in unavailableHistoryRanges -> "Unavailable"
                        else -> "No data"
                    }
                    ExpandableSectionRow("Usage history", historyDetail, historyExpanded) {
                        historyExpanded = !historyExpanded
                    }
                    if (!historyExpanded && historyPreviewMetrics.isNotEmpty()) {
                        ProxmoxHistoryPreview(historyPreviewMetrics)
                    }
                    if (historyExpanded) {
                        ProxmoxHistoryCharts(
                            items = historyItems,
                            unavailableRanges = unavailableHistoryRanges,
                            selectedRange = historyRange,
                            onSelectRange = { historyRange = it },
                        )
                    }
                }
                item(key = "node-information") {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { nodeInfoExpanded = !nodeInfoExpanded },
                        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
                        shape = RoundedCornerShape(15.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 15.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ProxmoxInformationGlyph()
                            Spacer(Modifier.width(12.dp))
                            Text("View Node Information", color = ProxmoxText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            ProxmoxChevron(up = nodeInfoExpanded, tint = ProxmoxAccent)
                        }
                    }
                    if (nodeInfoExpanded) {
                        Spacer(Modifier.height(8.dp))
                        Card(colors = CardDefaults.cardColors(containerColor = ProxmoxCard), shape = RoundedCornerShape(14.dp)) {
                            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                detailKeys.forEach { key ->
                                    val value = fields[key]?.takeIf(String::isNotBlank) ?: "Unavailable"
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                        Text(key, color = ProxmoxMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                        Text(value, color = ProxmoxText, fontSize = 13.sp, modifier = Modifier.weight(1.25f))
                                    }
                                }
                            }
                        }
                    }
                }
                item(key = "virtual-environments-heading") {
                    val toolbarActions: @Composable () -> Unit = {
                        ProxmoxNodeGuestToolbarActions(
                            searchExpanded = searchExpanded,
                            onToggleSearch = {
                                if (searchExpanded) searchQuery = ""
                                searchExpanded = !searchExpanded
                            },
                            statusFilter = statusFilter,
                            filterExpanded = filterExpanded,
                            onFilterExpandedChange = { filterExpanded = it },
                            onFilter = { statusFilter = it },
                            node = node,
                            createExpanded = createExpanded,
                            onCreateExpandedChange = { createExpanded = it },
                            canOpenCreateMenu = canOpenCreateMenu,
                            readOnly = readOnly,
                            nodeOnline = fields["Status"] == "online",
                            createActions = createActions,
                            hasVmStorage = hasVmStorage,
                            hasLxcOptions = hasLxcOptions,
                            onCreateAction = onGlobalAction,
                        )
                    }
                    if (compactGuestToolbar) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Column {
                                Text("Virtual Environments", color = ProxmoxText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { toolbarActions() }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Virtual Environments", color = ProxmoxText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            toolbarActions()
                        }
                    }
                    if (searchExpanded) {
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search name or ID") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus(); keyboardController?.hide() }),
                            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ProxmoxAccent,
                                unfocusedBorderColor = ProxmoxRaised,
                                focusedLabelColor = ProxmoxAccent,
                                cursorColor = ProxmoxAccent,
                            ),
                            modifier = Modifier.fillMaxWidth().focusRequester(searchFocusRequester),
                        )
                    }
                    if (statusFilter != "all") {
                        TextButton(onClick = { statusFilter = "all" }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Showing ${statusFilter.replaceFirstChar { it.uppercase() }} · Clear filter", color = ProxmoxAccent, fontSize = 12.sp)
                        }
                    }
                }
                if (nodeGuests.isEmpty()) {
                    item(key = "node-no-guests") {
                        Text(
                            if (nodeOffline) "Guest list unavailable while this node is offline."
                            else if (guestInventoryUnavailable) "Guest list unavailable. Refresh to try again."
                            else "No virtual environments are listed for this node.",
                            color = Muted,
                            modifier = Modifier.padding(vertical = 14.dp),
                        )
                    }
                } else if (guests.isEmpty()) {
                    item(key = "node-no-matches") {
                        Text(
                            when {
                                searchQuery.isNotBlank() && statusFilter != "all" -> "No guests match this search and filter."
                                searchQuery.isNotBlank() -> "No guests match your search."
                                else -> "No guests in this state."
                            },
                            color = ProxmoxMuted,
                            modifier = Modifier.padding(vertical = 14.dp),
                        )
                    }
                } else {
                    items(guests, key = { it.id }) { item ->
                        // Derive the route from the row's current node and ID. Demo-created
                        // guests may not have route metadata, and migrated guests can carry
                        // a stale route from their source node.
                        val guestKind = item.id.substringBefore(':')
                        val guestId = item.fields["Guest ID"] ?: item.id.substringAfterLast(':')
                        val route = "guest:$node:$guestKind:$guestId"
                        ProxmoxNodeGuestCard(
                            item = item,
                            onOpen = { onOpenFeature(route) },
                        )
                    }
                }
                if (taskItems.isNotEmpty() || content.warning?.contains("task history", ignoreCase = true) == true) item(key = "node-tasks") {
                    ExpandableSectionRow("Recent tasks", "${taskItems.size}", tasksExpanded) { tasksExpanded = !tasksExpanded }
                    if (tasksExpanded) {
                        if (taskItems.isEmpty()) Text("Task history is unavailable.", color = Muted, modifier = Modifier.padding(vertical = 8.dp))
                        taskItems.forEach { task ->
                            val route = "task:$node:${task.fields["UPID"].orEmpty()}"
                            FeatureItemCard(
                                profile = profile,
                                featureId = "tasks",
                                item = task,
                                openRoute = route.takeIf { task.fields["UPID"].isNullOrBlank().not() },
                                actions = emptyList(),
                                actionsEnabled = false,
                                onOpen = { onOpenFeature(route) },
                                onAction = {},
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxmoxNodeGuestToolbarActions(
    searchExpanded: Boolean,
    onToggleSearch: () -> Unit,
    statusFilter: String,
    filterExpanded: Boolean,
    onFilterExpandedChange: (Boolean) -> Unit,
    onFilter: (String) -> Unit,
    node: String,
    createExpanded: Boolean,
    onCreateExpandedChange: (Boolean) -> Unit,
    canOpenCreateMenu: Boolean,
    readOnly: Boolean,
    nodeOnline: Boolean,
    createActions: List<ActionSpec>,
    hasVmStorage: Boolean,
    hasLxcOptions: Boolean,
    onCreateAction: (ActionSpec) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconActionButton(
            label = if (searchExpanded) "Close guest search" else "Search virtual environments",
            icon = if (searchExpanded) ToolbarIcon.CLOSE else ToolbarIcon.SEARCH,
            iconTint = ProxmoxText,
            containerColor = ProxmoxRaised,
            onClick = onToggleSearch,
        )
        Spacer(Modifier.width(4.dp))
        Box {
            IconActionButton(
                label = "Filter virtual environments${if (statusFilter == "all") "" else ": $statusFilter"}",
                icon = ToolbarIcon.FILTER,
                iconTint = ProxmoxText,
                containerColor = ProxmoxRaised,
                onClick = { onFilterExpandedChange(true) },
            )
            DropdownMenu(expanded = filterExpanded, onDismissRequest = { onFilterExpandedChange(false) }) {
                listOf("all", "running", "stopped", "paused", "template", "other").forEach { state ->
                    DropdownMenuItem(
                        text = { Text(if (state == "all") "All states" else state.replaceFirstChar { it.uppercase() }) },
                        onClick = { onFilter(state); onFilterExpandedChange(false) },
                    )
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        ProxmoxFloatingCreateButton(
            node = node,
            expanded = createExpanded,
            onExpandedChange = onCreateExpandedChange,
            canOpenCreateMenu = canOpenCreateMenu,
            readOnly = readOnly,
            nodeOnline = nodeOnline,
            actions = createActions,
            hasVmStorage = hasVmStorage,
            hasLxcOptions = hasLxcOptions,
            onAction = onCreateAction,
        )
    }
}

@Composable
private fun ProxmoxFloatingCreateButton(
    node: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    canOpenCreateMenu: Boolean,
    readOnly: Boolean,
    nodeOnline: Boolean,
    actions: List<ActionSpec>,
    hasVmStorage: Boolean,
    hasLxcOptions: Boolean,
    onAction: (ActionSpec) -> Unit,
    modifier: Modifier = Modifier,
) {
    val availableActions = actions.filter { action ->
        if (action.id == "guest.create-vm") hasVmStorage
        else action.id == "guest.create-lxc" && hasLxcOptions
    }
    val canCreate = canOpenCreateMenu && availableActions.isNotEmpty()
    Box(modifier) {
        Box(
            Modifier.size(56.dp).shadow(8.dp, CircleShape).clip(CircleShape)
                .background(if (canCreate) ProxmoxAccent else ProxmoxRaised)
                .clickable(role = Role.Button, onClick = { onExpandedChange(true) })
                .semantics {
                    contentDescription = if (canCreate) "Create a virtual machine or container on $node" else "Creation unavailable on $node"
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(28.dp)) {
                val unit = size.minDimension / 24f
                val tint = if (canCreate) Color.White else ProxmoxMuted
                drawLine(tint, Offset(12f * unit, 3f * unit), Offset(12f * unit, 21f * unit), 2.8f * unit, cap = StrokeCap.Round)
                drawLine(tint, Offset(3f * unit, 12f * unit), Offset(21f * unit, 12f * unit), 2.8f * unit, cap = StrokeCap.Round)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { onExpandedChange(false) }) {
            if (canCreate) {
                availableActions.forEach { action ->
                    DropdownMenuItem(
                        text = { Text(if (action.id == "guest.create-vm") "Create virtual machine" else "Create container") },
                        onClick = { onExpandedChange(false); onAction(action) },
                    )
                }
            } else {
                DropdownMenuItem(
                    text = {
                        Text(
                            when {
                                readOnly -> "Disabled by read-only lock"
                                !nodeOnline -> "Node is not online"
                                else -> "Creation choices unavailable"
                            },
                        )
                    },
                    enabled = false,
                    onClick = {},
                )
            }
        }
    }
}

private enum class NodeMetricGlyph { CPU, MEMORY, STORAGE, UPTIME, NETWORK }

@Composable
private fun ProxmoxInformationGlyph() {
    Canvas(Modifier.size(24.dp)) {
        val unit = size.minDimension / 24f
        val line = Stroke(width = 2f * unit, cap = StrokeCap.Round)
        drawCircle(ProxmoxAccent, 9.5f * unit, Offset(12f * unit, 12f * unit), style = line)
        drawCircle(ProxmoxAccent, 1.15f * unit, Offset(12f * unit, 7.3f * unit))
        drawLine(ProxmoxAccent, Offset(12f * unit, 10.5f * unit), Offset(12f * unit, 16.8f * unit), line.width, cap = StrokeCap.Round)
    }
}

@Composable
private fun ProxmoxChevron(up: Boolean, tint: Color) {
    Canvas(Modifier.size(24.dp)) {
        val unit = size.minDimension / 24f
        val line = Stroke(width = 2.4f * unit, cap = StrokeCap.Round)
        if (up) {
            drawLine(tint, Offset(6f * unit, 14f * unit), Offset(12f * unit, 8f * unit), line.width, cap = StrokeCap.Round)
            drawLine(tint, Offset(12f * unit, 8f * unit), Offset(18f * unit, 14f * unit), line.width, cap = StrokeCap.Round)
        } else {
            drawLine(tint, Offset(8f * unit, 6f * unit), Offset(14f * unit, 12f * unit), line.width, cap = StrokeCap.Round)
            drawLine(tint, Offset(14f * unit, 12f * unit), Offset(8f * unit, 18f * unit), line.width, cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun NodeMetricGlyphIcon(glyph: NodeMetricGlyph) {
    Canvas(Modifier.size(18.dp)) {
        val unit = size.minDimension / 24f
        val tint = ProxmoxAccent
        val line = Stroke(width = 1.8f * unit, cap = StrokeCap.Round)
        fun point(x: Float, y: Float) = Offset(x * unit, y * unit)
        when (glyph) {
            NodeMetricGlyph.CPU -> {
                drawRoundRect(tint, point(6f, 6f), Size(12f * unit, 12f * unit), androidx.compose.ui.geometry.CornerRadius(2f * unit), style = line)
                listOf(8f, 12f, 16f).forEach { x ->
                    drawLine(tint, point(x, 3f), point(x, 6f), strokeWidth = line.width, cap = StrokeCap.Round)
                    drawLine(tint, point(x, 18f), point(x, 21f), strokeWidth = line.width, cap = StrokeCap.Round)
                }
                listOf(8f, 12f, 16f).forEach { y ->
                    drawLine(tint, point(3f, y), point(6f, y), strokeWidth = line.width, cap = StrokeCap.Round)
                    drawLine(tint, point(18f, y), point(21f, y), strokeWidth = line.width, cap = StrokeCap.Round)
                }
            }
            NodeMetricGlyph.MEMORY -> {
                drawRoundRect(tint, point(4f, 6f), Size(16f * unit, 12f * unit), androidx.compose.ui.geometry.CornerRadius(2f * unit), style = line)
                listOf(8f, 12f, 16f).forEach { x ->
                    drawLine(tint, point(x, 8f), point(x, 14f), strokeWidth = line.width, cap = StrokeCap.Round)
                    drawLine(tint, point(x, 18f), point(x, 20f), strokeWidth = line.width, cap = StrokeCap.Round)
                }
            }
            NodeMetricGlyph.STORAGE -> {
                drawOval(tint, point(4f, 4f), Size(16f * unit, 6f * unit), style = line)
                drawLine(tint, point(4f, 7f), point(4f, 17f), strokeWidth = line.width)
                drawLine(tint, point(20f, 7f), point(20f, 17f), strokeWidth = line.width)
                drawArc(tint, 0f, 180f, false, point(4f, 14f), Size(16f * unit, 6f * unit), style = line)
                drawLine(tint, point(4f, 11f), point(4f, 17f), strokeWidth = line.width)
                drawLine(tint, point(20f, 11f), point(20f, 17f), strokeWidth = line.width)
            }
            NodeMetricGlyph.UPTIME -> {
                drawCircle(tint, 9f * unit, point(12f, 12f), style = line)
                drawLine(tint, point(12f, 6.5f), point(12f, 12f), strokeWidth = line.width, cap = StrokeCap.Round)
                drawLine(tint, point(12f, 12f), point(16f, 14f), strokeWidth = line.width, cap = StrokeCap.Round)
            }
            NodeMetricGlyph.NETWORK -> {
                drawLine(tint, point(4f, 8f), point(20f, 8f), strokeWidth = line.width, cap = StrokeCap.Round)
                drawLine(tint, point(4f, 16f), point(20f, 16f), strokeWidth = line.width, cap = StrokeCap.Round)
                drawLine(tint, point(15f, 4f), point(20f, 8f), strokeWidth = line.width, cap = StrokeCap.Round)
                drawLine(tint, point(20f, 8f), point(15f, 12f), strokeWidth = line.width, cap = StrokeCap.Round)
                drawLine(tint, point(9f, 12f), point(4f, 16f), strokeWidth = line.width, cap = StrokeCap.Round)
                drawLine(tint, point(4f, 16f), point(9f, 20f), strokeWidth = line.width, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun NodeMetricCard(metric: ResourceMetric, glyph: NodeMetricGlyph, modifier: Modifier = Modifier) {
    val minimumHeight = if (LocalDensity.current.fontScale > 1.2f) 120.dp else 104.dp
    Card(
        modifier = modifier.heightIn(min = minimumHeight).clearAndSetSemantics {
            contentDescription = listOfNotNull(metric.label, metric.value, metric.detail).joinToString(", ")
            metric.progress?.let { progress ->
                progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
            }
        },
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NodeMetricGlyphIcon(glyph)
                Spacer(Modifier.width(8.dp))
                Text(metric.label, color = ProxmoxMuted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                metric.value,
                color = ProxmoxText,
                fontSize = if (metric.label == "Uptime") 20.sp else 23.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 26.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            metric.detail?.let { Text(it, color = ProxmoxMuted, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            metric.progress?.let { progress ->
                ProxmoxUsageMeter(progress, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ExpandableSectionRow(title: String, detail: String, expanded: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(13.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = ProxmoxText, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(detail, color = ProxmoxMuted, fontSize = 12.sp)
            Spacer(Modifier.width(8.dp))
            ProxmoxChevron(up = expanded, tint = ProxmoxAccent)
        }
    }
}

@Composable
private fun InfraOpsExpandableSection(title: String, detail: String, expanded: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$title, $detail. ${if (expanded) "Hide details" else "Show details"}" },
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(13.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(detail, color = Muted, fontSize = 11.sp)
            Spacer(Modifier.width(8.dp))
            Text(if (expanded) "⌃" else "⌄", color = Mint, fontSize = 16.sp)
        }
    }
}

@Composable
private fun ProxmoxGuestListSummary(items: List<FeatureItem>) {
    Card(colors = CardDefaults.cardColors(containerColor = ProxmoxCard), shape = RoundedCornerShape(15.dp)) {
        GuestStatusDistributionContent(items)
    }
}

@Composable
private fun GuestStatusDistributionContent(items: List<FeatureItem>, insideExistingPadding: Boolean = false) {
    val status = items.map { it.status.orEmpty().lowercase() }
    val stats = listOf(
        "Running" to (status.count { it == "running" } to ProxmoxGreen),
        "Stopped" to (status.count { it == "stopped" } to ProxmoxMuted),
        "Paused" to (status.count { it == "paused" } to Amber),
        "Templates" to (status.count { it == "template" } to ProxmoxAccent),
        "Other" to (status.count { it !in setOf("running", "stopped", "paused", "template") } to Color(0xFF60A5FA)),
    )
    val total = items.size
    if (total == 0) return
    BoxWithConstraints {
        val columns = if (maxWidth < 440.dp || LocalDensity.current.fontScale > 1.2f) 2 else 3
        val rows = stats.filter { it.second.first > 0 }.chunked(columns)
        Column(
            Modifier.fillMaxWidth().then(
                if (insideExistingPadding) Modifier.padding(vertical = 3.dp)
                else Modifier.padding(horizontal = 12.dp, vertical = 13.dp),
            ),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text("Guest status", color = ProxmoxText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Row(
                Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp))
                    .background(ProxmoxRaised)
                    .semantics {
                        contentDescription = "Guest status distribution: " + stats.joinToString { (label, data) -> "${data.first} $label" }
                    },
            ) {
                stats.forEach { (_, data) ->
                    if (data.first > 0) {
                        Box(Modifier.weight(data.first.toFloat()).fillMaxHeight().background(data.second))
                    }
                }
            }
            rows.forEach { rowStats ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowStats.forEach { (label, data) ->
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(data.second))
                            Spacer(Modifier.width(5.dp))
                            Text(label, color = ProxmoxMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(data.first.toString(), color = ProxmoxText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                    repeat(columns - rowStats.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun KubernetesResourceCard(
    item: FeatureItem,
    openEnabled: Boolean,
    onOpen: () -> Unit,
) {
    val namespaceScope = when (item.fields["Namespaced"]?.lowercase()) {
        "true" -> "Namespaced"
        "false" -> "Cluster scope"
        else -> null
    }
    val apiGroup = item.fields["API group"]?.takeUnless { it.isBlank() || it == "core" }
    val version = item.fields["Version"]
    val compactApi = listOfNotNull(apiGroup, version).joinToString("/").ifBlank { null }
    val subtitle = when {
        namespaceScope != null && compactApi != null -> "$namespaceScope · $compactApi"
        namespaceScope != null -> namespaceScope
        else -> item.subtitle
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(enabled = openEnabled, role = Role.Button, onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 15.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.title, color = Paper, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                subtitle?.let { Text(it, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            if (item.status?.startsWith("API supports list", ignoreCase = true) == true) {
                Spacer(Modifier.width(8.dp))
                StatusTag("List API")
            }
            if (openEnabled) {
                Spacer(Modifier.width(6.dp))
                Text("›", color = Mint, fontSize = 24.sp, lineHeight = 24.sp)
            }
        }
    }
}

@Composable
private fun KubernetesNodeReadinessSummary(items: List<FeatureItem>) {
    val ready = items.count { it.status.equals("Ready", ignoreCase = true) }
    val notReady = items.count { it.status.orEmpty().startsWith("NotReady", ignoreCase = true) }
    val unknown = items.size - ready - notReady
    val progress = if (unknown == 0 && items.isNotEmpty()) ready.toFloat() / items.size else null
    val result = when {
        unknown == 0 -> "$ready of ${items.size} ready"
        notReady == 0 -> "$ready ready · $unknown unknown"
        else -> "$ready ready · $notReady not ready · $unknown unknown"
    }
    val tint = when {
        unknown > 0 || notReady > 0 && ready > 0 -> Amber
        notReady > 0 -> Red
        else -> Mint
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Raised),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp).semantics(mergeDescendants = true) {
                contentDescription = "Node readiness: $result"
                progress?.let { progressBarRangeInfo = ProgressBarRangeInfo(it, 0f..1f) }
            },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Node readiness", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(result, color = tint, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            progress?.let {
                CompactResourceMeter(
                    fraction = it,
                    color = tint,
                    trackColor = Raised,
                )
            }
        }
    }
}

@Composable
private fun KubernetesClusterOverviewSummary(
    fields: Map<String, String?>,
    onOpenNodes: () -> Unit,
    onOpenWorkloads: () -> Unit,
) {
    val nodeCount = fields["Nodes"]?.toLongOrNull()
    val readyNodeText = fields["Ready nodes"]
    val readyNodes = readyNodeText?.substringBefore('/')?.trim()?.toLongOrNull()
    val ratioNodeCount = readyNodeText?.substringAfter('/', "")?.trim()?.toLongOrNull()
    val totalNodes = nodeCount ?: ratioNodeCount
    val nodeProgress = if (readyNodes != null && totalNodes != null && totalNodes > 0 && readyNodes <= totalNodes) {
        readyNodes.toFloat() / totalNodes.toFloat()
    } else null
    val notReadyNodes = if (nodeProgress != null) (totalNodes!! - readyNodes!!).takeIf { it > 0 } else null

    val deploymentReadiness = fields["Deployment readiness"]?.split('/', limit = 2)
    val readyReplicas = deploymentReadiness?.getOrNull(0)?.trim()?.toLongOrNull()
    val desiredReplicas = deploymentReadiness?.getOrNull(1)?.trim()?.toLongOrNull()
    val deploymentProgress = if (
        readyReplicas != null && desiredReplicas != null && desiredReplicas > 0 && readyReplicas <= desiredReplicas
    ) readyReplicas.toFloat() / desiredReplicas.toFloat() else null
    val incompleteDeployments = fields["Deployments not fully ready"]?.toIntOrNull()
        ?: if (deploymentProgress != null && readyReplicas!! < desiredReplicas!!) 1 else 0

    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Raised),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Node readiness", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    val nodeValue = when {
                        nodeProgress != null -> "$readyNodes / $totalNodes ready"
                        nodeCount == 0L -> "No nodes"
                        else -> "Unavailable"
                    }
                    val nodeTint = when {
                        nodeProgress == null -> Muted
                        nodeProgress == 1f -> Mint
                        nodeProgress <= 0f -> Red
                        else -> Amber
                    }
                    Text(nodeValue, color = nodeTint, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                nodeProgress?.let { progress ->
                    CompactResourceMeter(
                        fraction = progress,
                        color = when {
                            progress >= 1f -> Mint
                            progress <= 0f -> Red
                            else -> Amber
                        },
                        trackColor = Raised,
                        description = "Node readiness: $readyNodes of $totalNodes Ready",
                    )
                }
            }
            notReadyNodes?.let { count ->
                KubernetesOverviewAlert(
                    message = "$count node${if (count == 1L) "" else "s"} not Ready",
                    destination = "Nodes",
                    tint = Red,
                    onClick = onOpenNodes,
                )
            }
            if (deploymentReadiness != null) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Deployment readiness", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        val deploymentValue = when {
                            deploymentProgress != null -> "$readyReplicas / $desiredReplicas replicas"
                            desiredReplicas == 0L -> "No replicas"
                            else -> "Unavailable"
                        }
                        val deploymentTint = when {
                            deploymentProgress == null -> Muted
                            deploymentProgress == 1f -> Mint
                            readyReplicas == 0L -> Red
                            else -> Amber
                        }
                        Text(deploymentValue, color = deploymentTint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    deploymentProgress?.let { progress ->
                        CompactResourceMeter(
                            fraction = progress,
                            color = when {
                                progress >= 1f -> Mint
                                progress <= 0f -> Red
                                else -> Amber
                            },
                            trackColor = Raised,
                            description = "Deployment readiness: $readyReplicas of $desiredReplicas replicas ready",
                        )
                    }
                }
            }
            if (incompleteDeployments > 0) {
                KubernetesOverviewAlert(
                    message = "$incompleteDeployments deployment${if (incompleteDeployments == 1) "" else "s"} not fully ready",
                    destination = "Workloads",
                    tint = if (readyReplicas == 0L) Red else Amber,
                    onClick = onOpenWorkloads,
                )
            }
            val metrics = listOf("Pods", "Namespaces", "Deployments").mapNotNull { label ->
                fields[label]?.takeIf(String::isNotBlank)?.let { label to it }
            }
            if (metrics.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Raised))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    metrics.forEach { (label, value) ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(label, color = Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(value, color = Paper, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    repeat((3 - metrics.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun KubernetesOverviewAlert(
    message: String,
    destination: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(tint.copy(alpha = .12f), RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = "$message. Open $destination"
                onClick(label = "Open $destination") {
                    onClick()
                    true
                }
            }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("!", color = tint, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(message, color = tint, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text("›", color = tint, fontSize = 20.sp)
    }
}

@Composable
private fun KubernetesNodeCard(
    item: FeatureItem,
    openEnabled: Boolean,
    onOpen: () -> Unit,
) {
    var detailsExpanded by remember(item.id) { mutableStateOf(false) }
    val roles = item.fields["Roles"]?.takeIf(String::isNotBlank)
    val internalIp = item.fields["Internal IP"]?.takeIf(String::isNotBlank)
    val subtitle = listOfNotNull(roles, internalIp).joinToString(" · ").ifBlank { item.subtitle.orEmpty() }
    val ready = item.status.equals("Ready", ignoreCase = true)
    val details = listOf(
        "Kubernetes version", "CPU allocatable", "CPU capacity", "Memory allocatable", "Memory capacity",
        "Ephemeral storage allocatable", "Ephemeral storage capacity", "Conditions", "Taints",
        "RBAC drain permission", "RBAC permission detail",
    ).mapNotNull { key -> item.fields[key]?.takeIf(String::isNotBlank)?.let { key to it } }
    val cardContent: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(item.title, color = Paper, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                StatusTag(if (ready) "Ready" else if (item.status.orEmpty().startsWith("NotReady", true)) "NotReady" else item.status ?: "Unknown")
                if (openEnabled) Text("›", color = Mint, fontSize = 23.sp, modifier = Modifier.padding(start = 7.dp))
            }
            KubernetesNodeCapacityMetric(
                label = "CPU for pods",
                allocatable = item.fields["CPU allocatable"],
                capacity = item.fields["CPU capacity"],
                fraction = item.fields["CPU allocatable fraction"]?.toFloatOrNull(),
            )
            KubernetesNodeCapacityMetric(
                label = "Memory for pods",
                allocatable = item.fields["Memory allocatable"],
                capacity = item.fields["Memory capacity"],
                fraction = item.fields["Memory allocatable fraction"]?.toFloatOrNull(),
            )
            item.fields["Pod capacity"]?.takeIf(String::isNotBlank)?.let { capacity ->
                Text("Max pods · $capacity", color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (details.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { detailsExpanded = !detailsExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Node details", color = Mint, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    ProxmoxChevron(detailsExpanded, Muted)
                }
                if (detailsExpanded) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Raised).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        details.forEach { (key, value) ->
                            if (key == "Conditions" || key == "Taints") {
                                KubernetesExpandableNodeDetail(key, value)
                            } else {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                    Text(key, color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    Text(value, color = Paper, fontSize = 11.sp, modifier = Modifier.weight(1.35f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (openEnabled) {
        Card(onClick = onOpen, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp), content = { cardContent() })
    } else {
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp), content = { cardContent() })
    }
}

@Composable
private fun KubernetesExpandableNodeDetail(label: String, value: String) {
    var expanded by remember(label, value) { mutableStateOf(false) }
    var overflows by remember(label, value) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = Muted, fontSize = 11.sp)
        Text(
            value,
            color = Paper,
            fontSize = 11.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
            onTextLayout = { overflows = it.hasVisualOverflow },
        )
        if (overflows || expanded) {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(if (expanded) "Show less" else "Show all", color = Mint, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun KubernetesObjectJsonPanel(json: String) {
    val clipboard = LocalClipboardManager.current
    val formattedJson = remember(json) {
        runCatching {
            Json { prettyPrint = true }.encodeToString(
                kotlinx.serialization.json.JsonElement.serializer(),
                Json.parseToJsonElement(json),
            )
        }.getOrElse { json }
    }
    var copied by remember(json) { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Object JSON", color = Paper, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Full object · read only", color = Muted, fontSize = 12.sp)
                }
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(formattedJson))
                        copied = true
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(if (copied) "Copied" else "Copy JSON", color = Mint)
                }
            }
            SelectionContainer {
                Text(
                    formattedJson,
                    color = Paper,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 420.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Raised)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun KubernetesNodeCapacityMetric(
    label: String,
    allocatable: String?,
    capacity: String?,
    fraction: Float?,
) {
    val safeFraction = fraction?.takeIf { it.isFinite() && it in 0f..1f }
    val hasValues = !allocatable.isNullOrBlank() && !capacity.isNullOrBlank()
    val percentage = safeFraction?.let { formatPercent(it.toDouble() * 100.0) }
    val value = when {
        !hasValues -> "Unavailable"
        percentage != null -> "$allocatable / $capacity · $percentage"
        else -> "$allocatable / $capacity"
    }
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = when {
                safeFraction != null && hasValues -> "$label: $allocatable of $capacity, $percentage of node capacity is allocatable to pods"
                hasValues -> "$label: $value allocatable of node capacity"
                else -> "$label unavailable"
            }
            safeFraction?.let { progressBarRangeInfo = ProgressBarRangeInfo(it, 0f..1f) }
        },
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(value, color = Paper, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (safeFraction != null) {
            CompactResourceMeter(
                fraction = safeFraction,
                color = Mint,
                trackColor = Raised,
            )
        }
    }
}

@Composable
private fun CompactResourceMeter(
    fraction: Float,
    color: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    val safeFraction = fraction.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: return
    val semanticsModifier = if (description == null) Modifier else Modifier.semantics {
        contentDescription = description
        progressBarRangeInfo = ProgressBarRangeInfo(safeFraction, 0f..1f)
    }
    Box(
        modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(5.dp)).background(trackColor)
            .then(semanticsModifier),
    ) {
        if (safeFraction > 0f) {
            Box(
                Modifier.fillMaxWidth(safeFraction).fillMaxHeight()
                    .clip(RoundedCornerShape(5.dp)).background(color),
            )
        }
    }
}

private data class ProxmoxOverviewStat(
    val label: String,
    val value: String,
    val progress: Float? = null,
    val progressDescription: String? = null,
    val progressTint: Color? = null,
)

@Composable
private fun ProxmoxOverviewResourceSummary(items: List<FeatureItem>, onOpenNodes: () -> Unit) {
    val guestItems = items.filter { it.fields["Inventory type"] == "guests" }
    val nodeItems = items.filter { it.fields["Inventory type"] == "nodes" }
    val nodeStates = nodeItems.map { it.status?.lowercase() }
    val allNodeStatusesKnown = nodeStates.isNotEmpty() && nodeStates.all { it == "online" || it == "offline" }
    val onlineNodes = nodeStates.count { it == "online" }
    val offlineNodes = nodeStates.count { it == "offline" }
    val nodeProgress = if (allNodeStatusesKnown) onlineNodes.toFloat() / nodeItems.size else null
    val nodeStat = when {
        nodeItems.isEmpty() -> ProxmoxOverviewStat("Nodes", "—")
        allNodeStatusesKnown -> ProxmoxOverviewStat(
            label = "Online nodes",
            value = "$onlineNodes / ${nodeItems.size}",
            progress = nodeProgress,
            progressDescription = if (onlineNodes == nodeItems.size) {
                "All ${nodeItems.size} nodes online"
            } else {
                "$onlineNodes of ${nodeItems.size} nodes online; ${nodeItems.size - onlineNodes} offline"
            },
            progressTint = when {
                onlineNodes == nodeItems.size -> ProxmoxGreen
                onlineNodes == 0 -> Red
                else -> Amber
            },
        )
        else -> ProxmoxOverviewStat("Nodes", nodeItems.size.toString())
    }
    val stats = listOf(
        ProxmoxOverviewStat("Guests", guestItems.size.toString()),
        nodeStat,
        ProxmoxOverviewStat("Storage", items.count { it.fields["Inventory section"] == "Storage" }.toString()),
        ProxmoxOverviewStat("Disks", items.count { it.fields["Inventory section"] == "Disks" }.toString()),
    )
    Card(
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(15.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
    ) {
        BoxWithConstraints {
            val rows = if (maxWidth < 350.dp || LocalDensity.current.fontScale > 1.2f) stats.chunked(2) else listOf(stats)
            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { stat ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(stat.label, color = ProxmoxMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(stat.value, color = ProxmoxText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                stat.progress?.let { progress ->
                                    ProxmoxUsageMeter(
                                        progress = progress,
                                        modifier = Modifier.fillMaxWidth(),
                                        usageDescription = stat.progressDescription,
                                        indicatorTint = stat.progressTint,
                                    )
                                }
                            }
                        }
                        if (row.size < 2) Spacer(Modifier.weight(1f))
                    }
                }
                if (offlineNodes > 0) {
                    val notice = "$offlineNodes node${if (offlineNodes == 1) "" else "s"} offline"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .background(Red.copy(alpha = .12f), RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClick = onOpenNodes)
                            .clearAndSetSemantics {
                                contentDescription = "$notice. Open Nodes"
                                onClick(label = "Open Nodes") {
                                    onOpenNodes()
                                    true
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("!", color = Red, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(notice, color = Red, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("›", color = Red, fontSize = 20.sp)
                    }
                }
                if (guestItems.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(ProxmoxBorder))
                    GuestStatusDistributionContent(guestItems, insideExistingPadding = true)
                }
            }
        }
    }
}

@Composable
private fun ProxmoxInventoryCard(
    featureId: String,
    item: FeatureItem,
    openEnabled: Boolean,
    onOpen: () -> Unit,
) {
    val cardModifier = if (openEnabled) {
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen)
    } else Modifier.fillMaxWidth()
    Card(
        modifier = cardModifier,
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(15.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
    ) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.title, color = ProxmoxText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val subtitle = when (featureId) {
                        "nodes" -> item.fields["CPU cores"]?.let { "$it cores" } ?: item.subtitle.orEmpty()
                        "storage" -> listOfNotNull(item.fields["Type"], item.fields["Content"]?.takeIf(String::isNotBlank)).joinToString(" · ")
                        else -> listOfNotNull(item.fields["Node"], item.fields["Type"]).joinToString(" · ")
                    }
                    if (subtitle.isNotBlank()) Text(subtitle, color = ProxmoxMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                item.status?.let { status ->
                    ProxmoxStatusPill(status, statusTint(status))
                    Spacer(Modifier.width(6.dp))
                }
                if (openEnabled) ProxmoxChevron(up = false, tint = ProxmoxAccent)
            }
            when (featureId) {
                "nodes" -> {
                    val cpu = item.fields["CPU usage"] ?: item.fields["CPU"]
                    val memoryUsed = parseByteValue(item.fields["Memory used"])
                    val memoryTotal = parseByteValue(item.fields["Memory total"])
                    val rootUsed = parseByteValue(item.fields["Root disk used"])
                    val rootTotal = parseByteValue(item.fields["Root disk total"])
                    ProxmoxInventoryMetricLine("CPU", cpu ?: "Unavailable", percentValue(cpu))
                    ProxmoxInventoryMetricLine("RAM", inventoryByteSummary(memoryUsed, memoryTotal), byteProgress(memoryUsed, memoryTotal))
                    ProxmoxInventoryMetricLine("Root storage", inventoryByteSummary(rootUsed, rootTotal), byteProgress(rootUsed, rootTotal))
                }
                "storage" -> {
                    val used = item.fields["Used bytes"]?.toLongOrNull()
                    val total = item.fields["Total bytes"]?.toLongOrNull()
                    val available = item.fields["Available bytes"]?.toLongOrNull()
                    val progress = byteProgress(used, total)
                    ProxmoxInventoryMetricLine("Used", inventoryByteSummary(used, total), progress)
                    Text(available?.let { "${formatBytes(it)} free" } ?: "Free space unavailable", color = ProxmoxMuted, fontSize = 12.sp)
                }
                "disks" -> {
                    val capacity = item.fields["Capacity"]?.takeIf(String::isNotBlank) ?: "Unavailable"
                    ProxmoxInventoryMetricLine(
                        "Capacity",
                        capacity,
                        progress = null,
                    )
                    val health = item.fields["Health"] ?: item.status ?: "Health unavailable"
                    val temperature = item.fields["Temperature"]?.takeIf(String::isNotBlank)
                    val wearSummary = item.fields["Wear"]?.takeIf(String::isNotBlank)?.let { wear ->
                        val indicator = if (
                            wear.equals("Unavailable", ignoreCase = true) ||
                            wear.equals("Unknown", ignoreCase = true) ||
                            wear.equals("N/A", ignoreCase = true) ||
                            wear == "-"
                        ) "n/a" else wear
                        "Wearout $indicator"
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val stackedStatus = maxWidth < 260.dp || LocalDensity.current.fontScale > 1.2f
                        if (stackedStatus) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ProxmoxHealthDot(health)
                                    Text(health, color = ProxmoxText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (temperature != null || wearSummary != null) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        temperature?.let { Text(it, color = ProxmoxMuted, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                        wearSummary?.let { Text(it, color = ProxmoxMuted, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                    }
                                }
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                ProxmoxHealthDot(health)
                                Text(health, color = ProxmoxText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.weight(1f))
                                temperature?.let { Text(it, color = ProxmoxMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                wearSummary?.let { Text(it, color = ProxmoxMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxmoxInventoryMetricLine(
    label: String,
    value: String,
    progress: Float?,
    usageDescription: String = "$label: $value",
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 310.dp || LocalDensity.current.fontScale > 1.2f
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label, color = ProxmoxMuted, fontSize = 12.sp, lineHeight = 16.sp)
                    Text(value, color = ProxmoxText, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = ProxmoxMuted, fontSize = 12.sp, lineHeight = 16.sp)
                    Spacer(Modifier.weight(1f))
                    Text(value, color = ProxmoxText, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        ProxmoxUsageMeter(progress, Modifier.fillMaxWidth(), usageDescription = usageDescription)
    }
}

private fun inventoryByteSummary(used: Long?, total: Long?): String = when {
    used != null && total != null -> formatBytePair(used, total)
    used != null -> formatBytes(used)
    total != null -> "${formatBytes(total)} capacity"
    else -> "Unavailable"
}

private fun statusTint(status: String): Color = when {
    status.equals("online", true) || status.equals("running", true) || status.equals("passed", true) || status.equals("ok", true) -> ProxmoxGreen
    status.contains("warn", true) || status.equals("stopped", true) -> Amber
    status.equals("offline", true) || status.contains("fail", true) || status.contains("error", true) -> Red
    else -> ProxmoxMuted
}

@Composable
private fun ProxmoxStatusPill(label: String, tint: Color) {
    Text(
        label.replaceFirstChar { it.uppercase() },
        color = tint,
        fontSize = 10.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.background(tint.copy(alpha = .12f), RoundedCornerShape(20.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun ProxmoxHealthDot(status: String?) {
    val tint = status?.let(::statusTint) ?: ProxmoxMuted
    Box(
        Modifier.size(8.dp).clip(CircleShape).background(tint)
            .semantics { contentDescription = status ?: "Disk health unavailable" },
    )
}

@Composable
private fun ProxmoxStorageUsagePanel(fields: Map<String, String?>) {
    val used = fields["Pool used bytes"]?.toLongOrNull()
    val total = fields["Pool total bytes"]?.toLongOrNull()
    val available = fields["Pool available bytes"]?.toLongOrNull()
    val progress = byteProgress(used, total)
    Card(
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(15.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("STORAGE", color = ProxmoxMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                fields["Pool status"]?.let { ProxmoxStatusPill(it, statusTint(it)) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${fields["Pool type"] ?: "Pool"} · ${fields["Item count"] ?: "0"} items", color = ProxmoxText, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(progress?.let { formatPercent(it * 100.0) } ?: "Unavailable", color = progress?.let(::metricColor) ?: ProxmoxMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            ProxmoxUsageMeter(progress, Modifier.fillMaxWidth(), usageDescription = "Storage used: ${inventoryByteSummary(used, total)}")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${used?.let(::formatBytes) ?: "Unavailable"} used", color = ProxmoxMuted, fontSize = 11.sp, maxLines = 1)
                Text("${available?.let(::formatBytes) ?: "Unavailable"} free", color = ProxmoxMuted, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ProxmoxDiskSummaryPanel(fields: Map<String, String?>) {
    val health = fields["Health"]?.takeIf(String::isNotBlank) ?: "Unavailable"
    val diskStats = listOf(
        "Capacity" to fields["Capacity"],
        "Type" to fields["Type"],
        "Temperature" to fields["Temperature"],
        "Wearout indicator" to fields["Wear"],
    )
    Card(
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(15.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("DISK", color = ProxmoxMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                ProxmoxStatusPill(health, statusTint(health))
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wideStats = maxWidth >= 340.dp && LocalDensity.current.fontScale <= 1.2f
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (wideStats) {
                        diskStats.chunked(2).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { (label, value) -> ProxmoxDiskStat(label, value, Modifier.weight(1f)) }
                            }
                        }
                    } else {
                        diskStats.forEach { (label, value) -> ProxmoxDiskStat(label, value, Modifier.fillMaxWidth()) }
                    }
                }
            }
            fields["Model"]?.takeIf(String::isNotBlank)?.let { Text(it, color = ProxmoxText, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            fields["Serial"]?.takeIf(String::isNotBlank)?.let { Text("Serial · $it", color = ProxmoxMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Text("Usage not reported · wear metric varies by drive.", color = ProxmoxMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun ProxmoxDiskStat(label: String, value: String?, modifier: Modifier = Modifier) {
    Column(modifier.background(ProxmoxBackground, RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = ProxmoxMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(value?.takeIf(String::isNotBlank) ?: "Unavailable", color = ProxmoxText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}


@Composable
private fun ProxmoxNodeGuestCard(
    item: FeatureItem,
    onOpen: () -> Unit,
) {
    val kind = item.id.substringBefore(':')
    val status = (item.fields["Status"] ?: item.status).orEmpty().lowercase()
    val running = status == "running"
    val memoryUsedText = item.fields["Memory usage"]?.takeUnless { it.startsWith("Unavailable", true) }
    val memoryTotalText = item.fields["Memory capacity"]
    val memoryUsed = parseByteValue(memoryUsedText)
    val memoryTotal = parseByteValue(memoryTotalText)
    val memoryProgress = if (running) byteProgress(memoryUsed, memoryTotal) else null
    val diskUsedText = item.fields["Disk usage"]?.takeUnless { it.startsWith("Unavailable", true) }
    val diskTotalText = item.fields["Disk capacity"]
    val diskUsed = parseByteValue(diskUsedText)
    val diskTotal = parseByteValue(diskTotalText)
    val diskProgress = if (running) byteProgress(diskUsed, diskTotal) else null
    val cpuText = item.fields["CPU usage"]?.takeIf(String::isNotBlank)?.takeUnless { it.startsWith("Unavailable", true) }
    val cpuValue = if (running) cpuText ?: "Unavailable" else "—"
    val cpuProgress = if (running) percentValue(cpuText) else null
    val ramValue = when {
        running && memoryUsed != null && memoryTotal != null -> formatBytePair(memoryUsed, memoryTotal)
        running -> memoryUsedText ?: "Unavailable"
        memoryTotal != null -> "${formatBytes(memoryTotal)} cap."
        else -> "—"
    }
    val diskValue = when {
        running && diskUsed != null && diskTotal != null -> formatBytePair(diskUsed, diskTotal)
        running -> diskUsedText ?: "Unavailable"
        diskTotal != null -> "${formatBytes(diskTotal)} cap."
        else -> "—"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(16.dp),
        onClick = onOpen,
    ) {
        BoxWithConstraints {
            val wideLayout = maxWidth >= 360.dp && LocalDensity.current.fontScale <= 1.2f
            val largeTextNarrowLayout = maxWidth < 360.dp && LocalDensity.current.fontScale > 1.2f
            val guestId = item.fields["Guest ID"] ?: item.id.substringAfterLast(':')
            val humanStatus = status.ifBlank { "unknown" }.replaceFirstChar { it.uppercase() }
            val kindLabel = if (kind == "lxc") "LXC" else "VM"
            val statusTint = when (status) {
                "running" -> ProxmoxGreen
                "paused" -> Amber
                "template" -> ProxmoxAccent
                else -> ProxmoxMuted
            }
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (wideLayout) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProxmoxGuestIdentity(
                            kind = kind,
                            kindLabel = kindLabel,
                            title = item.title,
                            id = guestId,
                            modifier = Modifier.weight(1.3f),
                        )
                        Column(
                            Modifier.weight(0.9f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(statusTint))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    humanStatus,
                                    color = statusTint,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                ProxmoxChevron(up = false, tint = ProxmoxAccent)
                            }
                            ProxmoxGuestListUsageLine("CPU", cpuValue, cpuProgress)
                            ProxmoxGuestListUsageLine("RAM", ramValue, memoryProgress)
                            ProxmoxGuestListUsageLine("Disk", diskValue, diskProgress)
                        }
                    }
                } else {
                    if (largeTextNarrowLayout) {
                        ProxmoxGuestIdentity(
                            kind = kind,
                            kindLabel = kindLabel,
                            title = item.title,
                            id = guestId,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.weight(1f))
                            Box(Modifier.size(7.dp).clip(CircleShape).background(statusTint))
                            Spacer(Modifier.width(6.dp))
                            Text(humanStatus, color = statusTint, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(4.dp))
                            ProxmoxChevron(up = false, tint = ProxmoxAccent)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            ProxmoxGuestIdentity(kind = kind, kindLabel = kindLabel, title = item.title, id = guestId, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.size(7.dp).clip(CircleShape).background(statusTint))
                            Spacer(Modifier.width(6.dp))
                            Text(humanStatus, color = statusTint, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(4.dp))
                            ProxmoxChevron(up = false, tint = ProxmoxAccent)
                        }
                    }
                    ProxmoxGuestListUsageLine("CPU", cpuValue, cpuProgress)
                    ProxmoxGuestListUsageLine("RAM", ramValue, memoryProgress)
                    ProxmoxGuestListUsageLine("Disk", diskValue, diskProgress)
                }
            }
        }
    }
}

@Composable
private fun ProxmoxGuestListUsageLine(label: String, value: String, progress: Float?) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = ProxmoxMuted, fontSize = 11.sp, lineHeight = 14.sp)
            Spacer(Modifier.weight(1f))
            Text(value, color = ProxmoxText, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ProxmoxUsageMeter(
            progress,
            Modifier.fillMaxWidth(),
            usageDescription = "$label usage: $value",
        )
    }
}

@Composable
private fun ProxmoxUsageMeter(
    progress: Float?,
    modifier: Modifier = Modifier,
    usageDescription: String? = null,
    indicatorTint: Color? = null,
) {
    if (progress != null) {
        Box(
            modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(5.dp)).background(ProxmoxRaised)
                .semantics {
                    usageDescription?.let { contentDescription = it }
                    progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                },
        ) {
            Box(
                Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight()
                    .clip(RoundedCornerShape(5.dp)).background(indicatorTint ?: metricColor(progress)),
            )
        }
    }
}

@Composable
private fun ProxmoxGuestIdentity(kind: String, kindLabel: String, title: String, id: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ProxmoxGuestGlyph(kind = kind, actionId = null, tint = ProxmoxGreen, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    color = ProxmoxText,
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    kindLabel,
                    color = ProxmoxMuted,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    maxLines = 1,
                    modifier = Modifier.background(ProxmoxRaised, RoundedCornerShape(12.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Text("ID: $id", color = ProxmoxMuted, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ProxmoxRamMeter(progress: Float?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("RAM", color = ProxmoxMuted, fontSize = 11.sp, lineHeight = 14.sp)
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier.width(44.dp).height(6.dp).clip(RoundedCornerShape(8.dp)).background(ProxmoxRaised)
                .semantics { contentDescription = progress?.let { "RAM used ${formatPercent(it * 100.0)}" } ?: "RAM usage unavailable" },
        ) {
            progress?.let {
                Box(Modifier.fillMaxWidth(it.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(ProxmoxGreen))
            }
        }
    }
}

@Composable
private fun ProxmoxGuestActionButton(action: ActionSpec, label: String, onClick: () -> Unit) {
    val iconTint = ProxmoxAccent
    val iconAction = action.id == "nav.terminal"
    Row(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(ProxmoxRaised)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = when (action.id) {
                "nav.terminal" -> if (label == "VNC") "Open VNC console" else "Open container console"
                else -> "$label virtual environment"
            } }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProxmoxGuestGlyph(kind = "", actionId = if (iconAction) "terminal" else action.id, tint = iconTint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = ProxmoxText, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun ProxmoxGuestGlyph(kind: String, actionId: String?, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        val line = Stroke(width = 2f * unit, cap = StrokeCap.Round)
        fun p(x: Float, y: Float) = Offset(x * unit, y * unit)
        when (actionId ?: kind) {
            "qemu" -> {
                drawRoundRect(tint, p(2f, 4f), Size(20f * unit, 13f * unit), androidx.compose.ui.geometry.CornerRadius(2f * unit), style = line)
                drawLine(tint, p(8f, 18f), p(16f, 18f), line.width, cap = StrokeCap.Round)
                drawLine(tint, p(12f, 17f), p(12f, 21f), line.width, cap = StrokeCap.Round)
                drawLine(tint, p(7f, 21f), p(17f, 21f), line.width, cap = StrokeCap.Round)
            }
            "lxc" -> {
                drawLine(tint, p(12f, 2f), p(22f, 8f), line.width)
                drawLine(tint, p(22f, 8f), p(12f, 14f), line.width)
                drawLine(tint, p(12f, 14f), p(2f, 8f), line.width)
                drawLine(tint, p(2f, 8f), p(12f, 2f), line.width)
                drawLine(tint, p(2f, 8f), p(2f, 18f), line.width)
                drawLine(tint, p(2f, 18f), p(12f, 23f), line.width)
                drawLine(tint, p(12f, 23f), p(22f, 18f), line.width)
                drawLine(tint, p(22f, 18f), p(22f, 8f), line.width)
                drawLine(tint, p(12f, 14f), p(12f, 23f), line.width)
            }
            "terminal" -> {
                drawRoundRect(tint, p(2f, 3f), Size(20f * unit, 18f * unit), androidx.compose.ui.geometry.CornerRadius(3f * unit), style = line)
                drawLine(tint, p(6f, 8f), p(9f, 11f), line.width, cap = StrokeCap.Round)
                drawLine(tint, p(9f, 11f), p(6f, 14f), line.width, cap = StrokeCap.Round)
                drawLine(tint, p(12f, 14f), p(17f, 14f), line.width, cap = StrokeCap.Round)
            }
            "guest.shutdown" -> {
                drawArc(tint, 40f, 280f, false, p(3f, 3f), Size(18f * unit, 18f * unit), style = line)
                drawLine(tint, p(12f, 2f), p(12f, 11f), line.width, cap = StrokeCap.Round)
            }
            "guest.reboot", "guest.start", "guest.resume" -> {
                drawArc(tint, 45f, 290f, false, p(3f, 3f), Size(18f * unit, 18f * unit), style = line)
                drawLine(tint, p(17f, 4f), p(21f, 4f), line.width, cap = StrokeCap.Round)
                drawLine(tint, p(21f, 4f), p(20f, 9f), line.width, cap = StrokeCap.Round)
            }
            "guest.stop" -> {
                drawCircle(tint, radius = 9f * unit, center = p(12f, 12f), style = line)
                drawRoundRect(tint, p(8f, 8f), Size(8f * unit, 8f * unit), androidx.compose.ui.geometry.CornerRadius(1f * unit))
            }
            else -> {
                drawRoundRect(tint, p(5f, 4f), Size(14f * unit, 12f * unit), androidx.compose.ui.geometry.CornerRadius(2f * unit), style = line)
                drawLine(tint, p(8f, 19f), p(16f, 19f), line.width, cap = StrokeCap.Round)
            }
        }
    }
}

private val PROXMOX_HISTORY_RANGE_OPTIONS = listOf(
    "hour" to "1H",
    "day" to "24H",
    "week" to "7D",
    "month" to "30D",
)

@Composable
private fun ProxmoxHistoryRangeSelector(selectedRange: String, onSelectRange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PROXMOX_HISTORY_RANGE_OPTIONS.forEach { (range, label) ->
            val selected = selectedRange == range
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (selected) ProxmoxAccent.copy(alpha = .16f) else ProxmoxRaised.copy(alpha = .75f))
                    .clickable(role = Role.Button) { onSelectRange(range) }
                    .semantics {
                        contentDescription = if (selected) "$label selected" else "Show $label resource history"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (selected) ProxmoxAccent else ProxmoxMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ProxmoxHistoryCharts(
    items: List<FeatureItem>,
    unavailableRanges: Set<String>,
    selectedRange: String,
    onSelectRange: (String) -> Unit,
) {
    val selectedRangeLabel = PROXMOX_HISTORY_RANGE_OPTIONS.firstOrNull { it.first == selectedRange }?.second ?: selectedRange
    val samples = items.filter { it.fields["Range"] == selectedRange }
        .sortedBy { it.fields["Time"]?.toLongOrNull() ?: Long.MAX_VALUE }
    val cpu = proxmoxHistorySeries(samples, "CPU fraction") {
        it.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)
    }
    val memory = proxmoxHistorySeries(samples, "Memory bytes") {
        it.toFloatOrNull()?.takeIf { value -> value.isFinite() && value >= 0f }
    }
    val networkIn = proxmoxHistorySeries(samples, "Network in bytes/sec") {
        it.toFloatOrNull()?.takeIf { value -> value.isFinite() && value >= 0f }
    }
    val networkOut = proxmoxHistorySeries(samples, "Network out bytes/sec") {
        it.toFloatOrNull()?.takeIf { value -> value.isFinite() && value >= 0f }
    }
    val hasChartData = listOf(cpu, memory, networkIn, networkOut)
        .any { series -> series.any { it.value != null } }
    val timeAxisIndex = listOf(cpu, memory, networkIn, networkOut)
        .indexOfLast { series -> series.any { it.value != null } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ProxmoxHistoryRangeSelector(selectedRange, onSelectRange)
        Card(
            colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
            shape = RoundedCornerShape(13.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                when {
                    samples.isEmpty() && selectedRange in unavailableRanges -> Text(
                        "History unavailable. Check access and refresh.",
                        color = ProxmoxMuted,
                        fontSize = 12.sp,
                    )
                    samples.isEmpty() -> Text(
                        "No samples for $selectedRangeLabel.",
                        color = ProxmoxMuted,
                        fontSize = 12.sp,
                    )
                    !hasChartData -> Text(
                        "No usable data in ${samples.size} samples.",
                        color = ProxmoxMuted,
                        fontSize = 12.sp,
                    )
                    else -> {
                        if (cpu.any { it.value != null }) HistorySeries("CPU", cpu, ProxmoxGreen, percent = true, showTimeLabels = timeAxisIndex == 0) { formatPercent(it * 100.0) }
                        if (memory.any { it.value != null }) HistorySeries("RAM", memory, ProxmoxAccent, showTimeLabels = timeAxisIndex == 1) { formatBytes(it.toLong()) }
                        if (networkIn.any { it.value != null }) HistorySeries("Network RX", networkIn, ProxmoxGreen, showTimeLabels = timeAxisIndex == 2) { formatTrafficRate(it.toDouble()) }
                        if (networkOut.any { it.value != null }) HistorySeries("Network TX", networkOut, ProxmoxAccent, showTimeLabels = timeAxisIndex == 3) { formatTrafficRate(it.toDouble()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxmoxGuestControls(
    item: FeatureItem,
    primaryActions: List<ActionSpec>,
    consoleAction: ActionSpec?,
    moreActions: List<ActionSpec>,
    readOnly: Boolean,
    onAction: (ActionSpec) -> Unit,
) {
    val kind = item.id.substringBefore(':')
    val node = item.id.split(':').getOrNull(1).orEmpty()
    val guestId = item.fields["Guest ID"] ?: item.id.substringAfterLast(':')
    val status = item.status.orEmpty().replaceFirstChar { it.uppercase() }
    var moreExpanded by remember(item.id) { mutableStateOf(false) }
    Card(
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(15.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (item.status == "running") ProxmoxGreen else ProxmoxMuted))
                Spacer(Modifier.width(8.dp))
                Text(status.ifBlank { "Unknown" }, color = ProxmoxText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                "${if (kind == "qemu") "VM" else "LXC"} $guestId · $node",
                color = ProxmoxMuted,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (primaryActions.isNotEmpty() || moreActions.isNotEmpty()) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val compactActions = maxWidth < 340.dp
                    if (compactActions) {
                        val actionRows = primaryActions.chunked(2)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            actionRows.forEachIndexed { index, rowActions ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    rowActions.forEach { action ->
                                        ProxmoxGuestStateActionButton(action, readOnly, Modifier.weight(1f)) { onAction(action) }
                                    }
                                    if (rowActions.size == 1) {
                                        if (index == actionRows.lastIndex && moreActions.isNotEmpty()) {
                                            ProxmoxGuestMoreActionsMenu(
                                                actions = moreActions,
                                                readOnly = readOnly,
                                                expanded = moreExpanded,
                                                onExpandedChange = { moreExpanded = it },
                                                onAction = onAction,
                                                modifier = Modifier.weight(1f),
                                            )
                                        } else Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                            if (moreActions.isNotEmpty() && primaryActions.size % 2 == 0) {
                                ProxmoxGuestMoreActionsMenu(
                                    actions = moreActions,
                                    readOnly = readOnly,
                                    expanded = moreExpanded,
                                    onExpandedChange = { moreExpanded = it },
                                    onAction = onAction,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            primaryActions.forEach { action ->
                                ProxmoxGuestStateActionButton(action, readOnly, Modifier.weight(1f)) { onAction(action) }
                            }
                            if (moreActions.isNotEmpty()) {
                                ProxmoxGuestMoreActionsMenu(
                                    actions = moreActions,
                                    readOnly = readOnly,
                                    expanded = moreExpanded,
                                    onExpandedChange = { moreExpanded = it },
                                    onAction = onAction,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
            if (consoleAction != null) {
                OutlinedButton(
                    onClick = { onAction(consoleAction) },
                    enabled = !readOnly,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, if (readOnly) ProxmoxMuted else ProxmoxAccent),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = ProxmoxAccent.copy(alpha = .12f),
                        contentColor = if (readOnly) ProxmoxMuted else ProxmoxAccent,
                    ),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        ProxmoxGuestGlyph("", "terminal", if (readOnly) ProxmoxMuted else ProxmoxAccent, Modifier.size(16.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(if (kind == "qemu") "Open console" else "Open terminal", fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxmoxGuestStateActionButton(
    action: ActionSpec,
    readOnly: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val actionTint = when (action.id) {
        "guest.shutdown" -> ProxmoxAccent
        "guest.stop" -> Red
        else -> ProxmoxGreen
    }.let { if (readOnly) ProxmoxMuted else it }
    OutlinedButton(
        onClick = onClick,
        enabled = !readOnly,
        modifier = modifier.heightIn(min = 56.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 6.dp),
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, actionTint),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = actionTint.copy(alpha = if (action.id == "guest.shutdown") .12f else .06f),
            contentColor = actionTint,
        ),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ProxmoxGuestGlyph("", action.id, actionTint, Modifier.size(18.dp))
            Text(
                when (action.id) {
                    "guest.shutdown" -> "Shutdown"
                    "guest.stop" -> "Stop"
                    else -> action.label
                },
                color = actionTint,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ProxmoxDownChevron(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        val line = Stroke(width = 2.4f * unit, cap = StrokeCap.Round)
        drawLine(tint, Offset(6f * unit, 9f * unit), Offset(12f * unit, 15f * unit), line.width, cap = StrokeCap.Round)
        drawLine(tint, Offset(12f * unit, 15f * unit), Offset(18f * unit, 9f * unit), line.width, cap = StrokeCap.Round)
    }
}

@Composable
private fun ProxmoxGuestMoreActionsMenu(
    actions: List<ActionSpec>,
    readOnly: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onAction: (ActionSpec) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        OutlinedButton(
            onClick = { onExpandedChange(true) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 3.dp, vertical = 6.dp),
            shape = RoundedCornerShape(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                ProxmoxDownChevron(ProxmoxMuted, Modifier.size(18.dp))
                Text("More", color = ProxmoxText, fontSize = 11.sp)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { onExpandedChange(false) }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.label, color = if (action.destructive) Red else Paper) },
                    enabled = !readOnly,
                    onClick = { onExpandedChange(false); onAction(action) },
                )
            }
        }
    }
}

@Composable
private fun ProxmoxGuestUsagePanel(
    fields: Map<String, String?>,
    historyItems: List<FeatureItem>,
    unavailableHistoryRanges: Set<String>,
    selectedRange: String,
    onSelectRange: (String) -> Unit,
) {
    var historyExpanded by remember(fields["Node"], fields["Guest ID"]) { mutableStateOf(true) }
    val cpuValue = fields["CPU usage"]?.takeIf { it.isNotBlank() && !it.startsWith("Unavailable", true) }
    val guestStatus = fields["Status"].orEmpty().lowercase()
    val memoryUsed = parseByteValue(fields["Memory usage"])
    val memoryTotal = parseByteValue(fields["Memory capacity"])
    val diskUsed = parseByteValue(fields["Disk usage"])
    val diskTotal = parseByteValue(fields["Disk capacity"])
    val rangeHistory = historyItems.filter { it.fields["Range"] == selectedRange }
        .sortedBy { it.fields["Time"]?.toLongOrNull() ?: Long.MAX_VALUE }
    val cpuSeries = proxmoxHistorySeries(rangeHistory, "CPU fraction") {
        it.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)
    }
    val memorySeries = proxmoxHistorySeries(rangeHistory, "Memory bytes") {
        it.toFloatOrNull()?.takeIf { value -> value.isFinite() && value >= 0f }
    }
    val networkInSeries = proxmoxHistorySeries(rangeHistory, "Network in bytes/sec") {
        it.toFloatOrNull()?.takeIf { value -> value.isFinite() && value >= 0f }
    }
    val networkOutSeries = proxmoxHistorySeries(rangeHistory, "Network out bytes/sec") {
        it.toFloatOrNull()?.takeIf { value -> value.isFinite() && value >= 0f }
    }
    val historyPreviewMetrics = listOfNotNull(
        proxmoxHistoryPreviewMetric("CPU", cpuSeries, ProxmoxAccent, percent = true),
        proxmoxHistoryPreviewMetric("RAM", memorySeries, ProxmoxGreen),
    )
    val historySeries = listOf(cpuSeries, memorySeries, networkInSeries, networkOutSeries)
    val hasHistory = historySeries.any { series -> series.any { it.value != null } }
    val timeAxisIndex = historySeries.indexOfLast { series -> series.any { it.value != null } }
    val received = fields["Network received total"]?.takeUnless { it.startsWith("Unavailable", true) }
    val sent = fields["Network sent total"]?.takeUnless { it.startsWith("Unavailable", true) }
    val cpuProgress = if (guestStatus == "running") cpuValue?.let(::percentValue) else null
    val cpuCount = fields["cores"]?.toLongOrNull()?.let { cores ->
        (cores * (fields["sockets"]?.toLongOrNull() ?: 1L)).takeIf { it > 0L }
    }
    val cpuCapacity = cpuCount?.let { "$it cores" }
        ?: fields["Assigned CPU"]?.substringAfterLast("·")?.trim()?.takeIf(String::isNotBlank)
    val cpuSummary = if (guestStatus == "running") cpuValue ?: "Unavailable" else "—"
    val memorySummary = when {
        guestStatus == "running" && memoryUsed != null && memoryTotal != null -> formatBytePair(memoryUsed, memoryTotal)
        guestStatus == "running" && memoryUsed != null -> formatBytes(memoryUsed)
        memoryTotal != null -> "${formatBytes(memoryTotal)} cap."
        else -> "—"
    }
    val storageSummary = when {
        guestStatus == "running" && diskUsed != null && diskTotal != null -> formatBytePair(diskUsed, diskTotal)
        guestStatus == "running" && diskUsed != null -> formatBytes(diskUsed)
        diskTotal != null -> "${formatBytes(diskTotal)} cap."
        else -> "—"
    }
    val networkSummary = when {
        guestStatus != "running" -> "—"
        received != null || sent != null -> "RX ${received ?: "—"}"
        else -> "Unavailable"
    }
    val networkDetail = when {
        guestStatus != "running" -> null
        received != null || sent != null -> "TX ${sent ?: "—"} · totals"
        else -> null
    }
    val rangeLabel = listOf("hour" to "1h", "day" to "24h", "week" to "7d", "month" to "30d")
        .firstOrNull { it.first == selectedRange }?.second ?: selectedRange

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
            shape = RoundedCornerShape(15.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
        ) {
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("USAGE", color = ProxmoxMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.sp)
                BoxWithConstraints {
                    val singleColumn = maxWidth < 300.dp || LocalDensity.current.fontScale > 1.2f
                    val tiles = listOf<@Composable () -> Unit>(
                        {
                            ProxmoxGuestUsageTile("CPU", cpuSummary, cpuCapacity, cpuProgress)
                        },
                        {
                            ProxmoxGuestUsageTile(
                                "RAM",
                                memorySummary,
                                when {
                                    guestStatus != "running" -> null
                                    memoryUsed != null && memoryTotal != null -> byteProgress(memoryUsed, memoryTotal)
                                        ?.let { "${formatPercent(it * 100.0)} used" }
                                    else -> null
                                },
                                if (guestStatus == "running") byteProgress(memoryUsed, memoryTotal) else null,
                            )
                        },
                        {
                            ProxmoxGuestUsageTile(
                                "Storage",
                                storageSummary,
                                when {
                                    guestStatus != "running" -> null
                                    diskUsed != null && diskTotal != null -> byteProgress(diskUsed, diskTotal)
                                        ?.let { "${formatPercent(it * 100.0)} used" }
                                    else -> null
                                },
                                if (guestStatus == "running") byteProgress(diskUsed, diskTotal) else null,
                            )
                        },
                        {
                            ProxmoxGuestUsageTile("Network", networkSummary, networkDetail, null)
                        },
                    )
                    if (singleColumn) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            tiles.forEach { tile -> tile() }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            tiles.chunked(2).forEach { rowTiles ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    rowTiles.forEach { tile -> Box(Modifier.weight(1f)) { tile() } }
                                }
                            }
                        }
                    }
                }
            }
        }

        val historyDetail = when {
            hasHistory -> rangeLabel
            rangeHistory.isNotEmpty() -> "No usable data"
            selectedRange in unavailableHistoryRanges -> "Unavailable"
            else -> "No data"
        }
        ExpandableSectionRow("History", historyDetail, historyExpanded) {
            historyExpanded = !historyExpanded
        }
        if (!historyExpanded && historyPreviewMetrics.isNotEmpty()) {
            ProxmoxHistoryPreview(historyPreviewMetrics)
        }
        if (historyExpanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ProxmoxHistoryRangeSelector(selectedRange, onSelectRange)
                when {
                    rangeHistory.isEmpty() && selectedRange in unavailableHistoryRanges -> Text(
                        "History unavailable. Check access and refresh.",
                        color = ProxmoxMuted,
                        fontSize = 12.sp,
                    )
                    rangeHistory.isEmpty() -> Text("No samples for $rangeLabel.", color = ProxmoxMuted, fontSize = 12.sp)
                    !hasHistory -> Text("No usable data in ${rangeHistory.size} samples.", color = ProxmoxMuted, fontSize = 12.sp)
                    else -> Card(
                        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
                        shape = RoundedCornerShape(13.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (cpuSeries.any { it.value != null }) HistorySeries("CPU", cpuSeries, ProxmoxAccent, percent = true, showTimeLabels = timeAxisIndex == 0) { formatPercent(it * 100.0) }
                            if (memorySeries.any { it.value != null }) HistorySeries("RAM", memorySeries, ProxmoxGreen, showTimeLabels = timeAxisIndex == 1) { formatBytes(it.toLong()) }
                            if (networkInSeries.any { it.value != null }) HistorySeries("Network RX", networkInSeries, ProxmoxAccent, showTimeLabels = timeAxisIndex == 2) { formatTrafficRate(it.toDouble()) }
                            if (networkOutSeries.any { it.value != null }) HistorySeries("Network TX", networkOutSeries, ProxmoxGreen, showTimeLabels = timeAxisIndex == 3) { formatTrafficRate(it.toDouble()) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxmoxGuestUsageTile(
    label: String,
    value: String,
    detail: String?,
    progress: Float?,
) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 84.dp).clip(RoundedCornerShape(11.dp))
            .background(ProxmoxRaised.copy(alpha = .58f)).padding(horizontal = 10.dp, vertical = 9.dp)
            .clearAndSetSemantics {
                contentDescription = listOfNotNull(label, value, detail).joinToString(", ")
                progress?.let { current ->
                    progressBarRangeInfo = ProgressBarRangeInfo(current, 0f..1f)
                }
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = ProxmoxMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = ProxmoxText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (progress != null) {
            ProxmoxUsageMeter(progress, Modifier.fillMaxWidth())
        }
        detail?.let {
            Text(it, color = ProxmoxMuted, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ProxmoxGuestHardwareSection(
    fields: Map<String, String?>,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle),
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(15.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                ProxmoxChevron(up = expanded, tint = ProxmoxMuted)
                Spacer(Modifier.width(8.dp))
                Text("HARDWARE", color = ProxmoxMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
            }
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                fields.forEach { (key, value) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                        Text(key, color = ProxmoxMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(
                            value ?: "Unavailable",
                            color = ProxmoxText,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1.35f),
                            maxLines = if (key in setOf("Attached disks", "Unused disks", "Network devices")) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxmoxGuestSectionRow(title: String, badge: String?, onClick: () -> Unit) {
    val visibleBadge = badge?.takeIf(String::isNotBlank)
    val accessibilityLabel = buildString {
        append(title.lowercase().replaceFirstChar { it.uppercase() })
        visibleBadge?.let { append(if (it.toIntOrNull() != null) ", $it items" else ", $it") }
        append(". Open section")
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open ${title.lowercase()}", onClick = onClick)
            .semantics { contentDescription = accessibilityLabel },
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(13.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProxmoxChevron(up = false, tint = ProxmoxMuted)
            Spacer(Modifier.width(8.dp))
            Text(
                title,
                color = ProxmoxMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                letterSpacing = 1.sp,
                modifier = Modifier.weight(1f),
            )
            visibleBadge?.let { value ->
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (value.equals("on", ignoreCase = true)) ProxmoxGreen.copy(alpha = .14f) else ProxmoxRaised)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        value,
                        color = if (value.equals("on", ignoreCase = true)) ProxmoxGreen else ProxmoxMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}

private data class ProxmoxHistoryPoint(val timestamp: Long?, val value: Float?)

private data class ProxmoxHistoryPreviewMetric(
    val label: String,
    val values: List<ProxmoxHistoryPoint>,
    val color: Color,
    val latestLabel: String,
    val lastObservedLabel: String?,
)

private fun proxmoxHistoryPreviewMetric(
    label: String,
    values: List<ProxmoxHistoryPoint>,
    color: Color,
    percent: Boolean = false,
): ProxmoxHistoryPreviewMetric? {
    val latestPoint = values.lastOrNull()
    val latest = latestPoint?.value
    val lastObserved = values.lastOrNull { it.value != null }
    if (latest == null && lastObserved == null) return null
    val format = { value: Float -> if (percent) formatPercent(value * 100.0) else formatBytes(value.toLong()) }
    val lastObservedTime = historyObservationAge(latestPoint, lastObserved)
    return ProxmoxHistoryPreviewMetric(
        label = label,
        values = values,
        color = color,
        latestLabel = latest?.let(format) ?: "Unavailable",
        lastObservedLabel = if (latest == null) {
            lastObserved?.value?.let { value ->
                "Last observed ${format(value)}" + lastObservedTime?.let { " · $it" }.orEmpty()
            }
        } else null,
    )
}

private fun proxmoxHistoryPreviewMetrics(
    items: List<FeatureItem>,
    selectedRange: String,
): List<ProxmoxHistoryPreviewMetric> {
    val samples = items.filter { it.fields["Range"] == selectedRange }
        .sortedBy { it.fields["Time"]?.toLongOrNull() ?: Long.MAX_VALUE }
    val cpu = proxmoxHistorySeries(samples, "CPU fraction") {
        it.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)
    }
    val memory = proxmoxHistorySeries(samples, "Memory bytes") {
        it.toFloatOrNull()?.takeIf { value -> value.isFinite() && value >= 0f }
    }
    return listOfNotNull(
        proxmoxHistoryPreviewMetric("CPU", cpu, ProxmoxAccent, percent = true),
        proxmoxHistoryPreviewMetric("RAM", memory, ProxmoxGreen),
    )
}

private fun proxmoxHistoryHasUsableMetrics(samples: List<FeatureItem>): Boolean {
    fun hasValue(field: String, isUsable: (Float) -> Boolean): Boolean = samples.any { sample ->
        sample.fields["Time"]?.toLongOrNull() != null &&
            sample.fields[field]?.toFloatOrNull()?.let(isUsable) == true
    }
    return hasValue("CPU fraction", Float::isFinite) ||
        hasValue("Memory bytes") { it.isFinite() && it >= 0f } ||
        hasValue("Network in bytes/sec") { it.isFinite() && it >= 0f } ||
        hasValue("Network out bytes/sec") { it.isFinite() && it >= 0f }
}

@Composable
private fun ProxmoxHistoryPreview(metrics: List<ProxmoxHistoryPreviewMetric>) {
    if (metrics.isEmpty()) return
    Card(
        colors = CardDefaults.cardColors(containerColor = ProxmoxCard),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ProxmoxBorder),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            metrics.forEach { metric ->
                Column(
                    Modifier.weight(1f).semantics(mergeDescendants = true) {
                        contentDescription = buildString {
                            append("${metric.label} trend. ")
                            if (metric.lastObservedLabel == null) append("Latest ${metric.latestLabel}.")
                            else append("Latest interval unavailable. ${metric.lastObservedLabel}.")
                        }
                    },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(metric.label, color = ProxmoxMuted, fontSize = 10.sp, maxLines = 1)
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (metric.lastObservedLabel == null) metric.latestLabel else "Unavailable",
                            color = ProxmoxText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    metric.lastObservedLabel?.let { lastObserved ->
                        Text(lastObserved, color = ProxmoxMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Canvas(Modifier.fillMaxWidth().height(22.dp)) {
                        val numericValues = metric.values.mapNotNull { it.value }
                        val maximum = numericValues.maxOrNull()?.coerceAtLeast(1f) ?: 1f
                        val firstTime = metric.values.mapNotNull { it.timestamp }.minOrNull()
                        val lastTime = metric.values.mapNotNull { it.timestamp }.maxOrNull()
                        val pointRadius = 2.dp.toPx()
                        val plotTop = pointRadius
                        val plotBottom = size.height - pointRadius
                        val plotHeight = (plotBottom - plotTop).coerceAtLeast(0f)
                        var previous: Offset? = null
                        metric.values.forEachIndexed { index, point ->
                            val value = point.value
                            if (value == null) {
                                previous = null
                                return@forEachIndexed
                            }
                            val x = historyPointX(point.timestamp, index, metric.values.size, firstTime, lastTime, size.width, pointRadius)
                            val y = plotBottom - (value / maximum * plotHeight).coerceIn(0f, plotHeight)
                            val current = Offset(x, y)
                            previous?.let { drawLine(metric.color.copy(alpha = .8f), it, current, strokeWidth = 1.8.dp.toPx()) }
                            drawCircle(metric.color, radius = 2.dp.toPx(), center = current)
                            previous = current
                        }
                    }
                }
            }
        }
    }
}

private fun proxmoxHistorySeries(
    samples: List<FeatureItem>,
    field: String,
    parse: (String) -> Float?,
): List<ProxmoxHistoryPoint> {
    val intervals = samples.mapNotNull { it.fields["Time"]?.toLongOrNull() }
        .zipWithNext { previous, current -> current - previous }
        .filter { it > 0L }
        .sorted()
    val expectedInterval = intervals.getOrNull(intervals.size / 2)
    val values = mutableListOf<ProxmoxHistoryPoint>()
    var previousTime: Long? = null
    samples.forEach { sample ->
        val time = sample.fields["Time"]?.toLongOrNull()
        if (time == null) {
            values += ProxmoxHistoryPoint(null, null)
            previousTime = null
            return@forEach
        }
        val gap = previousTime?.let { time - it }
        if (expectedInterval != null && gap != null && gap > expectedInterval + expectedInterval / 2) {
            values += ProxmoxHistoryPoint(previousTime + gap / 2L, null)
        }
        values += ProxmoxHistoryPoint(time, sample.fields[field]?.let(parse))
        previousTime = time
    }
    return values
}

private fun historyPointX(
    timestamp: Long?,
    index: Int,
    count: Int,
    firstTimestamp: Long?,
    lastTimestamp: Long?,
    width: Float,
    inset: Float = 0f,
): Float {
    val plotLeft = inset.coerceIn(0f, width / 2f)
    val plotWidth = (width - plotLeft * 2f).coerceAtLeast(0f)
    val span = if (firstTimestamp != null && lastTimestamp != null) lastTimestamp - firstTimestamp else 0L
    if (timestamp != null && span > 0L && firstTimestamp != null) {
        return plotLeft + (plotWidth * ((timestamp - firstTimestamp).toDouble() / span.toDouble()).toFloat()).coerceIn(0f, plotWidth)
    }
    return if (count <= 1) width / 2f else plotLeft + plotWidth * index / (count - 1)
}

private fun historyObservationAge(
    latestPoint: ProxmoxHistoryPoint?,
    lastObservedPoint: ProxmoxHistoryPoint?,
): String? {
    val latestTime = latestPoint?.timestamp ?: return null
    val observedTime = lastObservedPoint?.timestamp ?: return null
    val elapsed = latestTime - observedTime
    return if (elapsed > 0L) "${formatHistoryDuration(elapsed)} before latest interval" else null
}

@Composable
private fun HistorySeries(
    label: String,
    values: List<ProxmoxHistoryPoint>,
    color: Color,
    percent: Boolean = false,
    compact: Boolean = false,
    showTimeLabels: Boolean = true,
    modifier: Modifier = Modifier,
    valueFormatter: (Float) -> String = { value -> if (percent) formatPercent(value * 100.0) else value.toString() },
) {
    val availableValues = values.mapNotNull { it.value }
    val latestPoint = values.lastOrNull()
    val latest = latestPoint?.value
    val lastObservedPoint = values.lastOrNull { it.value != null }
    val lastObserved = lastObservedPoint?.value
    val lastObservedTime = historyObservationAge(latestPoint, lastObservedPoint)
    val peak = availableValues.maxOrNull()
    val chartMaximum = if (percent) 1f else availableValues.maxOrNull()?.coerceAtLeast(1f) ?: 1f
    val scaleLabel = if (percent) "0–100%" else "0–${valueFormatter(chartMaximum)}"
    val firstTimestamp = values.mapNotNull { it.timestamp }.minOrNull()
    val lastTimestamp = values.mapNotNull { it.timestamp }.maxOrNull()
    val timeSpan = if (firstTimestamp != null && lastTimestamp != null) lastTimestamp - firstTimestamp else 0L
    val leadingTimeLabel = if (timeSpan > 0L) {
        "${formatHistoryDuration(timeSpan)} ago"
    } else if (latest == null) {
        "Last observed"
    } else {
        "Latest"
    }
    val midpointTimeLabel = if (timeSpan > 0L) "${formatHistoryDuration(timeSpan / 2L)} ago" else ""
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Muted, fontSize = if (compact) 11.sp else 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
            Text(scaleLabel, color = Muted.copy(alpha = .8f), fontSize = 11.sp, maxLines = 1)
        }
        Text(
            when {
                latest != null && peak != null -> "${valueFormatter(latest)} latest · ${valueFormatter(peak)} peak"
                latest == null && lastObserved != null -> "Latest interval unavailable"
                latest == null -> "Latest interval unavailable · no observed values"
                else -> "No values"
            },
            color = ProxmoxText,
            fontSize = if (compact) 11.sp else 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (latest == null && lastObserved != null) {
            Text(
                "Last observed ${valueFormatter(lastObserved)}" + lastObservedTime?.let { " · $it" }.orEmpty() +
                    peak?.let { " · ${valueFormatter(it)} peak" }.orEmpty(),
                color = Muted,
                fontSize = if (compact) 10.sp else 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Canvas(
            Modifier.fillMaxWidth().height(if (compact) 14.dp else 46.dp).semantics {
                contentDescription = if (latest != null && peak != null) {
                    "$label trend from $leadingTimeLabel through latest sample. Latest ${valueFormatter(latest)}; peak ${valueFormatter(peak)}; $scaleLabel."
                } else if (latest == null && lastObserved != null) {
                    val observedDescription = lastObservedTime?.let { " $it" }.orEmpty()
                    "$label trend. Latest interval unavailable. Last observed ${valueFormatter(lastObserved)}$observedDescription; peak ${peak?.let(valueFormatter) ?: "unavailable"}; $scaleLabel."
                } else "$label trend has no values."
            },
        ) {
            val pointRadius = (if (compact) 1.8.dp else 3.dp).toPx()
            val plotTop = pointRadius
            val bottom = size.height - pointRadius
            val plotHeight = (bottom - plotTop).coerceAtLeast(0f)
            for (step in 1..2) {
                val y = plotTop + plotHeight * step / 3f
                drawLine(Muted.copy(alpha = .18f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
            drawLine(Muted.copy(alpha = .35f), Offset(0f, bottom), Offset(size.width, bottom), strokeWidth = 1.dp.toPx())
            var previous: Offset? = null
            values.forEachIndexed { index, point ->
                val value = point.value
                if (value == null) {
                    previous = null
                    return@forEachIndexed
                }
                val x = historyPointX(point.timestamp, index, values.size, firstTimestamp, lastTimestamp, size.width, pointRadius)
                val y = bottom - (value / chartMaximum * plotHeight).coerceIn(0f, plotHeight)
                val current = Offset(x, y)
                previous?.let { drawLine(color, it, current, strokeWidth = (if (compact) 1.5.dp else 2.dp).toPx()) }
                drawCircle(color, radius = pointRadius, center = Offset(x, y))
                previous = current
            }
        }
        if (showTimeLabels) {
            Row {
                Text(leadingTimeLabel, color = Muted, fontSize = 11.sp, maxLines = 1)
                Spacer(Modifier.weight(1f))
                if (midpointTimeLabel.isNotBlank()) {
                    Text(midpointTimeLabel, color = Muted, fontSize = 11.sp, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                }
                Text(if (latest == null) "Unavailable" else "Latest", color = Muted, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

private fun formatHistoryDuration(seconds: Long): String = when {
    seconds < 60L -> "${seconds.coerceAtLeast(1L)}s"
    seconds < 3_600L -> "${seconds / 60L}m"
    seconds < 86_400L -> "${seconds / 3_600L}h"
    else -> "${seconds / 86_400L}d"
}

@Composable
private fun CloudflareZeroTrustDashboard(
    items: List<FeatureItem>,
    onOpenFeature: (FeatureItem) -> Unit,
) {
    val groups = listOf(
        Triple("Protect apps", Mint, setOf("access-apps", "access-policies", "access-groups")),
        Triple("People & sign-in", Color(0xFF67B8FF), setOf("identity-providers", "access-users", "access-logs", "access-jit-requests", "service-tokens", "access-management", "organization")),
        Triple("Devices", Color(0xFFCE93D8), setOf("device-management")),
        Triple("Network", Amber, setOf("gateway-policies", "gateway-lists", "gateway-management", "tunnels")),
        Triple("Data & AI", Color(0xFF80CBC4), setOf("dlp-management", "mcp-servers", "mcp-portals")),
    )
    val itemsById = items.associateBy(FeatureItem::id)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        groups.forEach { (title, tint, ids) ->
            val entries = ids.mapNotNull(itemsById::get)
            if (entries.isNotEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Panel),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(9.dp).clip(CircleShape).background(tint))
                            Spacer(Modifier.width(9.dp))
                            Text(title, color = Paper, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                        entries.chunked(2).forEach { rowEntries ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                rowEntries.forEach { entry ->
                                    val routeAvailable = !entry.fields["Feature route"].isNullOrBlank()
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .clickable(
                                                enabled = routeAvailable,
                                                role = Role.Button,
                                                onClick = { if (routeAvailable) onOpenFeature(entry) },
                                            ),
                                        color = Raised,
                                        shape = RoundedCornerShape(12.dp),
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                entry.title,
                                                color = Paper,
                                                fontSize = 12.sp,
                                                lineHeight = 16.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(Modifier.width(5.dp))
                                            Text("›", color = tint, fontSize = 20.sp, lineHeight = 20.sp)
                                        }
                                    }
                                }
                                if (rowEntries.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun CloudflareApplicationTypeSummary(items: List<FeatureItem>) {
    val typeCounts = items.mapNotNull { item ->
        (item.fields["Type"] ?: item.status)?.trim()?.takeIf(String::isNotBlank)?.lowercase()
    }.groupingBy { it }.eachCount().toList()
        .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    if (typeCounts.isEmpty()) return

    val colors = listOf(Mint, Color(0xFF67B8FF), Color(0xFFCE93D8), Amber, Color(0xFF80CBC4), Red)
    val total = typeCounts.sumOf { it.second }
    val description = typeCounts.joinToString { (type, count) ->
        "$count ${cloudflareApplicationTypeLabel(type)}"
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Application types", color = Paper, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text("$total total", color = Muted, fontSize = 11.sp)
            }
            Canvas(
                Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(5.dp)).semantics {
                    contentDescription = "Application type distribution: $description"
                },
            ) {
                drawRect(Raised)
                var left = 0f
                typeCounts.forEachIndexed { index, (_, count) ->
                    val width = if (index == typeCounts.lastIndex) size.width - left else size.width * count / total
                    drawRect(colors[index % colors.size], topLeft = Offset(left, 0f), size = Size(width, size.height))
                    left += width
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                typeCounts.forEachIndexed { index, (type, count) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(colors[index % colors.size]))
                        Text("${cloudflareApplicationTypeLabel(type)} · $count", color = Muted, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

private fun cloudflareApplicationTypeLabel(type: String): String = when (type.lowercase()) {
    "self_hosted" -> "Self-hosted"
    "saas" -> "SaaS"
    "bookmark" -> "Bookmark"
    "warp" -> "WARP"
    "ssh" -> "SSH"
    "browser_isolation" -> "Browser isolation"
    "app_launcher" -> "App launcher"
    else -> type.replace('_', ' ').split(' ').filter(String::isNotBlank).joinToString(" ") { word ->
        when (word.lowercase()) {
            "saas" -> "SaaS"
            "ssh" -> "SSH"
            "warp" -> "WARP"
            else -> word.replaceFirstChar { it.uppercase() }
        }
    }.ifBlank { "Other" }
}

@Composable
private fun CloudflareApplicationTypeTag(type: String) {
    val color = when (type.lowercase()) {
        "self_hosted" -> Mint
        "saas" -> Color(0xFF67B8FF)
        "bookmark" -> Color(0xFFCE93D8)
        else -> Muted
    }
    Text(
        cloudflareApplicationTypeLabel(type),
        color = color,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.background(color.copy(alpha = .12f), RoundedCornerShape(7.dp)).padding(horizontal = 7.dp, vertical = 4.dp),
    )
}

private fun cloudflareAccessPolicyStage(decision: String?): Int = when (
    decision?.trim()?.lowercase()?.replace('_', ' ')
) {
    "service auth", "non identity", "bypass" -> 0
    "allow", "deny", "block" -> 1
    else -> 2
}

private fun orderCloudflareApplicationPolicies(items: List<FeatureItem>): List<FeatureItem> =
    items.sortedWith(
        compareBy<FeatureItem> {
            cloudflareAccessPolicyStage(it.fields["Decision"] ?: it.status)
        }.thenBy {
            it.fields["Precedence"]?.toIntOrNull() ?: Int.MAX_VALUE
        }.thenBy {
            it.title.lowercase()
        },
    )

@Composable
private fun CloudflareAccessPolicyDecisionTag(decision: String) {
    val normalized = decision.trim().lowercase().replace('_', ' ')
    val (label, tint) = when (normalized) {
        "allow" -> "Allow" to Mint
        "deny", "block" -> "Block" to Red
        "bypass" -> "Bypass" to Amber
        "non identity", "service auth" -> "Service Auth" to Color(0xFF67B8FF)
        else -> decision.replace('_', ' ').replaceFirstChar { it.uppercase() } to Muted
    }
    Text(
        label.uppercase(),
        color = tint,
        fontFamily = FontFamily.Monospace,
        fontSize = 10.sp,
        maxLines = 1,
        modifier = Modifier
            .background(tint.copy(alpha = .12f), RoundedCornerShape(7.dp))
            .padding(horizontal = 7.dp, vertical = 4.dp),
    )
}

@Composable
private fun CloudflareAccessPolicyFlow(items: List<FeatureItem>) {
    val serviceAuthAndBypass = items.count {
        cloudflareAccessPolicyStage(it.fields["Decision"] ?: it.status) == 0
    }
    val allowAndBlock = items.count {
        cloudflareAccessPolicyStage(it.fields["Decision"] ?: it.status) == 1
    }
    val other = (items.size - serviceAuthAndBypass - allowAndBlock).coerceAtLeast(0)
    val serviceAuthColor = Color(0xFF67B8FF)

    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Policy evaluation", color = Paper, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text("${items.size} policies", color = Muted, fontSize = 11.sp)
            }
            if (items.isEmpty()) {
                Text(
                    "No policies · unmatched requests are denied by default.",
                    color = Muted,
                    fontSize = 12.sp,
                )
            } else {
                Canvas(
                    Modifier.fillMaxWidth().height(9.dp).clip(RoundedCornerShape(5.dp)).semantics {
                        contentDescription = "Access policy stages: $serviceAuthAndBypass Service Auth or Bypass policies run first, " +
                            "$allowAndBlock Allow or Block policies run next, $other policies have an unknown action"
                    },
                ) {
                    drawRect(Raised)
                    var left = 0f
                    listOf(
                        serviceAuthAndBypass to serviceAuthColor,
                        allowAndBlock to Mint,
                        other to Muted,
                    ).forEach { (count, color) ->
                        if (count > 0) {
                            val segmentWidth = size.width * count / items.size
                            drawRect(color, topLeft = Offset(left, 0f), size = Size(segmentWidth, size.height))
                            left += segmentWidth
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(serviceAuthColor))
                        Spacer(Modifier.width(7.dp))
                        Text("1 · Service Auth + Bypass", color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        Text(serviceAuthAndBypass.toString(), color = Paper, fontSize = 11.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Mint))
                        Spacer(Modifier.width(7.dp))
                        Text("2 · Allow + Block", color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        Text(allowAndBlock.toString(), color = Paper, fontSize = 11.sp)
                    }
                    if (other > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(Muted))
                            Spacer(Modifier.width(7.dp))
                            Text("Other decisions", color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                            Text(other.toString(), color = Paper, fontSize = 11.sp)
                        }
                    }
                }
                Text(
                    "Lower precedence first in each stage. First Allow/Block match ends evaluation.",
                    color = Muted,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun CloudflareAccessUserSecuritySummary(fields: Map<String, String?>) {
    val metrics = listOf(
        Triple("Active sessions", fields["Active sessions"], Mint),
        Triple("Failed sign-ins", fields["Failed sign-ins"], Red),
        Triple("Passkeys", fields["Passkeys"], Color(0xFF67B8FF)),
    )
    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Raised),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Sign-in security", color = Paper, fontWeight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                metrics.forEach { (label, rawValue, tint) ->
                    val available = rawValue != null
                    val displayTint = if (label == "Failed sign-ins" && rawValue == "0") Mint else tint
                    Column(
                        Modifier.weight(1f).semantics(mergeDescendants = true) {
                            contentDescription = "$label: ${rawValue ?: "unavailable"}"
                        },
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(label, color = Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            rawValue ?: "—",
                            color = if (available) displayTint else Muted,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudflareAccessDecisionSummary(
    items: List<FeatureItem>,
    window: String?,
    title: String = "Access decisions",
) {
    val allowed = items.count { it.status.equals("allowed", ignoreCase = true) || it.status.equals("allow", ignoreCase = true) }
    val denied = items.count { it.status.equals("denied", ignoreCase = true) || it.status.equals("deny", ignoreCase = true) }
    val other = (items.size - allowed - denied).coerceAtLeast(0)
    fun percent(count: Int) = (count.toFloat() * 100f / items.size).roundToInt()
    if (items.isEmpty()) return

    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Paper, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text(window ?: "Latest ${items.size}", color = Muted, fontSize = 11.sp)
            }
            Canvas(
                Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).semantics {
                    contentDescription = "$title: $allowed allowed, ${percent(allowed)} percent; " +
                        "$denied denied, ${percent(denied)} percent; $other other, ${percent(other)} percent"
                },
            ) {
                drawRect(Raised)
                var left = 0f
                val segments = listOf(allowed to Mint, denied to Red, other to Muted)
                segments.forEach { (count, color) ->
                    if (count > 0) {
                        val width = size.width * count / items.size
                        drawRect(color, topLeft = Offset(left, 0f), size = Size(width, size.height))
                        left += width
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Allowed $allowed · ${percent(allowed)}%", color = Mint, fontSize = 12.sp)
                Text("Denied $denied · ${percent(denied)}%", color = Red, fontSize = 12.sp)
                if (other > 0) Text("Other $other · ${percent(other)}%", color = Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun CloudflareServiceTokenSummary(items: List<FeatureItem>) {
    if (items.isEmpty()) return
    val active = items.count { it.status.equals("active", ignoreCase = true) }
    val disabled = items.count { it.status.equals("disabled", ignoreCase = true) }
    val leaked = items.count { it.status.equals("leaked", ignoreCase = true) }
    val unknown = (items.size - active - disabled - leaked).coerceAtLeast(0)
    fun percent(count: Int) = (count.toFloat() * 100f / items.size).roundToInt()

    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Token health", color = Paper, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text("${items.size} total", color = Muted, fontSize = 11.sp)
            }
            Canvas(
                Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).semantics {
                    contentDescription = "Service token status: $active active, $disabled disabled, $leaked reported leaked, $unknown unknown"
                },
            ) {
                drawRect(Raised)
                var left = 0f
                listOf(active to Mint, leaked to Red, disabled to Muted, unknown to Amber).forEach { (count, color) ->
                    if (count > 0) {
                        val width = size.width * count / items.size
                        drawRect(color, topLeft = Offset(left, 0f), size = Size(width, size.height))
                        left += width
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (active > 0) Text("Active $active · ${percent(active)}%", color = Mint, fontSize = 12.sp)
                if (leaked > 0) Text("Leaked $leaked · ${percent(leaked)}%", color = Red, fontSize = 12.sp)
                if (disabled > 0) Text("Disabled $disabled · ${percent(disabled)}%", color = Muted, fontSize = 12.sp)
                if (unknown > 0) Text("Unknown $unknown · ${percent(unknown)}%", color = Amber, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun CloudflareJitRequestSummary(items: List<FeatureItem>, window: String?) {
    if (items.isEmpty()) return
    val pending = items.count { it.status.equals("pending", ignoreCase = true) }
    val approved = items.count { it.status.equals("approved", ignoreCase = true) || it.status.equals("spent", ignoreCase = true) }
    val denied = items.count { it.status.equals("denied", ignoreCase = true) }
    val other = (items.size - pending - approved - denied).coerceAtLeast(0)
    fun percent(count: Int) = (count.toFloat() * 100f / items.size).roundToInt()

    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Request status", color = Paper, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text(window ?: "${items.size} requests", color = Muted, fontSize = 11.sp)
            }
            Canvas(
                Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).semantics {
                    contentDescription = "JIT request status: $pending pending, $approved approved, $denied denied, $other other"
                },
            ) {
                drawRect(Raised)
                var left = 0f
                listOf(pending to Amber, approved to Mint, denied to Red, other to Muted).forEach { (count, color) ->
                    if (count > 0) {
                        val width = size.width * count / items.size
                        drawRect(color, topLeft = Offset(left, 0f), size = Size(width, size.height))
                        left += width
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Pending $pending · ${percent(pending)}%", color = Amber, fontSize = 12.sp)
                Text("Approved $approved · ${percent(approved)}%", color = Mint, fontSize = 12.sp)
                Text("Denied $denied · ${percent(denied)}%", color = Red, fontSize = 12.sp)
                if (other > 0) Text("Other $other · ${percent(other)}%", color = Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun CloudflareDlpUsageLimits(items: List<FeatureItem>) {
    val quotas = items.map { item ->
        val used = item.fields["Used"]?.toLongOrNull()?.takeIf { it >= 0L }
        val maximum = item.fields["Maximum"]?.toLongOrNull()?.takeIf { it >= 0L }
        val progress = if (used != null && maximum != null && maximum > 0L) {
            (used.toDouble() / maximum.toDouble()).toFloat().takeIf { it.isFinite() }
        } else {
            null
        }
        Triple(item, used, maximum) to progress
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            quotas.forEachIndexed { index, (quota, progress) ->
                if (index > 0) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Raised))
                }
                val (item, used, maximum) = quota
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            item.title,
                            color = Paper,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            progress?.let { formatPercent(it.toDouble() * 100.0) } ?: "—",
                            color = progress?.let(::metricColor) ?: Muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        if (used != null && maximum != null) "$used of $maximum used" else item.subtitle ?: "Usage unavailable",
                        color = Muted,
                        fontSize = 11.sp,
                    )
                    val progressDescription = if (used != null && maximum != null) {
                        item.title + ": " + used + " of " + maximum + " used" +
                            (progress?.let { ", " + formatPercent(it.toDouble() * 100.0) } ?: "")
                    } else {
                        item.title + ": usage unavailable"
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Raised)
                            .semantics {
                                contentDescription = progressDescription
                                progress?.let {
                                    progressBarRangeInfo = ProgressBarRangeInfo(it.coerceIn(0f, 1f), 0f..1f)
                                }
                            },
                    ) {
                        progress?.let {
                            Box(
                                Modifier
                                    .fillMaxWidth(it.coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(metricColor(it)),
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class CloudflareAnalyticsMetric(
    val label: String,
    val field: String,
    val color: Color,
    val isBytes: Boolean = false,
)

private data class CloudflareAnalyticsPoint(val timestamp: String, val value: Double?)

private val cloudflareAnalyticsMetrics = listOf(
    CloudflareAnalyticsMetric("Requests", "Traffic requests", Mint),
    CloudflareAnalyticsMetric("Bandwidth", "Traffic bytes", Color(0xFF67B8FF), isBytes = true),
    CloudflareAnalyticsMetric("Page views", "Traffic page views", Color(0xFF80CBC4)),
    CloudflareAnalyticsMetric("Threats", "Traffic threats", Amber),
    CloudflareAnalyticsMetric("Visitors", "Traffic visitors", Color(0xFFCE93D8)),
)

@Composable
private fun CloudflareAnalyticsSummary(fields: Map<String, String?>) {
    val metrics = listOf(
        "Requests" to fields["Requests"],
        "Bandwidth" to fields["Bandwidth"],
        "Threats" to fields["Threats"],
        "Cache hit" to fields["Cache hit ratio"],
    )
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(15.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(13.dp)) {
            val columns = if (maxWidth < 280.dp || LocalDensity.current.fontScale > 1.2f) 1 else 2
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                metrics.chunked(columns).forEach { rowMetrics ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowMetrics.forEach { (label, value) ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(label, color = Muted, fontSize = 11.sp, maxLines = 1)
                                Text(value?.takeIf(String::isNotBlank) ?: "—", color = Paper, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val cacheFraction = if (label == "Cache hit") {
                                    value?.removeSuffix("%")?.toFloatOrNull()?.div(100f)?.takeIf { it.isFinite() && it in 0f..1f }
                                } else null
                                cacheFraction?.let { fraction ->
                                    CompactResourceMeter(
                                        fraction = fraction,
                                        color = Mint,
                                        trackColor = Raised,
                                        description = "Cache hit ratio ${value.orEmpty()}",
                                    )
                                }
                            }
                        }
                        if (rowMetrics.size < columns) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudflareAnalyticsTrend(
    items: List<FeatureItem>,
    period: String?,
    selectedMetric: String,
    onSelectMetric: (String) -> Unit,
) {
    val sampleItems = items.filter { it.id.startsWith("analytics:period:") }
        .sortedBy { it.fields["Traffic timestamp"] ?: it.title }
    val availableMetrics = cloudflareAnalyticsMetrics.filter { metric ->
        sampleItems.any { it.fields[metric.field]?.toDoubleOrNull()?.let { value -> value.isFinite() && value >= 0.0 } == true }
    }
    val activeMetric = availableMetrics.firstOrNull { it.label == selectedMetric } ?: availableMetrics.firstOrNull()
    val points = activeMetric?.let { metric ->
        sampleItems.map { item ->
            CloudflareAnalyticsPoint(
                timestamp = item.fields["Traffic timestamp"] ?: item.title,
                value = item.fields[metric.field]?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 },
            )
        }
    }.orEmpty()
    val validValues = points.mapNotNull(CloudflareAnalyticsPoint::value)
    val latestPoint = points.lastOrNull()
    val latest = latestPoint?.value
    val lastObservedPoint = points.lastOrNull { it.value != null }
    val peak = validValues.maxOrNull()
    val chartMaximum = (peak ?: 1.0).coerceAtLeast(1.0)
    val fontScale = LocalDensity.current.fontScale
    val enlargedText = fontScale > 1.2f
    val axisMaxWidth = when {
        fontScale >= 1.8f -> 72.dp
        enlargedText -> 60.dp
        else -> 48.dp
    }
    val chartHeight = when {
        fontScale >= 1.8f -> 176.dp
        enlargedText -> 144.dp
        else -> 116.dp
    }
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(15.dp)) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Traffic trend", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                period?.let { Text(it, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            if (activeMetric == null) {
                Text("No traffic samples are available for this period.", color = Muted, fontSize = 12.sp)
            } else if (validValues.isEmpty()) {
                val latestInterval = latestPoint?.timestamp?.let(::analyticsAxisLabel)
                Text(
                    latestInterval?.let { "No values returned · latest interval $it" }
                        ?: "No traffic values were returned for this period.",
                    color = Muted,
                    fontSize = 12.sp,
                )
            } else {
                val peakValue = peak?.let { formatCloudflareAnalyticsValue(activeMetric, it) } ?: "—"
                var metricMenuExpanded by remember(items) { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        TextButton(onClick = { metricMenuExpanded = true }, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text("${activeMetric.label} ▾", color = activeMetric.color, fontSize = 12.sp, maxLines = 1)
                        }
                        DropdownMenu(expanded = metricMenuExpanded, onDismissRequest = { metricMenuExpanded = false }) {
                            availableMetrics.forEach { metric ->
                                DropdownMenuItem(
                                    text = { Text(metric.label, color = if (metric == activeMetric) metric.color else Paper) },
                                    onClick = { metricMenuExpanded = false; onSelectMetric(metric.label) },
                                )
                            }
                        }
                    }
                    if (!enlargedText) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${latest?.let { formatCloudflareAnalyticsValue(activeMetric, it) } ?: "—"} latest · $peakValue peak",
                            color = Paper,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (enlargedText) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            "Latest ${latest?.let { formatCloudflareAnalyticsValue(activeMetric, it) } ?: "—"}",
                            color = Paper,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("Peak $peakValue", color = Paper, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (latest == null) {
                    val missingTime = latestPoint?.timestamp?.let(::analyticsAxisLabel) ?: "latest interval"
                    val lastObserved = lastObservedPoint?.value?.let { formatCloudflareAnalyticsValue(activeMetric, it) }
                    val lastObservedTime = lastObservedPoint?.timestamp?.let(::analyticsAxisLabel)
                    Text(
                        if (lastObserved != null && lastObservedTime != null) {
                            "No sample at $missingTime · last $lastObserved at $lastObservedTime"
                        } else {
                            "No sample at $missingTime"
                        },
                        color = Muted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().height(chartHeight),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(
                        Modifier.widthIn(min = 34.dp, max = axisMaxWidth).fillMaxHeight(),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(formatCloudflareAnalyticsAxisValue(activeMetric, chartMaximum), color = Muted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Clip)
                        Text(formatCloudflareAnalyticsAxisValue(activeMetric, chartMaximum / 2.0), color = Muted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Clip)
                        Text("0", color = Muted, fontSize = 9.sp, maxLines = 1)
                    }
                    Canvas(
                        Modifier.weight(1f).fillMaxHeight().semantics {
                            val latestDescription = latest?.let { formatCloudflareAnalyticsValue(activeMetric, it) }
                                ?: "unavailable"
                            val lastDescription = lastObservedPoint?.let { point ->
                                point.value?.let { value ->
                                    " Last reported ${formatCloudflareAnalyticsValue(activeMetric, value)} at ${analyticsAxisLabel(point.timestamp)}."
                                }
                            }.orEmpty()
                            val scaleMaximum = formatCloudflareAnalyticsAxisValue(activeMetric, chartMaximum)
                            contentDescription = "${activeMetric.label} trend. Latest $latestDescription.$lastDescription Peak $peakValue. Scale 0 to $scaleMaximum."
                        },
                    ) {
                        val inset = 4.dp.toPx()
                        val left = inset
                        val right = (size.width - inset).coerceAtLeast(left)
                        val top = inset
                        val bottom = (size.height - inset).coerceAtLeast(top)
                        val plotHeight = (bottom - top).coerceAtLeast(0f)
                        for (fraction in listOf(0f, .5f, 1f)) {
                            val y = bottom - plotHeight * fraction
                            drawLine(Muted.copy(alpha = .2f), Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
                        }
                        var previous: Offset? = null
                        points.forEachIndexed { index, point ->
                            val value = point.value
                            if (value == null) {
                                previous = null
                                return@forEachIndexed
                            }
                            val x = if (points.size <= 1) (left + right) / 2f else left + (right - left) * index / (points.size - 1)
                            val y = bottom - (value / chartMaximum).toFloat().coerceIn(0f, 1f) * plotHeight
                            val current = Offset(x, y)
                            previous?.let { drawLine(activeMetric.color, it, current, strokeWidth = 2.5.dp.toPx()) }
                            drawCircle(activeMetric.color, radius = 3.dp.toPx(), center = current)
                            previous = current
                        }
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    Text(analyticsAxisLabel(points.firstOrNull()?.timestamp.orEmpty()), color = Muted, fontSize = 10.sp, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    Text(analyticsAxisLabel(points.lastOrNull()?.timestamp.orEmpty()), color = Muted, fontSize = 10.sp, maxLines = 1)
                }
            }
        }
    }
}

private fun formatCloudflareAnalyticsValue(metric: CloudflareAnalyticsMetric, value: Double): String {
    if (!value.isFinite() || value < 0.0) return "Unavailable"
    if (metric.isBytes) return formatBytes(value.coerceAtMost(Long.MAX_VALUE.toDouble()).toLong())
    val count = value.toLong()
    return when {
        count >= 999_950L -> {
            val tenths = (count.toDouble() / 1_000_000.0 * 10.0).roundToLong()
            "${tenths / 10}.${tenths % 10}M"
        }
        count >= 1_000L -> {
            val tenths = (count.toDouble() / 1_000.0 * 10.0).roundToLong()
            "${tenths / 10}.${tenths % 10}K"
        }
        else -> count.toString()
    }
}

private fun formatCloudflareAnalyticsAxisValue(metric: CloudflareAnalyticsMetric, value: Double): String {
    if (!metric.isBytes && value >= 0.0 && value < 1_000.0 && value % 1.0 != 0.0) {
        val rounded = (value * 10.0).roundToLong() / 10.0
        return rounded.toString()
    }
    return formatCloudflareAnalyticsValue(metric, value)
}

private fun analyticsAxisLabel(timestamp: String): String = when {
    'T' in timestamp -> timestamp.substringAfter('T').take(5)
    timestamp.length >= 10 -> timestamp.takeLast(5)
    else -> timestamp
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun KubernetesPodLogPanel(
    content: FeatureContent,
    output: String,
    phase: String,
    error: String?,
    selectedContainer: String?,
    portForward: KubernetesPortForwardSession?,
    portForwardStatus: KubernetesPortForwardStatus?,
    portForwardRemotePort: Int?,
    portForwardError: String?,
    readOnly: Boolean,
    demo: Boolean,
    compactLayout: Boolean,
    onSelectContainer: (String) -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenPortForward: (remotePort: Int) -> Unit,
    onClosePortForward: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var containerMenuOpen by remember(content.fields["Pod"]) { mutableStateOf(false) }
    var selectedPortMenuOpen by remember(content.fields["Pod"]) { mutableStateOf(false) }
    val containers = content.fields["Containers"].orEmpty().split(',').map(String::trim).filter(String::isNotBlank)
    val declaredPorts = kubernetesDeclaredTcpPorts(content.fields["Container ports"])
    val execAllowed = content.fields["RBAC exec permission"] == "Allowed"
    val portForwardAllowed = content.fields["RBAC port-forward permission"] == "Allowed"
    val terminalEnabled = (demo || (!readOnly && execAllowed)) && content.fields["Phase"] == "Running"
    val terminalUnavailableReason = when {
        readOnly -> "Pod terminal is disabled by the read-only lock."
        content.fields["Phase"] != "Running" -> "Pod terminal is available only while the pod is running."
        content.fields["RBAC exec permission"] == "Denied" -> "Kubernetes RBAC denied pod exec for this identity."
        !execAllowed -> "Pod exec permission could not be verified for this identity."
        else -> null
    }
    var portInput by remember(content.fields["Pod"], declaredPorts) { mutableStateOf(declaredPorts.firstOrNull()?.toString().orEmpty()) }
    val remotePort = portInput.toIntOrNull()?.takeIf { it in 1..65535 }
    val tunnelRunning = portForward != null && portForwardStatus?.isRunning == true
    val portForwardUnavailableReason = if (demo) null else when {
        readOnly -> "Port forwarding is disabled while the read-only lock is on."
        content.fields["Phase"] != "Running" -> "Port forwarding is available only while the pod is running."
        content.fields["RBAC port-forward permission"] == "Denied" -> "Kubernetes RBAC denied pod port-forward for this identity."
        !portForwardAllowed -> "Kubernetes RBAC port-forward permission could not be verified."
        remotePort == null -> "Enter a TCP port from 1 to 65535."
        else -> null
    }
    BoxWithConstraints(modifier) {
    val narrowLayout = maxWidth < 400.dp
    val compactViewport = compactLayout || maxHeight < 520.dp
    val panelScroll = rememberScrollState()
    val panelModifier = if (compactViewport) {
        Modifier.fillMaxWidth().verticalScroll(panelScroll)
    } else {
        Modifier.fillMaxSize()
    }
    val panelScope = rememberCoroutineScope()
    val logLineHeight = with(LocalDensity.current) { 15.sp.toDp() }
    val outputRows = (output.count { it == '\n' } + 1).coerceIn(1, 10)
    val desiredLogHeight = 48.dp + logLineHeight * maxOf(5, outputRows)
    val maximumLogHeight = minOf(240.dp, maxHeight * .42f)
    val logViewportHeight = minOf(maxHeight, maxOf(112.dp, minOf(maximumLogHeight, desiredLogHeight)))
    var podDetailsExpanded by remember(content.fields["Pod"]) { mutableStateOf(false) }
    Column(panelModifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!compactViewport) content.warning?.let { NoticeBanner(it, null) }
        if (compactViewport) {
            TextButton(
                onClick = {
                    panelScope.launch {
                        withFrameNanos { }
                        panelScroll.animateScrollTo(panelScroll.maxValue)
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Pod actions ↓", color = Mint, fontSize = 12.sp)
            }
            KubernetesPodLogOutputCard(
                output = output,
                phase = phase,
                error = error,
                modifier = Modifier.fillMaxWidth().height(logViewportHeight),
            )
            content.warning?.let { NoticeBanner(it, null) }
        }
        val metadata = content.fields.filterKeys { it !in setOf("Recent log tail", "Feature route", "Selected container", "Containers") }
        if (metadata.isNotEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    val phase = content.fields["Phase"]?.takeIf(String::isNotBlank)
                    val phaseColor = when (phase?.lowercase()) {
                        "running", "succeeded" -> Mint
                        "failed", "error" -> Red
                        else -> Amber
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(phaseColor))
                            Text(phase ?: "Status unknown", color = phaseColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        content.fields["Node"]?.takeIf(String::isNotBlank)?.let {
                            Text("Node $it", color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        content.fields["Pod IP"]?.takeIf(String::isNotBlank)?.let {
                            Text("IP $it", color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    TextButton(
                        onClick = { podDetailsExpanded = !podDetailsExpanded },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                    ) {
                        Text(
                            if (podDetailsExpanded) "Hide pod details ↑" else "Pod details ↓",
                            color = Mint,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (podDetailsExpanded) {
                        metadata.forEach { (key, value) ->
                            Row(Modifier.fillMaxWidth()) {
                                Text(key, color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.width(8.dp))
                                Text(value ?: "Unavailable", color = Paper, fontSize = 11.sp, modifier = Modifier.weight(1.2f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (narrowLayout) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (containers.size > 1) {
                    Box {
                        OutlinedButton(
                            onClick = { containerMenuOpen = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(9.dp),
                        ) {
                            Text(
                                "Container · ${selectedContainer ?: containers.first()}",
                                color = Mint,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        DropdownMenu(expanded = containerMenuOpen, onDismissRequest = { containerMenuOpen = false }) {
                            containers.forEach { container ->
                                DropdownMenuItem(
                                    text = { Text(container) },
                                    onClick = { onSelectContainer(container); containerMenuOpen = false },
                                )
                            }
                        }
                    }
                } else if (selectedContainer != null) {
                    Text("Container · $selectedContainer", color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onOpenTerminal,
                    enabled = terminalEnabled,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(9.dp),
                ) {
                    Text("Open pod terminal", color = if (terminalEnabled) Mint else Muted, fontSize = 12.sp)
                }
            }
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (containers.size > 1) {
                Box(Modifier.weight(1f)) {
                    OutlinedButton(
                        onClick = { containerMenuOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(9.dp),
                    ) {
                        Text(
                            "Container · ${selectedContainer ?: containers.first()}",
                            color = Mint,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DropdownMenu(expanded = containerMenuOpen, onDismissRequest = { containerMenuOpen = false }) {
                        containers.forEach { container ->
                            DropdownMenuItem(
                                text = { Text(container) },
                                onClick = { onSelectContainer(container); containerMenuOpen = false },
                            )
                        }
                    }
                }
            } else if (selectedContainer != null) {
                Text("Container · $selectedContainer", color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
            } else Spacer(Modifier.weight(1f))
            OutlinedButton(
                onClick = onOpenTerminal,
                enabled = terminalEnabled,
                shape = RoundedCornerShape(9.dp),
            ) {
                Text("Open pod terminal", color = if (terminalEnabled) Mint else Muted, fontSize = 12.sp)
            }
        }
        if (!terminalEnabled && terminalUnavailableReason != null) {
            Text(terminalUnavailableReason, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("TCP PORT FORWARD", color = Muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                    if (tunnelRunning) Text("LISTENING", color = Mint, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                }
                Text(
                    if (demo) "Connect to a live cluster to use port forwarding."
                    else "Only this device can connect. Keep the app open while the tunnel runs.",
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
                if (!tunnelRunning) {
                    val portForwardEnabled = !readOnly && !demo && portForwardAllowed && !tunnelRunning &&
                        remotePort != null && content.fields["Phase"] == "Running"
                    if (narrowLayout) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(
                                value = portInput,
                                onValueChange = { portInput = it.filter(Char::isDigit).take(5) },
                                label = { Text("Pod TCP port") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus(); keyboardController?.hide() }),
                                enabled = !readOnly && !demo,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (declaredPorts.isNotEmpty()) {
                                    Box {
                                        TextButton(onClick = { selectedPortMenuOpen = true }, enabled = !readOnly && !demo) {
                                            Text("Declared", color = if (!readOnly && !demo) Mint else Muted, fontSize = 12.sp)
                                        }
                                        DropdownMenu(expanded = selectedPortMenuOpen, onDismissRequest = { selectedPortMenuOpen = false }) {
                                            declaredPorts.forEach { port ->
                                                DropdownMenuItem(
                                                    text = { Text("$port/TCP") },
                                                    onClick = { portInput = port.toString(); selectedPortMenuOpen = false },
                                                )
                                            }
                                        }
                                    }
                                }
                                Button(
                                    onClick = { remotePort?.let(onOpenPortForward) },
                                    enabled = portForwardEnabled,
                                    shape = RoundedCornerShape(9.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
                                ) { Text("Start") }
                            }
                        }
                    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = portInput,
                            onValueChange = { portInput = it.filter(Char::isDigit).take(5) },
                            label = { Text("Pod TCP port") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus(); keyboardController?.hide() }),
                            enabled = !readOnly && !demo,
                            modifier = Modifier.weight(1f),
                        )
                        if (declaredPorts.isNotEmpty()) {
                            Box {
                                TextButton(onClick = { selectedPortMenuOpen = true }, enabled = !readOnly && !demo) {
                                    Text("Declared", color = if (!readOnly && !demo) Mint else Muted, fontSize = 12.sp)
                                }
                                DropdownMenu(expanded = selectedPortMenuOpen, onDismissRequest = { selectedPortMenuOpen = false }) {
                                    declaredPorts.forEach { port ->
                                        DropdownMenuItem(
                                            text = { Text("$port/TCP") },
                                            onClick = { portInput = port.toString(); selectedPortMenuOpen = false },
                                        )
                                    }
                                }
                            }
                        }
                        Button(
                            onClick = { remotePort?.let(onOpenPortForward) },
                            enabled = portForwardEnabled,
                            shape = RoundedCornerShape(9.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
                        ) { Text("Start") }
                    }
                    portForwardUnavailableReason?.let {
                        Text(it, color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    }
                } else {
                    val localAddress = "${portForward?.localHost}:${portForwardStatus?.localPort}"
                    Text("127.0.0.1:${portForwardStatus?.localPort} → pod TCP ${portForwardRemotePort ?: remotePort}", color = Paper, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    Text("Connect a browser or local TCP client to $localAddress. Active connections: ${portForwardStatus?.activeConnections ?: 0}.", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    OutlinedButton(onClick = onClosePortForward, shape = RoundedCornerShape(9.dp)) {
                        Text("Close tunnel", color = Red, fontSize = 11.sp)
                    }
                }
                portForwardError?.let { ErrorBanner(it) }
            }
        }
        if (!compactViewport) {
            KubernetesPodLogOutputCard(
                output = output,
                phase = phase,
                error = error,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
    }
}

@Composable
private fun KubernetesPodLogOutputCard(
    output: String,
    phase: String,
    error: String?,
    modifier: Modifier,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF080D0F)),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("CONTAINER OUTPUT", color = Muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                Text(phase, color = if (phase == "Streaming" || phase == "Sample data") Mint else Amber, fontSize = 11.sp)
            }
            error?.let {
                Spacer(Modifier.height(6.dp))
                ErrorBanner(it)
            }
            Spacer(Modifier.height(8.dp))
            val outputScroll = rememberScrollState()
            val density = LocalDensity.current
            val nearBottomThresholdPx = with(density) { 24.dp.roundToPx() }
            LaunchedEffect(output) {
                val wasFollowingOutput = outputScroll.maxValue - outputScroll.value <= nearBottomThresholdPx
                if (wasFollowingOutput) {
                    withFrameNanos { }
                    outputScroll.animateScrollTo(outputScroll.maxValue)
                }
            }
            SelectionContainer(modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(outputScroll)) {
                Text(
                    output.ifBlank {
                        when (phase) {
                            "Connecting" -> "Opening the Kubernetes log stream…"
                            "Streaming" -> "Connected. Waiting for new log output…"
                            "Sample data" -> "No sample log output was provided."
                            else -> "No log output is available. Refresh to reconnect."
                        }
                    },
                    color = Paper,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun kubernetesDeclaredTcpPorts(value: String?): List<Int> = value.orEmpty()
    .split(',')
    .mapNotNull { description ->
        val protocol = description.substringAfterLast('/', "TCP").trim()
        if (!protocol.equals("TCP", ignoreCase = true)) return@mapNotNull null
        description.substringBeforeLast('/').substringAfterLast(':').trim().toIntOrNull()?.takeIf { it in 1..65535 }
    }
    .distinct()

@Composable
private fun KubernetesPodTerminalPanel(
    featureId: String,
    output: String,
    phase: String,
    error: String?,
    selectedContainer: String?,
    readOnly: Boolean,
    demo: Boolean,
    onBack: () -> Unit,
    onReconnect: () -> Unit,
    onWrite: (String) -> Unit,
    onResize: (columns: Int, rows: Int) -> Unit,
    fullscreen: Boolean,
    modifier: Modifier = Modifier,
) {
    val route = featureId.removePrefix("pod-terminal:").split(':', limit = 2)
    val namespace = route.firstOrNull().orEmpty()
    val podName = route.getOrNull(1).orEmpty()
    val target = buildString {
        append(namespace)
        append('/')
        append(podName)
        selectedContainer?.takeIf(String::isNotBlank)?.let {
            append(" · ")
            append(it)
        }
    }
    InteractiveTerminalPanel(
        sessionKey = featureId,
        target = target,
        output = output,
        phase = phase,
        error = error,
        readOnly = readOnly,
        demo = demo,
        onBack = onBack,
        onReconnect = onReconnect,
        onWrite = onWrite,
        onResize = onResize,
        fullscreen = fullscreen,
        modifier = modifier,
    )
}

@Composable
private fun ProxmoxTerminalPanel(
    featureId: String,
    output: String,
    phase: String,
    readOnly: Boolean,
    demo: Boolean,
    onBack: () -> Unit,
    onReconnect: () -> Unit,
    onWrite: (String) -> Unit,
    onResize: (columns: Int, rows: Int) -> Unit,
    fullscreen: Boolean,
    modifier: Modifier = Modifier,
) {
    val target = featureId.removePrefix("terminal:")
    val hostShell = target.startsWith("node:")
    val title = if (hostShell) {
        "Host · ${target.removePrefix("node:")}"
    } else {
        "Container · ${target.removePrefix("lxc:")}"
    }
    val error = phase.substringAfter(" ·", "").trim().takeIf(String::isNotBlank)
        ?: phase.takeIf {
            !demo && !readOnly && it != "Closed" && terminalPhaseLabel(it, readOnly, demo) == "Unavailable"
        }
    InteractiveTerminalPanel(
        sessionKey = featureId,
        target = title,
        output = output,
        phase = phase,
        error = error,
        readOnly = readOnly,
        demo = demo,
        onBack = onBack,
        onReconnect = onReconnect,
        onWrite = onWrite,
        onResize = onResize,
        fullscreen = fullscreen,
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InteractiveTerminalPanel(
    sessionKey: String,
    target: String,
    output: String,
    phase: String,
    error: String?,
    readOnly: Boolean,
    demo: Boolean,
    onBack: () -> Unit,
    onReconnect: () -> Unit,
    onWrite: (String) -> Unit,
    onResize: (columns: Int, rows: Int) -> Unit,
    fullscreen: Boolean,
    modifier: Modifier = Modifier,
) {
    var shortcutsExpanded by remember(sessionKey) { mutableStateOf(false) }
    var toolbarRevealRequest by remember(sessionKey) { mutableStateOf(0) }
    var toolbarTransientVisible by remember(sessionKey) { mutableStateOf(false) }
    var endSessionConfirmationVisible by remember(sessionKey) { mutableStateOf(false) }
    var keyboardRequest by remember(sessionKey) { mutableStateOf(0) }
    var keyboardDismissRequest by remember(sessionKey) { mutableStateOf(0) }
    var pasteRequest by remember(sessionKey) { mutableStateOf(0) }
    var pasteText by remember(sessionKey) { mutableStateOf<String?>(null) }
    var controlActive by remember(sessionKey) { mutableStateOf(false) }
    var altActive by remember(sessionKey) { mutableStateOf(false) }
    var keyboardWasVisible by remember(sessionKey) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val keyboardVisible = WindowInsets.isImeVisible
    val connected = phase == "Connected" && !readOnly && !demo
    val phaseLabel = terminalPhaseLabel(phase, readOnly, demo)
    val phaseColor = when {
        connected -> Mint
        phase == "Connecting" -> Amber
        phaseLabel in setOf("Connection lost", "Unavailable", "Session ended") -> Red
        else -> Muted
    }
    val retryEnabled = !connected && phase != "Connecting" && !readOnly && !demo
    val placeholder = when {
        demo -> "Preview · no connection opened"
        readOnly -> "Locked by read-only mode"
        phase == "Connecting" -> "Connecting…"
        connected -> "Tap to type"
        else -> "No output"
    }
    LaunchedEffect(keyboardVisible) {
        if (fullscreen) {
            if (keyboardVisible) {
                toolbarTransientVisible = false
                toolbarRevealRequest = 0
            }
        } else {
            if (keyboardVisible) {
                shortcutsExpanded = true
            } else if (keyboardWasVisible) {
                shortcutsExpanded = false
            }
        }
        keyboardWasVisible = keyboardVisible
    }
    LaunchedEffect(fullscreen, toolbarRevealRequest, keyboardVisible) {
        if (!fullscreen || keyboardVisible || toolbarRevealRequest == 0) return@LaunchedEffect
        toolbarTransientVisible = true
        kotlinx.coroutines.delay(2_000)
        toolbarTransientVisible = false
    }
    val requestKeyboard: () -> Unit = {
        if (keyboardVisible) {
            keyboardDismissRequest++
        } else {
            keyboardRequest++
            shortcutsExpanded = true
        }
    }
    val revealToolbarTemporarily: () -> Unit = {
        if (fullscreen && !keyboardVisible) toolbarRevealRequest++
    }
    val writeWithModifiers: (String) -> Unit = { input ->
        if (input.isNotEmpty()) {
            onWrite(terminalInputWithModifiers(input, controlActive, altActive))
            if (controlActive || altActive) {
                controlActive = false
                altActive = false
            }
        }
    }
    val shortcutsVisible = if (fullscreen) keyboardVisible || toolbarTransientVisible else shortcutsExpanded

    Column(modifier.fillMaxSize().background(TerminalScreenBackground)) {
        if (!fullscreen) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = "Back" },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                ) { Text("‹", color = Paper, fontSize = 30.sp, lineHeight = 32.sp) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(target, color = Paper, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(phaseColor))
                        Text(phaseLabel, color = phaseColor, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (connected) {
                    TextButton(
                        onClick = requestKeyboard,
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(
                            if (keyboardVisible) "Hide" else "Type",
                            color = if (keyboardVisible) Amber else Mint,
                            fontSize = 12.sp,
                        )
                    }
                }
                TextButton(
                    onClick = { shortcutsExpanded = !shortcutsExpanded },
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                ) {
                    Text(
                        if (shortcutsExpanded) "Hide keys" else "Keys",
                        color = if (shortcutsExpanded) Amber else Mint,
                        fontSize = 12.sp,
                    )
                }
                if (retryEnabled) {
                    TextButton(
                        onClick = onReconnect,
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp),
                    ) { Text("Retry", color = Mint, fontSize = 12.sp) }
                }
            }
        } else if (!connected) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 38.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(phaseColor))
                Column(Modifier.weight(1f)) {
                    Text(target, color = Paper, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(phaseLabel, color = phaseColor, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (retryEnabled) {
                    TextButton(
                        onClick = onReconnect,
                        modifier = Modifier.heightIn(min = 44.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                    ) { Text("Retry", color = Mint, fontSize = 12.sp) }
                }
            }
        }
        if (phase == "Connecting") {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = Mint,
                trackColor = Color(0xFF1A2527),
            )
        }
        error?.takeIf(String::isNotBlank)?.let {
            Text(
                it,
                color = Red,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            )
        }
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .then(if (fullscreen) Modifier else Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
                .clip(RoundedCornerShape(if (fullscreen) 0.dp else 8.dp)).background(Color.Black),
        ) {
            key(sessionKey) {
                InteractiveTerminalSurface(
                    sessionKey = sessionKey,
                    output = output,
                    inputEnabled = connected,
                    keyboardRequest = keyboardRequest,
                    keyboardDismissRequest = keyboardDismissRequest,
                    pasteRequest = pasteRequest,
                    pasteText = pasteText,
                    onInput = writeWithModifiers,
                    onResize = onResize,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (output.isBlank()) {
                Text(
                    placeholder,
                    color = TerminalMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                )
            }
            if (fullscreen && !keyboardVisible) {
                val toolbarToggleLabel = if (toolbarTransientVisible) "Hide terminal toolbar" else "Show terminal toolbar"
                val toggleToolbar: () -> Unit = {
                    if (toolbarTransientVisible) {
                        toolbarTransientVisible = false
                        toolbarRevealRequest = 0
                    } else {
                        toolbarRevealRequest++
                    }
                }
                Box(
                    Modifier.align(Alignment.BottomEnd).size(48.dp)
                        .clickable(role = Role.Button, onClick = toggleToolbar)
                        .clearAndSetSemantics {
                            contentDescription = toolbarToggleLabel
                            role = Role.Button
                            onClick(label = toolbarToggleLabel) {
                                toggleToolbar()
                                true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(34.dp)
                            .alpha(0.9f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(TerminalToolbarBackground)
                            .border(1.dp, TerminalToolbarBorder, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        TerminalShortcutGlyph(
                            icon = if (toolbarTransientVisible) TerminalShortcutIcon.CHEVRON_DOWN else TerminalShortcutIcon.CHEVRON_UP,
                            tint = TerminalText,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
        if (shortcutsVisible) {
            TerminalShortcutRows(
                enabled = connected,
                keyboardVisible = keyboardVisible,
                controlActive = controlActive,
                altActive = altActive,
                fullscreen = fullscreen,
                onWrite = writeWithModifiers,
                onKeyboard = requestKeyboard,
                onToggleControl = {
                    controlActive = !controlActive
                    altActive = false
                },
                onToggleAlt = {
                    altActive = !altActive
                    controlActive = false
                },
                onEndSessionRequest = { endSessionConfirmationVisible = true },
                onActionFinished = revealToolbarTemporarily,
                readClipboard = { clipboard.getText()?.text },
                onPaste = { text ->
                    controlActive = false
                    altActive = false
                    pasteText = text
                    pasteRequest++
                },
            )
        }
        if (endSessionConfirmationVisible) {
            AlertDialog(
                onDismissRequest = { endSessionConfirmationVisible = false },
                text = { Text("Stop the terminal shell? The running process will be terminated.") },
                confirmButton = {
                    TextButton(onClick = {
                        endSessionConfirmationVisible = false
                        onBack()
                    }) { Text("OK") }
                },
                dismissButton = {
                    TextButton(onClick = { endSessionConfirmationVisible = false }) { Text("Cancel") }
                },
            )
        }
    }
}

private enum class TerminalModifier { CONTROL, ALT }

private enum class TerminalShortcutIcon {
    ARROW_LEFT,
    ARROW_DOWN,
    ARROW_UP,
    ARROW_RIGHT,
    KEYBOARD,
    PASTE,
    STOP,
    CHEVRON_UP,
    CHEVRON_DOWN,
}

private data class TerminalShortcut(
    val label: String,
    val input: String = "",
    val paste: Boolean = false,
    val keyboard: Boolean = false,
    val endSession: Boolean = false,
    val icon: TerminalShortcutIcon? = null,
    val modifier: TerminalModifier? = null,
    val description: String = label,
)

private val TERMINAL_SHORTCUT_ROWS = listOf(
    listOf(
        TerminalShortcut("ESC", "\u001b", description = "Escape"),
        TerminalShortcut("/", "/"),
        TerminalShortcut("-", "-"),
        TerminalShortcut("HOME", "\u001b[H", description = "Home"),
        TerminalShortcut("END", "\u001b[F", description = "End"),
        TerminalShortcut("PGUP", "\u001b[5~", description = "Page up"),
        TerminalShortcut("PGDN", "\u001b[6~", description = "Page down"),
        TerminalShortcut("TAB", "\t", description = "Tab"),
        TerminalShortcut("S-TAB", "\u001b[Z", description = "Reverse tab"),
    ),
    listOf(
        TerminalShortcut("CTRL", modifier = TerminalModifier.CONTROL, description = "Control modifier"),
        TerminalShortcut("ALT", modifier = TerminalModifier.ALT, description = "Alt modifier"),
        TerminalShortcut("Left", "\u001b[D", icon = TerminalShortcutIcon.ARROW_LEFT, description = "Left arrow"),
        TerminalShortcut("Down", "\u001b[B", icon = TerminalShortcutIcon.ARROW_DOWN, description = "Down arrow"),
        TerminalShortcut("Up", "\u001b[A", icon = TerminalShortcutIcon.ARROW_UP, description = "Up arrow"),
        TerminalShortcut("Right", "\u001b[C", icon = TerminalShortcutIcon.ARROW_RIGHT, description = "Right arrow"),
        TerminalShortcut("Keyboard", keyboard = true, icon = TerminalShortcutIcon.KEYBOARD, description = "Toggle keyboard"),
        TerminalShortcut("Paste", paste = true, icon = TerminalShortcutIcon.PASTE, description = "Paste clipboard"),
        TerminalShortcut("End", endSession = true, icon = TerminalShortcutIcon.STOP, description = "Stop shell"),
    ),
)

@Composable
private fun TerminalShortcutRows(
    enabled: Boolean,
    keyboardVisible: Boolean,
    controlActive: Boolean,
    altActive: Boolean,
    fullscreen: Boolean,
    onWrite: (String) -> Unit,
    onKeyboard: () -> Unit,
    onToggleControl: () -> Unit,
    onToggleAlt: () -> Unit,
    onEndSessionRequest: () -> Unit,
    onActionFinished: () -> Unit,
    readClipboard: () -> String?,
    onPaste: (String) -> Unit,
) {
    val rows = if (fullscreen) TERMINAL_SHORTCUT_ROWS else TERMINAL_SHORTCUT_ROWS.mapIndexed { index, row ->
        if (index == 1) row.dropLast(1) + TerminalShortcut("Enter", "\r", description = "Enter") else row
    }
    Column(
        Modifier.fillMaxWidth().background(TerminalToolbarBackground).padding(horizontal = 4.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        rows.forEach { row ->
            Row(
                Modifier.fillMaxWidth().height(36.dp),
                horizontalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                row.forEach { shortcut ->
                    val shortcutEnabled = enabled || shortcut.endSession
                    val active = when (shortcut.modifier) {
                        TerminalModifier.CONTROL -> controlActive
                        TerminalModifier.ALT -> altActive
                        null -> shortcut.keyboard && keyboardVisible
                    }
                    val buttonColor = when {
                        active -> TerminalToolbarActiveBackground
                        shortcutEnabled -> TerminalToolbarBackground
                        else -> Color(0xFF181C1D)
                    }
                    val buttonDescription = when {
                        shortcut.keyboard && keyboardVisible -> "Hide keyboard"
                        shortcut.keyboard -> "Show keyboard"
                        shortcut.modifier == TerminalModifier.CONTROL && controlActive -> "Control modifier active"
                        shortcut.modifier == TerminalModifier.ALT && altActive -> "Alt modifier active"
                        shortcut.modifier == TerminalModifier.CONTROL -> "Control modifier"
                        shortcut.modifier == TerminalModifier.ALT -> "Alt modifier"
                        else -> shortcut.description
                    }
                    val performShortcut: () -> Unit = {
                        when {
                            shortcut.modifier == TerminalModifier.CONTROL -> onToggleControl()
                            shortcut.modifier == TerminalModifier.ALT -> onToggleAlt()
                            shortcut.keyboard -> onKeyboard()
                            shortcut.paste -> readClipboard()?.takeIf(String::isNotEmpty)?.let(onPaste)
                            shortcut.endSession -> onEndSessionRequest()
                            shortcut.input.isNotEmpty() -> onWrite(shortcut.input)
                        }
                        onActionFinished()
                    }
                    Box(
                        Modifier.weight(1f).height(36.dp).padding(horizontal = 1.dp, vertical = 1.dp)
                            .clickable(enabled = shortcutEnabled, role = Role.Button, onClick = performShortcut)
                            .clearAndSetSemantics {
                                contentDescription = buttonDescription
                                role = Role.Button
                                if (shortcutEnabled) {
                                    onClick(label = buttonDescription) {
                                        performShortcut()
                                        true
                                    }
                                } else {
                                    disabled()
                                }
                            }
                            .clip(RoundedCornerShape(5.dp))
                            .background(buttonColor)
                            .border(
                                width = 1.dp,
                                color = if (active) TerminalToolbarActiveBorder else if (enabled) TerminalToolbarBorder else Color(0xFF292E30),
                                shape = RoundedCornerShape(5.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (shortcut.icon != null) {
                            TerminalShortcutGlyph(
                                icon = shortcut.icon,
                                tint = if (active) TerminalToolbarActiveText else if (shortcutEnabled) TerminalText else TerminalMuted,
                                modifier = Modifier.size(20.dp),
                            )
                        } else {
                            Text(
                                text = shortcut.label,
                                color = if (active) TerminalToolbarActiveText else if (shortcutEnabled) TerminalText else TerminalMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalShortcutGlyph(
    icon: TerminalShortcutIcon,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        val strokeWidth = 2f * unit
        val outline = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun point(x: Float, y: Float) = Offset(x * unit, y * unit)
        when (icon) {
            TerminalShortcutIcon.ARROW_LEFT -> {
                drawLine(tint, point(15f, 18f), point(9f, 12f), strokeWidth, cap = StrokeCap.Round)
                drawLine(tint, point(9f, 12f), point(15f, 6f), strokeWidth, cap = StrokeCap.Round)
            }
            TerminalShortcutIcon.ARROW_DOWN -> {
                drawLine(tint, point(6f, 9f), point(12f, 15f), strokeWidth, cap = StrokeCap.Round)
                drawLine(tint, point(12f, 15f), point(18f, 9f), strokeWidth, cap = StrokeCap.Round)
            }
            TerminalShortcutIcon.ARROW_UP,
            TerminalShortcutIcon.CHEVRON_UP -> {
                drawLine(tint, point(18f, 15f), point(12f, 9f), strokeWidth, cap = StrokeCap.Round)
                drawLine(tint, point(12f, 9f), point(6f, 15f), strokeWidth, cap = StrokeCap.Round)
            }
            TerminalShortcutIcon.ARROW_RIGHT -> {
                drawLine(tint, point(9f, 18f), point(15f, 12f), strokeWidth, cap = StrokeCap.Round)
                drawLine(tint, point(15f, 12f), point(9f, 6f), strokeWidth, cap = StrokeCap.Round)
            }
            TerminalShortcutIcon.CHEVRON_DOWN -> {
                drawLine(tint, point(6f, 9f), point(12f, 15f), strokeWidth, cap = StrokeCap.Round)
                drawLine(tint, point(12f, 15f), point(18f, 9f), strokeWidth, cap = StrokeCap.Round)
            }
            TerminalShortcutIcon.KEYBOARD -> {
                listOf(
                    point(10f, 8f), point(12f, 12f), point(14f, 8f), point(16f, 12f),
                    point(18f, 8f), point(6f, 8f), point(8f, 12f),
                ).forEach { center ->
                    drawCircle(tint, radius = unit, center = center)
                }
                drawLine(tint, point(7f, 16f), point(17f, 16f), strokeWidth, cap = StrokeCap.Round)
                drawRoundRect(
                    color = tint,
                    topLeft = point(2f, 5f),
                    size = Size(20f * unit, 14f * unit),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f * unit),
                    style = outline,
                )
            }
            TerminalShortcutIcon.PASTE -> {
                drawRoundRect(
                    color = tint,
                    topLeft = point(8f, 2f),
                    size = Size(8f * unit, 4f * unit),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(unit),
                    style = outline,
                )
                val sheetPath = androidx.compose.ui.graphics.Path().apply {
                    moveTo(point(16f, 4f).x, point(16f, 4f).y)
                    lineTo(point(18f, 4f).x, point(18f, 4f).y)
                    quadraticTo(point(20f, 4f).x, point(20f, 4f).y, point(20f, 6f).x, point(20f, 6f).y)
                    lineTo(point(20f, 11f).x, point(20f, 11f).y)
                    moveTo(point(8f, 4f).x, point(8f, 4f).y)
                    lineTo(point(6f, 4f).x, point(6f, 4f).y)
                    quadraticTo(point(4f, 4f).x, point(4f, 4f).y, point(4f, 6f).x, point(4f, 6f).y)
                    lineTo(point(4f, 20f).x, point(4f, 20f).y)
                    quadraticTo(point(4f, 22f).x, point(4f, 22f).y, point(6f, 22f).x, point(6f, 22f).y)
                    lineTo(point(11f, 22f).x, point(11f, 22f).y)
                }
                drawPath(sheetPath, tint, style = outline)
                val pastedPath = androidx.compose.ui.graphics.Path().apply {
                    moveTo(point(15f, 18f).x, point(15f, 18f).y)
                    lineTo(point(17f, 20f).x, point(17f, 20f).y)
                    lineTo(point(21f, 16f).x, point(21f, 16f).y)
                    moveTo(point(16f, 12f).x, point(16f, 12f).y)
                    lineTo(point(20f, 12f).x, point(20f, 12f).y)
                    quadraticTo(point(22f, 12f).x, point(22f, 12f).y, point(22f, 14f).x, point(22f, 14f).y)
                    lineTo(point(22f, 20f).x, point(22f, 20f).y)
                    quadraticTo(point(22f, 22f).x, point(22f, 22f).y, point(20f, 22f).x, point(20f, 22f).y)
                    lineTo(point(14f, 22f).x, point(14f, 22f).y)
                    quadraticTo(point(12f, 22f).x, point(12f, 22f).y, point(12f, 20f).x, point(12f, 20f).y)
                    lineTo(point(12f, 16f).x, point(12f, 16f).y)
                }
                drawPath(pastedPath, tint, style = outline)
            }
            TerminalShortcutIcon.STOP -> {
                drawCircle(tint, radius = 10f * unit, center = point(12f, 12f), style = outline)
                drawRoundRect(
                    color = tint,
                    topLeft = point(9f, 9f),
                    size = Size(6f * unit, 6f * unit),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1f * unit),
                    style = outline,
                )
            }
        }
    }
}
private fun terminalInputWithModifiers(input: String, control: Boolean, alt: Boolean): String {
    if (input.isEmpty() || (!control && !alt)) return input

    val modifierParameter = when {
        control && alt -> 7
        control -> 5
        else -> 3
    }
    val arrow = when (input) {
        "\u001b[A" -> "A"
        "\u001b[B" -> "B"
        "\u001b[C" -> "C"
        "\u001b[D" -> "D"
        "\u001b[H" -> "H"
        "\u001b[F" -> "F"
        else -> null
    }
    if (arrow != null) return "\u001b[1;$modifierParameter$arrow"

    val page = when (input) {
        "\u001b[5~" -> "5"
        "\u001b[6~" -> "6"
        else -> null
    }
    if (page != null) return "\u001b[$page;$modifierParameter~"

    val modifiedInput = if (control && input.length == 1) {
        terminalControlCharacter(input[0])?.toString() ?: input
    } else {
        input
    }
    return if (alt && !modifiedInput.startsWith('\u001b')) "\u001b$modifiedInput" else modifiedInput
}

private fun terminalControlCharacter(character: Char): Char? = when {
    character in 'a'..'z' -> (character.code - 'a'.code + 1).toChar()
    character in 'A'..'Z' -> (character.code - 'A'.code + 1).toChar()
    character == ' ' || character == '2' -> '\u0000'
    character == '[' || character == '3' -> '\u001b'
    character == '\\' || character == '4' -> '\u001c'
    character == ']' || character == '5' -> '\u001d'
    character == '^' || character == '6' -> '\u001e'
    character == '_' || character == '7' || character == '/' -> '\u001f'
    character == '8' || character == '?' -> '\u007f'
    else -> null
}

private fun terminalPhaseLabel(phase: String, readOnly: Boolean, demo: Boolean): String = when {
    demo -> "Preview"
    readOnly || phase.contains("read-only", ignoreCase = true) -> "Locked"
    phase == "Connected" -> "Connected"
    phase == "Connecting" -> "Connecting"
    phase.startsWith("Connection lost") -> "Connection lost"
    phase.startsWith("Connection closed") -> "Disconnected"
    phase.startsWith("Process ended") -> "Session ended"
    phase == "Closed while app is in the background" -> "Disconnected"
    phase.startsWith("Interactive terminal is disabled") -> "Preview"
    phase == "Protocol issue" || phase == "Unavailable" -> "Unavailable"
    else -> "Unavailable"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProxmoxVncPanel(
    featureId: String,
    framebuffer: ProxmoxVncFramebuffer?,
    phase: String,
    error: String?,
    readOnly: Boolean,
    demo: Boolean,
    compactLayout: Boolean,
    controlsRequest: Int,
    onPressKey: (Int) -> Unit,
    onText: (String) -> Unit,
    onCtrlC: () -> Unit,
    onCtrlAltDelete: () -> Unit,
    onPointer: (buttons: Int, x: Int, y: Int) -> Unit,
    onResize: (width: Int, height: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var input by remember(featureId) { mutableStateOf("") }
    val zoomState = remember(featureId) { mutableStateOf(1f) }
    val panOffsetState = remember(featureId) { mutableStateOf(Offset.Zero) }
    val panModeState = remember(featureId) { mutableStateOf(false) }
    var zoom by zoomState
    var panOffset by panOffsetState
    var panMode by panModeState
    val compactScrollState = remember(featureId) { ScrollState(0) }
    LaunchedEffect(controlsRequest, compactLayout) {
        if (compactLayout && controlsRequest > 0) {
            withFrameNanos { }
            compactScrollState.animateScrollTo(compactScrollState.maxValue)
        }
    }
    val target = featureId.removePrefix("console:qemu:").split(':', limit = 2)
    val vm = target.lastOrNull().orEmpty()
    val node = target.firstOrNull().orEmpty()
    val connected = phase == "Connected" && !readOnly && !demo
    val renderedFramebuffer = remember(framebuffer) {
        framebuffer?.takeIf { it.width > 0 && it.height > 0 && it.pixels.size >= it.width * it.height }?.let { frame ->
            // Keep enough framebuffer detail for zoomed VM text and controls to remain legible.
            val sampleScale = minOf(1f, 1280f / frame.width, 800f / frame.height)
            val sampleColumns = (frame.width * sampleScale).toInt().coerceAtLeast(1)
            val sampleRows = (frame.height * sampleScale).toInt().coerceAtLeast(1)
            ImageBitmap(sampleColumns, sampleRows, ImageBitmapConfig.Argb8888).also { bitmap ->
                val imageCanvas = ImageCanvas(bitmap)
                val paint = Paint()
                for (row in 0 until sampleRows) {
                    val sourceY = row * frame.height / sampleRows
                    for (column in 0 until sampleColumns) {
                        val sourceX = column * frame.width / sampleColumns
                        paint.color = argbColor(frame.pixels[sourceY * frame.width + sourceX])
                        imageCanvas.drawRect(
                            Rect(column.toFloat(), row.toFloat(), (column + 1).toFloat(), (row + 1).toFloat()),
                            paint,
                        )
                    }
                }
                bitmap.prepareToDraw()
            }
        }
    }
    fun mapPointer(
        point: Offset,
        viewportWidth: Float,
        viewportHeight: Float,
        frame: ProxmoxVncFramebuffer,
        zoom: Float,
        pan: Offset,
    ): Pair<Int, Int>? {
        val scale = minOf(viewportWidth / frame.width, viewportHeight / frame.height) * zoom
        if (scale <= 0f) return null
        val displayWidth = frame.width * scale
        val displayHeight = frame.height * scale
        val x = point.x - (viewportWidth - displayWidth) / 2f - pan.x
        val y = point.y - (viewportHeight - displayHeight) / 2f - pan.y
        if (x !in 0f..displayWidth || y !in 0f..displayHeight) return null
        return (x / scale).toInt().coerceIn(0, frame.width - 1) to
            (y / scale).toInt().coerceIn(0, frame.height - 1)
    }

    fun clampPan(
        pan: Offset,
        viewportWidth: Float,
        viewportHeight: Float,
        frame: ProxmoxVncFramebuffer,
        zoom: Float,
    ): Offset {
        val scale = minOf(viewportWidth / frame.width, viewportHeight / frame.height) * zoom
        val maxX = maxOf(0f, (frame.width * scale - viewportWidth) / 2f)
        val maxY = maxOf(0f, (frame.height * scale - viewportHeight) / 2f)
        return Offset(pan.x.coerceIn(-maxX, maxX), pan.y.coerceIn(-maxY, maxY))
    }

    fun setZoom(value: Float) {
        zoom = value.coerceIn(1f, 4f)
        if (zoom == 1f) {
            panOffset = Offset.Zero
            panMode = false
        }
    }

    BoxWithConstraints(modifier) {
    val compactViewportHeight = if (maxWidth > maxHeight) {
        // Landscape has very little vertical space, so reserve that space for the guest display.
        // Controls remain reachable below it in the compact screen's vertical scroll.
        minOf(maxHeight, 340.dp)
    } else {
        minOf(
            maxHeight,
            (maxHeight - 250.dp).coerceAtLeast(160.dp),
            320.dp,
        )
    }
    val compactScroll = if (compactLayout) Modifier.verticalScroll(compactScrollState) else Modifier
    Column(Modifier.fillMaxSize().padding(bottom = 6.dp).then(compactScroll), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Card(
            modifier = if (compactLayout) Modifier.fillMaxWidth().height(compactViewportHeight) else Modifier.fillMaxWidth().weight(1f),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF080D0F)),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("VM $vm · $node", color = Paper, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(phase, color = if (connected) Mint else Amber, fontSize = 11.sp, maxLines = 1)
                }
                if (error != null) ErrorBanner(error)
                BoxWithConstraints(
                    Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(8.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    val density = LocalDensity.current.density
                    val requestWidth = (maxWidth.value * density).toInt().coerceIn(320, 1920)
                    val requestHeight = (maxHeight.value * density).toInt().coerceIn(240, 1200)
                    LaunchedEffect(connected, requestWidth, requestHeight) {
                        if (connected) onResize(requestWidth, requestHeight)
                    }
                    LaunchedEffect(zoom, framebuffer, maxWidth, maxHeight) {
                        val frame = framebuffer ?: return@LaunchedEffect
                        val viewportWidth = maxWidth.value * density
                        val viewportHeight = maxHeight.value * density
                        val clamped = clampPan(panOffset, viewportWidth, viewportHeight, frame, zoom)
                        if (clamped != panOffset) panOffset = clamped
                    }
                    val pointerInputEnabled = connected && framebuffer != null && renderedFramebuffer != null
                    val pointerInputModifier = if (pointerInputEnabled) {
                        Modifier.pointerInput(framebuffer?.width, framebuffer?.height, pointerInputEnabled, panMode) {
                            detectTapGestures(
                                onTap = { point ->
                                    val frame = framebuffer ?: return@detectTapGestures
                                    val remotePoint = mapPointer(
                                        point, size.width.toFloat(), size.height.toFloat(), frame,
                                        zoomState.value, panOffsetState.value,
                                    )
                                    if (connected && !panModeState.value && remotePoint != null) {
                                        onPointer(1, remotePoint.first, remotePoint.second)
                                        onPointer(0, remotePoint.first, remotePoint.second)
                                    }
                                },
                                onLongPress = { point ->
                                    val frame = framebuffer ?: return@detectTapGestures
                                    val remotePoint = mapPointer(
                                        point, size.width.toFloat(), size.height.toFloat(), frame,
                                        zoomState.value, panOffsetState.value,
                                    )
                                    if (connected && !panModeState.value && remotePoint != null) {
                                        onPointer(4, remotePoint.first, remotePoint.second)
                                        onPointer(0, remotePoint.first, remotePoint.second)
                                    }
                                },
                            )
                        }.pointerInput(framebuffer?.width, framebuffer?.height, pointerInputEnabled, panMode) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val frame = framebuffer ?: return@awaitEachGesture
                                val panGesture = panModeState.value && zoomState.value > 1f
                                val remoteStart = mapPointer(
                                    down.position,
                                    size.width.toFloat(),
                                    size.height.toFloat(),
                                    frame,
                                    zoomState.value,
                                    panOffsetState.value,
                                ) ?: return@awaitEachGesture
                                if (!panGesture && !connected) return@awaitEachGesture

                                var pointerX = remoteStart.first
                                var pointerY = remoteStart.second
                                var accepted = false
                                val dragStart = awaitTouchSlopOrCancellation(down.id) { change, overSlop ->
                                    change.consume()
                                    accepted = true
                                    if (panGesture) {
                                        panOffsetState.value = clampPan(
                                            panOffsetState.value + overSlop,
                                            size.width.toFloat(),
                                            size.height.toFloat(),
                                            frame,
                                            zoomState.value,
                                        )
                                    } else {
                                        onPointer(1, pointerX, pointerY)
                                    }
                                }
                                if (dragStart != null && accepted) {
                                    try {
                                        drag(down.id) { change ->
                                            if (panGesture) {
                                                panOffsetState.value = clampPan(
                                                    panOffsetState.value + change.positionChange(),
                                                    size.width.toFloat(),
                                                    size.height.toFloat(),
                                                    frame,
                                                    zoomState.value,
                                                )
                                            } else {
                                                mapPointer(
                                                    change.position,
                                                    size.width.toFloat(),
                                                    size.height.toFloat(),
                                                    frame,
                                                    zoomState.value,
                                                    panOffsetState.value,
                                                )?.let { remotePoint ->
                                                    pointerX = remotePoint.first
                                                    pointerY = remotePoint.second
                                                    onPointer(1, pointerX, pointerY)
                                                }
                                            }
                                            change.consume()
                                        }
                                    } finally {
                                        if (!panGesture) onPointer(0, pointerX, pointerY)
                                    }
                                }
                            }
                        }
                    } else Modifier
                    val canvasSemantics = Modifier.semantics {
                        contentDescription = when {
                            pointerInputEnabled -> "Live VM display. Tap to click the center. Drag inside the guest image to move the pointer."
                            demo -> "Demo VM display. No live server connection is available."
                            readOnly -> "VM display unavailable while read-only mode is on."
                            else -> "VM display. Connect to a Proxmox server to interact with this guest."
                        }
                        if (pointerInputEnabled) {
                            onClick(label = "Click center of VM display") {
                                val frame = framebuffer ?: return@onClick false
                                val centerX = frame.width / 2
                                val centerY = frame.height / 2
                                onPointer(1, centerX, centerY)
                                onPointer(0, centerX, centerY)
                                true
                            }
                        }
                    }
                    Canvas(Modifier.fillMaxSize().then(pointerInputModifier).then(canvasSemantics)) {
                        drawRect(Color.Black)
                        val bitmap = renderedFramebuffer
                        if (bitmap != null && size.width > 0f && size.height > 0f) {
                            val scale = minOf(size.width / bitmap.width, size.height / bitmap.height) * zoom
                            val displayWidth = bitmap.width * scale
                            val displayHeight = bitmap.height * scale
                            val left = (size.width - displayWidth) / 2f + panOffset.x
                            val top = (size.height - displayHeight) / 2f + panOffset.y
                            drawImage(
                                image = bitmap,
                                dstOffset = IntOffset(left.toInt(), top.toInt()),
                                dstSize = IntSize(displayWidth.toInt(), displayHeight.toInt()),
                                filterQuality = FilterQuality.Medium,
                            )
                        }
                    }
                    if (framebuffer == null) {
                        Text(
                            when {
                                demo -> "Demo preview · no server connection"
                                readOnly -> "Unlock read-only mode to open a console"
                                phase == "Connecting" -> "Opening secure Proxmox console…"
                                else -> "No framebuffer received. Refresh to reconnect."
                            },
                            color = Muted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(18.dp),
                        )
                    }
                }
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedButton(
                onClick = { setZoom(zoom - .25f) },
                enabled = renderedFramebuffer != null && zoom > 1f,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                shape = RoundedCornerShape(9.dp),
            ) { Text("−", color = if (renderedFramebuffer != null && zoom > 1f) Mint else Muted, fontSize = 14.sp) }
            Text("${(zoom * 100).toInt()}%", color = Paper, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            OutlinedButton(
                onClick = { setZoom(zoom + .25f) },
                enabled = renderedFramebuffer != null && zoom < 4f,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                shape = RoundedCornerShape(9.dp),
            ) { Text("+", color = if (renderedFramebuffer != null && zoom < 4f) Mint else Muted, fontSize = 14.sp) }
            OutlinedButton(
                onClick = { setZoom(1f) },
                enabled = zoom > 1f || panOffset != Offset.Zero,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                shape = RoundedCornerShape(9.dp),
            ) { Text("Fit", color = if (zoom > 1f || panOffset != Offset.Zero) Mint else Muted, fontSize = 12.sp) }
            OutlinedButton(
                onClick = { panMode = !panMode },
                enabled = renderedFramebuffer != null && zoom > 1f,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                shape = RoundedCornerShape(9.dp),
            ) { Text(if (panMode) "Pan on" else "Pan view", color = if (renderedFramebuffer != null && zoom > 1f) Mint else Muted, fontSize = 12.sp) }
        }
        Text(
            when {
                panMode -> "Pan mode · drag to move the VM view; turn it off to send mouse input."
                compactLayout -> "VM input · tap or drag to control the desktop."
                else -> "VM input · tap or drag. Zoom in to make desktop controls easier to hit."
            },
            color = Muted,
            fontSize = if (compactLayout) 11.sp else 12.sp,
            lineHeight = if (compactLayout) 14.sp else 16.sp,
        )
        if (compactLayout) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(
                    "Esc" to 0xff1b,
                    "Tab" to 0xff09,
                    "Enter" to 0xff0d,
                    "Backspace" to 0xff08,
                    "↑" to 0xff52,
                    "↓" to 0xff54,
                    "←" to 0xff51,
                    "→" to 0xff53,
                ).forEach { (label, keySym) ->
                    OutlinedButton(onClick = { onPressKey(keySym) }, enabled = connected, shape = RoundedCornerShape(8.dp)) {
                        Text(label, color = if (connected) Mint else Muted, fontSize = 11.sp)
                    }
                }
                OutlinedButton(onClick = onCtrlC, enabled = connected, shape = RoundedCornerShape(8.dp)) {
                    Text("Ctrl+C", color = if (connected) Mint else Muted, fontSize = 11.sp)
                }
                OutlinedButton(onClick = onCtrlAltDelete, enabled = connected, shape = RoundedCornerShape(8.dp)) {
                    Text("Ctrl+Alt+Del", color = if (connected) Mint else Muted, fontSize = 11.sp)
                }
            }
        } else {
            Text("Swipe for more VM keys →", color = Muted, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "Esc" to 0xff1b,
                    "Tab" to 0xff09,
                    "Enter" to 0xff0d,
                    "Backspace" to 0xff08,
                    "↑" to 0xff52,
                    "↓" to 0xff54,
                    "←" to 0xff51,
                    "→" to 0xff53,
                ).forEach { (label, keySym) ->
                    OutlinedButton(onClick = { onPressKey(keySym) }, enabled = connected, shape = RoundedCornerShape(8.dp)) {
                        Text(label, color = if (connected) Mint else Muted, fontSize = 11.sp)
                    }
                }
                OutlinedButton(onClick = onCtrlC, enabled = connected, shape = RoundedCornerShape(8.dp)) {
                    Text("Ctrl+C", color = if (connected) Mint else Muted, fontSize = 11.sp)
                }
                OutlinedButton(onClick = onCtrlAltDelete, enabled = connected, shape = RoundedCornerShape(8.dp)) {
                    Text("Ctrl+Alt+Del", color = if (connected) Mint else Muted, fontSize = 11.sp)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("Type to send to VM") },
                singleLine = true,
                enabled = connected,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = { onText(input); input = "" },
                enabled = connected && input.isNotEmpty(),
                shape = RoundedCornerShape(9.dp),
            ) { Text("Send", color = if (connected && input.isNotEmpty()) Mint else Muted) }
        }
    }
    }
}

private fun argbColor(value: Int): Color = Color(
    red = ((value ushr 16) and 0xff) / 255f,
    green = ((value ushr 8) and 0xff) / 255f,
    blue = (value and 0xff) / 255f,
    alpha = ((value ushr 24) and 0xff) / 255f,
)

private fun vncKeySym(character: Char): Int = when (character) {
    '\n', '\r' -> 0xff0d
    '\t' -> 0xff09
    '\b' -> 0xff08
    else -> character.code.takeIf { it <= 0xff } ?: (0x01000000 or character.code)
}

private fun cleanTerminalOutput(value: String): String = value
    .replace(Regex("\\u001B\\[[0-?]*[ -/]*[@-~]"), "")
    .replace(Regex("\\u001B\\].*?(?:\\u0007|\\u001B\\\\)"), "")
    .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), "")
    .replace("\r\n", "\n")
    .replace('\r', '\n')

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KubernetesWorkloadCounts(items: List<FeatureItem>) {
    val typeLabels = listOf(
        "Pod" to "pod",
        "Deployment" to "deployment",
        "StatefulSet" to "stateful set",
        "DaemonSet" to "daemon set",
        "Job" to "job",
        "CronJob" to "cron job",
    )
    val counts = items.groupingBy { it.fields["Kind"] }.eachCount()
    val visibleCounts = typeLabels.mapNotNull { (kind, label) ->
        counts[kind]?.let { count -> "$count ${if (count == 1) label else "${label}s"}" }
    }
    if (visibleCounts.isEmpty()) return

    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        visibleCounts.forEach { label ->
            Surface(color = Raised, shape = CircleShape) {
                Text(label, color = Paper, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
    }
}

@Composable
private fun KubernetesWorkloadCard(
    item: FeatureItem,
    actions: List<ActionSpec>,
    actionsEnabled: Boolean,
    openEnabled: Boolean,
    onOpen: () -> Unit,
    onAction: (ActionSpec) -> Unit,
) {
    val kind = item.fields["Kind"]?.takeIf(String::isNotBlank) ?: when (item.id.substringBefore('/')) {
        "deployments" -> "Deployment"
        "statefulsets" -> "StatefulSet"
        "daemonsets" -> "DaemonSet"
        "pods" -> "Pod"
        "jobs" -> "Job"
        "cronjobs" -> "CronJob"
        else -> "Workload"
    }
    val namespace = item.fields["Namespace"]?.takeIf(String::isNotBlank) ?: "default"
    val ready = item.fields["Ready replicas"]?.toIntOrNull()?.coerceAtLeast(0)
    val desired = item.fields["Desired replicas"]?.toIntOrNull()?.coerceAtLeast(0)
    val isReplicaController = kind in setOf("Deployment", "StatefulSet", "DaemonSet")
    val displayedStatus = when {
        kind == "DaemonSet" && desired == 0 -> "No nodes"
        isReplicaController && desired == 0 -> "Scaled to zero"
        else -> item.status
    }
    val progress = if (isReplicaController && ready != null && desired != null && desired > 0) {
        (ready.toFloat() / desired).coerceIn(0f, 1f)
    } else null
    val progressTint = when {
        item.status in setOf("Failed", "Unavailable", "CrashLoopBackOff", "ImagePullBackOff", "Unschedulable") -> Red
        item.status == "Progressing" || item.status == "Pending" -> Amber
        progress != null && ready != null && desired != null && ready >= desired -> Mint
        progress != null -> Amber
        else -> Mint
    }
    val secondaryDetail = when (kind) {
        "Pod" -> buildList {
            item.fields["Scheduling"]?.takeIf(String::isNotBlank)?.let(::add)
            item.fields["Restarts"]?.toIntOrNull()?.takeIf { it > 0 }?.let { add("$it restarts") }
        }.joinToString(" · ").takeIf(String::isNotBlank)
        "Job" -> {
            val succeeded = item.fields["Succeeded"]?.toIntOrNull()
            val failed = item.fields["Failed"]?.toIntOrNull()
            if (succeeded == null && failed == null) null
            else "${succeeded ?: 0} succeeded · ${failed ?: 0} failed"
        }
        "CronJob" -> item.fields["Schedule"]?.takeIf(String::isNotBlank)?.let { "Schedule · $it" }
        else -> null
    }
    var menuExpanded by remember(item.id) { mutableStateOf(false) }
    val cardContent: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.title,
                    color = Paper,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (actions.isNotEmpty()) {
                    Box {
                        IconActionButton(
                            label = "Actions for ${item.title}",
                            icon = ToolbarIcon.MORE,
                            iconTint = Muted,
                            buttonSize = 48.dp,
                            onClick = { menuExpanded = true },
                        )
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            actions.forEach { action ->
                                DropdownMenuItem(
                                    text = { Text(action.label, color = Paper) },
                                    enabled = actionsEnabled || action.id.startsWith("nav."),
                                    onClick = {
                                        menuExpanded = false
                                        onAction(action)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$namespace · $kind",
                    color = Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                displayedStatus?.let { status -> StatusTag(status) }
            }
            when {
                progress != null && ready != null && desired != null -> {
                    Text(
                        "$ready / $desired ready",
                        color = progressTint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Raised)
                            .semantics {
                                contentDescription = "Replica readiness: $ready of $desired ready"
                                progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                            },
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(5.dp))
                                .background(progressTint),
                        )
                    }
                }
                isReplicaController && desired == 0 -> Text(
                    if (kind == "DaemonSet") "No eligible nodes" else "No replicas requested",
                    color = Muted,
                    fontSize = 12.sp,
                )
                isReplicaController -> Text("Replica readiness unavailable", color = Muted, fontSize = 12.sp)
                secondaryDetail != null -> Text(
                    secondaryDetail,
                    color = if (kind == "Pod" && secondaryDetail.contains("Unschedulable")) Red else Muted,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (openEnabled) {
        Card(
            onClick = onOpen,
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(14.dp),
            content = { cardContent() },
        )
    } else {
        Card(
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(14.dp),
            content = { cardContent() },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeatureItemCard(
    profile: ConnectionProfile,
    featureId: String,
    item: FeatureItem,
    openRoute: String?,
    actions: List<ActionSpec>,
    actionsEnabled: Boolean,
    onOpen: () -> Unit,
    onAction: (ActionSpec) -> Unit,
    hierarchyPrefix: String? = null,
) {
    val cloudflareFeatureBase = featureId.substringBefore(':').substringBefore('?')
    val cloudflareApplicationListCard = profile.product == ProductId.CLOUDFLARE && cloudflareFeatureBase == "access-apps"
    val cloudflarePolicyCard = profile.product == ProductId.CLOUDFLARE &&
        featureId.substringBefore(':').substringBefore('?') in setOf("access-application", "access-policies")
    val cloudflareAccessRequestCard = profile.product == ProductId.CLOUDFLARE &&
        featureId.substringBefore(':').substringBefore('?') == "access-logs"
    val cloudflareJitRequestCard = profile.product == ProductId.CLOUDFLARE &&
        featureId.substringBefore(':').substringBefore('?') == "access-jit-requests"
    val cloudflareServiceTokenCard = profile.product == ProductId.CLOUDFLARE &&
        featureId.substringBefore(':').substringBefore('?') == "service-tokens"
    var cloudflarePolicyDetailsExpanded by remember(featureId, item.id) { mutableStateOf(false) }
    var cloudflareAccessDetailsExpanded by remember(featureId, item.id) { mutableStateOf(false) }
    var cloudflareJitDetailsExpanded by remember(featureId, item.id) { mutableStateOf(false) }
    var cloudflareServiceTokenDetailsExpanded by remember(featureId, item.id) { mutableStateOf(false) }
    var cloudflareApplicationActionsExpanded by remember(featureId, item.id) { mutableStateOf(false) }
    val cloudflareAccessDetailFields = item.fields.filterKeys {
        it in setOf("Action", "Identity provider", "Country", "IP address", "Ray ID", "Time")
    }.filterValues { !it.isNullOrBlank() }
    val cloudflareJitDetailFields = item.fields.filterKeys {
        it in setOf("Application audience", "Approvals received", "Approvers", "Purpose", "Created", "Expires")
    }.filterValues { !it.isNullOrBlank() }
    val cloudflareServiceTokenDetailFields = item.fields.filterKeys {
        it in setOf("Token ID", "Client ID", "Duration", "Last seen", "Enabled", "Leak reported", "Leak reporter", "Leak report")
    }.filterValues { !it.isNullOrBlank() }
    val cloudflarePolicyJsonFields = item.fields.filterKeys {
        it in setOf("Include rules JSON", "Exclude rules JSON", "Require rules JSON", "Advanced settings JSON")
    }.filterValues { !it.isNullOrBlank() }
    val card: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                hierarchyPrefix?.let {
                    Text(it, color = Muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text(item.title, color = Paper, fontWeight = FontWeight.Medium)
                    item.subtitle?.let { Text(it, color = Muted, fontSize = 12.sp, maxLines = 2) }
                    if (cloudflareApplicationListCard) {
                        item.fields["Session duration"]?.takeIf(String::isNotBlank)?.let {
                            Text("$it session", color = Muted, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
                item.status?.let {
                    if (cloudflareApplicationListCard) {
                        CloudflareApplicationTypeTag(item.fields["Type"] ?: it)
                    } else if (cloudflarePolicyCard) {
                        CloudflareAccessPolicyDecisionTag(item.fields["Decision"] ?: it)
                    } else {
                        StatusTag(it)
                    }
                }
            }
            item.progressPercent?.toFloat()?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)?.let { progress ->
                Spacer(Modifier.height(9.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Raised)
                        .semantics {
                            contentDescription = "${item.title}: ${item.subtitle.orEmpty()}, ${formatPercent(progress * 100.0)} used"
                            progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                        },
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress)
                            .height(7.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(metricColor(progress)),
                    )
                }
            }
            val compactCpanelMailbox = profile.product == ProductId.CPANEL && featureId == "email"
            val compactKubernetesObject = profile.product == ProductId.KUBERNETES && featureId.startsWith("resource:")
            val visibleItemFields = when {
                compactCpanelMailbox || compactKubernetesObject -> emptyMap()
                cloudflareApplicationListCard -> emptyMap()
                cloudflareAccessRequestCard || cloudflareJitRequestCard || cloudflareServiceTokenCard -> emptyMap()
                profile.product == ProductId.CLOUDFLARE && featureId == "zero-trust" -> emptyMap()
                profile.product == ProductId.CLOUDFLARE && cloudflareFeatureBase == "access-users" -> item.fields.filterKeys {
                    it == "Seats"
                }
                profile.product == ProductId.CLOUDFLARE && cloudflareFeatureBase == "access-user" -> item.fields.filterKeys {
                    item.fields["Authenticator ID"] != null && it in setOf("Added", "Last used")
                }
                cloudflarePolicyCard -> item.fields.filterKeys {
                    it !in setOf(
                        "Feature route", "Create options JSON", "Edit payload JSON", "Include rules JSON", "Exclude rules JSON",
                        "Require rules JSON", "Include rules input", "Exclude rules input", "Require rules input",
                        "Advanced settings JSON", "Policy ID", "Decision", "Include rules", "Exclude rules",
                        "Require rules", "Account ID", "Parent app ID", "Reusable",
                    )
                }
                profile.product == ProductId.CLOUDFLARE && cloudflareFeatureBase == "dlp-custom-entries" -> item.fields.filterKeys {
                    it in setOf("Description", "Regex")
                }
                profile.product == ProductId.CLOUDFLARE && cloudflareFeatureBase == "dlp-profiles" -> item.fields.filterKeys {
                    it in setOf("Description", "Allowed match count", "Confidence threshold")
                }
                profile.product == ProductId.CLOUDFLARE && cloudflareFeatureBase == "dlp-data-classes" -> item.fields.filterKeys {
                    it == "Description"
                }
                else -> item.fields.filterKeys { it !in setOf("Feature route", "Create options JSON", "Edit payload JSON") }
            }
            if (visibleItemFields.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                visibleItemFields.filterValues { it != null }.forEach { (key, value) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text(key, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(value.orEmpty(), color = Paper, fontSize = 12.sp, modifier = Modifier.weight(1.5f), maxLines = 3)
                    }
                }
            }
            if (cloudflareAccessRequestCard && cloudflareAccessDetailFields.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                InfraOpsExpandableSection(
                    title = "Request details",
                    detail = "${cloudflareAccessDetailFields.size} fields",
                    expanded = cloudflareAccessDetailsExpanded,
                    onClick = { cloudflareAccessDetailsExpanded = !cloudflareAccessDetailsExpanded },
                )
                if (cloudflareAccessDetailsExpanded) {
                    Card(colors = CardDefaults.cardColors(containerColor = Raised), shape = RoundedCornerShape(11.dp)) {
                        Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            cloudflareAccessDetailFields.forEach { (key, value) ->
                                Row(Modifier.fillMaxWidth()) {
                                    Text(key, color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    Text(value.orEmpty(), color = Paper, fontSize = 12.sp, modifier = Modifier.weight(1.5f))
                                }
                            }
                        }
                    }
                }
            }
            if (cloudflareJitRequestCard && cloudflareJitDetailFields.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                InfraOpsExpandableSection(
                    title = "Approvals & purpose",
                    detail = "${cloudflareJitDetailFields.size} fields",
                    expanded = cloudflareJitDetailsExpanded,
                    onClick = { cloudflareJitDetailsExpanded = !cloudflareJitDetailsExpanded },
                )
                if (cloudflareJitDetailsExpanded) {
                    Card(colors = CardDefaults.cardColors(containerColor = Raised), shape = RoundedCornerShape(11.dp)) {
                        Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            cloudflareJitDetailFields.forEach { (key, value) ->
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(key, color = Muted, fontSize = 11.sp)
                                    Text(value.orEmpty(), color = Paper, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
            if (cloudflareServiceTokenCard && cloudflareServiceTokenDetailFields.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                InfraOpsExpandableSection(
                    title = "Token details",
                    detail = "${cloudflareServiceTokenDetailFields.size} fields",
                    expanded = cloudflareServiceTokenDetailsExpanded,
                    onClick = { cloudflareServiceTokenDetailsExpanded = !cloudflareServiceTokenDetailsExpanded },
                )
                if (cloudflareServiceTokenDetailsExpanded) {
                    Card(colors = CardDefaults.cardColors(containerColor = Raised), shape = RoundedCornerShape(11.dp)) {
                        Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            cloudflareServiceTokenDetailFields.forEach { (key, value) ->
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(key, color = Muted, fontSize = 11.sp)
                                    SelectionContainer {
                                        Text(value.orEmpty(), color = Paper, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (cloudflarePolicyCard && cloudflarePolicyJsonFields.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                InfraOpsExpandableSection(
                    title = "Policy rule JSON",
                    detail = "${cloudflarePolicyJsonFields.size} sections",
                    expanded = cloudflarePolicyDetailsExpanded,
                    onClick = { cloudflarePolicyDetailsExpanded = !cloudflarePolicyDetailsExpanded },
                )
                if (cloudflarePolicyDetailsExpanded) {
                    Card(colors = CardDefaults.cardColors(containerColor = Raised), shape = RoundedCornerShape(11.dp)) {
                        Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            cloudflarePolicyJsonFields.forEach { (key, value) ->
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(key.removeSuffix(" JSON"), color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    SelectionContainer {
                                        Text(
                                            value.orEmpty(), color = Paper, fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp, lineHeight = 14.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (compactCpanelMailbox) {
                CpanelMailboxStorage(item)
            }
            val visibleActions = actions.filter { action ->
                action.id !in setOf("nav.terminal", "nav.console") || actionsEnabled
            }
            if (openRoute != null || visibleActions.isNotEmpty()) {
                Spacer(Modifier.height(9.dp))
                if (cloudflareApplicationListCard) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (openRoute != null) OutlinedButton(
                            onClick = onOpen,
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Details", color = Mint, fontSize = 12.sp)
                        }
                        if (visibleActions.isNotEmpty()) Box(Modifier.weight(1f)) {
                            OutlinedButton(
                                onClick = { cloudflareApplicationActionsExpanded = true },
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Actions", color = Mint, fontSize = 12.sp)
                            }
                            DropdownMenu(
                                expanded = cloudflareApplicationActionsExpanded,
                                onDismissRequest = { cloudflareApplicationActionsExpanded = false },
                            ) {
                                visibleActions.forEach { action ->
                                    val enabled = actionsEnabled || action.id.startsWith("nav.")
                                    DropdownMenuItem(
                                        text = { Text(action.label, color = if (enabled) Paper else Muted) },
                                        enabled = enabled,
                                        onClick = {
                                            cloudflareApplicationActionsExpanded = false
                                            onAction(action)
                                        },
                                    )
                                }
                            }
                        }
                    }
                } else FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (openRoute != null) OutlinedButton(onClick = onOpen, shape = RoundedCornerShape(9.dp)) {
                        Text(openLabel(profile, featureId, item), color = Mint, fontSize = 12.sp)
                    }
                    visibleActions.forEach { action ->
                        OutlinedButton(
                            onClick = { onAction(action) },
                            enabled = actionsEnabled || action.id.startsWith("nav."),
                            shape = RoundedCornerShape(9.dp),
                        ) { Text(action.label, color = if (actionsEnabled || action.id.startsWith("nav.")) Mint else Muted, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
    if (openRoute != null) {
        Card(onClick = onOpen, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp), content = { card() })
    } else {
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp), content = { card() })
    }
}

@Composable
private fun CpanelMailboxStorage(item: FeatureItem) {
    val usedBytes = item.fields["Disk used bytes"]?.toLongOrNull()?.takeIf { it >= 0L }
    val quotaBytes = item.fields["Quota bytes"]?.toLongOrNull()?.takeIf { it >= 0L }
    val progress = if (quotaBytes != null && quotaBytes > 0L) byteProgress(usedBytes, quotaBytes) else null
    val overQuota = usedBytes != null && quotaBytes != null && quotaBytes > 0L && usedBytes > quotaBytes
    val usageColor = when {
        overQuota || progress != null && progress >= .9f -> Red
        progress != null && progress >= .75f -> Amber
        progress != null -> Mint
        else -> Muted
    }
    val storageLabel = when {
        usedBytes != null && quotaBytes != null && quotaBytes > 0L -> "${formatBytes(usedBytes)} / ${formatBytes(quotaBytes)}"
        usedBytes != null && quotaBytes == 0L -> "${formatBytes(usedBytes)} · Unlimited"
        usedBytes != null -> "${formatBytes(usedBytes)} used"
        quotaBytes != null && quotaBytes > 0L -> "${formatBytes(quotaBytes)} limit · Usage unavailable"
        else -> "Usage unavailable"
    }
    Spacer(Modifier.height(7.dp))
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    overQuota -> "Over quota"
                    progress != null -> "${formatPercent(progress * 100.0)} used"
                    else -> "Storage"
                },
                color = usageColor,
                fontSize = 11.sp,
                fontWeight = if (progress != null || overQuota) FontWeight.SemiBold else FontWeight.Normal,
            )
            Spacer(Modifier.weight(1f))
            Text(
                storageLabel,
                color = Paper,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (progress != null) {
            Box(
                Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))
                    .background(Raised)
                    .semantics {
                        contentDescription = buildString {
                            append("Mailbox storage: ${formatBytes(usedBytes ?: 0L)} of ${formatBytes(quotaBytes ?: 0L)}")
                            if (overQuota) append(", over quota")
                            else progress?.let { append(", ${formatPercent(it * 100.0)} used") }
                        }
                        progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                    },
            ) {
                Box(
                    Modifier.fillMaxWidth(progress).fillMaxHeight().clip(RoundedCornerShape(4.dp))
                        .background(usageColor),
                )
            }
        }
    }
}

private fun proxmoxRouteContext(featureId: String, prefix: String): Map<String, String>? {
    val parts = featureId.removePrefix("$prefix:").split(':')
    if (parts.size != 3 || parts.any(String::isBlank) || parts[1] !in setOf("qemu", "lxc") || parts[2].toIntOrNull() == null) return null
    return mapOf("node" to parts[0], "kind" to parts[1], "vmid" to parts[2])
}

private fun proxmoxDeviceEntries(value: String?): List<Pair<String, String>> = value.orEmpty().lines().mapNotNull { line ->
    val separator = line.indexOf(':')
    if (separator <= 0) return@mapNotNull null
    val key = line.substring(0, separator).trim()
    val config = line.substring(separator + 1).trim()
    key.takeIf { it.isNotBlank() }?.let { it to config }
}

private fun proxmoxGuestActionOptions(content: FeatureContent?): Map<String, List<String>> {
    val source = content?.fields?.get("Guest action options JSON") ?: return emptyMap()
    val value = runCatching { Json.parseToJsonElement(source).jsonObject }.getOrNull() ?: return emptyMap()
    return listOf("diskStorage", "moveStorage", "bridges", "isos").associateWith { key ->
        val entries = value[key] as? JsonArray ?: return@associateWith emptyList()
        entries.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }.distinct()
    }
}

private fun proxmoxGuestDetailActions(featureId: String, content: FeatureContent?): List<ActionSpec> {
    val context = proxmoxRouteContext(featureId, "guest") ?: return emptyList()
    val fields = content?.fields.orEmpty()
    val kind = context.getValue("kind")
    val status = fields["Status"].orEmpty().lowercase()
    val actionOptions = proxmoxGuestActionOptions(content)
    val diskStorage = actionOptions["diskStorage"].orEmpty()
    val moveStorage = actionOptions["moveStorage"].orEmpty()
    val bridges = actionOptions["bridges"].orEmpty()
    val isos = actionOptions["isos"].orEmpty()
    val stopped = status == "stopped"
    val template = status == "template"
    val guestAvailable = status.isNotBlank() && status != "unknown" && !template

    val devices = proxmoxDeviceEntries(fields["Attached disks"])
    val disks = devices.filter { (key, value) ->
        Regex("^(ide|sata|scsi|virtio)\\d+$").matches(key) && !value.contains("media=cdrom", ignoreCase = true)
    }.map { it.first }.distinct().sorted()
    val opticalDevices = devices.filter { (key, value) ->
        Regex("^(ide|sata|scsi)\\d+$").matches(key) && value.contains("media=cdrom", ignoreCase = true)
    }.map { it.first }.distinct().sorted()
    val networks = proxmoxDeviceEntries(fields["Network devices"])
        .filter { Regex("^net\\d+$").matches(it.first) }
        .sortedBy { it.first.removePrefix("net").toIntOrNull() ?: Int.MAX_VALUE }

    return buildList {
        if (kind == "qemu" && stopped && guestAvailable) {
            val usedSlots = devices.map { it.first }.toSet()
            val addSlots = buildList {
                listOf("ide" to 3, "sata" to 5, "scsi" to 30, "virtio" to 15).forEach { (bus, maximum) ->
                    (0..maximum).forEach { index ->
                        val slot = "$bus$index"
                        if (slot !in usedSlots) add(slot)
                    }
                }
            }
            if (addSlots.isNotEmpty() && diskStorage.isNotEmpty()) add(ActionSpec(
                "guest.disk.add",
                "Add disk",
                listOf(
                    ActionInput("slot", "Disk device", initialValue = addSlots.first(), options = addSlots),
                    ActionInput("storage", "Storage ID", initialValue = diskStorage.first(), options = diskStorage),
                    ActionInput("size", "Disk size", hint = "For example 32G or 512M"),
                    ActionInput("ssd", "SSD emulation", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("trim", "Discard / TRIM", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("iothread", "I/O thread", required = false, kind = InputKind.BOOLEAN),
                ),
                confirmation = true,
                fixedParameters = context,
                warning = "Adding a disk changes the guest hardware. Make sure the guest is stopped and the storage choice is correct.",
            ))
        }

        val resizeDisks = if (!guestAvailable) emptyList() else if (kind == "lxc") listOf("rootfs") else disks
        if (resizeDisks.isNotEmpty()) add(ActionSpec(
            "guest.resize-disk",
            "Resize disk",
            listOf(
                ActionInput("disk", "Disk device", initialValue = resizeDisks.first(), options = resizeDisks),
                ActionInput("size", "Additional size", hint = "For example +8G. Proxmox grows the selected disk by this amount."),
            ),
            confirmation = true,
            fixedParameters = context,
            warning = "Resizing only grows the guest disk. The guest partition or filesystem may also need to be expanded.",
        ))

        if (kind == "qemu" && stopped && guestAvailable && disks.isNotEmpty()) {
            if (moveStorage.isNotEmpty()) add(ActionSpec(
                "guest.move-disk",
                "Move disk",
                listOf(
                    ActionInput("disk", "Disk device", initialValue = disks.first(), options = disks),
                    ActionInput("storage", "Destination storage ID", initialValue = moveStorage.first(), options = moveStorage),
                ),
                confirmation = true,
                fixedParameters = context,
                warning = "Moving a disk can take time and may affect guest availability. Check destination capacity first.",
            ))
            add(ActionSpec(
                "guest.disk.detach",
                "Detach disk",
                listOf(ActionInput("disk", "Disk device", initialValue = disks.first(), options = disks)),
                confirmation = true,
                destructive = true,
                exactTarget = true,
                fixedParameters = context,
                confirmationValue = context["vmid"],
                warning = "This removes the device from the guest configuration and can make the guest unbootable. The underlying volume can remain allocated and may need separate cleanup.",
            ))
        }

        if (kind == "qemu" && stopped && guestAvailable) {
            networks.forEach { (key, rawConfig) ->
                val value = rawConfig.substringAfter('=', "")
                val model = rawConfig.substringBefore('=').takeIf { it != rawConfig }?.ifBlank { "virtio" } ?: "virtio"
                val bridge = value.split(',').firstOrNull { it.trim().startsWith("bridge=") }?.substringAfter('=')?.trim().orEmpty()
                val vlan = value.split(',').firstOrNull { it.trim().startsWith("tag=") }?.substringAfter('=')?.trim().orEmpty()
                val firewall = value.split(',').any { it.trim() == "firewall=1" }
                val bridgeChoices = bridges
                if (bridgeChoices.isEmpty()) return@forEach
                add(ActionSpec(
                    "guest.network.configure",
                    "Configure $key",
                    listOf(
                        ActionInput("model", "Network model", initialValue = model, options = listOf("virtio", "e1000", "e1000-82540em", "e1000-82544gc", "e1000-82545em", "rtl8139")),
                        ActionInput("bridge", "Bridge", initialValue = bridge.takeIf { it in bridgeChoices } ?: bridgeChoices.first(), options = bridgeChoices),
                        ActionInput("vlan", "VLAN ID (optional)", required = false, initialValue = vlan),
                        ActionInput("firewall", "Enable guest firewall", required = false, initialValue = firewall.toString(), kind = InputKind.BOOLEAN),
                    ),
                    confirmation = true,
                    fixedParameters = context + ("key" to key),
                    warning = "This replaces the selected NIC options and can disconnect the guest or change its MAC address. Keep the current values and an alternate access path available.",
                ))
            }

            val configuredSlots = devices.map { it.first }.toSet()
            val mountDevices = (opticalDevices + sequenceOf("ide2", "ide3", "ide1", "ide0")
                .plus((0..5).asSequence().map { "sata$it" })
                .plus((0..30).asSequence().map { "scsi$it" })
                .filter { it !in configuredSlots }
                .toList()).distinct()
            if (mountDevices.isNotEmpty() && isos.isNotEmpty()) add(ActionSpec(
                "guest.media.mount",
                "Mount ISO",
                listOf(
                    ActionInput("device", "CD/DVD device", initialValue = mountDevices.first(), options = mountDevices),
                    ActionInput("iso", "ISO volume ID", initialValue = isos.first(), options = isos),
                ),
                confirmation = true,
                fixedParameters = context,
                warning = "The guest must be stopped. The selected ISO must be available to node ${context["node"]}.",
            ))
            opticalDevices.forEach { device ->
                add(ActionSpec(
                    "guest.media.eject",
                    "Eject $device",
                    fixedParameters = context + ("device" to device),
                    confirmation = true,
                    warning = "This removes the selected ISO from the guest's virtual CD/DVD drive.",
                ))
            }
        }
    }
}

private fun proxmoxSnapshotItemActions(
    profile: ConnectionProfile,
    featureId: String,
    item: FeatureItem,
    content: FeatureContent? = null,
): List<ActionSpec> {
    val baseActions = itemActions(profile, featureId, item, content)
    if (profile.product != ProductId.PROXMOX || !featureId.startsWith("snapshots:")) return baseActions
    if (item.status == "current") return emptyList()
    val context = proxmoxRouteContext(featureId, "snapshots") ?: return baseActions
    return buildList {
        add(ActionSpec(
            "snapshot.update",
            "Edit description",
            listOf(ActionInput("description", "Description", required = false, initialValue = item.fields["Description"].orEmpty(), kind = InputKind.MULTILINE)),
            confirmation = true,
            fixedParameters = context + ("snapshot" to item.id),
            warning = "This changes the description of the selected snapshot.",
        ))
        addAll(baseActions.map { action ->
            when (action.id) {
                "snapshot.rollback" -> action.copy(exactTarget = true, warning = "Rolling back replaces the guest's current state. Changes made after this snapshot can be lost.")
                "snapshot.delete" -> {
                    val children = item.fields["Child snapshots"]?.takeUnless { it.isBlank() || it == "None" }
                    action.copy(
                        exactTarget = true,
                        warning = if (children == null) {
                            "This permanently removes the selected leaf snapshot."
                        } else {
                            "This permanently removes the selected snapshot. Its child snapshots are retained: $children."
                        },
                    )
                }
                else -> action
            }
        })
    }
}

private fun proxmoxSnapshotTree(items: List<FeatureItem>): List<Pair<FeatureItem, Int>> {
    if (items.isEmpty()) return emptyList()
    val byId = items.associateBy { it.id }
    val children = items.mapNotNull { item ->
        val parent = item.fields["Parent"]?.takeIf { it.isNotBlank() && it != item.id && it in byId }
        parent?.let { it to item }
    }.groupBy({ it.first }, { it.second })
    val compareCreated = compareByDescending<FeatureItem> { it.fields["Created"]?.toLongOrNull() ?: Long.MIN_VALUE }.thenBy { it.id }
    val roots = items.filter { item ->
        val parent = item.fields["Parent"]?.takeIf(String::isNotBlank)
        parent == null || parent !in byId
    }.sortedWith(compareCreated)
    val visited = mutableSetOf<String>()
    val result = mutableListOf<Pair<FeatureItem, Int>>()
    fun visit(item: FeatureItem, depth: Int) {
        if (!visited.add(item.id)) return
        result += item to depth
        children[item.id].orEmpty().sortedWith(compareCreated).forEach { visit(it, depth + 1) }
    }
    roots.forEach { visit(it, 0) }
    items.filter { it.id !in visited }.sortedWith(compareCreated).forEach { visit(it, 0) }
    return result
}

private fun openLabel(profile: ConnectionProfile, featureId: String, item: FeatureItem): String = when {
    profile.product == ProductId.PROXMOX && featureId == "overview" -> "Details"
    profile.product == ProductId.PROXMOX && featureId == "guests" -> "Details"
    profile.product == ProductId.KUBERNETES && featureId == "resources" -> "Browse"
    profile.product == ProductId.KUBERNETES && featureId.startsWith("resource:") -> "Details"
    profile.product == ProductId.KUBERNETES && featureId == "workloads" && item.id.startsWith("pods/") -> "Logs"
    profile.product == ProductId.KUBERNETES && featureId == "workloads" && item.id.startsWith("deployments/") -> "History"
    profile.product == ProductId.CLOUDFLARE && featureId.startsWith("accounts") -> "DNS records"
    profile.product == ProductId.CLOUDFLARE && featureId.substringBefore(':').substringBefore('?') == "access-jit-requests" -> "Timeline"
    profile.product == ProductId.CLOUDFLARE && featureId.substringBefore(':').substringBefore('?') == "access-user" &&
        item.fields["Feature route"]?.startsWith("access-user-session:") == true -> "Session details"
    profile.product == ProductId.CLOUDFLARE && featureId.substringBefore(':').substringBefore('?') in setOf("access-apps", "access-users", "identity-providers") -> "Details"
    else -> "Open"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionDialog(
    pending: PendingActionUi,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSubmit: (Map<String, String>, String) -> Unit,
) {
    val values = remember(pending) {
        mutableStateMapOf<String, String>().apply {
            pending.spec.inputs.forEach { put(it.key, it.initialValue) }
        }
    }
    val formScrollState = rememberScrollState()
    var exactConfirmation by remember(pending) { mutableStateOf("") }
    var formError by remember(pending) { mutableStateOf<String?>(null) }
    val expectedTarget = pending.spec.confirmationValue ?: pending.item?.id?.let { id ->
        if (pending.profile.product == ProductId.PROXMOX && id.contains(':')) id.substringAfterLast(':') else id
    }
    val submitAction: () -> Unit = {
        val missing = pending.spec.inputs.firstOrNull { it.required && values[it.key].isNullOrBlank() }
        when {
            missing != null -> formError = "${missing.label} is required."
            (pending.spec.exactTarget || pending.spec.confirmationValue != null) && exactConfirmation.trim() != expectedTarget ->
                formError = "Enter the confirmation text exactly to continue."
            else -> {
                formError = null
                onSubmit(values.toMap(), exactConfirmation)
            }
        }
    }
    val formContent: @Composable ColumnScope.(ultraCompact: Boolean) -> Unit = { ultraCompactMode ->
                if (pending.spec.confirmation || pending.spec.destructive) {
                    val isAccessSeatAction = pending.spec.id == "access.user.seats.update"
                    val targetDescription = pending.item?.let { item ->
                        if (isAccessSeatAction) {
                            listOfNotNull(item.title.takeIf(String::isNotBlank), item.subtitle?.takeIf(String::isNotBlank))
                                .joinToString(" · ")
                        } else "${item.title} (${item.id})"
                    } ?: pending.content?.takeIf { isAccessSeatAction }?.let { content ->
                        listOfNotNull(
                            content.fields["Name"]?.takeIf(String::isNotBlank),
                            content.fields["Email"]?.takeIf(String::isNotBlank),
                        ).distinct().joinToString(" · ").ifBlank { content.title }
                    } ?: when {
                        pending.profile.product == ProductId.KUBERNETES && pending.featureId.startsWith("object:") ->
                            pending.featureId.removePrefix("object:").replace(':', '/')
                        pending.profile.product == ProductId.PROXMOX && pending.featureId.startsWith("backup:") ->
                            pending.featureId.removePrefix("backup:").replace(':', '/')
                        pending.profile.product == ProductId.PROXMOX && !values["node"].isNullOrBlank() ->
                            "${values["vmid"].orEmpty()} on ${values["node"]}"
                        else -> pending.profile.displayName
                    }
                    Text(
                        buildString {
                            append("Target: $targetDescription · connection: ${pending.profile.displayName}. ")
                            append(if (pending.spec.destructive) "This may remove or disrupt remote resources. " else "")
                            append("Review the action and values before continuing.")
                        },
                        color = if (pending.spec.destructive) Amber else Muted,
                        fontSize = 13.sp,
                    )
                }
                pending.spec.warning?.let { Text(it, color = Amber, fontSize = 12.sp, lineHeight = 17.sp) }
                pending.spec.inputs.forEach { input ->
                    when (input.kind) {
                        InputKind.BOOLEAN -> Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                                value = values[input.key].equals("true", ignoreCase = true),
                                role = Role.Switch,
                                onValueChange = { values[input.key] = it.toString() },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(input.label, color = Paper, fontSize = 13.sp)
                                input.hint?.let { Text(it, color = Muted, fontSize = 11.sp) }
                            }
                            Switch(
                                checked = values[input.key].equals("true", ignoreCase = true),
                                onCheckedChange = null,
                            )
                        }
                        InputKind.OPTIONAL_BOOLEAN -> Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                                value = values[input.key].equals("true", ignoreCase = true),
                                role = Role.Switch,
                                onValueChange = { values[input.key] = it.toString() },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(input.label, color = Paper, fontSize = 13.sp)
                                Text(
                                    when (values[input.key].orEmpty()) {
                                        "true" -> "Enabled"
                                        "false" -> "Disabled"
                                        else -> "Leave unchanged"
                                    },
                                    color = Muted,
                                    fontSize = 11.sp,
                                )
                            }
                            Switch(
                                checked = values[input.key].equals("true", ignoreCase = true),
                                onCheckedChange = null,
                            )
                            if (values[input.key].orEmpty().isNotBlank()) {
                                TextButton(onClick = { values[input.key] = "" }) { Text("Clear", color = Muted) }
                            }
                        }
                        InputKind.MULTI_SELECT -> {
                            val selected = values[input.key].orEmpty().lineSequence()
                                .map(String::trim).filter(String::isNotEmpty).toSet()
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(input.label, color = Paper, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    Text("${selected.size} selected", color = Muted, fontSize = 11.sp)
                                }
                                input.hint?.let { Text(it, color = Muted, fontSize = 11.sp, lineHeight = 15.sp) }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    input.options.forEach { option ->
                                        val isSelected = option in selected
                                        FilterChip(
                                            selected = isSelected,
                                            onClick = {
                                                val next = selected.toMutableSet()
                                                if (!next.add(option)) next.remove(option)
                                                values[input.key] = input.options.filter { it in next }.joinToString("\n")
                                            },
                                            label = { Text(input.optionLabels[option] ?: option) },
                                        )
                                    }
                                }
                            }
                        }
                        else -> if (input.options.isNotEmpty()) {
                            var expanded by remember(pending, input.key) { mutableStateOf(false) }
                            val selectedOption = values[input.key].orEmpty()
                            val selectedLabel = input.optionLabels[selectedOption] ?: selectedOption
                            val accessibleSelection = selectedLabel.ifBlank { "None selected" }
                            Box(Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = selectedLabel,
                                    onValueChange = {},
                                    readOnly = true,
                                    label = if (ultraCompactMode) null else ({ Text(input.label) }),
                                    placeholder = input.hint?.let { hint -> ({ Text(hint) }) },
                                    prefix = if (ultraCompactMode) ({
                                        Text("${input.label}: ", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }) else null,
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
                                )
                                Box(
                                    Modifier.matchParentSize()
                                        .semantics {
                                            contentDescription = "${input.label}: $accessibleSelection"
                                        }
                                        .clickable(
                                            role = Role.Button,
                                            onClickLabel = "Choose ${input.label}",
                                        ) { expanded = true },
                                )
                                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    input.options.forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text(input.optionLabels[option] ?: option.ifBlank { "None" }) },
                                            onClick = {
                                                values[input.key] = option
                                                expanded = false
                                            },
                                        )
                                    }
                                }
                            }
                        } else {
                            val isSecret = input.kind == InputKind.SECRET || input.kind == InputKind.SECRET_MULTILINE
                            val isMultiline = input.kind == InputKind.MULTILINE || input.kind == InputKind.SECRET_MULTILINE
                            var secretVisible by remember(pending, input.key) { mutableStateOf(false) }
                            OutlinedTextField(
                                value = values[input.key].orEmpty(),
                                onValueChange = { values[input.key] = it },
                                label = if (ultraCompactMode) null else ({ Text(input.label) }),
                                placeholder = input.hint?.let { hint -> ({ Text(hint) }) },
                                prefix = if (ultraCompactMode) ({
                                    Text("${input.label}: ", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }) else null,
                                singleLine = !isMultiline,
                                minLines = if (isMultiline) 5 else 1,
                                visualTransformation = if (isSecret && !secretVisible) {
                                    PasswordVisualTransformation()
                                } else {
                                    VisualTransformation.None
                                },
                                trailingIcon = if (isSecret) ({
                                    SecretVisibilityToggle(input.label, secretVisible) {
                                        secretVisible = !secretVisible
                                    }
                                }) else null,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                if ((pending.spec.exactTarget || pending.spec.confirmationValue != null) && !expectedTarget.isNullOrBlank()) {
                    Text("Type $expectedTarget exactly to confirm.", color = Amber, fontSize = 12.sp)
                    OutlinedTextField(
                        value = exactConfirmation,
                        onValueChange = { exactConfirmation = it },
                        label = if (ultraCompactMode) null else ({
                            Text(if (pending.spec.confirmationValue != null) "Confirmation text" else "Exact target ID")
                        }),
                        placeholder = null,
                        prefix = if (ultraCompactMode) ({
                            Text("${if (pending.spec.confirmationValue != null) "Confirmation text" else "Exact target ID"}: ")
                        }) else null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
    }
    Dialog(onDismissRequest = onDismiss) {
        ResizeDialogForIme()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val dialogHeight = maxHeight.coerceAtMost(480.dp)
            val compact = dialogHeight < 360.dp
            val ultraCompact = compact && dialogHeight < 160.dp
            // Reserve room for two title lines, an optional two-line error, and 48dp actions.
            val normalErrorHeight = if ((formError ?: error) != null) 64.dp else 0.dp
            val normalFormReservedHeight = 48.dp + 64.dp + 16.dp + normalErrorHeight + 16.dp + 48.dp
            val normalFormMaxHeight = (dialogHeight - normalFormReservedHeight).coerceAtLeast(0.dp)
            Surface(
                modifier = Modifier.fillMaxWidth().then(
                    if (compact) Modifier.height(dialogHeight) else Modifier.heightIn(max = dialogHeight),
                ),
                shape = RoundedCornerShape(28.dp),
                color = Color(0xFF2C2930),
                tonalElevation = 6.dp,
            ) {
                Column(
                    Modifier.then(if (compact) Modifier.fillMaxSize() else Modifier)
                        .padding(
                            horizontal = if (compact) 8.dp else 24.dp,
                            vertical = when {
                                ultraCompact -> 0.dp
                                compact -> 4.dp
                                else -> 24.dp
                            },
                        ),
                ) {
                    if (!ultraCompact) {
                        Text(
                            pending.spec.label,
                            fontSize = if (compact) 16.sp else 24.sp,
                            lineHeight = if (compact) 20.sp else 32.sp,
                            color = Paper,
                            maxLines = if (compact) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(if (compact) 4.dp else 16.dp))
                    }
                    Column(
                        Modifier.then(
                            if (compact) Modifier.weight(1f) else Modifier.heightIn(max = normalFormMaxHeight),
                        ).verticalScroll(formScrollState),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                        content = { formContent(ultraCompact) },
                    )
                    // Keep validation and API errors visible without moving the fields.
                    (formError ?: error)?.let { ErrorBanner(it, maxLines = 2) }
                    if (!compact) Spacer(Modifier.height(16.dp))
                    ActionDialogActions(
                        pending = pending,
                        busy = busy,
                        onDismiss = onDismiss,
                        onSubmit = submitAction,
                    )
                }
            }
        }
    }
}

private fun cloudflareOrganizationSummaryFields(fields: Map<String, String?>): Map<String, String?> {
    val detailKeys = setOf(
        "MFA methods", "MFA session", "IdP MFA skip window", "Required FIDO2 AAGUID", "MFA requirements",
        "Supported FIDO2 AAGUID options",
        "PIV PIN policy", "PIV FIPS device", "PIV SSH key types", "PIV SSH key sizes", "PIV touch policy", "PIV requirements",
        "Sample data", "Create options JSON", "Guest action options JSON", "Backup options JSON", "Feature route",
        "Guest node statuses", "Configuration JSON", "Edit payload JSON", "Reusable policy options",
    )
    val visible = fields.filterKeys { it !in detailKeys }
    val mfaParts = buildList {
        fields["MFA methods"]?.takeUnless { it == "None configured" }?.let(::add)
        fields["MFA session"]?.let { add("Session $it") }
        fields["IdP MFA skip window"]?.let { add("IdP trust $it") }
        fields["Required FIDO2 AAGUID"]?.takeIf(String::isNotBlank)?.let { add("AAGUID ${it.take(8)}…") }
    }
    val mfaSummary = mfaParts.joinToString(" · ").ifBlank {
        if (fields["MFA requirements"] == "Configured") "Custom settings" else ""
    }
    val pivParts = buildList {
        fields["PIV PIN policy"]?.let { add("PIN ${it.lowercase()}") }
        when (fields["PIV FIPS device"]) {
            "Required" -> add("FIPS required")
            "Not required" -> add("FIPS optional")
        }
        fields["PIV SSH key types"]?.takeUnless { it == "None configured" }?.let { add("SSH $it") }
        fields["PIV SSH key sizes"]?.let { add("Sizes ${it.replace(", ", "/")}") }
        fields["PIV touch policy"]?.let { policy ->
            add(when (policy) {
                "Cached for 15 seconds" -> "Touch cached"
                "Every use" -> "Touch every use"
                "Never" -> "No touch required"
                else -> "Touch $policy"
            })
        }
    }
    val pivSummary = pivParts.joinToString(" · ").ifBlank {
        if (fields["PIV requirements"] == "Configured") "Custom settings" else ""
    }
    return buildMap {
        visible.forEach { (key, value) ->
            put(key, value)
            if (key == "MFA for all apps" && mfaSummary.isNotBlank()) put("MFA setup", mfaSummary)
            if (key == "Service token authentication" && pivSummary.isNotBlank()) put("PIV key rules", pivSummary)
        }
        if ("MFA for all apps" !in visible && mfaSummary.isNotBlank()) put("MFA setup", mfaSummary)
        if ("Service token authentication" !in visible && pivSummary.isNotBlank()) put("PIV key rules", pivSummary)
    }
}

@Composable
private fun ActionDialogActions(
    pending: PendingActionUi,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Cancel", color = Muted)
        }
        TextButton(onClick = onSubmit, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            else Text(
                if (pending.spec.confirmation || pending.spec.destructive) "Confirm" else "Submit",
                color = if (pending.spec.destructive) Red else Mint,
            )
        }
    }
}

@Composable
private fun ManifestReviewDialog(
    review: ManifestReview,
    busy: Boolean,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Review Kubernetes manifests") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${review.lines.size} object(s) parsed. No API request has been sent yet.", color = Muted, fontSize = 13.sp)
                review.lines.forEachIndexed { index, line ->
                    Text("${index + 1}. $line", color = Paper, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
                Text("Applying can create or update these resources in the selected namespaces.", color = Amber, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = onApply, enabled = !busy) {
                if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text("Apply manifests", color = Mint)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel", color = Muted) } },
    )
}

@Composable
private fun StatusTag(status: String) {
    val normalizedStatus = status.filter { it.isLetterOrDigit() }.lowercase()
    val color = when (normalizedStatus) {
        "running", "online", "active", "ready", "available", "ok", "deployed", "complete", "succeeded" -> Mint
        "failed", "unavailable", "offline", "notready", "crashloopbackoff", "imagepullbackoff",
        "errimagepull", "createcontainerconfigerror", "containercannotrun", "runcontainererror",
        "invalidimagename", "createcontainererror", "unschedulable", "suspended", "leaked", "compromised" -> Red
        "paused", "warning", "progressing", "stopped", "pending", "containercreating", "terminating", "rebooting" -> Amber
        else -> Muted
    }
    Text(statusTagLabel(status), color = color, fontSize = 11.sp, modifier = Modifier.background(color.copy(alpha = .12f), RoundedCornerShape(7.dp)).padding(horizontal = 7.dp, vertical = 4.dp))
}

private fun statusTagLabel(status: String): String {
    val compactStatus = status.filter { it.isLetterOrDigit() }.lowercase()
    return when (compactStatus) {
        "crashloopbackoff" -> "Crash looping"
        "imagepullbackoff" -> "Image pull issue"
        "notready" -> "Not ready"
        else -> {
            val words = status.replace('_', ' ').replace('-', ' ').split(' ').filter(String::isNotBlank)
            words.mapIndexed { index, word ->
                val letters = word.filter(Char::isLetter)
                if (letters.isNotEmpty() && letters.length <= 4 && letters.all(Char::isUpperCase)) {
                    word
                } else {
                    val normalized = word.lowercase()
                    if (index == 0) normalized.replaceFirstChar(Char::titlecase) else normalized
                }
            }.joinToString(" ")
        }
    }
}

@Composable
private fun Eyebrow(value: String) {
    Text(value, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.3.sp, color = Mint, modifier = Modifier.padding(bottom = 5.dp))
}

@Composable
private fun ErrorBanner(message: String, maxLines: Int = Int.MAX_VALUE) {
    Text(
        message,
        color = Red,
        fontSize = 13.sp,
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().background(Red.copy(alpha = .11f), RoundedCornerShape(12.dp)).padding(12.dp),
    )
}

@Composable
private fun NoticeBanner(message: String, onDismiss: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().background(Mint.copy(alpha = .09f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, color = Mint, fontSize = 12.sp, modifier = Modifier.weight(1f))
        onDismiss?.let { TextButton(onClick = it) { Text("×", color = Mint) } }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun ActionResultBanner(message: String, onDismiss: () -> Unit) {
    val failed = message.startsWith("Action failed ·")
    val color = if (failed) Red else Mint
    Row(
        Modifier.fillMaxWidth()
            .background(color.copy(alpha = .09f), RoundedCornerShape(12.dp))
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, color = color, fontSize = 12.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 40.dp)) {
            Text("Dismiss", color = color, fontSize = 11.sp)
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun DemoActionHint() {
    Text(
        text = "Simulated actions",
        color = Mint,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .padding(start = 4.dp, bottom = 3.dp)
            .background(Mint.copy(alpha = .1f), RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp, vertical = 5.dp)
            .semantics { contentDescription = "Demo mode. Actions are simulated." },
    )
}

private fun healthColor(health: ConnectionHealth?): Color = when (health) {
    ConnectionHealth.HEALTHY -> Mint
    ConnectionHealth.DEGRADED -> Amber
    ConnectionHealth.UNREACHABLE, ConnectionHealth.AUTHENTICATION_REJECTED -> Red
    else -> Muted
}

private fun ageLabel(timestamp: Long, now: Long = currentEpochMillis()): String {
    val seconds = ((now - timestamp).coerceAtLeast(0L) / 1_000L)
    return when {
        seconds < 60 -> "just now"
        seconds < 3_600 -> "${seconds / 60}m ago"
        seconds < 86_400 -> "${seconds / 3_600}h ago"
        else -> "${seconds / 86_400}d ago"
    }
}

private fun staleSummary(summary: ProductSummary, timestamp: Long): ProductSummary = when (summary) {
    is ProductSummary.Account -> ProductSummary.Account(summary.summary.copy(
        accounts = summary.summary.accounts.asStale(timestamp),
        zones = summary.summary.zones.asStale(timestamp),
    ))
    is ProductSummary.Machine -> ProductSummary.Machine(summary.summary.copy(
        cpuPercent = summary.summary.cpuPercent.asStale(timestamp),
        cpuLabel = summary.summary.cpuLabel.asStale(timestamp),
        memoryUsedBytes = summary.summary.memoryUsedBytes.asStale(timestamp),
        memoryTotalBytes = summary.summary.memoryTotalBytes.asStale(timestamp),
        diskUsedBytes = summary.summary.diskUsedBytes.asStale(timestamp),
        diskTotalBytes = summary.summary.diskTotalBytes.asStale(timestamp),
        loadAverage = summary.summary.loadAverage.asStale(timestamp),
        networkReceivedBytes = summary.summary.networkReceivedBytes.asStale(timestamp),
        networkSentBytes = summary.summary.networkSentBytes.asStale(timestamp),
        counts = summary.summary.counts.map { it.copy(value = it.value.asStale(timestamp)) },
    ))
}

private fun <T> DataValue<T>.asStale(timestamp: Long): DataValue<T> = when (this) {
    is DataValue.Available -> DataValue.Stale(value, sampledAtEpochMillis ?: timestamp)
    is DataValue.Stale -> this
    is DataValue.Unavailable -> this
    DataValue.Missing -> DataValue.Missing
}

private fun dataText(value: DataValue<*>): String = when (value) {
    is DataValue.Available<*> -> value.value.toString()
    is DataValue.Stale<*> -> "${value.value} · stale"
    is DataValue.Unavailable -> "Unavailable"
    DataValue.Missing -> "—"
}

private fun DataValue<Int>?.knownCount(): Int? = when (this) {
    is DataValue.Available -> value
    is DataValue.Stale -> value
    is DataValue.Unavailable, DataValue.Missing, null -> null
}

private fun summaryCountLabel(label: String, value: DataValue<*>): String {
    val rawValue = when (value) {
        is DataValue.Available<*> -> value.value
        is DataValue.Stale<*> -> value.value
        is DataValue.Unavailable, DataValue.Missing -> null
    }
    val singular = rawValue == 1
    return when (label) {
        "Guests" -> if (singular) "guest" else "guests"
        "Running" -> if (singular) "running guest" else "running guests"
        "Storage" -> if (singular) "storage target" else "storage targets"
        "Running tasks" -> if (singular) "running task" else "running tasks"
        else -> if (singular) label.removeSuffix("s").lowercase() else label.lowercase()
    }
}

private fun <T> formatData(value: DataValue<T>, format: (T) -> String): String = when (value) {
    is DataValue.Available -> format(value.value)
    is DataValue.Stale -> "${format(value.value)} · stale"
    is DataValue.Unavailable -> "Unavailable"
    DataValue.Missing -> "—"
}

private fun formatBytes(bytes: Long): String {
    val mib = bytes / (1024.0 * 1024.0)
    return if (mib >= 1024) "${(mib / 1024.0 * 10).toLong() / 10.0} GiB" else "${(mib * 10).toLong() / 10.0} MiB"
}

private fun parseByteValue(value: String?): Long? {
    val text = value?.trim()?.takeIf(String::isNotBlank) ?: return null
    val match = Regex("^([0-9]+(?:\\.[0-9]+)?)\\s*(bytes?|b|kib|mib|gib|tib)$", RegexOption.IGNORE_CASE).matchEntire(text) ?: return null
    val amount = match.groupValues[1].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
    val multiplier = when (match.groupValues[2].lowercase()) {
        "b", "byte", "bytes" -> 1.0
        "kib" -> 1024.0
        "mib" -> 1024.0 * 1024.0
        "gib" -> 1024.0 * 1024.0 * 1024.0
        "tib" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
        else -> return null
    }
    val bytes = amount * multiplier
    return bytes.takeIf { it.isFinite() && it <= Long.MAX_VALUE.toDouble() }?.toLong()
}

private fun byteProgress(used: Long?, total: Long?): Float? {
    if (used == null || total == null || used < 0L || total <= 0L) return null
    return (used.toDouble() / total.toDouble()).toFloat().takeIf(Float::isFinite)?.coerceIn(0f, 1f)
}

private fun percentValue(value: String?): Float? {
    val percent = value?.trim()?.removeSuffix(" · stale")?.removeSuffix("%")?.toFloatOrNull() ?: return null
    return (percent / 100f).takeIf(Float::isFinite)?.coerceIn(0f, 1f)
}

private fun formatCompactDuration(seconds: Long?): String {
    if (seconds == null || seconds < 0L) return "Unavailable"
    val days = seconds / 86_400L
    val hours = seconds % 86_400L / 3_600L
    val minutes = seconds % 3_600L / 60L
    val parts = buildList {
        when {
            days > 0L -> {
                add("${days}d")
                add("${hours}h")
                add("${minutes}m")
            }
            hours > 0L -> {
                add("${hours}h")
                add("${minutes}m")
            }
            minutes > 0L -> add("${minutes}m")
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" ") ?: "${seconds}s"
}

private fun formatCpuFrequency(mhz: Double): String {
    val ghz = (mhz / 100.0).roundToInt() / 10.0
    return "$ghz GHz"
}

private fun formatBytePair(used: Long, total: Long): String {
    val unit = if (maxOf(used, total) >= 1L shl 30) "GiB" else "MiB"
    val divisor = if (unit == "GiB") 1024.0 * 1024.0 * 1024.0 else 1024.0 * 1024.0
    fun value(bytes: Long) = (bytes / divisor * 10).toLong() / 10.0
    return "${value(used)} / ${value(total)} $unit"
}

private fun categoryTitle(category: ProductCategory): String = when (category) {
    ProductCategory.HOSTING -> "HOSTING PANELS"
    ProductCategory.VIRTUALIZATION -> "VIRTUALIZATION"
    ProductCategory.CONTAINER_PLATFORM -> "CONTAINER PLATFORMS"
    ProductCategory.ACCOUNT_SERVICE -> "EDGE AND DNS"
}

private fun connectionHelp(product: ProductId): String = when (product) {
    ProductId.PROXMOX -> "Use an API token or username/password. PAM is the default realm."
    ProductId.KUBERNETES -> "Use a service-account token with read access to needed resources. Grant write or exec access only for actions you use."
    ProductId.CLOUDFLARE -> "Use a scoped API token for the accounts and zones you manage."
    ProductId.PANELICA -> "Paste a pairing QR URL or pairing token from your Panelica server."
    ProductId.PLESK -> "Enter administrator credentials. InfraOps creates a Plesk API key for later requests."
    ProductId.CPANEL -> "Enter WHM administrator credentials. InfraOps creates a WHM API token for later requests."
}

private fun connectionNamePlaceholder(product: ProductId): String = "Production ${product.label}"

private fun connectionEndpointLabel(product: ProductId): String = when (product) {
    ProductId.PROXMOX -> "Proxmox server address"
    ProductId.KUBERNETES -> "Kubernetes API address"
    ProductId.PANELICA -> "Server address (optional with pairing QR)"
    ProductId.PLESK -> "Plesk server address"
    ProductId.CPANEL -> "WHM server address"
    ProductId.CLOUDFLARE -> "Server address"
}

private fun connectionEndpointPlaceholder(product: ProductId): String = when (product) {
    ProductId.PROXMOX -> "https://pve.example.com:443"
    ProductId.KUBERNETES -> "https://k8s.example.com:6443"
    ProductId.PANELICA -> "https://panelica.example.com:8443"
    ProductId.PLESK -> "https://plesk.example.com:8443"
    ProductId.CPANEL -> "https://whm.example.com:2087"
    ProductId.CLOUDFLARE -> "https://example.com"
}

private fun connectionTokenPlaceholder(product: ProductId): String = when (product) {
    ProductId.PROXMOX -> "user@pam!token-name=secret-value"
    ProductId.KUBERNETES -> "eyJhbGciOi..."
    ProductId.CLOUDFLARE -> "cf-api-token-example"
    ProductId.PANELICA -> "pairing-token-or-QR-URL"
    else -> "api-token-example"
}

private fun tokenLabel(product: ProductId): String = when (product) {
    ProductId.PROXMOX -> "Proxmox API token"
    ProductId.KUBERNETES -> "Service-account bearer token"
    ProductId.CLOUDFLARE -> "Cloudflare API token"
    ProductId.PANELICA -> "Panelica pairing token or QR URL"
    else -> "API token"
}

/** Treat a pod log route and its terminal route as the same pod when retaining the container choice. */
private fun kubernetesPodIdentity(route: String): String? {
    val parts = when {
        route.startsWith("pod-terminal:") -> route.removePrefix("pod-terminal:").split(':', limit = 2)
        route.startsWith("pod:") -> route.removePrefix("pod:").split(':', limit = 2)
        else -> return null
    }
    return parts.takeIf { it.size == 2 && it.all(String::isNotBlank) }?.joinToString(":")
}

/** All live provider adapters are registered here; demo profiles are routed locally by the registry. */
private fun defaultRegistry(): IntegrationRegistry = IntegrationRegistry(
    listOf(
        PanelicaAdapter(),
        PleskAdapter(),
        CpanelAdapter(),
        ProxmoxAdapter(),
        KubernetesAdapter(),
        CloudflareAdapter(),
    ),
)
