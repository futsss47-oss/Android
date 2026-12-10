package com.example.aiphoneassistant

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Normal Android Home action; deliberately does not force-stop or remove an app from Recents. */
internal object AppClose {
 fun execute(context: Context, command: AppCloseCommand, isCurrent: () -> Boolean = { true },
  callback: (String) -> Unit) {
  val main = Handler(Looper.getMainLooper())
  if (Looper.myLooper() != Looper.getMainLooper()) {
   main.post { execute(context, command, isCurrent, callback) }
   return
  }
  fun report(message: String) { if (isCurrent()) callback(message) }
  if (!isCurrent()) return
  val service = PhoneAccessibilityService.instance
  if (service == null) { report("Включи доступ к управлению экраном, чтобы выйти из приложения."); return }
  val foreground = service.foregroundPackage()
  val actions = PhoneActions(context)
  val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
  val homePackages = context.packageManager.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)
   .mapNotNull { it.activityInfo?.packageName }.toMutableSet()
  context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.let(homePackages::add)
  val blocked = homePackages + setOf(context.packageName, "android", "com.android.systemui", "com.android.settings")
  val installed = actions.installedApps()
  val matched = command.targetName?.let { name -> actions.appMatches(name).map { it.component.packageName }.toSet() }
  when (AppClosePolicy.decide(foreground, blocked, installed.map { it.component.packageName }.toSet(), matched)) {
   AppClosePolicy.Decision.NAMED_UNRESOLVED -> {
    report("Не удалось однозначно найти приложение «${command.targetName}»."); return
   }
   AppClosePolicy.Decision.NO_ELIGIBLE_FOREGROUND -> {
    report("Сейчас нет открытого приложения, из которого можно выйти."); return
   }
   AppClosePolicy.Decision.DIFFERENT_APP -> {
    report("«${command.targetName}» сейчас не на экране. Я не стал его открывать."); return
   }
   AppClosePolicy.Decision.EXIT -> Unit
  }
  val label = installed.firstOrNull { it.component.packageName == foreground }?.label
   ?.takeIf(String::isNotBlank)?.let { "«$it»" } ?: "приложения"
  if (!isCurrent()) return
  if (PhoneAccessibilityService.instance !== service || service.foregroundPackage() != foreground) {
   report("Активное приложение сменилось. Выход отменён."); return
  }
  if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) {
   report("Android не выполнил переход на главный экран."); return
  }
  val deadline = SystemClock.elapsedRealtime() + 1_750
  main.post(object : Runnable {
   var previous: String? = null
   override fun run() {
    if (!isCurrent()) return
    if (PhoneAccessibilityService.instance !== service) {
     report("Не удалось проверить переход: управление экраном отключено."); return
    }
    val observed = service.foregroundPackage()
    val changed = observed != null && observed != foreground && observed !in setOf("android", "com.android.systemui") &&
     !observed.contains("permissioncontroller", ignoreCase = true)
    if (changed && observed in homePackages) {
     report("Вышел из $label на главный экран."); return
    }
    if (changed && observed == previous) {
     report("$label больше не на экране. Принудительно его не останавливал."); return
    }
    previous = if (changed) observed else null
    if (SystemClock.elapsedRealtime() < deadline) main.postDelayed(this, 125)
    else report("Android принял команду выхода, но смену экрана не удалось подтвердить.")
   }
  })
 }
}
