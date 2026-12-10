package com.example.aiphoneassistant

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo

/** Only opens installed VPN providers and selects a unique, direction-specific exposed control.
 * Android has no public API for this app to disconnect another provider or confirm VPN consent.
 */
internal class VpnController(context: Context) {
 private val ctx = context.applicationContext
 private val handler = Handler(Looper.getMainLooper())
 private val prefs = ctx.getSharedPreferences("local_vpn_usage", Context.MODE_PRIVATE)
 private var generation = 0
 private var pending: Pair<Boolean, List<VpnCandidate>>? = null
 private var pendingDeadline = 0L
 private var ownObservedConnection: Pair<Network, String>? = null

 fun cancel() {
  generation++
  pending = null
  handler.removeCallbacksAndMessages(null)
 }

 fun followUp(raw: String): VpnCommand? {
  val (enable, choices) = pending ?: return null
  if (SystemClock.uptimeMillis() > pendingDeadline) {
   pending = null
   return null
  }
  val input = raw.trim().replace(Regex("""^(?:включи|подключи|выбери|через)\s+""", RegexOption.IGNORE_CASE), "")
  val index = VpnCommands.numberedChoice(raw)
  val item = if (index != null) choices.getOrNull(index - 1) else VpnCommands.targetMatches(input, choices).singleOrNull()
  return item?.let { VpnCommand(enable, it.packageName) }
 }

 @Suppress("DEPRECATION")
 private fun installed(): List<VpnCandidate> {
  val pm = ctx.packageManager
  return runCatching {
   pm.queryIntentServices(Intent(VpnService.SERVICE_INTERFACE), 0).mapNotNull { result ->
    val service = result.serviceInfo ?: return@mapNotNull null
    if (!service.enabled || service.permission != "android.permission.BIND_VPN_SERVICE" ||
     pm.getLaunchIntentForPackage(service.packageName) == null) return@mapNotNull null
    VpnCandidate(service.packageName, service.applicationInfo.loadLabel(pm).toString().trim().take(80).ifBlank { service.packageName })
   }.distinctBy { it.packageName }.sortedBy { VpnCommands.key(it.label) }
  }.getOrDefault(emptyList())
 }

 private data class NetworkState(val visibleVpn: Set<Network>, val online: Boolean)
 @Suppress("DEPRECATION")
 private fun networkState(): NetworkState? = runCatching {
  val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
  val active = cm.activeNetwork
  val vpn = (cm.allNetworks.toList() + listOfNotNull(active)).distinct().filter { network ->
   cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
  }.toSet()
  NetworkState(vpn, active != null && cm.getNetworkCapabilities(active) != null)
 }.getOrNull()

