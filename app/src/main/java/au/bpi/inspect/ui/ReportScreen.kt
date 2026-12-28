package au.bpi.inspect.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import au.bpi.inspect.BpiApp
import au.bpi.inspect.data.J
import au.bpi.inspect.data.Templates
import au.bpi.inspect.report.ReportBuilder
import au.bpi.inspect.report.ReportData
import au.bpi.inspect.report.Sections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Builds the PDF off the main thread. */
suspend fun buildReport(ctx: android.content.Context, jobId: Long): Uri? = withContext(Dispatchers.IO) {
    val d = ReportData.load(jobId) ?: return@withContext null
    try { ReportBuilder(ctx, d).build() } catch (e: Exception) { null }
}

@Composable
fun ReportScreen(nav: NavHostController, jobId: Long) {
    val db = BpiApp.instance.db
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val jobState by db.jobs().byId(jobId).collectAsState(initial = null)
    val results by db.results().forJob(jobId).collectAsState(initial = emptyList())
    val findings by db.findings().forJob(jobId).collectAsState(initial = emptyList())
    val photos by db.photos().forJob(jobId).collectAsState(initial = emptyList())
    var building by remember { mutableStateOf(false) }
    val job = jobState ?: run { Screen("Report", onBack = { nav.popBackStack() }) { }; return }
    val d = ReportData(job, null, null, results, findings, photos)
    val props = J.map(job.propsJson)
    var note by remember(job.id) { mutableStateOf(props["_summary"] ?: "") }
    val unfinished = d.unfinished()

    fun setProps(change: Map<String, String>) = scope.launch { db.jobs().upsert(job.copy(propsJson = J.map(J.map(job.propsJson) + change))) }

    Screen(
        title = "Report", subtitle = job.address, onBack = { nav.popBackStack() },
        bottom = {
            Column {
                BottomBar {
                    SecondaryButton(if (building) "Building…" else "Preview PDF", Modifier.weight(1f)) {
                        if (building) return@SecondaryButton
                        building = true
                        scope.launch {
                            setProps(mapOf("_summary" to note)).join()
                            val uri = buildReport(ctx, jobId)
                            building = false
                            if (uri != null) Actions.view(ctx, uri, "application/pdf") else Toast.makeText(ctx, "Couldn't build the report", Toast.LENGTH_LONG).show()
                        }
                    }
                    PrimaryButton("Complete & send", Modifier.weight(1f)) {
                        scope.launch { setProps(mapOf("_summary" to note)).join(); nav.navigate("send/$jobId") }
                    }
                }
                JobNav(nav, jobId, "Report")
            }
        }
    ) {
        if (unfinished.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().background(C.Warn, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${unfinished.size} item${if (unfinished.size == 1) "" else "s"} to check before sending", fontWeight = FontWeight.Bold, color = C.WarnInk)
                unfinished.take(8).forEach { Text("• $it", fontSize = 14.sp, color = C.WarnInk) }
                if (unfinished.size > 8) Text("…and ${unfinished.size - 8} more", fontSize = 14.sp, color = C.WarnInk)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Major", "Safety", "Minor", "Pest", "Cond").filter { Templates.hasPest(job) || it !in listOf("Pest", "Cond") }.forEach { k ->
                val bg = ratingColors(k).first
                Column(Modifier.weight(1f).background(Color.White, RoundedCornerShape(10.dp)).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${findings.count { it.cls == k }}", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = if (k == "Safety") Color(0xFF8A5A00) else bg)
                    Text(clsLabel(k).replace(" defect", "").replace(" condition", ""), fontSize = 11.sp, color = C.Muted)
                }
            }
        }
        Field("Inspector's summary (shown on the summary page)", note, { note = it }, lines = 4, placeholder = "Overall condition, key issues, recommendations")

        SectionLabel("Include in report")
        CardBox {
            Sections.all.forEach { s ->
                val on = d.on(s)
                Row(Modifier.fillMaxWidth().clickable {
                    val off = d.off.toMutableSet(); if (on) off += s else off -= s
                    setProps(mapOf("_off" to J.list(off.toList())))
                }.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                    Text(s, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    val count = when (s) {
                        "Major defects" -> findings.count { it.cls == "Major" }
                        "Safety hazards" -> findings.count { it.cls == "Safety" }
                        "Minor defects" -> findings.count { it.cls == "Minor" }
                        "Timber pest findings" -> findings.count { it.cls == "Pest" }
                        "Conducive conditions" -> findings.count { it.cls == "Cond" }
                        "Photos" -> photos.count { it.findingId != null }
                        "Limitations & areas not inspected" -> results.count { it.rating == "N/I" }
                        else -> -1
                    }
                    if (count >= 0) Text("$count", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(end = 10.dp))
                }
                HorizontalDivider(color = C.LineSoft)
            }
        }
        if (BpiApp.instance.prefs.tcText(BpiApp.instance.prefs.tcSet(job.purpose)).value.isBlank())
            Notice("No terms & conditions saved yet for this inspection type. Add them in Settings to include them in the report.")
    }
}

private data class Att(val uri: Uri, val name: String, val note: String, val fixed: Boolean = false)

/** Check before sending: recipients, message, attachments, then hand off to Outlook / Gmail and Google Drive. */
@Composable
fun SendScreen(nav: NavHostController, jobId: Long) {
    val app = BpiApp.instance
    val db = app.db
    val p = app.prefs
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val jobState by db.jobs().byId(jobId).collectAsState(initial = null)
    val contacts by db.contacts().all().collectAsState(initial = emptyList())
    var report by remember { mutableStateOf(null as Uri?) }
    var failed by remember { mutableStateOf(false) }
    var unfinished by remember { mutableStateOf(listOf<String>()) }
    var ack by remember { mutableStateOf(false) }
    var subject by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var ccAgent by remember { mutableStateOf(false) }
    var extras by remember { mutableStateOf(listOf<Att>()) }
    var stdIncluded by remember { mutableStateOf(true to emptyList<Att>()) }
    var sent by remember { mutableStateOf(false) }
    var drive by remember { mutableStateOf(p.driveBackup.value) }

    val job = jobState
    val client = contacts.firstOrNull { it.id == job?.clientId }
    val agent = contacts.firstOrNull { it.id == job?.agentId }

    LaunchedEffect(jobId) {
        val d = withContext(Dispatchers.IO) { ReportData.load(jobId) } ?: return@LaunchedEffect
        unfinished = d.unfinished()
        ccAgent = d.agent?.copyReports == true
        val what = d.title().removePrefix(d.job.purpose + " ")
        subject = "${d.job.purpose} $what – ${d.job.address}"
        message = "Hi ${d.client?.name?.substringBefore(' ') ?: "there"},\n\n" +
            "Please find attached your ${d.job.purpose.lowercase()} ${what.lowercase().removeSuffix(" report")} report for ${d.job.address}, inspected on ${fmtDay(d.job.dateEpochDay)}.\n\n" +
            "Please read the full report, including the summary, limitations and terms and conditions. " +
            "Call me on ${p.phone.value.ifBlank { "[your phone]" }} if you have any questions.\n\n" +
            "Kind regards,\n${p.inspector.value.ifBlank { "[Your name]" }}\n${p.businessName.value.ifBlank { "[Business name]" }}"
        stdIncluded = true to p.stdFor(d.job.purpose).map { Att(Uri.parse(it.uri), it.name, "Standard attachment · ${it.scope}") }
        report = buildReport(ctx, jobId)
        failed = report == null
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        extras = extras + uris.map { u ->
            try { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            Att(u, displayName(ctx, u), "Added for this job")
        }
    }

    val std = stdIncluded.second
    val canSend = report != null && client?.email?.isNotBlank() == true && (unfinished.isEmpty() || ack)

    fun send() {
        val j = job ?: return
        val r = report ?: return
        val files = listOf(r) + std.map { it.uri } + extras.map { it.uri }
        val to = listOfNotNull(client?.email?.takeIf { it.isNotBlank() })
        val cc = if (ccAgent) listOfNotNull(agent?.email?.takeIf { it.isNotBlank() }) else emptyList()
        if (Actions.sendEmail(ctx, p.mailApp.value, to, cc, subject, message, files)) {
            scope.launch {
                val now = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                db.jobs().upsert(j.copy(status = "Complete", propsJson = J.map(J.map(j.propsJson) + ("_sentAt" to now))))
            }
            sent = true
        }
    }

    Screen(
        title = if (sent) "Job complete" else "Check before sending", subtitle = job?.address,
        onBack = { nav.popBackStack() },
        bottom = {
            BottomBar {
                if (!sent) {
                    PrimaryButton(
                        when { report == null && !failed -> "Building report…"; else -> "Open in ${if (p.mailApp.value == "Ask each time") "email app" else p.mailApp.value} to send" },
                        Modifier.weight(1f), enabled = canSend
                    ) { send() }
                } else {
                    if (drive) PrimaryButton("Back up to Google Drive", Modifier.weight(1f)) {
                        val j = job ?: return@PrimaryButton
                        scope.launch {
                            val photos = db.photos().listFor(j.id).map { Uri.parse(it.uri) }
                            Actions.saveToDrive(ctx, listOfNotNull(report) + photos)
                        }
                    }
                    SecondaryButton("Back to jobs", Modifier.weight(1f)) { nav.navigate("jobs") { popUpTo("jobs") { inclusive = true } } }
                }
            }
        }
    ) {
        if (sent) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(64.dp).background(C.Ink, CircleShape), contentAlignment = Alignment.Center) { Text("✓", color = Color.White, fontSize = 30.sp) }
                Text("Your email is ready in ${p.mailApp.value.takeIf { it != "Ask each time" } ?: "your email app"} with the report attached. Tap send there; the sent copy stays in your Sent folder as a record.", fontSize = 15.sp)
                if (drive) Text("Tap Back up to Google Drive to save the report and all photos. Drive asks which account and folder; it remembers your choice next time.", fontSize = 14.sp, color = C.Ink2)
                Text("The job is now marked complete. You can re-open it from the job screen.", fontSize = 13.sp, color = C.Muted)
            }
            return@Screen
        }
        if (failed) Notice("The report couldn't be built. Try Preview PDF on the Report screen, and tell me what happens.")
        if (unfinished.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().background(C.Warn, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${unfinished.size} item${if (unfinished.size == 1) "" else "s"} not finished", fontWeight = FontWeight.Bold, color = C.WarnInk)
                unfinished.take(6).forEach { Text("• $it", fontSize = 14.sp, color = C.WarnInk) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SecondaryButton("Fix now", Modifier.weight(1f).height(44.dp)) { nav.navigate("job/$jobId") { popUpTo("job/$jobId") { inclusive = true } } }
                    Row(Modifier.weight(1.3f).clickable { ack = !ack }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = ack, onCheckedChange = { ack = it })
                        Text("Send anyway; listed as limitations", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = C.WarnInk)
                    }
                }
            }
        }

        SectionLabel("Recipients")
        CardBox {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Checkbox(checked = true, onCheckedChange = null, enabled = false)
                Column(Modifier.weight(1f)) {
                    Text(client?.name ?: "No client on this job", fontWeight = FontWeight.SemiBold)
                    Text(client?.email?.ifBlank { "No email saved – add one in Clients" } ?: "Set a client on the booking", fontSize = 13.sp, color = if (client?.email.isNullOrBlank()) C.Accent else C.Muted)
                }
                Badge("Client", C.AccentSoft, C.AccentInk)
            }
            if (agent != null) {
                HorizontalDivider(color = C.LineSoft)
                Row(Modifier.fillMaxWidth().clickable { ccAgent = !ccAgent }.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Checkbox(checked = ccAgent, onCheckedChange = { ccAgent = it })
                    Column(Modifier.weight(1f)) {
                        Text(listOf(agent.name, agent.company).filter { it.isNotBlank() }.joinToString(" · "), fontWeight = FontWeight.SemiBold)
                        Text(agent.email.ifBlank { "No email saved" } + if (agent.copyReports) " · permission given" else " · copy only with the client's permission", fontSize = 13.sp, color = C.Muted)
                    }
                    Badge("CC", C.LineSoft, C.Ink2)
                }
            }
        }

        Field("Subject", subject, { subject = it })
        Field("Message", message, { message = it }, lines = 7)

        SectionLabel("Attachments")
        CardBox {
            AttRow("PDF", report?.let { ReportName.of(job) } ?: "Building report…", "Inspection report", null)
            std.forEach { a ->
                AttRow(ext(a.name), a.name, a.note) { stdIncluded = true to std.filter { it != a } }
            }
            extras.forEach { a ->
                AttRow(ext(a.name), a.name, a.note) { extras = extras.filter { it != a } }
            }
            Row(Modifier.fillMaxWidth().clickable { picker.launch(arrayOf("*/*")) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AttachFile, null, tint = C.Accent)
                Text("  Add from phone or Google Drive", color = C.Accent, fontWeight = FontWeight.Bold)
            }
        }
        if (report != null) Text("Preview the PDF", color = C.Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { Actions.view(ctx, report!!, "application/pdf") }.padding(vertical = 4.dp))
        CardBox { ToggleRow("Back up to Google Drive after sending", "Report + full-size photos, via the Google Drive app", drive) { drive = it } }
    }
}

private object ReportName {
    fun of(job: au.bpi.inspect.data.Job?): String = job?.let { ReportData(it, null, null, emptyList(), emptyList(), emptyList()).fileName() } ?: ""
}

private fun ext(name: String) = name.substringAfterLast('.', "FILE").uppercase().take(4)

@Composable
private fun AttRow(ext: String, name: String, note: String, onRemove: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(40.dp, 48.dp).background(if (ext == "PDF") C.Accent else C.Minor, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            Text(ext, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(note, fontSize = 12.sp, color = C.Muted)
        }
        if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, "Remove $name") }
    }
    HorizontalDivider(color = C.LineSoft)
}

fun displayName(ctx: android.content.Context, uri: Uri): String = try {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    } ?: uri.lastPathSegment ?: "File"
} catch (e: Exception) { uri.lastPathSegment ?: "File" }
