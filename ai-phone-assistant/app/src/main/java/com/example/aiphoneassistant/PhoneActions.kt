package com.example.aiphoneassistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import java.util.Locale

class PhoneActions(private val context: Context) {
 private val packageManager get() = context.packageManager
 private fun startActivity(intent: Intent) {
  if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  context.startActivity(intent)
 }
 fun openNamedTarget(raw: String): Boolean {
  val click = Regex("""^(?:в приложении|открой(?: приложение)?)\s+(.+?)\s*,?\s+(?:и\s+)?нажми\s+(?:на\s+)?(?:кнопку\s+)?(.+)$""", RegexOption.IGNORE_CASE).matchEntire(raw.trim())
  if (click != null) {
   val name = click.groupValues[1].trim().trimEnd(',')
   val label = click.groupValues[2].trim().trimEnd('.', '!', '?').trim('«', '»', '"')
   val app = appMatches(name).singleOrNull()?.component
    ?: throw IllegalArgumentException("Укажите однозначное название установленного приложения")
   val service = requireService(PhoneAccessibilityService.instance)
   startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(app.packageName, app.className))
   service.clickAfterLaunch(app.packageName, label)
   return true
  }
  val match = Regex("""^(?:открой|открыть|запусти)\s+(?:(приложение|сайт)\s+)?(.+)$""", RegexOption.IGNORE_CASE).matchEntire(raw.trim()) ?: return false
  val name = match.groupValues[2].trim().trimEnd('.', '!', '?').lowercase(Locale.ROOT)
  if (match.groupValues[1].lowercase(Locale.ROOT) == "сайт") {
   val domain = when (name.replace(" ", "")) {
    "чатгпт", "чатджипити", "chatgpt" -> "chatgpt.com"
    else -> name
   }
   if (!android.util.Patterns.DOMAIN_NAME.matcher(domain).matches()) throw IllegalArgumentException("Назовите домен сайта")
   openUrl("https://" + domain)
   return true
  }
  return openApp(name)
 }

 private val memory = AssistantMemory(context)

 internal data class InstalledApp(val label: String, val component: ComponentName)

 private val commonNames = mapOf(
  "телега" to "org.telegram.messenger", "телегу" to "org.telegram.messenger",
  "телеграм" to "org.telegram.messenger", "telegram" to "org.telegram.messenger",
  "ютуб" to "com.google.android.youtube", "youtube" to "com.google.android.youtube",
  "2 гис" to "ru.dublgis.dgismobile", "2гис" to "ru.dublgis.dgismobile",
  "2gis" to "ru.dublgis.dgismobile", "яндекс такси" to "ru.yandex.taxi"
 )

 internal fun installedApps(): List<InstalledApp> {
  val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
  return packageManager.queryIntentActivities(launcher, 0).map {
   InstalledApp(it.loadLabel(packageManager).toString().trim(),
    ComponentName(it.activityInfo.packageName, it.activityInfo.name))
  }.distinctBy { it.component }.sortedBy { it.label.lowercase(Locale.ROOT) }
 }

 internal fun appLabel(component: String): String =
  installedApps().firstOrNull { it.component.flattenToString() == component }?.label ?: component.substringBefore('/')

 internal fun launchApp(app: InstalledApp) {
  startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component))
 }

 internal fun appMatches(name: String): List<InstalledApp> {
  val apps = installedApps()
  val key = spokenKey(name)
  if (key.isEmpty()) return emptyList()
  val remembered = memory.get(MemoryKind.APPS, key)
  if (remembered != null) {
   val matches = apps.filter { it.component.flattenToString() == remembered }
   if (matches.isNotEmpty()) return matches
  }
  val exact = apps.filter {
   spokenKey(it.label) == key || it.component.packageName.equals(name.trim(), true)
  }
  if (exact.isNotEmpty()) return exact
  val common = commonNames[key]
  val matches = apps.filter { it.component.packageName == common }
  if (matches.isNotEmpty()) return matches
  return apps.filter { " ${spokenKey(it.label)} ".contains(" $key ") }
 }

 internal fun openApp(name: String): Boolean {
  val matches = appMatches(name)
  if (matches.size > 1) {
   val activity = context as? android.app.Activity
    ?: throw IllegalArgumentException("Для выбора приложения откройте помощник")
   android.app.AlertDialog.Builder(activity).setTitle("Какое приложение открыть?")
    .setItems(matches.map { "${it.label} · ${it.component.packageName}" }.toTypedArray()) { _, index ->
     val selected = matches[index]
     android.app.AlertDialog.Builder(activity).setTitle("Запомнить «$name»?")
      .setPositiveButton("Запомнить и открыть") { _, _ ->
       memory.save(MemoryKind.APPS, name, selected.component.flattenToString())
       launchApp(selected)
      }.setNegativeButton("Только открыть") { _, _ -> launchApp(selected) }.show()
    }.show()
   return true
  }
  val app = matches.singleOrNull() ?: return false
  launchApp(app)
  return true
 }

 internal fun openTelegramDraft(username: String, message: String) {
  require(Regex("^[A-Za-z0-9_]{5,32}$").matches(username)) { "Укажите @username в разделе «Память»" }
  val uri = Uri.Builder().scheme("tg").authority("resolve")
   .appendQueryParameter("domain", username).appendQueryParameter("text", message).build()
  startActivity(Intent(Intent.ACTION_VIEW, uri))
 }

 fun execute(raw: String) {
  val s = raw.trim().lowercase(Locale.ROOT)
  val service = PhoneAccessibilityService.instance
  when {
   s.startsWith("2гис") || s.startsWith("2gis") ->
    openUrl("https://2gis.ru/ufa/search/" + Uri.encode(raw.substringAfter(' ', "Вологодская улица, 11, Уфа")))
   s.startsWith("карты") || s.startsWith("maps") ->
    openUrl("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(raw.substringAfter(' ', "Москва")))
   s.contains("bluetooth") || s.contains("блютуз") -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
   s.contains("wifi") || s.contains("wi-fi") || s.contains("вайфай") -> startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
   s.contains("настройки") -> startActivity(Intent(Settings.ACTION_SETTINGS))
   s == "назад" || s == "вернись назад" -> requireService(service).goBack()
   s == "домой" || s == "на главный экран" -> requireService(service).goHome()
   s == "прокрути вниз" || s == "листай вниз" -> requireService(service).scroll(true)
   s == "прокрути вверх" || s == "листай вверх" -> requireService(service).scroll(false)
   s.startsWith("открыть ") -> {
    require(openApp(raw.trim().substringAfter(' '))) { "Приложение не найдено" }
   }
   else -> throw IllegalArgumentException("Неизвестная команда")
  }
 }
 fun executeAi(proposal: AiAction) {
  when (proposal.action) {
   "open_app" -> require(openApp(proposal.argument)) { "Приложение «${proposal.argument}» не найдено" }
   "open_maps" -> openUrl("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(memory.get(MemoryKind.PLACES, proposal.argument) ?: proposal.argument))
   "open_2gis" -> openUrl("https://2gis.ru/ufa/search/" + Uri.encode(memory.get(MemoryKind.PLACES, proposal.argument) ?: proposal.argument))
   "settings" -> when (proposal.argument) {
    "bluetooth" -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    "wifi" -> startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
    "general" -> startActivity(Intent(Settings.ACTION_SETTINGS))
    else -> throw IllegalArgumentException("Недопустимые настройки")
   }
   "back" -> requireService(PhoneAccessibilityService.instance).goBack()
   "home" -> requireService(PhoneAccessibilityService.instance).goHome()
   "scroll_down" -> requireService(PhoneAccessibilityService.instance).scroll(true)
   "scroll_up" -> requireService(PhoneAccessibilityService.instance).scroll(false)
   else -> throw IllegalArgumentException("Неизвестное действие")
  }
 }
 private fun requireService(service: PhoneAccessibilityService?): PhoneAccessibilityService =
  service ?: throw IllegalStateException("Сначала включите AI Phone Assistant в настройках специальных возможностей")
 private fun openUrl(url: String) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}
