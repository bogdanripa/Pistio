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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.DayPicture
import app.pistio.core.activity.PictureFont
import app.pistio.core.i18n.Speech
import app.pistio.core.social.ArtShape
import app.pistio.core.social.ArtStep
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Share your day" under the day's map: makes the picture (DayPicture, the same as on the iPhone) and opens the phone's share sheet. */
@Composable
internal fun ShareDayButton(day: DayInsights, place: String?, date: String, sp: Speech, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var making by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Button(onClick = {
            Usage.tap("share_day")
            if (!making) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                making = true
                failed = false
                scope.launch {
                    try {
                        val picture = withContext(Dispatchers.Default) { dayPicture(context, day, place, date, sp) }
                        sharePicture(context, picture, sp.texts.shareYourDay)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed = true
                        Diag.log("share_day", "failed", mapOf("error" to e.toString()), level = "error")
                    } finally {
                        making = false
                    }
                }
            }
        }, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("share_day"), shape = RoundedCornerShape(16.dp), colors = Look.blueButton(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            // Same width while it's made, so nothing jumps.
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                if (making) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(Icons.Filled.Share, null, Modifier.size(22.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(sp.texts.shareYourDay, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
        }
        if (failed) Text(sp.texts.couldntMakeThePicture, Modifier.padding(top = 6.dp), color = Brand.Signal, style = MaterialTheme.typography.bodyMedium)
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
private fun dayPicture(context: Context, day: DayInsights, place: String?, date: String, sp: Speech): Uri {
    val faces = mapOf(PictureFont.DISPLAY to R.font.anton, PictureFont.BOLD to R.font.manrope_bold, PictureFont.SEMIBOLD to R.font.manrope_semibold)
        .mapValues { ResourcesCompat.getFont(context, it.value) }
    val letters = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    val art = DayPicture.art(day, place, date, sp) { text, font, size ->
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
    bitmap.recycle()
    return FileProvider.getUriForFile(context, "${context.packageName}.share", file)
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
