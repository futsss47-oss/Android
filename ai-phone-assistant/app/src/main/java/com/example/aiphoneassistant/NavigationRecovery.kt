package com.example.aiphoneassistant

/** A node action can have side effects even if Android returns false or throws. */
internal enum class NavigationDispatch { NOT_DISPATCHED, DISPATCHED, UNCERTAIN }

internal object NavigationRecovery {
 const val MAX_REPLANS = 2
 const val MAX_TRANSITIONS = 5
 const val MAX_REQUESTS = MAX_TRANSITIONS + MAX_REPLANS

 fun canReplan(dispatch: NavigationDispatch, used: Int, sameSafeWindow: Boolean,
  before: String, candidate: String, visited: Set<String>): Boolean =
  dispatch == NavigationDispatch.NOT_DISPATCHED && used < MAX_REPLANS && sameSafeWindow &&
   candidate != before && candidate !in visited
}

internal object NavigationVisionLabels {
 private val labels = mapOf(
  "поиск" to "Поиск", "search" to "Поиск",
  "настройки" to "Настройки", "settings" to "Настройки",
  "фильтр" to "Фильтры", "фильтры" to "Фильтры", "filter" to "Фильтры", "filters" to "Фильтры",
  "сортировка" to "Сортировка", "sort" to "Сортировка",
  "каталог" to "Каталог", "catalog" to "Каталог",
  "меню" to "Меню", "menu" to "Меню")
 fun label(raw: String): String? = labels[ScreenCommand.key(raw)]
 fun key(raw: String): String = ScreenCommand.key(label(raw) ?: raw)
}
