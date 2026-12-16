package dev.setrelay.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class MainActivity : ComponentActivity() {
    private val model by viewModels<RelayViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RelayTheme { RelayScreen(model) }
        }
    }
}

// The saved navigation state uses enum names, including those from older app versions.
private enum class Tab(val label: Int, val icon: Int) {
    PLAN(R.string.plan, R.drawable.ic_plan),
    HISTORY(R.string.history, R.drawable.ic_history),
    CONNECTION(R.string.sync_tab, R.drawable.ic_connection),
}

private enum class Detail(val needsDraft: Boolean = false) {
    PREVIEW, WORKOUT(true), EXERCISES(true), WORKOUT_DETAILS(true), REVIEW(true),
    PICKER(true), LATEST, SERVER_ADDRESS, SETTINGS,
}

@Composable
private fun RelayScreen(model: RelayViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.PLAN) }
    var detail by rememberSaveable { mutableStateOf<Detail?>(null) }
    var previewId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeId by rememberSaveable { mutableStateOf<Long?>(null) }
    var swapEntryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var workoutKey by rememberSaveable { mutableStateOf<String?>(null) }
    val screenState = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    val scan = rememberScanAction(model)
    val local = state.local
    val draft = local?.draft
    val draftId = draft?.session?.uuid
    val selected = state.selected
    val preview = local?.snapshot?.workouts?.firstOrNull { it.id == previewId }
    val active = draft?.exercises?.firstOrNull { it.row.id == activeId }
        ?: draft?.nextUnfinishedExercise() ?: draft?.exercises?.firstOrNull()

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            model.dismissMessage(it)
        }
    }
    LaunchedEffect(draftId, local != null, state.busy) {
        if (local != null && !state.busy) {
            val previous = workoutKey
            if (previous != null && previous != draftId) {
                screenState.removeState(previous)
                activeId = null
            }
            workoutKey = draftId
            if (draftId == null && detail?.needsDraft == true) detail = null
        }
    }
    LaunchedEffect(selected?.session?.uuid) {
        if (selected != null) {
            tab = Tab.HISTORY
            detail = null
        }
    }
    val choice = state.exerciseChoice
    LaunchedEffect(state.busy, choice) {
        if (!state.busy && choice != null) {
            if (choice.sessionId == draftId) {
                choice.addedIndex?.let { activeId = draft?.exercises?.getOrNull(it)?.row?.id }
                if (detail == Detail.PICKER) detail = Detail.WORKOUT
            }
            model.acknowledgeExerciseChoice()
        }
    }
    val unavailable = stringResource(R.string.workout_unavailable)
    LaunchedEffect(detail, preview, state.busy, local != null) {
        if (detail == Detail.PREVIEW && preview == null && local != null && !state.busy) {
            detail = null
            snackbar.showSnackbar(unavailable)
        }
    }

    val visibleDetail = detail.takeIf { it?.needsDraft != true || draft != null }
    val back = {
        when {
            selected != null -> model.close()
            visibleDetail == Detail.PICKER -> detail = if (swapEntryId == null) Detail.EXERCISES else Detail.WORKOUT
            visibleDetail == Detail.WORKOUT_DETAILS -> detail = Detail.EXERCISES
            visibleDetail == Detail.EXERCISES || visibleDetail == Detail.REVIEW -> detail = Detail.WORKOUT
            detail != null -> detail = null
            else -> tab = Tab.PLAN
        }
    }
    val showTabs = selected == null && visibleDetail == null
    val showSync = { detail = null; tab = Tab.CONNECTION }
    BackHandler(!showTabs || tab != Tab.PLAN, onBack = back)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (showTabs) SettingsToolbar { detail = Detail.SETTINGS }
            else RelayToolbar(
                title = when {
                    selected != null -> stringResource(R.string.workout_summary)
                    visibleDetail == Detail.PREVIEW -> preview?.name.orEmpty()
                    visibleDetail == Detail.REVIEW -> stringResource(R.string.review_workout)
                    visibleDetail == Detail.LATEST -> stringResource(R.string.previous_sets)
                    visibleDetail == Detail.EXERCISES -> stringResource(R.string.exercises)
                    visibleDetail == Detail.WORKOUT_DETAILS -> stringResource(R.string.workout_details)
                    visibleDetail == Detail.SETTINGS -> stringResource(R.string.settings)
                    visibleDetail == Detail.SERVER_ADDRESS -> stringResource(R.string.server_address)
                    visibleDetail == Detail.PICKER -> stringResource(
                        if (swapEntryId == null) R.string.add_exercise else R.string.swap_exercise,
                    )
                    else -> draft?.workout?.name.orEmpty()
                },
                back = back,
                progress = draft?.targetProgress().takeIf { visibleDetail == Detail.WORKOUT },
                exercises = { detail = Detail.EXERCISES }.takeIf { visibleDetail == Detail.WORKOUT && !state.busy },
                review = { detail = Detail.REVIEW }.takeIf { visibleDetail == Detail.WORKOUT && !state.busy },
            )
        },
        bottomBar = { if (showTabs) RelayNavigation(tab) { tab = it } },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when {
                selected != null -> SavedWorkout(selected, state.busy, model)
                visibleDetail == Detail.PREVIEW && preview != null -> WorkoutPreview(
                    preview, local.snapshot?.workouts.orEmpty().count { it.name == preview.name } > 1,
                    draft != null, state.busy,
                    begin = { date ->
                        model.begin(preview, date) {
                            activeId = null
                            if (detail == Detail.PREVIEW) detail = Detail.WORKOUT
                        }
                    },
                    resume = { detail = Detail.WORKOUT },
                )
                visibleDetail == Detail.SETTINGS -> SettingsScreen(
                    state.loadIncrement, state.busy, model::saveLoadIncrement,
                    reset = { model.reset(showSync) },
                )
                visibleDetail == Detail.SERVER_ADDRESS -> ServerAddressScreen(
                    state.connection, state.busy, state.connectionError,
                    save = { host, port -> model.saveAddress(host, port, showSync) },
                    dismissError = model::dismissAddressError,
                )
                visibleDetail == Detail.LATEST -> PreviousSetsScreen(local?.snapshot, showSync)
                visibleDetail == Detail.WORKOUT && draft != null && active != null -> {
                    screenState.SaveableStateProvider(draft.session.uuid) {
                        LogWorkout(
                            draft, active, local.snapshot, state, model, select = { activeId = it },
                            swap = { swapEntryId = it; detail = Detail.PICKER },
                        )
                    }
                }
                visibleDetail == Detail.EXERCISES && draft != null -> WorkoutExercises(
                    draft, active, state.busy, state.rest?.takeIf { it.sessionId == draftId },
                    select = { activeId = it; detail = Detail.WORKOUT },
                    add = { swapEntryId = null; detail = Detail.PICKER },
                    details = { detail = Detail.WORKOUT_DETAILS },
                    discard = { model.discard(draft.session.uuid) },
                )
                visibleDetail == Detail.WORKOUT_DETAILS && draft != null -> WorkoutDetails(draft, state.busy, model)
                visibleDetail == Detail.REVIEW && draft != null -> ReviewWorkout(
                    draft, true, state.busy, changeDate = { model.changeDate(draft.session.uuid, it) },
                    finish = { model.finish(draft.session.uuid) },
                )
                visibleDetail == Detail.PICKER && draft != null -> ExercisePicker(
                    remember(local.snapshot, draft.plan) {
                        pickerCatalog(local.snapshot?.catalog.orEmpty(), draft.plan.catalog)
                    },
                    state.busy, choose = { model.choose(swapEntryId, it) },
                )
                tab == Tab.CONNECTION -> SyncScreen(
                    connection = state.connection, busy = state.busy, active = state.activeConnectionAction,
                    pendingCount = local?.history?.count { it.state == PENDING || it.state == FROZEN },
                    error = state.connectionError,
                    editAddress = { model.dismissAddressError(); detail = Detail.SERVER_ADDRESS },
                    sync = model::sync, scan = scan,
                )
                local == null -> if (state.busy) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                } else {
                    Text(stringResource(R.string.storage_unavailable), Modifier.padding(20.dp))
                }
                tab == Tab.HISTORY -> screenState.SaveableStateProvider(tab.name) {
                    HistoryScreen(
                        local.history, state.busy, model::open, showPlan = { tab = Tab.PLAN },
                        showPrevious = { detail = Detail.LATEST },
                    )
                }
                else -> screenState.SaveableStateProvider(tab.name) {
                    PlanScreen(
                        local.snapshot, local.history, draft, state.busy, state.connection.paired,
                        preview = { previewId = it.id; detail = Detail.PREVIEW },
                        resume = { detail = Detail.WORKOUT }, showSync = showSync,
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberScanAction(model: RelayViewModel): () -> Unit {
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val code = result.contents
        if (code != null) model.pair(code)
        else if (result.originalIntent?.getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false) == true) {
            model.cameraPermissionMissing()
        }
    }
    val prompt = stringResource(R.string.scan_prompt)
    return {
        scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt(prompt).setBeepEnabled(false).setOrientationLocked(false))
    }
}

