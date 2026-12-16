package dev.setrelay.app

import android.app.Application
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import javax.net.ssl.SSLException

internal data class RelayState(
    val local: LocalWorkouts? = null,
    val connection: Connection = Connection(),
    val selected: LoggedWorkout? = null,
    val busy: Boolean = false,
    val activeConnectionAction: ConnectionAction? = null,
    val message: String? = null,
    val connectionError: ConnectionError? = null,
    val loadIncrement: BigDecimal = BigDecimal(DEFAULT_LOAD_INCREMENT),
    val rest: RestTimer? = null,
    val savedSet: SavedSet? = null,
    val exerciseChoice: ExerciseChoice? = null,
)

internal enum class ConnectionAction { PAIR, SYNC, ADDRESS }
internal data class ConnectionError(val action: ConnectionAction, val message: String)

// In-memory only: the rest timer is a foreground aid and is not restored after process death.
internal data class RestTimer(val sessionId: String, val deadlineMillis: Long)

internal data class SavedSet(
    val id: String,
    val sessionId: String,
    val entryId: Long,
    val added: Boolean,
    val previousCount: Int,
)

internal data class ExerciseChoice(val sessionId: String, val addedIndex: Int?)

internal class RelayViewModel(application: Application) : AndroidViewModel(application) {
    private val store = WorkoutStore(RelayDatabase.open(application))
    private val sync = Sync(application, store)
    private val settings = application.getSharedPreferences("app_settings", Application.MODE_PRIVATE)
    private val mutable = MutableStateFlow(RelayState())
    val state = mutable.asStateFlow()

    init {
        action {
            val saved = withContext(Dispatchers.IO) { settings.getString("load_increment_kg", null) }
            val increment = saved?.let(::parseLoadIncrement) ?: BigDecimal(DEFAULT_LOAD_INCREMENT)
            mutable.update { it.copy(loadIncrement = increment) }
        }
    }

