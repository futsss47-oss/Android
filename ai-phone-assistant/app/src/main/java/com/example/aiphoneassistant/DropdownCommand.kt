package com.example.aiphoneassistant

/** Standalone command matching and positive popup / selectable option evidence. */
internal object DropdownCommand {
 private val firstChoice = setOf("первый вариант", "первый из вариантов", "первую подсказку",
  "первый результат", "первый пункт списка", "первую строку списка")
 private val popupDescriptions = setOf("выпадающий список", "список вариантов", "список подсказок",
  "dropdown", "drop down", "list of suggestions")
 private val popupClasses = setOf("dropdownlistview", "listpopupwindow", "menupopupwindow")
 private val forbidden = Regex("""(?:^| )(?:подтверждение|заказать|покупка|купить|оформление|платеж|платежи|оплата|оплатить|перевод|пароль|разрешение|permission|permissions|password|checkout|payment|confirm|оформить|авторизация|вход|войти)(?: |$)""")
 private val optionClasses = setOf("checkedtextview", "radiobutton", "spinner", "listitem", "option")

 fun isFirstUtterance(raw: String): Boolean {
  val words = ScreenCommand.key(raw).removePrefix("дипсик ").removePrefix("пожалуйста ")
  return listOf("выбери ", "выбрать ", "нажми ", "нажать ", "нажмите ", "выберите ").any { prefix ->
   words.startsWith(prefix) && isFirst(words.removePrefix(prefix))
  }
 }

 fun isFirst(label: String): Boolean = ScreenCommand.key(label) in firstChoice

 fun blockedPackage(pkg: String): Boolean = pkg == "android" || pkg == "com.android.settings" ||
  pkg.startsWith("com.android.systemui") || pkg.contains("permissioncontroller") ||
  pkg.contains("packageinstaller") || pkg.startsWith("com.samsung.android.settings") ||
  pkg.startsWith("com.google.android.settings")

 fun isPopup(className: String?, description: String?): Boolean {
  val current = className.orEmpty().substringAfterLast('.').substringAfterLast('$').lowercase(java.util.Locale.ROOT)
  return current in popupClasses || ScreenCommand.key(description.orEmpty()) in popupDescriptions
 }

 fun isSelectionItem(className: String?): Boolean =
  className.orEmpty().substringAfterLast('.').lowercase(java.util.Locale.ROOT) in optionClasses

 fun selectableLabels(labels: List<String>): Boolean = labels.isNotEmpty() &&
  labels.all { ScreenCommand.isNavigationLabel(it) && !blockingText(it) }

 fun blockingText(label: String): Boolean = forbidden.containsMatchIn(ScreenCommand.key(label))
}
