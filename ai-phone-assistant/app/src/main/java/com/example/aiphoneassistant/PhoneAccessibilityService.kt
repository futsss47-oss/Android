package com.example.aiphoneassistant

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class PhoneAccessibilityService : AccessibilityService() {
 companion object {
  @Volatile var instance: PhoneAccessibilityService? = null
   private set
 }
 override fun onServiceConnected() { super.onServiceConnected(); instance = this }
 override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
 override fun onInterrupt() { cancelClick() }
 override fun onDestroy() { cancelClick(); if (instance === this) instance = null; super.onDestroy() }
 private val handler = android.os.Handler(android.os.Looper.getMainLooper())
 private var pendingClick: Runnable? = null

 fun cancelClick() {
  pendingClick?.let { handler.removeCallbacks(it) }
  pendingClick = null
 }

 fun foregroundPackage(): String? {
  val root = rootInActiveWindow ?: return null
  return try { root.packageName?.toString() } finally { root.recycle() }
 }

 fun isForeground(targetPackage: String): Boolean = foregroundPackage() == targetPackage

 fun clickAfterLaunch(targetPackage: String, label: String, callback: ((String) -> Unit)? = null, onStep: ((Boolean, String) -> Unit)? = null,
  isCurrent: () -> Boolean = { true }) {
  require(ScreenCommand.isNavigationLabel(label)) { "Это действие нужно выполнить вручную." }
  cancelClick()
  val expected = ScreenCommand.key(label)
  val visualIcon = VisualIconMatcher.fromCommand(expected)
  val started = android.os.SystemClock.elapsedRealtime()
  val deadline = started + 5000
  fun finish(message: String, clicked: Boolean = false) {
   cancelClick()
   notifyUser(message)
   callback?.invoke(message)
   onStep?.invoke(clicked, message)
  }
  val click = object : Runnable {
   var targetSeen = false
   var dismissedOffer = false
   var visualChecked = false
   override fun run() {
    if (!isCurrent()) { cancelClick(); return }
    val root = rootInActiveWindow
    if (root != null) {
     try {
      val active = root.packageName?.toString()
      if (targetSeen && active != targetPackage) {
       finish("Переход отменён: активное приложение сменилось.")
       return
      }
      if (active == targetPackage) {
       targetSeen = true
       when (findAndClick(root, targetPackage, expected)) {
        ClickResult.CLICKED -> { finish("Нажал «$label».", clicked = true); return }
        ClickResult.AMBIGUOUS -> { finish("Найдено несколько элементов «$label». Нажми нужный вручную."); return }
        ClickResult.NOT_READY -> if (!dismissedOffer) {
         dismissedOffer = dismissOffer(root, targetPackage)
        }
       }
       if (visualIcon != null && visualIcon.clickable && !visualChecked &&
        android.os.Build.VERSION.SDK_INT >= 34 && android.os.SystemClock.elapsedRealtime() >= started + 1250) {
        visualChecked = true
        val snapshot = VisibleScreen.snapshot(this@PhoneAccessibilityService)
        if (snapshot != null && snapshot.pkg == targetPackage && snapshot.buttons.isNotEmpty()) {
         val step = this
         val current = { pendingClick === step && isCurrent() }
         fun keepLooking() { if (current()) handler.postDelayed(step,200) }
         ScreenOcr.capture(this@PhoneAccessibilityService,snapshot.windowId,current,
          work = { image -> VisibleScreen.findIcons(image,snapshot).filter { it.icon == visualIcon } },
          failed = ::keepLooking,
          done = { hits ->
           if (hits.size > 1) finish("Вижу несколько значков «$label». Нажми нужный вручную.")
           else if (hits.size != 1) keepLooking()
           else handler.postDelayed({
            if (current() && android.os.SystemClock.elapsedRealtime() >= deadline) keepLooking()
            else if (current()) {
             val fresh = VisibleScreen.snapshot(this@PhoneAccessibilityService)
             if (fresh != snapshot) keepLooking()
             else ScreenOcr.capture(this@PhoneAccessibilityService,snapshot.windowId,current,
              work = { image -> VisibleScreen.findIcons(image,snapshot).filter { it.icon == visualIcon } },
              failed = ::keepLooking,
              done = { again ->
               if (android.os.SystemClock.elapsedRealtime() < deadline && again == hits &&
                VisibleScreen.snapshot(this@PhoneAccessibilityService) == snapshot &&
                VisibleScreen.tryClick(this@PhoneAccessibilityService,snapshot,hits.single().bounds))
                finish("Нажал значок «$label».", clicked = true)
               else keepLooking()
              })
            }
           },420)
          })
         return
        }
       }
      }
     } finally { root.recycle() }
    }
    if (android.os.SystemClock.elapsedRealtime() < deadline) handler.postDelayed(this, 200)
    else finish("На экране не нашёл доступную кнопку «$label».")
   }
  }
  pendingClick = click
  handler.postDelayed(click, 250)
 }

 private val taxiSearchFields = setOf("поиск адреса", "введите адрес", "найти адрес или место", "поиск")
 private val destinationFields = listOf("куда", "куда едем", "куда поедем", "адрес назначения", "введите адрес назначения")

 internal fun fillAfterLaunch(targetPackage: String, labels: List<String>, value: String,
  callback: (String) -> Unit, mapRoute: Boolean = false, taxi: Boolean = false) {
  require(labels.isNotEmpty() && labels.all(ScreenCommand::isDraftField) && value.length <= 500 && (taxi || value.isNotBlank()))
  cancelClick()
  val keys = labels.map(ScreenCommand::key).toSet()
  val destinationKeys = if (taxi) keys + ScreenCommand.taxiDestinationFields else keys
  val started = android.os.SystemClock.elapsedRealtime()
  val deadline = started + if (mapRoute || taxi) 9500 else 6000
  val isDestination = taxi || keys == destinationFields.toSet()
  fun finish(message: String) {
   cancelClick()
   notifyUser(message)
   callback(message)
  }
  val task = object : Runnable {
   var targetSeen = false
   var dismissedOffer = false
   var destinationOpened = false
   var routeOpened = false
   var taxiOpened = false
   var destinationFilled = false
   var checkedScreenshot = false
   var visualDestinationWindow: Int? = null
   var typedDestinationWindow: Int? = null
   var lastTaxiSuggestion: List<String>? = null
   var taxiSuggestionClickedAt: Long? = null
   override fun run() {
    val root = rootInActiveWindow
    if (root != null) {
     try {
      val pkg = root.packageName?.toString()
      if (pkg == targetPackage) {
       targetSeen = true
       if (taxi && !taxiOpened && !destinationOpened) {
        when (findAndClick(root, targetPackage, "такси")) {
         ClickResult.CLICKED -> {
          taxiOpened = true
          if (value.isBlank()) finish("Открыл «Такси». Куда едем?")
          else handler.postDelayed(this, 250)
          return
         }
         ClickResult.AMBIGUOUS -> { finish("Нашёл несколько элементов «Такси». Открой раздел вручную."); return }
         ClickResult.NOT_READY -> Unit
        }
       }
       val alt = if (destinationOpened && taxi) destinationKeys + taxiSearchFields
        else if (destinationOpened) destinationKeys + setOf("поиск адреса", "введите адрес") else destinationKeys
       if (destinationFilled) {
        if (taxi && targetPackage == "ru.yandex.taxi") {
         val selectedAt = taxiSuggestionClickedAt
         if (selectedAt != null) {
          if (hasTaxiRoutePreview(root, targetPackage, value)) {
           finish("Адрес назначения выбран. Проверь маршрут в Яндекс Go. Заказ не отправлен.")
           return
          }
          if (android.os.SystemClock.elapsedRealtime() >= selectedAt + 1200) {
           finish("Нажал точную подсказку. Проверь адрес назначения в Яндекс Go. Заказ не отправлен.")
           return
          }
         } else if (typedDestinationWindow == root.windowId) {
          val (fingerprint, clicked) = chooseTaxiSuggestion(root, targetPackage, value, destinationKeys, lastTaxiSuggestion)
          lastTaxiSuggestion = fingerprint
          if (clicked == false) {
           finish("Не удалось выбрать адрес автоматически. Нажми нужную подсказку вручную.")
           return
          }
          if (clicked == true) taxiSuggestionClickedAt = android.os.SystemClock.elapsedRealtime()
         }
         if (taxiSuggestionClickedAt != null || android.os.SystemClock.elapsedRealtime() < deadline) {
          handler.postDelayed(this, 250)
         } else finish("Ввёл адрес. Выбери нужный вариант на экране.")
         return
        }
        when (findAndClick(root, targetPackage, ScreenCommand.key(value))) {
         ClickResult.CLICKED -> { finish("Выбрал адрес в Яндекс Картах. Проверь маршрут на экране."); return }
         ClickResult.AMBIGUOUS -> { finish("Ввёл адрес. Выбери нужный вариант на экране."); return }
         ClickResult.NOT_READY -> Unit
        }
       } else if (value.isNotBlank()) when (setDraft(root, targetPackage, alt, value, taxi && destinationOpened, taxi)) {
        ClickResult.CLICKED -> {
         if (mapRoute || taxi) {
          destinationFilled = true
          typedDestinationWindow = root.windowId
          handler.postDelayed(this, 250)
          return
         }
         finish(if (isDestination) "Ввёл адрес назначения. Проверь подсказку и подтверди поездку сам."
          else "Ввёл текст в поле «${labels.first()}». Ничего не отправил.")
         return
        }
        ClickResult.AMBIGUOUS -> { finish("Нашёл несколько подходящих полей. Выбери нужное вручную."); return }
        ClickResult.NOT_READY -> Unit
       }
       if (taxi && value.isNotBlank() && !destinationFilled && !checkedScreenshot &&
        android.os.Build.VERSION.SDK_INT >= 34 && android.os.SystemClock.elapsedRealtime() - started >= 4500) {
        checkedScreenshot = true
        val expectedWindow = root.windowId
        val running = this
        try {
         ScreenOcr.read(this@PhoneAccessibilityService, { pendingClick === running }) { text ->
          val words = ScreenCommand.key(text)
          if (ScreenCommand.taxiDestinationFields.any { words.contains(it) }) visualDestinationWindow = expectedWindow
         }
        } catch (_: Exception) {
         // The existing accessibility search can still complete when capture is unavailable.
        }
       }
       if (!destinationFilled && !dismissedOffer && dismissOffer(root, targetPackage)) {
        dismissedOffer = true
        handler.postDelayed(this, 250)
        return
       }
       if (!destinationFilled && isDestination && !destinationOpened) {
        for (label in destinationKeys) {
         when (findAndClick(root, targetPackage, label)) {
          ClickResult.CLICKED -> {
           destinationOpened = true
           if (value.isBlank()) { finish("Открыл выбор адреса. Куда едем?"); return }
           break
          }
          ClickResult.AMBIGUOUS -> { finish("Не могу однозначно выбрать поле «Куда»."); return }
          ClickResult.NOT_READY -> Unit
         }
        }
       }
       if (mapRoute && !destinationFilled && !destinationOpened && !routeOpened) {
        for (label in listOf("маршруты", "маршрут", "построить маршрут")) {
         when (findAndClick(root, targetPackage, label)) {
          ClickResult.CLICKED -> { routeOpened = true; break }
          ClickResult.AMBIGUOUS -> { finish("Не могу однозначно выбрать кнопку маршрутов."); return }
          ClickResult.NOT_READY -> Unit
         }
        }
       }
      } else if (targetSeen) {
       finish("Ввод отменён: приложение на экране сменилось.")
       return
      }
     } finally { root.recycle() }
    }
    if (android.os.SystemClock.elapsedRealtime() < deadline) handler.postDelayed(this, 200)
    else if (taxiSuggestionClickedAt != null) finish("Нажал точную подсказку. Проверь адрес назначения в Яндекс Go. Заказ не отправлен.")
    else if (destinationFilled) finish("Ввёл адрес. Выбери нужный вариант на экране.")
    else if (visualDestinationWindow != null) finish("Вижу поле назначения, но Android не разрешил ввести в него адрес.")
    else finish("Не нашёл подходящее поле «${labels.first()}». Текст не введён.")
   }
  }
  pendingClick = task
  handler.postDelayed(task, 250)
 }

 /** An address must be in a visible clickable suggestion row within the still-open destination search. */
 private fun chooseTaxiSuggestion(root: AccessibilityNodeInfo, pkg: String, query: String, destinationKeys: Set<String>,
  previous: List<String>?): Pair<List<String>?, Boolean?> {
  data class Row(val node: AccessibilityNodeInfo, val labels: List<String>)
  fun eligible(node: AccessibilityNodeInfo): Boolean =
   node.packageName?.toString() == pkg && node.windowId == root.windowId &&
    node.isVisibleToUser && node.isEnabled && !node.isEditable && !node.isPassword
  fun labelsFor(row: AccessibilityNodeInfo): List<String>? {
   val labels = mutableListOf<String>()
   var count = 0
   fun walk(node: AccessibilityNodeInfo, depth: Int): Boolean {
    if (!node.isVisibleToUser) return true
    if (++count > 28 || depth > 5 || !eligible(node) || (depth > 0 && node.isClickable)) return false
    val current = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
     .flatMap(String::lines).map(String::trim).filter(String::isNotBlank)
    if (current.any { !ScreenCommand.isNavigationLabel(it) }) return false
    labels += current
    for (i in 0 until node.childCount) {
     val child = node.getChild(i) ?: continue
     try { if (!walk(child, depth + 1)) return false } finally { child.recycle() }
    }
    return true
   }
   if (!row.isClickable || !row.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } || !walk(row, 0)) return null
   return labels.distinct().sorted().takeIf { it.any(TaxiAddressMatch::isAddressLabel) }
  }
  fun collect(tree: AccessibilityNodeInfo, rows: MutableList<Row>): Boolean {
   val focused = tree.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
   val destinationFocused = try {
    if (focused.packageName?.toString() != pkg || focused.windowId != tree.windowId ||
     !focused.isVisibleToUser || !focused.isEditable || !focused.isFocused || focused.isPassword || !focused.isEnabled) return false
    val labeledBy = focused.labeledBy
    val labels = try { listOfNotNull(focused.hintText, focused.contentDescription, labeledBy?.text)
      .map { ScreenCommand.key(it.toString()) }
    } finally { labeledBy?.recycle() }
    if (labels.any { it.startsWith("откуда") || it.contains("посадки") || it.contains("подачи") }) return false
    val text = focused.text?.toString().orEmpty()
    TaxiAddressMatch.isSameSearchText(query, text) &&
     (labels.isEmpty() || labels.any { it in destinationKeys || it in taxiSearchFields } ||
      ScreenCommand.key(text) == ScreenCommand.key(query))
   } finally { focused.recycle() }
   if (!destinationFocused) return false
   var seen = 0
   var incomplete = false
   var checkoutVisible = false
   fun walk(node: AccessibilityNodeInfo, depth: Int) {
    if (incomplete || !node.isVisibleToUser || node.packageName?.toString() != pkg) return
    if (++seen > 500 || depth > 30) { incomplete = true; return }
    val keys = listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).flatMap(String::lines)
     .map(ScreenCommand::key)
    if (keys.any { it == "заказать" || it.startsWith("заказать такси") || it == "подтвердить заказ" }) checkoutVisible = true
    if (eligible(node) && node.isClickable) {
     val labels = labelsFor(node)
     if (labels != null) {
      rows += Row(AccessibilityNodeInfo.obtain(node), labels)
      return
     }
    }
    for (i in 0 until node.childCount) {
     val child = node.getChild(i) ?: continue
     try { walk(child, depth + 1) } finally { child.recycle() }
    }
   }
   walk(tree, 0)
   return !incomplete && !checkoutVisible
  }
  fun matched(rows: List<Row>): Row? =
   TaxiAddressMatch.uniqueRow(query, rows.map(Row::labels))?.let(rows::get)
  val rows = mutableListOf<Row>()
  val freshRows = mutableListOf<Row>()
  try {
   if (!collect(root, rows)) return null to null
   val row = matched(rows) ?: return null to null
   if (previous != row.labels) return row.labels to null
   val current = rootInActiveWindow
   try {
    if (current == null || current.packageName?.toString() != pkg || current.windowId != root.windowId ||
     !collect(current, freshRows)) return null to null
    val fresh = matched(freshRows) ?: return null to null
    if (fresh.node != row.node || fresh.labels != row.labels ||
     !fresh.node.refresh() || labelsFor(fresh.node) != row.labels) return null to null
    return row.labels to fresh.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
   } finally { current?.recycle() }
  } finally { rows.forEach { it.node.recycle() }; freshRows.forEach { it.node.recycle() } }
 }

 /** Only report a verified selection when the same exact address and a route action are visible. */
 private fun hasTaxiRoutePreview(root: AccessibilityNodeInfo, pkg: String, query: String): Boolean {
  var count = 0
  var route = false
  var address = false
  var searching = false
  fun walk(node: AccessibilityNodeInfo, depth: Int) {
   if (++count > 300 || depth > 25 || !node.isVisibleToUser || node.packageName?.toString() != pkg) return
   val labels = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
   val keys = labels.map(ScreenCommand::key)
   if (node.isEditable && node.isFocused) searching = true
   if (keys.any { it == "заказать" || it.startsWith("заказать такси") || it == "выбрать способ оплаты" }) route = true
   if (!node.isEditable && TaxiAddressMatch.uniqueRow(query, listOf(labels)) == 0) address = true
   for (i in 0 until node.childCount) {
    val child = node.getChild(i) ?: continue
    try { walk(child, depth + 1) } finally { child.recycle() }
   }
  }
  walk(root, 0)
  return count <= 300 && route && address && !searching
 }

 private fun setDraft(root: AccessibilityNodeInfo, targetPackage: String, labels: Set<String>, value: String, allowFocused: Boolean = false, taxi: Boolean = false): ClickResult {
  val matches = mutableListOf<AccessibilityNodeInfo>()
  var visited = 0
  var incomplete = false
  fun collect(node: AccessibilityNodeInfo, depth: Int) {
   if (matches.size > 1 || incomplete || !node.isVisibleToUser ||
    node.packageName?.toString() != targetPackage) return
   if (++visited > 500 || depth > 30) { incomplete = true; return }
   val labeledBy = node.labeledBy
   val names = try { listOf(node.hintText, node.contentDescription, labeledBy?.text,
    node.text?.takeIf { taxi && ScreenCommand.key(it.toString()) in ScreenCommand.taxiDestinationFields }).mapNotNull {
    it?.toString()?.takeIf(String::isNotBlank)
   } } finally { labeledBy?.recycle() }
   if (node.isEditable && !node.isPassword && node.isEnabled &&
    (node.inputType and android.text.InputType.TYPE_MASK_CLASS) in setOf(android.text.InputType.TYPE_NULL, android.text.InputType.TYPE_CLASS_TEXT) &&
    node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT } &&
    (names.any { ScreenCommand.key(it) in labels } || (allowFocused && node.isFocused && names.isEmpty())) &&
    names.all(ScreenCommand::isDraftField) && (!taxi || names.none {
     ScreenCommand.key(it) in setOf("точка посадки", "откуда", "адрес подачи", "место посадки")
    })
   ) matches.add(AccessibilityNodeInfo.obtain(node))
   for (i in 0 until node.childCount) {
    if (matches.size > 1 || incomplete) break
    val child = node.getChild(i) ?: continue
    try { collect(child, depth + 1) } finally { child.recycle() }
   }
  }
  try {
   collect(root, 0)
   if (matches.size > 1 || incomplete) return ClickResult.AMBIGUOUS
   val field = matches.singleOrNull() ?: return ClickResult.NOT_READY
   val foreground = rootInActiveWindow
   try {
    if (foreground == null || foreground.packageName?.toString() != targetPackage ||
     foreground.windowId != root.windowId || !field.refresh() || !field.isEditable ||
     field.isPassword || !field.isVisibleToUser || !field.isEnabled) return ClickResult.NOT_READY
    val args = android.os.Bundle().apply {
     putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
    }
    return if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
     ClickResult.CLICKED else ClickResult.NOT_READY
   } finally { foreground?.recycle() }
  } finally { matches.forEach { it.recycle() } }
 }

 private fun dismissOffer(root: AccessibilityNodeInfo, pkg: String): Boolean {
  var visited = 0
  fun dismiss(node: AccessibilityNodeInfo, depth: Int): Boolean {
   if (++visited > 300 || depth > 20 || !node.isVisibleToUser || node.packageName?.toString() != pkg) return false
   val pane = if (android.os.Build.VERSION.SDK_INT >= 28) node.paneTitle?.toString().orEmpty() else ""
   val label = listOf(node.text, node.contentDescription, pane).joinToString(" ") { it?.toString().orEmpty() }
   if (Regex("реклам|акци|спецпредлож|промо").containsMatchIn(ScreenCommand.key(label))) {
    for (name in listOf("закрыть рекламу", "закрыть предложение", "закрыть", "пропустить", "позже")) {
     when (findAndClick(node, pkg, name)) {
      ClickResult.CLICKED -> return true
      ClickResult.AMBIGUOUS -> return false
      ClickResult.NOT_READY -> Unit
     }
    }
   }
   for (index in 0 until node.childCount) {
    if (visited >= 300) break
    val child = node.getChild(index) ?: continue
    try { if (dismiss(child, depth + 1)) return true } finally { child.recycle() }
   }
   return false
  }
  return dismiss(root, 0)
 }

 private enum class ClickResult { CLICKED, AMBIGUOUS, NOT_READY }

 /** Traverse only the foreground application's visible node tree. Never export its contents. */
 private fun findAndClick(root: AccessibilityNodeInfo, targetPackage: String, label: String): ClickResult {
  val matches = mutableListOf<AccessibilityNodeInfo>()
  var visited = 0
  var incomplete = false
  fun collect(node: AccessibilityNodeInfo, depth: Int) {
   if (matches.size >= 2 || !node.isVisibleToUser) return
   if (++visited > 500 || depth > 30) { incomplete = true; return }
   if (node.packageName?.toString() != targetPackage) return
   val named = !node.isPassword && !node.isEditable && listOf(node.text, node.contentDescription).any {
    it != null && ScreenCommand.key(it.toString()) == label
   }
   if (named) {
    var button: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
    var levels = 0
    while (button != null && !button.isClickable && levels++ < 4) {
     val parent = button.parent
     button.recycle()
     button = parent
    }
    if (button != null) {
     if (button.isClickable && button.isEnabled && button.isVisibleToUser && !button.isEditable &&
      !button.isPassword && button.packageName?.toString() == targetPackage &&
      listOfNotNull(button.text, button.contentDescription).all {
       it.isBlank() || ScreenCommand.isNavigationLabel(it.toString())
      } && matches.none { it == button }) matches.add(button)
     else button.recycle()
    }
   }
   for (i in 0 until node.childCount) {
    if (matches.size >= 2 || incomplete) break
    val child = node.getChild(i) ?: continue
    try { collect(child, depth + 1) } finally { child.recycle() }
   }
  }
  try {
   collect(root, 0)
   if (matches.size > 1 || incomplete) return ClickResult.AMBIGUOUS
   val button = matches.singleOrNull() ?: return ClickResult.NOT_READY
   // Refresh the node just before acting so a stale tree cannot click after a screen change.
   val foreground = rootInActiveWindow
   try {
    if (foreground == null || foreground.packageName?.toString() != targetPackage || foreground.windowId != root.windowId ||
     !button.refresh() || !button.isVisibleToUser || !button.isEnabled) return ClickResult.NOT_READY
    return if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) ClickResult.CLICKED else ClickResult.NOT_READY
   } finally { foreground?.recycle() }
  } finally { matches.forEach { it.recycle() } }
 }

 private fun notifyUser(message: String) {
  android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
 }
 fun goBack() { performGlobalAction(GLOBAL_ACTION_BACK) }
 fun goHome() { performGlobalAction(GLOBAL_ACTION_HOME) }
 fun scroll(down: Boolean) {
  val root = rootInActiveWindow ?: throw IllegalStateException("Экран недоступен")
  val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
  try {
   if (!scrollNode(root, action)) throw IllegalStateException("Не найден прокручиваемый элемент")
  } finally { root.recycle() }
 }
 private fun scrollNode(node: AccessibilityNodeInfo, action: Int): Boolean {
  if (node.isScrollable && node.performAction(action)) return true
  for (i in 0 until node.childCount) {
   val child = node.getChild(i) ?: continue
   try { if (scrollNode(child, action)) return true }
   finally { child.recycle() }
  }
  return false
 }
}