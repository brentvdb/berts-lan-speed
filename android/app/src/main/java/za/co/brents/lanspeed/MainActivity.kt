package za.co.brents.lanspeed

import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import za.co.brents.lanspeed.core.TestResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val Bg = Color(0xFF0E0B1F)
val PanelC = Color(0xFF171332)
val PanelHi = Color(0xFF221C47)
val LineC = Color(0xFF2E2760)
val TextC = Color(0xFFE8E6FF)
val Muted = Color(0xFF9590C4)
val Cyan = Color(0xFF00F0FF)
val Pink = Color(0xFFFF28C8)
val GreenC = Color(0xFF78FF78)
val Amber = Color(0xFFFFC040)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Cyan, onPrimary = Bg, secondary = Pink, background = Bg, surface = PanelC,
                    onSurface = TextC, onBackground = TextC, surfaceVariant = PanelHi, outline = LineC,
                )
            ) {
                Surface(color = Bg, modifier = Modifier.fillMaxSize()) {
                    AppScreen(viewModel())
                }
            }
        }
    }
}

@Composable
fun AppScreen(vm: MainViewModel) {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Bert's LAN Speed", color = Cyan, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text("Test the real speed between devices on your network", color = Muted, fontSize = 12.sp)
            }
        }
        TabRow(selectedTabIndex = tab, containerColor = Bg, contentColor = Cyan) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Speed test") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("History (${vm.history.size})") })
        }
        if (tab == 0) TestTab(vm) else HistoryTab(vm)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, border: Color = LineC, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = PanelC,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, border),
    ) {
        Box(Modifier.padding(14.dp)) { content() }
    }
}

@Composable
fun Label(text: String) = Text(text, color = Muted, fontSize = 12.sp)

fun mbpsText(mbps: Int): String = when {
    mbps <= 0 -> "speed unknown"
    mbps >= 1000 && mbps % 1000 == 0 -> "${mbps / 1000} Gbps"
    else -> "$mbps Mbps"
}

fun typeText(t: String) = when (t) { "ethernet" -> "Ethernet"; "wifi" -> "Wi-Fi"; "other" -> "Virtual/other"; else -> "Unknown" }

@Composable
fun TestTab(vm: MainViewModel) {
    val ctx = LocalContext.current
    var ipText by remember { mutableStateOf("") }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Card {
                Column {
                    Text("This device: ${vm.deviceName}", fontWeight = FontWeight.SemiBold, color = TextC)
                    val l = vm.localLink
                    Text(
                        "${l.ip ?: "no IP"} · ${l.text}" + if (l.desc.isNotBlank()) " · ${l.desc}" else "",
                        color = GreenC, fontSize = 13.sp,
                    )
                    Label(listOf(vm.serverStatus, vm.discoveryStatus).filter { it.isNotBlank() }.joinToString("  |  "))
                    if (vm.activity.isNotBlank()) Text("● ${vm.activity}", color = Amber, fontSize = 12.sp)
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Devices on your network", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    color = TextC, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.refresh() }) { Text("⟳ Refresh", color = Cyan) }
            }
        }

        if (vm.peers.isEmpty()) {
            item {
                Card {
                    Text(
                        "Looking for devices… Open Bert's LAN Speed on a PC or another phone on the same network. " +
                            "If a PC doesn't show up, press \"Allow through firewall\" in the Windows app, or add it by IP below.",
                        color = Muted, fontSize = 13.sp,
                    )
                }
            }
        }

        items(vm.peers, key = { it.key }) { p ->
            val sel = p.key == vm.selectedKey
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { vm.selectedKey = p.key },
                color = if (sel) Color(0xFF2D2563) else PanelHi,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (sel) Cyan else Color.Transparent),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when (p.platform) { "windows" -> "🖥"; "android" -> "📱"; "linux" -> "🐧"; else -> "❔" },
                        fontSize = 24.sp, modifier = Modifier.width(40.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = TextC, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Label("${p.ip} · ${p.platform}${if (p.manual) " · added by IP" else ""}")
                        Row {
                            Text("${typeText(p.linkType)} · ${mbpsText(p.linkMbps)}", color = GreenC, fontSize = 12.sp)
                            if (p.linkType == "ethernet" && p.linkMbps in 1..100)
                                Text("  ⚠ 100 Mbps link", color = Amber, fontSize = 12.sp)
                        }
                        if (p.linkDesc.isNotBlank()) Label(p.linkDesc)
                    }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = ipText, onValueChange = { ipText = it },
                    label = { Text("Add device by IP") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.weight(1f),
                    colors = fieldColors(),
                )
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = {
                    if (ipText.isNotBlank()) vm.addByIp(ipText) { err ->
                        if (err == null) ipText = "" else Toast.makeText(ctx, err, Toast.LENGTH_LONG).show()
                    }
                }) { Text("Add", color = Cyan) }
            }
        }

        item {
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = vm.location, onValueChange = { vm.location = it },
                        label = { Text("Location label (e.g. Lounge)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), colors = fieldColors(),
                    )
                    Label("Duration")
                    ChipRow(listOf(5, 10, 20, 30), vm.seconds, { "$it s" }) { vm.seconds = it }
                    Label("Parallel streams")
                    ChipRow(listOf(1, 2, 4, 8), vm.streams, { "$it" }) { vm.streams = it }
                }
            }
        }

        item {
            val target = vm.selected
            if (vm.running) {
                Button(
                    onClick = { vm.stop() }, modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Pink, contentColor = Bg),
                ) { Text("■  Stop", fontWeight = FontWeight.SemiBold) }
            } else {
                Button(
                    onClick = { vm.runTest() }, enabled = target != null,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Bg),
                ) {
                    Text(
                        if (target == null) "Select a device above" else "▶  Test with ${target.name}",
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        item { LiveCard(vm) }
        item { ResultTiles(vm.result) }
        item { DiagnosisCard(vm) }
    }
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextC, unfocusedTextColor = TextC,
    focusedBorderColor = Cyan, unfocusedBorderColor = LineC,
    focusedLabelColor = Cyan, unfocusedLabelColor = Muted, cursorColor = Cyan,
)

