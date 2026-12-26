package com.maddyguard.app

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FrontCameraCapturer(private val context: Context) {

    fun captureToMaddyFolder(isAlert: Boolean, batteryPct: Int, onDone: (String?) -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            onDone(null)
            return
        }

        val thread = HandlerThread("MaddyCamThread").apply { start() }
        val handler = Handler(thread.looper)
        var finished = false
        var cameraDevice: CameraDevice? = null
        var reader: ImageReader? = null

        fun finish(result: String?) {
            if (finished) return
            finished = true
            try { cameraDevice?.close() } catch (_: Exception) {}
            try { reader?.close() } catch (_: Exception) {}
            try { thread.quitSafely() } catch (_: Exception) {}
            onDone(result)
        }

        handler.postDelayed({ finish(null) }, 6500L)

        try {
            val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            var frontId: String? = null
            var sensorOrientation = 270
            for (id in mgr.cameraIdList) {
                val chars = mgr.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT) {
                    frontId = id
                    sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
                    break
                }
            }
            if (frontId == null) {
                finish(null)
                return
            }

            reader = ImageReader.newInstance(720, 960, ImageFormat.JPEG, 2)
            reader.setOnImageAvailableListener({ r ->
                val img = try { r.acquireLatestImage() } catch (_: Exception) { null }
                if (img == null) {
                    finish(null)
                    return@setOnImageAvailableListener
                }
                try {
                    val buf = img.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    img.close()
                    val processed = orientAndStamp(bytes, sensorOrientation, isAlert, batteryPct)
                    val savedUri = savePhoto(processed, isAlert)
                    finish(savedUri)
                } catch (_: Exception) {
                    try { img.close() } catch (_: Exception) {}
                    finish(null)
                }
            }, handler)

            mgr.openCamera(frontId, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    cameraDevice = cam
                    try {
                        val surface = reader!!.surface
                        @Suppress("DEPRECATION")
                        cam.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                try {
                                    val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                        addTarget(surface)
                                        set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                        set(CaptureRequest.JPEG_QUALITY, 88.toByte())
                                    }
                                    handler.postDelayed({
                                        try { session.capture(req.build(), null, handler) } catch (_: Exception) { finish(null) }
                                    }, 350L)
                                } catch (_: Exception) { finish(null) }
                            }
                            override fun onConfigureFailed(session: CameraCaptureSession) = finish(null)
                        }, handler)
                    } catch (_: Exception) { finish(null) }
                }
                override fun onDisconnected(cam: CameraDevice) = finish(null)
                override fun onError(cam: CameraDevice, error: Int) = finish(null)
            }, handler)
        } catch (_: Exception) {
            finish(null)
        }
    }

    private fun orientAndStamp(jpeg: ByteArray, sensorOrientation: Int, isAlert: Boolean, batteryPct: Int): ByteArray {
        return try {
            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return jpeg
            val m = Matrix()
            m.postRotate(sensorOrientation.toFloat())
            m.postScale(-1f, 1f)
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            bmp.recycle()

            val finalBmp = if (GuardPrefs.isCctvStampEnabled(context)) {
                val mutable = rotated.copy(Bitmap.Config.ARGB_8888, true)
                rotated.recycle()
                drawCctvStamp(mutable, isAlert, batteryPct)
                mutable
            } else {
                rotated
            }

            val out = ByteArrayOutputStream()
            finalBmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            finalBmp.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            jpeg
        }
    }

    private fun drawCctvStamp(bmp: Bitmap, isAlert: Boolean, batteryPct: Int) {
        val canvas = Canvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val barH = (h * 0.085f).coerceIn(44f, 96f)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, 10, 15, 28)
            style = Paint.Style.FILL
        }
        canvas.drawRect(0f, h - barH, w, h, bgPaint)

        val textSize = (barH * 0.34f).coerceIn(16f, 34f)
        val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            this.textSize = textSize
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val stamp = SimpleDateFormat("dd MMM yyyy  hh:mm:ss a", Locale.US).format(Date())
        val bat = if (batteryPct >= 0) "  |  BAT $batteryPct%" else ""
        canvas.drawText("MADDY GUARD  •  $stamp$bat", barH * 0.25f, h - barH * 0.34f, txtPaint)

        if (isAlert) {
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444") }
            val pad = barH * 0.18f
            val badgeText = "WRONG PIN ALERT"
            val bw = txtPaint.measureText(badgeText) + pad * 2
            val bh = textSize + pad * 1.3f
            val rect = RectF(pad, pad, pad + bw, pad + bh)
            canvas.drawRoundRect(rect, 10f, 10f, badgePaint)
            canvas.drawText(badgeText, pad * 2, pad + textSize + pad * 0.15f, txtPaint)
        }
    }

    private fun savePhoto(jpegBytes: ByteArray, isAlert: Boolean): String? {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val prefix = if (isAlert) "ALERT" else "UNLOCK"
        val fileName = "MaddyGuard_${prefix}_$stamp.jpg"

        // Private Vault Mode -> hidden from Gallery, stored inside app private storage
        if (GuardPrefs.isPrivateVault(context)) {
            return try {
                val vault = File(context.filesDir, "private_vault")
                if (!vault.exists()) vault.mkdirs()
                val nomedia = File(vault, ".nomedia")
                if (!nomedia.exists()) nomedia.createNewFile()
                val f = File(vault, fileName)
                FileOutputStream(f).use { it.write(jpegBytes) }
                f.absolutePath
            } catch (_: Exception) {
                null
            }
        }

        // Normal Mode -> visible in Pictures/Maddy Guard/
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Maddy Guard")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { it.write(jpegBytes) }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri.toString()
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Maddy Guard")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, fileName)
                FileOutputStream(file).use { it.write(jpegBytes) }
                file.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }
}
