// Cloudflare Worker. Set DEEPSEEK_API_KEY and ASSISTANT_ACCESS_TOKEN as Worker secrets.
// Never place the DeepSeek API key in an APK, repository or URL.
export default {
 async fetch(request, env) {
  if (request.method !== "POST" || new URL(request.url).pathname !== "/command") return new Response("Not found", {status:404});
  if (!env.DEEPSEEK_API_KEY || !env.ASSISTANT_ACCESS_TOKEN) return new Response("Server not configured", {status:503});
  const auth = request.headers.get("Authorization") || "";
  if (auth !== "Bearer " + env.ASSISTANT_ACCESS_TOKEN) return new Response("Unauthorized", {status:401});
  const maxBytes = 20 * 1024;
  if (Number(request.headers.get("content-length") || 0) > maxBytes) return new Response("Too large", {status:413});
  let input;
  try {
   const reader = request.body.getReader();
   const decoder = new TextDecoder();
   let size = 0;
   let body = "";
   while (true) {
    const {value, done} = await reader.read();
    if (done) break;
    size += value.byteLength;
    if (size > maxBytes) { await reader.cancel(); return new Response("Too large", {status:413}); }
    body += decoder.decode(value, {stream:true});
   }
   input = JSON.parse(body + decoder.decode());
  } catch { return new Response("Invalid JSON", {status:400}); }
  if (typeof input?.command !== "string" || !input.command.trim() || input.command.length > 500) return new Response("Invalid command", {status:400});
  const dialogue = input.history !== undefined;
  if (dialogue && (!Array.isArray(input.history) || input.history.length > 8 ||
   input.history.some(turn => !turn || !["user","assistant"].includes(turn.role) ||
    typeof turn.content !== "string" || turn.content.length > 500))) {
   return new Response("Invalid conversation history", {status:400});
  }
  const allowed = ["open_app","open_maps","open_2gis","settings","back","home","scroll_down","scroll_up","unknown"];
  if (dialogue) allowed.push("reply", "telegram_draft");
  const actions = allowed.join(", ");
  const system = 'Interpret a Russian phone command. Return only JSON with string fields action, argument, reply. Allowed actions: ' + actions +
   '. For open_app use the app name as the argument. For settings use general, bluetooth, or wifi. For maps use a place name or search text. ' +
   'Use an action only when the latest user utterance explicitly requests it in context. Never claim an action has already been executed.' +
   (dialogue ? ' For conversation or a follow-up question, use reply with the Russian answer in reply. ' +
    'For Telegram messages use telegram_draft, the provided recipient nickname or explicit @username in argument, and only the message text in reply. ' +
    'Preserve the recipient from the prior draft when editing it. Normalize common Russian recipient forms, e.g. жене to жена. ' +
    'Ask for any missing recipient or text as a reply. Never guess usernames, send messages, or order anything.' :
    ' If the command is unsupported, use unknown. For Telegram, YouTube and 2GIS use telegram, youtube and 2gis.');
  const messages = [
   {role:"system",content:system},
   ...(dialogue ? input.history.map(({role, content}) => ({role, content})) : []),
   {role:"user",content:input.command},
  ];
  let upstream;
  try {
   upstream = await fetch("https://api.deepseek.com/chat/completions", {
    method:"POST",
    headers:{"Authorization":"Bearer "+env.DEEPSEEK_API_KEY,"Content-Type":"application/json"},
    body:JSON.stringify({model:"deepseek-flash",thinking:{type:"disabled"},max_tokens:dialogue ? 400 : 160,response_format:{type:"json_object"},messages}),
    signal:AbortSignal.timeout(18000)
   });
  } catch (error) {
   console.warn("deepseek_transport_error", {reason: error?.name, dialogue});
   return new Response("AI unavailable", {status:502});
  }
  if (!upstream.ok) {
   console.warn("deepseek_http_error", {status: upstream.status, dialogue});
   return new Response("AI request failed", {status:502});
  }
  try {
   const raw = await upstream.json();
   const choice = raw.choices?.[0];
   const content = choice?.message?.content;
   let obj;
   try { obj = JSON.parse(content); }
   catch { console.warn("deepseek_bad_json", {finish: choice?.finish_reason, dialogue}); }
   const argument = typeof obj?.argument === "string" ? obj.argument.trim() : "";
   const reply = typeof obj?.reply === "string" ? obj.reply.trim() : "";
   const needsArgument = ["open_app","open_maps","open_2gis","settings","telegram_draft"].includes(obj?.action);
   const needsReply = ["reply","telegram_draft"].includes(obj?.action);
   const valid = allowed.includes(obj?.action) && argument.length <= 180 && reply.length <= 500 &&
    (!needsArgument || argument.length > 0) && (!needsReply || reply.length > 0) &&
    (obj.action !== "settings" || ["general","bluetooth","wifi"].includes(argument));
   if (!valid) {
    if (obj) console.warn("deepseek_bad_schema", {finish: choice?.finish_reason, dialogue});
    if (dialogue) return json({action:"reply",argument:"",reply:"Не удалось разобрать ответ. Повтори команду или скажи её иначе."});
    return new Response("Invalid AI response", {status:502});
   }
   return json({action:obj.action,argument,reply});
  } catch {
   console.warn("deepseek_bad_envelope", {dialogue});
   return new Response("Invalid AI response", {status:502});
  }
 }
};

function json(value) {
 return new Response(JSON.stringify(value), {headers:{"Content-Type":"application/json","Cache-Control":"no-store"}});
}
