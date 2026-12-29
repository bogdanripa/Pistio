package app.pistio.android.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import app.pistio.android.Diag
import app.pistio.android.R
import app.pistio.android.Usage
import app.pistio.android.data.SkiAreas
import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.DayPicture
import app.pistio.core.activity.DayPictureLook
import app.pistio.core.activity.PictureFont
import app.pistio.core.activity.SkiDayStats
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import app.pistio.core.social.ArtShape
import app.pistio.core.social.ArtStep
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "Share your day" under the day's map: shows a picture of it (DayPicture, the same as on the iPhone), to share or swap for another. */
@Composable
internal fun ShareDayButton(day: DayInsights, map: ResortMap?, others: List<SkiDayStats>, known: List<ResortInfo>, date: String, sp: Speech, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Button(onClick = { Usage.tap("share_day"); open = true }, modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("share_day"),
        shape = RoundedCornerShape(16.dp), colors = Look.blueButton(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        Icon(Icons.Filled.Share, null, Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text(sp.texts.shareYourDay, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
    }
    if (open) ShareDayDialog(day, map, others, known, date, sp) { open = false }
}

private class MadePicture(val file: Uri, val image: ImageBitmap, val look: DayPictureLook)

/** The picture before it's sent: Share is the big button; the round arrow on its corner draws another one, with other numbers. */
@Composable
private fun ShareDayDialog(day: DayInsights, map: ResortMap?, others: List<SkiDayStats>, known: List<ResortInfo>, date: String, sp: Speech, onClose: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var seen by remember { mutableStateOf(emptyList<DayPictureLook>()) }
    /** Which picture is asked for: one more each time. */
    var turn by remember { mutableIntStateOf(0) }
    var picture by remember { mutableStateOf<MadePicture?>(null) }
    var making by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(turn) {
        making = true
        failed = false
        try {
            val made = withContext(Dispatchers.Default) {
                val place = DayPicture.place(day, known, SkiAreas.catalog(context))
                val look = DayPicture.next(day, map, others, seen)
                dayPicture(context, day, map, look, place, date, sp)
            }
            seen = seen + made.look
            picture = made
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
            Diag.log("share_day", "failed", mapOf("error" to e.toString()), level = "error")
        }
        making = false
    }
    FullScreenDialog(onDismissRequest = onClose) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp).padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = { Usage.tap("share_day_close"); onClose() }, Modifier.align(Alignment.End).testTag("share_day_close")) { Icon(Icons.Filled.Close, sp.texts.close) }
                Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                    // As large as fits, whichever side is short.
                    Box(Modifier.aspectRatio(DayPicture.WIDTH.toFloat() / DayPicture.HEIGHT)) {
                        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(Brand.Navy), contentAlignment = Alignment.Center) {
                            val shown = picture
                            if (shown != null) Crossfade(shown, label = "picture") { Image(it.image, sp.texts.shareYourDay, Modifier.fillMaxSize()) }
                            else if (failed) Text(sp.texts.couldntMakeThePicture, Modifier.padding(24.dp), color = Color.White, textAlign = TextAlign.Center)
                            else CircularProgressIndicator(color = Color.White)
                        }
                        // On the corner, off the words. It's the app's, never on the picture that's sent.
                        Surface(onClick = { Usage.tap("share_day_another"); haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); turn++ },
                            Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-14).dp).size(48.dp).testTag("share_day_another"),
                            enabled = !making, shape = CircleShape, color = Color.White, shadowElevation = 6.dp) {
                            Box(contentAlignment = Alignment.Center) {
                                if (making && picture != null) CircularProgressIndicator(Modifier.size(22.dp), color = Brand.Blue, strokeWidth = 2.5.dp)
                                else Icon(Icons.Filled.Refresh, sp.texts.anotherPicture, Modifier.size(26.dp), tint = Brand.Blue)
                            }
                        }
                    }
                }
                Button(onClick = {
                    picture?.let {
                        Usage.tap("share_day_send", mapOf("style" to it.look.style.name.lowercase()))
                        sharePicture(context, it.file, sp.texts.shareYourDay)
                    }
                }, Modifier.fillMaxWidth().heightIn(min = 58.dp).testTag("share_day_send"), enabled = picture != null && !making,
                    shape = RoundedCornerShape(16.dp), colors = Look.blueButton()) {
                    Icon(Icons.Filled.Share, null, Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(sp.texts.shareEvent, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}

private fun sharePicture(context: Context, picture: Uri, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, picture)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The share sheet itself may read it too, to show it.
    send.clipData = ClipData.newRawUri("", picture)
    Usage.shareOpened("day")
    context.startActivity(Intent.createChooser(send, title))
}

/** Draws DayPicture into a file that other apps may read once it's shared with them. */
private fun dayPicture(context: Context, day: DayInsights, map: ResortMap?, look: DayPictureLook, place: String?, date: String, sp: Speech): MadePicture {
    val faces = mapOf(PictureFont.DISPLAY to R.font.anton, PictureFont.BOLD to R.font.manrope_bold, PictureFont.SEMIBOLD to R.font.manrope_semibold)
        .mapValues { ResourcesCompat.getFont(context, it.value) }
    val letters = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    val art = DayPicture.art(day, map, look, place, date, sp) { text, font, size ->
        letters.typeface = faces[font]
        letters.textSize = size.toFloat()
        letters.measureText(text).toDouble()
    }
    val bitmap = Bitmap.createBitmap(DayPicture.WIDTH, DayPicture.HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    art.shapes.forEach { draw(it, canvas) }
    for (t in art.texts) {
        letters.typeface = faces[t.font]
        letters.textSize = t.size.toFloat()
        letters.letterSpacing = (t.spacing / t.size).toFloat()
        letters.color = t.color.toInt()
        canvas.drawText(t.text, t.x.toFloat(), t.y.toFloat(), letters)
    }
    // The logo with white letters: the picture is always night.
    val night = Configuration(context.resources.configuration).apply {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
    }
    val logo = BitmapFactory.decodeResource(context.createConfigurationContext(night).resources, R.drawable.pistio_logo)
    canvas.drawBitmap(logo, null, RectF(art.logoX.toFloat(), art.logoY.toFloat(), (art.logoX + art.logoWidth).toFloat(), (art.logoY + art.logoHeight).toFloat()),
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

    val folder = File(context.cacheDir, "share-day")
    folder.deleteRecursively() // the one made before
    folder.mkdirs()
    val file = File(folder, DayPicture.fileName(place))
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return MadePicture(FileProvider.getUriForFile(context, "${context.packageName}.share", file), bitmap.asImageBitmap(), look)
}

private fun draw(s: ArtShape, canvas: Canvas) {
    val path = Path()
    for (p in s.steps) when (p.kind) {
        ArtStep.MOVE -> path.moveTo(p.x.toFloat(), p.y.toFloat())
        ArtStep.LINE -> path.lineTo(p.x.toFloat(), p.y.toFloat())
        ArtStep.CURVE -> path.cubicTo(p.x1.toFloat(), p.y1.toFloat(), p.x2.toFloat(), p.y2.toFloat(), p.x.toFloat(), p.y.toFloat())
        else -> path.close()
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    if (s.fill != 0L) {
        if (s.fillEnd == 0L) paint.color = s.fill.toInt()
        else paint.shader = LinearGradient(0f, s.top.toFloat(), 0f, s.bottom.toFloat(), s.fill.toInt(), s.fillEnd.toInt(), Shader.TileMode.CLAMP)
        canvas.drawPath(path, paint)
    }
    if (s.line != 0L) {
        paint.shader = null
        paint.color = s.line.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s.width.toFloat()
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(path, paint)
    }
}
