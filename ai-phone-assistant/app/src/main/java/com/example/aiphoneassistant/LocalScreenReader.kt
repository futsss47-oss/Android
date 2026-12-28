package com.example.aiphoneassistant

import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

internal data class ScreenButtonOffer(
 val tree: LocalScreenTree, val until: Long,
 val named: List<LocalControl> = emptyList(),
 val visual: VisibleScreen.Snapshot? = null, val hits: List<VisibleScreen.Hit> = emptyList()
)

internal object LocalScreenReader {
 private const val OFFER_MS = 25_000L
 private const val MAX_CHOICES = 6
 private const val STALE = "Экран или список кнопок изменился. Спроси о кнопках ещё раз."
 private const val PRIVATE = "Это может быть защищённый экран. Текст и кнопки не озвучиваю."

 /** Search the original application window only. There is no app launcher, planner or click here. */
 fun find(service: PhoneAccessibilityService, spokenOn: LocalScreenStamp, query: String,
  current: () -> Boolean, progress: (String) -> Unit, done: (String) -> Unit) {
  if (!current()) return
  val pkg = spokenOn.window.packageName
  if (pkg == service.packageName || DropdownCommand.blockedPackage(pkg) || service.navigationBusy()) {
   done("Открой нужное приложение и закончи другие задачи."); return
  }
  val tree = LocalScreenState.capture(service)
  if (tree == null || tree.stamp != spokenOn) { done(STALE); return }
  if (!NavigationTransition.safe(tree, pkg)) { done("На этом экране управление недоступно."); return }
  fun active() = current() && PhoneAccessibilityService.instance === service && !service.navigationBusy()
  val finder = LocalElementFinder(service, Handler(Looper.getMainLooper()), ::active, progress, done)
  fun onPage(page:LocalScreenTree) {
   if (!active()) return
   if (!NavigationTransition.sameWindow(tree,page)) { done(STALE); return }
   finder.find(page,query,::onPage)
  }
  onPage(tree)
 }

 /** A direct voice request is bound to the spoken-on window. No launching, OCR or planner. */
 fun byName(service: PhoneAccessibilityService, spokenOn: LocalScreenStamp, target: NavigationGoal.VoiceTarget,
  current: () -> Boolean, done: (String) -> Unit) {
  if (!current()) return
  val pkg = spokenOn.window.packageName
  if (pkg == service.packageName || DropdownCommand.blockedPackage(pkg) || service.navigationBusy()) {
   done("Открой нужное приложение и закончи другие задачи."); return
  }
  val tree = LocalScreenState.capture(service)
  if (tree == null || tree.stamp != spokenOn) { done(STALE); return }
  if (!NavigationTransition.safe(tree, pkg)) { done("На этом экране управление недоступно."); return }
  val matches = tree.controls.filter {
   NavigationGoal.controlKey(LocalScreenState.navigationKey(pkg, it.label)) == NavigationGoal.controlKey(target.label)
  }
  val chosen = matches.singleOrNull()
  if (chosen == null) {
   done(if (matches.isEmpty()) "Не вижу доступную кнопку «${target.label}»."
    else "Кнопок «${target.label}» несколько. Спроси, какие кнопки на экране, и выбери по номеру.")
   return
  }
  val guide = target.highlight || service.guideOnly()
  val handler = Handler(Looper.getMainLooper())
  fun active() = current() && PhoneAccessibilityService.instance === service && !service.navigationBusy()
  handler.postDelayed({
   if (!current()) return@postDelayed
   if (!active() || LocalScreenState.capture(service)?.let { LocalScreenState.sameActionable(tree, it) &&
     it.controls == tree.controls && it.edits == tree.edits } != true) {
    done(STALE); return@postDelayed
   }
   if (guide || service.guideOnly()) {
    done(if (service.highlightControl(chosen.bounds)) "Выделил «${target.label}». Ничего не нажимал."
     else "Не удалось показать рамку. Ничего не нажимал.")
    return@postDelayed
   }
   val dispatch = runCatching { LocalScreenState.dispatchNamed(service, tree, chosen) }
    .getOrDefault(NavigationDispatch.UNCERTAIN)
   when (dispatch) {
    NavigationDispatch.NOT_DISPATCHED -> done(STALE)
    NavigationDispatch.UNCERTAIN -> done("Нажатие не подтверждено. Повторять не буду.")
    NavigationDispatch.DISPATCHED -> NavigationTransition.observe(service, handler, tree, ::active, done) {
     done("Переход по кнопке «${target.label}» подтверждён.")
    }
   }
  }, 180)
 }

