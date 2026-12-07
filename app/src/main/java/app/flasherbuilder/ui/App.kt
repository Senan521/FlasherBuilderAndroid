@file:OptIn(ExperimentalMaterial3Api::class)

package app.flasherbuilder.ui

import android.app.LocaleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.flasherbuilder.R
import app.flasherbuilder.Str
import app.flasherbuilder.data.LocalEngine
import app.flasherbuilder.data.LocalExport
import app.flasherbuilder.data.LocalInbox
import app.flasherbuilder.data.MainViewModel
import app.flasherbuilder.data.NativeTools
import app.flasherbuilder.data.UpdateChecker
import app.flasherbuilder.data.Phase
import app.flasherbuilder.data.Ui
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ───────────────────────── Gezinme durumu ─────────────────────────

enum class Tab { Build, Log, Settings }
private enum class Push { None, Kind, Region, Language }

@Composable
fun App(vm: MainViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf(Tab.Build) }
    var push by rememberSaveable { mutableStateOf(Push.None) }
    var showDevices by rememberSaveable { mutableStateOf(false) }
    var sheetDismissed by rememberSaveable { mutableStateOf(false) }
    var darkOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }   // null: sistemi izle
    val ui by vm.ui.collectAsState()

    LaunchedEffect(ui.phase) { if (ui.phase == Phase.Running) sheetDismissed = false }
    // Çıkarılan imajlar / taşınan OTA dosyası diskte değişir; liste her durum değişiminde diskten okunur.
    LaunchedEffect(ui.phase) { vm.refreshStaged() }

    BackHandler(enabled = push != Push.None || showDevices) {
        if (push != Push.None) push = Push.None else showDevices = false
    }

    FlasherTheme(dark = darkOverride) {
        val pal = LocalIosPalette.current
        Box(Modifier.fillMaxSize().background(pal.bg)) {
            AppShell(tab = tab, onTab = { tab = it }) {
                when (tab) {
                    Tab.Build -> BuildTabContent(
                        vm, onOpenKind = { push = Push.Kind }, onOpenRegion = { push = Push.Region },
                        onOpenDevices = { showDevices = true },
                    )
                    Tab.Log -> LogTabContent(vm)
                    Tab.Settings -> SettingsTabContent(
                        vm,
                        darkOverride, { darkOverride = it }, onOpenLanguage = { push = Push.Language },
                    )
                }
            }

            AnimatedVisibility(
                visible = push != Push.None,
                enter = slideInHorizontally(initialOffsetX = { it }),
                exit = slideOutHorizontally(targetOffsetX = { it }),
            ) {
                when (push) {
                    Push.Kind -> OptionPushScreen(
                        title = stringResource(R.string.field_kind),
                        options = vm.currentDevice?.types?.map { it.kind }.orEmpty(),
                        current = vm.form.kind, onBack = { push = Push.None },
                    ) { vm.selectKind(it); push = Push.None }
                    Push.Region -> OptionPushScreen(
                        title = stringResource(R.string.field_region),
                        options = vm.currentType?.regions?.map { it.region }.orEmpty(),
                        current = vm.form.region, showCode = true,
                        labelFor = { regionLabel(it) }, onBack = { push = Push.None },
                    ) { vm.selectRegion(it); push = Push.None }
                    Push.Language -> if (Build.VERSION.SDK_INT >= 33) LanguagePushScreen(onBack = { push = Push.None })
                    Push.None -> {}
                }
            }

            AnimatedVisibility(
                visible = showDevices,
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it }),
            ) { DeviceSheet(vm, onClose = { showDevices = false }) }

            val showBuildSheet = (ui.busy && ui.isBuild) || (ui.phase == Phase.Done && !sheetDismissed)
            AnimatedVisibility(
                visible = showBuildSheet,
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it }),
            ) { BuildSheet(ui, vm.form.device, regionLabel(vm.form.region), onCancel = vm::cancel, onClose = { sheetDismissed = true }) }

            vm.stageProgress?.let { p ->
                CopyProgressCard(p, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp))
            }

            if (ui.phase == Phase.Failed) MissingInfoAlert(ui.message, onDismiss = vm::dismissError)
            else vm.stageError?.let { MissingInfoAlert(it, onDismiss = vm::clearStageError) }
        }
    }
}

// ───────────────────────── İskelet: sekmeler + kaydırma ─────────────────────────

