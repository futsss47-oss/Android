package com.example.aiphoneassistant

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentResolver
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.UUID
import kotlin.concurrent.thread

/** Pixels never travel in an intent or a saved-state bundle. Each ticket can be taken once. */
internal object VisionCapture {
 data class Pending(val ticket:String,val jpeg:ByteArray,val expires:Long,val review:AgentReview?)
 private var pending:Pending?=null
 private val handler=Handler(Looper.getMainLooper())
 private val expiry=Runnable{clear()}
 fun clear(){ handler.removeCallbacks(expiry); val old=pending; pending=null; old?.jpeg?.fill(0); old?.review?.deliver(null) }
 fun take(ticket:String?):Pending? {
  val p=pending?:return null
  if(SystemClock.elapsedRealtime()>=p.expires){clear();return null}
  if(p.ticket!=ticket)return null
  handler.removeCallbacks(expiry);pending=null;return p
 }
 fun request(service:PhoneAccessibilityService,expected:LocalScreenStamp?,current:()->Boolean,review:AgentReview?=null,done:(String)->Unit){
  val initial=LocalScreenState.capture(service)
  if(initial==null || expected!=initial.stamp || initial.privateText || initial.adOrModal || initial.actionSensitive ||
   DropdownCommand.blockedPackage(initial.stamp.window.packageName) || initial.stamp.window.packageName==service.packageName){
   done("Снимок недоступен: окно сменилось или содержит чувствительные элементы. Ничего не отправлено.");return
  }
  ScreenOcr.capture(service,initial.stamp.window.windowId,current,work={image->review?.remember(image);encodePreview(image)},failed={
   done("Android не предоставил снимок этого окна. Ничего не отправлено.")
  },done={bytes->
   val fresh=LocalScreenState.capture(service)
   if(!current()||fresh==null||!LocalScreenState.sameActionable(initial,fresh)){
    bytes.fill(0);done("Экран изменился. Ничего не отправлено.");return@capture
   }
   clear()
   val ticket=UUID.randomUUID().toString()
   pending=Pending(ticket,bytes,SystemClock.elapsedRealtime()+60_000,review);review?.onCancel={if(pending?.ticket==ticket) clear()};handler.postDelayed(expiry,60_000)
   try{service.startActivity(Intent(service,VisionReviewActivity::class.java).putExtra("frame_ticket",ticket)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or (if(review!=null) Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS else 0)))
    if(review==null) done("Снимок подготовлен на телефоне. Проверь его перед отправкой.")
   }catch(_:Exception){clear();done("Не удалось открыть просмотр. Ничего не отправлено.")}
  })
 }
}

private fun encodePreview(image:Bitmap):ByteArray {
 val scale=minOf(1f,1280f/maxOf(image.width,image.height))
 val scaled=if(scale<1f)Bitmap.createScaledBitmap(image,(image.width*scale).toInt().coerceAtLeast(1),
  (image.height*scale).toInt().coerceAtLeast(1),true) else image
 return try{ByteArrayOutputStream().use{out->check(scaled.compress(Bitmap.CompressFormat.JPEG,82,out))
  check(out.size() in 1..1_000_000);out.toByteArray()}}
 finally{if(scaled!==image)scaled.recycle()}
}

/** Only an image explicitly selected with the system picker. Re-encoding removes EXIF and other metadata. */
private fun readSelected(resolver:ContentResolver,uri:Uri):ByteArray {
 require(uri.scheme=="content")
 val raw=resolver.openInputStream(uri)?.use { input ->
  ByteArrayOutputStream().use { out ->
   val block=ByteArray(16_384)
   while(true){val n=input.read(block);if(n<0)break;require(n>0&&out.size()+n<=12_000_000);out.write(block,0,n)}
   out.toByteArray()
  }
 }?:error("image")
 try {
  val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
  BitmapFactory.decodeByteArray(raw,0,raw.size,opts)
  require(opts.outMimeType in setOf("image/jpeg","image/png","image/webp")&&
   opts.outWidth in 1..12000 && opts.outHeight in 1..12000 && opts.outWidth.toLong()*opts.outHeight<=40_000_000L)
  var sample=1
  while(maxOf(opts.outWidth,opts.outHeight)/sample>2400)sample*=2
  val img=BitmapFactory.decodeByteArray(raw,0,raw.size,BitmapFactory.Options().apply{inSampleSize=sample})?:error("decode")
  return try{encodePreview(img)}finally{img.recycle()}
 } finally {raw.fill(0)}
}

