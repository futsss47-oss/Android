package com.example.aiphoneassistant

fun main() {
 fun target(text: String) = checkNotNull(AppCloseCommand.parse(text)).targetName
 check(target("Закрой приложение.") == null)
 check(target("Выйди из текущего приложения") == null)
 check(target("Дипсик, пожалуйста, закрой приложение Телеграм") == "Телеграм")
 check(target("Сверни «Яндекс Карты», пожалуйста!") == "Яндекс Карты")
 check(target("Закрой Кино и ТВ") == "Кино и ТВ")
 listOf("Закрой вкладку", "Закрой окно", "Закрой меню", "Закрой VPN",
  "Закрой Телеграм и открой Карты", "Закрой Телеграм; открой Карты", "Закрой",
  "Не закрывай приложение").forEach { check(AppCloseCommand.parse(it) == null) { it } }

 val owner = "com.example.aiphoneassistant"
 val home = "com.sec.android.app.launcher"
 val telegram = "org.telegram.messenger"
 val chrome = "com.android.chrome"
 val blocked = setOf(owner, home, "android", "com.android.systemui")
 val installed = blocked + setOf(telegram, chrome, "com.android.permissioncontroller")
 fun decision(foreground: String?, vararg named: String?) =
  AppClosePolicy.decide(foreground, blocked, installed, if (named.isEmpty()) null else named.filterNotNull().toSet())
 check(decision(telegram) == AppClosePolicy.Decision.EXIT)
 check(decision(telegram, telegram) == AppClosePolicy.Decision.EXIT)
 check(decision(chrome, telegram) == AppClosePolicy.Decision.DIFFERENT_APP)
 check(decision(telegram, chrome, telegram) == AppClosePolicy.Decision.NAMED_UNRESOLVED)
 check(decision(telegram, null) == AppClosePolicy.Decision.NAMED_UNRESOLVED)
 listOf(null, owner, home, "com.android.permissioncontroller", "not.installed").forEach {
  check(decision(it) == AppClosePolicy.Decision.NO_ELIGIBLE_FOREGROUND)
 }
 println("App close policy smoke passed: 23 cases")
}
