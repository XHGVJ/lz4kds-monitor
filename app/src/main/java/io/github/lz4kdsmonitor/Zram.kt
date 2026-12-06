package io.github.lz4kdsmonitor

import java.util.Locale

const val PAGE_SIZE = 4096L

/**
 * 读取脚本。除了 sddc_stat，这里还收 zram 自身的统计：
 *   mm_stat / io_stat / debug_stat / initstate / disksize / comp_algorithm
 * 你的 ko 是标准 zram 结构，这些节点都在。
 */
val READ_SCRIPT = """
Z=/sys/block/zram0
if [ ! -d ${'$'}Z ]; then echo "##missing"; else
echo "##algo"; cat ${'$'}Z/comp_algorithm
echo "##disksize"; cat ${'$'}Z/disksize
echo "##initstate"; cat ${'$'}Z/initstate
echo "##mm_stat"; cat ${'$'}Z/mm_stat
echo "##io_stat"; cat ${'$'}Z/io_stat
if [ -r ${'$'}Z/sddc_stat ]; then echo "##sddc"; cat ${'$'}Z/sddc_stat; fi
if [ -r ${'$'}Z/recomp_algorithm ]; then echo "##recomp"; cat ${'$'}Z/recomp_algorithm; fi
for f in ${'$'}Z/holders; do :; done
fi
if grep -q '^zram ' /proc/modules; then echo "##mod"; grep '^zram ' /proc/modules; fi
if grep -q zram /proc/swaps; then echo "##swaps"; grep zram /proc/swaps; fi
echo "##meminfo"; cat /proc/meminfo
echo "##vmstat"; grep -E '^(pswpin|pswpout|pgmajfault|pgfault|workingset_refault_anon|pgsteal_kswapd|pgsteal_direct|allocstall_normal) ' /proc/vmstat
echo "##psi"; cat /proc/pressure/memory
echo "##kernel"; uname -r
""".trimIndent()

data class Snapshot(
    val time: Long,
    val present: Boolean,
    /** comp_algorithm 中当前选中的算法（方括号内） */
    val algorithm: String?,
    val algorithmList: String?,
    val disksize: Long?,
    val initstate: Long?,
    /** mm_stat 各字段，按内核顺序 */
    val mmStat: List<Long>,
    val ioStat: List<Long>,
    val sddc: Map<String, Long>,
    val memTotal: Long?,
    val memAvailable: Long?,
    val memFree: Long?,
    val swapTotal: Long?,
    val swapFree: Long?,
    val memInfo: Map<String, Long>,
    val vmstat: Map<String, Long>,
    val psiSome: Double?,
    val psiFull: Double?,
    val kernel: String?,
    val zramLoaded: Boolean,
    val swapActive: Boolean,
    val raw: String,
) {
    // mm_stat: orig_data_size compr_data_size mem_used_total mem_limit ...
    val origSize: Long? get() = mmStat.getOrNull(0)
    val comprSize: Long? get() = mmStat.getOrNull(1)
    val memUsed: Long? get() = mmStat.getOrNull(2)
    val memLimit: Long? get() = mmStat.getOrNull(3)
    val samePages: Long? get() = mmStat.getOrNull(4)
    val pagesStored: Long? get() = mmStat.getOrNull(5)
    val hugePages: Long? get() = mmStat.getOrNull(6)
    /** 未压缩就存进池子的页 */
    val hugePages0: Long? get() = mmStat.getOrNull(7)

    // io_stat: reads reads_merged read_sectors read_time writes ...
    val ioReads: Long? get() = ioStat.getOrNull(0)
    val ioWrites: Long? get() = ioStat.getOrNull(4)

    /** 原始 ÷ 压缩后 */
    val ratio: Double?
        get() = origSize?.let { o -> comprSize?.takeIf { it > 0 }?.let { o.toDouble() / it } }

    /** 原始 ÷ 池占用（更接近真实省下多少内存） */
    val effectiveRatio: Double?
        get() = origSize?.let { o -> memUsed?.takeIf { it > 0 }?.let { o.toDouble() / it } }

    val saved: Long?
        get() = origSize?.let { o -> memUsed?.let { o - it } }

    val hasSddc: Boolean get() = sddc.isNotEmpty()
    val sddcEnabled: Boolean get() = (sddc["enabled"] ?: 0L) != 0L
    val isLz4kds: Boolean get() = algorithm?.startsWith("lz4kds") == true || algorithm?.startsWith("lz4kd") == true
}

