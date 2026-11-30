package com.example.workouttracker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.workouttracker.RoutePoint
import kotlin.math.cos

@Composable
fun RouteMap(segments: List<List<RoutePoint>>, modifier: Modifier = Modifier) {
    val trails = remember(segments) {
        val all = segments.flatten()
        if (all.isEmpty()) emptyList() else {
            val first = all.first()
            val factor = cos(Math.toRadians(first.latitude)).coerceAtLeast(0.001)
            segments.map { segment ->
                segment.map { point ->
                    val longitude = (point.longitude - first.longitude + 540.0) % 360.0 - 180.0
                    Offset((longitude * factor).toFloat(), (first.latitude - point.latitude).toFloat())
                }
            }
        }
    }
    val ink = MaterialTheme.colorScheme.primary
    val finish = MaterialTheme.colorScheme.tertiary
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center) {
        if (trails.all { it.size < 2 }) {
            Text("Route appears as you move")
        } else {
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = "GPS route with start and finish markers" }) {
                val points = trails.flatten()
                val left = points.minOf { it.x }
                val top = points.minOf { it.y }
                val width = (points.maxOf { it.x } - left).coerceAtLeast(0.00001f)
                val height = (points.maxOf { it.y } - top).coerceAtLeast(0.00001f)
                val inset = 24.dp.toPx()
                val scale = minOf((size.width - 2 * inset) / width, (size.height - 2 * inset) / height)
                    .coerceAtLeast(0f)
                val x = (size.width - scale * width) / 2f
                val y = (size.height - scale * height) / 2f
                fun place(point: Offset) = Offset(x + (point.x - left) * scale, y + (point.y - top) * scale)
                trails.forEach { segment ->
                    segment.zipWithNext().forEach { (start, end) ->
                        drawLine(ink, place(start), place(end), 4.dp.toPx(), StrokeCap.Round)
                    }
                }
                drawCircle(ink, 6.dp.toPx(), place(points.first()))
                drawCircle(finish, 6.dp.toPx(), place(points.last()))
            }
        }
    }
}
