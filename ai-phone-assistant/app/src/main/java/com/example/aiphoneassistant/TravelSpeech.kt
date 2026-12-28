package com.example.aiphoneassistant

internal object TravelSpeech {
 private val units = "ноль один два три четыре пять шесть семь восемь девять десять одиннадцать двенадцать тринадцать четырнадцать пятнадцать шестнадцать семнадцать восемнадцать девятнадцать".split(" ")
 private val tens = "двадцать тридцать сорок пятьдесят шестьдесят семьдесят восемьдесят девяносто".split(" ")
 private val hundreds = "сто двести триста четыреста пятьсот шестьсот семьсот восемьсот девятьсот".split(" ")
 private val numbers = (1..999).associateBy { n ->
  listOfNotNull(hundreds.getOrNull(n/100-1),tens.getOrNull(n%100/10-2),
   units.getOrNull(if(n%100<20)n%100 else n%10)?.takeUnless { it=="ноль" }).joinToString(" ")
 }
 fun address(raw:String):String {
  val words=raw.trim().split(Regex("""\s+"""))
  var end=words.size
  while(end>0 && words[end-1].lowercase() in numbers) end--
  if(end==0 || end==words.size)return raw
  val n=numbers[words.drop(end).joinToString(" ").lowercase()] ?: return raw
  return words.take(end).joinToString(" ")+" "+n
 }
 private val go="""(?:яндекс|yandex)\s*(?:гоу?|go)"""
 private val cab=Regex("""^(?:(?:открой|запусти) ($go)(?: и| затем| потом)? )?(?:закажи|заказать|вызови|вызвать|позови|открой|покажи) (?:мне )?такси(?: (?:до |на |в )?(.+))?$""")
 data class Taxi(val explicit:Boolean,val destination:String)
 fun taxi(text:String):Taxi? {
  val k=text.trim().lowercase().replace(Regex("""\s+""")," ").removePrefix("пожалуйста ").removeSuffix(" пожалуйста").replace(", и "," и ")
  val match=cab.matchEntire(k) ?: return null
  return Taxi(match.groupValues[1].isNotEmpty(),address(match.groupValues[2]))
 }
 fun mapPackage(text:String):String? = when(ScreenCommand.key(text).removePrefix("пожалуйста ").removeSuffix(" пожалуйста")
  .replaceFirst(Regex("""^(?:открой|запусти|откройте|зайди в) (?:мне )?(?:приложение )?"""),"")) {
  "яндекс карты","карты яндекс","яндекс карту","яндекс картах","яндекскарты","yandex maps" -> "ru.yandex.yandexmaps"
  "карты","карту" -> ""
  else -> null
 }
}
