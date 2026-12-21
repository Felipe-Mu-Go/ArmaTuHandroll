package com.armatuhandroll.ui.screens.admin

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.text.StaticLayout
import android.text.TextPaint
import com.armatuhandroll.domain.model.AdminOrder

internal fun AdminOrder.ticketText(): String = listOf(
    "ARMA TU HANDROLL", "COMANDA DE COCINA", orderNumber, dateTime, customerName,
    "", products.replace(" | ", "\n\n"), "", "Unidades: $totalQuantity", "Tiempo estimado: $estimatedTime"
).joinToString("\n")

internal fun printTicket(context: Context, order: AdminOrder) {
    val manager = checkNotNull(context.getSystemService(PrintManager::class.java))
    val title = "Comanda ${order.orderNumber}"
    manager.print(title, KitchenTicket(context, title, order.ticketText()), null)
}

private class KitchenTicket(
    private val context: Context, private val title: String, private val text: String
) : PrintDocumentAdapter() {
    private var attributes: PrintAttributes? = null
    private lateinit var layout: StaticLayout
    private val lines = mutableListOf<IntRange>()

    override fun onLayout(
        oldAttributes: PrintAttributes?, newAttributes: PrintAttributes, signal: CancellationSignal,
        callback: LayoutResultCallback, extras: Bundle?
    ) {
        if (signal.isCanceled) return callback.onLayoutCancelled()
        val preview = PrintedPdfDocument(context, newAttributes)
        val rect = try { preview.pageContentRect } finally { preview.close() }
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 13f }
        if (rect.width() < 36 || rect.height() < 36) return callback.onLayoutFailed("Papel demasiado pequeño")
        layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, rect.width()).build()
        attributes = newAttributes
        lines.clear()
        var start = 0
        for (i in 1 until layout.lineCount) {
            if (layout.getLineBottom(i) - layout.getLineTop(start) > rect.height()) {
                lines.add(start until i)
                start = i
            }
        }
        lines.add(start until layout.lineCount)
        callback.onLayoutFinished(PrintDocumentInfo.Builder("$title.pdf")
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(lines.size).build(), oldAttributes != newAttributes)
    }

    override fun onWrite(
        pages: Array<out PageRange>, destination: ParcelFileDescriptor, signal: CancellationSignal,
        callback: WriteResultCallback
    ) {
        val written = mutableListOf<PageRange>()
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(destination).use { output ->
                val pdf = PrintedPdfDocument(context, checkNotNull(attributes))
                try {
                    lines.forEachIndexed { pageNo, range ->
                        if (signal.isCanceled) return callback.onWriteCancelled()
                        if (pages.none { pageNo in it.start..it.end }) return@forEachIndexed
                        val page = pdf.startPage(pageNo)
                        try {
                            val top = layout.getLineTop(range.first)
                            page.canvas.clipRect(0, 0, layout.width, layout.getLineBottom(range.last) - top)
                            page.canvas.translate(0f, -top.toFloat())
                            layout.draw(page.canvas)
                        } finally {
                            pdf.finishPage(page)
                        }
                        written.add(PageRange(pageNo, pageNo))
                    }
                    pdf.writeTo(output)
                } finally {
                    pdf.close()
                }
            }
        } catch (_: Exception) {
            return callback.onWriteFailed("No se pudo crear la comanda")
        }
        if (signal.isCanceled) callback.onWriteCancelled() else callback.onWriteFinished(written.toTypedArray())
    }
}