 private fun openSettings(source: Context): Boolean = runCatching {
  source.startActivity(Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  true
 }.getOrDefault(false)

 private fun offerSettings(source: Context, reason: String, reply: (String) -> Unit) {
  reply(if (openSettings(source)) "$reason Открыл настройки VPN: проверь подключение там."
   else "$reason Открой системные настройки VPN вручную.")
 }

 fun run(command: VpnCommand, isCurrent: () -> Boolean, reply: (String) -> Unit) {
  cancel()
  val token = generation
  if (!isCurrent()) return
  val service = PhoneAccessibilityService.instance
  val source: Context = service ?: ctx
  val before = networkState()
  val candidates = installed()
  val explicit = command.app?.let { VpnCommands.targetMatches(it, candidates) }
  if (explicit != null && explicit.size != 1) {
   reply(if (explicit.isEmpty()) "Не нашёл установленное VPN-приложение «${command.app}»." else "Нашёл несколько VPN-приложений с этим названием. Уточни название.")
   return
  }
  if (before == null) {
   offerSettings(source, "Android не показал состояние VPN.", reply)
   return
  }
  val own = ownObservedConnection?.takeIf { it.first in before.visibleVpn }
  if (command.enable && before.visibleVpn.isNotEmpty()) {
   if (explicit == null || own?.second == explicit.single().packageName) reply("Android уже показывает активный VPN. Ничего не переключал.")
   else offerSettings(source, "Уже активен VPN, а его приложение Android не раскрывает. Не переключаю его автоматически.", reply)
   return
  }
  if (!command.enable && before.visibleVpn.isEmpty()) {
   offerSettings(source, "Android не показывает активный VPN для помощника, поэтому я не буду нажимать кнопку наугад.", reply)
   return
  }
  val target = explicit?.single() ?: if (command.enable) VpnCommands.preferred(candidates,
   candidates.associate { it.packageName to prefs.getInt(it.packageName, 0) })
   else own?.let { pair -> candidates.singleOrNull { it.packageName == pair.second } } ?: candidates.singleOrNull()

  if (target == null) {
   if (command.enable && candidates.isNotEmpty()) {
    val choices = candidates.take(6)
    pending = true to choices
    pendingDeadline = SystemClock.uptimeMillis() + 60_000
    reply("Какой VPN включить? " + choices.mapIndexed { index, app -> "${index + 1}. ${app.label}" }.joinToString("; ") +
     if (candidates.size > choices.size) ". Можно также назвать другое установленное VPN-приложение в новой команде." else ".")
   } else offerSettings(source, if (candidates.isEmpty()) "Не нашёл приложения, которые Android показывает как VPN." else "Android не раскрывает, какое приложение держит текущий VPN.", reply)
   return
  }
  val pkg = target.packageName
  val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
  if (launch == null || !runCatching { source.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)) {
   offerSettings(source, "Не смог открыть ${target.label}.", reply)
   return
  }
  if (service == null) {
   reply("Открыл ${target.label}. Доступ к управлению экраном выключен, кнопку нужно нажать вручную.")
   return
  }

  val deadline = SystemClock.uptimeMillis() + 7_000
  var seen = false
  var previous: String? = null
  var clickedAt: Long? = null
  lateinit var poll: Runnable
  poll = Runnable {
   if (token != generation || !isCurrent() || PhoneAccessibilityService.instance !== service) return@Runnable
   val now = SystemClock.uptimeMillis()
   val buttonClickedAt = clickedAt
   if (buttonClickedAt != null) {
    val after = networkState()
    val active = after?.visibleVpn.orEmpty()
    if (command.enable && active.size == 1 && active.none { it in before.visibleVpn }) {
     ownObservedConnection = active.single() to pkg
     prefs.edit().putInt(pkg, (prefs.getInt(pkg, 0).coerceIn(0, 100_000) + 1)).apply()
     reply("Нажал подключение в ${target.label}; Android показывает активный VPN.")
    } else if (!command.enable && after?.online == true && active.isEmpty()) {
     ownObservedConnection = null
     reply("Нажал отключение в ${target.label}; Android больше не показывает активный VPN.")
    } else if (now >= buttonClickedAt + 9_000) {
     reply("Нажал кнопку в ${target.label}, но Android не подтвердил изменение VPN. Проверь экран: если появилось системное разрешение, реши вручную.")
    } else handler.postDelayed(poll, 300)
    return@Runnable
   }
   val root = service.rootInActiveWindow
   try {
    val foreground = root?.packageName?.toString()
    if (foreground == pkg && root != null) {
     seen = true
     val button = uniqueToggle(root, pkg, command.enable)
     if (button != null) {
      try {
       val proof = "${root.windowId}:${VpnCommands.key((button.text ?: button.contentDescription ?: "").toString())}"
       // Two snapshots, unchanged direction and foreground, then a refreshed node.
       if (previous == proof) {
        val fresh = service.rootInActiveWindow
        try {
         if (token != generation || !isCurrent()) return@Runnable
         if (fresh != null && fresh.packageName?.toString() == pkg && fresh.windowId == root.windowId) {
          val next = uniqueToggle(fresh, pkg, command.enable)
          try {
           if (next != null && next == button && next.refresh() && safeToggle(next, command.enable) &&
            next.performAction(AccessibilityNodeInfo.ACTION_CLICK)) clickedAt = now
          } finally { next?.recycle() }
         }
        } finally { fresh?.recycle() }
       }
       previous = proof
      } finally { button.recycle() }
     } else previous = null
    } else if (seen && foreground != null) {
     reply("Экран сменился. VPN автоматически не переключал; системные разрешения нужно подтверждать вручную.")
     return@Runnable
    }
   } finally { root?.recycle() }
   if (clickedAt != null || now < deadline) handler.postDelayed(poll, 300)
   else reply("Открыл ${target.label}, но не нашёл единственной однозначной кнопки VPN. Ничего не нажал.")
  }
  handler.postDelayed(poll, 350)
 }

 private val unsafe = Regex("""(?:^|\s)(?:подписка|подписаться|subscription|subscribe|trial|тариф|бесплатно|оплатить|pay|purchase|buy|купить|allow|разрешить|agree|accept|always on|lockdown|kill switch|постоянный впн|постоянный vpn|блокировать трафик)(?:\s|$)""")

 private fun safeToggle(node: AccessibilityNodeInfo, enable: Boolean): Boolean {
  if (!node.isClickable || !node.isEnabled || !node.isVisibleToUser || node.isEditable || node.isPassword ||
   node.isCheckable || node.actionList.none { it.id == AccessibilityNodeInfo.ACTION_CLICK }) return false
  val ownLabels = listOfNotNull(node.text, node.contentDescription)
  if (ownLabels.none { VpnCommands.exactLabel(it, enable) } ||
   ownLabels.any { unsafe.containsMatchIn(VpnCommands.key(it.toString())) || VpnCommands.exactLabel(it, !enable) }) return false
  // Don't trust an otherwise reasonable verb embedded in a purchase/authentication card.
  for (i in 0 until minOf(node.childCount, 12)) {
   val child = node.getChild(i) ?: continue
   try {
    if (listOfNotNull(child.text, child.contentDescription).any { unsafe.containsMatchIn(VpnCommands.key(it.toString())) }) return false
   } finally { child.recycle() }
  }
  if (node.childCount > 12) return false
  if (ownLabels.any(VpnCommands::explicitVpnLabel)) return true
  return nearbyVpnState(node, enable)
 }

 /** A bare Connect/Disconnect can be a profile, subscription, or unrelated control.
  * Require VPN context and the expected pre-action status in the same small UI group.
  */
 private fun nearbyVpnState(button: AccessibilityNodeInfo, enable: Boolean): Boolean {
  var group = button.parent
  repeat(2) {
   val root = group ?: return false
   var count = 0
   var context = false
   var expected = false
   var unsafeGroup = false
   fun inspect(node: AccessibilityNodeInfo, depth: Int) {
    if (!node.isVisibleToUser || node.windowId != button.windowId ||
     node.packageName?.toString() != button.packageName?.toString()) return
    if (++count > 28 || depth > 4) { unsafeGroup = true; return }
    if (node.isEditable || node.isPassword) { unsafeGroup = true; return }
    val labels = listOfNotNull(node.text, node.contentDescription)
    context = context || labels.any(VpnCommands::explicitVpnLabel)
    expected = expected || labels.any { VpnCommands.indicatesExpectedState(it, enable) }
    unsafeGroup = unsafeGroup || labels.any { unsafe.containsMatchIn(VpnCommands.key(it.toString())) ||
     VpnCommands.indicatesExpectedState(it, !enable) }
    for (i in 0 until node.childCount) {
     if (unsafeGroup) return
     val child = node.getChild(i) ?: continue
     try { inspect(child, depth + 1) } finally { child.recycle() }
    }
   }
   try {
    inspect(root, 0)
    if (unsafeGroup) return false
    if (context && expected) return true
    if (it == 0) group = root.parent
   } finally { root.recycle() }
  }
  return false
 }

 @Suppress("DEPRECATION")
 private fun uniqueToggle(root: AccessibilityNodeInfo, pkg: String, enable: Boolean): AccessibilityNodeInfo? {
  val matches = mutableListOf<AccessibilityNodeInfo>()
  var visited = 0
  var incomplete = false
  fun walk(node: AccessibilityNodeInfo, depth: Int) {
   if (matches.size > 1 || incomplete || !node.isVisibleToUser || node.packageName?.toString() != pkg) return
   if (++visited > 320 || depth > 25) { incomplete = true; return }
   if (safeToggle(node, enable)) matches += AccessibilityNodeInfo.obtain(node)
   for (i in 0 until node.childCount) {
    val child = node.getChild(i) ?: continue
    try { walk(child, depth + 1) } finally { child.recycle() }
   }
  }
  walk(root, 0)
  if (!incomplete && matches.size == 1) return matches.single()
  matches.forEach { it.recycle() }
  return null
 }
}
