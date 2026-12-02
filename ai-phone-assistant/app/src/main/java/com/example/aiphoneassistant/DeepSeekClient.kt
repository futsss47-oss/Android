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

object DeepSeekClient {
 fun parse(base: String, token: String, command: String): AiAction =
  request(base, token, command, null)

 internal fun dialogue(base: String, token: String, command: String, history: List<DialogueTurn>): AiAction =
  request(base, token, command, history)

 private fun request(base: String, token: String, command: String, history: List<DialogueTurn>?): AiAction {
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
   val input = JSONObject().put("command", command)
   if (history != null) {
    val context = JSONArray()
    history.takeLast(8).forEach { context.put(JSONObject().put("role", it.role).put("content", it.content.take(500))) }
    input.put("history", context)
   }
   val payload = input.toString().toByteArray(Charsets.UTF_8)
   connection.outputStream.use { it.write(payload) }
   val status = connection.responseCode
   if (status != 200) throw IllegalStateException(when (status) {
    401 -> "Worker отклонил токен доступа (401)"
    404 -> "По этому адресу нет маршрута /command (404)"
    502 -> "Worker не получил корректный ответ от DeepSeek (502)"
    503 -> "В Worker не настроены секреты (503)"
    else -> "Сервер ответил: $status"
   })
   val response = connection.inputStream.bufferedReader().use { it.readText() }
   val obj = JSONObject(response)
   val action = obj.getString("action")
   val arg = obj.optString("argument", "")
   require(action in setOf("open_app","open_maps","open_2gis","settings","back","home","scroll_down","scroll_up","unknown","reply","telegram_draft")) { "Недопустимое действие" }
   require(arg.length <= 180) { "Слишком длинный аргумент" }

   if (action == "settings") require(arg in setOf("general","bluetooth","wifi"))
   val reply = obj.optString("reply", "")
   require(reply.length <= 500) { "Слишком длинный ответ" }
   if (action == "telegram_draft") require(arg.isNotBlank() && reply.isNotBlank()) { "Нет получателя или текста сообщения" }
   return AiAction(action, arg, reply)
  } finally { connection.disconnect() }
 }
}
