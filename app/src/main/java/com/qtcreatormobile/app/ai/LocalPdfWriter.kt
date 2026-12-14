package com.qtcreatormobile.app.ai

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream

/** Exportação local de texto estruturado para PDF A4, sem serviço ou aplicação externa. */
object LocalPdfWriter {
    fun write(destination: File, title: String, content: String) {
        require(destination.extension.equals("pdf", ignoreCase = true)) { "O destino tem de terminar em .pdf." }
        require(content.isNotBlank()) { "O PDF não pode ficar vazio." }
        require(content.length <= 500_000) { "O conteúdo excede o limite de 500 KB." }
        destination.parentFile?.mkdirs()
        check(destination.parentFile?.isDirectory == true) { "Não foi possível criar a pasta de destino." }

        val document = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 48f
        val maxWidth = pageWidth - margin * 2
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(34, 38, 42)
            textSize = 11.5f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val heading = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(20, 28, 36)
            textSize = 21f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        val footer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.GRAY
            textSize = 9f
        }
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var y = 0f

        fun openPage() {
            pageNumber += 1
            page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            page!!.canvas.drawColor(android.graphics.Color.WHITE)
            y = 58f
        }
        fun closePage() {
            val current = page ?: return
            current.canvas.drawText("QT Creator Mobile  ·  $pageNumber", margin, pageHeight - 26f, footer)
            document.finishPage(current)
            page = null
        }
        fun ensureSpace(height: Float) {
            if (page == null) openPage()
            if (y + height > pageHeight - 54f) {
                closePage()
                openPage()
            }
        }
        fun drawWrapped(text: String, paint: Paint, lineHeight: Float, indent: Float = 0f) {
            var remaining = text
            if (remaining.isEmpty()) {
                ensureSpace(lineHeight)
                y += lineHeight
                return
            }
            while (remaining.isNotEmpty()) {
                val count = paint.breakText(remaining, true, maxWidth - indent, null).coerceAtLeast(1)
                var split = count
                if (count < remaining.length) {
                    val space = remaining.lastIndexOf(' ', count.coerceAtMost(remaining.length - 1))
                    if (space > 0) split = space
                }
                val line = remaining.substring(0, split).trim()
                ensureSpace(lineHeight)
                page!!.canvas.drawText(line, margin + indent, y, paint)
                y += lineHeight
                remaining = remaining.substring(split).trimStart()
            }
        }

        try {
            openPage()
            drawWrapped(title.ifBlank { "Documento" }, heading, 30f)
            y += 10f
            val paragraphs = content
                .replace("\r\n", "\n")
                .lineSequence()
                .map { line ->
                    line.trim()
                        .replace(Regex("^#{1,6}\\s*"), "")
                        .replace("**", "")
                        .replace("__", "")
                        .replace("`", "")
                }
                .toList()
            for (paragraph in paragraphs) {
                val cleaned = paragraph.trim()
                if (cleaned.isEmpty()) {
                    y += 7f
                    continue
                }
                val isHeading = cleaned.length < 100 && (
                    cleaned.startsWith("## ") || cleaned.startsWith("# ") ||
                        cleaned.endsWith(":")
                    )
                if (isHeading) {
                    val header = Paint(heading).apply { textSize = 14f }
                    drawWrapped(cleaned.removePrefix("#").trim(), header, 21f)
                    y += 3f
                } else {
                    drawWrapped(cleaned, body, 17f)
                }
            }
            closePage()
            FileOutputStream(destination).use(document::writeTo)
        } finally {
            if (page != null) closePage()
            document.close()
        }
        check(destination.isFile && destination.length() > 0L) { "O PDF não foi criado." }
    }
}
