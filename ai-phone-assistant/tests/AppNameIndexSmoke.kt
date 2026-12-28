package com.example.aiphoneassistant

fun main() {
 fun entry(label: String, app: String = label, pkg: String = "dev.catalog." + label.hashCode()) =
  AppNameIndex.Entry(pkg, label, app, pkg)
 val many = (1..600).map { entry("Лаборатория $it", pkg = "test.unit$it") }
 val seed = System.nanoTime().toString().takeLast(6)
 val added = entry("VectorNote $seed", "Моя мастерская $seed", "dev.river.quartz$seed")
 val old = AppNameIndex(many)
 check(old.exact(added.title).isEmpty())
 val fresh = AppNameIndex(many + added)
 check(fresh.exact(added.title.lowercase()) == listOf(added.pkg))
 check(fresh.exact(added.application.uppercase()) == listOf(added.pkg))
 check(fresh.exact(added.pkg) == listOf(added.pkg))
 check(fresh.suggestions(listOf("Вектор нот $seed")).firstOrNull() == added.pkg)
 check(fresh.suggestions(listOf("quartz$seed")).firstOrNull() == added.pkg)
 check(fresh.exact("Лаборатория 600") == listOf("test.unit600"))
 val index = AppNameIndex(listOf(
  entry("Маяк", pkg="test.one"), entry("Маяк", pkg="test.two"),
  entry("Tempo Lab",pkg="test.tempo"), entry("Радио Север",pkg="test.radio"),
  entry("DeltaScan",pkg="test.delta"), entry("North Map",pkg="test.map"),
  entry("Air Pocket",pkg="test.air"), entry("Ёжик",pkg="test.hedgehog")))
 check(index.exact("маяк").toSet() == setOf("test.one","test.two"))
 check(index.exact("Ежик") == listOf("test.hedgehog"))
 check(index.exact("темпо лаб").isEmpty())
 check(index.suggestions(listOf("темпо лаб")).firstOrNull() == "test.tempo")
 check(index.suggestions(listOf("темпо лап")).firstOrNull() == "test.tempo")
 check(index.suggestions(listOf("делта скан")).firstOrNull() == "test.delta")
 check(index.suggestions(listOf("радио севре")).firstOrNull() == "test.radio")
 check(index.suggestions(listOf("РС")).firstOrNull() == "test.radio")
 check(index.suggestions(listOf("неизвестное имя","North Map")).firstOrNull() == "test.map")
 check(index.suggestions(listOf("pock"), typing=true).firstOrNull() == "test.air")
 check(index.suggestions(listOf("т")).isEmpty())
 check(index.suggestions(listOf("")).isEmpty())
 check(index.suggestions(listOf("совсем другое название")).isEmpty())
 check(VoiceFollowUp.rememberOption("Второй, запомни") == 1)
 check(VoiceFollowUp.rememberOption("Выбери первый и запомни") == 0)
 check(VoiceFollowUp.rememberOption("Первый") == null)
 check(VoiceFollowUp.rememberOption("Первый и не запомни") == null)
 check(VoiceFollowUp.rememberOption("Первый и запомни?") == null)
 check(VoiceFollowUp.appAlias("Дипсик, запомни это приложение как мой блокнот!") == "мой блокнот")
 check(VoiceFollowUp.appAlias("Напиши: запомни это приложение как мой блокнот") == null)
 println("APP_INDEX_OK: dynamic 601-entry catalog, word forms, alternative speech, duplicates and explicit learning")
}
