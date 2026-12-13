# FIX-002 专用服复测

先按项目首页构建发布 JAR。探针使用发行版 Litematica、MaLiLib 和 Servux，测试版客户端从 `dist` 加载实际 JAR。服务器只加载 Servux、测试探针和对应的依赖。

使用已有的、已接受 Minecraft EULA 的隔离实例。配置需绑定到 `127.0.0.1:25936`，使用创意模式与测试账号 `TestGuest`。服务端探针会对该本机测试账号执行 `op TestGuest`，以保证普通命令负对照可运行。每次使用新的 `runId`，新世界目录以 `fix002-` 开头。客户端、依赖和交换文件默认放在仓库根目录的 `.local`。服务端实例默认位于 `.local/server`。可用 `-PtestRoot` 和 `-PserverDirectory` 指定目录。

先运行首页的依赖准备脚本和构建命令，再在两个终端中分别从仓库根目录启动服务端和客户端。双方使用相同的 `game` 和 `runId`。

    .\gradlew.bat -p tests runServer -Pdedicated '-Pgame=26.3' -PrunId=example
    .\gradlew.bat -p tests runClient '-Pgame=26.3' -PrunId=example -Pscenario=patched

自定义实例可给服务端加 `-PserverDirectory=完整路径`。客户端场景为 `baseline`（无补丁）、`patched`（安装并开启）、`cold`（进服前关闭实体同步）、`disabled`（安装但关闭补丁）。探针从既有投影走上游放置入口，实际读取专用服箱子内潜影盒的物品数量，并比较原投影的完整字节。

如果 Gradle 下载 Mojang 原生库时遇到 TLS 失败，可先按对应游戏版本清单中的 URL 和 SHA-1 下载相同文件，按 Maven 目录布局放到本地目录，然后加 `-I '初始化脚本的绝对路径' '-Dprobe.mojangMirror=完整路径'`。

用 `-Ploader=0.19.5` 在客户端和专用服复测最低 Loader。将所用发行 JAR 放入依赖目录后，用 `-PtestLitematica` 和 `-PtestMalilib` 选择客户端组合。具体版本见 [兼容性记录](../docs/FIX-002.md#011-放宽前置版本)。

## 功能回归测试

`patched` 和 `cold` 场景在实体同步关闭时将测试客户端的延迟提交阈值调至 1，连续平移两次并在同一游戏刻粘贴。客户端必须先检测到待提交移动，粘贴后必须清空。服务端在最终坐标读取嵌套物品。每次使用独立的运行目录。

单人渲染探针以五个盔甲架的纯空气投影为输入。该文件由测试者本地提供，不随仓库发布。另一个测试投影 `fixtures/move-32.litematic` 覆盖 32³ 体积，含金块和蓝色玻璃。使用全新的测试目录，探针会新建临时世界并保存七张截图。

    .\gradlew.bat -p tests/render runClient -Pgame=26.3 "-PtestInstance=D:/test/instance" "-PupstreamJars=D:/test/dependencies" "-ParmorFixture=D:/test/armor.litematic"

测试光影时，预先在该实例的 `shaderpacks` 放入光影包，在 `config/iris.properties` 中设置 `enableShaders=true` 和 `shaderPack=文件名.zip`，命令追加 `-PshaderMods=D:/test/shader-mods`，该目录只放对应 Iris 和 Sodium。探针检查网格、延迟移动、提交、EXIT 合成帧数增量、设置页打开和保存、原文件字节。人工核对截图中五个模型、移动前后的金块和玻璃以及设置按钮。

## 0.3.0 大型投影基准

在项目根目录用 JDK 25 运行。将下面的版本、旧 JAR 和依赖目录改成实际路径。两个实例目录均应为空，按顺序运行，避免最小化窗口、移动鼠标或同时启动其他游戏。默认以 854 × 480 窗口运行，游戏视距 10，垂直同步关闭，帧率设置 260，空闲限帧只在最小化时生效。日志出现 `Unexpected FPS cap` 时该次数据无效。

```powershell
$game = '26.3'
$root = 'D:/test'
$id = Get-Date -Format 'yyyyMMdd-HHmmss'
$common = @('-p', 'tests/render', 'runClient', '-Pbench', "-Pgame=$game", "-PupstreamJars=$root/dependencies")
.\gradlew.bat @common "-PtestInstance=$root/base-$game-$id" "-PprobeJar=$root/old/litematica-fix-0.2.0+mc$game.jar"
.\gradlew.bat @common "-PtestInstance=$root/new-$game-$id"
```

`-Pbench` 直接加载仓库中的 `fixtures/grid-256.litematic`，无需盔甲架文件。指定 `-PprobeJar` 时只测当前默认设置。省略后加载 dist 的 0.3.0，并通过设置界面逻辑切换到高性能预设追加一次采样。探针在 400 个游戏刻后检查网格是否完整，使用连续两次 `runTick` 入口的单调时钟差统计帧耗时。每次采样至少 10 秒，切换后等待 100 个游戏刻再采样。查找 `GRID frames=` 和 `GRID limit=260`，检查截图及 `config/litematica.json` 中的 FastMove 设置。实测结果见[性能记录](../docs/PERF-030.md)。
