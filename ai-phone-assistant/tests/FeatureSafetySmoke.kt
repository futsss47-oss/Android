package com.example.aiphoneassistant
/** Pure functions compiled against the same Android API as the full candidate; no fake Galaxy claims. */
fun main(){
 check(GestureCommand.parse("увеличь карту")?.action=="zoom_in")
 check(GestureCommand.parse("перетащи карту влево")?.action=="pan_left")
 check(GestureCommand.parse("свайп вправо")?.action=="scroll_right")
 check(GestureCommand.parse("долгое нажатие Оплатить")==null)
 check(GestureCommand.parse("зажми пароль")==null)
 check(GestureCommand.parse("перетащи товар в корзину")==null)
 check(WorkflowRecorder.safeRecordedLabel("Табель"))
 check(WorkflowRecorder.safeRecordedLabel("Зарплата"))
 for(s in listOf("Код подтверждения","Пароль","Оплатить","Иван 12345","Номер карты","Удалить")){
  check(!WorkflowRecorder.safeRecordedLabel(s)){s}
 }
 check(CarMode.safePreview("код подтверждения 123456")=="Содержимое скрыто")
 check(CarMode.safePreview("Привет, я дома")=="Привет, я дома")
 check(CarMode.mediaKey("следующий трек")!=null)
 check(CarMode.mediaKey("отправь сообщение")==null)
 println("Gesture, recording and car privacy checks passed")
}
