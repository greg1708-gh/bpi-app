package au.bpi.inspect.report

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import au.bpi.inspect.BpiApp
import au.bpi.inspect.data.Contact
import au.bpi.inspect.data.Finding
import au.bpi.inspect.data.ItemResult
import au.bpi.inspect.data.J
import au.bpi.inspect.data.Job
import au.bpi.inspect.data.Photo
import au.bpi.inspect.data.Templates
import au.bpi.inspect.ui.fmtDay
import au.bpi.inspect.ui.fmtTime
import au.bpi.inspect.ui.loadBitmap
import java.io.File
import java.io.FileOutputStream

/** Report sections that can be switched off on the Report screen. */
object Sections {
    val all = listOf(
        "Summary", "Major defects", "Safety hazards", "Minor defects", "Timber pest findings",
        "Conducive conditions", "Photos", "Items with no significant defects", "Trades to consult",
        "Limitations & areas not inspected", "Terms & conditions"
    )
}

/** Everything the report needs about one job. */
class ReportData(
    val job: Job, val client: Contact?, val agent: Contact?,
    val results: List<ItemResult>, val findings: List<Finding>, val photos: List<Photo>
) {
    val props = J.map(job.propsJson)
    val off = J.list(props["_off"] ?: "[]").toSet()
    fun on(section: String) = section !in off
    val summaryNote = props["_summary"] ?: ""

    /** Areas in report order. */
    val areas: List<String> = buildList {
        if (Templates.hasBuilding(job)) addAll(J.list(job.areaOrderJson).ifEmpty { Templates.defaultAreaOrder })
        if (Templates.hasPest(job)) { add(Templates.PEST_AREA); add(Templates.COND_AREA) }
    }

    fun areaTitle(a: String) = when (a) {
        Templates.PEST_AREA -> "Timber pest activity & damage"
        Templates.COND_AREA -> "Conditions conducive to timber pest attack"
        else -> a
    }

    /** Items not yet rated, and N/I items without a reason: shown as warnings before sending. */
    fun unfinished(): List<String> {
        val out = mutableListOf<String>()
        areas.forEach { a ->
            if (a == "Interior") {
                J.list(job.roomsJson).forEach { r ->
                    val left = Templates.roomItems(r).count { i -> results.none { it.area == a && it.room == r && it.item == i } }
                    if (left > 0) out += "Interior › $r: $left item${if (left == 1) "" else "s"} not checked"
                }
            } else {
                val left = Templates.areaItems[a].orEmpty().count { i -> results.none { it.area == a && it.item == i } }
                if (left > 0) out += "${areaTitle(a)}: $left item${if (left == 1) "" else "s"} not checked"
            }
        }
        val noReason = results.count { it.rating == "N/I" && it.niReason.isBlank() }
        if (noReason > 0) out += "$noReason not-inspected item${if (noReason == 1) " has" else "s have"} no reason"
        return out
    }

    fun title(): String {
        val t = when (job.scope) {
            "General" -> "Inspection Report"
            "Building" -> "Building Inspection Report"
            "Timber pest" -> "Timber Pest Inspection Report"
            else -> "Building & Timber Pest Inspection Report"
        }
        return "${job.purpose} $t"
    }

    fun standards(): String = when (job.scope) {
        "General" -> "In accordance with ${Templates.AS_GENERAL}"
        "Building" -> "In accordance with ${Templates.AS_BUILDING}"
        "Timber pest" -> "In accordance with ${Templates.AS_PEST}"
        else -> "In accordance with ${Templates.AS_BUILDING} and ${Templates.AS_PEST}"
    }

    fun fileName(): String {
        val safe = job.address.replace(Regex("[\\\\/:*?\"<>|]"), "-").trim().ifBlank { "Job ${job.id}" }
        return "Inspection Report - $safe - ${fmtDay(job.dateEpochDay)}.pdf"
    }

    companion object {
        suspend fun load(jobId: Long): ReportData? {
            val db = BpiApp.instance.db
            val job = db.jobs().get(jobId) ?: return null
            return ReportData(
                job, job.clientId?.let { db.contacts().get(it) }, job.agentId?.let { db.contacts().get(it) },
                db.results().listFor(jobId), db.findings().listFor(jobId), db.photos().listFor(jobId)
            )
        }
    }
}

