package dev.setrelay.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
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
            val colors = if (isSystemInDarkTheme()) DarkColors else LightColors
            MaterialTheme(colorScheme = colors) { RelayScreen(model) }
        }
    }
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF315F29), onPrimary = Color.White,
    primaryContainer = Color(0xFFD1EDC1), onPrimaryContainer = Color(0xFF142710),
    background = Color(0xFFF7F9F4), surface = Color(0xFFF7F9F4),
    surfaceVariant = Color(0xFFE4EADF), onSurfaceVariant = Color(0xFF424B3F),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA9D598), onPrimary = Color(0xFF173411),
    primaryContainer = Color(0xFF2A5023), onPrimaryContainer = Color(0xFFDCF3D1),
    background = Color(0xFF151914), surface = Color(0xFF151914),
    surfaceVariant = Color(0xFF313A2E), onSurfaceVariant = Color(0xFFC5D0C1),
)

private enum class Tab(val label: Int) {
    PLAN(R.string.plan), HISTORY(R.string.workouts), CONNECTION(R.string.connection)
}

@Composable
private fun RelayScreen(model: RelayViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.PLAN) }
    var review by rememberSaveable { mutableStateOf(false) }
    var showLatest by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val code = result.contents
        if (code != null) model.pair(code)
        else if (result.originalIntent?.getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false) == true) {
            model.cameraPermissionMissing()
        }
    }
    val scanPrompt = stringResource(R.string.scan_prompt)
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            model.dismissMessage(it)
        }
    }
    val selected = state.selected
    val local = state.local
    val draft = local?.draft
    LaunchedEffect(draft?.session?.uuid, selected?.session?.uuid) {
        if (review && selected != null) {
            tab = Tab.HISTORY
            review = false
        } else if (draft == null) {
            review = false
        }
    }
    BackHandler(selected != null || review || showLatest || tab != Tab.PLAN) {
        when {
            selected != null -> model.close()
            review -> review = false
            showLatest -> showLatest = false
            else -> tab = Tab.PLAN
        }
    }
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Text(
                    stringResource(R.string.app_name),
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
        },
        bottomBar = {
            if (selected == null && !review && !showLatest) {
                Surface {
                    Column {
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp)) {
                            Tab.entries.forEach { destination ->
                                TextButton(
                                    onClick = { tab = destination },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        stringResource(destination.label),
                                        color = if (tab == destination) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = if (tab == destination) MaterialTheme.typography.titleSmall
                                            else MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                selected != null -> ReviewWorkout(
                    selected, false, state.busy, model::close,
                    changeDate = if (selected.session.state == PENDING) {
                        { date -> model.changeDate(selected.session.uuid, date) }
                    } else null,
                    delete = if (selected.session.state == PENDING) {
                        { model.deletePending(selected.session.uuid) }
                    } else null,
                ) {}
                review && draft != null -> ReviewWorkout(
                    draft, true, state.busy, { review = false },
                    changeDate = { model.changeDate(draft.session.uuid, it) },
                ) {
                    model.finish(draft.session.uuid)
                }
                showLatest && local?.snapshot != null -> LatestScreen(local.snapshot) { showLatest = false }
                tab == Tab.CONNECTION -> ConnectionScreen(
                    connection = state.connection,
                    busy = state.busy,
                    syncing = state.syncing,
                    pendingCount = local?.history?.count { it.state == PENDING || it.state == FROZEN } ?: 0,
                    save = model::saveAddress,
                    sync = model::sync,
                    scan = {
                        scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt(scanPrompt).setBeepEnabled(false).setOrientationLocked(false))
                    },
                    reset = model::reset,
                )
                local == null -> if (state.busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
                    else Text(stringResource(R.string.storage_unavailable), Modifier.padding(20.dp))
                tab == Tab.HISTORY -> HistoryScreen(local.history, state.busy, model::open)
                draft != null -> LogWorkout(draft, local.snapshot, state.busy, state.rest, model) { review = true }
                else -> PlanScreen(local.snapshot, local.history, state.busy, model::begin) { showLatest = true }
            }
        }
    }
}
