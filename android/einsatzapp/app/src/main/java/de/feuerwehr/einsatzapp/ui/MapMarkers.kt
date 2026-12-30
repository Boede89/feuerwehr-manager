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
    val width = (52 * density).toInt().coerceAtLeast(78)
    val height = (68 * density).toInt().coerceAtLeast(102)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = width / 2f
    val headR = width * 0.38f
    val headCy = headR + 4f * density

    val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#55000000") }
    canvas.drawCircle(cx + 1.5f * density, headCy + 2.5f * density, headR, shadow)

    val pin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C81E1E") }
    val pinPath = Path().apply {
        addCircle(cx, headCy, headR, Path.Direction.CW)
        moveTo(cx - headR * 0.72f, headCy + headR * 0.42f)
        lineTo(cx, height - 3f * density)
        lineTo(cx + headR * 0.72f, headCy + headR * 0.42f)
        close()
    }
    canvas.drawPath(pinPath, pin)
    canvas.drawCircle(cx, headCy, headR, pin)

    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    canvas.drawCircle(cx, headCy, headR * 0.72f, ring)

    val flameOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EA580C") }
    val flameInner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FACC15") }
    val flame = Path().apply {
        moveTo(cx, headCy - headR * 0.48f)
        cubicTo(cx + headR * 0.42f, headCy - headR * 0.08f, cx + headR * 0.38f, headCy + headR * 0.28f, cx, headCy + headR * 0.46f)
        cubicTo(cx - headR * 0.38f, headCy + headR * 0.28f, cx - headR * 0.42f, headCy - headR * 0.08f, cx, headCy - headR * 0.48f)
        close()
    }
    canvas.drawPath(flame, flameOuter)
    val core = Path().apply {
        moveTo(cx, headCy - headR * 0.12f)
        cubicTo(cx + headR * 0.18f, headCy + headR * 0.08f, cx + headR * 0.16f, headCy + headR * 0.26f, cx, headCy + headR * 0.36f)
        cubicTo(cx - headR * 0.16f, headCy + headR * 0.26f, cx - headR * 0.18f, headCy + headR * 0.08f, cx, headCy - headR * 0.12f)
        close()
    }
    canvas.drawPath(core, flameInner)
    return BitmapDrawable(context.resources, bitmap).apply {
        setBounds(0, 0, width, height)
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

fun hydrantMarkerIcon(context: Context, rank: Int): Drawable {
    val density = context.resources.displayMetrics.density
    val size = (42 * density).toInt().coerceAtLeast(64)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size / 2f
    val cy = size / 2f
    val radius = size * 0.38f
    val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#55000000") }
    canvas.drawCircle(cx + 1.2f * density, cy + 1.6f * density, radius, shadow)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0369A1") }
    canvas.drawCircle(cx, cy, radius, fill)
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
    }
    canvas.drawCircle(cx, cy, radius, ring)
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 16f * density
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    val metrics = textPaint.fontMetrics
    val textBaseline = cy - (metrics.ascent + metrics.descent) / 2f
    canvas.drawText(rank.toString(), cx, textBaseline, textPaint)
    return BitmapDrawable(context.resources, bitmap).apply {
        setBounds(0, 0, size, size)
    }
}
