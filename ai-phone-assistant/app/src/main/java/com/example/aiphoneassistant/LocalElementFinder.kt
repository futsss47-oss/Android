package com.example.aiphoneassistant

import android.os.Handler

/** Per task, shared by local voice and typed navigation. A match can only be highlighted.
 * The scroll budget belongs to the whole task, even after reaching another stage. */
internal class LocalElementFinder(
 private val service: PhoneAccessibilityService,
 private val handler: Handler,
 private val current: () -> Boolean,
 private val progress: (String) -> Unit,
 private val finish: (String) -> Unit
) {
 private val guide = service.guideOnly()
 private val seen = mutableSetOf<List<SearchItem>>()
 var pages = 0
  private set
 val canScroll get() = !guide && !service.guideOnly() && pages < 4
 fun nextStage() = seen.clear()

 fun find(before: LocalScreenTree, query: String, next: (LocalScreenTree) -> Unit) {
  if (!current()) return
  val ranked = before.items.groupBy { ElementSearch.score(query,it.names,it.id) }
  val best = ranked.keys.maxOrNull() ?: 0
  if (best == 0) { scroll(before,next); return }
  val hit = ranked[best]?.singleOrNull()
  if (hit == null) { finish("Есть несколько совпадений. Выбери вручную."); return }
  val fresh = LocalScreenState.capture(service)
  if (!current()) return
  if (fresh == null || !LocalScreenState.sameActionable(before,fresh) || fresh.items != before.items)
   finish("Экран изменился, подсветка отменена.")
  else if (service.highlightControl(hit.bounds)) finish("Выделил совпадение для «$query». Ничего не нажимал.")
  else finish("Не удалось показать рамку.")
 }

 fun scroll(before:LocalScreenTree, next:(LocalScreenTree)->Unit) {
  if (!current()) return
  if (guide || service.guideOnly()) { finish("В режиме подсказок не прокручиваю."); return }
  if (pages >= 4 || before.forward != 1 || !seen.add(before.items)) {
   finish("Поиск остановлен. Дальше нет однозначной прокрутки, список повторился или достигнут лимит."); return
  }
  pages++
  progress("Поиск · прокрутка $pages из 4")
  if (!current()) return
  service.scrollVerified(true, before.stamp.window, current, expected=before) { ok, _ ->
   if (!current()) return@scrollVerified
   if (!ok) { finish("Прокрутка не подтверждена. Не повторяю."); return@scrollVerified }
   NavigationTransition.observe(service,handler,before,current,finish,scrolling=true,confirmed=next)
  }
 }
}