@Composable
private fun SavedWorkout(record: LoggedWorkout, busy: Boolean, model: RelayViewModel) {
    val mayChange = record.session.state == PENDING
    ReviewWorkout(
        record, false, busy,
        changeDate = if (mayChange) ({ date -> model.changeDate(record.session.uuid, date) }) else null,
        delete = if (mayChange) ({ model.deletePending(record.session.uuid) }) else null,
    )
}

@Composable
private fun RelayNavigation(tab: Tab, select: (Tab) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Tab.entries.forEach { destination ->
            NavigationBarItem(
                selected = tab == destination,
                onClick = { select(destination) },
                icon = { RelayIcon(destination.icon) },
                label = { Text(stringResource(destination.label)) },
                colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
            )
        }
    }
}

@Composable
private fun SettingsToolbar(settings: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Box(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(end = 12.dp).heightIn(min = ControlHeight),
            contentAlignment = Alignment.CenterEnd,
        ) {
            IconButton(onClick = settings) {
                RelayIcon(R.drawable.ic_settings, stringResource(R.string.settings))
            }
        }
    }
}

@Composable
private fun RelayToolbar(
    title: String,
    back: () -> Unit,
    progress: TargetProgress?,
    exercises: (() -> Unit)?,
    review: (() -> Unit)?,
) {
    val density = LocalDensity.current
    val keyboardOpen = WindowInsets.ime.getBottom(density) > 0
    val stackActions = density.fontScale >= 1.3f
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = ControlHeight).padding(start = 4.dp, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = back) { RelayIcon(R.drawable.ic_back, stringResource(R.string.back)) }
                Text(
                    title, Modifier.weight(1f).padding(vertical = 6.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, maxLines = if (keyboardOpen) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (progress != null && !stackActions) LoggingActions(exercises, review)
            }
            if (progress != null && !keyboardOpen) {
                if (stackActions) Row(Modifier.align(Alignment.End).padding(end = 8.dp)) {
                    LoggingActions(exercises, review)
                }
                WorkoutProgress(progress)
            }
        }
    }
}

