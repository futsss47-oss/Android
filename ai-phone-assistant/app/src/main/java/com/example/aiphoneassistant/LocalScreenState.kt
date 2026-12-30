package com.example.aiphoneassistant

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.security.MessageDigest

/** Local-only windows, node identity and semantics. None of these types has a network representation. */
internal data class LocalScreenStamp(val window: VoiceScreenWindow, val screenRevision: Long, val appRevision: Long)
internal data class LocalNodeId(val windowId: Int, val source: Int, val unique: String?, val viewId: String?, val kind: String)
internal data class LocalControl(val id: LocalNodeId, val path: String, val label: String, val bounds: Rect, val navigation:Boolean=false)
internal data class LocalEditable(val id: LocalNodeId, val hint: List<String>, val bounds: Rect, val enabled: Boolean, val focused: Boolean)
internal data class SearchItem(val names:List<String>, val id:String?, val bounds:Rect)
internal data class LocalScreenTree(
 val stamp: LocalScreenStamp, val frame: Rect, val fingerprint: String, val labels: List<String>,
 val shownButtons: List<String>, val controls: List<LocalControl>, val edits: List<LocalEditable>,
 val privateText: Boolean, val adOrModal: Boolean, val actionSensitive: Boolean, val items:List<SearchItem> = emptyList(), val forward:Int = 0, val agentControls:List<LocalControl> = emptyList(), val headings:List<String> = emptyList()
)
internal data class SearchTransition(
 val initial: LocalScreenTree, val existingFields: Set<LocalNodeId>
) {
 fun select(tree: LocalScreenTree, label: String): LocalEditable? {
  if (tree.stamp.window.packageName != initial.stamp.window.packageName ||
   tree.stamp.appRevision != initial.stamp.appRevision || tree.adOrModal || tree.privateText) return null
  if (tree.stamp.window != initial.stamp.window &&
   (tree.frame.width() < initial.frame.width() * 0.75 || tree.frame.height() < initial.frame.height() * 0.60)) return null
  val available = tree.edits.filter { edit -> edit.hint.any { it == label } }
  return available.singleOrNull()?.takeIf { it.enabled && it.focused && it.id !in existingFields }
 }
}

internal object LocalScreenState {
 private val readableNavigation = setOf("поиск", "искать", "лупа", "search", "настройки", "settings",
  "фильтр", "фильтры", "filters", "сортировка", "sort", "каталог", "catalog", "меню", "menu")
 private val searchLabels = setOf("поиск", "поиск товаров", "строка поиска", "поле поиска", "поисковая строка", "искать", "лупа", "search", "search products", "search field", "search here", "search box", "найти", "введите запрос", "поиск по сайту")
 private val privateLabels = Regex("""(?:^| )(?:код подтверждения|одноразовый код|pin код|пароль|password|passcode|one time code|verification code|cvv|cvc)(?: |$)""")
 private val adLabels = Regex("""(?:^| )(?:реклама|закрыть рекламу|пропустить рекламу|закрыть предложение|спецпредложение|промо|рекламный материал|спонсорский материал|спонсировано|закрыть баннер|advertisement|sponsored|promoted|skip ad|close ad)(?: |$)""")
 private val adView = Regex("""(?:^|[_.:/])(?:ad|ads|promo|interstitial|advertisement)(?:[_.:/]|$)""")
 private val ozonSearchLabels = setOf("искать на ozon", "искать на озоне", "поиск на ozon", "поиск на озоне",
  "искать в ozon", "искать в озоне")
 fun isSearchLabel(raw: String) = ScreenCommand.key(raw) in searchLabels + ozonSearchLabels ||
  VisualIconMatcher.fromCommand(ScreenCommand.key(raw)) == VisualIconMatcher.Icon.SEARCH
 fun navigationKey(packageName: String, raw: String): String {
  val label = ScreenCommand.key(raw)
  return if (packageName == "ru.ozon.app.android" && label in ozonSearchLabels) "поиск" else label
 }

 fun id(node: AccessibilityNodeInfo) = LocalNodeId(node.windowId, node.hashCode(),
  if (Build.VERSION.SDK_INT >= 33) node.uniqueId else null, node.viewIdResourceName,
  node.className?.toString().orEmpty())

 private fun safeLabel(raw: String, packageName: String) = navigationKey(packageName, raw) in readableNavigation &&
  ScreenCommand.isNavigationLabel(raw) && !DropdownCommand.blockingText(raw)

