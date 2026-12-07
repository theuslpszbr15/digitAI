package com.harnessmobile.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import com.harnessmobile.app.llm.ImageData
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.max

/**
 * Images the user attached but has not sent yet. The full-size data stays native (it can be megabytes);
 * the web UI only gets a small thumbnail and an id.
 */
class ImageAttachments(private val context: Context) {
    class Attached(val id: String, val image: ImageData, val thumb: String)

    private val items = LinkedHashMap<String, Attached>()

    @Synchronized
    fun add(uri: Uri): Attached {
        if (items.size >= MAX_ATTACHMENTS) throw IllegalStateException("No máximo $MAX_ATTACHMENTS imagens por mensagem")
        val full = decode(uri, MAX_EDGE)
        val small = Bitmap.createScaledBitmap(full, scaled(full.width, THUMB_EDGE), scaled(full.height, THUMB_EDGE, full.width), true)
        val attached = Attached(UUID.randomUUID().toString(), ImageData(encode(full, 82), "image/jpeg"), "data:image/jpeg;base64," + encode(small, 70))
        full.recycle()
        if (small !== full) small.recycle()
        items[attached.id] = attached
        return attached
    }

    @Synchronized
    fun take(ids: Collection<String>): List<Attached> = ids.mapNotNull { items.remove(it) }

    @Synchronized
    fun remove(id: String) {
        items.remove(id)
    }

    @Synchronized
    fun clear() = items.clear()

    private fun decode(uri: Uri, maxEdge: Int): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // ImageDecoder applies EXIF rotation and decodes straight to the target size, so big photos do not exhaust memory.
            val longest = max(info.size.width, info.size.height)
            val ratio = if (longest > maxEdge) maxEdge.toFloat() / longest else 1f
            decoder.setTargetSize(max(1, (info.size.width * ratio).toInt()), max(1, (info.size.height * ratio).toInt()))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    private fun scaled(side: Int, edge: Int, other: Int = side): Int {
        val longest = max(side, other)
        return if (longest <= edge) side else max(1, (side.toLong() * edge / longest).toInt())
    }

    private fun encode(bitmap: Bitmap, quality: Int): String {
        val out = ByteArrayOutputStream()
        // JPEG has no alpha; transparent PNGs would turn black without a white background.
        val flat = if (bitmap.hasAlpha()) {
            Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
                android.graphics.Canvas(it).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
            }
        } else bitmap
        flat.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (flat !== bitmap) flat.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        const val MAX_ATTACHMENTS = 4
        const val MAX_EDGE = 1280
        const val THUMB_EDGE = 160
    }
}
