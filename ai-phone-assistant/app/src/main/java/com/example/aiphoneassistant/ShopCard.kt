package com.example.aiphoneassistant

/** Strict card recognition: price and rating must be positively labelled and occur in the same compact group. */
internal data class ShopCard(val title:String,val price:Int,val rating:Double){
 companion object {
  private val price=Regex("""^(\d[\d \u00a0\u202f]*)\s*(?:₽|руб\.?|рублей)$""",RegexOption.IGNORE_CASE)
  private val stars=Regex("""^(?:рейтинг\s*[: ]?\s*|★\s*)([0-5](?:[.,]\d+)?)$""",RegexOption.IGNORE_CASE)
  private val exclude=Regex("""(?:₽|руб|рейтинг|скидк|отзыв|доставк|корзин|купить|заказ|поиск|\bшт\b|\d{4,}|^\d)""",RegexOption.IGNORE_CASE)
  fun fromLabels(labels:List<String>):ShopCard? {
   if(labels.size !in 3..10)return null
   val prices=labels.mapNotNull{price.matchEntire(it)?.groupValues?.get(1)?.filter(Char::isDigit)?.toIntOrNull()}.distinct()
   val ratings=labels.mapNotNull{stars.matchEntire(it)?.groupValues?.get(1)?.replace(',','.')?.toDoubleOrNull()}.distinct()
   if(prices.size!=1||ratings.size!=1||prices[0]<=0||ratings[0] !in 0.0..5.0)return null
   val candidates=labels.filter{it.length in 12..180 && it.any(Char::isLetter) && !exclude.containsMatchIn(it)}
   val title=candidates.singleOrNull()?:return null
   return ShopCard(title,prices[0],ratings[0])
  }
 }
}
