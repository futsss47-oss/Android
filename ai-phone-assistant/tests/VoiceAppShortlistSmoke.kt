package com.example.aiphoneassistant

import android.content.ComponentName
import org.json.JSONObject

fun main() {
 fun app(id: String, label: String) = PhoneActions.InstalledApp(label, ComponentName(id, "Main"))
 val fillers = (1..240).map { app("dev.fixture.filler$it", "A Fixture $it") }
 val ozon = app("ru.ozon.app.android", "Ozon")
 val wb = app("com.wildberries.ru", "Wildberries")
 val current = fillers.first()
 val full = fillers + listOf(ozon, wb)
 val command = "Открой звон"
 val alternative = "Открой Озон"
 val heard = listOf(
  VoiceAppShortlist.Utterance(command, setOf("звон")),
  VoiceAppShortlist.Utterance(alternative, setOf("Озон"))
 )
 val baseline = VoiceCatalog(full.take(200), 0)
 val shortlist = VoiceAppShortlist.create(full, current.component.packageName, heard, emptyMap())
 fun labels(catalog: VoiceCatalog) = DeepSeekClient.planInput(command, emptyList(), catalog, listOf(alternative)).getJSONArray("apps")
 val baseLabels = labels(baseline)
 check((0 until baseLabels.length()).none { baseLabels.getJSONObject(it).getString("name") == "Ozon" })
 val payload = labels(shortlist)
 check(payload.length() == 2 && shortlist.current == 0)
 check(payload.getJSONObject(1).getString("name") == "Ozon")
 check(payload.getJSONObject(1).getInt("id") == 1)
 check(!payload.toString().contains(ozon.component.packageName) && !payload.toString().contains("Fixture 240"))
 val proposed = JSONObject("""{"protocol":2,"action":"open_app","app_id":1}""")
 check(DeepSeekClient.decodePlan(proposed, command, shortlist).app == ozon)
 check(DeepSeekClient.decodePlan(proposed, command, baseline).app != ozon)
 val later = full.filter { it != ozon }
 val recomputed = VoiceAppShortlist.create(later, current.component.packageName, heard, emptyMap())
 check(recomputed.apps == listOf(current))
 check(DeepSeekClient.decodePlan(proposed, command, shortlist).app == ozon) // immutable request IDs
 val many = (1..80).map { app("dev.fixture.copy$it", "Mega") }
 check(VoiceAppShortlist.create(many, null, listOf(VoiceAppShortlist.Utterance("Открой Mega")), emptyMap()).apps.size == VoiceAppShortlist.LIMIT)
 check(VoiceAppShortlist.create(full, null, listOf(VoiceAppShortlist.Utterance("Сколько времени")), emptyMap()).apps.isEmpty())
 val packages = setOf(HappAppIdentity.HAPP_PLAY, HappAppIdentity.GAMING_HUB)
 check(HappAppIdentity.conflictingAlternatives(listOf("Хапп", "Gaming Hub"), packages))
 check(HappAppIdentity.conflictingAlternatives(listOf("Gaming Hub", "Хапп"), packages))
 check(!HappAppIdentity.conflictingAlternatives(listOf("Хапп", "Хаб"), packages))
 check(!HappAppIdentity.conflictingAlternatives(listOf("Хапп", "Gaming Hub"), setOf(HappAppIdentity.HAPP_PLAY)))
 val taxi = app("ru.yandex.taxi", "Яндекс Go")
 val maps = app("ru.yandex.yandexmaps", "Яндекс Карты")
 val providers = VoiceAppShortlist.create(full + taxi + maps, current.component.packageName, listOf(
  VoiceAppShortlist.Utterance("вызови такси")), mapOf(taxi.component.packageName to 100, maps.component.packageName to 36))
 check(providers.apps == listOf(current, taxi, maps))
 check(VoiceAppShortlist.create(full, current.component.packageName,
  listOf(VoiceAppShortlist.Utterance("нажми поиск")), emptyMap()).apps == listOf(current))
 val literal = "Введи в заметку Wildberries"
 check(ScreenCommand.isDictationOnly(literal))
 check(DeepSeekClient.decodePlan(proposed, literal, shortlist).action == "reply")
 check(DeepSeekClient.decodePlan(JSONObject("""{"protocol":2,"action":"taxi"}"""), literal, shortlist).action == "reply")
 check(!ScreenCommand.isDictationOnly("Открой Wildberries и введи чай"))
 println("Voice shortlist: legacy 200 omits app 241, corrected JSON includes only foreground+Ozon and stable IDs; cap/no-match/Happ conflict verified")
}