object ZramParser {
    fun parse(text: String, time: Long = System.currentTimeMillis()): Snapshot {
        val sections = LinkedHashMap<String, MutableList<String>>()
        var cur: MutableList<String>? = null
        for (line in text.lineSequence()) {
            if (line.startsWith("##")) {
                cur = mutableListOf<String>().also { sections[line.removePrefix("##").trim()] = it }
            } else if (line.isNotBlank()) {
                cur?.add(line.trim())
            }
        }
        val algoLine = sections["algo"]?.firstOrNull()
        val selected = algoLine?.let {
            Regex("\\[([^\\]]+)]").find(it)?.groupValues?.get(1)
        }
        val mem = keyValues(sections["meminfo"])
        return Snapshot(
            time = time,
            present = "missing" !in sections && algoLine != null,
            algorithm = selected,
            algorithmList = algoLine,
            disksize = sections["disksize"]?.firstOrNull()?.toLongOrNull(),
            initstate = sections["initstate"]?.firstOrNull()?.toLongOrNull(),
            mmStat = numbers(sections["mm_stat"]),
            ioStat = numbers(sections["io_stat"]),
            sddc = keyValues(sections["sddc"]),
            memTotal = mem["MemTotal"]?.times(1024),
            memAvailable = mem["MemAvailable"]?.times(1024),
            memFree = mem["MemFree"]?.times(1024),
            swapTotal = mem["SwapTotal"]?.times(1024),
            swapFree = mem["SwapFree"]?.times(1024),
            memInfo = mem.mapValues { it.value * 1024 },
            vmstat = keyValues(sections["vmstat"]),
            psiSome = psi(sections["psi"], "some"),
            psiFull = psi(sections["psi"], "full"),
            kernel = sections["kernel"]?.firstOrNull(),
            zramLoaded = sections["mod"]?.isNotEmpty() == true,
            swapActive = sections["swaps"]?.isNotEmpty() == true,
            raw = text.trim(),
        )
    }

    private fun psi(lines: List<String>?, kind: String): Double? =
        lines?.firstOrNull { it.startsWith(kind) }
            ?.let { Regex("avg10=([0-9.]+)").find(it)?.groupValues?.get(1)?.toDoubleOrNull() }

    private fun numbers(lines: List<String>?): List<Long> =
        lines?.flatMap { it.split(Regex("\\s+")) }?.mapNotNull { it.toLongOrNull() } ?: emptyList()

    private fun keyValues(lines: List<String>?): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        val re = Regex("^([\\w.()\\-]+):?\\s+(-?\\d+)")
        lines?.forEach { l ->
            re.find(l)?.let { m -> m.groupValues[2].toLongOrNull()?.let { out[m.groupValues[1]] = it } }
        }
        return out
    }
}

fun formatBytes(bytes: Long?): String {
    if (bytes == null) return "–"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = kotlin.math.abs(bytes.toDouble())
    var i = 0
    while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
    val num = when {
        i == 0 || v >= 100 -> String.format(Locale.US, "%.0f", v)
        v >= 10 -> String.format(Locale.US, "%.1f", v)
        else -> String.format(Locale.US, "%.2f", v)
    }
    return (if (bytes < 0) "−" else "") + num + " " + units[i]
}

fun formatNum(v: Long?): String = if (v == null) "–" else String.format(Locale.US, "%,d", v)

/** sddc_stat 字段描述。字段存在于哪个内核由运行时探测，界面只渲染实际读到的。 */
data class SddcField(val key: String, val label: String, val bytes: Boolean = false, val bool: Boolean = false, val hint: String? = null)

data class SddcGroup(val title: String, val fields: List<SddcField>)

