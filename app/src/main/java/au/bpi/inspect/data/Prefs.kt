package au.bpi.inspect.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** A file sent with every report email (where its scope matches the job). */
data class StdAttachment(val uri: String, val name: String, val scope: String)

/** Your settings, kept on the phone. Changes show up immediately across the app. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("bpi_settings", Context.MODE_PRIVATE)
    private val strings = mutableMapOf<String, MutableState<String>>()
    private val bools = mutableMapOf<String, MutableState<Boolean>>()

    fun s(key: String, def: String = ""): MutableState<String> =
        strings.getOrPut(key) { mutableStateOf(sp.getString(key, def) ?: def) }
    fun put(key: String, v: String) { sp.edit().putString(key, v).apply(); s(key).value = v }
    fun b(key: String, def: Boolean): MutableState<Boolean> =
        bools.getOrPut(key) { mutableStateOf(sp.getBoolean(key, def)) }
    fun putBool(key: String, v: Boolean) { sp.edit().putBoolean(key, v).apply(); b(key, v).value = v }

    val businessName = s("businessName")
    val inspector = s("inspector")
    val abn = s("abn")
    val phone = s("phone")
    val email = s("email")
    val logoPath = s("logoPath")
    val mailApp = s("mailApp", "Outlook")              // Outlook, Gmail, Ask each time
    val camera = s("camera", "builtin")                // builtin, samsung
    val lens = s("lens", "Ultra-wide 0.6×")
    val ratio = s("ratio", "3:4")
    val res = s("res", "12M")
    val photoSize = s("photoSize", "Standard")         // Standard, High
    val driveBackup = b("driveBackup", true)
    val albumStyle = s("albumStyle", "address-date")

    val travelBuffer = mutableIntStateOf(sp.getInt("travelBuffer", 30))
    val durBuilding = mutableIntStateOf(sp.getInt("durBuilding", 90))
    val durPest = mutableIntStateOf(sp.getInt("durPest", 60))
    val durCombined = mutableIntStateOf(sp.getInt("durCombined", 150))
    val durGeneral = mutableIntStateOf(sp.getInt("durGeneral", 120))
    val areaOrder = mutableStateOf(J.list(sp.getString("areaOrder", null) ?: J.list(Templates.defaultAreaOrder)))
    val addToCalendar = b("addToCalendar", true)
    val stdAttachments = mutableStateOf(readStd())

    fun setString(key: String, v: String) = put(key, v)

    fun setInt(key: String, v: Int) {
        sp.edit().putInt(key, v).apply()
        when (key) {
            "travelBuffer" -> travelBuffer.intValue = v
            "durBuilding" -> durBuilding.intValue = v
            "durPest" -> durPest.intValue = v
            "durCombined" -> durCombined.intValue = v
            "durGeneral" -> durGeneral.intValue = v
        }
    }

    fun setAddToCalendar(v: Boolean) = putBool("addToCalendar", v)

    fun setAreaOrder(order: List<String>) {
        sp.edit().putString("areaOrder", J.list(order)).apply(); areaOrder.value = order
    }

    fun defaultDuration(purpose: String, scope: String): Int = when {
        Templates.isGeneralPurpose(purpose) -> durGeneral.intValue
        scope == "Building" -> durBuilding.intValue
        scope == "Timber pest" -> durPest.intValue
        else -> durCombined.intValue
    }

    // ---- Terms & conditions: "B" = building & pest, "G" = structural & special purpose (AS 4349.0)

    fun tcSet(purpose: String) = if (Templates.isGeneralPurpose(purpose)) "G" else "B"
    fun tcName(set: String) = if (set == "G") "Structural & special purpose" else "Building & pest"
    fun tcText(set: String) = s("tc${set}_text")
    fun tcVersion(set: String): Int = s("tc${set}_ver", "1").value.toIntOrNull() ?: 1
    fun tcDate(set: String) = s("tc${set}_date")
    fun saveTc(set: String, text: String) {
        val hadText = tcText(set).value.isNotBlank()
        put("tc${set}_text", text)
        put("tc${set}_ver", (if (hadText) tcVersion(set) + 1 else tcVersion(set)).toString())
        put("tc${set}_date", LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")))
    }

    // ---- Standard attachments

    private fun readStd(): List<StdAttachment> = try {
        val a = JSONArray(sp.getString("stdAtt", "[]"))
        List(a.length()) { a.getJSONObject(it).let { o -> StdAttachment(o.getString("uri"), o.getString("name"), o.optString("scope", "All jobs")) } }
    } catch (e: Exception) { emptyList() }

    fun setStd(list: List<StdAttachment>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("uri", it.uri).put("name", it.name).put("scope", it.scope)) }
        sp.edit().putString("stdAtt", a.toString()).apply()
        stdAttachments.value = list
    }

    fun stdFor(purpose: String): List<StdAttachment> = stdAttachments.value.filter {
        when (it.scope) {
            "Building & pest" -> !Templates.isGeneralPurpose(purpose)
            "Structural & special" -> Templates.isGeneralPurpose(purpose)
            else -> true
        }
    }
}
