package com.example.aiphoneassistant

/** Local identity of the visible Android window. Never sent to the model. */
internal data class VoiceScreenWindow(val packageName: String, val windowId: Int)

/** A missing original window is not permission to operate on whatever opens later. */
internal data class VoiceScreenGuard(val origin: VoiceScreenWindow?, val targetPackage: String?) {
 fun allows(current: VoiceScreenWindow?): Boolean =
  origin != null && current == origin && (targetPackage == null || targetPackage == origin.packageName)
 companion object {
  const val CHANGED = "Экран сменился или недоступен. Ничего не делаю. Повтори команду на нужном экране."
 }
}
