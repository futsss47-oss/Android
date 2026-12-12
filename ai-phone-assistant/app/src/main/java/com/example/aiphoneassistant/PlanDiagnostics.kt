package com.example.aiphoneassistant

/** Fixed client-side descriptions; never show raw API envelopes or credentials. */
internal object PlanDiagnostics {
 private val codes = mapOf(
  "plan_schema" to "Ответ не соответствует схеме плана.",
  "plan_step" to "В плане есть неподдерживаемый шаг.",
  "plan_length" to "Сервер не вернул цепочку допустимой длины.",
  "plan_incomplete" to "Из плана выпали запрошенные шаги. Ничего не выполнял.",
  "model_truncated" to "DeepSeek оборвал ответ до конца.",
  "model_unfinished" to "DeepSeek не завершил ответ.",
  "model_empty" to "DeepSeek вернул пустой ответ.",
  "model_bad_json" to "DeepSeek вернул ответ, который не разобрался как план.",
  "screen_read_schema" to "Не подтверждён запрос на чтение экрана."
 )
 fun known(raw: String): String? = raw.takeIf { it in codes }
 private val fixedErrors = setOf(
  "Нужен HTTPS-адрес сервера", "Введите токен доступа к серверу", "Worker отклонил токен доступа (401)",
  "По этому адресу нет маршрута /command (404)", "DeepSeek ограничил частоту запросов. Повтори команду чуть позже (429).",
  "Worker отклонил текст команды: допустимо от 1 до 500 символов (400).",
  "Worker отклонил список приложений (400).", "Worker отклонил историю диалога (400).",
  "Worker отклонил варианты распознавания (400).", "Worker отклонил данные команды (400).",
  "DeepSeek не ответил вовремя (502).", "Worker не смог связаться с DeepSeek (502).",
  "DeepSeek отклонил серверный ключ (502).", "DeepSeek сообщил о недостаточном балансе (502).",
  "API DeepSeek временно не обработал запрос (502).", "Worker не получил корректный ответ от DeepSeek (502).",
  "В Worker не настроены секреты (503)", "DeepSeek выбрал приложение, которого нет в списке.",
  "DeepSeek выбрал другое приложение. Ничего не открываю.", "DeepSeek выбрал не Trip.com. Ничего не открываю.",
  "Сервер DeepSeek нужно обновить для новых голосовых команд.", "В цепочке есть неподдерживаемый шаг."
 )
 fun failure(error: Throwable): String {
  val message = error.message
  return when {
   message in fixedErrors -> message.orEmpty()
   error is java.net.SocketTimeoutException -> "Время ожидания ответа истекло."
   error is java.net.UnknownHostException -> "Не найден адрес Worker. Проверь подключение."
   error is java.io.IOException -> "Не удалось связаться с Worker."
   else -> "Ответ не прошёл проверку или неверно настроено подключение."
  }
 }

 fun describe(plan: VoicePlan): String {
  val app = plan.app?.label?.take(72)
  val status = when (plan.action) {
   "sequence" -> (app?.let { "Приложение: $it\n" } ?: "") + plan.steps.mapIndexed { i, step ->
    val operation = when (step.action) {
     "open_app" -> "открыть приложение"
     "click" -> "нажать «${step.target}»"
     "fill" -> "ввести «${step.value}» в «${step.target}»"
     "map_search" -> "искать «${step.value}»"
     else -> "неподдерживаемый шаг"
    }
    "${i + 1}. $operation"
   }.joinToString("\n")
   "open_app" -> "Открыть ${app ?: "приложение"}"
   "click" -> "Нажать «${plan.target}»" + (app?.let { " в $it" } ?: "")
   "fill" -> "Заполнить «${plan.target}» текстом «${plan.value}»"
   "reply" -> if (plan.diagnostic == null) "Ответ или уточнение: ${plan.reply}" else "Нет исполнимого плана."
   "route" -> "Подготовить маршрут до «${plan.value}»"
   "taxi" -> "Подготовить адрес поездки без заказа"
   "telegram_draft" -> "Подготовить черновик без отправки"
   "vpn_enable" -> "Локально проверить и попробовать включить VPN"
   "vpn_disable" -> "Локально проверить и попробовать выключить VPN"
   "vpn_legacy" -> "Старый Worker: проверить явную команду VPN локально"
   "read_screen" -> "Прочитать экран локально"
   else -> "Получен план «${plan.action}»"
  }
  return listOfNotNull(status, codes[plan.diagnostic]).joinToString("\n")
 }
}
