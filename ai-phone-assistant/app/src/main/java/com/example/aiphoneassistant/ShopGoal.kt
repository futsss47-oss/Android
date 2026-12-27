package com.example.aiphoneassistant

/** Recognize only the requested shopping criteria. Never invent a price or a rating. */
internal data class ShopGoal(val query:String,val maxPrice:Int?,val minRating:Double?,val maxInclusive:Boolean=true,val ratingInclusive:Boolean=true) {
 fun matches(card:ShopCard):Boolean =
  (maxPrice==null || if(maxInclusive)card.price<=maxPrice else card.price<maxPrice) &&
   (minRating==null || if(ratingInclusive)card.rating>=minRating else card.rating>minRating)
 companion object {
  private val max=Regex("""(?:дешевле|до|не дороже)\s+(\d[\d\s\u00a0]*)\s*(?:₽|руб(?:лей|ля|\.)?)?""",RegexOption.IGNORE_CASE)
  private val rating=Regex("""(?:с\s+)?рейтинг(?:ом)?\s+(?:выше|от|не ниже)\s+(\d(?:[.,]\d+)?)""",RegexOption.IGNORE_CASE)
  private val unknown=Regex("""сравни|отсортир|отзыв\p{L}*|ниж[её]\s+цен|самы[йе]\s+дешев|первые\s+\d""",RegexOption.IGNORE_CASE)
  fun parse(raw:String):ShopGoal? {
   if(raw.length !in 1..220 || unknown.containsMatchIn(raw))return null
   val p=max.findAll(raw).toList();val r=rating.findAll(raw).toList()
   if(p.size>1||r.size>1)return null
   val ceiling=p.singleOrNull()?.groupValues?.get(1)?.filter(Char::isDigit)?.toIntOrNull()
   val stars=r.singleOrNull()?.groupValues?.get(1)?.replace(',','.')?.toDoubleOrNull()
   if(p.isNotEmpty() && (ceiling==null || ceiling<=0) || r.isNotEmpty() && (stars==null || stars !in 0.0..5.0))return null
   var query=raw
   for(m in (p+r).sortedByDescending{it.range.first})query=query.removeRange(m.range)
   query=query.trim().trimEnd(',',';').trim().replace(Regex("""\s+""")," ").removeSuffix(" и").trim()
   if(!WorkflowParser.shopDraft(query))return null
   return ShopGoal(query,ceiling,stars,
    maxInclusive=p.singleOrNull()?.value?.lowercase()?.startsWith("дешевле")!=true,
    ratingInclusive=r.singleOrNull()?.value?.lowercase()?.contains("выше")!=true)
  }
 }
}
