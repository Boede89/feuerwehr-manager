package de.feuerwehr.einsatzapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable

fun flameMarkerIcon(context: Context): Drawable {
    val density = context.resources.displayMetrics.density
    val size = (56 * density).toInt().coerceAtLeast(72)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E63022") }
    val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FBBF24") }
    val path = Path()
    val cx = size / 2f
    path.moveTo(cx, size * 0.08f)
    path.cubicTo(size * 0.78f, size * 0.32f, size * 0.92f, size * 0.52f, cx, size * 0.94f)
    path.cubicTo(size * 0.08f, size * 0.52f, size * 0.22f, size * 0.32f, cx, size * 0.08f)
    path.close()
    canvas.drawPath(path, outer)
    val innerPath = Path()
    innerPath.moveTo(cx, size * 0.38f)
    innerPath.cubicTo(size * 0.66f, size * 0.52f, size * 0.68f, size * 0.66f, cx, size * 0.84f)
    innerPath.cubicTo(size * 0.32f, size * 0.66f, size * 0.34f, size * 0.52f, cx, size * 0.38f)
    innerPath.close()
    canvas.drawPath(innerPath, inner)
    return BitmapDrawable(context.resources, bitmap).apply {
        setBounds(0, 0, size, size)
    }
}

fun vehicleNameMarkerIcon(context: Context, name: String): Drawable {
    val density = context.resources.displayMetrics.density
    val label = name.ifBlank { "Fahrzeug" }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f * density
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    val padH = 12f * density
    val padV = 7f * density
    val pointer = 10f * density
    val textWidth = textPaint.measureText(label)
    val metrics = textPaint.fontMetrics
    val textHeight = metrics.descent - metrics.ascent
    val width = (textWidth + padH * 2).toInt().coerceAtLeast((56 * density).toInt())
    val boxHeight = textHeight + padV * 2
    val height = (boxHeight + pointer).toInt()
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1D4ED8") }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    val rect = RectF(density, density, width - density, boxHeight)
    canvas.drawRoundRect(rect, 10f * density, 10f * density, fill)
    canvas.drawRoundRect(rect, 10f * density, 10f * density, stroke)
    val pointerPath = Path().apply {
        moveTo(width / 2f - pointer, boxHeight - density)
        lineTo(width / 2f + pointer, boxHeight - density)
        lineTo(width / 2f, height - density)
        close()
    }
    canvas.drawPath(pointerPath, fill)
    val baseline = padV - metrics.ascent
    canvas.drawText(label, width / 2f, baseline, textPaint)
    return BitmapDrawable(context.resources, bitmap).apply {
        setBounds(0, 0, width, height)
    }
}
