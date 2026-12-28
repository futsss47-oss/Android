package com.example.aiphoneassistant

/** An amendment is not authorization for new privileged device operations. Limit the
 * remote planner to observation or a search/navigation draft; the usual live-window,
 * editable-field and action-sensitivity guards still have to pass before dispatch.
 */
internal object DialogueAmendedPlan {
 // A saved recipe (including one reached through “покажи …”) may contain steps
 // absent from the amended utterance. Do not execute it as a side effect of an edit.
 fun allowedWorkflow(text: String, workflow: PhoneActions.LocalWorkflow): Boolean {
  val steps = workflow.steps
  if (workflow.error != null || steps.size !in 2..5 || steps.first().action != "open") return false
  if (workflow.goal != null) {
   val search = CommandExpectations.shopSearch(text) ?: return false
   return ShopGoal.parse(search.query) == workflow.goal &&
    steps == listOf(WorkflowParser.Step("open",search.app), WorkflowParser.Step("click","поиск"),
     WorkflowParser.Step("find_search",workflow.goal.query))
  }
  return WorkflowParser.parse(text) == steps && steps.drop(1).all {
   (it.action == "click" && safeTarget(it.value)) || it.action == "fill_search"
  }
 }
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