class VisionReviewActivity:Activity(){
 private lateinit var root:LinearLayout
 private lateinit var scroll:ScrollView
 private lateinit var status:TextView
 private var bytes:ByteArray?=null
 private var bitmap:Bitmap?=null
 private var preview:ImageView?=null
 private var keyField:EditText?=null
 private var dialog:AlertDialog?=null
 private var client:ScreenVisionClient?=null
 private var agent:AgentReview?=null
 private var generation=0
 private var resumed=false
 private var waitingForPick=false
 private fun dp(v:Int)=(resources.displayMetrics.density*v+0.5f).toInt()
 private fun label(v:String,size:Float=16f)=TextView(this).apply{
  text=v;textSize=size;setPadding(0,dp(6),0,dp(6));root.addView(this)
 }
 private fun button(v:String,act:()->Unit)=Button(this).apply{text=v;isAllCaps=false;setOnClickListener{act()};root.addView(this)}
 private fun field(h:String,value:String,limit:Int,type:Int)=EditText(this).apply{
  hint=h;inputType=type;setSingleLine();isSaveEnabled=false;importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
  imeOptions=imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
  filters=arrayOf(InputFilter.LengthFilter(limit));setText(value);root.addView(this)
 }
 override fun onCreate(state:Bundle?){
  super.onCreate(state);window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(16),dp(18),dp(32));isFocusableInTouchMode=true}
  scroll=ScrollView(this).apply{addView(root)};setContentView(scroll)
  val ticket=intent.getStringExtra("frame_ticket");intent.removeExtra("frame_ticket")
  val frame=VisionCapture.take(ticket)
  if(frame!=null && state==null && frame.review?.active()!=false){
   agent=frame.review
   agent?.onCancel={discard();finish()}
   review(frame.jpeg)
  } else {
   frame?.review?.deliver(null);frame?.jpeg?.fill(0);home(if(ticket!=null||state!=null)"Предыдущий кадр закрыт. Чтобы продолжить, выбери снимок заново." else "")
  }
 }
 private fun home(notice:String) {
  root.removeAllViews()
  label("Анализ экрана",24f)
  label("Текущий экран",18f)
  label("В голосовом диалоге открой нужное приложение и скажи «Проанализируй экран через нейросеть». На Android 14 и новее помощник откроет просмотр одного окна. Закрытые и защищённые окна пропускаются.")
  label("Уже есть скриншот?",18f)
  label("Выбери одно изображение на телефоне. Сначала увидишь точную копию для анализа. Выбор изображения ничего не отправляет.")
  status=label(notice)
  button("Выбрать снимок"){pick()}
  button("Закрыть"){finish()}
 }
 private fun pick(){
  if(waitingForPick||!resumed)return
  val action=if(Build.VERSION.SDK_INT>=33)android.provider.MediaStore.ACTION_PICK_IMAGES else Intent.ACTION_OPEN_DOCUMENT
  val i=Intent(action).setType("image/*")
  if(action==Intent.ACTION_OPEN_DOCUMENT)i.addCategory(Intent.CATEGORY_OPENABLE)
  generation++ // Invalidate a prior import still decoding before another selection.
  waitingForPick=true
  try{startActivityForResult(i,42)}catch(_:Exception){waitingForPick=false;status.text="Системный выбор изображения недоступен."}
 }
 override fun onActivityResult(code:Int,result:Int,data:Intent?){
  super.onActivityResult(code,result,data)
  if(code!=42||!waitingForPick)return
  waitingForPick=false
  val uri=data?.data
  if(result!=RESULT_OK||uri==null){status.text="Изображение не выбрано.";return}
  val run=++generation
  status.text="Готовлю снимок на телефоне…"
  thread(name="vision-local-import"){
   val jpeg=runCatching{readSelected(contentResolver,uri)}.getOrNull()
   runOnUiThread{
    if(isFinishing||isDestroyed||generation!=run)jpeg?.fill(0)
    else if(jpeg==null)status.text="Не удалось прочитать изображение. Выбери JPEG, PNG или WebP размером до 12 МБ."
    else review(jpeg)
   }
  }
 }
 private fun review(jpeg:ByteArray){
  releaseImage()
  val decoded=BitmapFactory.decodeByteArray(jpeg,0,jpeg.size)
  if(decoded==null){jpeg.fill(0);home("Не удалось открыть снимок.");return}
  bytes=jpeg;bitmap=decoded
  root.removeAllViews()
  label("Проверь снимок",24f)
  label("Это изображение целиком получит выбранная модель. Не отправляй личные, медицинские и банковские данные или коды.")
  preview=ImageView(this).apply{setImageBitmap(decoded);adjustViewBounds=true
   contentDescription="Изображение для разовой отправки";tag="vision_preview";root.addView(this)}
  label("Вопрос к изображению",18f)
  val prompts=listOf("Обзор" to "Что показано на экране? Опиши содержимое и отметь, что плохо различимо.",
   "Карточки товаров" to "Сопоставь видимые названия товаров, цены и рейтинги. Не угадывай скрытые данные.",
   "Таблица или график" to "Прочитай видимые заголовки, значения и единицы измерения. Что можно сравнить?",
   "Ошибка на экране" to "Какое сообщение об ошибке видно? Отдели точный текст от возможных причин.",
   "Значки и элементы" to "Объясни видимые значки и элементы интерфейса. Пометь неоднозначные.")
  var loaded=0
  val presets=Spinner(this).also{root.addView(it)}
  presets.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,prompts.map{it.first})
  val input=field("Что разобрать на экране?",prompts.first().second,500,InputType.TYPE_CLASS_TEXT)
  presets.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(parent:AdapterView<*>?)=Unit
   override fun onItemSelected(parent:AdapterView<*>?,view:View?,pos:Int,id:Long){
    if(loaded!=pos){loaded=pos;input.setText(prompts[pos].second)}
   }
  }
  agent?.let {
   presets.visibility=View.GONE
   input.setText(it.question)
   input.isEnabled=false
   input.setSingleLine(false)
   input.setTextColor(android.graphics.Color.DKGRAY)
  }
  label("Модель с поддержкой изображений",18f)
  if(agent!=null) label("Mistral или выбранная модель предложит номер элемента. Помощник перепроверит экран и продолжит задачу. Для кнопки без подписи потребуется твой выбор.")
  else label("Mistral работает через прокси помощника. Можно выбрать свой API chat/completions. Ответ будет только показан, без нажатий и выполнения команд.")
  val prefs=getSharedPreferences("vision_provider",MODE_PRIVATE)
  val useProxy=CheckBox(this).apply {
   text="Mistral Small 3.1 через Cloudflare Workers AI · использовать токен помощника"
   tag="vision_proxy"
   isChecked=proxyReady() || prefs.getString("url","").isNullOrBlank()
   root.addView(this)
  }
  val url=field("HTTPS endpoint",prefs.getString("url","").orEmpty(),2048,InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
  val model=field("Название модели",prefs.getString("model","").orEmpty(),100,InputType.TYPE_CLASS_TEXT)
  val token=field("Ключ провайдера (не сохраняется)","",4096,InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
  keyField=token
  fun showProvider(){
   listOf(url,model,token).forEach { it.visibility=if(useProxy.isChecked)View.GONE else View.VISIBLE }
   if(useProxy.isChecked)token.text.clear()
  }
  useProxy.setOnCheckedChangeListener { _,_->showProvider() }
  showProvider()
  val send=button("Проверить отправку"){confirm(url,model,token,input,useProxy.isChecked)}
  send.tag="vision_send";input.tag="vision_question";url.tag="vision_endpoint";model.tag="vision_model";token.tag="vision_key"
  status=label("Ничего не отправлено.")
  button("Отменить и закрыть"){finish()}
  root.requestFocus();scroll.post{scroll.scrollTo(0,0)}
 }
 private val visionBase="https://ai-phone-assistant.futsss47.workers.dev"
 private fun proxyToken():String {
  val config=getSharedPreferences("ai_proxy",MODE_PRIVATE)
  if(!config.getString("url","").orEmpty().trim().trimEnd('/').equals(visionBase,true))return ""
  return config.getString("token","").orEmpty().trim()
 }
 private fun proxyReady()=proxyToken().isNotBlank()
 private fun confirm(url:EditText,model:EditText,token:EditText,question:EditText,useProxy:Boolean){
  if(!resumed||bytes==null||client!=null||dialog!=null||agent?.active()==false)return
  val ep=if(useProxy)URI("$visionBase/vision") else runCatching{URI(url.text.toString().trim())}.getOrNull()
  val m=if(useProxy)"@cf/mistralai/mistral-small-3.1-24b-instruct" else model.text.toString().trim()
  val key=if(useProxy)proxyToken() else token.text.toString().trim()
  val q=question.text.toString().trim()
  if(useProxy&&key.isBlank()){
   status.text="Укажи адрес $visionBase и токен в настройках прокси помощника или выбери свой API."
   return
  }
  if(ep==null||ep.scheme!="https"||ep.host.isNullOrBlank()||ep.rawUserInfo!=null||ep.rawFragment!=null||ep.rawQuery!=null||
    m.isBlank()||key.isBlank()||q.isBlank()||key.any{it<' '||it=='\u007f'}){
   status.text="Укажи HTTPS endpoint без параметров и логина, модель, ключ и вопрос.";return
  }
  val run=generation
  dialog=AlertDialog.Builder(this).setTitle("Отправить один снимок?")
   .setMessage("Получатель: ${ep.toASCIIString()}\nМодель: $m\nВопрос: $q\n\nБудут переданы показанное изображение и этот вопрос, а ключ будет использован для авторизации. Провайдер может взимать плату.")
   .setNegativeButton("Не отправлять",null).setPositiveButton("Отправить один раз"){_,_->
    if(resumed&&!isFinishing&&generation==run&&client==null && (!useProxy||key==proxyToken()) && agent?.active()!=false && (agent==null || agent?.question==q)){
     val payload=bytes?:return@setPositiveButton
     bytes=null;token.text.clear();root.findViewWithTag<Button>("vision_send").isEnabled=false
     val call=ScreenVisionClient();client=call
     // Never save keys/questions/images or endpoints that might contain credentials in a custom path.
     if(ep.path in setOf("/chat/completions","/v1/chat/completions")){
      getSharedPreferences("vision_provider",MODE_PRIVATE).edit().putString("url",ep.toString()).putString("model",m).apply()
     }
     status.text="Ожидаю ответ от ${ep.host}…"
     thread(name="vision-reviewed-request"){
      var report:ScreenVisionReport?=null
      val result=try{true to call.analyze(ep,m,key,q,payload).also{report=it}.render()}
      catch(e:ScreenVisionException){false to (e.message ?: "Не удалось получить анализ.")}
      catch(_:Exception){false to "Ошибка соединения. Проверь адрес и модель."}finally{payload.fill(0)}
      runOnUiThread{
       if(client===call&&!isFinishing&&!isDestroyed&&generation==run){
        client=null
        val link=agent
        if(link!=null){
         val selected=report?.let(link::decode)
         if(selected==null){
          status.text=if(result.first)"Нет однозначной подсказки. Действия остановлены." else result.second
          link.deliver(null)
          releaseImage()
          return@runOnUiThread
         }
         fun resumeTask(){
          if(!resumed || !link.active() || isFinishing) return
          link.deliver(selected)
          finish()
         }
         if(!resumed){link.deliver(null);finish();return@runOnUiThread}
         if(!link.needsReview(selected)){resumeTask();return@runOnUiThread}
         val image=bitmap ?: return@runOnUiThread
         val r=android.graphics.Rect(link.slots[selected.index])
         r.offset(-link.frame.left,-link.frame.top)
         val x=image.width.toFloat()/link.frame.width()
         val y=image.height.toFloat()/link.frame.height()
         val marked=image.copy(Bitmap.Config.ARGB_8888,true)
         android.graphics.Canvas(marked).drawRect(r.left*x,r.top*y,r.right*x,r.bottom*y,android.graphics.Paint().apply{
          style=android.graphics.Paint.Style.STROKE;color=android.graphics.Color.RED;strokeWidth=5f
         })
         preview?.setImageBitmap(marked)
         bitmap=marked;image.recycle()
         root.removeAllViews()
         label("Проверь выделенную кнопку",22f)
         label("Модель выбрала выделенную область. Назначение элемента не подтверждено. Если не уверен, отмени действие.")
         button("Нажать выделенную кнопку и продолжить"){resumeTask()}
         button("Отменить"){finish()}
         root.addView(preview)
         scroll.scrollTo(0,0)
         return@runOnUiThread
        }
        releaseImage();root.removeAllViews();label("Анализ экрана",24f)
        if(result.first){label("Ответ модели · ${ep.host}",18f);label(result.second)} else {
         label(result.second + " Автоповтора нет.")
        }
        button("Закрыть"){finish()};scroll.post{scroll.scrollTo(0,0)}
       }
      }
     }
    }
   }.create().also { dlg -> dlg.setOnDismissListener{dialog=null};dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE);dlg.show() }
 }
 private fun releaseImage(){preview?.setImageDrawable(null);preview=null;bitmap?.recycle();bitmap=null;bytes?.fill(0);bytes=null}
 private fun discard(){
  agent?.deliver(null);agent=null
  ++generation;dialog?.dismiss();dialog=null;client?.cancel();client=null;keyField?.text?.clear();keyField=null;releaseImage()
 }
 override fun onResume(){super.onResume();resumed=true}
 override fun onPause(){resumed=false;super.onPause()}
 override fun onStop(){super.onStop();if(!waitingForPick){discard();if(!isFinishing)home("Просмотр закрыт. Для нового запроса снова выбери изображение.")}}
 override fun onDestroy(){discard();super.onDestroy()}
}