    fun begin(workout: Workout, date: LocalDate, started: () -> Unit) = action {
        store.begin(workout.id, date)
        started()
    }
    fun changeDate(id: String, date: LocalDate) = action { store.changeDate(id, date) }
    fun changeTarget(id: String, target: Int?) = action { store.changeTarget(id, target) }
    fun record(id: Long, position: Int?, reps: String, kg: String) {
        if (mutable.value.savedSet != null) return
        action {
            val draft = checkNotNull(mutable.value.local?.draft)
            val entry = draft.exercises.first { it.row.id == id }
            store.record(id, position, reps, kg)
            // Only a newly saved set starts rest. Edits leave the current deadline alone.
            val seconds = draft.workout.restSeconds
            val rest = if (position == null && seconds != null) {
                RestTimer(draft.session.uuid, SystemClock.elapsedRealtime() + seconds * 1000L)
            } else null
            val saved = SavedSet(UUID.randomUUID().toString(), draft.session.uuid, id, position == null, entry.sets.size)
            mutable.update { it.copy(rest = rest ?: it.rest, savedSet = saved) }
        }
    }
    fun acknowledgeSet(id: String) {
        mutable.update { if (it.savedSet?.id == id) it.copy(savedSet = null) else it }
    }
    fun removeSet(id: Long, position: Int) = action { store.removeSet(id, position) }
    fun skip(id: Long, skipped: Boolean, saved: () -> Unit = {}) = action {
        store.skip(id, skipped)
        saved()
    }
    fun choose(id: Long?, exercise: Exercise) = action {
        val draft = checkNotNull(mutable.value.local?.draft)
        if (id == null) store.addExercise(exercise) else store.substitute(id, exercise)
        val addedIndex = draft.exercises.size.takeIf { id == null }
        mutable.update { it.copy(exerciseChoice = ExerciseChoice(draft.session.uuid, addedIndex)) }
    }
    fun acknowledgeExerciseChoice() {
        mutable.update { it.copy(exerciseChoice = null) }
    }
    fun finish(id: String) = action {
        val workout = store.finish(id)
        mutable.update {
            it.copy(selected = workout, rest = null, savedSet = null,
                message = getApplication<Application>().getString(R.string.workout_saved))
        }
    }
    fun discard(id: String) = action {
        store.discard(id)
        mutable.update { it.copy(rest = null, savedSet = null) }
    }
    fun deletePending(id: String) = action {
        store.deletePending(id)
        mutable.update { it.copy(selected = null, message = getApplication<Application>().getString(R.string.workout_deleted)) }
    }
    fun open(id: String) = action {
        val workout = store.find(id)
        mutable.update { it.copy(selected = workout) }
    }
    fun close() { mutable.update { it.copy(selected = null) } }
    fun dismissMessage(message: String) {
        mutable.update { if (it.message == message) it.copy(message = null) else it }
    }
    fun pair(code: String) = action(connectionAction = ConnectionAction.PAIR) {
        val downloaded = withContext(Dispatchers.IO) {
            sync.pair(code)
            try {
                sync.downloadPlan()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
        val resources = getApplication<Application>().resources
        if (downloaded) {
            mutable.update { it.copy(message = resources.getString(R.string.pairing_complete)) }
        } else {
            mutable.update {
                it.copy(connectionError = ConnectionError(ConnectionAction.PAIR,
                    resources.getString(R.string.pairing_refresh_failed)))
            }
        }
    }
    fun cameraPermissionMissing() {
        mutable.update {
            it.copy(connectionError = ConnectionError(ConnectionAction.PAIR,
                getApplication<Application>().getString(R.string.camera_permission_needed)))
        }
    }
    fun saveAddress(host: String, port: String, saved: () -> Unit) = action(connectionAction = ConnectionAction.ADDRESS) {
        withContext(Dispatchers.IO) { sync.saveAddress(host, port) }
        mutable.update { it.copy(message = getApplication<Application>().getString(R.string.address_saved)) }
        saved()
    }

    fun saveLoadIncrement(increment: BigDecimal) = action {
        withContext(Dispatchers.IO) {
            check(settings.edit().putString("load_increment_kg", increment.toPlainString()).commit())
        }
        mutable.update {
            it.copy(loadIncrement = increment, message = getApplication<Application>().getString(R.string.load_increment_saved))
        }
    }

    fun reset(cleared: () -> Unit) = action {
        withContext(Dispatchers.IO) {
            sync.clearConnection()
            store.reset()
            check(settings.edit().clear().commit())
        }
        mutable.update { it.copy(selected = null, rest = null, savedSet = null, exerciseChoice = null,
            loadIncrement = BigDecimal(DEFAULT_LOAD_INCREMENT), message = getApplication<Application>().getString(R.string.app_reset)) }
        cleared()
    }

    fun sync() = action(connectionAction = ConnectionAction.SYNC) {
        val result = withContext(Dispatchers.IO) { sync.run() }
        val resources = getApplication<Application>().resources
        val message = when {
            result.conflicts > 0 -> resources.getQuantityString(
                R.plurals.sync_conflicts, result.conflicts, result.conflicts,
            )
            result.uploaded > 0 -> resources.getQuantityString(
                R.plurals.sync_uploaded, result.uploaded, result.uploaded,
            )
            else -> getApplication<Application>().getString(R.string.sync_complete)
        }
        mutable.update { it.copy(message = message) }
    }

    fun dismissAddressError() {
        mutable.update { it.copy(connectionError = it.connectionError.takeUnless { error -> error?.action == ConnectionAction.ADDRESS }) }
    }

    @MainThread
    private fun action(
        connectionAction: ConnectionAction? = null,
        block: suspend () -> Unit,
    ) {
        if (mutable.value.busy) return
        mutable.update {
            it.copy(busy = true, activeConnectionAction = connectionAction, message = null,
                connectionError = it.connectionError.takeIf { connectionAction == null })
        }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.update {
                    if (connectionAction == null) {
                        it.copy(message = getApplication<Application>().getString(R.string.action_failed))
                    } else {
                        it.copy(connectionError = ConnectionError(
                            connectionAction, connectionErrorMessage(connectionAction, e),
                        ))
                    }
                }
            } finally {
                val local = runCatching { withContext(Dispatchers.IO) { store.local() } }
                val connection = sync.connection()
                mutable.update { current ->
                    current.copy(
                        local = local.getOrNull() ?: current.local,
                        connection = connection,
                        selected = current.selected?.let { workout ->
                            val row = local.getOrNull()?.history?.firstOrNull { it.uuid == workout.session.uuid }
                            if (row == null) workout else workout.copy(session = row)
                        },
                        message = current.message ?: local.exceptionOrNull()?.let {
                            getApplication<Application>().getString(R.string.storage_refresh_failed)
                        },
                        busy = false,
                        activeConnectionAction = null,
                    )
                }
            }
        }
    }

    private fun connectionErrorMessage(action: ConnectionAction, error: Exception): String {
        val resource = when (action) {
            ConnectionAction.ADDRESS -> if (error is IllegalArgumentException) {
                R.string.invalid_server_address
            } else R.string.address_save_failed
            ConnectionAction.PAIR -> when {
                error is IllegalArgumentException -> R.string.invalid_pairing_code
                error is IOException && error.message?.startsWith("This pairing code is unavailable.") == true ->
                    R.string.pairing_code_unavailable
                else -> R.string.pairing_connection_failed
            }
            ConnectionAction.SYNC -> when (error) {
                is SSLException -> R.string.server_identity_failed
                is IOException -> R.string.sync_connection_failed
                else -> R.string.sync_response_failed
            }
        }
        return getApplication<Application>().getString(resource)
    }
}
