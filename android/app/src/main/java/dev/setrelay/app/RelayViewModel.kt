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
import java.time.LocalDate
import java.util.UUID

internal data class RelayState(
    val local: LocalWorkouts? = null,
    val connection: Connection = Connection(),
    val selected: LoggedWorkout? = null,
    val busy: Boolean = false,
    val syncing: Boolean = false,
    val message: String? = null,
    val rest: RestTimer? = null,
    val savedSet: SavedSet? = null,
    val exerciseChoice: ExerciseChoice? = null,
)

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
    private val mutable = MutableStateFlow(RelayState())
    val state = mutable.asStateFlow()

    init {
        action {}
    }

    fun begin(workout: Workout, date: LocalDate) = action { store.begin(workout.id, date) }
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
    fun skip(id: Long, skipped: Boolean) = action { store.skip(id, skipped) }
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
    fun pair(code: String) = action(syncing = true) {
        val message = withContext(Dispatchers.IO) {
            sync.pair(code)
            try {
                sync.downloadPlan()
                getApplication<Application>().getString(R.string.pairing_complete)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                getApplication<Application>().getString(R.string.pairing_refresh_failed)
            }
        }
        mutable.update { it.copy(message = message) }
    }
    fun cameraPermissionMissing() {
        mutable.update { it.copy(message = getApplication<Application>().getString(R.string.camera_permission_needed)) }
    }
    fun saveAddress(host: String, port: String) = action {
        withContext(Dispatchers.IO) { sync.saveAddress(host, port) }
        mutable.update { it.copy(message = "Server address saved.") }
    }

    fun reset() = action {
        withContext(Dispatchers.IO) { sync.clearConnection() }
        store.reset()
        mutable.update { it.copy(selected = null, rest = null, savedSet = null,
            message = getApplication<Application>().getString(R.string.app_reset)) }
    }

    fun sync() = action(syncing = true) {
        val result = withContext(Dispatchers.IO) { sync.run() }
        val message = when {
            result.conflicts > 0 -> "Plan refreshed. ${result.conflicts} workout conflict(s) need review."
            result.uploaded > 0 -> "Plan refreshed. ${result.uploaded} workout(s) synced."
            else -> "Plan and latest results refreshed."
        }
        mutable.update { it.copy(message = message) }
    }

    @MainThread
    private fun action(syncing: Boolean = false, block: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, syncing = syncing, message = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.update { it.copy(message = e.message ?: "The operation failed.") }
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
                        message = current.message ?: local.exceptionOrNull()?.message,
                        busy = false,
                        syncing = false,
                    )
                }
            }
        }
    }
}
