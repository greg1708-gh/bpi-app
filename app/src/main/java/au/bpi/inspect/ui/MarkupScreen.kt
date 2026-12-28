package au.bpi.inspect.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import androidx.navigation.NavHostController
import au.bpi.inspect.BpiApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** One drawn mark, in image pixel coordinates. */
private data class Mark(val tool: String, val color: Color, val points: List<Offset>, val text: String = "")

/** Loads a photo upright and no larger than [maxEdge] pixels on its long side. */
fun loadBitmap(ctx: android.content.Context, uri: Uri, maxEdge: Int): Bitmap? = try {
    val cr = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
    val bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    val rot = cr.openInputStream(uri)?.use {
        when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } ?: 0f
    var out = bmp
    if (bmp != null) {
        val scale = min(1f, maxEdge.toFloat() / maxOf(bmp.width, bmp.height))
        if (rot != 0f || scale < 1f) {
            val m = Matrix().apply { postRotate(rot); postScale(scale, scale) }
            out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        }
    }
    out
} catch (e: Exception) { null }

/** Mark up a photo with arrows, circles, pen and text. Saves a marked-up copy; the original stays in the Gallery. */
@Composable
fun MarkupScreen(nav: NavHostController, photoId: Long) {
    val app = BpiApp.instance
    val db = app.db
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var bmp by remember { mutableStateOf(null as Bitmap?) }
    var tool by remember { mutableStateOf("Arrow") }
    var color by remember { mutableStateOf(Color(0xFFFF6A1A)) }
    val marks = remember { mutableStateListOf<Mark>() }
    var live by remember { mutableStateOf(null as Mark?) }
    var textAt by remember { mutableStateOf(null as Offset?) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(photoId) {
        val p = db.photos().get(photoId) ?: return@LaunchedEffect
        bmp = withContext(Dispatchers.IO) { loadBitmap(ctx, Uri.parse(p.uri), 3000) }
        if (bmp == null) Toast.makeText(ctx, "Couldn't open this photo", Toast.LENGTH_LONG).show()
    }

    fun save() {
        val src = bmp ?: return
        saving = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                val photo = db.photos().get(photoId) ?: return@withContext false
                val job = db.jobs().get(photo.jobId) ?: return@withContext false
                val out = src.copy(Bitmap.Config.ARGB_8888, true)
                val c = android.graphics.Canvas(out)
                val sw = out.width / 140f
                marks.forEach { drawMark(c, it, sw) }
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Actions.photoValues(job, "_marked")) ?: return@withContext false
                ctx.contentResolver.openOutputStream(uri)?.use { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                db.photos().setUri(photoId, uri.toString())
                true
            }
            saving = false
            if (ok) nav.popBackStack() else Toast.makeText(ctx, "Couldn't save the marked-up photo", Toast.LENGTH_LONG).show()
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { nav.popBackStack() }) { Text("Cancel", color = Color.White, fontSize = 16.sp) }
            Text("Mark up photo", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            TextButton(enabled = marks.isNotEmpty() && !saving, onClick = { save() }) {
                Text(if (saving) "Saving…" else "Save", color = if (marks.isNotEmpty()) Color(0xFFFF9A6B) else Color.Gray, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val b = bmp
            if (b == null) { Text("Loading…", color = Color.White); return@BoxWithConstraints }
            val density = LocalDensity.current
            val boxW = with(density) { maxWidth.toPx() }
            val boxH = with(density) { maxHeight.toPx() }
            val scale = min(boxW / b.width, boxH / b.height)
            val dw = b.width * scale; val dh = b.height * scale
            val ox = (boxW - dw) / 2f; val oy = (boxH - dh) / 2f
            fun toImg(o: Offset) = Offset(((o.x - ox) / scale).coerceIn(0f, b.width.toFloat()), ((o.y - oy) / scale).coerceIn(0f, b.height.toFloat()))
            fun toScr(o: Offset) = Offset(o.x * scale + ox, o.y * scale + oy)

            Image(b.asImageBitmap(), "Photo", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            Canvas(
                Modifier.fillMaxSize()
                    .pointerInput(tool, color, scale) {
                        if (tool == "Text") detectTapGestures { textAt = toImg(it) }
                        else detectDragGestures(
                            onDragStart = { live = Mark(tool, color, listOf(toImg(it))) },
                            onDrag = { ch, _ ->
                                val m = live ?: return@detectDragGestures
                                val p = toImg(ch.position)
                                live = if (m.tool == "Pen") m.copy(points = m.points + p) else m.copy(points = listOf(m.points.first(), p))
                            },
                            onDragEnd = { live?.let { if (it.points.size > 1) marks.add(it) }; live = null },
                            onDragCancel = { live = null }
                        )
                    }
            ) {
                val sw = b.width / 140f * scale
                (marks + listOfNotNull(live)).forEach { m ->
                    val pts = m.points.map { toScr(it) }
                    when (m.tool) {
                        "Pen" -> if (pts.size > 1) {
                            val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
                            drawPath(path, m.color, style = Stroke(sw))
                        }
                        "Circle" -> if (pts.size > 1) {
                            val tl = Offset(min(pts[0].x, pts[1].x), min(pts[0].y, pts[1].y))
                            drawOval(m.color, tl, androidx.compose.ui.geometry.Size(kotlin.math.abs(pts[1].x - pts[0].x), kotlin.math.abs(pts[1].y - pts[0].y)), style = Stroke(sw))
                        }
                        "Arrow" -> if (pts.size > 1) {
                            drawLine(m.color, pts[0], pts[1], sw)
                            arrowHead(pts[0], pts[1], sw * 5).forEach { drawLine(m.color, pts[1], it, sw) }
                        }
                        "Text" -> drawContext.canvas.nativeCanvas.drawText(m.text, pts[0].x, pts[0].y, textPaint(m.color, sw * 7f))
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(Color(0xFF16181D)).navigationBarsPadding().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Arrow", "Circle", "Pen", "Text").forEach { t ->
                    val on = t == tool
                    Box(
                        Modifier.weight(1f).height(46.dp).background(if (on) Color(0xFFFF7A3D) else Color(0xFF2A2D35), RoundedCornerShape(10.dp)).clickable { tool = t },
                        contentAlignment = Alignment.Center
                    ) { Text(t, color = if (on) C.Ink else Color.White, fontWeight = FontWeight.SemiBold) }
                }
                Box(
                    Modifier.weight(1f).height(46.dp).background(Color(0xFF2A2D35), RoundedCornerShape(10.dp)).clickable(enabled = marks.isNotEmpty()) { marks.removeAt(marks.lastIndex) },
                    contentAlignment = Alignment.Center
                ) { Text("Undo", color = if (marks.isNotEmpty()) Color.White else Color.Gray, fontWeight = FontWeight.SemiBold) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Colour", color = Color.White, fontSize = 13.sp)
                listOf(Color(0xFFFF6A1A), Color(0xFFE02020), Color(0xFFFFD21F), Color.White).forEach { c ->
                    Box(Modifier.size(36.dp).background(c, CircleShape).border(if (c == color) 3.dp else 1.dp, if (c == color) Color(0xFF3A8DFF) else Color.Gray, CircleShape).clickable { color = c })
                }
                Text(if (tool == "Text") "Tap the photo to place text" else "Drag on the photo", color = Color(0xFFC9CBD1), fontSize = 12.sp)
            }
        }
    }

    textAt?.let { at ->
        var t by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { textAt = null },
            title = { Text("Add text") },
            text = { Field("", t, { t = it }, placeholder = "e.g. Crack ~2 mm") },
            confirmButton = { TextButton(enabled = t.isNotBlank(), onClick = { marks.add(Mark("Text", color, listOf(at), t.trim())); textAt = null }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { textAt = null }) { Text("Cancel") } }
        )
    }
}

private fun arrowHead(from: Offset, to: Offset, len: Float): List<Offset> {
    val a = atan2(to.y - from.y, to.x - from.x)
    val spread = 0.5f
    return listOf(a + Math.PI.toFloat() - spread, a + Math.PI.toFloat() + spread).map { Offset(to.x + len * cos(it), to.y + len * sin(it)) }
}

private fun textPaint(c: Color, size: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = c.toArgb(); textSize = size; isFakeBoldText = true
    setShadowLayer(size / 8f, 0f, 0f, android.graphics.Color.BLACK)
}

/** Draws a mark onto the full-size photo. */
private fun drawMark(c: android.graphics.Canvas, m: Mark, sw: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = m.color.toArgb(); style = Paint.Style.STROKE; strokeWidth = sw; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    val p = m.points
    when (m.tool) {
        "Pen" -> {
            val path = android.graphics.Path(); path.moveTo(p[0].x, p[0].y); p.drop(1).forEach { path.lineTo(it.x, it.y) }
            c.drawPath(path, paint)
        }
        "Circle" -> c.drawOval(min(p[0].x, p[1].x), min(p[0].y, p[1].y), maxOf(p[0].x, p[1].x), maxOf(p[0].y, p[1].y), paint)
        "Arrow" -> {
            c.drawLine(p[0].x, p[0].y, p[1].x, p[1].y, paint)
            arrowHead(p[0], p[1], sw * 5).forEach { c.drawLine(p[1].x, p[1].y, it.x, it.y, paint) }
        }
        "Text" -> c.drawText(m.text, p[0].x, p[0].y, textPaint(m.color, sw * 7f))
    }
}
