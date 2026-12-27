package com.example.aiphoneassistant
/** Explicit user commands only. No raw screen coordinates from a remote plan. */
internal data class GestureCommand(val action:String,val label:String=""){
 companion object {
  fun parse(raw:String):GestureCommand? {
   val key=ScreenCommand.key(raw)
   return when(key){
    "свайп влево","прокрути влево" -> GestureCommand("scroll_left")
    "свайп вправо","прокрути вправо" -> GestureCommand("scroll_right")
    "увеличь карту","приблизь карту" -> GestureCommand("zoom_in")
    "уменьши карту","отдали карту" -> GestureCommand("zoom_out")
    "перетащи карту влево" -> GestureCommand("pan_left")
    "перетащи карту вправо" -> GestureCommand("pan_right")
    "перетащи карту вверх" -> GestureCommand("pan_up")
    "перетащи карту вниз" -> GestureCommand("pan_down")
    else -> Regex("""^(?:долгое нажатие|удерживай|зажми)\s+(.+)$""", RegexOption.IGNORE_CASE).matchEntire(raw.trim())?.groupValues?.get(1)
     ?.trim('«','»','"')?.takeIf{it.length in 2..60 && ScreenCommand.isNavigationLabel(it)}?.let{GestureCommand("long_click",it)}
   }
  }
 }
}
