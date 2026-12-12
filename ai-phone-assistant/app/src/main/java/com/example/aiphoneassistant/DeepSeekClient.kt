package com.example.aiphoneassistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AiAction(val action: String, val argument: String, val reply: String = "") {
 fun describe(): String = when(action) {
  "open_app" -> "Открыть приложение: $argument"
  "open_maps" -> "Найти на карте: $argument"
  "open_2gis" -> "Найти в 2ГИС: $argument"
  "settings" -> "Открыть настройки: $argument"
  "back" -> "Нажать Назад"
  "home" -> "Перейти на главный экран"
  "scroll_down" -> "Прокрутить вниз"
  "scroll_up" -> "Прокрутить вверх"
  else -> "Неизвестное действие"
 }
}

internal data class DialogueTurn(val role: String, val content: String)

internal class DialogueRequest {
 private var cancelled = false
 private var connection: HttpURLConnection? = null

 @Synchronized fun attach(value: HttpURLConnection) {
  check(!cancelled) { "Запрос отменён" }
  connection = value
 }

 @Synchronized fun detach() { connection = null }

 @Synchronized fun cancel(): HttpURLConnection? {
  cancelled = true
  return connection.also { connection = null }
 }
}

object DeepSeekClient {
 internal fun plan(base: String, token: String, command: String, history: List<DialogueTurn>,
  catalog: VoiceCatalog, cancellation: DialogueRequest? = null, alternatives: List<String> = emptyList()): VoicePlan {
  return decodePlan(request(base, token, planInput(command, history, catalog, alternatives), cancellation), command, catalog)
 }

 internal fun planInput(command: String, history: List<DialogueTurn>, catalog: VoiceCatalog,
  alternatives: List<String> = emptyList()): JSONObject {
  require(command.length in 1..500) { "Команда должна содержать не больше 500 символов." }
  val apps = JSONArray()
  catalog.apps.forEachIndexed { i, app ->
   val name = if (app.component.packageName in VpnCommands.happPackages) "Happ" else app.label.take(72)
   apps.put(JSONObject().put("id", i).put("name", name))
  }
  val context = JSONArray()
  history.takeLast(8).forEach { context.put(JSONObject().put("role", it.role).put("content", it.content.take(500))) }
  val input = JSONObject().put("protocol", 2).put("command", command).put("history", context)
   .put("vpn_control", true).put("draft_sequences", true).put("command_sequences", true).put("taxi_navigation", true)
   .put("screen_read", true).put("apps", apps).put("current", catalog.current ?: JSONObject.NULL)
  if (alternatives.isNotEmpty()) input.put("alternatives", JSONArray(alternatives.take(2).map { it.take(500) }))
  return input
 }

