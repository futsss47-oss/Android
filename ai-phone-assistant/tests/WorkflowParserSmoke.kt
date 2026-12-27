package com.example.aiphoneassistant
fun main(){
 val simple=checkNotNull(WorkflowParser.parse("Открой Озон, нажми поиск, введи чай"))
 check(simple.map{it.action}==listOf("open","click","fill_search"))
 check(simple.last().value=="чай")
 val cross=checkNotNull(WorkflowParser.parse("Открой Сверхурочные; нажми Табель; открой Озон; нажми поиск; введи чай"))
 check(cross.count{it.action=="open"}==2)
 check(WorkflowParser.parse("Открой Озон; прокрути вниз; открой Trip.com; нажми Отели")?.get(1)?.action=="scroll_down")
 for (command in listOf(
  "Открой Озон; нажми купить", "Открой Озон; оплати", "Открой Банк; нажми перевод",
  "Открой Озон; нажми поиск; введи пароль", "нажми поиск; введи чай",
  "Открой Озон; нажми поиск; введи чай; нажми Купить",
  "Открой Озон; нажми поиск; введи чай дешевле 500 рублей",
  "Открой Ozon; нажми поиск; введи чай; открой Telegram",
  "Не открой Озон; нажми Поиск"
 )) check(WorkflowParser.parse(command)==null){command}
 check(WorkflowParser.shopDraft("зелёный чай"))
 check(!WorkflowParser.shopDraft("чай дешевле 500 с рейтингом выше 4"))
 check(DialogueStandby.wakeCommand("Дипсик, открой Озон")=="открой Озон")
 check(DialogueStandby.wakeCommand("Дип Сик, найди чай")=="найди чай")
 check(DialogueStandby.wakeCommand("попросить дипсик открыть озон")==null)
 check(DialogueStandby.wakeCommand("дипсик 11")==null)
 check(DialogueStandby.wakeCommand("дипсик")=="")
 val standby=DialogueStandby(5000)
 standby.setIdleTimeout(10_000);standby.listen(100)
 check(!standby.expire(10_099));check(standby.expire(10_100))
 check(standby.wake("Дипсик открой Озон",10_200))
 check(standby.deadlineMs==20_200L)
 val goal=checkNotNull(ShopGoal.parse("передние тормозные колодки для Honda Jade FR4 дешевле 5000 рублей с рейтингом выше 4,8"))
 check(goal.query=="передние тормозные колодки для Honda Jade FR4" && goal.maxPrice==5000 && goal.minRating==4.8)
 check(ShopGoal.parse("чай с рейтингом выше 9")==null)
 check(ShopGoal.parse("чай дешевле 500 и до 600")==null)
 check(ShopGoal.parse("чай отсортируй по рейтингу")==null)
 val card=checkNotNull(ShopCard.fromLabels(listOf("Колодки тормозные передние","4 800 ₽","Рейтинг 4,9")))
 check(card.price==4800 && card.rating==4.9 && goal.matches(card))
 check(!goal.matches(card.copy(price=5000)))
 check(!goal.matches(card.copy(rating=4.8)))
 check(ShopCard.fromLabels(listOf("Колодки тормозные передние","4 800 ₽","6 700 ₽","Рейтинг 4,9"))==null)
 check(ShopCard.fromLabels(listOf("Колодки тормозные передние","4 800 ₽","4,9"))==null)
 check(ShopCard.fromLabels(listOf("Колодки тормозные передние","4 800 ₽","Рейтинг 4,9","Другой товар"))==null)
 check(GestureCommand.parse("увеличь карту")?.action=="zoom_in")
 check(GestureCommand.parse("свайп вправо")?.action=="scroll_right")
 check(GestureCommand.parse("долгое нажатие Оплатить")==null)
 check(GestureCommand.parse("перетащи товар в корзину")==null)
 println("Workflow, wake, goal, card and gesture checks passed")
}
