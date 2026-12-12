package com.example.aiphoneassistant

import android.content.ComponentName
import org.json.JSONObject

fun main() {
 fun app(name: String, pkg: String) = PhoneActions.InstalledApp(name, ComponentName(pkg, "Main"))
 val ozon = app("Ozon", "ru.ozon.app.android")
 val wb = app("Wildberries", "com.wildberries.ru")
 val trip = app("Trip.com", "ctrip.english")
 val vpn = app("Happ", HappAppIdentity.HAPP_PLAY)
 val catalog = VoiceCatalog(listOf(ozon, wb, trip, vpn), null)
 fun decode(json: String, text: String) = DeepSeekClient.decodePlan(JSONObject(json), text, catalog)
 val simpleOzon = """{"protocol":2,"action":"open_app","app_id":0}"""
 val sentence = "Открой Озон, нажми поиск и введи белый моющий пылесос до двадцати тысяч"
 check(decode(simpleOzon, sentence).diagnostic == "plan_incomplete")
 val full = """{"protocol":2,"action":"sequence","app_id":0,"steps":[{"action":"open_app"},
 {"action":"click","target":"Поиск"},{"action":"fill","target":"Поиск","value":"белый моющий пылесос до двадцати тысяч"}]}"""
 val final = decode(full, sentence)
 check(final.steps.size == 3 && final.steps.last().value == "белый моющий пылесос до двадцати тысяч")
 check(PlanDiagnostics.describe(final).contains("3. ввести"))
 check(decode(full.replace(" до двадцати тысяч",""), sentence).diagnostic == "plan_incomplete")
 check(decode(simpleOzon, "Открой Озон").action == "open_app")
 check(decode(simpleOzon, "Открой Озон нажми поиск введи чай").diagnostic == "plan_incomplete")
 check(decode(simpleOzon, "Открой Озон и введи чай").diagnostic == "plan_incomplete")
 check(decode("""{"protocol":2,"action":"reply","reply":"Уже всё ввёл"}""", sentence).reply.startsWith("Действий не выполнял"))
 check(TripAppIdentity.destination("Найди в приложении Trip.com отель") == null)
 check(TripAppIdentity.destination("Найди в Trip.com отель") == null)
 check(TripAppIdentity.cityAnswer("в Казани") == "казани")
 check(TripAppIdentity.cityAnswer("открой отель") == null)
 for (text in listOf("Найди чай на Озоне","Найди на Ozon чай", "Найди в приложении Озон чай",
  "Открой Озон и найди чай")) {
  check(PlannedShopIdentity.explicitPackage(text) == ozon.component.packageName) { text }
  check(CommandExpectations.required(text)?.draft == "чай")
  check(decode(simpleOzon, text).diagnostic == "plan_incomplete")
  check(decode(full.replace("белый моющий пылесос до двадцати тысяч", "чай"), text).action == "sequence")
 }
 check(PlannedShopIdentity.explicitPackage("Найди на Вайлдберриз чай") == wb.component.packageName)
 check(CommandExpectations.required("Введи в заметку «найди чай на Озоне»") == null)
 check(decode(simpleOzon, "Введи в заметку «найди чай на Озоне»").action == "reply")
 check(CommandExpectations.required("Не открывай Озон и найди чай") == null)
 check(TripAppIdentity.explicitPackage("Найди отель на Трип.ком") == trip.component.packageName)
 check(TripAppIdentity.explicitPackage("Найди на Trip.com гостиницу в Москве") == trip.component.packageName)
 check(TripAppIdentity.destination("Найди отель на Трип.ком") == null)
 check(TripAppIdentity.destination("Найди отель в Казани на Trip.com") == "казани")
 check(TripAppIdentity.explicitPackage("Введи в заметку: найди отель на Trip.com") == null)
 check(TripAppIdentity.explicitPackage("Забронируй отель на Trip.com") == null)
 check(runCatching { decode(simpleOzon, "Найди отель на Трип.ком") }.isFailure)
 val disconnect = """{"protocol":2,"vpn_control":true,"action":"vpn_disable","app_id":3}"""
 check(decode(disconnect, "Выключи VPN").let { it.action == "vpn_disable" && it.app == null })
 check(decode(disconnect, "Выключи VPN через Happ").app == vpn)
 for (capability in listOf("", "\"vpn_control\":true,")) {
  val badReply = """{"protocol":2,${capability}"action":"reply","reply":"Уже выключил VPN"}"""
  for (request in listOf("Выключи VPN", "Выключи VPN через Happ")) {
   val refusal = decode(badReply, request)
   check(refusal.action == "reply" && refusal.app == null && refusal.steps.isEmpty() &&
    refusal.reply.contains("VPN не переключал") && !refusal.reply.contains("Уже выключил"))
  }
 }

 check(decode(disconnect, "Не выключай VPN").action == "reply")
 check(decode("""{"protocol":2,"action":"click","app_id":3,"target":"Отключить VPN"}""",
  "Нажми «Отключить VPN» в Happ").action == "reply")
 check(decode(full.replace(""" "target":"Поиск","value" """.trim(), """ "target":"Комментарий","value" """.trim()), sentence).let {
  it.diagnostic == "plan_incomplete" && it.app == null && it.steps.isEmpty()
 })
 check(decode(full.replace(""" "target":"Поиск","value" """.trim(), """ "target":"Поиск на Озоне","value" """.trim()), sentence).action == "sequence")

 val wrongDirection = decode(disconnect.replace("vpn_disable", "vpn_enable"), "Выключи VPN")
 check(wrongDirection.action == "reply" && wrongDirection.reply.contains("Выключи VPN") && !wrongDirection.reply.contains("Включи VPN"))
 check(!PlanDiagnostics.failure(IllegalArgumentException("Invalid header Bearer sentinel-secret")).contains("sentinel-secret"))
 check(DeepSeekClient.planInput(sentence, emptyList(), catalog).getString("required_plan") == "search_or_fill")
 check(DeepSeekClient.planInput(sentence, emptyList(), catalog).getString("command") == sentence)
 check(LocalScreenState.navigationKey(ozon.component.packageName, "Искать на Ozon") == "поиск")
 check(LocalScreenState.navigationKey("org.unknown", "Искать на Ozon") != "поиск")
 val window = VoiceScreenWindow("test.a", 1)
 val offer = VpnChoiceOffer(true, listOf(VpnCandidate(HappAppIdentity.HAPP_PLAY, "Happ")), VoiceTurnScope(window, 1000))
 check(offer.resolve("выключи Happ", 100) == null)
 check(offer.copy(enable = false).resolve("включи Happ", 100) == null)
 check(offer.resolve("включи Happ", 100)?.enable == true)
 check(PlanDiagnostics.known("arbitrary server data") == null)
 println("0.9.17 planner: complete Russian text, missing-step refusal, both shop positions, official Trip and VPN direction passed")
}
