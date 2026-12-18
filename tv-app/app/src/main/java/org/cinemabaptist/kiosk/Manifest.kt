package org.cinemabaptist.kiosk

import android.graphics.Color
import org.json.JSONObject
import java.time.ZoneId

data class SignageItem(val label: String, val location: String)

data class SignageContent(
    val title: String,
    val subtitle: String,
    val items: List<SignageItem>,
    val textColor: Int,
    val accentColor: Int,
    val panelOpacity: Float,
    /** Server path like /media/abc.png, or null for the built-in gradient. */
    val backgroundUrl: String?,
)

/** Everything the TV needs, as served by kiosk-server's /api/manifest. */
data class Manifest(
    val version: String,
    val streamUrl: String,
    val zone: ZoneId,
    val signageMillis: Long,
    val announcementMillis: Long,
    val refreshSeconds: Int,
    val windows: List<StreamWindow>,
    val signage: SignageContent,
    val announcements: List<Slide.Announcement>,
    val signageOnlyDevices: Set<String>,
) {
    /** Every media path this manifest needs on disk. */
    fun mediaUrls(): List<String> = listOfNotNull(signage.backgroundUrl) + announcements.map { it.url }

    companion object {
        /** Used before the server has ever been reached, so a new TV still does the right thing. */
        val DEFAULT = Manifest(
            version = "built-in",
            streamUrl = "http://192.168.8.164:8090/cbc.ts",
            zone = ZoneId.of("America/Chicago"), // church time (Alabama)
            signageMillis = 25_000,
            announcementMillis = 6_500,
            refreshSeconds = 120,
            windows = listOf(
                StreamWindow(
                    setOf(java.time.DayOfWeek.SUNDAY),
                    java.time.LocalTime.of(10, 0),
                    java.time.LocalTime.of(11, 15),
                ),
            ),
            signage = SignageContent(
                title = "Welcome to Cinema Baptist Church",
                subtitle = "Sunday School",
                items = emptyList(),
                textColor = Color.WHITE,
                accentColor = Color.parseColor("#F2B134"),
                panelOpacity = 0.55f,
                backgroundUrl = null,
            ),
            announcements = emptyList(),
            signageOnlyDevices = emptySet(),
        )

        fun parse(json: String): Manifest {
            val root = JSONObject(json)
            val s = root.getJSONObject("settings")
            val d = DEFAULT

            val windows = buildList {
                val arr = s.optJSONArray("schedule") ?: return@buildList
                for (i in 0 until arr.length()) {
                    val w = arr.getJSONObject(i)
                    val daysArr = w.optJSONArray("days") ?: continue
                    val days = (0 until daysArr.length()).mapNotNull { Schedule.parseDay(daysArr.getString(it)) }.toSet()
                    val start = Schedule.parseTime(w.optString("start")) ?: continue
                    val end = Schedule.parseTime(w.optString("end")) ?: continue
                    if (days.isNotEmpty() && end.isAfter(start)) add(StreamWindow(days, start, end))
                }
            }

            val zone = s.optString("timezone").takeIf { it.isNotBlank() }?.let {
                try { ZoneId.of(it) } catch (_: Exception) { null }
            } ?: ZoneId.systemDefault()

            val g = root.getJSONObject("signage")
            val items = buildList {
                val arr = g.optJSONArray("items") ?: return@buildList
                for (i in 0 until arr.length()) {
                    val it = arr.getJSONObject(i)
                    add(SignageItem(it.optString("label"), it.optString("location")))
                }
            }

            val anns = buildList {
                val arr = root.optJSONArray("announcements") ?: return@buildList
                for (i in 0 until arr.length()) {
                    val a = arr.getJSONObject(i)
                    add(Slide.Announcement(a.getString("id"), a.getString("url")))
                }
            }

            val signageOnly = buildSet {
                val devs = root.optJSONObject("devices") ?: return@buildSet
                for (key in devs.keys()) {
                    if (devs.optJSONObject(key)?.optBoolean("signageOnly") == true) add(key)
                }
            }

            return Manifest(
                version = root.optString("version", "?"),
                streamUrl = s.optString("streamUrl").ifBlank { d.streamUrl },
                zone = zone,
                signageMillis = (s.optDouble("signageSeconds", 25.0) * 1000).toLong().coerceAtLeast(3000),
                announcementMillis = (s.optDouble("announcementSeconds", 6.5) * 1000).toLong().coerceAtLeast(2000),
                refreshSeconds = s.optInt("refreshSeconds", 120).coerceIn(30, 3600),
                windows = windows,
                signage = SignageContent(
                    title = g.optString("title"),
                    subtitle = g.optString("subtitle"),
                    items = items,
                    textColor = color(g.optString("textColor"), d.signage.textColor),
                    accentColor = color(g.optString("accentColor"), d.signage.accentColor),
                    panelOpacity = g.optDouble("panelOpacity", 0.55).toFloat().coerceIn(0f, 1f),
                    backgroundUrl = g.optString("background").takeIf { it.isNotBlank() && it != "null" },
                ),
                announcements = anns,
                signageOnlyDevices = signageOnly,
            )
        }

        private fun color(text: String, fallback: Int): Int = try {
            Color.parseColor(text)
        } catch (_: Exception) {
            fallback
        }
    }
}
