package com.harnessmobile.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.harnessmobile.app.llm.ImageData
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * Anexar arquivos: text files (txt, md, csv, json, html, código) go in as text; a PDF goes in as pictures of its
 * first pages (Android has no PDF text extractor, and vision models read pages well). Held until the message is sent.
 */
class DocAttachments(private val context: Context) {
    class Doc(val id: String, val name: String, val text: String, val pages: List<ImageData>, val thumb: String?)

    private val items = linkedMapOf<String, Doc>()

    fun add(uri: Uri): Doc {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "arquivo"
        val mime = resolver.getType(uri).orEmpty()
        val doc = if (mime == "application/pdf" || name.endsWith(".pdf", true)) pdf(uri, name) else text(uri, name)
        items[doc.id] = doc
        return doc
    }

    private fun text(uri: Uri, name: String): Doc {
        val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalArgumentException("Não consegui ler $name")
        if (raw.take(2_000).count { it == 0.toByte() } > 2) throw IllegalArgumentException("$name não é um arquivo de texto nem PDF")
        val s = String(raw, Charsets.UTF_8)
        val text = if (s.length > MAX_CHARS) s.take(MAX_CHARS) + "\n…[arquivo cortado: ${s.length - MAX_CHARS} caracteres a mais]" else s
        return Doc(UUID.randomUUID().toString(), name, text, emptyList(), badge(name.substringAfterLast('.', "TXT").uppercase().take(4)))
    }

    private fun pdf(uri: Uri, name: String): Doc {
        val fd = context.contentResolver.openFileDescriptor(uri, "r") ?: throw IllegalArgumentException("Não consegui abrir $name")
        val pages = mutableListOf<ImageData>()
        var total = 0
        var thumb: String? = null
        fd.use { PdfRenderer(it).use { r ->
            total = r.pageCount
            for (i in 0 until minOf(MAX_PAGES, r.pageCount)) r.openPage(i).use { page ->
                val scale = 1280f / maxOf(page.width, page.height)
                val bmp = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val jpg = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
                pages += ImageData(Base64.encodeToString(jpg, Base64.NO_WRAP), "image/jpeg")
                if (i == 0) {
                    val small = Bitmap.createScaledBitmap(bmp, 96, (96f * bmp.height / bmp.width).toInt().coerceAtLeast(1), true)
                    thumb = "data:image/jpeg;base64," + Base64.encodeToString(ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 70, it) }.toByteArray(), Base64.NO_WRAP)
                }
            }
        } }
        val note = "PDF com $total página(s); seguem como imagens as ${pages.size} primeiras."
        return Doc(UUID.randomUUID().toString(), name, note, pages, thumb ?: badge("PDF"))
    }

    fun take(ids: Collection<String>): List<Doc> = ids.mapNotNull { items.remove(it) }
    fun remove(id: String) { items.remove(id) }

    /** A small labelled square standing in for a thumbnail. */
    private fun badge(label: String): String {
        val svg = "<svg xmlns='http://www.w3.org/2000/svg' width='96' height='96'><rect width='96' height='96' rx='12' fill='#1c1c1f'/>" +
            "<text x='48' y='56' font-family='monospace' font-size='22' fill='#ededef' text-anchor='middle'>$label</text></svg>"
        return "data:image/svg+xml;base64," + Base64.encodeToString(svg.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        const val MAX_CHARS = 60_000
        const val MAX_PAGES = 4
    }
}
