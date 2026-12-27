package com.example.aiphoneassistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

internal object CarMode {
 fun prefs(context:Context)=context.getSharedPreferences("assistant_car",Context.MODE_PRIVATE)
 fun active(context:Context)=prefs(context).getBoolean("enabled",false)&&prefs(context).getBoolean("connected",false)
 val messageApps=mapOf("org.telegram.messenger" to "Telegram","com.whatsapp" to "WhatsApp",
  "com.google.android.apps.messaging" to "Google Messages","com.samsung.android.messaging" to "Samsung Messages")
 private val secret=Regex("""(?:код\s+подтверждения|verification\s+code|одноразов|password|парол|\b\d{4,8}\b|cvv|cvc)""",RegexOption.IGNORE_CASE)
 fun safePreview(value:String)=value.take(220).takeUnless{secret.containsMatchIn(it)}?: "Содержимое скрыто"
 fun mediaKey(raw:String):Int?=when(ScreenCommand.key(raw)){
  "пауза музыки","останови музыку"->KeyEvent.KEYCODE_MEDIA_PAUSE
  "включи музыку","продолжи музыку"->KeyEvent.KEYCODE_MEDIA_PLAY
  "следующая песня","следующий трек"->KeyEvent.KEYCODE_MEDIA_NEXT
  "предыдущая песня","предыдущий трек"->KeyEvent.KEYCODE_MEDIA_PREVIOUS
  else->null
 }
 fun media(context:Context,key:Int):String {
  val audio=context.getSystemService(AudioManager::class.java)?:return "Управление музыкой недоступно"
  if(!audio.isMusicActive && key!=KeyEvent.KEYCODE_MEDIA_PLAY)return "Не вижу активного воспроизведения."
  return runCatching{
   audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,key))
   audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP,key))
   "Передал команду музыкальному плееру."
  }.getOrDefault("Не удалось передать команду плееру.")
 }
 fun clear(context:Context){prefs(context).edit().putBoolean("connected",false).apply();CarNotifications.clear()}
}

/** Bluetooth activation is opt-in. Android background mic restrictions: a notification opens the app,
 * then the user explicitly starts the voice session. We never silently start recording in the background. */
class CarConnectionReceiver:BroadcastReceiver(){
 override fun onReceive(context:Context,intent:Intent){
  if(intent.action !in setOf(BluetoothDevice.ACTION_ACL_CONNECTED,BluetoothDevice.ACTION_ACL_DISCONNECTED,Intent.ACTION_BOOT_COMPLETED))return
  val p=CarMode.prefs(context)
  if(intent.action==Intent.ACTION_BOOT_COMPLETED){CarMode.clear(context);return}
  if(!p.getBoolean("enabled",false))return
  if(Build.VERSION.SDK_INT>=31 && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)return
  @Suppress("DEPRECATION")
  val device=intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)?:return
  val address=runCatching{device.address}.getOrNull()?:return
  if(address!=p.getString("device",null))return
  val connected=intent.action==BluetoothDevice.ACTION_ACL_CONNECTED
  p.edit().putBoolean("connected",connected).apply()
  if(!connected)CarNotifications.clear()
  val manager=context.getSystemService(NotificationManager::class.java)?:return
  if(!connected){manager.cancel(72);return}
  if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return
  manager.createNotificationChannel(NotificationChannel("assistant_car","Автомобильный режим",NotificationManager.IMPORTANCE_LOW))
  val open=PendingIntent.getActivity(context,72,Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
   .putExtra("show_car",true),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  manager.notify(72,Notification.Builder(context,"assistant_car").setSmallIcon(android.R.drawable.ic_btn_speak_now)
   .setContentTitle("Автомобиль подключён").setContentText("Открой помощник и начни голосовой диалог.")
   .setContentIntent(open).setAutoCancel(true).build())
 }
}