@Composable
fun ChipRow(values: List<Int>, selected: Int, label: (Int) -> String, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { v ->
            FilterChip(
                selected = v == selected, onClick = { onPick(v) }, label = { Text(label(v)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFF0B5560), selectedLabelColor = Cyan, labelColor = TextC,
                ),
            )
        }
    }
}

@Composable
fun LiveCard(vm: MainViewModel) {
    Card {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(
                        vm.testTarget?.let { "${vm.deviceName} ⇄ ${it.name}" } ?: "Live speed",
                        color = TextC, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Label(vm.phase)
                }
                Text(
                    if (vm.running && vm.liveMbps > 0) "%.0f".format(vm.liveMbps) else "–",
                    color = if (vm.livePhase == "Upload") Pink else Cyan, fontSize = 32.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(" Mbps", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                Box(Modifier.size(14.dp, 3.dp).background(Cyan)); Label(" Download   ")
                Box(Modifier.size(14.dp, 3.dp).background(Pink)); Label(" Upload")
            }
            SpeedChart(vm.downPts.toList(), vm.upPts.toList(), vm.seconds.toDouble())
        }
    }
}

@Composable
fun SpeedChart(down: List<Pair<Double, Double>>, up: List<Pair<Double, Double>>, seconds: Double) {
    val peak = (down + up).maxOfOrNull { it.second } ?: 0.0
    val scale = listOf(100.0, 250.0, 500.0, 1000.0, 1500.0, 2500.0, 5000.0, 10000.0).firstOrNull { peak <= it * 0.95 } ?: 10000.0
    Label("Scale: ${scale.toInt()} Mbps   (dashed = 100 / 1000 Mbps)")
    Canvas(
        Modifier.fillMaxWidth().height(170.dp).padding(top = 4.dp)
            .background(Color(0xFF120F28), RoundedCornerShape(8.dp))
    ) {
        val w = size.width
        val h = size.height
        for (i in 1..3) drawLine(LineC, Offset(0f, h * i / 4), Offset(w, h * i / 4), 1f)
        for (ref in listOf(100.0, 1000.0)) {
            if (ref >= scale) continue
            val y = (h - ref / scale * h).toFloat()
            drawLine(Amber.copy(alpha = 0.6f), Offset(0f, y), Offset(w, y), 2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
        }
        fun line(pts: List<Pair<Double, Double>>, c: Color) {
            if (pts.isEmpty()) return
            val maxX = maxOf(seconds, pts.last().first)
            val path = Path().apply {
                moveTo(0f, h)
                pts.forEach { (x, y) ->
                    lineTo((x / maxX * w).toFloat(), (h - minOf(y, scale) / scale * h).toFloat())
                }
            }
            drawPath(path, c.copy(alpha = 0.25f), style = Stroke(width = 12f, join = StrokeJoin.Round))
            drawPath(path, c, style = Stroke(width = 4f, join = StrokeJoin.Round))
        }
        line(down, Cyan)
        line(up, Pink)
    }
}

@Composable
fun ResultTiles(r: TestResult?) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("DOWNLOAD", r?.let { "%.1f".format(it.downloadMbps) }, r?.let { "Mbps · slowest sec ${"%.0f".format(it.downloadMin)}" } ?: "Mbps", Cyan, Modifier.weight(1f))
            Tile("UPLOAD", r?.let { "%.1f".format(it.uploadMbps) }, r?.let { "Mbps · slowest sec ${"%.0f".format(it.uploadMin)}" } ?: "Mbps", Pink, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("LATENCY", r?.let { "%.2f".format(it.pingAvg) }, r?.let { "ms · min ${"%.2f".format(it.pingMin)} / max ${"%.2f".format(it.pingMax)}" } ?: "ms", GreenC, Modifier.weight(1f))
            Tile("JITTER", r?.let { "%.2f".format(it.jitter) }, "ms", Amber, Modifier.weight(1f))
        }
    }
}

