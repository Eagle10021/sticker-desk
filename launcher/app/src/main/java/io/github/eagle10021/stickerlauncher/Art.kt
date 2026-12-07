package io.github.eagle10021.stickerlauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Pictures chosen for stickers and the buddy, copied into the app and only resized. */
object Art {
    private val cache = LruCache<String, ImageBitmap>(32)
    private fun folder(context: Context) = File(context.filesDir, "art").apply { mkdirs() }

    fun save(context: Context, uri: Uri): String? = runCatching {
        val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > 640) decoder.setTargetSize(info.size.width * 640 / longest, info.size.height * 640 / longest)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val name = UUID.randomUUID().toString() + ".png"
        // PNG keeps see-through backgrounds.
        File(folder(context), name).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        name
    }.getOrNull()

    fun fromLines(context: Context, lines: List<io.github.eagle10021.stickerlauncher.PenLine>): String? = runCatching {
        val side = 600f
        val all = lines.flatMap { line -> (line.points.indices step 3).map { line.points[it] to line.points[it + 1] } }
        val left = all.minOf { it.first }; val right = all.maxOf { it.first }
        val top = all.minOf { it.second }; val bottom = all.maxOf { it.second }
        val span = maxOf(right - left, bottom - top).coerceAtLeast(0.01f)
        val padding = 30f
        val scale = (side - 2 * padding) / span
        val picture = Bitmap.createBitmap(side.toInt(), side.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(picture)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { strokeCap = android.graphics.Paint.Cap.ROUND; style = android.graphics.Paint.Style.STROKE }
        val density = context.resources.displayMetrics.density
        val cx = (side - (right - left) * scale) / 2; val cy = (side - (bottom - top) * scale) / 2
        lines.forEach { line ->
            paint.color = line.color
            val p = line.points
            var i = 3
            while (i + 2 < p.size) {
                paint.strokeWidth = line.width * density * 1.6f * (0.35f + 0.9f * (p[i - 1] + p[i + 2]) / 2)
                canvas.drawLine(cx + (p[i - 3] - left) * scale, cy + (p[i - 2] - top) * scale, cx + (p[i] - left) * scale, cy + (p[i + 1] - top) * scale, paint)
                i += 3
            }
        }
        val name = UUID.randomUUID().toString() + ".png"
        File(folder(context), name).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        name
    }.getOrNull()

    fun cached(name: String): ImageBitmap? = if (name.isEmpty()) null else cache.get(name)

    fun load(context: Context, name: String): ImageBitmap? {
        if (name.isEmpty()) return null
        cache.get(name)?.let { return it }
        return BitmapFactory.decodeFile(File(folder(context), name).path)?.asImageBitmap()?.also { cache.put(name, it) }
    }

    fun delete(context: Context, name: String) {
        if (name.isEmpty()) return
        cache.remove(name)
        File(folder(context), name).delete()
    }
}

@Composable
fun rememberArt(name: String): ImageBitmap? {
    val context = LocalContext.current
    val state by produceState(Art.cached(name), name) { value = withContext(Dispatchers.IO) { Art.load(context, name) } }
    return state
}

/** Opens Android's photo picker, which needs no storage permission, and hands back the saved copy. */
@Composable
fun rememberPicker(saved: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(saved)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            withContext(Dispatchers.IO) { Art.save(context, uri) }?.let { current(it) }
        }
    }
    return { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}
