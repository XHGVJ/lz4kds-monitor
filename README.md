# LZ4KDS 监视器

仿 [memcomp-monitor](https://github.com/yingchao6622/memcomp-monitor) 的界面与结构，针对 **zram + LZ4KDS/SDDC** 改写。

原版监视 memcomp（`/sys/kernel/mm/memcomp`），本机用的是 zram，所以数据源整体换到 `/sys/block/zram0`。

## 显示内容

- **压缩概览**：算法名（带方括号选中态）、原始数据、压缩后、压缩比、内存占用、约节省（含 SDDC 另省）
- **实时曲线**：原始数据 vs 内存占用，1s / 2s / 5s 可选
- **SDDC 相似性压缩**：读 `/sys/block/zram0/sddc_stat`
  - 当前驻留：节省、引用对象、alias 槽、delta 槽
  - 累计效果：alias/delta 尝试与命中（附命中率）、无收益、过小拒绝
  - 观察队列：待处理、峰值、入队、合并、已处理、失效等
  - 失败与校验：转换失败、解码失败、还原失败、上限拒绝
  - **只渲染本机真的读到的字段**，不存在的自动隐藏
- **zram 统计**：mm_stat 的原始/压缩/占用/页数/同值页/大页
- **内存**：meminfo 主要项、zram 占总内存比例、swap 用量、池占用可视化条
- **换页与内存压力**：PSI some/full、pswpin/pswpout、refault、回收页数（带每秒变化量）
- **内核与 zram 状态**：内核版本、模块是否加载、swap 是否启用、disksize、initstate、可用算法列表
- **原始输出**：折叠显示，便于核对

## 与原版的关系

| 项 | 原版 | 本版 |
|---|---|---|
| 数据源 | /sys/kernel/mm/memcomp | /sys/block/zram0 |
| root shell | 常驻 su 进程 | 同（直接复用） |
| 界面 | Material You 卡片 | 同风格 |
| 主题 | Android 12+ 动态取色 | 同 |
| SDDC | 只读 memcomp 的 sddc | 读 zram 的 sddc_stat |

## 要求

- root（KernelSU / Magisk / APatch）。sysfs 受 SELinux 限制，普通应用读不到。
- Android 8.0+；Android 12+ 跟随壁纸取色。

## 构建

### 方式一：GitHub Actions（推荐）

把整个 `lz4kds-monitor` 目录推到 GitHub 仓库，Actions 会自动编出 `lz4kds-monitor-apk` 产物。

### 方式二：本地构建

需要 JDK 17 + Android SDK（platform 35、build-tools 35）：

```bash
cd lz4kds-monitor
gradle wrapper --gradle-version 8.9
./gradlew assembleDebug
# 输出：app/build/outputs/apk/debug/app-debug.apk
```

## 说明

- `SDDC_GROUPS` 里的字段是参照你那个 `zram.ko` 的字符串表挑的；其中 `wb_*`、`dropped`、`integrity_*`、`released_*` 在这个 ko 里不存在，所以没有列。
- mm_stat 的列顺序按 6.6 内核：orig / compr / mem_used / mem_limit / same_pages / pages_stored / huge_pages / huge_pages_since。
- “约节省”按 原始 − 池占用 估算，仅作参考。
