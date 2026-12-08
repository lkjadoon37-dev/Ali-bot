package com.priceaction.ai
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.priceaction.ai.capture.ScreenCaptureService
class MainActivity:ComponentActivity(){
 private lateinit var status:TextView;private lateinit var signal:TextView;private lateinit var details:TextView;private lateinit var performance:TextView;private val handler=Handler(Looper.getMainLooper())
 private val launcher=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){r->
  if(r.resultCode==Activity.RESULT_OK&&r.data!=null){val i=Intent(this,ScreenCaptureService::class.java).apply{putExtra("resultCode",r.resultCode);putExtra("resultData",r.data)};if(Build.VERSION.SDK_INT>=26)startForegroundService(i)else startService(i);status.text="Capture allowed. Keep M1 chart visible."}else status.text="Screen capture permission denied."
 }
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState)
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(28,36,28,24)}
  root.addView(TextView(this).apply{text="PRICE ACTION AI";textSize=25f})
  root.addView(TextView(this).apply{text="M1 • Candle Reaction • Round Numbers • One-Sided Momentum";textSize=13f})
  status=TextView(this).apply{text="Screen scanner not connected";textSize=16f;setPadding(0,28,0,18)};root.addView(status)
  root.addView(Button(this).apply{text="START SCREEN SCAN";setOnClickListener{
   if(Build.VERSION.SDK_INT>=23&&!Settings.canDrawOverlays(this@MainActivity)){
    status.text="Allow Display over other apps, then press START SCREEN SCAN again."
    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:$packageName")))
   }else{
    val m=getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    launcher.launch(m.createScreenCaptureIntent())
   }
  }})
  root.addView(Button(this).apply{text="STOP SCAN";setOnClickListener{stopService(Intent(this@MainActivity,ScreenCaptureService::class.java));getSharedPreferences("price_action",MODE_PRIVATE).edit().putBoolean("screenConnected",false).putString("direction","WAIT").apply();status.text="Scanner stopped"}})
  root.addView(Button(this).apply{text="RE-ANALYZE AFTER PAIR / ZOOM CHANGE";setOnClickListener{getSharedPreferences("price_action",MODE_PRIVATE).edit().putBoolean("forceFullAnalysis",true).apply();status.text="Full chart analysis requested. Keep the Quotex chart visible."}})
  root.addView(TextView(this).apply{text="\nROUND NUMBER CALIBRATION";textSize=16f})
  val topInput=EditText(this).apply{hint="Chart top price (visible top scale)";inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL}
  val bottomInput=EditText(this).apply{hint="Chart bottom price (visible bottom scale)";inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL}
  val stepInput=EditText(this).apply{hint="Round-number step (e.g. 0.005)";setText("0.005");inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL}
  root.addView(topInput);root.addView(bottomInput);root.addView(stepInput)
  root.addView(Button(this).apply{text="SAVE PRICE SCALE";setOnClickListener{
   val top=topInput.text.toString().toDoubleOrNull();val bottom=bottomInput.text.toString().toDoubleOrNull();val step=stepInput.text.toString().toDoubleOrNull()
   if(top!=null&&bottom!=null&&step!=null&&top>bottom&&bottom>0&&step>0){
    getSharedPreferences("price_action",MODE_PRIVATE).edit().putString("calibration_top",top.toString()).putString("calibration_bottom",bottom.toString()).putString("calibration_step",step.toString()).putBoolean("manual_calibration_enabled",true).putBoolean("forceFullAnalysis",true).apply()
    status.text="Manual price scale saved. Full analysis requested."
   }else status.text="Invalid scale: top must be greater than bottom, both positive."
  }})
  signal=TextView(this).apply{text="WAIT";textSize=38f;setPadding(0,28,0,8)};root.addView(signal)
  details=TextView(this).apply{textSize=15f;text="No closed-candle signal yet."};root.addView(details);performance=TextView(this).apply{textSize=14f;setPadding(0,18,0,18);text="PERFORMANCE DASHBOARD\nWaiting for resolved signals."};root.addView(performance)
  root.addView(TextView(this).apply{text="\nSIGNAL FLOW: M1 candle close → automatic chart screenshot → OCR, candle and market-structure analysis → final CALL / PUT / NO TRADE. No new signal is generated mid-candle. Intrabar S/R breaks are held for the next M1 close. Signals are rule-based estimates, not guaranteed outcomes.";textSize=12f})
  setContentView(ScrollView(this).apply{addView(root)});handler.post(poll)
 }
 private val poll = object : Runnable {
  override fun run() {
   val p = getSharedPreferences("price_action", MODE_PRIVATE)
   val wins = p.getInt("wins", 0)
   val losses = p.getInt("losses", 0)
   val draws = p.getInt("draws", 0)
   val decisive = wins + losses
   val winRate = if (decisive > 0) wins * 100 / decisive else 0
   val streak = when {
    p.getInt("winStreak", 0) > 0 -> "WIN x" + p.getInt("winStreak", 0)
    p.getInt("lossStreak", 0) > 0 -> "LOSS x" + p.getInt("lossStreak", 0)
    else -> "—"
   }
   performance.text = buildString {
    appendLine("PERFORMANCE DASHBOARD")
    appendLine("Resolved: ${wins + losses + draws} • WIN $wins • LOSS $losses • DRAW $draws")
    appendLine("Win rate: $winRate% • Target: 70% • Current streak: $streak")
    appendLine("Best streaks: WIN x${p.getInt("bestWinStreak", 0)} / LOSS x${p.getInt("bestLossStreak", 0)} • Missed: ${p.getInt("missedSignals", 0)}")
    appendLine("Last: ${p.getString("lastOutcomeDetails", "No resolved signal yet.")}")
    appendLine("Recent results:")
    append(p.getString("recentResults", "No completed results yet."))
   }
   if (p.getBoolean("screenConnected", false)) {
    val d = p.getString("signalOutput", p.getString("direction", "WAIT")) ?: "NO TRADE"
    signal.text = d + if (d == "NO TRADE" || d == "WAIT") "" else "  " + p.getInt("confidence", 0) + "%"
    status.text = "Scanner connected • candles detected: " + p.getInt("detectedCandles", 0)
    details.text = "Workflow: " + p.getString("analysisStage", "WAITING FOR M1 CLOSE") +
     "\nSwing highs: " + p.getString("swingHighs", "—") +
     "\nSwing lows: " + p.getString("swingLows", "—") +
     "\nExtreme swing high: " + p.getString("extremeSwingHigh", "—") +
     "\nExtreme swing low: " + p.getString("extremeSwingLow", "—") +
     "\nStructure: " + p.getString("swingStructureSummary", "Waiting for closed-candle structure") +
     "\nFVG zones: " + p.getInt("fvgZones", 0) + " • Order blocks: " + p.getInt("orderBlockZones", 0) +
     "\nSmart money: " + p.getString("smartMoneySummary", "Waiting for FVG / OB scan") +
     "\nCandle: " + p.getString("candleType", "WAITING") +
     "\nDetected candles: " + p.getInt("detectedCandles", 0) + " • closed: " + p.getInt("closedCandles", 0) +
     "\nPrice calibration: " + p.getString("calibration_status", "WAITING") + " • OCR labels: " + p.getInt("calibration_labels_detected", 0) +
     "\nScanner diagnostics: " + p.getString("scannerDiagnostics", "Waiting for first frame") +
     "\nLive price: " + p.getString("livePrice", "Detecting marker…") +
     "\nEstimated buying pressure: " + p.getInt("buy", 0) + "%" +
     "\nEstimated selling pressure: " + p.getInt("sell", 0) + "%" +
     "\nSupport: " + p.getString("supportLevel", "—") + " • strength " + p.getInt("supportStrength", 0) + "/100 • tests " + p.getInt("supportTouches", 0) +
     "\nResistance: " + p.getString("resistanceLevel", "—") + " • strength " + p.getInt("resistanceStrength", 0) + "/100 • tests " + p.getInt("resistanceTouches", 0) +
     "\nLEVEL WARNING: " + p.getString("levelWarning", "Waiting for level scan") +
     "\nConfidence is a rule-strength score, NOT a measured win probability." +
     "\nRound-number event: " + p.getString("roundNumberEvent", "NOT CALIBRATED") +
     "\nSIGNAL BASIS: " + p.getString("signalBasis", "No signal basis yet") +
     "\nReasons: " + p.getString("reasons", "Waiting for minute boundary")
   }
   handler.postDelayed(this, 500L)
  }
 }
 override fun onDestroy(){handler.removeCallbacks(poll);super.onDestroy()}
}

// Scanner diagnostics are displayed from the live screen sampler for field testing.