@Composable
private fun AppShell(tab: Tab, onTab: (Tab) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        key(tab) {
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 180.dp),
                content = content,
            )
        }
        TabBar(tab, onTab, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun TabBar(tab: Tab, onTab: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val pal = LocalIosPalette.current
    Surface(
        color = pal.card.copy(alpha = .94f),
        shape = RoundedCornerShape(28.dp),
        shadowElevation = 12.dp,
        modifier = modifier
            .padding(horizontal = 24.dp)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = 14.dp)
            .fillMaxWidth(),
    ) {
        Row(Modifier.padding(5.dp)) {
            TabItem(Tab.Build, tab, onTab, Icons.Filled.Add, stringResource(R.string.tab_build))
            TabItem(Tab.Log, tab, onTab, Icons.Filled.Description, stringResource(R.string.log_title))
            TabItem(Tab.Settings, tab, onTab, Icons.Filled.Settings, stringResource(R.string.tab_settings))
        }
    }
}

@Composable
private fun RowScope.TabItem(
    target: Tab, current: Tab, onTab: (Tab) -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
) {
    val pal = LocalIosPalette.current
    val on = target == current
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(24.dp))
            .background(if (on) pal.fill else Color.Transparent)
            .clickable { onTab(target) }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = if (on) pal.blue else pal.mute, modifier = Modifier.size(22.dp))
        Text(label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = if (on) pal.blue else pal.mute)
    }
}

// ───────────────────────── Ortak bileşenler ─────────────────────────

@Composable
private fun LargeTitle(text: String) {
    Text(text, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 14.dp), color = LocalIosPalette.current.ink, fontSize = 34.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun SectionHeader(text: String) {
    val pal = LocalIosPalette.current
    Text(text, modifier = Modifier.padding(start = 16.dp, top = 26.dp, bottom = 7.dp), fontSize = 13.sp, color = pal.mute)
}

@Composable
private fun IosCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val pal = LocalIosPalette.current
    Surface(shape = RoundedCornerShape(22.dp), color = pal.card, modifier = modifier.fillMaxWidth()) {
        Column(content = content)
    }
}

@Composable
private fun IosRow(
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    title: String,
    trailingText: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    showChevron: Boolean = false,
    titleColor: Color = LocalIosPalette.current.ink,
) {
    val pal = LocalIosPalette.current
    var base = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    if (onClick != null) base = base.clickable(onClick = onClick)
    Row(base.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        leading?.invoke()
        Text(title, modifier = Modifier.weight(1f), color = titleColor, fontSize = 17.sp)
        trailingText?.let { Text(it, color = pal.mute) }
        trailing?.invoke()
        if (showChevron) Icon(Icons.Filled.ChevronRight, null, tint = pal.mute.copy(alpha = .6f))
    }
}

/** iOS stili 30×30 renkli köşeli rozet, satırların başındaki simgeler için (Tür, Bölge…). */
@Composable
private fun IconBadge(color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(color), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(17.dp))
    }
}

/** Satırları kart içinde, aralarına ince ayırıcı koyarak dizer (ilk/son satırın önünde/sonrasında çizgi olmaz). */
@Composable
private fun <T> IosRows(items: List<T>, row: @Composable (T) -> Unit) {
    val pal = LocalIosPalette.current
    IosCard {
        items.forEachIndexed { i, item ->
            row(item)
            if (i != items.lastIndex) HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = pal.sep)
        }
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = LocalIosPalette.current.ink, fontSize = 17.sp)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SegmentedRow(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val pal = LocalIosPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(99.dp)).background(pal.fill).padding(3.dp)) {
        options.forEach { (label, value) ->
            val on = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(99.dp))
                    .background(if (on) pal.seg else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = pal.ink) }
        }
    }
}

/** Satır görünümlü, tek satırlık, kenarlıksız metin alanı (uzun bağlantılar büyümez, yatay kayar). */
@Composable
private fun RowTextField(value: String, onValue: (String) -> Unit, placeholder: String = "") {
    val pal = LocalIosPalette.current
    Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Text(placeholder, color = pal.mute, fontSize = 17.sp)
        BasicTextField(
            value = value, onValueChange = onValue, singleLine = true,
            textStyle = LocalTextStyle.current.copy(color = pal.ink, fontSize = 17.sp),
            cursorBrush = SolidColor(pal.blue),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PillButton(
    text: String, modifier: Modifier = Modifier, enabled: Boolean = true,
    color: Color = LocalIosPalette.current.blue, textColor: Color = Color.White,
    onClick: () -> Unit,
) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(99.dp), color = color, modifier = modifier.fillMaxWidth().height(52.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text, color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        }
    }
}

