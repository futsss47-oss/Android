package com.example.aiphoneassistant

internal data class SystemSettingsCommand(val panel: Panel, val manualChange: Boolean = false) {
 enum class Panel(val label: String) {
  GENERAL("настройки телефона"), WIFI("настройки Wi‑Fi"), BLUETOOTH("настройки Bluetooth"),
  VPN("настройки VPN"), AIRPLANE("настройки режима полёта"), SOUND("настройки звука"), DISPLAY("настройки экрана")
 }

 companion object {
  private val opening = Regex("^(?:открой|открыть|покажи|зайди в|перейди в|зайти в|перейти в) ")
  private val change = Regex("^(?:включи|включить|выключи|выключить|отключи|отключить|переключи) ")
  private fun section(raw: String): Panel? = when (raw.trim()) {
   "", "телефона", "системные", "системы", "меню телефона", "андроида", "android" -> Panel.GENERAL
   "wifi", "wi fi", "вайфай", "вай фай", "беспроводной сети" -> Panel.WIFI
   "bluetooth", "блютуз", "блютус" -> Panel.BLUETOOTH
   "vpn", "впн", "в п н", "виртуальной частной сети" -> Panel.VPN
   "авиарежим", "авиарежима", "режим полета", "режима полета", "режим в самолете" -> Panel.AIRPLANE
   "звук", "звука", "громкости" -> Panel.SOUND
   "экран", "экрана", "дисплей", "дисплея" -> Panel.DISPLAY
   else -> null
  }

  fun parse(raw: String): SystemSettingsCommand? {
   val key = ScreenCommand.key(raw).removePrefix("дипсик ").removePrefix("помощник ")
    .removePrefix("пожалуйста ").removeSuffix(" пожалуйста")
   if (key == "open settings") return SystemSettingsCommand(Panel.GENERAL)
   val open = opening.containsMatchIn(key)
   val changing = change.containsMatchIn(key)
   val intent = key.replaceFirst(if (changing) change else opening, "")
   val settingsMention = intent == "настройки" || intent == "системные настройки" || intent.startsWith("настройки ")
   if (!settingsMention && !open && !changing) return null
   val sectionName = when (intent) {
    "настройки", "системные настройки" -> ""
    else -> intent.removePrefix("настройки ")
   }
   val panel = section(sectionName) ?: return null
   if (changing && panel !in setOf(Panel.WIFI, Panel.BLUETOOTH, Panel.AIRPLANE)) return null
   return SystemSettingsCommand(panel, changing)
  }
 }
}
