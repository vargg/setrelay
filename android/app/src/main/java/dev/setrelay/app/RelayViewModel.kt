package dev.setrelay.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

internal data class RelayState(
    val local: LocalWorkouts? = null,
    val connection: Connection = Connection(),
    val selected: LoggedWorkout? = null,
    val busy: Boolean = false,
    val syncing: Boolean = false,
    val message: String? = null,
)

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
    fun record(id: Long, position: Int?, reps: String, kg: String) = action { store.record(id, position, reps, kg) }
    fun removeSet(id: Long, position: Int) = action { store.removeSet(id, position) }
    fun skip(id: Long, skipped: Boolean) = action { store.skip(id, skipped) }
    fun choose(id: Long?, exercise: Exercise) = action {
        if (id == null) store.addExercise(exercise) else store.substitute(id, exercise)
    }
    fun finish(id: String) = action {
        store.finish(id)
        mutable.value = mutable.value.copy(
            selected = store.find(id),
            message = getApplication<Application>().getString(R.string.workout_saved),
        )
    }
    fun discard(id: String) = action { store.discard(id) }
    fun deletePending(id: String) = action {
        store.deletePending(id)
        mutable.value = mutable.value.copy(
            selected = null,
            message = getApplication<Application>().getString(R.string.workout_deleted),
        )
    }
    fun open(id: String) = action { mutable.value = mutable.value.copy(selected = store.find(id)) }
    fun close() { mutable.value = mutable.value.copy(selected = null) }
    fun dismissMessage() { mutable.value = mutable.value.copy(message = null) }
    fun pair(code: String) = action(syncing = true) {
        sync.pair(code)
        val message = try {
            sync.downloadPlan()
            getApplication<Application>().getString(R.string.pairing_complete)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            getApplication<Application>().getString(R.string.pairing_refresh_failed)
        }
        mutable.value = mutable.value.copy(message = message)
    }
    fun cameraPermissionMissing() {
        mutable.value = mutable.value.copy(message = getApplication<Application>().getString(R.string.camera_permission_needed))
    }
    fun saveAddress(host: String, port: String) = action {
        sync.saveAddress(host, port)
        mutable.value = mutable.value.copy(message = "Server address saved.")
    }

    fun reset() = action {
        sync.clearConnection()
        store.reset()
        mutable.value = mutable.value.copy(
            selected = null,
            message = getApplication<Application>().getString(R.string.app_reset),
        )
    }

    fun sync() = action(syncing = true) {
        val result = sync.run()
        val message = when {
            result.conflicts > 0 -> "Plan refreshed. ${result.conflicts} workout conflict(s) need review."
            result.uploaded > 0 -> "Plan refreshed. ${result.uploaded} workout(s) synced."
            else -> "Plan and latest results refreshed."
        }
        mutable.value = mutable.value.copy(message = message)
    }

    private fun action(syncing: Boolean = false, block: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true, syncing = syncing, message = null)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.value = mutable.value.copy(message = e.message ?: "The operation failed.")
            } finally {
                val local = runCatching { withContext(Dispatchers.IO) { store.local() } }
                val selected = mutable.value.selected
                val connection = sync.connection()
                mutable.value = mutable.value.copy(
                    local = local.getOrNull() ?: mutable.value.local,
                    connection = connection,
                    selected = selected?.let { workout ->
                        val row = local.getOrNull()?.history?.firstOrNull { it.uuid == workout.session.uuid }
                        if (row == null) workout else workout.copy(session = row)
                    },
                    message = mutable.value.message ?: local.exceptionOrNull()?.message,
                    busy = false,
                    syncing = false,
                )
            }
        }
    }
}