private fun sizeLabel(bytes: Long): String =
    if (bytes >= 1_000_000_000L) "%.2f GB".format(bytes / 1e9) else "%.1f MB".format(bytes / 1e6)

@Composable
private fun regionLabel(code: String): String = when (code) {
    "GLO" -> stringResource(R.string.region_glo)
    "EU" -> stringResource(R.string.region_eu)
    "IN" -> stringResource(R.string.region_in)
    "NA" -> stringResource(R.string.region_na)
    "CN" -> stringResource(R.string.region_cn)
    "APC" -> stringResource(R.string.region_apc)
    "ID" -> stringResource(R.string.region_id)
    "JP" -> stringResource(R.string.region_jp)
    "MX" -> stringResource(R.string.region_mx)
    "MY" -> stringResource(R.string.region_my)
    "SG" -> stringResource(R.string.region_sg)
    "TH" -> stringResource(R.string.region_th)
    "TW" -> stringResource(R.string.region_tw)
    "VN" -> stringResource(R.string.region_vn)
    else -> code
}

// ───────────────────────── Oluştur sekmesi ─────────────────────────

@Composable
private fun BuildTabContent(vm: MainViewModel, onOpenKind: () -> Unit, onOpenRegion: () -> Unit, onOpenDevices: () -> Unit) {
    val pal = LocalIosPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val form = vm.form
    val scan by vm.scan.collectAsState()
    var sourceMode by rememberSaveable { mutableStateOf(0) }   // 0: bağlantı, 1: dosya
    var freeGb by remember { mutableStateOf(0.0) }
    LaunchedEffect(Unit) { freeGb = LocalEngine.freeBytes(ctx) / 1e9 }

    val otaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.stageFile("OTA", u) }
    val basePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.stageFile("BASE", u) }
    val imgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.pickImage(u) }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.start() }

    LargeTitle(stringResource(R.string.app_name))
    SideTaskBanner(vm.ui.collectAsState().value, onCancel = vm::cancel)

    IosCard {
        Column(Modifier.fillMaxWidth().padding(vertical = 26.dp, horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.PhoneAndroid, null, tint = pal.blue, modifier = Modifier.size(64.dp))
            Spacer(Modifier.height(10.dp))
            Text(form.device, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onOpenDevices) { Text(stringResource(R.string.device_change), color = pal.blue) }
        }
    }

    SectionHeader(stringResource(R.string.package_header))
    IosRows(listOf("kind", "region")) { key ->
        if (key == "kind") {
            IosRow(
                onClick = onOpenKind, leading = { IconBadge(Color(0xFF5856D6), Icons.Filled.Build) },
                title = stringResource(R.string.field_kind), trailingText = form.kind, showChevron = true,
            )
        } else {
            IosRow(
                onClick = onOpenRegion, leading = { IconBadge(pal.blue, Icons.Filled.Public) },
                title = stringResource(R.string.field_region), trailingText = regionLabel(form.region), showChevron = true,
            )
        }
    }

    if (vm.needsAbl) {
        SectionHeader(stringResource(R.string.abl_question))
        SegmentedRow(listOf(stringResource(R.string.yes) to "yes", stringResource(R.string.no) to "no"), form.abl) { vm.saveForm(form.copy(abl = it)) }
    }

    SectionHeader(stringResource(R.string.source_header))
    SegmentedRow(
        listOf(stringResource(R.string.source_link) to "link", stringResource(R.string.source_file) to "file"),
        if (sourceMode == 0) "link" else "file",
    ) { sourceMode = if (it == "link") 0 else 1 }

    SourceBlock(stringResource(R.string.field_ota), sourceMode, form.otaUrl, { vm.saveForm(form.copy(otaUrl = it)) }, vm.otaFile, { otaPicker.launch(arrayOf("*/*")) }, { vm.clearStaged("OTA") })
    if (vm.needsBase) {
        SourceBlock(stringResource(R.string.field_base), sourceMode, form.baseOtaUrl, { vm.saveForm(form.copy(baseOtaUrl = it)) }, vm.baseFile, { basePicker.launch(arrayOf("*/*")) }, { vm.clearStaged("BASE") })
    }

    SectionHeader(stringResource(R.string.advanced_header))
    IosCard { SwitchRow(stringResource(R.string.img_toggle), vm.changeImage, vm::updateChangeImage) }

    if (vm.changeImage) {
        Text(stringResource(R.string.img_hint), modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp), color = pal.mute, fontSize = 13.sp)

        if (vm.images.isNotEmpty()) {
            SectionHeader(stringResource(R.string.img_replacing))
            IosRows(vm.images) { img ->
                IosRow(title = "${img.name}.img", trailingText = sizeLabel(img.bytes), trailing = { TextButton(onClick = { vm.removeImage(img.name) }) { Text(stringResource(R.string.remove), color = pal.red) } })
            }
        }

        SectionHeader(stringResource(R.string.source_header) + " · " + stringResource(R.string.img_title_short))
        IosCard {
            RowTextField(form.imageUrl, { vm.saveForm(form.copy(imageUrl = it)) }, placeholder = "https://")
            HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = pal.sep)
            IosRow(onClick = vm::scanImages, title = stringResource(R.string.img_scan_btn), titleColor = pal.blue)
        }

        scan?.let { list ->
            val offered = list.filter { it.name !in LocalInbox.BLOCKED }
            SectionHeader(stringResource(R.string.img_list_title))
            IosRows(offered) { info ->
                IosRow(
                    onClick = { vm.toggleImage(info.name) }, title = "${info.name}.img", trailingText = sizeLabel(info.size),
                    trailing = { if (info.name in vm.selected) Icon(Icons.Filled.Check, null, tint = pal.blue) },
                )
            }
            if (vm.selected.isNotEmpty()) {
                PillButton(stringResource(R.string.img_extract_btn, vm.selected.size), Modifier.padding(top = 12.dp), onClick = vm::extractSelected)
            }
        }

        IosCard(Modifier.padding(top = 8.dp)) {
            IosRow(onClick = { imgPicker.launch(arrayOf("*/*")) }, title = stringResource(R.string.img_pick_btn), titleColor = pal.blue)
        }
    }

    SectionHeader(stringResource(R.string.storage_header))
    IosCard { IosRow(title = stringResource(R.string.free_label), trailingText = "%.1f GB".format(freeGb)) }
    Text(stringResource(R.string.local_hint), modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), color = pal.mute, fontSize = 13.sp)

    Spacer(Modifier.height(18.dp))
    PillButton(stringResource(R.string.start_build)) {
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else vm.start()
    }
    Spacer(Modifier.height(40.dp))
}

