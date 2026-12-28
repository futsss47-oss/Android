package com.example.aiphoneassistant

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

// Run on a JVM; Android service replay separately exercises the ASR/TTS wiring.
fun main() {
 var n = 0
 fun ok(label: String, valid: Boolean) { check(valid) { label }; n++ }
 var time = 10L
 val m = DialogueTurnMachine { time }
 val initial = "Найди на Ozon дворники для Honda Jade до 3000 рублей с рейтингом от 4.7"
 fun fresh() = checkNotNull(m.begin(initial))
 fun accept(text: String) = m.interrupt(m.classify(text))
 fun merged(text: String) = (accept(text) as DialogueTurnMachine.Decision.Ready).turn
 fun refused(text: String) = accept(text) is DialogueTurnMachine.Decision.Clarify
 val t = fresh()
 ok("retain all words", t.goal == initial && m.isCurrent(t))
 val corrected = merged("Стой, давай до 2000 и только бескаркасные")
 ok("replace precise budget and retain brand/app/rating", corrected.goal ==
  "Найди на Ozon дворники для Honda Jade до 2000 рублей с рейтингом от 4.7 и только бескаркасные")
 ok("old request callback stale", !m.isCurrent(t) && !m.markDispatched(t) && corrected.revision > t.revision)
 ok("not a bearer credential by value", !m.isCurrent(corrected.copy()))
 ok("no ambient interruption", accept("У меня на столе стоит стоп-кран") == DialogueTurnMachine.Decision.Ignored && m.isCurrent(corrected))
 ok("no negated stop", accept("не останавливайся") == DialogueTurnMachine.Decision.Ignored)
 ok("stop inside content", accept("Найди слово стоп") == DialogueTurnMachine.Decision.Ignored)
 ok("explicit replace", merged("Стой, вместо этого покажи карту Уфы").goal == "покажи карту Уфы")
 ok("explicit halt", accept("Стой!") == DialogueTurnMachine.Decision.Stopped && m.current() == null)
 ok("no context after stop", refused("Давай до 400"))
 fresh()
 ok("amend spoken amount", "до 2000 рублей" in merged("давай до двух тысяч").goal)
 ok("amend spaced thousands", "до 12500 рублей" in merged("давай до 12 500").goal)
 ok("explicit replace after нет", merged("Нет, найди чехлы для телефона").goal == "найди чехлы для телефона")
 ok("can't turn bare address or arbitrary number into rubles", refused("давай до 100"))
 m.begin("Найди щётки до 3000 долларов")
 ok("different currency", refused("давай до 2000 и только синие"))
 m.begin("Найди щётки до 3000 рублей или до 40 долларов")
 ok("cannot resolve alternatives silently", refused("давай до 2000"))
 fresh()
 ok("no mixed units", refused("давай до 2 доллара"))
 fresh()
 ok("new currency not assumed", refused("давай до 2000 долларов"))
 fresh()
 ok("do not drop negation", refused("Стой, не до 2100"))
 fresh()
 ok("no truncated compound", refused("Стой, давай до 2000, затем оплати"))
 fresh()
 ok("unsafe qualifier", refused("Давай только бескаркасные и отправь заказ"))
 fresh()
 ok("unsafe new command", refused("Стой, вместо этого открой банк и переведи деньги"))
 fresh()
 ok("input secret not kept", m.begin("покажи пароль 12345") == null && m.current() == null)
 fresh()
 ok("input over cap refuses instead of truncating", m.begin("найди " + "x".repeat(501)) == null && m.current() == null)
 fresh()
 ok("unclear change cancels prior work", refused("Стой, не так") && m.current() == null)
 fresh()
 ok("explicit interruption with sensitive suffix is not ignored", refused("Стой, вместо этого покажи 1234567890123"))
 fresh()
 ok("oversized interruption cannot leave the old turn live", refused("Стой, " + "x".repeat(501)))
 fresh()
 ok("verbatim one unique noun phrase replacement", merged("Нет, не Honda Jade, а Toyota Prius").goal ==
  initial.replace("Honda Jade", "Toyota Prius"))
 fresh()
 ok("missing original noun is not silently replaced", refused("Стой, не Mazda, а Toyota Prius"))
 m.begin("Найди фильтр для Jade или для Jade")
 ok("ambiguous original noun cannot be replaced", refused("не Jade а Prius"))
 fresh()
 ok("unsafe replacement cannot authorize a different action", refused("не дворники а купи чай"))
 val toFreeze = fresh()
 ok("partial interrupts do not dispatch or store partial ASR", m.freeze() && m.current() == null && !m.isCurrent(toFreeze))
 ok("interrupted valid final can update", "до 200 рублей" in merged("поправка: до 200").goal)
 val rushing = fresh()
 ok("dispatch reserved once", m.markDispatched(rushing) && !m.markDispatched(rushing))
 ok("outstanding click correction cannot replay", refused("Стой, давай до 2000") && !m.markConfirmed(rushing))
 val uncertain = fresh(); m.markDispatched(uncertain); m.markUncertain(uncertain)
 ok("uncertain expires callbacks", !m.isCurrent(uncertain) && refused("вместо этого открой каталог"))
 val confirmed = fresh(); m.markDispatched(confirmed)
 ok("positive confirmation bound to same turn", m.markConfirmed(confirmed) && !m.markConfirmed(confirmed))
 ok("do not rerun a completed turn implicitly", refused("давай только чёрные"))
 fresh()
 ok("explicit stop always possible", accept("Пожалуйста, стоп") == DialogueTurnMachine.Decision.Stopped)
 fresh()
 val same = merged("только бескаркасные")
 ok("deduplicate exclusive filter", merged("только бескаркасные").goal == same.goal)
 ok("conflicting exclusive filter", refused("только каркасные"))
 fresh()
 repeat(DialogueTurnMachine.MAX_EDITS) { merged("давай до ${100 + it}") }
 ok("bounded revision count", refused("давай до 555"))
 val late = fresh(); time += DialogueTurnMachine.TTL_MS
 ok("expires at deadline", !m.isCurrent(late) && !m.markDispatched(late) && refused("давай до 100"))
 val jump = fresh(); time -= 1
 ok("clock discontinuity invalidates", !m.isCurrent(jump))
 // Deterministic happens-before: simulated network sends its completion after stop (or edit).
 listOf("стой", "стой, давай до 2000").forEach { control ->
  val old = fresh()
  val go = CountDownLatch(1)
  val effects = AtomicInteger()
  val worker = thread { go.await(); if (m.markDispatched(old)) effects.incrementAndGet() }
  accept(control); go.countDown(); worker.join()
  ok("late callback after $control", effects.get() == 0)
 }
 // Inverse order: if Android might have acted, cancelling the model does not authorize replay.
 val active = fresh(); val sent = CountDownLatch(1); val finish = CountDownLatch(1)
 val effects = AtomicInteger()
 val worker = thread {
  if (m.markDispatched(active)) effects.incrementAndGet()
  sent.countDown(); finish.await(); m.markConfirmed(active)
 }
 sent.await()
 ok("race cannot cause second action", refused("Стой, давай до 1000") && !m.markDispatched(active))
 finish.countDown(); worker.join()
 ok("exactly one original dispatch", effects.get() == 1 && m.current() == null)
 println("Dialogue turn smoke: $n checks passed")
}
