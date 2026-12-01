package app.flasherbuilder.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** GitHub Releases'tan en son yayını okur. Ön sürümler (debug) de sayılır, bu yüzden /latest değil liste kullanılır. */
object UpdateChecker {
    private const val REPO = "Senan521/FlasherBuilderAndroid"

    data class Result(val latest: String, val url: String, val newer: Boolean)

    suspend fun check(currentVersion: String): Result = withContext(Dispatchers.IO) {
        val conn = (URL("https://api.github.com/repos/$REPO/releases?per_page=10").openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "FlasherBuilder-Android")
        }
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val releases = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
            for (i in 0 until releases.length()) {            // GitHub en yeniyi başa koyar
                val r = releases.getJSONObject(i)
                if (r.optBoolean("draft")) continue
                val tag = r.getString("tag_name")
                return@withContext Result(tag.removePrefix("v"), r.getString("html_url"), isNewer(tag, currentVersion))
            }
            throw IOException("no releases")
        } finally {
            conn.disconnect()
        }
    }

    /** "v1.5.0", "1.5.0-debug" gibi sürümlerdeki sayıları sırayla karşılaştırır. */
    fun isNewer(latest: String, current: String): Boolean {
        fun parts(v: String) = Regex("\\d+").findAll(v).map { it.value.toInt() }.toList()
        val a = parts(latest)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
