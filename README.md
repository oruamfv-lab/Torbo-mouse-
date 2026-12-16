name: Gerar APK Turbo Mouse Pro
on: [push, workflow_dispatch]

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: 'temurin'
          java-version: '17'
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.7'

      - name: Gerar Projeto Android Completo
        run: |
          mkdir -p app/src/main/java/com/turbomouse/app app/src/main/aidl/com/turbomouse/app app/src/main/assets

          cat << 'EOF' > settings.gradle.kts
          pluginManagement {
              repositories {
                  google()
                  mavenCentral()
                  gradlePluginPortal()
              }
          }
          dependencyResolutionManagement {
              repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
              repositories {
                  google()
                  mavenCentral()
              }
          }
          rootProject.name = "TurboMouse"
          include(":app")
          EOF

          cat << 'EOF' > build.gradle.kts
          plugins {
              id("com.android.application") version "8.5.0" apply false
              id("org.jetbrains.kotlin.android") version "2.0.21" apply false
          }
          EOF

          cat << 'EOF' > gradle.properties
          org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
          android.useAndroidX=true
          kotlin.code.style=official
          EOF

          cat << 'EOF' > app/build.gradle.kts
          plugins {
              id("com.android.application")
              id("org.jetbrains.kotlin.android")
          }
          android {
              namespace = "com.turbomouse.app"
              compileSdk = 34
              defaultConfig {
                  applicationId = "com.turbomouse.app"
                  minSdk = 23
                  targetSdk = 34
                  versionCode = 2
                  versionName = "2.0"
              }
              buildFeatures {
                  aidl = true
              }
              compileOptions {
                  sourceCompatibility = JavaVersion.VERSION_17
                  targetCompatibility = JavaVersion.VERSION_17
              }
              kotlinOptions {
                  jvmTarget = "17"
              }
          }
          dependencies {
              implementation("dev.rikka.shizuku:api:13.1.5")
              implementation("dev.rikka.shizuku:provider:13.1.5")
              implementation("androidx.annotation:annotation:1.8.0")
          }
          EOF

          cat << 'EOF' > app/src/main/AndroidManifest.xml
          <?xml version="1.0" encoding="utf-8"?>
          <manifest xmlns:android="http://schemas.android.com/apk/res/android"
              xmlns:tools="http://schemas.android.com/tools">

              <uses-permission android:name="android.permission.INTERNET" />
              <uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
              <uses-permission android:name="android.permission.WRITE_SETTINGS"
                  tools:ignore="ProtectedPermissions" />
              <uses-permission android:name="android.permission.WRITE_SECURE_SETTINGS"
                  tools:ignore="ProtectedPermissions" />
              <uses-permission android:name="android.permission.ACCESS_NOTIFICATION_POLICY" />
              <uses-permission android:name="android.permission.KILL_BACKGROUND_PROCESSES" />
              <uses-permission android:name="android.permission.MODIFY_AUDIO_SETTINGS" />
              <uses-permission android:name="android.permission.RECORD_AUDIO" />
              <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
              <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" />
              <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
              <uses-permission android:name="android.permission.QUERY_ALL_PACKAGES"
                  tools:ignore="QueryAllPackagesPermission" />

              <application
                  android:allowBackup="true"
                  android:hardwareAccelerated="true"
                  android:label="Turbo Mouse"
                  android:supportsRtl="true"
                  android:theme="@android:style/Theme.DeviceDefault.NoActionBar">

                  <activity
                      android:name=".MainActivity"
                      android:exported="true"
                      android:launchMode="singleTop"
                      android:configChanges="orientation|screenSize|keyboardHidden">
                      <intent-filter>
                          <action android:name="android.intent.action.MAIN" />
                          <category android:name="android.intent.category.LAUNCHER" />
                      </intent-filter>
                  </activity>

                  <activity
                      android:name=".ProjectionActivity"
                      android:exported="false"
                      android:theme="@android:style/Theme.Translucent.NoTitleBar" />

                  <service
                      android:name=".FloatingService"
                      android:exported="false" />

                  <service
                      android:name=".ScreenRecordService"
                      android:exported="false"
                      android:foregroundServiceType="mediaProjection" />
              </application>
          </manifest>
          EOF

          cat << 'EOF' > app/src/main/aidl/com/turbomouse/app/IShellService.aidl
          package com.turbomouse.app;

          interface IShellService {
              String exec(String cmd);
              void destroy() = 16777114;
          }
          EOF

          cat << 'EOF' > app/src/main/java/com/turbomouse/app/ShellService.kt
          package com.turbomouse.app

          class ShellService : IShellService.Stub() {
              override fun exec(cmd: String): String {
                  return try {
                      val p = Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
                      val out = p.inputStream.bufferedReader().readText().trim()
                      val err = p.errorStream.bufferedReader().readText().trim()
                      val code = p.waitFor()
                      if (code == 0) "OK:$out" else "ERR($code):$err"
                  } catch (e: Exception) {
                      "ERR:${e.message}"
                  }
              }

              override fun destroy() {
                  System.exit(0)
              }
          }
          EOF

          cat << 'EOF' > app/src/main/java/com/turbomouse/app/ShizukuHelper.kt
          package com.turbomouse.app

          import android.content.ComponentName
          import android.content.Context
          import android.content.ServiceConnection
          import android.content.pm.PackageManager
          import android.os.IBinder
          import rikka.shizuku.Shizuku

          object ShizukuHelper {
              @Volatile
              private var shellService: IShellService? = null
              private var bound = false

              fun isAvailable(): Boolean = try {
                  Shizuku.pingBinder()
              } catch (_: Throwable) {
                  false
              }

              fun hasPermission(): Boolean = try {
                  isAvailable() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
              } catch (_: Throwable) {
                  false
              }

              fun requestPermission(code: Int = 1001) {
                  try {
                      if (isAvailable() && !hasPermission()) {
                          Shizuku.requestPermission(code)
                      }
                  } catch (_: Throwable) {
                  }
              }

              fun exec(ctx: Context, cmd: String, onDone: (Boolean, String) -> Unit) {
                  if (!hasPermission()) {
                      onDone(false, "Shizuku não autorizado")
                      return
                  }
                  val s = shellService
                  if (s != null && bound) {
                      Thread {
                          val res = try { s.exec(cmd) } catch (e: Exception) { "ERR:${e.message}" }
                          onDone(res.startsWith("OK:"), res)
                      }.start()
                      return
                  }
                  try {
                      val args = Shizuku.UserServiceArgs(ComponentName(ctx, ShellService::class.java))
                          .daemon(false)
                          .processNameSuffix("shell")
                          .debuggable(false)
                          .version(1)

                      Shizuku.bindUserService(args, object : ServiceConnection {
                          override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                              val iface = IShellService.Stub.asInterface(service)
                              shellService = iface
                              bound = true
                              Thread {
                                  val res = try { iface.exec(cmd) } catch (e: Exception) { "ERR:${e.message}" }
                                  onDone(res.startsWith("OK:"), res)
                              }.start()
                          }

                          override fun onServiceDisconnected(name: ComponentName?) {
                              shellService = null
                              bound = false
                          }
                      })
                  } catch (e: Throwable) {
                      onDone(false, "ERR:${e.message}")
                  }
              }
          }
          EOF

          cat << 'EOF' > app/src/main/java/com/turbomouse/app/ProjectionActivity.kt
          package com.turbomouse.app

          import android.app.Activity
          import android.content.Context
          import android.content.Intent
          import android.media.projection.MediaProjectionManager
          import android.os.Build
          import android.os.Bundle

          class ProjectionActivity : Activity() {
              private var mode = "REC"

              override fun onCreate(savedInstanceState: Bundle?) {
                  super.onCreate(savedInstanceState)
                  mode = intent.getStringExtra("MODE") ?: "REC"
                  val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                  @Suppress("DEPRECATION")
                  startActivityForResult(mpm.createScreenCaptureIntent(), 505)
              }

              @Deprecated("Deprecated in Java")
              override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
                  super.onActivityResult(requestCode, resultCode, data)
                  if (requestCode == 505 && resultCode == RESULT_OK && data != null) {
                      val svc = Intent(this, ScreenRecordService::class.java).apply {
                          action = ScreenRecordService.ACTION_START
                          putExtra("RESULT_CODE", resultCode)
                          putExtra("DATA", data)
                          putExtra("MODE", mode)
                      }
                      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                          startForegroundService(svc)
                      } else {
                          startService(svc)
                      }
                  }
                  finish()
              }
          }
          EOF

          cat << 'EOF' > app/src/main/java/com/turbomouse/app/ScreenRecordService.kt
          package com.turbomouse.app

          import android.app.Notification
          import android.app.NotificationChannel
          import android.app.NotificationManager
          import android.app.Service
          import android.content.ContentValues
          import android.content.Context
          import android.content.Intent
          import android.content.pm.ServiceInfo
          import android.graphics.Bitmap
          import android.graphics.PixelFormat
          import android.hardware.display.DisplayManager
          import android.hardware.display.VirtualDisplay
          import android.media.ImageReader
          import android.media.MediaRecorder
          import android.media.projection.MediaProjection
          import android.media.projection.MediaProjectionManager
          import android.os.Build
          import android.os.Environment
          import android.os.Handler
          import android.os.IBinder
          import android.os.Looper
          import android.os.ParcelFileDescriptor
          import android.provider.MediaStore
          import android.widget.Toast
          import java.io.File
          import java.io.FileOutputStream

          class ScreenRecordService : Service() {

              companion object {
                  const val ACTION_START = "START"
                  const val ACTION_STOP = "STOP"
                  @Volatile var isRecording = false
              }

              private var mediaProjection: MediaProjection? = null
              private var virtualDisplay: VirtualDisplay? = null
              private var mediaRecorder: MediaRecorder? = null
              private var imageReader: ImageReader? = null
              private var pfd: ParcelFileDescriptor? = null

              override fun onBind(intent: Intent?): IBinder? = null

              override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
                  if (intent?.action == ACTION_STOP) {
                      stopCapture()
                      return START_NOT_STICKY
                  }

                  startFgNotification()

                  val code = intent?.getIntExtra("RESULT_CODE", -1) ?: -1
                  @Suppress("DEPRECATION")
                  val data: Intent? = intent?.getParcelableExtra("DATA")
                  val mode = intent?.getStringExtra("MODE") ?: "REC"

                  if (code == -1 || data == null) {
                      stopSelf()
                      return START_NOT_STICKY
                  }

                  val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                  mediaProjection = mpm.getMediaProjection(code, data)
                  mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                      override fun onStop() {
                          stopCapture()
                      }
                  }, Handler(Looper.getMainLooper()))

                  if (mode == "SHOT") {
                      takeShot()
                  } else {
                      startRecording(mode == "CLIP")
                  }
                  return START_NOT_STICKY
              }

              private fun startFgNotification() {
                  val chId = "tm_rec_ch"
                  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                      val nm = getSystemService(NotificationManager::class.java)
                      nm.createNotificationChannel(NotificationChannel(chId, "Turbo Mouse Captura", NotificationManager.IMPORTANCE_LOW))
                  }
                  val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                      Notification.Builder(this, chId)
                  } else {
                      @Suppress("DEPRECATION")
                      Notification.Builder(this)
                  }
                      .setContentTitle("Turbo Mouse")
                      .setContentText("Captura / Gravação ativa")
                      .setSmallIcon(android.R.drawable.ic_menu_camera)
                      .build()

                  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                      startForeground(102, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                  } else {
                      startForeground(102, notif)
                  }
              }

              private fun takeShot() {
                  val dm = resources.displayMetrics
                  val w = dm.widthPixels
                  val h = dm.heightPixels
                  val dpi = dm.densityDpi

                  imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
                  virtualDisplay = mediaProjection?.createVirtualDisplay(
                      "TMShot", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                      imageReader?.surface, null, null
                  )

                  Handler(Looper.getMainLooper()).postDelayed({
                      try {
                          val img = imageReader?.acquireLatestImage()
                          if (img != null) {
                              val plane = img.planes[0]
                              val rowPadding = plane.rowStride - plane.pixelStride * w
                              val bmp = Bitmap.createBitmap(w + rowPadding / plane.pixelStride, h, Bitmap.Config.ARGB_8888)
                              bmp.copyPixelsFromBuffer(plane.buffer)
                              val cropped = Bitmap.createBitmap(bmp, 0, 0, w, h)
                              img.close()
                              saveBitmap(cropped)
                          }
                      } catch (_: Exception) {
                      } finally {
                          stopCapture()
                      }
                  }, 320)
              }

              private fun saveBitmap(bmp: Bitmap) {
                  val name = "TurboMouse_${System.currentTimeMillis()}.png"
                  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                      val cv = ContentValues().apply {
                          put(MediaStore.Images.Media.DISPLAY_NAME, name)
                          put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                          put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TurboMouse")
                      }
                      contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)?.let { uri ->
                          contentResolver.openOutputStream(uri)?.use { out ->
                              bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                          }
                      }
                  } else {
                      val dir = File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), "TurboMouse").apply { mkdirs() }
                      FileOutputStream(File(dir, name)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                  }
                  Handler(Looper.getMainLooper()).post {
                      Toast.makeText(this, "Captura salva na Galeria!", Toast.LENGTH_SHORT).show()
                  }
              }

              private fun startRecording(isClip: Boolean) {
                  val dm = resources.displayMetrics
                  var w = dm.widthPixels
                  var h = dm.heightPixels
                  // Garante múltiplos de 2 e resolução segura para o encoder de hardware
                  if (w > 1080) {
                      val ratio = h.toFloat() / w.toFloat()
                      w = 1080
                      h = (w * ratio).toInt()
                  }
                  w = (w / 2) * 2
                  h = (h / 2) * 2
                  val dpi = dm.densityDpi

                  val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                      MediaRecorder(this)
                  } else {
                      @Suppress("DEPRECATION")
                      MediaRecorder()
                  }

                  val name = (if (isClip) "Clipe_" else "TurboMouse_") + System.currentTimeMillis() + ".mp4"
                  if (Build.VERSION.SDK_INT >= Build.