@Composable
private fun SourceBlock(
    label: String, mode: Int, url: String, onUrl: (String) -> Unit,
    staged: LocalInbox.Staged?, onPick: () -> Unit, onClear: () -> Unit,
) {
    val pal = LocalIosPalette.current
    SectionHeader(label)
    IosCard {
        when {
            mode == 0 -> RowTextField(url, onUrl, placeholder = "https://")
            staged != null -> IosRow(title = staged.name, trailingText = sizeLabel(staged.bytes), trailing = { TextButton(onClick = onClear) { Text(stringResource(R.string.remove), color = pal.red) } })
            else -> IosRow(onClick = onPick, title = stringResource(R.string.pick_zip), titleColor = pal.blue)
        }
    }
}

// ───────────────────────── Günlük sekmesi ─────────────────────────

@Composable
private fun LogTabContent(vm: MainViewModel) {
    val pal = LocalIosPalette.current
    val ctx = LocalContext.current
    val log by vm.log.collectAsState()
    LargeTitle(stringResource(R.string.log_title))
    if (log.isEmpty()) {
        Text(stringResource(R.string.log_empty), color = pal.mute, fontSize = 13.sp)
    } else {
        IosCard {
            Text(log.joinToString("\n"), modifier = Modifier.padding(16.dp), color = pal.ink, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 19.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(stringResource(R.string.copy_log), Modifier.weight(1f), color = pal.fill, textColor = pal.blue) {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", log.joinToString("\n")))
                Toast.makeText(ctx, ctx.getString(R.string.copied), Toast.LENGTH_SHORT).show()
            }
            PillButton(stringResource(R.string.clear_log), Modifier.weight(1f), color = pal.fill, textColor = pal.red, onClick = vm::clearLog)
        }
    }
    Spacer(Modifier.height(40.dp))
}

// ───────────────────────── Ayarlar sekmesi ─────────────────────────

@Composable
private fun SettingsTabContent(vm: MainViewModel, darkOverride: Boolean?, onDarkOverride: (Boolean?) -> Unit, onOpenLanguage: () -> Unit) {
    val pal = LocalIosPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var usage by remember { mutableStateOf(LocalEngine.WorkspaceUsage(0, 0, 0, 0)) }
    var refresh by remember { mutableStateOf(0) }
    var probes by remember { mutableStateOf<List<NativeTools.Probe>?>(null) }
    // Dosya taraması ana iş parçacığını bloklamasın; temizledikten sonra da yeniden hesaplanır.
    LaunchedEffect(refresh) { usage = withContext(Dispatchers.IO) { LocalEngine.workspaceUsage(ctx) } }

    LargeTitle(stringResource(R.string.tab_settings))

    SectionHeader(stringResource(R.string.appearance_header))
    IosCard { SwitchRow(stringResource(R.string.dark_mode), darkOverride ?: isSystemInDarkTheme()) { onDarkOverride(it) } }

    if (Build.VERSION.SDK_INT >= 33) {
        SectionHeader(stringResource(R.string.language))
        IosCard { IosRow(onClick = onOpenLanguage, title = stringResource(R.string.language), showChevron = true) }
    }

    SectionHeader(stringResource(R.string.storage_header))
    IosRows(listOf(0, 1, 2, 3, 4)) { i ->
        when (i) {
            0 -> IosRow(title = stringResource(R.string.workspace_label), trailingText = sizeLabel(usage.total))
            1 -> IosRow(title = stringResource(R.string.bloat_cache_label), trailingText = sizeLabel(usage.bloat))
            2 -> IosRow(title = stringResource(R.string.builds_label), trailingText = sizeLabel(usage.builds))
            3 -> IosRow(title = stringResource(R.string.imported_label), trailingText = sizeLabel(usage.imported + usage.other))
            else -> IosRow(
                onClick = { vm.clearWorkspace(); refresh++ },
                title = stringResource(R.string.clear_workspace_action), titleColor = pal.red,
            )
        }
    }
    Text(stringResource(R.string.workspace_hint), modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), color = pal.mute, fontSize = 13.sp)

    SectionHeader(stringResource(R.string.about_header))
    val versionName = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
    var checking by remember { mutableStateOf(false) }
    var updateText by remember { mutableStateOf<String?>(null) }
    var updateUrl by remember { mutableStateOf<String?>(null) }
    IosCard {
        IosRow(title = stringResource(R.string.version_label), trailingText = versionName)
        HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = pal.sep)
        IosRow(
            onClick = {
                if (!checking) {
                    checking = true; updateText = null; updateUrl = null
                    scope.launch {
                        try {
                            val r = UpdateChecker.check(versionName)
                            updateText = if (r.newer) Str.get(R.string.update_available, r.latest) else Str.get(R.string.up_to_date, versionName)
                            if (r.newer) updateUrl = r.url
                        } catch (e: Exception) {
                            updateText = Str.get(R.string.update_error)
                        } finally {
                            checking = false
                        }
                    }
                }
            },
            title = stringResource(if (checking) R.string.checking_updates else R.string.check_updates), titleColor = pal.blue,
            trailing = { if (checking) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = pal.blue) },
        )
        updateText?.let {
            HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = pal.sep)
            IosRow(title = it, titleColor = if (updateUrl != null) pal.green else pal.ink)
        }
        updateUrl?.let { url ->
            HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = pal.sep)
            IosRow(
                onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) },
                title = stringResource(R.string.open_download_page), titleColor = pal.blue, showChevron = true,
            )
        }
    }

    SectionHeader(stringResource(R.string.diagnostics_header))
    IosCard {
        IosRow(onClick = { scope.launch { probes = NativeTools.probe(ctx) } }, title = stringResource(R.string.probe_btn), titleColor = pal.blue)
        probes?.forEach { r ->
            HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = pal.sep)
            IosRow(title = r.name, trailingText = if (r.ok) stringResource(R.string.probe_running) else r.detail, titleColor = if (r.ok) pal.ink else pal.red)
        }
    }
    Spacer(Modifier.height(40.dp))
}

