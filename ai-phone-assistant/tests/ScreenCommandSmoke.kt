package com.example.aiphoneassistant

fun main() {
 check(ScreenCommand.parse("Открой «Сверхурочные» и покажи табель.") == ScreenCommand("Сверхурочные", "табель"))
 check(ScreenCommand.parse("В приложении «Сверхурочные» перейди на вкладку «Табель».") == ScreenCommand("Сверхурочные", "Табель"))
 check(ScreenCommand.parse("Открой Сверхурочные, затем нажми кнопку Табель!") == ScreenCommand("Сверхурочные", "Табель"))
 check(ScreenCommand.parse("Открой Сверхурочные и нажми на «Табель»") == ScreenCommand("Сверхурочные", "Табель"))
 check(ScreenCommand.parse("Открой Сверхурочные") == null)
 check(ScreenCommand.launchTarget("Открой «Сверхурочные».") == "Сверхурочные")
 check(ScreenCommand.key("  ОтчЁт:") == "отчет")
 check(runCatching { ScreenCommand.parse("Открой Telegram и нажми Отправить") }.isFailure)
 check(runCatching { ScreenCommand.parse("Открой банк и нажми Подтвердить") }.isFailure)
 check(runCatching { ScreenCommand.parse("Открой Сверхурочные и нажми Табель и нажми Экспорт") }.isFailure)
 check(runCatching { ScreenCommand.parse("Открой Настройки и нажми ОК") }.isFailure)
 println("11 navigation checks passed")
}
