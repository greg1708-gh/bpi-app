package au.bpi.inspect.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import au.bpi.inspect.BpiApp
import au.bpi.inspect.data.StdAttachment
import java.io.File
import java.io.FileOutputStream

@Composable
fun SettingsScreen(nav: NavHostController) {
    val app = BpiApp.instance
    val p = app.prefs
    val ctx = LocalContext.current
    val version = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { "" }
    val lengths = listOf(60, 90, 120, 150, 180, 240)
    var logoTick by remember { mutableStateOf(0) }

    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val bmp = loadBitmap(ctx, uri, 800)
            if (bmp != null) {
                val f = File(ctx.filesDir, "logo.png")
                FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                p.put("logoPath", f.absolutePath); logoTick++
            }
        }
    }
    var stdScope by remember { mutableStateOf("All jobs") }
    val stdPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            p.setStd(p.stdAttachments.value + StdAttachment(uri.toString(), displayName(ctx, uri), stdScope))
        }
    }

    Screen(title = "Settings", bottom = { HomeNav(nav, "Settings") }) {
        // ---------- Business
        SectionLabel("Business & report")
        Field("Business name", p.businessName.value, { p.put("businessName", it) }, placeholder = "[Your business name]")
        Field("Inspector & licence no.", p.inspector.value, { p.put("inspector", it) }, placeholder = "[Name, QBCC licence number]")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Field("ABN", p.abn.value, { p.put("abn", it) }, Modifier.weight(1f), keyboard = KeyboardType.Number)
            Field("Phone", p.phone.value, { p.put("phone", it) }, Modifier.weight(1f), keyboard = KeyboardType.Phone)
        }
        Field("Business email", p.email.value, { p.put("email", it) }, keyboard = KeyboardType.Email)
        CardBox(padding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val logo = remember(logoTick, p.logoPath.value) { p.logoPath.value.takeIf { File(it).exists() }?.let { BitmapFactory.decodeFile(it) } }
                if (logo != null) Image(logo.asImageBitmap(), "Logo", Modifier.size(64.dp))
                Column(Modifier.weight(1f)) {
                    Text("Logo on the report cover", fontWeight = FontWeight.SemiBold)
                    Text(if (logo == null) "None yet" else "Shown top right of page 1", fontSize = 13.sp, color = C.Muted)
                }
                SecondaryButton(if (logo == null) "Add" else "Change", Modifier.height(44.dp)) { logoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }
        }
        Text("Photo size in the report PDF", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Segmented(listOf("Standard", "High"), p.photoSize.value, { p.put("photoSize", it) }) { if (it == "Standard") "Standard (smaller email)" else "High" }
        Text("Full-size originals always stay in your Gallery.", fontSize = 13.sp, color = C.Muted)

        // ---------- Email & backup
        SectionLabel("Email & backup")
        Text("Email app for reports", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Segmented(listOf("Outlook", "Gmail", "Ask each time"), p.mailApp.value, { p.put("mailApp", it) })
        CardBox {
            ToggleRow("Offer Google Drive backup after sending", "Report + full-size photos go to the Google Drive app, which asks which account and folder (it remembers your last choice)", p.driveBackup.value) { p.putBool("driveBackup", it) }
        }

        // ---------- Camera
        SectionLabel("Camera")
        Segmented(listOf("builtin", "samsung"), p.camera.value, { p.put("camera", it) }) { if (it == "builtin") "Built-in camera" else "Samsung camera" }
        if (p.camera.value == "builtin") {
            Text("Lens", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Segmented(listOf("Ultra-wide 0.6×", "Wide 1×", "Tele 3×"), p.lens.value, { p.put("lens", it) })
            Text("Aspect ratio", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Segmented(listOf("3:4", "9:16"), p.ratio.value, { p.put("ratio", it) })
            Text("Resolution", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Segmented(listOf("12M", "50M", "Highest"), p.res.value, { p.put("res", it) })
            Text("Every photo uses ${p.lens.value} · ${p.ratio.value} · ${p.res.value}. If the phone doesn't allow apps a mode (some 50M+ modes are Samsung-camera only), the closest available is used.", fontSize = 13.sp, color = C.Muted)
        } else {
            Text("Opens your S26 Ultra camera with its last-used settings. If it opens on the main lens, tap 0.6× for ultra-wide.", fontSize = 13.sp, color = C.Muted)
        }

        // ---------- Terms & conditions
        SectionLabel("Terms & conditions")
        listOf("B" to "Pre-purchase · Vendor pre-sale · Standard", "G" to "Structural · Special purpose (AS 4349.0)").forEach { (set, applies) ->
            var open by remember { mutableStateOf(false) }
            var draft by remember(set, open) { mutableStateOf(p.tcText(set).value) }
            CardBox(padding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.tcName(set), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(applies, fontSize = 13.sp, color = C.Muted)
                        Text(
                            if (p.tcText(set).value.isBlank()) "Not written yet" else "Version ${p.tcVersion(set)} · updated ${p.tcDate(set).value} · added to every report",
                            fontSize = 13.sp, color = C.Ink2
                        )
                    }
                    Text(if (open) "Close" else "Edit", color = C.Accent, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { open = !open }.padding(8.dp))
                }
                if (open) {
                    Field("", draft, { draft = it }, lines = 8, placeholder = "Paste or type your terms and conditions")
                    Text("Saving creates a new version. Past reports keep the version that applied at the time.", fontSize = 12.sp, color = C.Muted, modifier = Modifier.padding(vertical = 6.dp))
                    PrimaryButton(
                        if (p.tcText(set).value.isBlank()) "Save" else "Save as version ${p.tcVersion(set) + 1}",
                        Modifier.fillMaxWidth().height(48.dp), color = C.Ink, enabled = draft.isNotBlank() && draft != p.tcText(set).value
                    ) { p.saveTc(set, draft.trim()); open = false }
                }
            }
        }

        // ---------- Standard attachments
        SectionLabel("Standard attachments")
        Text("Attached automatically to every report email for matching jobs. You can still remove one for a single job.", fontSize = 13.sp, color = C.Muted)
        CardBox {
            p.stdAttachments.value.forEach { a ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(a.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(a.scope, fontSize = 12.sp, color = C.Muted)
                    }
                    IconButton(onClick = { p.setStd(p.stdAttachments.value - a) }) { Icon(Icons.Filled.Close, "Remove ${a.name}") }
                }
                HorizontalDivider(color = C.LineSoft)
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Add a file for:", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                ChoiceChips(listOf("All jobs", "Building & pest", "Structural & special"), { it == stdScope }, { stdScope = it })
                SecondaryButton("+ Add from phone or Google Drive", Modifier.fillMaxWidth().height(48.dp)) { stdPicker.launch(arrayOf("*/*")) }
            }
        }

        // ---------- Bookings
        SectionLabel("Bookings & calendar")
        CardBox(padding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
            Text("Default inspection length", fontWeight = FontWeight.SemiBold)
            Text("Sets the finish time when you book. You can change it on any job.", fontSize = 13.sp, color = C.Muted)
            listOf(
                "durBuilding" to "Building", "durPest" to "Timber pest",
                "durCombined" to "Building + timber pest", "durGeneral" to "Structural / special (AS 4349.0)"
            ).forEach { (key, label) ->
                val cur = when (key) { "durBuilding" -> p.durBuilding.intValue; "durPest" -> p.durPest.intValue; "durCombined" -> p.durCombined.intValue; else -> p.durGeneral.intValue }
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(label, Modifier.weight(1f), fontSize = 15.sp)
                    Dropdown("", lengths.map { fmtDur(it) }, fmtDur(cur), { s -> p.setInt(key, lengths.first { fmtDur(it) == s }) }, Modifier.weight(0.8f))
                }
            }
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Travel buffer between jobs", Modifier.weight(1f), fontSize = 15.sp)
                val bufs = listOf(0, 15, 30, 45, 60)
                Dropdown("", bufs.map { if (it == 0) "None" else "$it min" }, if (p.travelBuffer.intValue == 0) "None" else "${p.travelBuffer.intValue} min",
                    { s -> p.setInt("travelBuffer", if (s == "None") 0 else s.removeSuffix(" min").toInt()) }, Modifier.weight(0.8f))
            }
        }
        CardBox {
            ToggleRow("Add new bookings to Google Calendar", "On by default when you book a job", p.addToCalendar.value) { p.setAddToCalendar(it) }
        }

        // ---------- Area order
        SectionLabel("Default area order")
        CardBox {
            val order = p.areaOrder.value
            order.forEachIndexed { i, a ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(a, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    IconButton(enabled = i > 0, onClick = { val o = order.toMutableList(); o[i] = o[i - 1].also { o[i - 1] = o[i] }; p.setAreaOrder(o) }) { Icon(Icons.Filled.KeyboardArrowUp, "Move $a up") }
                    IconButton(enabled = i < order.size - 1, onClick = { val o = order.toMutableList(); o[i] = o[i + 1].also { o[i + 1] = o[i] }; p.setAreaOrder(o) }) { Icon(Icons.Filled.KeyboardArrowDown, "Move $a down") }
                }
                HorizontalDivider(color = C.LineSoft)
            }
        }
        Text("Used for new jobs. Each job can still be reordered on its own.", fontSize = 13.sp, color = C.Muted)

        SectionLabel("Comment library")
        CardBox { ListRow("Open comment library", "Edit, add your own, or remove comments") { nav.navigate(Routes.library()) } }

        Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("BPI Inspections $version · Stage 2", fontSize = 12.sp, color = C.Muted)
        }
    }
}
