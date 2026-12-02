package com.family.mobilebeacon.desktop

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter

/** The app icon (blue tile, beacon dot, two arcs each side), drawn in code for window and tray. */
class BeaconIconPainter : Painter() {
    override val intrinsicSize: Size = Size(256f, 256f)

    override fun DrawScope.onDraw() {
        val s = size.minDimension
        drawRoundRect(BLUE, cornerRadius = CornerRadius(s * 0.22f))
        drawCircle(Color.White, radius = s * 0.075f, center = center)
        val stroke = Stroke(width = s * 0.065f, cap = StrokeCap.Round)
        for (r in listOf(0.2f, 0.33f)) {
            val radius = s * r
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)
            drawArc(Color.White, 135f, 90f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
            drawArc(Color.White, -45f, 90f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
        }
    }

    private companion object {
        val BLUE = Color(0xFF1E6FD9)
    }
}
