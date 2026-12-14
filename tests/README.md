# Litematica Fix 复测方法

## 统一入口

从仓库根目录运行。需要 JDK 25、Python 3.12 或以上及 `psutil`。首次配置时将 [lab.example.json](lab.example.json) 复制为 `.local/lab.json` 并改用本机的绝对路径。已配置的机器保留原文件。可用 `--config` 选择另一份配置。

| 配置项 | 用途 |
| --- | --- |
| `root` | 由框架创建的专用目录。请选择尚不存在的路径。请勿放入个人游戏文件。 |
| `dependencies` | 三版共用的前置 JAR 目录，见仓库首页的准备命令。专用服还需要对应的 Servux。 |
| `mirror` | 可选的 Mojang Maven 镜像，留空使用默认源。 |
| `armor` / `storage` | 分别供光影与加载测试使用的投影副本。样本要求见下文。 |
| `shaderMods` / `shaderpack` | 前者按游戏版本分子目录，分别放 Iris 和 Sodium。后者为光影包 ZIP 路径。 |
| `serverTemplate` | 已接受 EULA 的隔离专用服目录，复制其中的 `eula.txt` 和 `server.properties`。仅使用下文规定的本机回环地址与端口。可提供 `world-template/<游戏版本>/level.dat` 所在的完整干净存档。 |

```powershell
python -m pip install psutil
python -B tests/test_lab.py
python -B tests/lab.py auto --plan
python -B tests/lab.py ui
python -B tests/lab.py full
python -B tests/lab.py bench --game 26.3 --offline
```

默认依次运行 26.1.2、26.2 和 26.3。可重复传入 `--game` 指定子集。默认调用所选版本的 `collectProbeJar` 增量构建任务，版本号由根目录的 `mod.version` 提供。`--skip-build` 仅适用于已经构建且确认与当前源码一致的 JAR。`--offline` 要求本地已有 Gradle 依赖。每个场景限时 600 秒，可用 `--timeout 秒数` 调整。失败后停止，检查原因后重跑。

| 场景 | 覆盖范围 |
| --- | --- |
| `static` | 检查资源 JSON 和 Markdown 本地链接，不启动游戏 |
| `auto` | 按 Git 工作区相对 HEAD 的变化和未跟踪文件分配场景。可用 `--base HEAD~1` 纳入最近一次提交。未知代码变化运行完整测试。 |
| `ui` | TF、改键、设置与模组切换。首次成功退出后保存该版本的基准世界。 |
| `render` | 开启光影，在同一个客户端检查渲染、连续移动及设置。模型姿势和画面质量仍需人工检查，需留图时使用下方独立探针命令。 |
| `load` | 一次启动依次测跨维度、分区、重复放置、文件转换与取消。 |
| `dimension` | 使用默认画面设置，单独测跨维度。 |
| `dimension-base` | 保留 Litematica 和前置，移除 Litematica-Fix，使用默认画面设置。 |
| `dimension-fast` | 仅 26.3。通过配置保存路径启用快速跨维度，保留原版淡入设置。 |
| `dimension-visual` | 仅 26.3。开启快速跨维度并俯视地形，检查主世界和下界空场、远处投影各 10 帧以及同维度探索淡入。需安装 Pillow。 |
| `dimension-no-fade` | 保留补丁，仅将隔离实例的区块淡入时长设为 0。 |
| `bench` | 固定 854 × 480、视距 10 和观察位置，在一次启动内采样两档画质。 |
| `server` | 26.1.2 和 26.2 切换同步后粘贴，26.3 进服前关闭同步并模拟握手失败。 |
| `full` | 顺序运行 render、load、bench、server，设置测试已包含在 render 中。 |

每个版本固定使用 `root/<版本>/client` 和 `server`。首次建议先运行 `ui`。有模板时单人场景只打开模板副本，否则按种子 1 创建新世界。不同场景会重启 JVM，复用目录与缓存。切换配置、存档和交换文件时会清空框架管理的临时数据。低层探针仍可按下文直接运行，需使用独立目录，避免和框架互相覆盖。

