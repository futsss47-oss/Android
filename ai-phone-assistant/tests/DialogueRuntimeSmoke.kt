package com.example.aiphoneassistant

/** Same capture bridge used by DialogueService. Synthetic Vosk/TTS events, never recordings. */
fun main() {
 var n=0
 fun ok(condition:Boolean){ check(condition){"Failed runtime replay assert ${n+1}"};n++ }
 for(cue in listOf("стой", "стоп", "Дипсик", "дип сек", "DeepSeek", "Deep Seek"))
  ok(DialogueAudioGate.directed(DialogueAudioGate.spoken("$cue, давай до 2000"))==null)
 for(echo in listOf("кнопка стоп","не стой","дипсиковый режим","стойка","остановка", "открой приложение"))
  ok(DialogueAudioGate.directed(echo)==null)
 ok(DialogueAudioGate.directed("Дипсик, стой, давай до 2000")=="стой, давай до 2000")
 ok(DialogueAudioGate.directed("Стой! Давай до 2000")=="Стой! Давай до 2000")
 ok(DialogueAudioGate.directed("Дипсик")=="")
 ok(DialogueAudioGate.confirm("Да, измени"))
 ok(!DialogueAudioGate.confirm("нет, да, измени"))
 ok(!DialogueAudioGate.confirm("Да, измени?"))
 ok(DialogueStandby.wakeCommand("Дипсик, да, измени") == "да, измени")
 ok(DialogueStandby.wakeCommand("Дипсик, проанализируй экран через нейросеть") == "проанализируй экран через нейросеть")
 ok(DialogueStandby.wakeCommand("Дипсик, проанализируй экран через нейросеть и открой каталог") == null)
 ok(DialogueStandby.wakeCommand("Проанализируй экран через нейросеть") == null)
 ok(DialogueAudioGate.directed("Стой, " + "x".repeat(501)) == "")
 ok(DialogueAudioGate.directed("x".repeat(501)) == null)
 ok(!DialogueAudioGate.confirm(DialogueAudioGate.spoken("Да, измени")))
 ok(!DialogueAudioGate.confirm(DialogueAudioGate.spoken("подтверждаю изменение")))
 val machine=DialogueTurnMachine()
 val original=checkNotNull(machine.begin("Найди дворники Honda Jade до 3000 рублей"))
 var owned=true
 var live=true
 var partial=0
 var edits=0
 var fresh=0
 var ordinary=0
 var ready:DialogueTurnMachine.Turn?=null
 val during=DialogueAsrBridge({live},true,{owned},{t->
  if(DialogueAudioGate.directed(t)!=null){machine.freeze();partial++}
 },{ordinary++},{ t ->
  val change=machine.classify(DialogueAudioGate.directed(t)!!)
  val decision=machine.interrupt(change)
  if(decision is DialogueTurnMachine.Decision.Ready){ready=decision.turn;edits++}
 },{ fresh++ })
 during.final(null,"найди новый товар")
 during.partial(null,"слышно только ответ")
 ok(edits==0 && fresh==0 && ordinary==0 && machine.isCurrent(original))
 during.partial(null,"стой");ok(partial==1 && !machine.isCurrent(original) && edits==0)
 during.final(null,"Стой, давай до 2000 и только бескаркасные")
 ok(edits==1 && "2000" in ready!!.goal && "Honda Jade" in ready!!.goal && "3000" !in ready!!.goal)
 owned=false
 during.final(null,"Стой, давай до 1234");ok(edits==1)
 live=false;owned=true
 during.partial(null,"стоп");during.final(null,"Стой, давай до 1234");ok(partial==1 && edits==1)
 val normal=DialogueAsrBridge({live},false,{true},{ },{ordinary++},{error("playback-only control called")},{fresh++})
 normal.final("old",null);normal.partial(null,"старый");ok(fresh==0 && ordinary==0)
 live=true;normal.partial(null,"новый");normal.final("new",null);ok(fresh==1 && ordinary==1)
 val turn=ready!!;ok(machine.markDispatched(turn));machine.freeze()
 ok(machine.interrupt(machine.classify("Стой, давай до 1000")) is DialogueTurnMachine.Decision.Clarify)
 println("Dialogue runtime bridge: $n checks passed.")
}
