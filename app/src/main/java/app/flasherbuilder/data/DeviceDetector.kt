package app.flasherbuilder.data

import android.os.Build

/**
 * Telefonun pazarlama adını sistem özelliklerinden okuyup katalogdaki bir cihazla eşleştirir.
 * Tahmin yapmaz: yalnızca ad tam olarak eşleşirse ("5G" son eki hariç) bir cihaz döndürür.
 */
object DeviceDetector {
    data class Info(val matched: DeviceEntry?, val marketName: String, val model: String)

    // Sırayla denenir; ilk dolu olan kullanılır. OnePlus/OPPO/Realme (ColorOS) pazarlama adını bu özelliklerde tutar.
    private val MARKET_PROPS = listOf(
        "ro.vendor.oplus.market.name", "ro.oplus.market.name", "ro.vendor.oplus.market.enname",
        "ro.product.marketname", "ro.product.odm.marketname", "ro.product.vendor.marketname",
        "ro.product.vendor.model", "ro.product.odm.model",
    )

    private fun prop(key: String): String = try {
        val p = ProcessBuilder("getprop", key).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().use { it.readText() }.trim()
    } catch (_: Exception) { "" }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** Katalog adıyla birebir eşleşme; "OnePlus 13 5G" gibi yalnızca "5G" ekini tolere eder. */
    fun match(candidate: String, catalog: List<DeviceEntry>): DeviceEntry? {
        val n = norm(candidate)
        if (n.isEmpty()) return null
        val n2 = if (n.endsWith("5g")) n.dropLast(2) else n
        return catalog.firstOrNull { norm(it.name) == n || norm(it.name) == n2 }
    }

    /** Arka plan iş parçacığında çağırın (getprop süreçleri başlatır). */
    fun detect(catalog: List<DeviceEntry>): Info {
        val model = Build.MODEL.orEmpty()
        var firstSeen = ""
        for (key in MARKET_PROPS) {
            val v = prop(key)
            if (v.isEmpty()) continue
            if (firstSeen.isEmpty()) firstSeen = v
            match(v, catalog)?.let { return Info(it, v, model) }
        }
        // Son çare: Build.MODEL bazen pazarlama adını taşır.
        match(model, catalog)?.let { return Info(it, firstSeen.ifEmpty { model }, model) }
        return Info(null, firstSeen, model)
    }
}