每版每场景只保留 `root/results/<版本>/<场景>.json` 最新成功摘要，失败时保留该版本最近三次日志、崩溃报告和截图。构建失败查看 `root/build.log`。同场景、同模板使用状态且加载样本一致时，对比上次成功结果。FPS 降低超过 10% 或耗时增加超过 15% 时写入 `regressions` 提醒复测。不同硬件、驱动或前置版本需单独设置 root。告警不直接判定测试失败。

1% Low 取最慢 1% 帧的平均耗时换算成 FPS。`heap_mib` 是逐帧采样的 Java 堆已用量最大值，`gc_count` 为采样期内收集次数。加载与维度测试使用中位数，维度测试跳过预热和空场对照。

## FIX-002 专用服复测

先按项目首页构建发布 JAR。探针使用发行版 Litematica、MaLiLib 和 Servux，测试版客户端从 `dist` 加载实际 JAR。服务器只加载 Servux、测试探针和对应的依赖。

使用已有的、已接受 Minecraft EULA 的隔离实例。配置需绑定到 `127.0.0.1:25936`，使用创意模式与测试账号 `TestGuest`。服务端探针会对该本机测试账号执行 `op TestGuest`，以保证普通命令负对照可运行。每次使用新的 `runId`，新世界目录以 `fix002-` 开头。客户端、依赖和交换文件默认放在仓库根目录的 `.local`。服务端实例默认位于 `.local/server`。服务端探针还会检查专用服标志和监听地址。可用 `-PtestRoot` 和 `-PserverDirectory` 指定目录。

先运行首页的依赖准备脚本和构建命令，再在两个终端中分别从仓库根目录启动服务端和客户端。双方使用相同的 `game` 和 `runId`。

    .\gradlew.bat -p tests runServer -Pdedicated '-Pgame=26.3' -PrunId=example
    .\gradlew.bat -p tests runClient '-Pgame=26.3' -PrunId=example -Pscenario=patched

自定义实例可给服务端加 `-PserverDirectory=完整路径`。客户端场景为 `baseline`（无补丁）、`patched`（安装并开启）、`cold`（进服前关闭实体同步）、`disabled`（安装但关闭补丁）。探针从既有投影走上游放置入口，实际读取专用服箱子内潜影盒的物品数量，并比较原投影的完整字节。

如果 Gradle 下载 Mojang 原生库时遇到 TLS 失败，可先按对应游戏版本清单中的 URL 和 SHA-1 下载相同文件，按 Maven 目录布局放到本地目录，然后加 `-I '初始化脚本的绝对路径' '-Dprobe.mojangMirror=完整路径'`。

