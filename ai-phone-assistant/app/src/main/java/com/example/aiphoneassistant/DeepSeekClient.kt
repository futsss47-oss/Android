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

internal class DialogueRequest(val plannerSession:PlannerSession?=null) {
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
  catalog: VoiceCatalog, cancellation: DialogueRequest? = null, alternatives: List<String> = emptyList(),
  afterSending: () -> Unit = {}): VoicePlan {
  val input=planInput(command,history,catalog,alternatives)
  var payloadStarted=false
  val result=try{request(base,token,input,cancellation,{payloadStarted=true},afterSending)}
   catch(error:Exception){
    // Reconnect only before the request body could be transmitted. No replay of a billed or ambiguous request.
    if(payloadStarted || error !is java.net.ConnectException && error !is java.net.UnknownHostException && error !is java.net.SocketTimeoutException)throw error
    Thread.sleep(400)
    request(base,token,input,cancellation,{payloadStarted=true},afterSending)
   }
  return decodePlan(result,command,catalog)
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
  CommandExpectations.required(command)?.let { input.put("required_plan", it.wire) }
  input.put("plan_diagnostics", true)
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
  var app = if (obj.isNull("app_id")) null else (catalog.apps.getOrNull(obj.getInt("app_id"))
   ?: throw IllegalArgumentException("DeepSeek выбрал приложение, которого нет в списке."))
  val explicitVpn = VpnCommands.parse(command)
  val isVpnAction = action == "vpn_enable" || action == "vpn_disable"
  if (isVpnAction) {
   require(listOf("target", "value", "reply").all { obj.optString(it).isBlank() })
   val modelApp = app?.let { VpnCandidate(it.component.packageName, it.label) }
   // A silently inserted Happ id is not provider authorization. Discard it; the local controller
   // uses observed VPN state / offered choices, never the model's pick.
   val trustedProvider = if (explicitVpn != null && explicitVpn.app == null && modelApp?.packageName in VpnCommands.happPackages) null else modelApp
   if (explicitVpn == null || !VpnCommands.matchesPlan(explicitVpn, action == "vpn_enable", trustedProvider)) {
    val suggestion = explicitVpn?.let { direction ->
     if (direction.enable) "Скажи «Включи VPN»." else "Скажи «Выключи VPN»."
    } ?: "Уточни, включить или выключить VPN."
    return VoicePlan("reply", null, "", "",
     "$suggestion Если важно, назови приложение. Пока ничего не меняю.")
   }
   if (trustedProvider == null) app = null
  } else if (explicitVpn != null) {
   // A model reply is not observed VPN state or authorization to fall back to a switch.
   if (action != "reply" && !obj.optBoolean("vpn_control")) return VoicePlan("vpn_legacy", null, "", "", "")
   return VoicePlan("reply", null, "", "",
    "VPN не переключал. Если команда верна, нажми «Выполнить без ИИ».")
  }
  val trip = TripAppIdentity.explicitPackage(command)
  if (trip != null && action in setOf("open_app", "sequence", "click", "fill"))
   require(app?.component?.packageName == trip) { "DeepSeek выбрал не Trip.com. Ничего не открываю." }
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
  if (app?.component?.packageName in VpnCommands.happPackages && (action == "click" &&
   (VpnCommands.exactLabel(target, true) || VpnCommands.exactLabel(target, false)) ||
   steps.any { it.action == "click" && (VpnCommands.exactLabel(it.target, true) || VpnCommands.exactLabel(it.target, false)) }))
   return VoicePlan("reply", null, "", "", "Для Happ назови направление и VPN: «включи VPN» или «выключи VPN».")
  val required = CommandExpectations.required(command)
  if (required != null && action == "reply") {
   val question = reply.takeIf { it.endsWith("?") &&
    !Regex("""(?:вв[её]л|выполнил|открыл|наш[её]л|нажал|заказал)""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
   val diagnostic = PlanDiagnostics.known(obj.optString("diagnostic"))
   return VoicePlan("reply", null, "", "", "Действий не выполнял. " +
    (question ?: "DeepSeek не вернул исполнимый план. Уточни команду."), diagnostic = diagnostic)
  }
  if (required != null && !required.complete(action, target, value, steps))
   return VoicePlan("reply", null, "", "", "DeepSeek пропустил часть команды. Ничего не открывал и не вводил.",
    diagnostic = "plan_incomplete")
  return VoicePlan(action, app, target, value, reply, steps, diagnostic = PlanDiagnostics.known(obj.optString("diagnostic")))
 }

 private fun request(base: String, token: String, input: JSONObject, cancellation: DialogueRequest?,
  beforePayload:()->Unit={},afterSending: () -> Unit = {}): JSONObject {
  val uri = android.net.Uri.parse(base.trim())
  require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.encodedAuthority?.contains("@") != true && uri.query == null && uri.fragment == null) { "Нужен HTTPS-адрес сервера" }
  require(token.isNotBlank()) { "Введите токен доступа к серверу" }
  val session=cancellation?.plannerSession
  val requestId=session?.let { java.util.UUID.randomUUID().toString() }
  val url = URL(base.trim().trimEnd('/') + "/command")
  val connection = (url.openConnection() as HttpURLConnection).apply {
   requestMethod = "POST"
   connectTimeout = 10000
   readTimeout = 22000
   doOutput = true
   setRequestProperty("Content-Type","application/json; charset=utf-8")
   setRequestProperty("Authorization","Bearer $token")
   instanceFollowRedirects = false
   useCaches = false
   if(requestId!=null){
    setRequestProperty("Cache-Control","no-store")
    setRequestProperty("X-Plan-Request",requestId)
   }
  }
  try {
   cancellation?.attach(connection)
   val payload = input.toString().toByteArray(Charsets.UTF_8)
   connection.connect()
   beforePayload()
   connection.outputStream.use { it.write(payload) }
   afterSending()
   val status = connection.responseCode
   if (status != 200) {
    val code = if (status in setOf(400, 429, 502)) runCatching {
     connection.errorStream?.bufferedReader()?.use { reader ->
      val buffer = CharArray(512)
      val read = reader.read(buffer)
      if (read > 0) JSONObject(String(buffer, 0, read)).optString("code") else ""
     }.orEmpty()
    }.getOrDefault("") else ""
    throw IllegalStateException(when (status) {
    400 -> when (code) {
     "invalid_command" -> "Worker отклонил текст команды: допустимо от 1 до 500 символов (400)."
     "invalid_apps" -> "Worker отклонил список приложений (400)."
     "invalid_history" -> "Worker отклонил историю диалога (400)."
     "invalid_alternatives" -> "Worker отклонил варианты распознавания (400)."
     else -> "Worker отклонил данные команды (400)."
    }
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
   if(session!=null && requestId!=null)check(session.accept(requestId,
    connection.getHeaderField("X-Plan-Request"),connection.getHeaderField("X-Plan-Revision"),
    connection.getHeaderField("X-Plan-Version"))){
    "Ответ устарел или версия планировщика изменилась. Переход отменён."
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
  "озону" to "ru.ozon.app.android", "о зон" to "ru.ozon.app.android",
  "wildberries" to "com.wildberries.ru", "вайлдберриз" to "com.wildberries.ru",
  "вайлдберрис" to "com.wildberries.ru", "вальдберрис" to "com.wildberries.ru",
  "вальдберриз" to "com.wildberries.ru", "вб" to "com.wildberries.ru", "wb" to "com.wildberries.ru"
 )
 fun packageForName(raw: String): String? = aliases[ScreenCommand.key(raw)]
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
  CommandExpectations.shopSearch(command)?.let { return aliases[ScreenCommand.key(it.app)] }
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
 val screenGuard: VoiceScreenGuard? = null, val diagnostic: String? = null
) {
 fun draft(): AiAction = AiAction("telegram_draft", target, value)
}