// ───────────────────────── Cihaz seçimi (alt sayfa) ─────────────────────────

@Composable
private fun DeviceSheet(vm: MainViewModel, onClose: () -> Unit) {
    val pal = LocalIosPalette.current
    var query by remember { mutableStateOf("") }
    var detecting by remember { mutableStateOf(false) }
    var detectMsg by remember { mutableStateOf<String?>(null) }
    val groups = remember(query) { vm.catalog.filter { it.name.contains(query, ignoreCase = true) }.groupBy { it.name.substringBefore(' ') } }
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.device_pick_title), Modifier.weight(1f), color = pal.ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                TextButton(onClick = onClose) { Text(stringResource(R.string.close), color = pal.blue) }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                SearchField(query) { query = it }
                SectionHeader(stringResource(R.string.detect_header))
                IosCard {
                    IosRow(
                        onClick = {
                            if (!detecting) {
                                detecting = true; detectMsg = null
                                vm.detectDevice { info ->
                                    detecting = false
                                    if (info.matched != null) onClose()
                                    else detectMsg = Str.get(R.string.detect_none, info.marketName.ifEmpty { info.model }.ifEmpty { "?" })
                                }
                            }
                        },
                        leading = { IconBadge(pal.green, Icons.Filled.PhoneAndroid) },
                        title = stringResource(if (detecting) R.string.detecting else R.string.detect_device), titleColor = pal.blue,
                    )
                }
                detectMsg?.let { Text(it, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), color = pal.mute, fontSize = 13.sp) }
                groups.forEach { (brand, devices) ->
                    SectionHeader(brand)
                    IosRows(devices) { d ->
                        IosRow(onClick = { vm.selectDevice(d.name); onClose() }, title = d.name, trailing = { if (d.name == vm.form.device) Icon(Icons.Filled.Check, null, tint = pal.blue) })
                    }
                }
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

