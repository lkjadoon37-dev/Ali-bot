package com.priceaction.ai.capture
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.Gravity
import android.widget.TextView
import com.priceaction.ai.analysis.PriceActionEngine
import com.priceaction.ai.analysis.PriceScaleCalibration
class ScreenCaptureService:Service(){
 private var projection:MediaProjection?=null;private var display:VirtualDisplay?=null;private var reader:ImageReader?=null;private var thread:HandlerThread?=null
 private var lastDeviceMinute=-1L;private var hudView:TextView?=null;private val mainHandler=Handler(Looper.getMainLooper());private val sampler=ScreenCandleSampler();private val engine=PriceActionEngine()
 override fun onBind(intent:Intent?):IBinder?=null
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
  getSharedPreferences("price_action",MODE_PRIVATE).edit().putBoolean("screenConnected",false).apply()
  createChannel();startForeground(71,notification("Screen analysis is active"));createHud()
  val code=intent?.getIntExtra("resultCode",0)?:0
  val data:Intent?=if(Build.VERSION.SDK_INT>=33)intent?.getParcelableExtra("resultData",Intent::class.java) else @Suppress("DEPRECATION") intent?.getParcelableExtra("resultData")
  if(code==0||data==null){stopSelf();return START_NOT_STICKY}
  projection=(getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(code,data);startCapture();return START_NOT_STICKY
 }
 private fun startCapture(){
  val metrics=DisplayMetrics();@Suppress("DEPRECATION")(getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
  thread=HandlerThread("price-action-capture").also{it.start()};val handler=Handler(thread!!.looper)
  reader=ImageReader.newInstance(metrics.widthPixels,metrics.heightPixels,PixelFormat.RGBA_8888,2)
  projection?.registerCallback(object:MediaProjection.Callback(){override fun onStop(){stopCapture();stopSelf()}},handler)
  display=projection?.createVirtualDisplay("PriceActionAI",metrics.widthPixels,metrics.heightPixels,metrics.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader!!.surface,null,handler)
  reader?.setOnImageAvailableListener({src->
   val image=src.acquireLatestImage()?:return@setOnImageAvailableListener;var bitmap:Bitmap?=null
   try{
    val plane=image.planes[0];val buffer=plane.buffer;val stride=plane.rowStride;val pixel=plane.pixelStride;val padding=stride-pixel*image.width
    bitmap=Bitmap.createBitmap(image.width+padding/pixel,image.height,Bitmap.Config.ARGB_8888);bitmap.copyPixelsFromBuffer(buffer)
    val chart=Bitmap.createBitmap(bitmap,0,0,image.width,image.height)
    try{
     val candles=sampler.sample(chart);val now=System.currentTimeMillis()/60000L;val prefs=getSharedPreferences("price_action",MODE_PRIVATE)
     prefs.edit().putString("scannerDiagnostics",sampler.diagnostics).putInt("detectedCandles",candles.size).putLong("lastFrameMinute",now).apply()
     if(lastDeviceMinute==-1L)lastDeviceMinute=now else if(now!=lastDeviceMinute){
      if(candles.size>=2){val prefsNow=getSharedPreferences("price_action",MODE_PRIVATE)
       val top=prefsNow.getString("calibration_top","")?.toDoubleOrNull()
       val bottom=prefsNow.getString("calibration_bottom","")?.toDoubleOrNull()
       val step=prefsNow.getString("calibration_step","0.005")?.toDoubleOrNull()?:0.005
       val calibration=if(top!=null&&bottom!=null) PriceScaleCalibration(top,bottom,step).takeIf{it.isValid} else null
       val rawClosed=candles[candles.lastIndex-1]
       val rawHistory=candles.dropLast(2).takeLast(79)
       val closed=if(calibration!=null) calibration.toRealPrice(rawClosed) else rawClosed
       val history=if(calibration!=null) rawHistory.map{calibration.toRealPrice(it)} else rawHistory
       val s=PriceActionEngine(roundStep=calibration?.roundStep?:step).analyze(closed,history,calibration!=null)
       prefs.edit().putString("direction",s.direction.name).putInt("confidence",s.confidence).putString("reasons",s.reasons.joinToString(" • ")).putString("candleType",s.candleType).putString("roundNumberEvent",s.roundNumberEvent).putBoolean("roundNumberActive",calibration!=null).putInt("buy",s.buyingPressure).putInt("sell",s.sellingPressure).putString("supportLevel",s.supportLevel?.toString()?: "").putString("resistanceLevel",s.resistanceLevel?.toString()?: "").putInt("supportStrength",s.supportStrength).putInt("resistanceStrength",s.resistanceStrength).putInt("supportTouches",s.supportTouches).putInt("resistanceTouches",s.resistanceTouches).putString("levelWarning",s.levelWarning).putLong("lastSignalMinute",now).apply()
       updateHud(s.direction.name+"  "+s.confidence+"%  •  "+s.candleType+"  •  "+s.levelWarning)
      }else {prefs.edit().putString("direction","WAIT").putString("reasons","Not enough candles at minute boundary").putLong("lastSignalMinute",now).apply();updateHud("WAIT  •  NOT ENOUGH CANDLES")}
      lastDeviceMinute=now
     }
     prefs.edit().putBoolean("screenConnected",true).putInt("detectedCandles",candles.size).putLong("lastFrameMinute",now).apply()
    }finally{chart.recycle()}
   }catch(e:Throwable){getSharedPreferences("price_action",MODE_PRIVATE).edit().putBoolean("screenConnected",false).putString("scannerDiagnostics","Capture error: ${e.javaClass.simpleName}: ${e.message?: "unknown"}").apply()}
   finally{bitmap?.recycle();image.close()}
  },handler)
 }
 private fun createHud(){
  if(Build.VERSION.SDK_INT<26||!android.provider.Settings.canDrawOverlays(this))return
  mainHandler.post{
   if(hudView!=null)return@post
   val view=TextView(this).apply{setTextColor(Color.WHITE);textSize=12f;gravity=Gravity.CENTER;setPadding(12,6,12,6);text="PRICE ACTION AI • SCANNER ON";background=GradientDrawable().apply{setColor(0xDD17212B.toInt());cornerRadius=18f}}
   val params=WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL;y=0}
   runCatching{(getSystemService(WINDOW_SERVICE) as WindowManager).addView(view,params);hudView=view}
  }
 }
 private fun updateHud(value:String){mainHandler.post{hudView?.text="PRICE ACTION AI  •  "+value}}
 private fun stopCapture(){mainHandler.post{hudView?.let{runCatching{(getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)}};hudView=null};reader?.setOnImageAvailableListener(null,null);display?.release();display=null;reader?.close();reader=null;projection?.stop();projection=null;thread?.quitSafely();thread=null}
 override fun onDestroy(){getSharedPreferences("price_action",MODE_PRIVATE).edit().putBoolean("screenConnected",false).apply();stopCapture();super.onDestroy()}
 private fun createChannel(){if(Build.VERSION.SDK_INT>=26){val c=NotificationChannel("pa_capture","Price Action screen capture",NotificationManager.IMPORTANCE_LOW);(getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(c)}}
 private fun notification(text:String):Notification{val b=if(Build.VERSION.SDK_INT>=26)Notification.Builder(this,"pa_capture")else Notification.Builder(this);return b.setContentTitle("Price Action AI").setContentText(text).setSmallIcon(android.R.drawable.ic_menu_view).build()}
}