 internal fun decodePlan(obj: JSONObject, command: String, catalog: VoiceCatalog): VoicePlan {
  require(obj.optInt("protocol") == 2) { "Сервер DeepSeek нужно обновить для новых голосовых команд." }
  val action = obj.getString("action")
  if (action == "read_screen") {
   val kind = ScreenReadMode.fromWire(obj.optString("target"))
   require(ScreenReadRequest.allowsRemoteClassification(command) && kind != null &&
    obj.isNull("app_id") && obj.optString("value").isEmpty() && obj.optString("reply").isEmpty() &&
    !obj.has("steps") && !obj.has("argument")) { "Некорректная команда чтения экрана." }
   return VoicePlan(action, null, kind.wire, "", "")
  }
  if (ScreenCommand.isDictationOnly(command) && action !in setOf("reply", "fill", "telegram_draft"))
   return VoicePlan("reply", null, "", "", "В этой команде запрошен ввод текста. Другие действия не выполняю.")
  require(action in setOf("open_app","click","fill","route","taxi","telegram_draft","reply","back","home","scroll_up","scroll_down","sequence","vpn_enable","vpn_disable"))
  val app = if (obj.isNull("app_id")) null else (catalog.apps.getOrNull(obj.getInt("app_id"))
   ?: throw IllegalArgumentException("DeepSeek выбрал приложение, которого нет в списке."))
  val explicitVpn = VpnCommands.parse(command)
  val isVpnAction = action == "vpn_enable" || action == "vpn_disable"
  if (isVpnAction) {
   require(listOf("target", "value", "reply").all { obj.optString(it).isBlank() })
   val modelApp = app?.let { VpnCandidate(it.component.packageName, it.label) }
   if (explicitVpn == null || !VpnCommands.matchesPlan(explicitVpn, action == "vpn_enable", modelApp)) {
    val suggestion = if (action == "vpn_enable") "Включи VPN" else "Выключи VPN"
    return VoicePlan("reply", null, "", "",
     "Похоже, речь про VPN. Скажи «$suggestion» и назови приложение, если нужно. Пока ничего не меняю.")
   }
  } else if (explicitVpn != null) {
   // Older Workers do not know VPN actions. Keep the explicit request, without using a mismatching plan.
   if (!obj.optBoolean("vpn_control")) return VoicePlan("vpn_legacy", null, "", "", "")
   val explanation = obj.optString("reply").trim().take(500)
   return VoicePlan("reply", null, "", "", explanation.ifBlank {
    "DeepSeek не вернул действие VPN. Ничего не переключаю."
   })
  }
  val namedShop = PlannedShopIdentity.explicitPackage(command)
  if (action in setOf("open_app", "sequence", "click", "fill") && namedShop != null) {
   require(app?.component?.packageName == namedShop) {
    "DeepSeek выбрал другое приложение. Ничего не открываю."
   }
  }
  val explicitlyNamed = ScreenCommand.namedMap(command)
  if (action in setOf("open_app", "route", "sequence") && app != null && explicitlyNamed != null) {
   require(app.component.packageName == explicitlyNamed) { "DeepSeek выбрал другое приложение карт." }
  }
  val target = obj.optString("target", "").trim()
  val value = obj.optString("value", "").trim()
  val reply = obj.optString("reply", "").trim()
  require(target.length <= 180 && value.length <= 500 && reply.length <= 500)
  require(action !in setOf("open_app","click","fill","route") || app != null)
  require(action !in setOf("click","fill","telegram_draft") || target.isNotBlank())
  require(action !in setOf("fill","route","telegram_draft") || value.isNotBlank())
  if (action == "fill") require(ScreenCommand.isDraftField(target) && ScreenCommand.sequenceContainsDraft(command, value)) {
   "Не смог подтвердить поле или текст, который нужно ввести. Ничего не ввожу."
  }
  if (action == "click") {
   val namedControl = runCatching { ScreenCommand.parse(command, allowCurrent = true) }.getOrNull()
   if (namedControl?.app == "") {
    val visible = catalog.current?.let(catalog.apps::getOrNull)
    require(visible?.component?.packageName != null && visible.component.packageName == app?.component?.packageName) {
     "Не вижу нужное приложение на экране. Назови его или открой вручную."
    }
   }
  }
  require(action != "reply" || reply.isNotBlank())
  val steps = if (action == "sequence") {
   requireNotNull(app)
   val items = obj.getJSONArray("steps")
   require(items.length() in 2..4)
   List(items.length()) { index ->
    val item = items.getJSONObject(index)
    val kind = item.getString("action")
    val label = item.optString("target").trim()
    val query = item.optString("value").trim()
    require(when (kind) {
     "open_app" -> index == 0
     "click" -> label.length in 1..80 && ScreenCommand.isNavigationLabel(label)
     "fill" -> index == items.length() - 1 && ScreenCommand.isDraftField(label) &&
      query.length in 1..500 && ScreenCommand.sequenceContainsDraft(command, query)
     "search_2gis" -> index == items.length() - 1 && query.length in 1..180 &&
      ScreenCommand.isMapPackage(app.component.packageName)
     else -> false
    }) { "В цепочке есть неподдерживаемый шаг." }
    VoiceStep(if (kind == "search_2gis") "map_search" else kind, label, query)
   }
  } else emptyList()
  return VoicePlan(action, app, target, value, reply, steps)
 }