@Composable
private fun SearchField(value: String, onValue: (String) -> Unit) {
    val pal = LocalIosPalette.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(99.dp)).background(pal.fill).height(42.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, null, tint = pal.mute, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(stringResource(R.string.device_search), color = pal.mute, fontSize = 15.sp)
            BasicTextField(value = value, onValueChange = onValue, singleLine = true, textStyle = LocalTextStyle.current.copy(color = pal.ink, fontSize = 15.sp), cursorBrush = SolidColor(pal.blue))
        }
    }
}

// ───────────────────────── Seçim sayfaları (tür / bölge / dil) ─────────────────────────

@Composable
private fun OptionPushScreen(
    title: String, options: List<String>, current: String, showCode: Boolean = false,
    labelFor: @Composable (String) -> String = { it }, onBack: () -> Unit, onSelect: (String) -> Unit,
) {
    val pal = LocalIosPalette.current
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = pal.blue) }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                LargeTitle(title)
                IosRows(options) { opt ->
                    IosRow(onClick = { onSelect(opt) }, title = labelFor(opt), trailingText = if (showCode) opt else null, trailing = { if (opt == current) Icon(Icons.Filled.Check, null, tint = pal.blue) })
                }
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

@RequiresApi(33)
@Composable
private fun LanguagePushScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val currentList = ctx.getSystemService(LocaleManager::class.java).applicationLocales
    val currentTag = if (currentList.isEmpty) "" else currentList[0]?.language.orEmpty()
    OptionPushScreen(
        title = stringResource(R.string.language),
        options = listOf("", "en", "tr"),
        current = currentTag,
        labelFor = { tag -> when (tag) { "en" -> stringResource(R.string.lang_en); "tr" -> stringResource(R.string.lang_tr); else -> stringResource(R.string.lang_system) } },
        onBack = onBack,
    ) { tag ->
        ctx.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        onBack()
    }
}

// ───────────────────────── Build sayfası (tam ekran sayfa) ─────────────────────────