用 `-Ploader=0.19.5` 在客户端和专用服复测最低 Loader。将所用发行 JAR 放入依赖目录后，用 `-PtestLitematica` 和 `-PtestMalilib` 选择客户端组合。具体版本见 [前置版本范围](../docs/FIX-002.md#011-放宽前置版本)。

在 `cold` 客户端追加 `-PretryHandshake` 可在首次协商完成后模拟一次 `onPacketFailure`。探针要求客户端重新取得 Servux 确认，之后才发起粘贴。该场景验证协商恢复，不会重放粘贴。

## 功能回归测试

`patched` 和 `cold` 场景在实体同步关闭时将测试客户端的延迟提交阈值调至 1，连续平移两次并在同一游戏刻粘贴。客户端必须先检测到待提交移动，粘贴后必须清空。服务端在最终坐标读取嵌套物品。每次使用独立的运行目录。

单人渲染探针以五个盔甲架的纯空气投影为输入。该文件由测试者本地提供，不随仓库发布。另一个测试投影 `fixtures/move-32.litematic` 覆盖 32³ 体积，含金块和蓝色玻璃。使用全新的测试目录，探针会新建临时世界并保存七张截图。

    .\gradlew.bat -p tests/render runClient -Pgame=26.3 "-PtestInstance=D:/test/instance" "-PupstreamJars=D:/test/dependencies" "-ParmorFixture=D:/test/armor.litematic"

测试光影时，预先在该实例的 `shaderpacks` 放入光影包，在 `config/iris.properties` 中设置 `enableShaders=true` 和 `shaderPack=文件名.zip`，命令追加 `-PshaderMods=D:/test/shader-mods`，该目录只放对应 Iris 和 Sodium。探针检查网格、延迟移动、提交、EXIT 合成帧数增量、设置页打开和保存、原文件字节。人工核对截图中五个模型、移动前后的金块和玻璃以及设置按钮。

## 0.4.2 设置入口回归

在项目根目录用 JDK 25 构建后运行。每次使用新目录，`-PconfigChecks` 会创建单人测试世界，无需外部盔甲架文件。

```powershell
$root = 'D:/test'
$id = Get-Date -Format 'yyyyMMdd-HHmmss'
foreach ($game in '26.1.2','26.2','26.3') {
    .\gradlew.bat -p tests/render runClient -PconfigChecks "-Pgame=$game" "-PtestInstance=$root/keys-$id/$game" "-PupstreamJars=$root/dependencies"
    if ($LASTEXITCODE) { throw "Failed $game" }
}
```

探针向游戏键盘入口发送按下、重复和释放事件，检查两种顺序、锁定键、跨游戏刻长按、Ctrl、聊天和副手单键。鼠标事件使用各版本自己的左键常量。探针点击右上角列表，从补丁切到 MaLiLib 和 Litematica 再切回，检查预设保存、重复选择和关闭切换器的情况。另检查 J + K、Ctrl + K、单键 J、改键后原版按键恢复、Esc 放弃修改、保存后从配置文件读回和重置。成功时日志显示 `CONFIG_PROBE PASS`。

- 追加 `-PmanualConfig` 后，探针留在临时世界等待窗口输入，最多 3,600 个游戏刻。用实际按键打开设置，在下拉框中切换模组，再关闭测试窗口。
- 追加 `-PoldShortcut "-PprobeJar=旧版完整路径"` 可对照 0.4.0，检查带锁定键的组合键未能打开界面的情况。

## 0.6.0 多线程加载回归

使用 JDK 25，准备 0.5.1 和 0.6.0 对应的 dist 包。选一份来自较早版本、包含大量方块实体的 `.litematic` 文件副本，三个版本使用相同文件。文件不随仓库分发。每次用空白的测试目录，按顺序运行。

```powershell
$root = 'D:/test'
$file = 'D:/test/storage.litematic'
$id = Get-Date -Format 'yyyyMMdd-HHmmss'
foreach ($game in '26.3','26.2','26.1.2') {
    foreach ($version in '0.5.1','0.6.0') {
        $extra = @()
        if ($version -eq '0.5.1') { $extra += '-PconversionBase' }
        .\gradlew.bat -p tests/render runClient @extra "-Pgame=$game" "-PconversionFixture=$file" `
            "-PtestInstance=$root/convert-$id-$version/$game" "-PupstreamJars=$root/dependencies" `
            "-PprobeJar=$pwd/dist/litematica-fix-$version+mc$game.jar"
        if ($LASTEXITCODE) { throw "Failed $game $version" }
    }
}
```

检查 `CONVERT PASS`。探针调用实际加载按钮的监听器两次，第三次调用同步接口。对比同一游戏版本的 `sha` 和 `palette`，前者按字段名排序后计算，保留列表顺序、数值类型、方块数组和方块实体坐标。`raw` 保留原始写出顺序。新版还会改动第一次加载出的内存数据，验证后续读取未受影响，再检查重复点击、关闭界面、创建放置和远处跨维度恢复。

## 0.5.1 跨维度分段计时

统一入口可独立运行以下对照。每次恢复同一版本的模板，使用 `grid-256.litematic`，预热一次后交替测 5 次空场和 5 次远处投影。按场景分别保存最近一次的分段中位数。重复运行前记录上一轮数值。下方手动命令的轮数可单独调整。

```powershell
python -B tests/lab.py dimension --game 26.3
python -B tests/lab.py dimension-base --game 26.3
python -B tests/lab.py dimension-no-fade --game 26.3
python -B tests/lab.py dimension-fast
python -m pip install Pillow
python -B tests/lab.py dimension-visual
```

用 `dimension` 与 `dimension-fast` 交替计时。画面检查单独运行，截图开销会影响耗时。固定视角截取画面中部地形，与同次传送约 0.85 秒后的截图比较。差异较大或纹理缺失时保留失败截图供复核。这项抽样不能覆盖每个显示帧或所有光影组合。

比较 `empty.total_ms` 和 `grid.total_ms` 检查投影开销。比较 `grid.load_ms` 与 `grid.terrain_ms` 区分数据恢复和地形等待。26.3 的玩家区块回调要求淡入可见度至少为 30%，默认时长 0.75 秒对应上传后约 225 毫秒。此等待包含在地形阶段内。26.1.2 没有对应回调，摘要省略 `section_ms`。

从仓库根目录执行，先构建 0.5.1，保留 0.4.2 和 0.5.0 的 JAR。把 `$root` 改为测试根目录，依赖放在其 `dependencies` 子目录。每个进程使用新实例和固定种子，按顺序运行，避免多个客户端抢占资源。

```powershell
$root = 'D:/test'
$id = Get-Date -Format 'yyyyMMdd-HHmmss'
foreach ($game in '26.3','26.2','26.1.2') {
    foreach ($version in '0.4.2','0.5.0','0.5.1') {
        $extra = @()
        if ($version -eq '0.4.2') { $extra += '-PlegacyLoad' }
        .\gradlew.bat -p tests/render runClient -PloadChecks -PdimensionRounds=6 @extra `
            "-Pgame=$game" "-PupstreamJars=$root/dependencies" "-PtestInstance=$root/dim-$game-$version-$id" `
            "-PprobeJar=$pwd/dist/litematica-fix-$version+mc$game.jar"
        if ($LASTEXITCODE) { throw "Failed $game $version" }
    }
}
```

检查 `DIM PASS`。第 0 次返回用于预热，随后每两次返回组成一组，先空场再带远处投影，各取 6 次。跨维度往返后校验放置记录和位置。0.5.0 起要求远处没有独立网格。计时包含真实加载画面，按游戏刻观察退出。

### 跨维度计时字段

`total` 由以下六段构成。其余计时是分段内部的观测值，单位 ms。

| 字段 | 起止点 |
| --- | --- |
| command | 发出传送命令到集成服务器开始传送 |
| delivery | 服务端开始传送到客户端主线程进入重生包处理 |
| handler | 客户端处理重生包，包含同步恢复 |
| packets | 重生包处理结束到加载跟踪器收到数据包就绪通知 |
| terrain | 收到通知到首次观察到加载跟踪器就绪，包含等待玩家区块、渲染与调度 |
| close | 跟踪器就绪到观察到主世界界面恢复 |

`load` 为 Litematica 同步恢复，`create` 含 `read`，`add` 为注册放置。`queued` 只统计主线程注册放置时调用 `markChunkForRebuild(int,int)` 的次数，`meshes` 是独立网格对象数。`section` 为等待玩家分区回调的时间，26.1.2 无此回调，记为 -1。早期探针缺失的字段不参与相应统计。`gc` 是进程垃圾收集计时器的增量，可能与各阶段重叠。

## 大型投影加载回归测试

使用全新的实例目录，顺序运行。旧版命令需要保留 0.4.2 JAR。测试世界会在自己的 `schematics` 目录生成随机排列的 `dense.litematic`，不会覆盖已有文件。

```powershell
$game = '26.3'
$root = 'D:/test'
$id = Get-Date -Format 'yyyyMMdd-HHmmss'
$common = @('-p', 'tests/render', 'runClient', '-PloadChecks', "-Pgame=$game", "-PupstreamJars=$root/dependencies")
.\gradlew.bat @common "-PtestInstance=$root/load-old-$game-$id" -PlegacyLoad "-PprobeJar=$pwd/dist/litematica-fix-0.4.2+mc$game.jar"
.\gradlew.bat @common "-PtestInstance=$root/load-new-$game-$id"
```

查找 `LOAD_PROBE`。旧版在远处等全量构建，新版要求放置及切维度返回后均无独立网格。两者都检查玩家靠近投影边缘后的完整性，再在同一地点重新放置，记录首次可见和全量激活时间。新版还检查整体替换、移出范围和移回、较大文件的读取结果与缓存恢复。给两次运行都追加 `-PrepeatLoad` 可在各自的临时世界重复放置五次，复测不截图，测完即退出。当前探针还检查接近时投影世界里的金块，以及开启完整加载后远处金块能否恢复。

独立文件测试覆盖长整数跨缓冲区读取、文件截断、首次读取、缓存用后释放、相同大小和时间戳的文件修改、断开连接清空及超限文件回退。

```powershell
javac -d build/file-test src/main/java/litematica/fix/SchematicFiles.java src/main/java/litematica/fix/SchematicInput.java tests/SchematicFilesTest.java
java -cp build/file-test litematica.fix.SchematicFilesTest
```

## 轮廓几何测试

在项目根目录运行以下命令。测试将每条合并线段拆回单位边，检查空分区、单个方块、完整分区、随机分布和重复输入。每次检查后复用同一个批次，验证没有残留。

```powershell
javac -d build/edge-test render/common/java/ml/mypals/litematicafastmove/mesh/CubeOutlineBatch.java tests/CubeOutlineTest.java
java -cp build/edge-test ml.mypals.litematicafastmove.mesh.CubeOutlineTest
```

## 大型投影基准

在项目根目录用 JDK 25 运行。将下面的版本、旧 JAR 和依赖目录改成实际路径。两个实例目录均应为空，按顺序运行，避免最小化窗口、移动鼠标或同时启动其他游戏。默认以 854 × 480 窗口运行，游戏视距 10，垂直同步关闭，帧率设置 260，空闲限帧只在最小化时生效。日志出现 `Unexpected FPS cap` 时该次数据无效。

```powershell
$game = '26.3'
$root = 'D:/test'
$id = Get-Date -Format 'yyyyMMdd-HHmmss'
$common = @('-p', 'tests/render', 'runClient', '-Pbench', "-Pgame=$game", "-PupstreamJars=$root/dependencies")
.\gradlew.bat @common "-PtestInstance=$root/base-$game-$id" -Pprofiles "-PprobeJar=$root/old/litematica-fix-0.3.0+mc$game.jar"
.\gradlew.bat @common "-PtestInstance=$root/new-$game-$id"
```

`-Pbench` 直接加载仓库中的 `fixtures/grid-256.litematic`，无需盔甲架文件。默认加载 dist 的 0.7.0，先测原始画质，再通过设置界面切换到高性能。指定 `-PprobeJar` 后默认只测原始画质，追加 `-Pprofiles` 可对 0.3.0 及以上版本测两档，同时记录全部活动分区的轮廓索引总数。探针在 400 个游戏刻后检查网格是否完整，使用连续两次 `runTick` 入口的单调时钟差统计帧耗时。每次采样至少 10 秒，切换后等待 100 个游戏刻再采样。查找 `GRID frames=` 和 `GRID limit=260`，检查截图及 `config/litematica.json` 中的 FastMove 设置。


## 0.7.0 分区、读取与回归测试

根项目的 Gradle check 和 buildAndCollect 会运行独立的 SchematicFilesTest、CubeOutlineTest 与 SectionWindowTest。游戏内测试另行运行。每次指定空白的独立目录，准备好上文提到的依赖与旧版大型存储投影副本，再运行以下命令。

```powershell
$root = 'D:/test'
$file = 'D:/test/storage.litematic'
$id = Get-Date -Format 'yyyyMMdd-HHmmss'
foreach ($v in '26.3','26.2','26.1.2') {
    .\gradlew.bat -p tests/render runClient "-Pgame=$v" "-PtestInstance=$root/run-$id/$v" `
        "-PupstreamJars=$root/dependencies" "-PconversionFixture=$file" `
        -Psuite -PloadChecks -PrepeatLoad -PdimensionRounds=5
    if ($LASTEXITCODE) { throw "Failed $v" }
}
```

检查 DIM PASS、LOAD_PROBE split regions、CONVERT malformed input rejected 和 CONVERT PASS。截断文件的读取错误是预期日志。五对读取之间只重置补丁的转换缓存，JVM 和系统文件缓存保持预热。比较旧版时，使用上文的独立维度测试与重复放置测试，指定 0.6.0 的 probeJar。旧版不支持分区回收断言。

在单人渲染探针命令上追加 `-PtestLitematica` 和 `-PtestMalilib` 可以指定运行时前置版本，编译探针仍使用项目锁定的组合。追加 `-PconfigAfterRender` 可以在渲染场景结束后接着验证快捷键与配置切换。
