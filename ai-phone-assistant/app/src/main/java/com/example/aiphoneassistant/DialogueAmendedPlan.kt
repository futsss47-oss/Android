package com.example.aiphoneassistant

/** An amendment is not authorization for new privileged device operations. Limit the
 * remote planner to observation or a search/navigation draft; the usual live-window,
 * editable-field and action-sensitivity guards still have to pass before dispatch.
 */
internal object DialogueAmendedPlan {
 fun allowed(plan: VoicePlan): Boolean = when(plan.action) {
  "reply", "open_app" -> true
  "click" -> safeTarget(plan.target)
  "fill" -> LocalScreenState.isSearchLabel(plan.target)
  "sequence" -> plan.steps.size in 1..5 && plan.steps.all {
   when(it.action) {
    "open_app" -> true
    "click" -> safeTarget(it.target)
    "fill" -> LocalScreenState.isSearchLabel(it.target)
    else -> false
   }
  }
  else -> false
 }
 private fun safeTarget(label: String) = LocalScreenState.isSearchLabel(label) ||
  ScreenCommand.key(label) in setOf("меню","каталог","фильтр","фильтры","сортировка","menu","catalog","filters","sort")
}
