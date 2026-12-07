package app.flasherbuilder.data

import app.flasherbuilder.R
import app.flasherbuilder.Str
import android.content.Context
import android.os.StatFs
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/** Python tarafı satırları bu nesnenin onLine metoduna gönderir (Chaquopy üzerinden çağrılır). */
class LogSink(private val handler: (String) -> Unit) {
    @Suppress("unused")
    fun onLine(line: String) = handler(line)
}

/**
 * Cihazda build: Flasher_Builder'ın Python backend'i Chaquopy ile uygulama içinde çalışır,
 * otaripper ve lpmake APK'daki arm64 binary'leridir.
 * İki aşama: (0) bloat indirme, (1) OTA indirme + paket oluşturma. Çıktı: tek ZIP.
 */
object LocalEngine {
    private const val GB = 1_000_000_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _ui = MutableStateFlow(Ui())
    private val _log = MutableStateFlow<List<String>>(emptyList())
    private val _stepLogs = MutableStateFlow<Map<Int, List<String>>>(emptyMap())
    /** Build sayfasındaki satırlara göre gruplanmış günlük satırları (adıma dokununca ayrıntı olarak gösterilir). */
    val stepLogs: StateFlow<Map<Int, List<String>>> = _stepLogs.asStateFlow()
    val ui: StateFlow<Ui> = _ui.asStateFlow()
    val log: StateFlow<List<String>> = _log.asStateFlow()

    /** OTA taramasının sonucu (null: henüz taranmadı). */
    data class ImageInfo(val name: String, val size: Long, val dl: Long = 0L)
    private val _scan = MutableStateFlow<List<ImageInfo>?>(null)
    val scan: StateFlow<List<ImageInfo>?> = _scan.asStateFlow()
    private val scanTmp: MutableList<ImageInfo> = java.util.Collections.synchronizedList(mutableListOf())

    private var job: Job? = null
    @Volatile private var cancelRequested = false
    @Volatile private var cancelFlag: File? = null

    // Çalışan aşamanın durumu (handleLine tarafından güncellenir).
    @Volatile private var stage = 0
    @Volatile private var step = 0
    @Volatile private var stepTitle = ""
    @Volatile private var sourceIsFile = false
    @Volatile private var lastError: String? = null
    @Volatile private var result: JSONObject? = null

    // Dahili depolama: FUSE katmanı yok (çok GB'lık G/Ç daha hızlı); boş alan harici "emulated" ile aynı havuzdur.
    fun workspace(ctx: Context): File = File(ctx.filesDir, "local").apply { mkdirs() }

    fun freeBytes(ctx: Context): Long = StatFs(workspace(ctx).path).availableBytes

    /** Çalışma alanının klasör bazında dökümü. */
    data class WorkspaceUsage(val bloat: Long, val builds: Long, val imported: Long, val other: Long) {
        val total get() = bloat + builds + imported + other
    }

    private fun sizeOf(f: File): Long =
        if (f.exists()) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L

    fun workspaceUsage(ctx: Context): WorkspaceUsage {
        val ws = workspace(ctx)
        val bloat = sizeOf(File(ws, "bloat"))
        val builds = sizeOf(File(ws, "builds"))
        val imported = sizeOf(File(ws, LocalInbox.DIR))
        return WorkspaceUsage(bloat, builds, imported, (sizeOf(ws) - bloat - builds - imported).coerceAtLeast(0L))
    }

    fun workspaceBytes(ctx: Context): Long = workspaceUsage(ctx).total

    /** Çalışma alanındaki HER ŞEYİ siler (bloat önbelleği, biten build'ler, içe aktarılan dosyalar ve artıklar). */
    fun clearWorkspace(ctx: Context) {
        if (_ui.value.busy) return
        workspace(ctx).listFiles()?.forEach { it.deleteRecursively() }
        _stepLogs.value = emptyMap()
        _ui.value = Ui()
    }

    fun fail(msg: String) { _ui.value = Ui(Phase.Failed, msg) }

    /** Hata uyarısını kapatır (yalnızca başarısız durumdayken etkili olur; çalışan/bitmiş bir build'i etkilemez). */
    /** Günlük sekmesini temizler (build'in adım ayrıntılarına dokunmaz). */
    fun clearLog() { _log.value = emptyList() }

