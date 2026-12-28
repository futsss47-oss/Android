package com.example.aiphoneassistant

fun main() {
 val commands = mapOf(
  "Открой поиск" to "Поиск", "Нажми «Search»" to "Поиск", "Открой каталог товаров" to "Каталог",
  "Фильтры" to "Фильтры", "Пожалуйста, открой фильтры товаров!" to "Фильтры",
  "Перейди в меню" to "Меню", "Открой сортировку" to "Сортировка", "Настройки" to "Настройки"
 )
 for ((input, expected) in commands) check(NavigationGoal.destinationForTask(input) == expected) { input }
 for (input in listOf("Открой фильтры и сортировку", "Оплати", "Нажми купить", "Не нажми поиск",
  "Нажми поиск?", "Открой поиск в Озоне", "Покажи где поиск", "Введи нажми настройки",
  "Открой настройки и выключи сеть", "Нажми фильтр за 500", "Нажми Поиск, затем оплати")) {
  check(NavigationGoal.destinationForTask(input) == null && NavigationGoal.voice(input) == null) { input }
 }
 check(NavigationGoal.voice("Открой настройки") == null)
 check(NavigationGoal.voice("Открой здесь настройки") == NavigationGoal.VoiceTarget("Настройки", false))
 check(NavigationGoal.voice("Дипсик, нажми кнопку поиск") == NavigationGoal.VoiceTarget("Поиск", false))
 check(NavigationGoal.voice("Подсвети фильтры") == NavigationGoal.VoiceTarget("Фильтры", true))
 check(NavigationGoal.voice("Покажи здесь сортировку") == NavigationGoal.VoiceTarget("Сортировка", true))
 check(NavigationGoal.voice("Нажми «Меню» на этом экране") == NavigationGoal.VoiceTarget("Меню", false))
 check(NavigationGoal.voice("Нажми первую") == null)
 check(NavigationGoal.controlKey("Фильтр") == NavigationGoal.controlKey("Filters"))
 check(NavigationGoal.controlKey("Искать") == NavigationGoal.controlKey("Search"))
 check(DialogueStandby.wakeCommand("Дипсик, подсвети каталог") == "подсвети каталог")
 val route = checkNotNull(NavigationTask.parse("Меню и Найди кнопку Звук и вибрация"))
 check(route.steps.size == 2 && route.active.button == "Меню")
 check(!route.verified("Меню") && route.active.find == "звук и вибрация")
 check(NavigationTask.parse("Меню и Каталог и Фильтры")?.steps?.size == 3)
 check(NavigationTask.parse("Найди кнопку Каталог и нажми Поиск") == null)
 check(NavigationTask.parse("Найди кнопку Каталог → Поиск") == null)
 check(ElementSearch.query("Найди кнопку Мои документы") == "мои документы")
 check(ElementSearch.query("Найди кнопку Оплатить") == null)
 check(ElementSearch.query("Найди кнопку Почта; открой Каталог") == null)
 check(ElementSearch.query("Найди кнопку") == null && ElementSearch.requested("Найди кнопку"))
 check(ElementSearch.query("Найди фильтры для воды") == null)
 check(TravelSpeech.taxi("открой яндекс гоу и закажи такси до вологодское одиннадцать")==TravelSpeech.Taxi(true,"вологодское 11"))
 check(TravelSpeech.taxi("закажи такси")==TravelSpeech.Taxi(false,""))
 check(TravelSpeech.taxi("закажи такси до Ленина 11/2")?.destination=="ленина 11/2")
 check(TravelSpeech.address("Вологодскую одиннадцать")=="Вологодскую 11")
 check(TravelSpeech.address("Мира сто двадцать три")=="Мира 123")
 check(TravelSpeech.address("Восемь Марта")=="Восемь Марта")
 check(TravelSpeech.mapPackage("открой карты")=="")
 check(TravelSpeech.mapPackage("открой яндекс карты")=="ru.yandex.yandexmaps")
 println("NAVIGATION_GOALS_OK: exact targets, local voice, aliases, compound captions and refusals")
}
