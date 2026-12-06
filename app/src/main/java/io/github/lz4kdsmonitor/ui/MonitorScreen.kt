package io.github.lz4kdsmonitor.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lz4kdsmonitor.HISTORY_MAX
import io.github.lz4kdsmonitor.HistoryPoint
import io.github.lz4kdsmonitor.MEMINFO_FIELDS
import io.github.lz4kdsmonitor.MM_FIELDS
import io.github.lz4kdsmonitor.MonitorViewModel
import io.github.lz4kdsmonitor.PAGE_SIZE
import io.github.lz4kdsmonitor.SDDC_GROUPS
import io.github.lz4kdsmonitor.Snapshot
import io.github.lz4kdsmonitor.Status
import io.github.lz4kdsmonitor.UiState
import io.github.lz4kdsmonitor.VMSTAT_FIELDS
import io.github.lz4kdsmonitor.formatBytes
import io.github.lz4kdsmonitor.formatNum
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonitorScreen(vm: MonitorViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    // 卡片用的快照单独订阅：只有数据变化时才重组卡片，
    // 曲线/间隔这些状态变化不会带着整列卡片一起重绘。
    val snap = state.snapshot
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text("LZ4KDS 监视器") },
                actions = { StatusChip(state.status); Spacer(Modifier.width(12.dp)) },
                scrollBehavior = scroll,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            banner(state)?.let { msg -> item(key = "banner") { Banner(msg) } }
            item(key = "overview") { OverviewCard(snap) }
            item(key = "chart") { ChartCard(state, onInterval = vm::setInterval) }
            if (snap?.hasSddc == true) item(key = "sddc") { SddcCard(snap) }
            item(key = "mmstat") { MmStatCard(snap) }
            item(key = "memory") { MemoryCard(snap) }
            item(key = "paging") { PagingCard(snap, state.vmRates) }
            item(key = "kernel") { KernelCard(snap) }
            item(key = "raw") { RawCard(snap) }
            item(key = "footnote") {
                Text(
                    "数据来自 /sys/block/zram0 的 mm_stat、io_stat、sddc_stat。" +
                        "原始数据与压缩后包含已写回的部分，不等于当前占用；" +
                        "约节省 = 原始数据 − 内存占用，仅作参考。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

private fun banner(state: UiState): String? = when (state.status) {
    Status.LIVE -> {
        val s = state.snapshot
        when {
            s == null -> null
            !s.isLz4kds -> "当前压缩算法是 ${s.algorithm ?: "未知"}，不是 lz4kds。请确认模块已刷入并在下一次开机完成替换。"
            s.hasSddc && !s.sddcEnabled -> "SDDC 没有运行：内核未编入、当前算法不支持 delta，或正在停止。数值都是 0。"
            else -> null
        }
    }
    Status.NO_ROOT -> "没有拿到 root 权限。请在 KernelSU / Magisk / APatch 中给本应用授予超级用户权限，然后重新打开。"
    Status.MISSING -> "没有找到 /sys/block/zram0。zram 可能未加载，或本机用的是 memcomp 这类不建块设备的方案。"
    Status.ERROR -> "读取失败：" + (state.error ?: "未知错误")
    else -> null
}

@Composable
private fun StatusChip(status: Status) {
    val (text, dot) = when (status) {
        Status.CONNECTING -> "连接中" to MaterialTheme.colorScheme.outline
        Status.LIVE -> "实时" to Color(0xFF2E9E58)
        Status.NO_ROOT -> "无 root" to MaterialTheme.colorScheme.error
        Status.MISSING -> "未检测到" to MaterialTheme.colorScheme.error
        Status.ERROR -> "出错" to MaterialTheme.colorScheme.error
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Banner(msg: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Text(msg, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun OverviewCard(snap: Snapshot?) {
    val cs = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("压缩概览", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(8.dp), color = cs.primary, contentColor = cs.onPrimary) {
                    Text(
                        snap?.algorithm ?: "–",
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            val divider = cs.onPrimaryContainer.copy(alpha = 0.12f)
            OverviewRow("原始数据大小", formatBytes(snap?.origSize), divider, first = true)
            OverviewRow("压缩后大小", formatBytes(snap?.comprSize), divider)
            OverviewRow("压缩比", snap?.ratio?.let { String.format(Locale.US, "%.2f : 1", it) } ?: "–", divider)
            OverviewRow("内存占用", formatBytes(snap?.memUsed), divider)
            Spacer(Modifier.height(4.dp))
            val sddcSaved = snap?.sddc?.get("saved_bytes")
            Text(
                "约节省 " + formatBytes(snap?.saved) +
                    (snap?.effectiveRatio?.let { String.format(Locale.US, "（按内存占用算 %.2f : 1）", it) } ?: "") +
                    (sddcSaved?.takeIf { it > 0 }?.let { "  ·  SDDC 另省 " + formatBytes(it) } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onPrimaryContainer.copy(alpha = 0.8f),
            )
        }
    }
}

@Composable
private fun OverviewRow(name: String, value: String, divider: Color, first: Boolean = false) {
    if (!first) HorizontalDivider(color = divider)
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, fontSize = 24.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChartCard(state: UiState, onInterval: (Long) -> Unit) {
    val options = listOf(1000L to "1s", 2000L to "2s", 5000L to "5s")
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("实时曲线", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            SingleChoiceSegmentedButtonRow {
                options.forEachIndexed { i, (ms, label) ->
                    SegmentedButton(
                        selected = state.intervalMs == ms,
                        onClick = { onInterval(ms) },
                        shape = SegmentedButtonDefaults.itemShape(i, options.size),
                        icon = {},
                    ) { Text(label) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        HistoryChart(state.history, Modifier.fillMaxWidth().height(180.dp))
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Legend(MaterialTheme.colorScheme.primary, "原始数据")
            Legend(MaterialTheme.colorScheme.tertiary, "内存占用")
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, RoundedCornerShape(3.dp)))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HistoryChart(history: List<HistoryPoint>, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val cs = MaterialTheme.colorScheme
    val labelStyle = TextStyle(fontSize = 10.sp, color = cs.onSurfaceVariant)
    val grid = cs.outlineVariant.copy(alpha = 0.6f)
    val lineA = cs.primary
    val lineB = cs.tertiary

    // 曲线缩放只在数据变化时算一次，不放在 DrawScope 里逐帧遍历。
    val top = remember(history) {
        val maxV = (history.maxOfOrNull { maxOf(it.logical, it.pool) } ?: 0L).toFloat() * 1.1f
        if (maxV > 0f) maxV else 1f
    }
    // 刻度文本测量结果也缓存，避免每帧重新排版。
    val scaleLabels = remember(top, labelStyle) {
        (0..3).map { i ->
            val text = formatBytes((top * i / 3f).toLong()).replace(" ", "")
            text to measurer.measure(text, labelStyle)
        }
    }
    val strokeWidth = remember { 2.dp }
    val padLeftDp = remember { 44.dp }

    Canvas(modifier) {
        val padLeft = padLeftDp.toPx()
        val chartH = size.height - 4.dp.toPx()
        scaleLabels.forEachIndexed { i, (_, layout) ->
            val y = chartH - chartH * i / 3f
            drawLine(grid, Offset(padLeft, y), Offset(size.width, y), strokeWidth = 1f)
            drawText(layout, topLeft = Offset(0f, (y - layout.size.height).coerceAtLeast(0f)))
        }
        if (history.size < 2) return@Canvas
        val offset = HISTORY_MAX - history.size
        val usableW = size.width - padLeft
        fun x(i: Int) = padLeft + usableW * (i + offset) / (HISTORY_MAX - 1).toFloat()
        fun y(v: Long) = chartH - chartH * v / top
        fun series(color: Color, pick: (HistoryPoint) -> Long) {
            val line = Path()
            history.forEachIndexed { i, p ->
                if (i == 0) line.moveTo(x(i), y(pick(p))) else line.lineTo(x(i), y(pick(p)))
            }
            val fill = Path().apply {
                addPath(line)
                lineTo(x(history.size - 1), chartH)
                lineTo(x(0), chartH)
                close()
            }
            drawPath(fill, color.copy(alpha = 0.12f))
            drawPath(line, color, style = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        series(lineA) { it.logical }
        series(lineB) { it.pool }
    }
}

@Composable
private fun MemoryCard(snap: Snapshot?) {
    val cs = MaterialTheme.colorScheme
    val total = snap?.memTotal
    val avail = snap?.memAvailable
    val pool = snap?.memUsed
    SectionCard {
        Text("内存", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        val poolFrac = if (total != null && total > 0 && pool != null) (pool.toFloat() / total).coerceIn(0f, 1f) else 0f
        val usedFrac = if (total != null && total > 0 && avail != null)
            ((total - avail - (pool ?: 0)).toFloat() / total).coerceIn(0f, 1f - poolFrac) else 0f
        val p by animateFloatAsState(poolFrac, tween(600), label = "pool")
        val u by animateFloatAsState(usedFrac, tween(600), label = "used")
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(cs.surfaceContainerHighest, cornerRadius = r)
            drawRoundRect(cs.tertiary, size = Size(size.width * (p + u), size.height), cornerRadius = r)
            drawRoundRect(cs.primary, size = Size(size.width * p, size.height), cornerRadius = r)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Legend(cs.primary, "zram 池")
            Legend(cs.tertiary, "其他已用")
        }
        Spacer(Modifier.height(4.dp))
        val mem = snap?.memInfo.orEmpty()
        val shown = MEMINFO_FIELDS.filter { it.key in mem }
        if (shown.isEmpty()) {
            InfoRow("总内存", formatBytes(total), first = true)
            InfoRow("可用内存", formatBytes(avail))
        } else {
            shown.forEachIndexed { i, f -> InfoRow(f.label, formatBytes(mem[f.key]), first = i == 0) }
        }
        InfoRow(
            "zram 占总内存",
            if (total != null && total > 0 && pool != null) String.format(Locale.US, "%.1f%%", pool * 100.0 / total) else "–",
        )
        val st = snap?.swapTotal
        val sf = snap?.swapFree
        InfoRow(
            "Swap 已用 / 总量",
            if (st == null) "–" else if (st == 0L) "未配置" else "${formatBytes(st - (sf ?: 0))} / ${formatBytes(st)}",
        )
    }
}

@Composable
private fun InfoRow(name: String, value: String, first: Boolean = false) {
    if (!first) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun MmStatCard(snap: Snapshot?) {
    SectionCard {
        Text("zram 统计 (mm_stat)", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        var first = true
        MM_FIELDS.forEach { f ->
            val v = snap?.mmStat?.getOrNull(f.index) ?: return@forEach
            val text = when {
                f.bytes -> formatBytes(v)
                f.pages -> String.format(Locale.US, "%,d 页 · %s", v, formatBytes(v * PAGE_SIZE))
                else -> formatNum(v)
            }
            InfoRow(f.label, text, first = first)
            first = false
        }
        if (first) Text("暂无数据", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val hu = snap?.hugePages0
        if (hu != null && hu > 0) InfoRow("未压缩存储页", formatNum(hu), first = false)
    }
}

@Composable
private fun SddcCard(snap: Snapshot) {
    var more by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val v = snap.sddc
    Card(
        Modifier.fillMaxWidth().animateContentSize(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SDDC 相似性压缩", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    if (more) "收起 ▴" else "全部 ▾",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.primary,
                    modifier = Modifier.clickable { more = !more }.padding(4.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("当前节省", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(formatBytes(v["saved_bytes"]), fontSize = 24.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
            if (!snap.sddcEnabled) {
                Text(
                    "SDDC 没有运行（内核未编入、当前压缩算法不支持 delta，或正在停止），数值都是 0。",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
            val groups = if (more) SDDC_GROUPS else SDDC_GROUPS.take(2)
            groups.forEach { g ->
                // 只渲染本机真的读到的字段，避免出现一堆 0 的噪音
                val rows = g.fields.mapNotNull { f -> v[f.key]?.let { f to it } }
                if (rows.isEmpty()) return@forEach
                Spacer(Modifier.height(12.dp))
                Text(g.title, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                rows.forEachIndexed { i, (f, value) ->
                    val text = when {
                        f.bool -> if (value != 0L) "是" else "否"
                        f.bytes -> formatBytes(value)
                        else -> formatNum(value) + hitRate(f.key, value, v)
                    }
                    InfoRow(f.label, text, first = i == 0)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "数据来自 /sys/block/zram0/sddc_stat。alias 与已有压缩流完全相同的页只保留一份引用；" +
                    "delta 与引用相似的页只存差分。累计类计数在 zram 重置后清零。",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

/** 命中数后面附上命中率 */
private fun hitRate(key: String, hits: Long, v: Map<String, Long>): String {
    val attempts = when (key) {
        "alias_hits" -> v["alias_attempts"]
        "delta_hits" -> v["delta_attempts"]
        else -> null
    } ?: return ""
    if (attempts <= 0) return ""
    return String.format(Locale.US, "  (%.1f%%)", hits * 100.0 / attempts)
}

@Composable
private fun KernelCard(snap: Snapshot?) {
    SectionCard {
        Text("内核与 zram 状态", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        val rows = listOf(
            "内核" to (snap?.kernel ?: "–"),
            "zram 模块" to (if (snap?.zramLoaded == true) "已加载" else "未加载"),
            "swap" to (if (snap?.swapActive == true) "已启用" else "未启用"),
            "容量 disksize" to formatBytes(snap?.disksize),
            "initstate" to (snap?.initstate?.let { if (it == 0L) "0（未初始化）" else "$it（已初始化）" } ?: "–"),
            "可用算法" to (snap?.algorithmList ?: "–"),
        )
        rows.forEachIndexed { i, (k, v) -> InfoRow(k, v, first = i == 0) }
    }
}

@Composable
private fun RawCard(snap: Snapshot?) {
    var open by remember { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth().animateContentSize(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.clickable { open = !open }.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("原始输出", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(if (open) "▴" else "▾", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open) {
                Spacer(Modifier.height(12.dp))
                Text(
                    snap?.raw ?: "（暂无）",
                    fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PagingCard(snap: Snapshot?, rates: Map<String, Double>) {
    SectionCard {
        Text("换页与内存压力", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        var first = true
        snap?.psiSome?.let { InfoRow("内存压力 some（10 秒均值）", String.format(Locale.US, "%.2f%%", it), first = true); first = false }
        snap?.psiFull?.let { InfoRow("内存压力 full（10 秒均值）", String.format(Locale.US, "%.2f%%", it), first = first); first = false }
        val vm = snap?.vmstat.orEmpty()
        VMSTAT_FIELDS.filter { it.key in vm }.forEach { f ->
            val total = vm[f.key] ?: 0L
            val rate = rates[f.key]
            val text = formatNum(total) + (rate?.let { String.format(Locale.US, "  (%.0f/s)", it) } ?: "")
            InfoRow(f.label, text, first = first)
            first = false
        }
        if (first) Text("暂无数据", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(
            "数值为开机以来的累计页数，括号里是当前每秒变化量。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