val SDDC_GROUPS = listOf(
    SddcGroup("当前驻留", listOf(
        SddcField("enabled", "SDDC 运行中", bool = true, hint = "算法不支持 delta 或内核未编入时为否"),
        SddcField("saved_bytes", "当前节省", bytes = true, hint = "这些页原本的压缩大小减去现在实际占用"),
        SddcField("refs", "引用对象数"),
        SddcField("ref_bytes", "引用对象大小", bytes = true),
        SddcField("aliases", "alias 槽", hint = "与已有压缩流完全相同的页，只保留一份引用"),
        SddcField("deltas", "delta 槽", hint = "与引用相似的页，只存差分"),
        SddcField("delta_bytes", "delta 数据大小", bytes = true),
    )),
    SddcGroup("累计效果", listOf(
        SddcField("saved_bytes_total", "累计节省", bytes = true, hint = "zram 重置后清零"),
        SddcField("alias_attempts", "alias 尝试"),
        SddcField("alias_hits", "alias 命中"),
        SddcField("delta_attempts", "delta 尝试"),
        SddcField("delta_matches", "delta 相似候选"),
        SddcField("delta_hits", "delta 命中"),
        SddcField("delta_no_gain", "delta 无收益"),
        SddcField("delta_small_rejects", "过小未做 delta"),
    )),
    SddcGroup("观察队列", listOf(
        SddcField("pending", "待处理"),
        SddcField("pending_max", "待处理峰值"),
        SddcField("queued", "入队"),
        SddcField("coalesced", "合并的重复请求"),
        SddcField("observed", "已处理"),
        SddcField("indexed", "加入候选索引"),
        SddcField("stale", "处理中失效"),
        SddcField("ineligible", "不符合条件"),
        SddcField("worker_runs", "工作线程运行次数"),
    )),
    SddcGroup("失败与校验", listOf(
        SddcField("conversion_failures", "转换失败", hint = "持续增长说明 SDDC 在丢机会"),
        SddcField("decode_failures", "解码失败", hint = "非 0 属于异常"),
        SddcField("flatten_failures", "还原失败"),
        SddcField("limit_rejects", "内存上限拒绝"),
    )),
)

/** mm_stat 各列的中文名，顺序与内核一致 */
data class MmField(val index: Int, val label: String, val bytes: Boolean = false, val pages: Boolean = false)

val MM_FIELDS = listOf(
    MmField(0, "原始数据大小", bytes = true, ),
    MmField(1, "压缩后大小", bytes = true),
    MmField(2, "内存占用（池）", bytes = true),
    MmField(5, "存储页数", pages = true),
    MmField(4, "同值页", pages = true),
    MmField(6, "大页 huge", pages = true),
)

data class MemField(val key: String, val label: String)

val MEMINFO_FIELDS = listOf(
    MemField("MemTotal", "总内存"),
    MemField("MemAvailable", "可用内存"),
    MemField("MemFree", "空闲内存"),
    MemField("Cached", "页缓存 Cached"),
    MemField("SwapCached", "Swap 缓存"),
    MemField("Active(anon)", "活跃匿名页"),
    MemField("Inactive(anon)", "非活跃匿名页"),
    MemField("AnonPages", "匿名页"),
    MemField("Shmem", "共享内存"),
    MemField("Slab", "Slab"),
    MemField("SReclaimable", "  可回收 Slab"),
    MemField("SUnreclaim", "  不可回收 Slab"),
    MemField("KernelStack", "内核栈"),
    MemField("PageTables", "页表"),
)

data class VmField(val key: String, val label: String)

val VMSTAT_FIELDS = listOf(
    VmField("pswpout", "换出页 pswpout"),
    VmField("pswpin", "换入页 pswpin"),
    VmField("workingset_refault_anon", "匿名页回填 refault"),
    VmField("pgmajfault", "主缺页 majfault"),
    VmField("pgsteal_kswapd", "kswapd 回收页"),
    VmField("pgsteal_direct", "直接回收页"),
    VmField("allocstall_normal", "分配卡顿 allocstall"),
)
