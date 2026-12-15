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

private enum class Tab(val label: Int, val icon: Int) {
    PLAN(R.string.plan, R.drawable.ic_plan),
    HISTORY(R.string.workouts, R.drawable.ic_history),
    CONNECTION(R.string.connection, R.drawable.ic_connection),
}

private enum class Detail { WORKOUT, REVIEW, PICKER, LATEST }

@Composable
private fun RelayScreen(model: RelayViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.PLAN) }
    var detail by rememberSaveable { mutableStateOf<Detail?>(null) }
    var swapEntryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var addedIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var workoutKey by rememberSaveable { mutableStateOf<String?>(null) }
    val screenState = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    val scan = rememberScanAction(model)
    val local = state.local
    val draft = local?.draft
    val draftId = draft?.session?.uuid
    val selected = state.selected
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            model.dismissMessage(it)
        }
    }
    LaunchedEffect(draftId, local != null, state.busy) {
        if (local != null && !state.busy) {
            val previous = workoutKey
            if (previous != null && previous != draftId) screenState.removeState(previous)
            workoutKey = draftId
            if (draftId == null) {
                if (detail != Detail.LATEST) detail = null
                addedIndex = null
            }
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
                addedIndex = choice.addedIndex
                if (detail == Detail.PICKER) detail = Detail.WORKOUT
            }
            model.acknowledgeExerciseChoice()
        }
    }

    val visibleDetail = detail.takeIf {
        if (it == Detail.LATEST) local?.snapshot != null else draft != null
    }
    val back = {
        when {
            selected != null -> model.close()
            visibleDetail == Detail.PICKER || visibleDetail == Detail.REVIEW -> detail = Detail.WORKOUT
            detail != null -> detail = null
            else -> tab = Tab.PLAN
        }
    }
    val showTabs = selected == null && visibleDetail == null
    BackHandler(!showTabs || tab != Tab.PLAN, onBack = back)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            RelayToolbar(
                title = when {
                    selected != null -> stringResource(R.string.workout_summary)
                    visibleDetail == Detail.REVIEW -> stringResource(R.string.review_workout)
                    visibleDetail == Detail.LATEST -> stringResource(R.string.latest_results)
                    visibleDetail == Detail.PICKER -> stringResource(
                        if (swapEntryId == null) R.string.add_exercise else R.string.swap_exercise,
                    )
                    visibleDetail == Detail.WORKOUT -> draft?.workout?.name.orEmpty()
                    else -> stringResource(when (tab) {
                        Tab.PLAN -> R.string.training_plan
                        Tab.HISTORY -> R.string.workouts
                        Tab.CONNECTION -> R.string.connection
                    })
                },
                back = back.takeUnless { showTabs },
                progress = draft?.targetProgress().takeIf { visibleDetail == Detail.WORKOUT },
                review = { detail = Detail.REVIEW }.takeIf { visibleDetail == Detail.WORKOUT && !state.busy },
            )
        },
        bottomBar = { if (showTabs) RelayNavigation(tab) { tab = it } },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when {
                selected != null -> SavedWorkout(selected, state.busy, model)
                visibleDetail == Detail.REVIEW && draft != null -> ReviewWorkout(
                    draft, true, state.busy, changeDate = { model.changeDate(draft.session.uuid, it) },
                    finish = { model.finish(draft.session.uuid) },
                )
                visibleDetail == Detail.PICKER && draft != null -> ExercisePicker(
                    remember(local.snapshot, draft.plan) {
                        pickerCatalog(local.snapshot?.catalog.orEmpty(), draft.plan.catalog)
                    },
                    state.busy,
                    choose = { model.choose(swapEntryId, it) },
                )
                visibleDetail == Detail.WORKOUT && draft != null -> screenState.SaveableStateProvider(draft.session.uuid) {
                    LogWorkout(draft, local.snapshot, state, model, addedIndex, { addedIndex = null }) {
                        swapEntryId = it
                        detail = Detail.PICKER
                    }
                }
                visibleDetail == Detail.LATEST && local?.snapshot != null -> LatestScreen(local.snapshot)
                tab == Tab.CONNECTION -> screenState.SaveableStateProvider(tab.name) {
                    ConnectionScreen(
                        connection = state.connection,
                        busy = state.busy,
                        syncing = state.syncing,
                        pendingCount = local?.history?.count { it.state == PENDING || it.state == FROZEN } ?: 0,
                        error = state.connectionError,
                        save = model::saveAddress,
                        sync = model::sync,
                        scan = scan,
                        reset = model::reset,
                        dismissError = model::dismissConnectionError,
                    )
                }
                local == null -> if (state.busy) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                } else {
                    Text(stringResource(R.string.storage_unavailable), Modifier.padding(20.dp))
                }
                tab == Tab.HISTORY -> screenState.SaveableStateProvider(tab.name) {
                    HistoryScreen(local.history, state.busy, model::open, showPlan = { tab = Tab.PLAN })
                }
                else -> screenState.SaveableStateProvider(tab.name) {
                    PlanScreen(
                        local.snapshot, local.history, draft, state.busy, state.connection.paired,
                        begin = { workout, date ->
                            detail = Detail.WORKOUT
                            model.begin(workout, date)
                        },
                        resume = { detail = Detail.WORKOUT },
                        showLatest = { detail = Detail.LATEST },
                        showConnection = { tab = Tab.CONNECTION },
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
private fun RelayToolbar(title: String, back: (() -> Unit)?, progress: TargetProgress?, review: (() -> Unit)?) {
    val density = LocalDensity.current
    val compact = progress != null && density.fontScale >= 1.3f && WindowInsets.ime.getBottom(density) > 0
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (back == null) 20.dp else 4.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (back != null) IconButton(onClick = back) {
                    RelayIcon(R.drawable.ic_back, stringResource(R.string.back))
                }
                Text(
                    title, Modifier.weight(1f).padding(vertical = 6.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, maxLines = if (compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (progress != null) TextButton(
                    onClick = { review?.invoke() }, enabled = review != null, modifier = Modifier.heightIn(min = ControlHeight),
                ) {
                    Text(stringResource(R.string.review))
                }
            }
            if (progress != null && !compact) WorkoutProgress(progress)
        }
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
