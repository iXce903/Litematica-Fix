# Litematica Fix

适用于 Minecraft Java 版的 **Litematica 客户端补丁**。移动大型投影时复用已构建的网格，开启 Iris 光影时单独绘制投影，同时修复纯实体投影模型缺失和关闭实体同步后粘贴丢失容器物品的问题。

**0.3.0 · Fabric · Minecraft 26.1.2 / 26.2 / 26.3**

[发布页面](https://github.com/iXce903/Litematica-Fix/releases) · [性能实测](docs/PERF-030.md) · [反馈问题](https://github.com/iXce903/Litematica-Fix/issues)

## 安装与升级

1. 使用 **Java 25** 和 **Fabric Loader 0.19.5 或更高版本**，安装与游戏版本匹配的 **Fabric API、Litematica 和 MaLiLib**。从旧版升级时先移除旧 JAR。从 0.1.x 升级时，请确认已安装完整的 Fabric API。
2. 移除独立的 Litefastica。保留原版 Litematica。
3. 将下表中对应的一个 JAR 放入客户端的 `mods` 目录，启动游戏。进入世界后按 **T + F** 打开设置，也可以从 Mod Menu 进入。

| Minecraft | 客户端文件 | 实测 Litematica | 实测 MaLiLib |
| --- | --- | --- | --- |
| 26.1.2 | `litematica-fix-0.3.0+mc26.1.2.jar` | 0.27.15 | 0.28.13 |
| 26.2 | `litematica-fix-0.3.0+mc26.2.jar` | 0.28.9 | 0.29.7 |
| 26.3 | `litematica-fix-0.3.0+mc26.3.jar` | 0.29.2 | 0.30.3 |

<details>
<summary>查看模组声明的前置版本范围</summary>

| Minecraft | Litematica | MaLiLib |
| --- | --- | --- |
| 26.1.2 | `>=0.27.11 <0.28.0-` | `>=0.28.10 <0.29.0-` |
| 26.2 | `>=0.28.5 <0.29.0-` | `>=0.29.4 <0.30.0-` |
| 26.3 | `>=0.29.0 <0.30.0-` | `>=0.30.1 <0.31.0-` |

Litematica 和 MaLiLib 还需满足彼此的版本要求。0.3.0 的游戏测试覆盖上方安装表中的组合。

</details>

## 功能与设置

### 大型投影渲染

打开 **T + F → 渲染性能**，点击预设切换模式，点「完成」保存。默认保留原始画质。大型投影掉帧时建议先试高性能，远处细节不足时再调大相应距离。各项距离按水平方向计算，单位为区块。

| 预设 | 投影视距 | 轮廓线 | 覆盖面 | 实体 | 方块实体 | 半透明排序 |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| 原始画质 | 跟随 | 跟随 | 跟随 | 跟随 | 跟随 | 原始预算 |
| 均衡 | 12 | 6 | 8 | 6 | 4 | 自适应 |
| 高性能 | 8 | 4 | 6 | 4 | 3 | 降频 |
| 极限 | 6 | 关闭 | 4 | 2 | 2 | 最低频率 |

- 可单独调整各项。跟随表示不额外限制距离。方块网格仍受游戏有效视距加两区块的限制，轮廓线和覆盖面只绘制在可见网格内。
- 空间索引、可见性缓存、变换数据复用以及半透明排序优化用于快速移动接管的投影。关闭快速移动后，实体和方块实体距离仍会生效。
- 缩短视距可能让远处投影暂时不可见。降频可能让玻璃等半透明表面在移动时短暂出现排序偏差。切换回原始画质即可恢复原有距离和排序预算。

### 快速移动

每个投影都有独立的渲染网格。连续平移时，客户端先更新绘制位置，减少反复重建造成的卡顿。默认情况下，体积达到 **32,768 格**（相当于 32 × 32 × 32）的投影会在停止移动 **1.5 秒**后更新投影世界。如果立即粘贴，补丁会先同步该投影的最新位置。

### 光影兼容

补丁通过内嵌的 **Emergency Exit 0.1.5** 单独绘制投影，再根据深度与光影画面合成。无需另装 EXIT 或 LitematicaPass。检测到 LitematicaPass 时，补丁会将光影兼容交给它处理。没有安装 Iris 也能使用快速移动和其他修复。

### 两项投影修复

- **[纯实体预览](docs/FIX-005.md)**　当投影区块只有空气和实体时，盔甲架等实体仍会显示模型，解决只能看见碰撞箱的问题。
- **[Servux 粘贴](docs/FIX-002.md)**　关闭实体数据同步后，仍可通过 Servux 粘贴已有投影，保留箱子和嵌套潜影盒内的物品。服务器需安装匹配版本的 Servux，玩家需有粘贴权限，并在 Litematica 中开启 `pasteUsingServux`。服务端无需安装本补丁。

### T + F 设置项

| 设置 | 默认值 | 作用 |
| --- | --- | --- |
| 关闭实体同步时保留 Servux 粘贴 | 开启 | 关闭实体同步后继续使用 Servux 粘贴 |
| 纯实体投影预览修复 | 开启 | 显示没有方块的区块中的实体模型 |
| 投影快速移动 | 开启 | 平移时复用投影网格 |
| 平滑移动 | 开启 | 让投影画面平滑过渡到目标位置 |
| 多线程网格构建 | 开启 | 自动分配工作线程，关闭后使用单个工作线程 |
| 移动后重建延迟 | 1500 毫秒 | 调整大型投影停止移动后的等待时间 |
| 光影兼容 | 开启 | 控制内嵌 EXIT 的投影渲染通道，**重启游戏后生效** |

Litematica 的「通用」设置页末尾还可以调整延迟提交的体积阈值、平滑时长和线程数。移动参数保存在 `config/litematica.json` 的 `FastMove` 分类。粘贴、实体预览和光影开关分别对应 `config/litematica_fix.properties` 中的 `fixServuxPasteRouting`、`entityPreview` 和 `shaderCompatibility`。

## 测试与已知情况

0.3.0 在 Intel Iris Xe、854 × 480、无光影的固定视角下，用 256 × 96 × 256 的金块和玻璃投影实测。三个版本原始画质从约 36～37 FPS 提升到 57～59 FPS。高性能预设缩短了绘制距离，达到 217～227 FPS。实际收益取决于模型、视距和硬件，详见[测试方法与分版本结果](docs/PERF-030.md)。

0.2.0 的三个游戏版本均已在无光影、**Complementary Reimagined r5.10.1** 和 **MakeUp Ultra Fast 9.6b** 下实测。测试检查了连续移动、半透明玻璃和五个盔甲架的显示。专用服测试还验证了移动后立即粘贴时的落点和嵌套容器物品数量。

部分版本仍会显示 Litematica 自带的光影提示，Iris 日志也可能出现 `Missing program minecraft:pipeline/debug_points`。实测中上述投影正常显示。其他光影包、显卡和独立 LitematicaPass 的组合尚未验证。

[0.3.0 性能与回归结果](docs/PERF-030.md) · [0.2.0 测试环境与结果](docs/RENDER-020.md) · [测试日志和 JAR 校验值](tests/evidence/RENDER-020.log) · [复测步骤](tests/README.md)

## 从源码构建

在项目根目录使用 JDK 25 运行 Gradle Wrapper，一次生成三个版本的 JAR，输出到 `dist/`。

```powershell
.\gradlew.bat buildAndCollect
```

首次构建会从 JitPack 下载对应版本的 EXIT 并校验 SHA-256。若要使用项目锁定的前置模组文件，可运行以下命令。

```powershell
.\tests\prepare-inputs.ps1
.\gradlew.bat buildAndCollect "-PupstreamJars=$PWD/.local/dependencies"
```

三个版本共用 `src/main` 和 `render/common`。各版本的渲染适配代码按目录名加载，例如 `render/26.1.2_26.2` 由这两个版本共用。构建时无需克隆其他仓库。

## 致谢与许可

- [Litefastica 1.0.2](https://github.com/hotpad100c/litematicafastmove) 由 Ryan100C 和 wwwzzzxxx 贡献，本项目在其基础上适配了快速移动和渲染逻辑。三个版本对应的上游提交依次为 `b811b04`、`da5237d`、`0bceded`。
- [Emergency Exit 0.1.5](https://github.com/Shader-Escape/emergency-exit) 由 Ryan100C 开发，为投影提供独立的光影渲染通道。

以上两个项目均采用 [CC0 1.0](docs/CC0-1.0.txt)。Litematica Fix 自有代码采用 [MIT 许可证](LICENSE)。
