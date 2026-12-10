package com.example.aiphoneassistant

fun main() {
 fun row(top: Int, labels: List<String> = emptyList()) =
  TaxiOcrGeometry.Row(TaxiOcrGeometry.Box(25,top,500,top+70),labels)
 fun line(y: Int, text: String, confidence: Float = 94f): List<TaxiOcrGeometry.Word> {
  var x = 50
  return text.split(" ").map {
   val right = x + 7 * it.length
   TaxiOcrGeometry.Word(TaxiOcrGeometry.Box(x,y,right,y+16),it,confidence).also { x=right+4 }
  }
 }
 val query = "Вологодская, 11"
 val exact = line(102,"Вологодская улица, 11")
 val repeated = line(127,"Вологодская улица, 11 8.7 км")
 val alternate = line(202,"Вологодская улица, 113")
 fun pick(rows: List<TaxiOcrGeometry.Row>, words: List<TaxiOcrGeometry.Word>) = TaxiOcrGeometry.select(query,rows,words)
 val pair = listOf(row(90),row(190))
 check(pick(pair, exact + repeated + alternate) == 0)
 check(pick(pair, line(102,"Вологодская улица, 11А") + alternate) == null)
 check(pick(pair, line(102,"Вологодская улица, 11 А") + alternate) == null)
 check(pick(pair, line(102,"Вологодская улица, 11 подъезд 1") + alternate) == null)
 check(pick(pair, exact + line(202,"Вологодская улица, 11")) == null)
 check(pick(pair, line(102,"Вологодская улица, 11",69f) + alternate) == null)
 check(pick(pair, exact) == null)
 check(pick(pair, exact + alternate + line(150,"Подъезд")) == null) // overlaps boundary
 check(pick(pair,exact + alternate + line(225,"Оплатить")) == null)
 check(pick(listOf(row(90,listOf("Вологодская улица, 113")),row(190)),exact + alternate) == null)
 check(TaxiOcrGeometry.select("Вологодская, 11, подъезд 2",pair,
  line(102,"Вологодская улица, 11, подъезд 2")+alternate)==0)
 check(TaxiOcrGeometry.select("Вологодская, 11, Уфа",pair,
  exact + line(127,"Уфа, Республика Башкортостан") + alternate)==0)
 println("12 taxi OCR geometry and exact address checks passed")
}
