package com.example.aiphoneassistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings

/** Opens a public settings screen without toggling privileged controls or starting an intent from text. */
internal object SystemSettingsAccess {
 fun open(context: Context, request: SystemSettingsCommand, isCurrent: () -> Boolean,
  callback: (String) -> Unit) {
  if (!isCurrent()) return
  val service = PhoneAccessibilityService.instance
  val action = when (request.panel) {
   SystemSettingsCommand.Panel.GENERAL -> Settings.ACTION_SETTINGS
   SystemSettingsCommand.Panel.WIFI -> Settings.ACTION_WIFI_SETTINGS
   SystemSettingsCommand.Panel.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
   SystemSettingsCommand.Panel.VPN -> Settings.ACTION_VPN_SETTINGS
   SystemSettingsCommand.Panel.AIRPLANE -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
   SystemSettingsCommand.Panel.SOUND -> Settings.ACTION_SOUND_SETTINGS
   SystemSettingsCommand.Panel.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS
  }
  val source = if (context is Activity) context else service ?: context
  val opened = runCatching { source.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
  val instruction = if (request.manualChange) " Переключатель нужно изменить вручную." else ""
  if (!opened) { callback("Android не открыл ${request.panel.label}.$instruction"); return }
  if (service == null) { callback("Попросил Android открыть ${request.panel.label}.$instruction"); return }
  val handler = Handler(Looper.getMainLooper())
  val deadline = SystemClock.uptimeMillis() + 2_500
  handler.post(object : Runnable {
   override fun run() {
    if (!isCurrent()) return
    if (PhoneAccessibilityService.instance === service &&
     service.foregroundPackage() == "com.android.settings") {
     val message = if (request.panel == SystemSettingsCommand.Panel.GENERAL) "Открыл настройки телефона."
      else "Настройки открылись; запросил раздел «${request.panel.label}»."
     callback(message + instruction)
    } else if (SystemClock.uptimeMillis() < deadline) handler.postDelayed(this, 160)
    else callback("Android не подтвердил открытие раздела «${request.panel.label}».$instruction")
   }
  })
 }
}
