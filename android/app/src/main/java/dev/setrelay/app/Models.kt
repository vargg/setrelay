package dev.setrelay.app

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.LocalDate

internal const val SCHEMA_VERSION = 1
internal val WORKOUT_SET_TARGETS = 1..100
internal val REST_SECONDS = 1..600
internal const val DEFAULT_LOAD_INCREMENT = "2.5"
internal const val BODYWEIGHT = "bodyweight"
internal const val RESISTANCE = "resistance"
internal const val ASSISTANCE = "assistance"
internal const val DRAFT = "draft"
internal const val PENDING = "pending"
internal const val FROZEN = "frozen"
internal const val SYNCED = "synced"
internal const val CONFLICT = "conflict"

private val decimalKg = Regex("[0-9]{1,9}(\\.[0-9]{1,9})?")
private val digest = Regex("[0-9a-f]{64}")
private val identifier = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")

internal data class Exercise(val id: String, val name: String, val loadType: String) {
    init {
        require(identifier.matches(id) && name.isNotBlank() && name.length <= 300)
        require(loadType in listOf(BODYWEIGHT, RESISTANCE, ASSISTANCE))
    }
}

internal data class WorkingSet(val reps: Int, val loadType: String, val kg: String?) {
    init {
        require(reps in 1..1000) { "Enter reps between 1 and 1000." }
        require(validLoad(loadType, kg)) { "Enter a load in kilograms using a decimal number." }
    }

    fun json(): JSONObject = JSONObject().put("reps", reps).put("load_type", loadType).apply {
        if (kg != null) put("kg", kg)
    }
}

internal fun validLoad(loadType: String, kg: String?): Boolean = when (loadType) {
    BODYWEIGHT -> kg == null
    RESISTANCE, ASSISTANCE -> kg != null && decimalKg.matches(kg)
    else -> false
}

internal fun parseLoadIncrement(text: String): BigDecimal? =
    text.trim().replace(',', '.').takeIf(decimalKg::matches)
        ?.toBigDecimal()?.takeIf { it.signum() > 0 }?.stripTrailingZeros()

// Steps a typed load by delta kilograms. Unparseable or negative text counts as zero, and
// a step outside the supported load format leaves the text unchanged.
internal fun stepLoad(current: String, delta: BigDecimal): String {
    val value = current.trim().replace(',', '.').toBigDecimalOrNull()
        ?.takeIf { it.signum() >= 0 } ?: BigDecimal.ZERO
    if (value.precision().toLong() - value.scale() > 9 || value.stripTrailingZeros().scale() > 9) return current
    val next = (value + delta).max(BigDecimal.ZERO).stripTrailingZeros()
    return next.toPlainString().takeIf(decimalKg::matches) ?: current
}

internal data class Slot(
    val exercise: Exercise,
    val minReps: Int,
    val maxReps: Int,
    val startKg: String?,
    val superset: String?,
)
internal data class SetOverride(val start: LocalDate, val end: LocalDate, val sets: Int)
internal data class Workout(
    val id: String,
    val name: String,
    val weekday: String,
    val optional: Boolean,
    val warmup: List<String>,
    val notes: String?,
    val defaultSets: Int,
    val overrides: List<SetOverride>,
    val slots: List<Slot>,
    val restSeconds: Int? = null,
) {
    fun targetSets(date: LocalDate): Int =
        overrides.firstOrNull { date in it.start..it.end }?.sets ?: defaultSets
}

internal data class PreviousResult(val date: LocalDate, val sets: List<WorkingSet>)
internal data class Snapshot(
    val revision: String,
    val workouts: List<Workout>,
    val catalog: List<Exercise>,
    val latest: Map<String, PreviousResult>,
) {
    companion object {
        fun read(raw: String): Snapshot {
            val root = JSONObject(raw)
            require(root.getInt("schema_version") == SCHEMA_VERSION)
            val revision = root.getString("plan_revision")
            require(digest.matches(revision))
            val plan = root.getJSONObject("plan")
            require(plan.getInt("schema_version") == SCHEMA_VERSION)
            val catalog = root.getJSONArray("catalog").objects(::readExercise)
            val byId = catalog.associateBy { it.id }
            require(catalog.size == byId.size && catalog.distinctBy { it.name }.size == catalog.size)
            val planned = plan.getJSONArray("exercises").objects(::readExercise)
            require(planned.isNotEmpty() && planned.distinctBy { it.id }.size == planned.size)
            require(planned.all { byId[it.id] == it })
            val plannedById = planned.associateBy { it.id }
            val workouts = plan.getJSONArray("workouts").objects { readWorkout(it, plannedById) }
            require(workouts.isNotEmpty() && workouts.distinctBy { it.id }.size == workouts.size)
            val results = root.getJSONArray("latest").objects {
                val id = it.getString("exercise_id")
                require(id in byId)
                val date = LocalDate.parse(it.getString("date"))
                val sets = it.getJSONArray("sets").objects { set ->
                    WorkingSet(set.getInt("reps"), set.getString("load_type"), set.optionalText("kg"))
                }
                require(sets.isNotEmpty())
                id to PreviousResult(date, sets)
            }
            val latest = results.toMap()
            require(latest.size == results.size)
            return Snapshot(revision, workouts, catalog, latest)
        }

        private fun readWorkout(
            value: JSONObject,
            exercises: Map<String, Exercise>,
        ): Workout {
            val id = value.getString("id")
            val name = value.getString("name")
            val weekday = value.getString("weekday")
            val defaults = value.getInt("default_sets")
            require(identifier.matches(id) && name.isNotBlank() && defaults in WORKOUT_SET_TARGETS)
            require(weekday in listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"))
            val overrides = value.getJSONArray("set_overrides").objects {
                val start = LocalDate.parse(it.getString("start"))
                val end = LocalDate.parse(it.getString("end"))
                val sets = it.getInt("sets")
                require(start <= end && sets in WORKOUT_SET_TARGETS)
                SetOverride(start, end, sets)
            }.sortedBy { it.start }
            require(overrides.zipWithNext().all { (a, b) -> a.end < b.start })
            val slots = value.getJSONArray("slots").objects {
                val exercise = exercises.getValue(it.getString("exercise_id"))
                val min = it.getInt("min_reps")
                val max = it.getInt("max_reps")
                val kg = it.optionalText("start_kg")
                require(min in 1..1000 && max in min..1000 && validLoad(exercise.loadType, kg))
                Slot(exercise, min, max, kg, it.optionalText("superset"))
            }
            require(slots.isNotEmpty())
            require(slots.mapNotNull { it.superset }.groupingBy { it }.eachCount().values.all { it >= 2 })
            val rest = if (value.isNull("rest_seconds")) null else value.getInt("rest_seconds")
            require(rest == null || rest in REST_SECONDS)
            val warmup = value.getJSONArray("warmup").let { array ->
                List(array.length()) { array.getString(it) }
            }
            return Workout(id, name, weekday, value.getBoolean("optional"), warmup, value.optionalText("notes"),
                defaults, overrides, slots, rest)
        }

        private fun readExercise(value: JSONObject) = Exercise(
            value.getString("id"), value.getString("name"), value.getString("load_type"),
        )
    }
}

private fun JSONObject.optionalText(key: String): String? = if (isNull(key)) null else get(key) as String

private fun <T> JSONArray.objects(read: (JSONObject) -> T): List<T> =
    List(length()) { read(getJSONObject(it)) }