/** Builds the report PDF (A4) from a job. */
class ReportBuilder(private val ctx: Context, private val d: ReportData) {
    private val prefs = BpiApp.instance.prefs
    private val W = 595f; private val H = 842f
    private val M = 40f; private val CW = W - 2 * M
    private val TOP = 50f; private val BOTTOM = H - 46f
    private val photoPx = if (prefs.photoSize.value == "High") 1400 else 900
    private val bitmaps = HashMap<String, Bitmap?>()

    private val ink = Color.rgb(22, 24, 29)
    private val muted = Color.rgb(90, 92, 99)
    private val accent = Color.rgb(185, 59, 11)
    private val line = Color.rgb(217, 214, 204)
    private val tint = Color.rgb(244, 243, 239)

    private fun clsColor(cls: String) = when (cls) {
        "Major" -> accent; "Minor" -> Color.rgb(30, 79, 168); "Safety" -> Color.rgb(201, 138, 18)
        "Pest" -> Color.rgb(91, 58, 140); "Cond" -> Color.rgb(15, 94, 94); else -> muted
    }
    private fun clsLabel(cls: String) = when (cls) {
        "Major" -> "MAJOR DEFECT"; "Minor" -> "MINOR DEFECT"; "Safety" -> "SAFETY HAZARD"
        "Pest" -> "TIMBER PEST"; "Cond" -> "CONDUCIVE CONDITION"; else -> cls.uppercase()
    }

    // ---- page machinery

    private lateinit var doc: PdfDocument
    private var page: PdfDocument.Page? = null
    private lateinit var c: Canvas
    private var y = TOP
    private var pageNo = 0
    private var totalPages = 0

    private fun newPage() {
        finishPage()
        pageNo++
        page = doc.startPage(PdfDocument.PageInfo.Builder(W.toInt(), H.toInt(), pageNo).create())
        c = page!!.canvas
        y = TOP
        // footer
        val f = paint(8f, color = muted)
        c.drawLine(M, H - 36f, W - M, H - 36f, stroke(line, 0.6f))
        c.drawText(listOf(prefs.businessName.value, d.job.address).filter { it.isNotBlank() }.joinToString("  ·  "), M, H - 24f, f)
        val pn = "Page $pageNo of ${if (totalPages > 0) totalPages else "?"}"
        c.drawText(pn, W - M - f.measureText(pn), H - 24f, f)
    }

    private fun finishPage() { page?.let { doc.finishPage(it) }; page = null }
    private fun ensure(h: Float) { if (page == null || y + h > BOTTOM) newPage() }