 fun read(service: PhoneAccessibilityService, expected: LocalScreenStamp?, mode: ScreenReadMode,
  current: () -> Boolean, done: (String, ScreenButtonOffer?) -> Unit) {
  val tree = LocalScreenState.capture(service)
  if (tree == null || expected == null || tree.stamp != expected || tree.stamp.window.packageName == service.packageName) {
   done("Экран сменился или недоступен. Открой нужное приложение и повтори запрос.", null)
   return
  }
  if (tree.privateText) { done(PRIVATE, null); return }
  fun stillHere(): Boolean {
   val latest = LocalScreenState.capture(service) ?: return false
   return tree.stamp == latest.stamp && tree.fingerprint == latest.fingerprint && !latest.privateText
  }
  if (mode == ScreenReadMode.CONTENT) {
   ScreenOcr.read(service, current) { text ->
    if (current()) done(if (stillHere()) text else STALE, null)
   }
   return
  }
  val safe = !tree.actionSensitive && !tree.adOrModal
  val controls = if (!safe) emptyList() else tree.controls.filter {
   mode != ScreenReadMode.SEARCH || LocalScreenState.isSearchLabel(it.label)
  }
  if (controls.isNotEmpty() && controls.size <= MAX_CHOICES) {
   val offer = ScreenButtonOffer(tree, SystemClock.elapsedRealtime() + OFFER_MS, named = controls)
   val text = numbered(controls.map { it.label to it.bounds }, tree.frame)
   val other = if (mode == ScreenReadMode.CONTROLS) tree.shownButtons.filter { label -> controls.none { it.label == label } }
    .distinct().take(12) else emptyList()
   done(text + if (other.isEmpty()) "" else "\nДругие кнопки (без автоклика): ${other.joinToString(", ")}.", offer)
   return
  }
  val snapshot = if (safe && controls.isEmpty() && Build.VERSION.SDK_INT >= 34) VisibleScreen.snapshot(service) else null
  if (snapshot != null && snapshot.pkg == expected.window.packageName &&
   snapshot.windowId == expected.window.windowId && snapshot.buttons.isNotEmpty()) {
   ScreenOcr.capture(service, snapshot.windowId, current,
    work = { image -> VisibleScreen.findIcons(image, snapshot).filter {
     it.icon.clickable && (mode != ScreenReadMode.SEARCH || it.icon == VisualIconMatcher.Icon.SEARCH)
    }.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }, { it.icon.name })) },
    failed = { if (current()) done(if (stillHere()) fallback(tree, mode) else STALE, null) },
    done = { hits ->
     if (!current()) return@capture
     if (!stillHere()) { done(STALE, null); return@capture }
     if (hits.isEmpty() || hits.size > MAX_CHOICES || hits.map { it.bounds }.distinct().size != hits.size) {
      done(fallback(tree, mode), null)
     } else {
      val offer = ScreenButtonOffer(tree, SystemClock.elapsedRealtime() + OFFER_MS, visual = snapshot, hits = hits)
      done(numbered(hits.map { iconCaption(it.icon) to it.bounds }, tree.frame), offer)
     }
    })
  } else done(fallback(tree, mode), null)
 }

 fun choose(service: PhoneAccessibilityService, offer: ScreenButtonOffer, spokenOn: LocalScreenStamp?, index: Int,
  current: () -> Boolean, done: (String) -> Unit) {
  fun checkLive() = current() && spokenOn == offer.tree.stamp && SystemClock.elapsedRealtime() < offer.until &&
   LocalScreenState.capture(service)?.let { LocalScreenState.sameActionable(offer.tree, it) } == true
  if (!checkLive()) { done(STALE); return }
  if (offer.named.isNotEmpty()) {
   val chosen = offer.named.getOrNull(index)
   if (chosen == null) { done("Такого номера в списке нет. Спроси о кнопках ещё раз."); return }
   if (service.guideOnly()) {
    done(if (service.highlightControl(chosen.bounds)) "Выделил выбранную кнопку." else "Не удалось показать рамку.")
    return
   }
   val clicked = runCatching { LocalScreenState.clickNamed(service, offer.tree, chosen) }.getOrDefault(false)
   done(if (clicked) "Нажал выбранную кнопку." else "Кнопку не удалось подтвердить. Автоматически не повторяю.")
   return
  }
  val visual = offer.visual
  val chosen = offer.hits.getOrNull(index)
  if (visual == null || chosen == null || Build.VERSION.SDK_INT < 34) { done(STALE); return }
  ScreenOcr.capture(service, visual.windowId, current,
   work = { image -> VisibleScreen.findIcons(image, visual).filter { hit ->
    offer.hits.any { it.icon == hit.icon }
   }.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }, { it.icon.name })) },
   failed = { if (current()) done(STALE) },
   done = { again ->
    if (!checkLive() || again != offer.hits || VisibleScreen.snapshot(service) != visual) done(STALE)
    else if (service.guideOnly()) {
     done(if (service.highlightControl(chosen.bounds)) "Выделил выбранный значок." else "Не удалось показать рамку.")
    } else {
     val clicked = runCatching { VisibleScreen.tryClick(service, visual, chosen.bounds) }.getOrDefault(false)
     done(if (clicked) "Нажал выбранный значок." else "Значок не удалось подтвердить. Автоматически не повторяю.")
    }
   })
 }

 private fun numbered(items: List<Pair<String, Rect>>, frame: Rect): String =
  "Кнопки на текущем экране:\n" + items.mapIndexed { i, (label, bounds) ->
   val vertical = if (bounds.centerY() < frame.centerY()) "сверху" else "снизу"
   val horizontal = if (bounds.centerX() < frame.centerX()) "слева" else "справа"
   "${i + 1}. ${label.take(70)}, $vertical $horizontal"
  }.joinToString("\n") + "\nМожно сказать «нажми» и номер или порядковое слово."

 private fun fallback(tree: LocalScreenTree, mode: ScreenReadMode): String = when (mode) {
  ScreenReadMode.SEARCH -> "Не нашёл безопасно различимую кнопку поиска на этом экране."
  else -> tree.shownButtons.take(18).joinToString(", ").take(450).let {
   if (it.isEmpty()) "На экране нет доступных подписей кнопок." else "Видимые кнопки (без автоклика): $it."
  }
 }

 private fun iconCaption(icon: VisualIconMatcher.Icon) = when (icon) {
  VisualIconMatcher.Icon.SEARCH -> "Поиск"
  VisualIconMatcher.Icon.SETTINGS -> "Настройки"
  else -> "Значок"
 }
}
