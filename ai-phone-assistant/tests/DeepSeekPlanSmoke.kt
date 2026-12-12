package com.example.aiphoneassistant

import android.content.ComponentName
import org.json.JSONObject

fun main() {
 val happ = PhoneActions.InstalledApp("Happ", ComponentName("su.happ.proxyutility", "Main"))
 val hub = PhoneActions.InstalledApp("Gaming Hub", ComponentName("com.samsung.android.game.gamehome", "Main"))
 val ozon = PhoneActions.InstalledApp("Ozon", ComponentName("ru.ozon.app.android", "Main"))
 val wb = PhoneActions.InstalledApp("Wildberries", ComponentName("com.wildberries.ru", "Main"))
 val catalog = VoiceCatalog(listOf(happ, hub, ozon, wb), null)
 fun parse(response: String, command: String = "выключи ви пен через хаб") =
  DeepSeekClient.decodePlan(JSONObject(response), command, catalog)
 val off = """{"protocol":2,"vpn_control":true,"action":"vpn_disable","app_id":0}"""
 check(parse(off).app == happ)
 check(parse(off).action == "vpn_disable")
 check(parse(off.replace("vpn_disable", "vpn_enable")).action == "reply")
 check(parse(off.replace("app_id\":0", "app_id\":1")).action == "reply")
 check(parse(off, "не выключай VPN через Happ").action == "reply")
 check(parse(off, "как выключить VPN через Happ").action == "reply")
 check(parse("""{"protocol":2,"action":"reply","reply":"Не понял, что отключить"}""").action == "reply")
 check(parse("""{"protocol":2,"vpn_control":true,"action":"reply","reply":"Уточни"}""").action == "reply")
 val chain = """{"protocol":2,"action":"sequence","app_id":2,"steps":[{"action":"open_app"},
  {"action":"click","target":"Поиск"},{"action":"fill","target":"Поиск","value":"пылесос"}]}"""
 val cmd = "Открой Ozon, нажми Поиск и введи пылесос"
 check(parse(chain, cmd).steps.map { it.action } == listOf("open_app", "click", "fill"))
 check(runCatching { parse(chain, "Открой Ozon") }.isFailure)
 check(runCatching { parse(chain.replace("Поиск","Пароль"), cmd) }.isFailure)
 check(runCatching { parse(chain.replace("пылесос","телефон"), cmd) }.isFailure)
 fun open(id: Int) = """{"protocol":2,"action":"open_app","app_id":$id}"""
 fun fill(value: String, target: String = "Поиск") =
  """{"protocol":2,"action":"fill","app_id":2,"target":"$target","value":"$value"}"""
 val click = """{"protocol":2,"action":"click","app_id":2,"target":"Поиск"}"""
 check(parse(open(2), "Открой Озон").app == ozon)
 check(runCatching { parse(open(3), "Открой Озон") }.isFailure)
 check(parse(open(3), "Открой Вальдберрис").app == wb)
 check(runCatching { parse(chain, "Открой Вайлдберриз, нажми Поиск и введи пылесос") }.isFailure)
 check(runCatching { parse(open(2), "Найди чай на Wildberries") }.isFailure)
 check(PlannedShopIdentity.explicitPackage("В Календаре нажми События") == null)
 check(PlannedShopIdentity.explicitPackage("Введи в заметку Озон") == null)
 check(PlannedShopIdentity.explicitPackage("Открой звон") == null)
 check(parse(fill("пылесос"), "Набери пылесос в поле Поиск").value == "пылесос")
 check(runCatching { parse(fill("телефон"), "Набери пылесос в поле Поиск") }.isFailure)
 check(runCatching { parse(fill("пылесос", "Пароль"), "Набери пылесос в поле Пароль") }.isFailure)
 check(runCatching { parse(click, "Нажми Поиск") }.isFailure)
 check(DeepSeekClient.decodePlan(JSONObject(click), "Нажми Поиск", catalog.copy(current = 2)).app == ozon)
 check(runCatching { DeepSeekClient.decodePlan(JSONObject(click), "Нажми Поиск", catalog.copy(current = 3)) }.isFailure)
 check(parse(click, "Нажми Поиск в Озоне").app == ozon)
 val shopSearch = "Найди чай на Wildberries"
 val draftOnly = "Введи в заметку Wildberries"
 check(PlannedShopIdentity.explicitlyTargets(shopSearch, wb.component.packageName))
 check(!PlannedShopIdentity.explicitlyTargets(shopSearch, ozon.component.packageName))
 check(!PlannedShopIdentity.explicitlyTargets(draftOnly, wb.component.packageName))
 check(parse("""{"protocol":2,"action":"click","app_id":3,"target":"Поиск"}""", shopSearch).diagnostic == "plan_incomplete")
 val completeShop = """{"protocol":2,"action":"sequence","app_id":3,"steps":[{"action":"open_app"},
  {"action":"click","target":"Поиск"},{"action":"fill","target":"Поиск","value":"чай"}]}"""
 check(parse(completeShop, shopSearch).app == wb)
 println("32 Android plan checks: VPN, drafts, named-shop identity, dictated value and foreground")
}