@Composable
private fun BuildSheet(ui: Ui, deviceLabel: String, regionLabel: String, onCancel: () -> Unit, onClose: () -> Unit) {
    val pal = LocalIosPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportProgress by remember { mutableStateOf<Float?>(null) }
    var exportMessage by remember { mutableStateOf<String?>(null) }
    val animated by animateFloatAsState(targetValue = ui.progress ?: 0f, label = "progress")
    val fraction = if (ui.busy) animated else 1f
    val stepLogs by LocalEngine.stepLogs.collectAsState()
    var expandedStep by remember { mutableStateOf<Int?>(null) }
    // Satırlar gerçek build adımlarına karşılık gelir. OTA cihazdan seçildiyse "indiriliyor" yerine "hazırlanıyor" yazar.
    val stepLabels = listOf(
        stringResource(R.string.step_bloat),
        stringResource(if (ui.fromFile) R.string.step_ota_file else R.string.step_ota_link),
        stringResource(R.string.step_assets),
        stringResource(R.string.step_extract),
        stringResource(R.string.step_package),
    )

    Box(Modifier.fillMaxSize().background(pal.bg)) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (ui.phase == Phase.Done) stringResource(R.string.package_ready_title) else stringResource(R.string.generating_title),
                    Modifier.weight(1f), color = pal.ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
                )
                if (ui.phase == Phase.Done) TextButton(onClick = onClose) { Text(stringResource(R.string.close), color = pal.blue) }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {   // tam kare: halka daire kalır
                        Canvas(Modifier.fillMaxSize()) {
                            val stroke = 14.dp.toPx()
                            val diameter = size.minDimension - stroke                    // çizgi kalınlığı kadar pay: kenarlar kırpılmaz
                            val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                            val arcSize = Size(diameter, diameter)
                            drawArc(color = pal.fill, startAngle = -90f, sweepAngle = 360f, useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(stroke))
                            if (fraction > 0f) {
                                drawArc(
                                    color = if (ui.phase == Phase.Done) pal.green else pal.blue,
                                    startAngle = -90f, sweepAngle = 360f * fraction, useCenter = false,
                                    topLeft = topLeft, size = arcSize, style = Stroke(stroke, cap = StrokeCap.Round),
                                )
                            }
                        }
                        Text("${(fraction * 100).toInt()}%", color = pal.ink, fontSize = 52.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Text("$deviceLabel, $regionLabel", Modifier.fillMaxWidth(), color = pal.mute, fontSize = 13.sp, textAlign = TextAlign.Center)

                IosCard(Modifier.padding(top = 18.dp)) {
                    stepLabels.forEachIndexed { i, label ->
                        val state = if (i < ui.step) 2 else if (i == ui.step && ui.busy) 1 else 0
                        StepRow(
                            label = label, state = state, expanded = expandedStep == i,
                            onToggle = { expandedStep = if (expandedStep == i) null else i },
                            lines = stepLogs[i].orEmpty(),
                            liveMessage = if (state == 1) ui.message else null,
                        )
                        if (i != stepLabels.lastIndex) HorizontalDivider(Modifier.padding(start = 48.dp), thickness = 0.5.dp, color = pal.sep)
                    }
                }
                ui.message.takeIf { it.isNotBlank() && ui.phase == Phase.Failed }?.let {
                    Text(it, Modifier.fillMaxWidth().padding(top = 10.dp), color = pal.red, fontSize = 13.sp, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(18.dp))
                when {
                    ui.busy -> PillButton(stringResource(R.string.cancel_build), color = pal.fill, textColor = pal.blue, onClick = onCancel)
                    ui.phase == Phase.Done -> {
                        val zipPath = ui.resultPath
                        val p = exportProgress
                        when {
                            p != null -> LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                            zipPath != null && zipPath.endsWith(".zip") -> PillButton(stringResource(R.string.export_btn)) {
                                exportProgress = 0f
                                scope.launch {
                                    exportMessage = try {
                                        Str.get(R.string.export_ok, LocalExport.toDownloads(ctx, File(zipPath)) { exportProgress = it })
                                    } catch (e: Exception) {
                                        Str.get(R.string.export_fail, e.message ?: "")
                                    } finally {
                                        exportProgress = null
                                    }
                                }
                            }
                        }
                        exportMessage?.let { Text(it, Modifier.padding(top = 10.dp), color = pal.ink, fontSize = 13.sp) }
                        Text(stringResource(R.string.new_build_hint), Modifier.fillMaxWidth().padding(top = 10.dp), color = pal.mute, fontSize = 13.sp, textAlign = TextAlign.Center)
                    }
                }
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

/** Cihazdan dosya seçilince (kopyalanırken) ekranın altında beliren küçük ilerleme kartı. */
@Composable
private fun CopyProgressCard(progress: Float, modifier: Modifier = Modifier) {
    val pal = LocalIosPalette.current
    Surface(shape = RoundedCornerShape(18.dp), color = pal.card, shadowElevation = 10.dp, modifier = modifier.padding(horizontal = 24.dp).fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.staging_title), Modifier.weight(1f), color = pal.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                if (progress > 0f) Text("${(progress * 100).toInt()}%", color = pal.mute, fontSize = 14.sp)
            }
            // Dosya boyutu bilinmiyorsa belirsiz (kayan) çubuk gösterilir.
            if (progress > 0f) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = pal.blue, trackColor = pal.fill)
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = pal.blue, trackColor = pal.fill)
        }
    }
}