 private fun request(base: String, token: String, input: JSONObject, cancellation: DialogueRequest?): JSONObject {
  val uri = android.net.Uri.parse(base.trim())
  require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.encodedAuthority?.contains("@") != true && uri.query == null && uri.fragment == null) { "Нужен HTTPS-адрес сервера" }
  require(token.isNotBlank()) { "Введите токен доступа к серверу" }
  val url = URL(base.trim().trimEnd('/') + "/command")
  val connection = (url.openConnection() as HttpURLConnection).apply {
   requestMethod = "POST"
   connectTimeout = 10000
   readTimeout = 22000
   doOutput = true
   setRequestProperty("Content-Type","application/json; charset=utf-8")
   setRequestProperty("Authorization","Bearer $token")
   instanceFollowRedirects = false
  }
  try {
   cancellation?.attach(connection)
   val payload = input.toString().toByteArray(Charsets.UTF_8)
   connection.outputStream.use { it.write(payload) }
   val status = connection.responseCode
   if (status != 200) {
    val code = if (status == 429 || status == 502) runCatching {
     connection.errorStream?.bufferedReader()?.use { reader ->
      val buffer = CharArray(512)
      val read = reader.read(buffer)
      if (read > 0) JSONObject(String(buffer, 0, read)).optString("code") else ""
     }.orEmpty()
    }.getOrDefault("") else ""
    throw IllegalStateException(when (status) {
    401 -> "Worker отклонил токен доступа (401)"
    404 -> "По этому адресу нет маршрута /command (404)"
    429 -> "DeepSeek ограничил частоту запросов. Повтори команду чуть позже (429)."
    502 -> when (code) {
     "upstream_timeout" -> "DeepSeek не ответил вовремя (502)."
     "upstream_transport" -> "Worker не смог связаться с DeepSeek (502)."
     "upstream_auth" -> "DeepSeek отклонил серверный ключ (502)."
     "upstream_balance" -> "DeepSeek сообщил о недостаточном балансе (502)."
     "upstream_http" -> "API DeepSeek временно не обработал запрос (502)."
     else -> "Worker не получил корректный ответ от DeepSeek (502)."
    }
    503 -> "В Worker не настроены секреты (503)"
    else -> "Сервер ответил: $status"
    })
   }
   val response = connection.inputStream.bufferedReader().use { it.readText() }
   return JSONObject(response)
  } finally {
   cancellation?.detach()
   connection.disconnect()
  }
 }
}


/** Verify only an explicitly named shop, not a name being typed inside another app. */
internal object PlannedShopIdentity {
 private val aliases = mapOf(
  "ozon" to "ru.ozon.app.android", "озон" to "ru.ozon.app.android",
  "озоне" to "ru.ozon.app.android", "озона" to "ru.ozon.app.android",
  "wildberries" to "com.wildberries.ru", "вайлдберриз" to "com.wildberries.ru",
  "вайлдберрис" to "com.wildberries.ru", "вальдберрис" to "com.wildberries.ru",
  "вальдберриз" to "com.wildberries.ru", "вб" to "com.wildberries.ru", "wb" to "com.wildberries.ru"
 )
 private val nextAction = Regex(
  """(?:\s*[,;]\s*|\s+(?:и|затем|потом)\s+)(?:(?:и|затем|потом)\s+)?(?:найди|поищи|нажми|введи|выбери|заполни|покажи|перейди|открой)(?=\s|$)""",
  RegexOption.IGNORE_CASE
 )
 private val search = Regex(
  """^(?:(?:дипсик|помощник)[,:]?\s+)?(?:найди|поищи)\s+.+?\s+(?:в|на)\s+(.+)$""", RegexOption.IGNORE_CASE
 )

 fun explicitlyTargets(command: String, packageName: String?): Boolean =
  packageName != null && explicitPackage(command) == packageName

 fun explicitPackage(command: String): String? {
  val namedButtonApp = runCatching { ScreenCommand.parse(command, allowCurrent = true)?.app }.getOrNull()
  val namedLaunch = ScreenCommand.launchTarget(command)?.split(nextAction, limit = 2)?.firstOrNull()
  val namedSearch = search.matchEntire(command.trim().trimEnd('.', '?', '!'))?.groupValues?.getOrNull(1)
  return sequenceOf(namedButtonApp, namedLaunch, namedSearch).filterNotNull()
   .map { ScreenCommand.key(it).removePrefix("приложении ").removePrefix("программе ") }
   .mapNotNull(aliases::get).firstOrNull()
 }
}

internal data class VoiceCatalog(val apps: List<PhoneActions.InstalledApp>, val current: Int?)
internal data class VoiceStep(val action: String, val target: String, val value: String)
internal data class VoicePlan(
 val action: String, val app: PhoneActions.InstalledApp?, val target: String,
 val value: String, val reply: String, val steps: List<VoiceStep> = emptyList(),
 val screenGuard: VoiceScreenGuard? = null
) {
 fun draft(): AiAction = AiAction("telegram_draft", target, value)
}