@Composable
private fun LoggingActions(exercises: (() -> Unit)?, review: (() -> Unit)?) {
    TextButton(onClick = { exercises?.invoke() }, enabled = exercises != null, modifier = Modifier.heightIn(min = ControlHeight)) {
        Text(stringResource(R.string.exercises))
    }
    TextButton(onClick = { review?.invoke() }, enabled = review != null, modifier = Modifier.heightIn(min = ControlHeight)) {
        Text(stringResource(R.string.review))
    }
}

@Composable
private fun WorkoutProgress(progress: TargetProgress) {
    val ratio = if (progress.total == 0) 0f else progress.done.toFloat() / progress.total
    val fill by animateFloatAsState(ratio, shortMotion(), label = "Workout progress")
    val label = if (progress.total == 0) stringResource(R.string.no_target_sets)
        else pluralStringResource(R.plurals.target_progress, progress.total, progress.done, progress.total)
    Column(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            label,
            modifier = if (progress.total == 0) Modifier else Modifier.clearAndSetSemantics { },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (progress.total > 0) {
            LinearProgressIndicator(
                progress = { fill }, modifier = Modifier.fillMaxWidth().clearAndSetSemantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(ratio, 0f..1f)
                    stateDescription = label
                },
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                drawStopIndicator = {},
            )
        }
    }
}
