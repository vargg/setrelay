package dev.setrelay.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PickerCatalogTest {
    @Test
    fun renamedExerciseAppearsOnceWithCurrentName() {
        // The open draft predates a plan edit that renamed "row" while keeping its ID.
        val current = listOf(Exercise("row", "Seated Row", RESISTANCE))
        val draftPlan = listOf(
            Exercise("row", "Low Row", RESISTANCE),
            Exercise("leg-raise", "Leg Raise", BODYWEIGHT),
        )

        val result = pickerCatalog(current, draftPlan)

        assertEquals(listOf("Leg Raise", "Seated Row"), result.map { it.name })
        assertEquals(result.size, result.map { it.id }.distinct().size)
    }

    @Test
    fun emptyCurrentCatalogFallsBackToDraftPlan() {
        val draftPlan = listOf(Exercise("row", "Low Row", RESISTANCE))

        assertEquals(draftPlan, pickerCatalog(emptyList(), draftPlan))
    }
}
