package com.zuhaib.mrdiary

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.text.TextPaint
import android.text.TextUtils
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * A4 "Order Booking Slip": distributor ke invoice jaise khaano wala table, black & white, print ke liye.
 * Yeh invoice NAHI hai — upar aur neeche saaf likha hai ke asli invoice distributor jaari karega.
 */
class BookingSlip(
    private val slipNo: Long,
    private val store: String,
    private val area: String,
    private val owner: String,
    private val phone: String,
    private val date: Long,
    private val items: List<OrderItem>,
    private val note: String,
    private val sender: String,
    private val whtRate: Double      // 0 = WHT ki line nahi, warna 0.5 ya 2.5 (%)
) {
    // A4 points
    private val PW = 595f
    private val PH = 842f
    private val L = 30f
    private val R = PW - 30f
    private val ROW = 22f
    private val PER_PAGE = 22

    private val gross = items.sumOf { it.gross }
    private val disc = items.sumOf { it.discAmt }
    private val net = gross - disc
    private val wht = if (whtRate > 0) Math.round(net * whtRate / 100.0 * 100) / 100.0 else 0.0
    private val total = net + wht

    // Column boundaries (x positions of vertical lines)
    private val cols = floatArrayOf(L, 52f, 228f, 290f, 338f, 372f, 432f, 468f, 518f, R)
    private val heads = listOf("S#", "ITEM", "BATCH & EXP", "TP / RATE", "QTY", "GROSS AMT", "DISC %", "DISCOUNT", "NET")

    private fun p(size: Float, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT, color: Int = Color.BLACK) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; textAlign = align
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

    private val line = Paint().apply { color = Color.BLACK; strokeWidth = 0.8f; style = Paint.Style.STROKE }
    private val thin = Paint().apply { color = 0xFF9E9E9E.toInt(); strokeWidth = 0.5f }
    private val shade = Paint().apply { color = 0xFFE0E0E0.toInt(); style = Paint.Style.FILL }

    private fun fit(s: String, tp: TextPaint, w: Float) = TextUtils.ellipsize(s, tp, w, TextUtils.TruncateAt.END).toString()

    private fun pages(): List<List<IndexedValue<OrderItem>>> =
        items.withIndex().toList().chunked(PER_PAGE).ifEmpty { listOf(emptyList()) }

    private fun drawPage(c: Canvas, rows: List<IndexedValue<OrderItem>>, pageNo: Int, pageCount: Int) {
        c.drawColor(Color.WHITE)
        val last = pageNo == pageCount

        // ---- top line ----
        c.drawText("Slip# ${slipNo}   Banaya: ${Fmt.dateTime(System.currentTimeMillis())}   Page# $pageNo/$pageCount",
            R, 30f, p(7.5f, align = Paint.Align.RIGHT, color = 0xFF555555.toInt()))
        c.drawText("ORDER BOOKING SLIP", PW / 2f, 56f, p(18f, true, Paint.Align.CENTER))
        c.drawText("(Sales invoice nahi — asli invoice distributor jaari karega)", PW / 2f, 69f,
            p(8f, align = Paint.Align.CENTER, color = 0xFF555555.toInt()))

        // ---- party box ----
        val bt = 78f; val bb = 168f
        c.drawRect(L, bt, R, bb, line)
        val mid = 330f
        c.drawText("SLIP# $slipNo", L + 8f, bt + 18f, p(12f, true))
        c.drawText("Date: ${Fmt.date(date)}", mid - 8f, bt + 18f, p(10f, true, Paint.Align.RIGHT))
        val pb = p(10.5f, true)
        c.drawText(fit("Party: $store", pb, mid - L - 14f), L + 8f, bt + 36f, pb)
        val pn = p(9.5f)
        var yy = bt + 52f
        if (area.isNotBlank()) { c.drawText(fit("Area: $area", pn, mid - L - 14f), L + 8f, yy, pn); yy += 15f }
        if (owner.isNotBlank()) { c.drawText(fit("Person: $owner", pn, mid - L - 14f), L + 8f, yy, pn); yy += 15f }
        if (phone.isNotBlank()) { c.drawText("Phone: $phone", L + 8f, yy, pn) }

        val rp = p(9.5f)
        c.drawText(fit("Booked by: ${sender.ifBlank { "Medical Representative" }}", rp, R - mid - 12f), mid + 8f, bt + 36f, rp)
        c.drawText("Type: Pharma", mid + 8f, bt + 52f, rp)
        c.drawText("Status: Booking (supply baqi)", mid + 8f, bt + 68f, rp)

        // ---- table head ----
        var y = bb + 12f
        val headH = 26f
        c.drawRect(L, y, R, y + headH, shade)
        c.drawRect(L, y, R, y + headH, line)
        val hp = p(7.5f, true, Paint.Align.CENTER)
        heads.forEachIndexed { i, h ->
            val cx = (cols[i] + cols[i + 1]) / 2f
            if (h.contains(" ") && cols[i + 1] - cols[i] < 60f) {
                val parts = h.split(" ", limit = 2)
                c.drawText(parts[0], cx, y + 11f, hp); c.drawText(parts[1], cx, y + 21f, hp)
            } else c.drawText(h, cx, y + 16f, hp)
        }
        y += headH

        // ---- rows ----
        val top = y
        val tp = p(8.5f); val tr = p(8.5f, align = Paint.Align.RIGHT); val tc = p(8.5f, align = Paint.Align.CENTER)
        rows.forEach { (i, it) ->
            val ty = y + 15f
            fun rt(col: Int, s: String) = c.drawText(s, cols[col + 1] - 4f, ty, tr)
            c.drawText("${i + 1}", (cols[0] + cols[1]) / 2f, ty, tc)
            c.drawText(fit(it.name.uppercase(), tp, cols[2] - cols[1] - 8f), cols[1] + 4f, ty, tp)
            rt(3, Fmt.n(it.price))
            rt(4, "${it.qty}")
            rt(5, Fmt.n(it.gross))
            rt(6, if (it.disc > 0) "${Fmt.plain(it.disc)}%" else "0")
            rt(7, if (it.discAmt > 0) Fmt.n(it.discAmt) else "0")
            rt(8, Fmt.n(it.net))
            y += ROW
            c.drawLine(L, y, R, y, thin)
        }
        // khaali jagah: kam se kam 4 lines taake haath se likha ja sake (batch & exp)
        val minBottom = top + ROW * Math.max(rows.size, if (last) Math.min(PER_PAGE, rows.size + 3) else rows.size)
        while (y < minBottom - 0.5f) { y += ROW; c.drawLine(L, y, R, y, thin) }
        for (x in cols) c.drawLine(x, top - headH, x, y, line)
        c.drawRect(L, top - headH, R, y, line)

        if (!last) {
            c.drawText("…agla page", R, y + 16f, p(8.5f, align = Paint.Align.RIGHT))
            footer(c); return
        }

        // ---- totals strip ----
        val sh = 20f
        c.drawRect(L, y, R, y + sh, shade)
        c.drawRect(L, y, R, y + sh, line)
        val sb = p(8.5f, true); val sbr = p(8.5f, true, Paint.Align.RIGHT)
        c.drawText("Items: ${items.size}", cols[0] + 6f, y + 14f, sb)
        c.drawText("<<SLIP# $slipNo>>", cols[2] + 4f, y + 14f, p(8f, true))
        c.drawText("${items.sumOf { it.qty }}", cols[5] - 4f, y + 14f, sbr)
        c.drawText(Fmt.n(gross), cols[6] - 4f, y + 14f, sbr)
        c.drawText(Fmt.n(disc), cols[8] - 4f, y + 14f, sbr)
        c.drawText(Fmt.n(net), cols[9] - 4f, y + 14f, sbr)
        y += sh

        val vr = p(9.5f, align = Paint.Align.RIGHT)
        if (whtRate > 0) {
            y += 16f
            c.drawText("Withholding / Advance Tax u/s 236H @ ${"%.2f".format(java.util.Locale.US, whtRate)}% on ${Fmt.n(net)} (andaza)", cols[8] - 8f, y, vr)
            c.drawText(Fmt.n(wht), R - 4f, y, vr)
        }
        y += 20f
        c.drawText("Total in words: ${Words.rupees(total)}", L, y, p(9f))
        c.drawText("TOTAL: ${Fmt.n(total)}", R - 4f, y, p(12f, true, Paint.Align.RIGHT))
        y += 6f
        c.drawLine(L, y, R, y, line)

        if (note.isNotBlank()) {
            y += 16f
            c.drawText(fit("Note: $note", p(9f), R - L), L, y, p(9f))
        }

        // ---- signatures ----
        y = Math.max(y + 70f, 700f)
        val sp = p(9.5f, true, Paint.Align.CENTER)
        c.drawLine(R - 230f, y, R - 130f, y, line); c.drawText("Cust. Sign", R - 180f, y + 14f, sp)
        c.drawLine(R - 100f, y, R, y, line); c.drawText("Booked by", R - 50f, y + 14f, sp)
        footer(c)
    }

    private fun footer(c: Canvas) {
        c.drawText("Yeh sirf order booking slip hai. Maal, batch aur qeemat distributor ke invoice ke mutabiq hogi.",
            PW / 2f, PH - 24f, p(7.5f, align = Paint.Align.CENTER, color = 0xFF555555.toInt()))
    }

    fun pdf(ctx: Context): File {
        val doc = PdfDocument()
        val ps = pages()
        ps.forEachIndexed { i, rows ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(PW.toInt(), PH.toInt(), i + 1).create())
            drawPage(page.canvas, rows, i + 1, ps.size)
            doc.finishPage(page)
        }
        val dir = File(ctx.filesDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val safe = store.replace(Regex("[^A-Za-z0-9]+"), "_").take(30).trim('_')
        val f = File(dir, "Booking_Slip_${safe}_$slipNo.pdf")
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }

    companion object {
        /** Phone ka print screen kholo: printer chuno ya "Save as PDF" */
        fun print(a: BaseActivity, f: File, job: String) {
            val pm = a.getSystemService(Context.PRINT_SERVICE) as PrintManager
            val adapter = object : PrintDocumentAdapter() {
                override fun onLayout(old: PrintAttributes?, new: PrintAttributes?, cancel: CancellationSignal?,
                                      cb: LayoutResultCallback, extras: Bundle?) {
                    if (cancel?.isCanceled == true) { cb.onLayoutCancelled(); return }
                    cb.onLayoutFinished(PrintDocumentInfo.Builder(f.name)
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true)
                }
                override fun onWrite(pages: Array<out PageRange>?, dest: ParcelFileDescriptor, cancel: CancellationSignal?,
                                     cb: WriteResultCallback) {
                    try {
                        FileInputStream(f).use { inp -> FileOutputStream(dest.fileDescriptor).use { inp.copyTo(it) } }
                        cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                    } catch (e: Exception) { cb.onWriteFailed(e.message) }
                }
            }
            pm.print(job, adapter, PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
        }
    }
}

/** Raqam ko angrezi lafzon mein: 4705 -> "Four Thousand Seven Hundred Five Only" */
object Words {
    private val ones = listOf("", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten",
        "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen")
    private val tens = listOf("", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety")

    private fun below1000(n: Int): String {
        val out = ArrayList<String>()
        if (n >= 100) out.add(ones[n / 100] + " Hundred")
        val r = n % 100
        if (r in 1..19) out.add(ones[r])
        else if (r >= 20) out.add((tens[r / 10] + " " + ones[r % 10]).trim())
        return out.joinToString(" ")
    }

    fun number(v: Long): String {
        if (v == 0L) return "Zero"
        var n = v
        val parts = ArrayList<String>()
        listOf(1_000_000_000L to "Billion", 1_000_000L to "Million", 1_000L to "Thousand").forEach { (d, w) ->
            if (n >= d) { parts.add(below1000((n / d).toInt()) + " " + w); n %= d }
        }
        if (n > 0) parts.add(below1000(n.toInt()))
        return parts.joinToString(" ")
    }

    fun rupees(v: Double): String {
        val r = Math.round(v * 100)
        val whole = r / 100; val paisa = (r % 100).toInt()
        return number(whole) + (if (paisa > 0) " and ${below1000(paisa)} Paisa" else "") + " Only"
    }
}