 private fun nodeBounds(node: AccessibilityNodeInfo) = Rect().apply(node::getBoundsInScreen)
 private fun surfaces(root: AccessibilityNodeInfo): Pair<Rect, Boolean> {
  val owner = root.window ?: return nodeBounds(root) to true
  return try {
   val rect = Rect().apply(owner::getBoundsInScreen)
   (if (rect.isEmpty) nodeBounds(root) else rect) to (owner.type == AccessibilityWindowInfo.TYPE_APPLICATION)
  } finally { owner.recycle() }
 }
 private fun readLabels(node: AccessibilityNodeInfo) = listOfNotNull(node.text, node.contentDescription)
  .map { it.toString().trim().take(150) }.filter(String::isNotBlank).distinct()
 fun fieldNames(node: AccessibilityNodeInfo): List<String> {
  val linked = node.labeledBy
  return try { listOfNotNull(node.hintText, node.contentDescription, linked?.text)
   .map { navigationKey(node.packageName?.toString().orEmpty(), it.toString().take(150)) }
   .filter(String::isNotBlank).distinct() }
  finally { linked?.recycle() }
 }

 fun capture(service: PhoneAccessibilityService): LocalScreenTree? {
  val root = service.rootInActiveWindow ?: return null
  return try {
   val stamp = service.screenStamp() ?: return null
   if (root.windowId != stamp.window.windowId || root.packageName?.toString() != stamp.window.packageName ||
    DropdownCommand.blockedPackage(stamp.window.packageName)) return null
   val (frame, applicationWindow) = surfaces(root)
   val hash = MessageDigest.getInstance("SHA-256")
   val labels = linkedSetOf<String>()
   val buttons = linkedSetOf<String>()
   val controls = mutableListOf<LocalControl>()
   val agentControls = mutableListOf<LocalControl>()
   val headings = linkedSetOf<String>()
   val edits = mutableListOf<LocalEditable>()
   val items = mutableListOf<SearchItem>()
   var forward = 0
   var visited = 0
   var incomplete = false
   var privateText = false
   var ads = !applicationWindow
   var sensitiveAction = false

   fun add(value: String) {
    hash.update(value.toByteArray(Charsets.UTF_8))
    hash.update(0)
   }
   fun walk(node: AccessibilityNodeInfo, depth: Int, path: String) {
    if (incomplete || !node.isVisibleToUser || node.windowId != stamp.window.windowId ||
     node.packageName?.toString() != stamp.window.packageName) return
    if (++visited > 500 || depth > 30) { incomplete = true; return }
    val bounds = nodeBounds(node)
    val available = node.isEnabled
    val editable = node.isEditable
    val names = if (node.isPassword) emptyList() else readLabels(node)
    val semantics = names + listOfNotNull(node.hintText).map { it.toString().take(150) }
    val key = semantics.joinToString(" ") { ScreenCommand.key(it) }
    if (node.isPassword || privateLabels.containsMatchIn(key)) privateText = true
    if (adLabels.containsMatchIn(key) || adView.containsMatchIn(node.viewIdResourceName.orEmpty()))
     ads = true
    if (semantics.any(DropdownCommand::blockingText)) sensitiveAction = true
    val identity = id(node)
    add("$path|$identity|$bounds|$available|$editable|" + names.joinToString("\u001f"))
    if(!editable && (node.isSelected || (Build.VERSION.SDK_INT>=28 && node.isHeading))) headings.addAll(names)
    if (labels.size < 45) names.forEach { if (labels.size < 45) labels += it }
    if (available && node.isScrollable && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }) forward++
    val isClick = node.isClickable && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
    if (!editable && !node.isPassword && isClick && !bounds.isEmpty && frame.contains(bounds)) {
     if (buttons.size < 25) names.forEach { if (buttons.size < 25) buttons += it }
     if (available && !node.isCheckable && names.all(ScreenCommand::isNavigationLabel))
      items += SearchItem(names, node.viewIdResourceName, bounds)
     if(available && !node.isCheckable && !node.isSelected){
      agentCaption(node)?.let { caption ->
       agentControls+=LocalControl(identity,path,caption,bounds,navigationNode(node))
      }
     }
     val allowed = names.firstOrNull { safeLabel(it, stamp.window.packageName) }
     if (allowed != null && names.all(ScreenCommand::isNavigationLabel) && available && !node.isCheckable)
      controls += LocalControl(identity, path, allowed, bounds)
    }
    if ((editable || identity.kind.endsWith("EditText")) && !node.isPassword && !bounds.isEmpty && frame.contains(bounds)) {
     val hints = fieldNames(node)
     val writable = editable && available && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
     if (hints.isNotEmpty() && hints.all(ScreenCommand::isDraftField)) edits += LocalEditable(identity, hints, bounds, writable, node.isFocused)
    }
    for (i in 0 until node.childCount) {
     if (incomplete) break
     val child = node.getChild(i) ?: continue
     try { walk(child, depth + 1, "$path.$i") } finally { child.recycle() }
    }
   }
   walk(root, 0, "0")
   if (incomplete || frame.isEmpty || service.screenStamp() != stamp) return null
   LocalScreenTree(stamp, frame, hash.digest().joinToString("") { "%02x".format(it) }, labels.toList(),
    buttons.toList(), controls.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }, { it.path })), edits,
    privateText, ads, sensitiveAction, items, forward, agentControls, headings.toList())
  } finally { root.recycle() }
 }

 fun clickNamed(service: PhoneAccessibilityService, proof: LocalScreenTree, chosen: LocalControl): Boolean =
  dispatchNamed(service, proof, chosen) == NavigationDispatch.DISPATCHED

 // A Compose row may expose the action on the parent and its label on a child.
 // Never inherit a nested action, secret, editable value or competing label.
 private fun agentCaption(root:AccessibilityNodeInfo):String? {
  val labels=linkedSetOf<String>()
  var remaining=24
  fun collect(node:AccessibilityNodeInfo,depth:Int):Boolean {
   if(!node.isVisibleToUser) return true
   if(depth>4 || --remaining<0 || node.childCount>remaining || node.isEditable || node.isPassword ||
     node.isCheckable || (depth>0 && node.isClickable) || node.packageName!=root.packageName ||
     node.windowId!=root.windowId) return false
   val texts=readLabels(node)
   if(texts.any { !ControlText.safe(it) }) return false
   labels.addAll(texts)
   for(i in 0 until node.childCount){
    val child=node.getChild(i) ?: return false
    try { if(!collect(child,depth+1)) return false } finally {child.recycle()}
   }
   return true
  }
  if(!collect(root,0) || labels.map(ControlText::key).distinct().size!=1) return null
  return labels.first()
 }
 private fun navigationNode(node:AccessibilityNodeInfo):Boolean {
  val kind=node.className?.toString()?.substringAfterLast('.').orEmpty()
  val resource=node.viewIdResourceName?.substringAfterLast('/').orEmpty()
  return kind.endsWith("Tab") || kind.contains("MenuItem") ||
   Regex("""(?:^|_)(?:tab|navigation|nav|menu|drawer)(?:_|$)""",RegexOption.IGNORE_CASE).containsMatchIn(resource)
 }

 fun dispatchNamed(service: PhoneAccessibilityService, proof: LocalScreenTree, chosen: LocalControl, agent:Boolean=false): NavigationDispatch {
  val refused = NavigationDispatch.NOT_DISPATCHED
  val latest = capture(service) ?: return refused
  if (!sameActionable(proof, latest) || chosen !in (if(agent) latest.agentControls else latest.controls)) return refused
  val parts = chosen.path.split(".").drop(1).map { it.toIntOrNull() ?: return refused }
  var node = service.rootInActiveWindow ?: return refused
  try {
   for (idx in parts) {
    val next = node.getChild(idx) ?: return refused
    node.recycle()
    node = next
   }
   if (!node.refresh() || service.screenStamp() != proof.stamp || id(node) != chosen.id || nodeBounds(node) != chosen.bounds ||
    !node.isEnabled || node.isEditable || node.isPassword || node.isCheckable || !node.isVisibleToUser ||
    !node.isClickable) return refused
   val labels=readLabels(node)
   if(agent){
    if(node.isSelected || agentCaption(node)!=chosen.label || chosen.navigation!=navigationNode(node)) return refused
   }else if(!labels.any { it == chosen.label && safeLabel(it, proof.stamp.window.packageName) }) return refused
   return dispatchClick(node)
  } finally { node.recycle() }
 }

 // The catch only surrounds the dispatch; never turn a dispatch error into a retryable preflight rejection.
 fun dispatchClick(node: AccessibilityNodeInfo): NavigationDispatch = runCatching {
  if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) NavigationDispatch.DISPATCHED
  else NavigationDispatch.UNCERTAIN
 }.getOrDefault(NavigationDispatch.UNCERTAIN)

 fun sensitiveScreenshotText(value: String): Boolean {
  val normalized = ScreenCommand.key(value)
  return privateLabels.containsMatchIn(normalized) || adLabels.containsMatchIn(normalized) ||
   DropdownCommand.blockingText(value) || !ScreenCommand.isNavigationLabel(value)
 }

 fun sameActionable(before: LocalScreenTree, after: LocalScreenTree) =
  before.stamp == after.stamp && before.frame == after.frame && before.fingerprint == after.fingerprint &&
   !after.privateText && !after.adOrModal && !after.actionSensitive
}
