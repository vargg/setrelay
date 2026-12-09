package dev.setrelay.app

// Exercise IDs key the picker list. When a plan renames an exercise, the open draft's
// snapshot and the latest download can both contain that ID with different names, so keep
// the current download's entry for each ID before removing duplicate names.
internal fun pickerCatalog(current: List<Exercise>, draftPlan: List<Exercise>): List<Exercise> =
    (current + draftPlan).distinctBy { it.id }.distinctBy { it.name }.sortedBy { it.name }
