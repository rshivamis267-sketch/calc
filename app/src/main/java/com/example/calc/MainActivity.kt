package com.example.calc

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Base64
import android.widget.Button
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import java.io.ByteArrayOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var projectionManager: MediaProjectionManager
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var database: DatabaseReference? = null
    private var isStreaming = false
    private var lastSentTime = 0L

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            try {
                val serviceIntent = Intent(this, ScreenCaptureService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                Handler(Looper.getMainLooper()).postDelayed({
                    startScreenStream(result.resultCode, result.data!!)
                }, 600)
            } catch (e: Exception) {
                Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                val options = FirebaseOptions.Builder()
                    .setApplicationId("1:1234567890:android:calcapp12345")
                    .setApiKey("AIzaSyDummyKeyForRealtimeDatabaseOnly123")
                    .setDatabaseUrl("https://calc-6ce03-default-rtdb.firebaseio.com")
                    .build()
                FirebaseApp.initializeApp(this, options)
            }
            database = FirebaseDatabase
                .getInstance("https://calc-6ce03-default-rtdb.firebaseio.com")
                .reference
                .child("live_frame")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        101
                    )
                }
            }

            projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

            findViewById<Button>(R.id.btnStart).setOnClickListener {
                screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
            }

            findViewById<Button>(R.id.btnStop).setOnClickListener {
                stopMirroring()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Startup Error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun startScreenStream(resultCode: Int, data: Intent) {
        stopMirroring(keepService = true)

        val width = 360
        val height = 720
        val density = resources.displayMetrics.densityDpi

        handlerThread = HandlerThread("ScreenCaptureThread").apply { start() }
        val bgHandler = Handler(handlerThread!!.looper)

        mediaProjection = projectionManager.getMediaProjection(resultCode, data)
        mediaProjection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                runOnUiThread { stopMirroring() }
            }
        }, bgHandler)

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "CalcMirror",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            bgHandler
        )

        isStreaming = true
        imageReader?.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (!isStreaming || now - lastSentTime < 200) {
                    image.close()
                    return@setOnImageAvailableListener
                }
                lastSentTime = now

                val planes = image.planes
                val buffer = planes[0].buffer
                val pixelStride = planes[0].pixelStride
                val rowStride = planes[0].rowStride
                val rowPadding = rowStride - pixelStride * width

                val bitmap = Bitmap.createBitmap(
                    width + rowPadding / pixelStride,
                    height,
                    Bitmap.Config.ARGB_8888
                )
                bitmap.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, width, height)
                bitmap.recycle()

                val out = ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.JPEG, 45, out)
                cropped.recycle()

                val base64Img = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                database?.setValue(
                    mapOf(
                        "img" to base64Img,
                        "ts" to now
                    )
                )
            } catch (_: Exception) {
            } finally {
                image.close()
            }
        }, bgHandler)

        Toast.makeText(this, "Live Screen Start Ho Gayi", Toast.LENGTH_SHORT).show()
    }

    private fun stopMirroring(keepService: Boolean = false) {
        isStreaming = false
        try {
            virtualDisplay?.release()
            virtualDisplay = null
            imageReader?.close()
            imageReader = null
            mediaProjection?.stop()
            mediaProjection = null
            handlerThread?.quitSafely()
            handlerThread = null
            if (!keepService) {
                stopService(Intent(this, ScreenCaptureService::class.java))
                database?.removeValue()
                Toast.makeText(this, "Mirroring Band Kar Di Gayi", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
        }
    }
}
