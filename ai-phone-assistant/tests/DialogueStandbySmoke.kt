package com.example.aiphoneassistant

fun main() {
 val state = DialogueStandby()
 check(state.phase == DialogueStandby.Phase.INACTIVE && !state.expire(0))
 state.listen(100)
 check(state.deadlineMs == 5_100L)
 check(!state.expire(5_099))
 state.partial(true, 5_099)
 check(state.phase == DialogueStandby.Phase.SPEECH)
 check(!state.expire(50_000)) // A recognized partial keeps the current phrase active.
 state.partial(false, 50_001)
 check(!state.expire(55_000))
 check(state.expire(55_001))
 check(state.phase == DialogueStandby.Phase.STANDBY)
 state.partial(true, 55_002)
 state.partial(false, 55_003)
 check(state.phase == DialogueStandby.Phase.STANDBY && state.deadlineMs == null)
 for (speech in listOf("Открой карты", "сказал дипсик вчера", "дипсик 11", "стоп", "")) {
  check(!state.wake(speech, 55_004))
  check(state.phase == DialogueStandby.Phase.STANDBY && state.deadlineMs == null)
 }
 check(state.wake("  Дип Сик! ", 55_005))
 check(state.deadlineMs == 60_005L)
 check(!state.expire(60_004) && state.expire(60_005))
 check(state.wake("DeepSeek", 60_006))
 state.inactive() // While executing, speaking, or fully stopped, no timer or wake is active.
 check(state.deadlineMs == null && !state.expire(90_000) && !state.wake("Дипсик", 90_000))
 check(DialogueStandby.isWakeWord("Дипсик"))
 check(DialogueStandby.withoutSpokenWakeWord("DeepSeek не ответил") == "модель не ответил")
 check(DialogueStandby.withoutSpokenWakeWord("«Дип-Сик» и Дипсек") == "«модель» и модель")
 check(DialogueStandby.withoutSpokenWakeWord("дипсиковый") == "дипсиковый")
 check(!DialogueStandby.isWakeWord("Дипсик, открой карты")) // Not eligible for TTS barge-in.
 println("Dialogue standby smoke passed")
}