/** Adım satırı: 0 bekliyor (boş daire), 1 sürüyor (dönen gösterge), 2 bitti (yeşil onay). */
@Composable
private fun StepRow(label: String, state: Int, expanded: Boolean, onToggle: () -> Unit, lines: List<String>, liveMessage: String?) {
    val pal = LocalIosPalette.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onToggle).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(22.dp).clip(CircleShape)
                    .background(if (state == 2) pal.green else Color.Transparent)
                    .border(2.dp, if (state == 2) pal.green else if (state == 1) pal.blue else pal.fill, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                when (state) {
                    2 -> Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(13.dp))
                    1 -> CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = pal.blue)
                }
            }
            Text(label, Modifier.weight(1f), color = if (state == 0) pal.mute else pal.ink, fontSize = 16.sp)
            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = pal.mute.copy(alpha = .7f))
        }
        AnimatedVisibility(visible = expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 50.dp, end = 16.dp, bottom = 12.dp)) {
                liveMessage?.takeIf { it.isNotBlank() }?.let { Text(it, color = pal.blue, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) }
                if (lines.isEmpty() && liveMessage.isNullOrBlank()) {
                    Text(stringResource(R.string.step_no_details), color = pal.mute, fontSize = 13.sp)
                } else if (lines.isNotEmpty()) {
                    Box(Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(RoundedCornerShape(10.dp)).background(pal.fill).verticalScroll(rememberScrollState()).padding(10.dp)) {
                        Text(lines.joinToString("\n"), color = pal.ink, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp)
                    }
                }
            }
        }
    }
}

/** Build dışı yan işlemler (imaj tarama/çıkarma) için üstte küçük durum şeridi. */
@Composable
private fun SideTaskBanner(ui: Ui, onCancel: () -> Unit) {
    val pal = LocalIosPalette.current
    if (ui.isBuild || ui.message.isBlank()) return
    if (!ui.busy && ui.phase != Phase.Idle) return
    // "İptal edildi" bir başarı değil: yeşil onayla göstermeyiz.
    if (!ui.busy && ui.message == stringResource(R.string.cancelled)) return
    IosCard(Modifier.padding(bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ui.busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = pal.blue)
            else Icon(Icons.Filled.Check, null, tint = pal.green, modifier = Modifier.size(18.dp))
            Text(ui.message, Modifier.weight(1f), color = pal.ink, fontSize = 14.sp)
            if (ui.busy) TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel), color = pal.red) }
        }
        val barValue = ui.progress
        if (ui.busy && barValue != null) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LinearProgressIndicator(progress = { barValue }, modifier = Modifier.weight(1f), color = pal.blue, trackColor = pal.fill)
                Text("${(barValue * 100).toInt()}%", color = pal.mute, fontSize = 13.sp)
            }
        }
    }
}

// ───────────────────────── Eksik bilgi uyarısı ─────────────────────────

@Composable
private fun MissingInfoAlert(message: String, onDismiss: () -> Unit) {
    val pal = LocalIosPalette.current
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .4f)), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(20.dp), color = pal.card, modifier = Modifier.width(290.dp)) {
            Column(Modifier.padding(22.dp, 22.dp, 22.dp, 16.dp)) {
                Text(stringResource(R.string.missing_info_title), color = pal.ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text(message, Modifier.padding(top = 6.dp, bottom = 18.dp), color = pal.ink, fontSize = 15.sp)
                PillButton(stringResource(R.string.ok_button), onClick = onDismiss)
            }
        }
    }
}
