package com.turbomouse.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.*
import android.media.*
import android.media.projection.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.provider.Settings
import android.view.*
import android.webkit.*
import android.widget.*
import org.json.*
import rikka.shizuku.Shizuku
import java.io.*
import kotlin.math.*

object RootHelper {
    @Volatile var hasRootCache: Boolean? = null
    fun isRooted(force: Boolean = false): Boolean {
        if (!force && hasRootCache != null) return hasRootCache!!
        val ok = try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor() == 0 && out.contains("uid=0")
        } catch (_: Throwable) { false }
        hasRootCache = ok
        return ok
    }
    fun exec(cmd: String): Pair<Boolean, String> = try {
        val p = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
        val out = p.inputStream.bufferedReader().readText().trim()
        val err = p.errorStream.bufferedReader().readText().trim()
        if (p.waitFor() == 0) true to out else false to err
    } catch (e: Throwable) { false to (e.message ?: "Erro Root") }
}

class ShellService : IShellService.Stub() {
    override fun exec(cmd: String): String = try {
        val p = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
        val out = p.inputStream.bufferedReader().readText().trim()
        val err = p.errorStream.bufferedReader().readText().trim()
        if (p.waitFor() == 0) "OK:$out" else "ERR:$err"
    } catch (e: Exception) { "ERR:${e.message}" }
    override fun destroy() { System.exit(0) }
}

object ShizukuHelper {
    @Volatile private var shellService: IShellService? = null
    private var bound = false
    fun isAvailable(): Boolean = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
    fun hasPermission(): Boolean = try { isAvailable() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
    fun requestPermission(code: Int = 1001) { try { if (isAvailable() && !hasPermission()) Shizuku.requestPermission(code) } catch (_: Throwable) {} }

    fun execPrivileged(ctx: Context, cmd: String, onDone: (Boolean, String) -> Unit) {
        if (RootHelper.isRooted()) { Thread { val (ok, res) = RootHelper.exec(cmd); onDone(ok, res) }.start(); return }
        if (!hasPermission()) { onDone(false, "Ative o Shizuku ou Root"); return }
        val s = shellService
        if (s != null && bound) {
            Thread { val r = try { s.exec(cmd) } catch (e: Exception) { "ERR:${e.message}" }; onDone(r.startsWith("OK:"), r) }.start()
            return
        }
        try {
            val args = Shizuku.UserServiceArgs(ComponentName(ctx, ShellService::class.java)).daemon(false).processNameSuffix("shell").version(1)
            Shizuku.bindUserService(args, object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    val iface = IShellService.Stub.asInterface(service)
                    shellService = iface; bound = true
                    Thread { val r = try { iface.exec(cmd) } catch (e: Exception) { "ERR:${e.message}" }; onDone(r.startsWith("OK:"), r) }.start()
                }
                override fun onServiceDisconnected(name: ComponentName?) { shellService = null; bound = false }
            })
        } catch (e: Throwable) { onDone(false, "ERR:${e.message}") }
    }
}

object GameOptimizer {
    private val alwaysKeep = setOf(
        "com.ggmouse.pro3", "moe.shizuku.privileged.api",
        "com.android.systemui", "com.google.android.inputmethod.latin"
    )
    data class OptResult(val freedMb: Int, val killedCount: Int, val cacheCleaned: Boolean, val appliedFps: Int, val privMode: String)

    fun optimizeForGame(ctx: Context, targetPkg: String, maxHz: Int, capFps: Int): OptResult {
        val prefs = ctx.getSharedPreferences("tm_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("active_pkg", targetPkg).putInt("target_fps", capFps).apply()

        val appliedFps = minOf(capFps.coerceAtLeast(60), maxHz.coerceAtLeast(60)).coerceAtMost(90)
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val before = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem
        var count = 0

        @Suppress("DEPRECATION")
        am.runningAppProcesses?.forEach { proc ->
            val pkg = proc.processName.substringBefore(":")
            if (pkg != ctx.packageName && pkg != targetPkg && !alwaysKeep.contains(pkg)) {
                am.killBackgroundProcesses(pkg); count++
            }
        }
        System.gc()
        val after = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem
        val freedMb = ((after - before).coerceAtLeast(0L) / (1024 * 1024)).toInt()

        val hasRoot = RootHelper.isRooted(); val hasShi = ShizukuHelper.hasPermission()
        val privMode = when { hasRoot -> "Root"; hasShi -> "Shizuku"; else -> "Padrão" }

        if (hasRoot || hasShi) {
            val safePkg = targetPkg.replace(Regex("[^a-zA-Z0-9._]"), "")
            val cmd = buildString {
                append("pm trim-caches 2000M 2>/dev/null; ")
                append("settings put global window_animation_scale 0; ")
                append("settings put global transition_animation_scale 0; ")
                append("settings put global animator_duration_scale 0; ")
                append("settings put system peak_refresh_rate ${appliedFps}.0; ")
                append("settings put system min_refresh_rate ${appliedFps}.0; ")
                if (safePkg.isNotEmpty()) {
                    append("cmd game mode performance $safePkg 2>/dev/null; ")
                }
                append("am kill-all 2>/dev/null; ")
                if (hasRoot) {
                    if (safePkg.isNotEmpty()) append("rm -rf /data/user/0/$safePkg/cache/* 2>/dev/null; ")
                    append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do echo performance > \"\$f\" 2>/dev/null; done; ")
                    append("sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null; ")
                }
            }
            ShizukuHelper.execPrivileged(ctx, cmd) { _, _ -> }
        }
        return OptResult(freedMb, count, hasRoot || hasShi, appliedFps, privMode)
    }

