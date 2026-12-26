package com.maddyguard.app

import android.content.Context
import android.graphics.*
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ProofCardGenerator {

    fun generate(c: Context, s: UnlockSession): File? {
        return try {
            val w = 900
            val appRows = s.apps.take(6).size
            val h = 920 + appRows * 56
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)

            // Crisp off-white canvas
            canvas.drawColor(Color.parseColor("#F3F6FA"))

            // Royal Blue Header Bar
            val hdrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w.toFloat(), 150f,
                    Color.parseColor("#1D4ED8"), Color.parseColor("#2563EB"),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), 150f, hdrPaint)

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 42f
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#DBEAFE")
                textSize = 24f
            }
            canvas.drawText("Maddy Guard • Proof Card", 48f, 76f, titlePaint)
            val dateStr = SimpleDateFormat("dd MMM yyyy, hh:mm:ss a", Locale.US).format(Date(s.unlockTime))
            canvas.drawText(dateStr, 48f, 118f, subPaint)

            // Status Pill
            val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(if (s.isWrongPin) "#EF4444" else "#10B981")
            }
            val badgeTxt = if (s.isWrongPin) "WRONG PIN" else "UNLOCKED"
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 22f
                typeface = Typeface.DEFAULT_BOLD
            }
            val bw = badgePaint.measureText(badgeTxt) + 40f
            canvas.drawRoundRect(RectF(w - bw - 44f, 44f, w - 44f, 96f), 20f, 20f, badgeBg)
            canvas.drawText(badgeTxt, w - bw - 24f, 78f, badgePaint)

            // Photo Card
            val photoRect = RectF(48f, 186f, w - 48f, 740f)
            val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A") }
            canvas.drawRoundRect(photoRect, 28f, 28f, cardBg)

            if (!s.photoUri.isNullOrBlank()) {
                val pBmp = MainActivity.decodeScaledBitmap(c, s.photoUri, 800)
                if (pBmp != null) {
                    val scale = minOf(photoRect.width() / pBmp.width, photoRect.height() / pBmp.height)
                    val dw = pBmp.width * scale
                    val dh = pBmp.height * scale
                    val left = photoRect.centerX() - dw / 2f
                    val top = photoRect.centerY() - dh / 2f
                    canvas.save()
                    val clip = Path().apply { addRoundRect(photoRect, 28f, 28f, Path.Direction.CW) }
                    canvas.clipPath(clip)
                    canvas.drawBitmap(pBmp, null, RectF(left, top, left + dw, top + dh), Paint(Paint.FILTER_BITMAP_FLAG))
                    canvas.restore()
                    pBmp.recycle()
                }
            }

            // Summary Details Card
            val detailTop = 770f
            val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E2E8F0")
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            val detailRect = RectF(48f, detailTop, w - 48f, h - 40f)
            canvas.drawRoundRect(detailRect, 24f, 24f, whitePaint)
            canvas.drawRoundRect(detailRect, 24f, 24f, borderPaint)

            val darkBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#0F172A")
                textSize = 28f
                typeface = Typeface.DEFAULT_BOLD
            }
            val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#64748B")
                textSize = 24f
            }
            val blueBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2563EB")
                textSize = 25f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.RIGHT
            }

            val durStr = if (s.durationMs > 0) MainActivity.formatDurationShort(s.durationMs) else "—"
            val batStr = if (s.batteryPct >= 0) "  •  Battery ${s.batteryPct}%" else ""
            canvas.drawText("Session Duration: $durStr$batStr", 80f, detailTop + 56f, darkBold)

            if (s.apps.isEmpty()) {
                canvas.drawText(
                    if (s.isWrongPin) "Failed PIN attempt captured by Maddy Guard" else "No third-party apps logged in this session",
                    80f, detailTop + 104f, mutedPaint
                )
            } else {
                var y = detailTop + 112f
                s.apps.take(6).forEach { app ->
                    canvas.drawText("•  ${app.appName}", 80f, y, mutedPaint)
                    canvas.drawText(MainActivity.formatDurationShort(app.durationMs), w - 80f, y, blueBold)
                    y += 52f
                }
            }

            val outFile = File(c.cacheDir, "MaddyGuard_Proof_${s.id}.png")
            FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
            bmp.recycle()
            outFile
        } catch (_: Exception) {
            null
        }
    }
}