    fun dismiss() { if (_ui.value.phase == Phase.Failed) _ui.value = Ui() }

    fun start(ctx: Context, form: Form, ota: String, base: String, replacements: List<LocalInbox.Staged> = emptyList()) {
        if (_ui.value.busy) return
        val app = ctx.applicationContext
        _log.value = emptyList()
        cancelRequested = false
        stage = 0; step = 0; stepTitle = ""; lastError = null; result = null
        sourceIsFile = !ota.startsWith("http")
        _stepLogs.value = emptyMap()
        _ui.value = Ui(Phase.Running, Str.get(R.string.local_preparing), step = 0, fromFile = sourceIsFile, isBuild = true)
        job = scope.launch {
            try {
                pipeline(app, form, ota, base, replacements)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.value = Ui(Phase.Failed, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** OTA bağlantısındaki imajları listeler (yalnızca manifest indirilir). Sonuç [scan] akışında. */
    fun scanImages(ctx: Context, source: String) {
        if (_ui.value.busy) return
        val app = ctx.applicationContext
        beginSideTask(Str.get(R.string.scan_running))
        _scan.value = null
        scanTmp.clear()
        job = scope.launch {
            try {
                val (root, nativeDir, cancel) = prepare(app)
                if (cancelRequested) { _ui.value = Ui(Phase.Idle, Str.get(R.string.cancelled)); return@launch }
                val code = callPython(app, "scan_images", root.path, nativeDir, source, cancel.path)
                _ui.value = when {
                    code == 130 || cancelRequested -> Ui(Phase.Idle, Str.get(R.string.cancelled))
                    code == 0 -> {
                        _scan.value = synchronized(scanTmp) { scanTmp.toList() }
                        Ui(Phase.Idle, Str.get(R.string.scan_done, scanTmp.size))
                    }
                    else -> Ui(Phase.Failed, Str.get(R.string.err_scan, lastError ?: ""))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.value = Ui(Phase.Failed, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Seçilen imajları OTA bağlantısından çıkarır (yalnızca o bölümler indirilir) ve images klasörüne koyar. */
    fun extractImages(ctx: Context, source: String, names: List<String>, totalBytes: Long) {
        if (_ui.value.busy) return
        val app = ctx.applicationContext
        val free = freeBytes(app)
        if (free < totalBytes + 500_000_000L) {
            fail(Str.get(R.string.err_images_space, "%.1f".format(totalBytes / 1e9), "%.1f".format(free / 1e9)))
            return
        }
        beginSideTask(Str.get(R.string.extract_running))
        job = scope.launch {
            try {
                val (root, nativeDir, cancel) = prepare(app)
                if (cancelRequested) { _ui.value = Ui(Phase.Idle, Str.get(R.string.cancelled)); return@launch }
                // İndirme ilerlemesi: uygulamanın ağdan aldığı bayt, seçilen imajların OTA'daki sıkıştırılmış boyutuna oranlanır.
                val dlTotal = _scan.value.orEmpty().filter { i -> names.any { it.equals(i.name, ignoreCase = true) } }.sumOf { it.dl }
                val tracker = if (source.startsWith("http")) trackDownload(dlTotal) else null
                val code = try {
                    callPython(
                        app, "extract_images", root.path, nativeDir, source,
                        names.toTypedArray(), LocalInbox.imagesDir(app).path, cancel.path,
                    )
                } finally {
                    tracker?.cancel()
                }
                _ui.value = when {
                    code == 130 || cancelRequested -> Ui(Phase.Idle, Str.get(R.string.cancelled))
                    code == 0 -> Ui(Phase.Idle, Str.get(R.string.extract_done, names.joinToString(", ") { "$it.img" }))
                    else -> Ui(Phase.Failed, Str.get(R.string.err_extract, lastError ?: ""))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.value = Ui(Phase.Failed, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Yan işlem sürerken ağdan alınan baytı izleyip şeritteki ilerleme çubuğunu günceller. */
    private fun trackDownload(totalBytes: Long): Job {
        val uid = android.os.Process.myUid()
        val start = android.net.TrafficStats.getUidRxBytes(uid)
        return scope.launch {
            var best = 0f
            while (start >= 0) {
                delay(500)
                val now = android.net.TrafficStats.getUidRxBytes(uid)
                if (now < 0) break
                val got = (now - start).coerceAtLeast(0L)
                val mb = "%.0f".format(got / 1e6)
                val fraction = if (totalBytes > 0) (got.toFloat() / totalBytes).coerceIn(0f, 0.99f) else null
                if (fraction != null && fraction > best) best = fraction
                val msg = if (fraction != null) Str.get(R.string.extract_dl, mb, "%.0f".format(totalBytes / 1e6))
                else Str.get(R.string.extract_dl_unknown, mb)
                _ui.update { if (it.busy && !it.isBuild) it.copy(message = msg, progress = if (fraction != null) best else null) else it }
            }
        }
    }

    fun clearScan() { _scan.value = null }

    private fun beginSideTask(message: String) {
        _log.value = emptyList()
        cancelRequested = false
        lastError = null
        _ui.value = Ui(Phase.Running, message)
    }

    /** Araçların varlığını doğrular, repo paketini açar, iptal bayrağını hazırlar. */
    private fun prepare(app: Context): Triple<File, String, File> {
        val nativeDir = app.applicationInfo.nativeLibraryDir
        for (name in listOf("libotaripper.so", "liblpmake.so")) {
            if (!File(nativeDir, name).isFile) error(Str.get(R.string.err_tool_missing, name))
        }
        val root = RepoBundle.ensure(app)
        val cancel = File(app.cacheDir, "local-cancel.flag").also { it.delete() }
        cancelFlag = cancel
        return Triple(root, nativeDir, cancel)
    }

    private fun callPython(app: Context, fn: String, vararg args: Any): Int {
        if (!Python.isStarted()) Python.start(AndroidPlatform(app))
        return Python.getInstance().getModule("android_entry")
            .callAttr(fn, *args, LogSink(::handleLine))
            .toInt()
    }

    fun cancel() {
        if (!_ui.value.busy) return
        cancelRequested = true
        cancelFlag?.writeText("1")
        _ui.update { it.copy(message = Str.get(R.string.local_cancelling)) }
    }

    private fun pipeline(app: Context, form: Form, ota: String, base: String, replacements: List<LocalInbox.Staged>) {
        val nativeDir = app.applicationInfo.nativeLibraryDir
        for (name in listOf("libotaripper.so", "liblpmake.so")) {
            if (!File(nativeDir, name).isFile) {
                error(Str.get(R.string.err_tool_missing, name))
            }
        }
        val ws = workspace(app)
        val free = freeBytes(app)
        if (free < 6 * GB) {
            error(Str.get(R.string.err_low_space_local, "%.1f".format(free / 1e9)))
        }

        setMessage(Str.get(R.string.local_unpacking))
        val root = RepoBundle.ensure(app)
        val cancel = File(app.cacheDir, "local-cancel.flag").also { it.delete() }
        cancelFlag = cancel
        if (cancelRequested) { _ui.value = Ui(Phase.Idle, Str.get(R.string.cancelled)); return }

        val bloat = File(ws, "bloat")
        val out = File(ws, "builds")
        val common = listOf("--device", form.device, "--kind", form.kind, "--region", form.region, "--cancel", cancel.path)

        // Aşama 0: bloat dosyalarını indir ve doğrula (önbelleğe alınır, tekrar indirilmez).
        stage = 0
        if (!finish(py(app, root, nativeDir, listOf("--download-bloat", "--bloat-dir", bloat.path) + common))) return

        // Aşama 1: OTA'yı indir, partition'ları çıkar, süper imajı ve paketi oluştur.
        stage = 1; step = 1; stepTitle = ""
        _ui.update { it.copy(step = currentRow(), progress = overall(null)) }
        val args = mutableListOf("--bloat-dir", bloat.path, "--output", out.path, "--ota", ota)
        if (base.isNotBlank()) args += listOf("--base", base)
        replacements.forEach { args += listOf("--replace-image", "${it.name}=${it.path}") }
        if (form.device == Catalog.X9U) args += if (form.abl == "yes") "--vulnerable-abl" else "--stock-abl"
        if (!finish(py(app, root, nativeDir, args + common))) return

        val r = result ?: error(Str.get(R.string.err_no_result))
        val path = r.optString("zip").ifEmpty { r.optString("folder") }
        _ui.value = Ui(Phase.Done, Str.get(R.string.local_done), resultPath = path, step = 5, fromFile = sourceIsFile, isBuild = true)
    }

    /** Aşama çıkış kodunu değerlendirir; devam edilebiliyorsa true döner. */
    private fun finish(code: Int): Boolean {
        when {
            code == 0 && !cancelRequested -> return true
            code == 130 || cancelRequested -> _ui.value = Ui(Phase.Idle, Str.get(R.string.cancelled))
            else -> _ui.value = Ui(Phase.Failed, lastError ?: Str.get(R.string.local_failed_code, code))
        }
        return false
    }

    private fun py(app: Context, root: File, nativeDir: String, argv: List<String>): Int {
        if (!Python.isStarted()) Python.start(AndroidPlatform(app))
        return Python.getInstance().getModule("android_entry")
            .callAttr("run", root.path, nativeDir, argv.toTypedArray(), LogSink(::handleLine))
            .toInt()
    }

    private fun setMessage(msg: String) = _ui.update { it.copy(message = msg) }

    /** Build sayfasındaki 5 satırdan hangisi çalışıyor: 0 bloat, 1 OTA, 2 hazırlık, 3 imaj çıkarma/build, 4 paketleme, 5 bitti. */
    private fun currentRow(): Int = if (stage == 0) 0 else step.coerceIn(1, 5)

    private fun overall(download: Float?): Float {
        val sub = if (stage == 1 && step == 1) (download ?: 0f) else 0f
        return ((currentRow() + sub) / 5f).coerceIn(0f, 1f)
    }

    private fun handleLine(line: String) {
        when {
            line.startsWith("@@DL ") -> {
                val p = line.split(" ", limit = 4)
                val done = p.getOrNull(1)?.toLongOrNull() ?: return
                val total = p.getOrNull(2)?.toLongOrNull() ?: 0L
                val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                val label = Str.get(if (stage == 0) R.string.dl_bloat else R.string.dl_ota)
                val size = if (total > 0) "${"%.2f".format(done / 1e9)} / ${"%.2f".format(total / 1e9)} GB"
                else "${"%.2f".format(done / 1e9)} GB"
                _ui.update { it.copy(message = "$label · $size", progress = overall(fraction)) }
            }
            line.startsWith("@@IMG ") -> {
                val p = line.split(" ")
                val size = p.getOrNull(2)?.toLongOrNull()
                if (p.size >= 3 && size != null) scanTmp.add(ImageInfo(p[1], size, p.getOrNull(3)?.toLongOrNull() ?: 0L))
            }
            line.startsWith("@@RESULT ") -> result = runCatching { JSONObject(line.removePrefix("@@RESULT ")) }.getOrNull()
            line.startsWith("@@") -> Unit
            line.startsWith("Invalid sparse file format at header magic") -> Unit   // lpmake: ham imaj sparse değil, zararsız
            else -> {
                if (line.isNotBlank()) {
                    _log.update { (it + line).takeLast(500) }
                    val row = currentRow()
                    _stepLogs.update { m -> m + (row to ((m[row].orEmpty() + line).takeLast(200))) }
                }
                val m = STEP.matchEntire(line)
                if (m != null) {
                    step = m.groupValues[1].toInt()
                    stepTitle = m.groupValues[2]
                    val prefix = Str.get(if (stage == 0) R.string.stage_bloat else R.string.stage_build)
                    _ui.update { it.copy(message = Str.get(R.string.step_fmt, prefix, step, stepTitle), progress = overall(null), step = currentRow()) }
                } else if (line.startsWith("ERROR:")) {
                    lastError = line.removePrefix("ERROR:").trim()
                }
            }
        }
    }

    private val STEP = Regex("""STEP (\d)/5 • (.*)""")
}