    fun restoreNormal(ctx: Context, targetPkg: String) {
        val safePkg = targetPkg.replace(Regex("[^a-zA-Z0-9._]"), "")
        val cmd = buildString {
            append("settings put global window_animation_scale 1; ")
            append("settings put global transition_animation_scale 1; ")
            append("settings put global animator_duration_scale 1; ")
            append("settings delete system peak_refresh_rate 2>/dev/null; ")
            append("settings delete system min_refresh_rate 2>/dev/null; ")
            if (safePkg.isNotEmpty()) append("cmd game mode standard $safePkg 2>/dev/null; ")
            append("for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do echo schedutil > \"\$f\" 2>/dev/null; done")
        }
        ShizukuHelper.execPrivileged(ctx, cmd) { _, _ -> }
    }
}

class ProjectionActivity : Activity() {
    private var mode = "REC"
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); mode = intent.getStringExtra("MODE") ?: "REC"
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION") startActivityForResult(mpm.createScreenCaptureIntent(), 505)
    }
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 505 && resultCode == RESULT_OK && data != null) {
            val svc = Intent(this, ScreenRecordService::class.java).apply {
                action = ScreenRecordService.ACTION_START; putExtra("RESULT_CODE", resultCode); putExtra("DATA", data); putExtra("MODE", mode)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc) else startService(svc)
        }
        finish()
    }
}

class ScreenRecordService : Service() {
    companion object { const val ACTION_START = "START"; const val ACTION_STOP = "STOP"; @Volatile var isRecording = false }
    private var mp: MediaProjection? = null; private var vd: VirtualDisplay? = null; private var mr: MediaRecorder? = null; private var ir: ImageReader? = null; private var pfd: ParcelFileDescriptor? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopCapture(); return START_NOT_STICKY }
        val ch = "tm_rec"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(ch, "Captura", NotificationManager.IMPORTANCE_LOW))
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, ch) else @Suppress("DEPRECATION") Notification.Builder(this)
        val n = b.setContentTitle("Turbo Mouse").setContentText("Captura ativa").setSmallIcon(android.R.drawable.ic_menu_camera).build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(102, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(102, n)

        val code = intent?.getIntExtra("RESULT_CODE", -1) ?: -1
        @Suppress("DEPRECATION") val data: Intent? = intent?.getParcelableExtra("DATA")
        val mode = intent?.getStringExtra("MODE") ?: "REC"
        if (code == -1 || data == null) { stopSelf(); return START_NOT_STICKY }
        mp = (getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(code, data)
        mp?.registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopCapture() } }, Handler(Looper.getMainLooper()))
        if (mode == "SHOT") takeShot() else startRec(mode == "CLIP")
        return START_NOT_STICKY
    }

    private fun takeShot() {
        val dm = resources.displayMetrics; val w = dm.widthPixels; val h = dm.heightPixels
        ir = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        vd = mp?.createVirtualDisplay("TMShot", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, ir?.surface, null, null)
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                ir?.acquireLatestImage()?.let { img ->
                    val p = img.planes[0]
                    val bmp = Bitmap.createBitmap(w + (p.rowStride - p.pixelStride * w) / p.pixelStride, h, Bitmap.Config.ARGB_8888)
                    bmp.copyPixelsFromBuffer(p.buffer); val outBmp = Bitmap.createBitmap(bmp, 0, 0, w, h); img.close()
                    val name = "TM_${System.currentTimeMillis()}.png"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val cv = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/png"); put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TurboMouse") }
                        contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)?.let { u -> contentResolver.openOutputStream(u)?.use { outBmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                    } else {
                        FileOutputStream(File(File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), "TurboMouse").apply { mkdirs() }, name)).use { outBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                    Toast.makeText(this@ScreenRecordService, "Captura salva!", Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {} finally { stopCapture() }
        }, 320)
    }

    private fun startRec(isClip: Boolean) {
        val dm = resources.displayMetrics; var w = dm.widthPixels; var h = dm.heightPixels
        if (w > 1080) { h = (1080f * h / w).toInt(); w = 1080 }
        w = (w / 2) * 2; h = (h / 2) * 2
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        val name = (if (isClip) "Clipe_" else "TM_") + System.currentTimeMillis() + ".mp4"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cv = ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME, name); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4"); put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/TurboMouse") }
            pfd = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)?.let { contentResolver.openFileDescriptor(it, "rw") }
        }
        rec.apply {
            setVideoSource(MediaRecorder.VideoSource.SURFACE); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            if (pfd != null) setOutputFile(pfd!!.fileDescriptor)
            else setOutputFile(File(File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "TurboMouse").apply { mkdirs() }, name).absolutePath)
            setVideoSize(w, h); setVideoEncoder(MediaRecorder.VideoEncoder.H264); setVideoEncodingBitRate(8_000_000); setVideoFrameRate(60); prepare()
        }
        mr = rec; vd = mp?.createVirtualDisplay("TMRec", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, rec.surface, null, null)
        rec.start(); isRecording = true
        Toast.makeText(this@ScreenRecordService, if (isClip) "Clipe 30s..." else "Gravando...", Toast.LENGTH_SHORT).show()
        if (isClip) Handler(Looper.getMainLooper()).postDelayed({ if (isRecording) stopCapture() }, 30_000)
    }

    private fun stopCapture() {
        if (isRecording) { try { mr?.stop() } catch (_: Exception) {}; Toast.makeText(this@ScreenRecordService, "Vídeo salvo!", Toast.LENGTH_SHORT).show() }
        isRecording = false
        try { mr?.reset(); mr?.release() } catch (_: Exception) {}
        try { vd?.release(); ir?.close(); mp?.stop(); pfd?.close() } catch (_: Exception) {}
        mr = null; vd = null; ir = null; mp = null; pfd = null
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }
}

