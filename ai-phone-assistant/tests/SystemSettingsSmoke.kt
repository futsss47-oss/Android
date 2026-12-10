package com.example.aiphoneassistant

fun main() {
 fun checkPanel(text: String, panel: SystemSettingsCommand.Panel, manual: Boolean = false) =
  check(SystemSettingsCommand.parse(text) == SystemSettingsCommand(panel, manual)) { text }
 checkPanel("Дипсик, открой настройки телефона", SystemSettingsCommand.Panel.GENERAL)
 checkPanel("Открой системные настройки", SystemSettingsCommand.Panel.GENERAL)
 checkPanel("open settings", SystemSettingsCommand.Panel.GENERAL)
 checkPanel("Покажи настройки VPN", SystemSettingsCommand.Panel.VPN)
 checkPanel("Открой Wi-Fi", SystemSettingsCommand.Panel.WIFI)
 checkPanel("Перейди в настройки Bluetooth", SystemSettingsCommand.Panel.BLUETOOTH)
 checkPanel("Выключи Bluetooth", SystemSettingsCommand.Panel.BLUETOOTH, true)
 checkPanel("Выключи режим полёта", SystemSettingsCommand.Panel.AIRPLANE, true)
 checkPanel("Открой настройки звука", SystemSettingsCommand.Panel.SOUND)
 checkPanel("Открой настройки экрана", SystemSettingsCommand.Panel.DISPLAY)
 for (text in listOf("Отключи VPN", "Не выключай блютуз", "Выключи Wi-Fi и открой Озон",
   "Открой настройки аккаунта", "Настройки не работают")) {
  check(SystemSettingsCommand.parse(text) == null) { text }
 }
 println("15 native settings routing cases passed.")
}
