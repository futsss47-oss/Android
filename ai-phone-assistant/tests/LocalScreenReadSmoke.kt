package com.example.aiphoneassistant

import android.graphics.Rect
import org.json.JSONObject

fun main() {
 val content = listOf("Что ты видишь на экране?", "Прочитай, что написано", "Что написано сейчас на экране?")
 content.forEach { check(ScreenReadRequest.classifyFallback(it) == ScreenReadMode.CONTENT) { it } }
 listOf("Какие кнопки ты видишь?", "Назови доступные кнопки на экране").forEach {
  check(ScreenReadRequest.classifyFallback(it) == ScreenReadMode.CONTROLS) { it }
 }
 check(ScreenReadRequest.classifyFallback("Где тут поиск?") == ScreenReadMode.SEARCH)
 listOf("Введи текст какие кнопки ты видишь", "Напиши «прочитай экран»", "Нажми поиск и прочитай экран",
  "Какие кнопки на экране и нажми оплатить").forEach { check(ScreenReadRequest.classifyFallback(it) == null) { it } }
 check(ScreenReadRequest.screenOrdinal("Дипсик, нажми вторую кнопку") == 1)
 check(!ScreenReadRequest.isExplicitOrdinalClick("Нажми первый вариант"))
 check(ScreenReadRequest.isExplicitOrdinalClick("Нажми вторую"))
 check(ScreenReadRequest.screenOrdinal("нажми кнопку номер два") == 1)
 check(ScreenReadRequest.screenOrdinal("нажми четвёртую") == 3)
 check(ScreenReadRequest.screenOrdinal("нажми пятую") == 4)
 check(ScreenReadRequest.screenOrdinal("номер шесть") == 5)
 check(ScreenReadRequest.isExplicitOrdinalClick("нажми седьмую"))
 check(ScreenReadRequest.allowsRemoteClassification("Подскажи, какие кнопки здесь доступны?"))
 check(ScreenReadRequest.classifyFallback("Подскажи, какие кнопки здесь доступны?") == null)
 check(ScreenReadRequest.restrictMode("Подскажи, какие кнопки здесь доступны?", ScreenReadMode.CONTENT, null) == ScreenReadMode.CONTROLS)
 check(ScreenReadRequest.restrictMode("Где тут поиск?", ScreenReadMode.CONTENT, ScreenReadMode.SEARCH) == ScreenReadMode.SEARCH)
 check(!ScreenReadRequest.allowsRemoteClassification("Не читай экран"))
 listOf("Можешь не читать экран?", "Можешь открыть поиск?", "Найди на Ozon экран для телефона",
  "Найди на Wildberries кнопки для рубашки", "Покажи экран для телефона на Ozon").forEach {
  check(!ScreenReadRequest.allowsRemoteClassification(it)) { it }
 }
 check(ScreenReadRequest.allowsRemoteClassification("Найди лупу на экране"))
 val catalog = VoiceCatalog(emptyList(), null)
 val question = "Какие кнопки ты видишь?"
 val plan = DeepSeekClient.decodePlan(JSONObject("""{"protocol":2,"action":"read_screen","app_id":null,"target":"controls","value":"","reply":""}"""),
  question, catalog)
 check(plan.action == "read_screen" && plan.target == "controls" && plan.app == null)
 listOf(
  """{"protocol":2,"action":"read_screen","target":"click"}""",
  """{"protocol":2,"action":"read_screen","target":"controls","value":"3"}""",
  """{"protocol":2,"action":"read_screen","target":"controls","steps":[]}""",
  """{"protocol":2,"action":"read_screen","target":"controls","app_id":0}"""
 ).forEach { check(runCatching { DeepSeekClient.decodePlan(JSONObject(it), question, catalog) }.isFailure) }
 check(runCatching { DeepSeekClient.decodePlan(JSONObject("""{"protocol":2,"action":"read_screen","target":"controls"}"""),
  "Введи текст какие кнопки ты видишь", catalog) }.isFailure)
 val shop = PhoneActions.InstalledApp("Ozon", android.content.ComponentName("ru.ozon.app.android", "Main"))
 val store = VoiceCatalog(listOf(shop), null)
 val product = DeepSeekClient.decodePlan(JSONObject("""{"protocol":2,"action":"sequence","app_id":0,"steps":[
  {"action":"open_app"},{"action":"click","target":"Поиск"},{"action":"fill","target":"Поиск","value":"экран для телефона"}]}"""),
  "Найди на Ozon экран для телефона", store)
 check(product.action == "sequence")
 val json = DeepSeekClient.planInput(question, emptyList(), catalog)
 check(json.getBoolean("screen_read") && json.getJSONArray("history").length() == 0 && json.getJSONArray("apps").length() == 0)

 val window = VoiceScreenWindow("dev.fixture", 4)
 val stamp = LocalScreenStamp(window, 1L, 1L)
 val rect = Rect(0, 0, 500, 800)
 val old = LocalNodeId(4, 740, null, "old", "EditText")
 val appearing = old.copy(source = 741, viewId = "new")
 val a = LocalEditable(old, listOf("поиск"), rect, true, true)
 val b = LocalEditable(appearing, listOf("поиск"), rect, true, true)
 val screen = LocalScreenTree(stamp, rect, "base", emptyList(), emptyList(), emptyList(), listOf(a), false, false, false)
 val gate = SearchTransition(screen, setOf(old))
 check(gate.select(screen, "поиск") == null)
 check(gate.select(screen.copy(edits = listOf(b)), "поиск") == b)
 check(gate.select(screen.copy(edits = listOf(a, b)), "поиск") == null)
 check(gate.select(screen.copy(edits = listOf(b), adOrModal = true), "поиск") == null)
 check(gate.select(screen.copy(edits = listOf(b), privateText = true), "поиск") == null)
 check(gate.select(screen.copy(edits = listOf(b), stamp = stamp.copy(appRevision = 3)), "поиск") == null)
 check(gate.select(screen.copy(edits = listOf(b.copy(enabled = false))), "поиск") == null)
 check(gate.select(screen.copy(edits = listOf(b.copy(focused = false))), "поиск") == null)
 check(!LocalScreenState.sameActionable(screen, screen.copy(fingerprint = "reordered")))
 check(!LocalScreenState.sameActionable(screen, screen.copy(stamp = stamp.copy(screenRevision = 2))))
 check(!LocalScreenState.sameActionable(screen, screen.copy(actionSensitive = true)))
 println("0.9.16: read intent/contract/privacy, stale or risky button offers, exact new search field vs old, overlay, and app round trip verified")
}