class FloatingService : Service() {
    companion object { @Volatile var isRunning = false }
    private lateinit var wm: WindowManager
    private var ball: View? = null; private var panel: View? = null; private var hud: View? = null
    private var tFps: TextView? = null; private var tTmp: TextView? = null; private var tBat: TextView? = null; private var tRam: TextView? = null; private var tHud: TextView? = null
    private var boostOn = false; private var dndOn = false; private var hudOn = false; private var stretchOn = false; private var resOn = false; private var micMuted = false
    private val handler = Handler(Looper.getMainLooper())
    private var frames = 0; private var lastMs = System.currentTimeMillis(); private var fps = 60

    private val cb = object : Choreographer.FrameCallback {
        override fun doFrame(t: Long) {
            frames++; val now = System.currentTimeMillis()
            if (now - lastMs >= 1000) { fps = ((frames * 1000f) / (now - lastMs)).roundToInt(); frames = 0; lastMs = now; refreshStats() }
            if (panel != null || hud != null) Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onCreate() {
        super.onCreate(); isRunning = true
        val ch = "tm_hud"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(ch, "Turbo Mouse HUD", NotificationManager.IMPORTANCE_MIN))
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, ch) else @Suppress("DEPRECATION") Notification.Builder(this)
        val n = b.setContentTitle("Turbo Mouse").setContentText("HUD Focado ativo").setSmallIcon(android.R.drawable.ic_menu_manage).build()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(101, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(101, n)
        } catch (_: Exception) {}
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        showBall()
    }

    override fun onDestroy() {
        isRunning = false; Choreographer.getInstance().removeFrameCallback(cb)
        listOfNotNull(ball, panel, hud).forEach { try { wm.removeView(it) } catch (_: Exception) {} }
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun oType() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun showBall() {
        if (ball != null) return
        val tv = TextView(this).apply {
            text = "TM"; setTextColor(Color.parseColor("#19D3FF")); textSize = 17f; setTypeface(null, Typeface.BOLD_ITALIC); gravity = Gravity.CENTER; width = dp(54); height = dp(54)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#0A1326")); setStroke(dp(2), Color.parseColor("#19D3FF")) }
        }
        val p = WindowManager.LayoutParams(-2, -2, oType(), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = dp(10); y = dp(240) }
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
        tv.setOnTouchListener { _, e ->
            try {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = p.x; sy = p.y; tx = e.rawX; ty = e.rawY; true }
                    MotionEvent.ACTION_MOVE -> { p.x = sx + (e.rawX - tx).toInt(); p.y = sy + (e.rawY - ty).toInt(); wm.updateViewLayout(tv, p); true }
                    MotionEvent.ACTION_UP -> {
                        if (abs(e.rawX - tx) < 12 && abs(e.rawY - ty) < 12) openPanel()
                        else { val sw = resources.displayMetrics.widthPixels; p.x = if (p.x + dp(27) < sw / 2) dp(8) else sw - dp(62); wm.updateViewLayout(tv, p) }
                        true
                    }
                    else -> false
                }
            } catch (_: Exception) { false }
        }
        ball = tv; try { wm.addView(tv, p) } catch (_: Exception) {}
    }

    private fun openPanel() {
        if (panel != null) return
        ball?.visibility = View.GONE
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(16))
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Color.parseColor("#F20B1326")); setStroke(dp(2), Color.parseColor("#19D3FF")) }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(12)) }
        top.addView(TextView(this).apply { text = "TM"; setTextColor(Color.parseColor("#19D3FF")); textSize = 22f; setTypeface(null, Typeface.BOLD_ITALIC); setPadding(0, 0, dp(8), 0) })
        fun col(l: String): TextView {
            val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; g