internal object CarNotifications {
 private val queue=ArrayDeque<String>()
 @Synchronized fun offer(message:String){if(queue.size>=5)queue.removeFirst();queue.addLast(message)}
 @Synchronized fun take():List<String> = queue.toList().also{queue.clear()}
 @Synchronized fun clear(){queue.clear()}
}
class CarNotificationService:NotificationListenerService(){
 override fun onNotificationPosted(sbn:StatusBarNotification?){
  if(sbn==null || !CarMode.active(this))return
  val p=CarMode.prefs(this)
  if(!p.getBoolean("read_messages",false))return
  val app=CarMode.messageApps[sbn.packageName]?:return
  if(sbn.packageName !in p.getStringSet("allowed_apps",emptySet()).orEmpty())return
  val n=sbn.notification
  if(n.category!=Notification.CATEGORY_MESSAGE || n.flags and Notification.FLAG_GROUP_SUMMARY!=0)return
  val title=CarMode.safePreview(n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty())
  val body=CarMode.safePreview(n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty())
  val includeBody=p.getBoolean("read_body",false)
  val message=listOf(app,title,if(includeBody)body else "").filter(String::isNotBlank).joinToString(". ")
  CarNotifications.offer(message)
  DialogueService.instance?.notifyCarMessage()
 }
 override fun onListenerDisconnected(){CarNotifications.clear()}
}
class CarModeActivity:Activity(){
 private val p by lazy{CarMode.prefs(this)}
 override fun onCreate(state:Bundle?){super.onCreate(state);render()}
 override fun onResume(){super.onResume();render()}
 private fun render(){
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,28,24,24)}
  fun text(v:String,size:Float=16f){root.addView(TextView(this).apply{text=v;textSize=size;setPadding(0,8,0,8)})}
  fun button(v:String,cb:()->Unit){root.addView(Button(this).apply{text=v;isAllCaps=false;setOnClickListener{cb()}})}
  fun toggle(key:String,title:String){root.addView(Switch(this).apply{
   text=title;isChecked=p.getBoolean(key,false)
   setOnCheckedChangeListener{_,checked->p.edit().putBoolean(key,checked).apply()
    if(!checked&&key=="enabled")CarMode.clear(this@CarModeActivity)
    if(!checked&&key=="read_messages")CarNotifications.clear()
   }
  })}
  text("Автомобильный режим",24f)
  text("При подключении выбранного Bluetooth-устройства появится уведомление. Микрофон запускается только после твоего действия.")
  toggle("enabled","Включить автомобильный режим")
  text("Устройство: "+(p.getString("device_name",null)?:"не выбрано"))
  text(if(CarMode.active(this))"Подключение подтверждено" else "Ожидает подключения")
  button("Выбрать Bluetooth автомобиля"){pickDevice()}
  if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
   button("Разрешить уведомления"){requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),74)}
  text("Сообщения: только при активном автомобильном режиме. Содержимое остаётся на телефоне. Коды скрываются.")
  toggle("read_messages","Разрешить озвучивание входящих сообщений")
  toggle("read_body","Озвучивать текст сообщения (учти пассажиров)")
  for((pkg,label) in CarMode.messageApps){
   root.addView(Switch(this).apply{
    text=label;isChecked=pkg in p.getStringSet("allowed_apps",emptySet()).orEmpty()
    setOnCheckedChangeListener{_,checked->
     val set=p.getStringSet("allowed_apps",emptySet()).orEmpty().toMutableSet()
     if(checked)set.add(pkg)else set.remove(pkg)
     p.edit().putStringSet("allowed_apps",set).apply()
    }
   })
  }
  button("Открыть настройки доступа к уведомлениям"){startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
  text("Команды: «Включи музыку», «Пауза музыки», «Следующий трек», «Прочитай сообщения». Маршрут — штатная команда карт.")
  button("Назад"){finish()}
  setContentView(ScrollView(this).apply{addView(root)})
 }
 @Suppress("MissingPermission")
 private fun pickDevice(){
  if(Build.VERSION.SDK_INT>=31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED){
   requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT),73);return
  }
  val devices=runCatching{getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices?.toList().orEmpty()}.getOrDefault(emptyList())
  if(devices.isEmpty()){AlertDialog.Builder(this).setMessage("Сначала подключи Bluetooth автомобиля в настройках Android.").setPositiveButton("ОК",null).show();return}
  AlertDialog.Builder(this).setTitle("Выбери автомобиль").setItems(devices.map{it.name?:it.address}.toTypedArray()){_,i->
   val device=devices[i];CarMode.clear(this)
   p.edit().putString("device",device.address).putString("device_name",device.name?:device.address).apply();render()
  }.setNegativeButton("Отмена",null).show()
 }
 override fun onRequestPermissionsResult(code:Int,permissions:Array<String>,results:IntArray){super.onRequestPermissionsResult(code,permissions,results);if(code==73&&results.firstOrNull()==PackageManager.PERMISSION_GRANTED)pickDevice()else render()}
}