    private fun paint(size: Float, bold: Boolean = false, color: Int = ink) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    private fun stroke(color: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = w }
    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }

    private fun layout(text: String, p: TextPaint, width: Float): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, width.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(1.5f, 1f).build()

    /** Writes a paragraph, breaking across pages line by line. */
    private fun para(text: String, size: Float = 10f, bold: Boolean = false, color: Int = ink, indent: Float = 0f, after: Float = 6f) {
        if (text.isBlank()) return
        val l = layout(text, paint(size, bold, color), CW - indent)
        for (i in 0 until l.lineCount) {
            val top = l.getLineTop(i).toFloat(); val bot = l.getLineBottom(i).toFloat()
            ensure(bot - top)
            c.save()
            c.translate(M + indent, y - top)
            c.clipRect(0f, top, CW, bot)
            l.draw(c)
            c.restore()
            y += bot - top
        }
        y += after
    }

    private fun heading(text: String) {
        ensure(60f)
        y += 8f
        c.drawText(text, M, y + 14f, paint(15f, true))
        y += 22f
        c.drawLine(M, y, W - M, y, stroke(ink, 1.2f))
        y += 10f
    }

    private fun sub(text: String) {
        ensure(40f)
        y += 4f
        c.drawText(text.uppercase(), M, y + 10f, paint(9.5f, true, muted))
        y += 18f
    }

    private fun kvTable(rows: List<Pair<String, String>>, cols: Int = 2) {
        val colW = CW / cols
        val labelP = paint(7.5f, true, muted); val valP = paint(10f)
        rows.chunked(cols).forEach { row ->
            val h = row.maxOf { (_, v) -> layout(v.ifBlank { "—" }, valP, colW - 14f).height.toFloat() } + 22f
            ensure(h)
            row.forEachIndexed { i, (k, v) ->
                val x = M + i * colW
                c.drawRect(x, y, x + colW - 6f, y + h - 4f, fill(tint))
                c.drawText(k.uppercase(), x + 7f, y + 12f, labelP)
                c.save(); c.translate(x + 7f, y + 16f); layout(v.ifBlank { "—" }, valP, colW - 14f).draw(c); c.restore()
            }
            y += h
        }
        y += 6f
    }

    private fun bitmap(uri: String): Bitmap? = bitmaps.getOrPut(uri) { loadBitmap(ctx, Uri.parse(uri), photoPx) }

    private fun photoGrid(ps: List<Photo>) {
        if (!d.on("Photos") || ps.isEmpty()) return
        val gap = 10f; val w = (CW - gap) / 2f
        ps.chunked(2).forEach { row ->
            val bms = row.map { bitmap(it.uri) }
            val h = bms.maxOf { b -> if (b == null) 40f else w * b.height / b.width }.coerceAtMost(300f)
            ensure(h + 8f)
            bms.forEachIndexed { i, b ->
                val x = M + i * (w + gap)
                if (b == null) { c.drawRect(x, y, x + w, y + 40f, fill(tint)); c.drawText("Photo unavailable", x + 8f, y + 24f, paint(9f, color = muted)) }
                else {
                    val bw = b.width.toFloat(); val bh = b.height.toFloat()
                    val s = minOf(w / bw, h / bh)
                    val dw = bw * s; val dh = bh * s
                    c.drawBitmap(b, null, RectF(x, y, x + dw, y + dh), Paint(Paint.FILTER_BITMAP_FLAG))
                }
            }
            y += h + 8f
        }
    }

    private fun findingBlock(f: Finding) {
        val label = clsLabel(f.cls)
        val lp = paint(8f, true, Color.WHITE)
        ensure(70f)
        val tw = lp.measureText(label) + 12f
        c.drawRoundRect(M, y, M + tw, y + 15f, 3f, 3f, fill(clsColor(f.cls)))
        c.drawText(label, M + 6f, y + 10.8f, lp)
        val where = listOf(f.room, f.item).filter { it.isNotBlank() }.joinToString(" › ")
        if (where.isNotBlank()) c.drawText(where, M + tw + 8f, y + 11f, paint(9f, true, muted))
        y += 21f
        if (f.location.isNotBlank()) para("Location: ${f.location}", 9.5f, color = muted, after = 3f)
        para(f.text.ifBlank { "(No comment recorded.)" }, 10.5f, after = 4f)
        val tr = J.list(f.tradesJson)
        if (tr.isNotEmpty()) para("Recommendation: refer to a " + tr.joinToString(" and/or ") + " for further assessment and rectification.", 9.5f, bold = true, after = 6f)
        photoGrid(d.photos.filter { it.findingId == f.id })
        ensure(10f)
        c.drawLine(M, y, W - M, y, stroke(line, 0.6f))
        y += 10f
    }

    // ---- the report itself

    private fun render() {
        val job = d.job
        newPage()

        // Cover
        val logo = prefs.logoPath.value.takeIf { it.isNotBlank() && File(it).exists() }?.let { BitmapFactory.decodeFile(it) }
        if (logo != null) {
            val h = 56f; val w = h * logo.width / logo.height
            c.drawBitmap(logo, null, RectF(W - M - w.coerceAtMost(180f), y, W - M, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        c.drawText(prefs.businessName.value.ifBlank { "[Business name]" }.uppercase(), M, y + 12f, paint(10f, true, muted))
        val contactLine = listOf(prefs.phone.value, prefs.email.value, prefs.abn.value.takeIf { it.isNotBlank() }?.let { "ABN $it" } ?: "").filter { it.isNotBlank() }.joinToString("  ·  ")
        if (contactLine.isNotBlank()) c.drawText(contactLine, M, y + 26f, paint(8.5f, color = muted))
        y += 80f
        para(d.title(), 24f, bold = true, after = 4f)
        para(d.standards(), 10f, color = muted, after = 14f)
        para(job.address, 17f, bold = true, after = 14f)
        kvTable(
            listOf(
                "Inspection date" to fmtDay(job.dateEpochDay),
                "Time on site" to "${fmtTime(job.startMin)}–${fmtTime(job.startMin + job.durationMin)}",
                "Client" to (d.client?.name ?: ""),
                "Agent / referrer" to listOfNotNull(d.agent?.name, d.agent?.company?.takeIf { it.isNotBlank() }).joinToString(", "),
                "Inspector" to prefs.inspector.value,
                "Inspection purpose" to job.purpose
            )
        )
        if (job.purpose == "Special purpose" && job.specialScope.isNotBlank()) {
            sub("Special purpose scope")
            para(job.specialScope, 10.5f, after = 10f)
        }
        sub("Property details")
        kvTable(Templates.propertyFields.map { (k, _) -> k to (d.props[k] ?: "") })

        // Summary
        if (d.on("Summary")) {
            newPage()
            heading("Summary")
            val counts = listOf("Major" to "Major defects", "Safety" to "Safety hazards", "Minor" to "Minor defects", "Pest" to "Timber pest findings", "Cond" to "Conducive conditions")
                .filter { (k, _) -> Templates.hasPest(job) || k !in listOf("Pest", "Cond") }
            val bw = (CW - 8f * (counts.size - 1)) / counts.size
            ensure(56f)
            counts.forEachIndexed { i, (k, label) ->
                val x = M + i * (bw + 8f)
                c.drawRect(x, y, x + bw, y + 50f, fill(tint))
                c.drawRect(x, y, x + 4f, y + 50f, fill(clsColor(k)))
                c.drawText("${d.findings.count { it.cls == k }}", x + 12f, y + 26f, paint(20f, true, clsColor(k)))
                val l = layout(label, paint(8f, color = muted), bw - 16f)
                c.save(); c.translate(x + 12f, y + 31f); l.draw(c); c.restore()
            }
            y += 60f
            if (d.summaryNote.isNotBlank()) { sub("Inspector's summary"); para(d.summaryNote, 10.5f, after = 10f) }
            listOf("Major" to "Major defects", "Safety" to "Safety hazards").forEach { (k, label) ->
                val fs = d.findings.filter { it.cls == k }
                if (fs.isNotEmpty()) {
                    sub(label)
                    fs.forEach { f -> para("•  " + listOf(f.area, f.room, f.item).filter { it.isNotBlank() }.joinToString(" › ") + ": " + f.text.lineSequence().firstOrNull().orEmpty(), 10f, indent = 4f, after = 3f) }
                    y += 6f
                }
            }
            if (Templates.hasPest(job)) {
                sub("Timber pest summary")
                val r = d.results.filter { it.area == Templates.PEST_AREA }
                fun st(item: String) = when (r.firstOrNull { it.item == item }?.rating) { "Found" -> "Found – see findings"; "None found" -> "None visible at the time of inspection"; "N/I" -> "Not inspected"; else -> "Not recorded" }
                kvTable(listOf(
                    "Active termites" to st("Termite activity"), "Termite damage" to st("Termite damage"),
                    "Termite management system" to st("Termite management system"), "Borers & fungal decay" to st("Borers & fungal decay")
                ))
            }
            para("This summary is not the whole report. Read the full report, including the limitations and terms and conditions, before making any decision about the property.", 9f, color = muted)
        }

        // Findings, area by area
        val classOn = mapOf(
            "Major" to d.on("Major defects"), "Safety" to d.on("Safety hazards"), "Minor" to d.on("Minor defects"),
            "Pest" to d.on("Timber pest findings"), "Cond" to d.on("Conducive conditions")
        )
        val shownFindings = d.findings.filter { classOn[it.cls] != false }
        newPage()
        heading("Inspection findings")
        if (shownFindings.isEmpty()) para("No defects or findings were recorded.", 10.5f)
        d.areas.forEach { a ->
            val fs = shownFindings.filter { it.area == a }
            val okItems = d.results.filter { it.area == a && (it.rating == "OK" || it.rating == "None found") }
            if (fs.isEmpty() && (okItems.isEmpty() || !d.on("Items with no significant defects"))) return@forEach
            sub(d.areaTitle(a))
            fs.sortedBy { listOf("Major", "Safety", "Pest", "Cond", "Minor").indexOf(it.cls) }.forEach { findingBlock(it) }
            if (d.on("Items with no significant defects") && okItems.isNotEmpty()) {
                val names = okItems.map { if (it.room.isNotBlank()) "${it.room} – ${it.item}" else it.item }
                para((if (a == Templates.PEST_AREA || a == Templates.COND_AREA) "Nothing found at the time of inspection: " else "No significant defects observed: ") + names.joinToString("; ") + ".", 9f, color = muted, after = 10f)
            }
        }

        // Trades
        if (d.on("Trades to consult")) {
            val byTrade = linkedMapOf<String, MutableList<String>>()
            shownFindings.forEach { f -> J.list(f.tradesJson).forEach { t -> byTrade.getOrPut(t) { mutableListOf() } += listOf(f.area, f.room, f.item).filter { it.isNotBlank() }.joinToString(" › ") } }
            if (byTrade.isNotEmpty()) {
                newPage(); heading("Trades to consult")
                para("Obtain advice and quotes from the following before making a decision about the property:", 10f, color = muted, after = 8f)
                byTrade.forEach { (t, items) ->
                    para(t, 11f, bold = true, after = 2f)
                    para(items.distinct().joinToString("; "), 10f, indent = 10f, after = 8f)
                }
            }
        }

        // Limitations
        if (d.on("Limitations & areas not inspected")) {
            newPage(); heading("Limitations & areas not inspected")
            val ni = d.results.filter { it.rating == "N/I" }
            if (ni.isEmpty()) para("No items were recorded as not inspected.", 10.5f)
            else {
                para("The following were not inspected or were only partly inspected. Defects or timber pest activity may be present in these areas. Further inspection is recommended when access is available.", 10f, after = 8f)
                ni.forEach { r ->
                    val what = listOf(d.areaTitle(r.area), r.room, r.item).filter { it.isNotBlank() }.joinToString(" › ")
                    para("•  $what – " + r.niReason.ifBlank { "reason not recorded" }.lowercase() + (if (r.niNote.isNotBlank()) "; ${r.niNote}" else ""), 10f, indent = 4f, after = 3f)
                }
            }
            y += 8f
            val weather = d.props["Weather conditions"]
            if (!weather.isNullOrBlank()) para("Weather at the time of inspection: ${weather.lowercase()}.", 10f)
            val furn = d.props["Furnishing status"]
            if (!furn.isNullOrBlank() && furn != "Unfurnished") para("The property was ${furn.lowercase()}; furniture, stored goods and floor coverings restrict visual inspection.", 10f)
            para("This is a visual, non-invasive inspection of accessible areas only. It does not cover areas that were concealed or not readily accessible, and it is not a certificate of compliance with any law or building code.", 9.5f, color = muted)
        }

        // Terms & conditions
        if (d.on("Terms & conditions")) {
            val set = prefs.tcSet(job.purpose)
            val text = prefs.tcText(set).value
            if (text.isNotBlank()) {
                newPage(); heading("Terms & conditions")
                val acc = d.props["_tcAccepted"]
                para("${prefs.tcName(set)} terms, version ${d.props["_tcVersion"] ?: prefs.tcVersion(set)}" + (if (!acc.isNullOrBlank()) " · accepted by the client $acc" else ""), 9f, color = muted, after = 8f)
                para(text, 9.5f)
            }
        }

        // Sign-off
        ensure(80f)
        y += 16f
        para("Inspector: ${prefs.inspector.value.ifBlank { "[Name, licence number]" }}", 10.5f, bold = true, after = 2f)
        para(listOf(prefs.businessName.value, prefs.phone.value, prefs.email.value).filter { it.isNotBlank() }.joinToString("  ·  "), 9.5f, color = muted)
        finishPage()
    }

    /** Builds the PDF and returns a shareable link to it. */
    fun build(): Uri {
        // First pass counts pages so the footer can say "Page n of N".
        doc = PdfDocument(); pageNo = 0; totalPages = 0; page = null
        render(); totalPages = pageNo; doc.close()
        doc = PdfDocument(); pageNo = 0; page = null
        render()
        val dir = File(ctx.filesDir, "reports/${d.job.id}").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, d.fileName())
        FileOutputStream(file).use { doc.writeTo(it) }
        doc.close()
        return FileProvider.getUriForFile(ctx, "au.bpi.inspect.files", file)
    }
}