@Composable
fun Tile(title: String, value: String?, sub: String, color: Color, modifier: Modifier) {
    Surface(modifier = modifier, color = PanelC, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, LineC)) {
        Column(Modifier.padding(12.dp)) {
            Label(title)
            Text(value ?: "–", color = color, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun DiagnosisCard(vm: MainViewModel) {
    Card(border = Cyan) {
        Column {
            Label("DIAGNOSIS")
            val r = vm.result
            when {
                vm.error != null -> Text(vm.error!!, color = Amber)
                r == null -> Text("Run a test to see what's limiting the connection between two devices.", color = TextC)
                else -> {
                    Label(
                        "This device: ${typeText(r.localLinkType)}, ${mbpsText(r.localLinkMbps)}" +
                            (if (r.localLinkDesc.isNotBlank()) " (${r.localLinkDesc})" else "") +
                            "\n${r.peerName}: ${typeText(r.peerLinkType)}, ${mbpsText(r.peerLinkMbps)}" +
                            (if (r.peerLinkDesc.isNotBlank()) " (${r.peerLinkDesc})" else "")
                    )
                    Spacer(Modifier.height(6.dp))
                    r.verdict.forEach { Text("• $it", color = TextC, fontSize = 14.sp) }
                }
            }
        }
    }
}

@Composable
fun HistoryTab(vm: MainViewModel) {
    val ctx = LocalContext.current
    val stamp = remember { SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.exportCsv(uri) { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() }
    }
    var confirmClear by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { exporter.launch("lan-speed-results-$stamp.csv") }, enabled = vm.history.isNotEmpty()) {
                    Text("Export CSV", color = Cyan)
                }
                OutlinedButton(onClick = {
                    if (confirmClear) { vm.clearHistory(); confirmClear = false } else confirmClear = true
                }, enabled = vm.history.isNotEmpty()) {
                    Text(if (confirmClear) "Tap again to clear" else "Clear history", color = if (confirmClear) Amber else Cyan)
                }
            }
        }
        if (vm.history.isEmpty()) item { Label("No results yet. Tip: add a location label and test from different rooms to compare.") }
        items(vm.history) { r ->
            Card {
                Column {
                    Row {
                        Text("${r.localName} → ${r.peerName}", color = TextC, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Label(fmt.format(Date(r.whenMs)))
                    }
                    if (r.location.isNotBlank()) Label("📍 ${r.location}")
                    Row {
                        Text("↓ ${"%.1f".format(r.downloadMbps)}", color = Cyan, fontWeight = FontWeight.SemiBold)
                        Text("   ↑ ${"%.1f".format(r.uploadMbps)} Mbps", color = Pink, fontWeight = FontWeight.SemiBold)
                        Text("   ${"%.2f".format(r.pingAvg)} ms", color = GreenC)
                        Text("   ×${r.streams}", color = Muted)
                    }
                    Label(r.verdict.joinToString(" "))
                }
            }
        }
    }
}
