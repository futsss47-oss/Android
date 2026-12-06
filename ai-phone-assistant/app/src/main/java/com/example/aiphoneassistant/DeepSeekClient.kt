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
  require(command.length in 1..500) { "Команда должна содержать не больше 500 символов." }
  val apps = JSONArray()
  catalog.apps.forEachIndexed { i, app ->
   apps.put(JSONObject().put("id", i).put("name", app.label.take(72)))
  }
  val context = JSONArray()
  history.takeLast(8).forEach { context.put(JSONObject().put("role", it.role).put("content", it.content.take(500))) }
  val input = JSONObject().put("protocol", 2).put("command", command).put("history", context)
   .put("command_sequences", true).put("taxi_navigation", true).put("apps", apps).put("current", catalog.current ?: JSONObject.NULL)
  if (alternatives.isNotEmpty()) input.put("alternatives", JSONArray(alternatives.take(2).map { it.take(500) }))
  val obj = request(base, token, input, cancellation)
  require(obj.optInt("protocol") == 2) { "Сервер DeepSeek нужно обновить для новых голосовых команд." }
  val action = obj.getString("action")
  require(action in setOf("open_app","click","fill","route","taxi","telegram_draft","reply","back","home","scroll_up","scroll_down","sequence"))
  val app = if (obj.isNull("app_id")) null else (catalog.apps.getOrNull(obj.getInt("app_id"))
   ?: throw IllegalArgumentException("DeepSeek выбрал приложение, которого нет в списке."))
  val words = ScreenCommand.key(command)
  if (action in setOf("open_app","route") && app != null &&
   Regex("""\b(?:яндекс\s+карт[а-я]*|yandex\s+maps)\b""").containsMatchIn(words)) {
   require(app.component.packageName == "ru.yandex.yandexmaps") {
    "Ты назвал Яндекс Карты. Открывать другое приложение вместо них не буду."
   }
  }
  val target = obj.optString("target", "").trim()
  val value = obj.optString("value", "").trim()
  val reply = obj.optString("reply", "").trim()
  require(target.length <= 180 && value.length <= 500 && reply.length <= 500)
  require(action !in setOf("open_app","click","fill","route") || app != null)
  require(action !in setOf("click","fill","telegram_draft") || target.isNotBlank())
  require(action !in setOf("fill","route","telegram_draft") || value.isNotBlank())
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
     "search_2gis" -> index == items.length() - 1 && query.length in 1..180 &&
      app.component.packageName == "ru.dublgis.dgismobile"
     else -> false
    }) { "В цепочке есть неподдерживаемый шаг." }
    VoiceStep(kind, label, query)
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


internal data class VoiceCatalog(val apps: List<PhoneActions.InstalledApp>, val current: Int?)
internal data class VoiceStep(val action: String, val target: String, val value: String)
internal data class VoicePlan(
 val action: String, val app: PhoneActions.InstalledApp?, val target: String,
 val value: String, val reply: String, val steps: List<VoiceStep> = emptyList()
) {
 fun draft(): AiAction = AiAction("telegram_draft", target, value)
}
