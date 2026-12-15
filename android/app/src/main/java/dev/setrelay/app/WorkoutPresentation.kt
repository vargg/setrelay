package dev.setrelay.app

internal data class TargetProgress(val done: Int, val total: Int)

internal fun LoggedWorkout.targetProgress(): TargetProgress {
    val target = targetSets
    val eligible = exercises.filterNot { it.row.skipped }
    return TargetProgress(eligible.sumOf { it.sets.size.coerceAtMost(target) }, eligible.size * target)
}

internal fun LoggedWorkout.nextUnfinishedExercise(after: Long? = null): LoggedExercise? {
    val start = exercises.indexOfFirst { it.row.id == after } + 1
    val target = targetSets
    return (exercises.asSequence().drop(start) + exercises.asSequence().take(start))
        .firstOrNull { !it.row.skipped && it.sets.size < target }
}

internal fun LoggedWorkout.advanceAfter(saved: SavedSet): LoggedExercise? {
    val target = targetSets
    val current = exercises.firstOrNull { it.row.id == saved.entryId } ?: return null
    if (!saved.added || saved.previousCount >= target || current.sets.size < target) return null
    return nextUnfinishedExercise(saved.entryId)
}

internal fun stepReps(reps: String, increase: Boolean): String {
    val value = reps.toIntOrNull() ?: 0
    if (value !in 1..1000) return if (increase) "1" else reps
    val step = if (increase) 1 else -1
    return (value + step).coerceIn(1, 1000).toString()
}
