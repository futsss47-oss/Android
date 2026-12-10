package com.example.aiphoneassistant

import android.content.ComponentName
import org.json.JSONObject

fun main() {
 val happ = PhoneActions.InstalledApp("Happ", ComponentName("su.happ.proxyutility", "Main"))
 val hub = PhoneActions.InstalledApp("Gaming Hub", ComponentName("com.samsung.android.game.gamehome", "Main"))
 val ozon = PhoneActions.InstalledApp("Ozon", ComponentName("ru.ozon.app.android", "Main"))
 val catalog = VoiceCatalog(listOf(happ, hub, ozon), null)
 fun parse(response: String, command: String = "выключи ви пен через хаб") =
  DeepSeekClient.decodePlan(JSONObject(response), command, catalog)
 val off = """{"protocol":2,"vpn_control":true,"action":"vpn_disable","app_id":0}"""
 check(parse(off).app == happ)
 check(parse(off).action == "vpn_disable")
 check(parse(off.replace("vpn_disable", "vpn_enable")).action == "reply")
 check(parse(off.replace("app_id\":0", "app_id\":1")).action == "reply")
 check(parse(off, "не выключай VPN через Happ").action == "reply")
 check(parse(off, "как выключить VPN через Happ").action == "reply")
 check(parse("""{"protocol":2,"action":"reply","reply":"Не понял, что отключить"}""").action == "vpn_legacy")
 check(parse("""{"protocol":2,"vpn_control":true,"action":"reply","reply":"Уточни"}""").action == "reply")
 val chain = """{"protocol":2,"action":"sequence","app_id":2,"steps":[{"action":"open_app"},
  {"action":"click","target":"Поиск"},{"action":"fill","target":"Поиск","value":"пылесос"}]}"""
 val cmd = "Открой Ozon, нажми Поиск и введи пылесос"
 check(parse(chain, cmd).steps.map { it.action } == listOf("open_app", "click", "fill"))
 check(runCatching { parse(chain, "Открой Ozon") }.isFailure)
 check(runCatching { parse(chain.replace("Поиск","Пароль"), cmd) }.isFailure)
 check(runCatching { parse(chain.replace("пылесос","телефон"), cmd) }.isFailure)
 println("12 Android plan checks: VPN transcript, target, direction, legacy and draft chain")
}
