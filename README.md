# Litematica Fix 26.x

独立的 Fabric 客户端补丁。关闭 Litematica 的实体数据同步后，仍可通过匹配的 Servux 服务器粘贴已有投影，并保留箱子和嵌套容器中的物品。也修复只有空气的投影区块里，盔甲架等实体的模型预览缺失。

## 安装与兼容性

使用 Java 25、Fabric Loader 0.19.5 或以上，并将当前 Minecraft 版本对应的一个 JAR 放入客户端的 `mods`。表中的 MaLiLib 包含所需的 Fabric 网络模块。服务端使用对应的 Servux，并沿用既有粘贴权限。

| Minecraft | 客户端 JAR | Litematica 版本范围 | MaLiLib 版本范围 | 测试用 Servux |
| --- | --- | --- | --- | --- |
| 26.1.2 | `litematica-fix-0.1.2+mc26.1.2.jar` | `>=0.27.11 <0.28.0-` | `>=0.28.10 <0.29.0-` | 0.10.8 |
| 26.2 | `litematica-fix-0.1.2+mc26.2.jar` | `>=0.28.5 <0.29.0-` | `>=0.29.4 <0.30.0-` | 0.11.6 |
| 26.3 | `litematica-fix-0.1.2+mc26.3.jar` | `>=0.29.0 <0.30.0-` | `>=0.30.1 <0.31.0-` | 0.12.3 |

表中是补丁的版本范围。Litematica 与 MaLiLib 还须满足各自的版本依赖。最低组合见[实测记录](docs/FIX-002.md#011-放宽前置版本)。

FIX-002 的 Servux 粘贴路由补丁默认开启。进入世界后可以用 **T + F** 打开设置，有 Mod Menu 时也可以通过模组列表打开设置。设置会立即应用，也可以编辑 `config/litematica_fix.properties` 中的 `fixServuxPasteRouting` 后重新启动。Litematica 自身的 `pasteUsingServux` 仍须开启。

## 构建

三个 Gradle 子项目共用根目录下的 `src/main`。各自使用目标 Minecraft 和对应上游依赖，输出各自的兼容声明，无需切换源码分支。

    .\gradlew.bat buildAndCollect

产物见 `dist`。也可以使用 SHA-256 已固定的本地依赖构建。

    .\tests\prepare-inputs.ps1
    .\gradlew.bat buildAndCollect '-PupstreamJars=D:/Minecraft-Test/Litematica-Fix/26.x/dependencies'

参考项目采用 Stonecutter 切换共享源码。此处三个目标能直接编译同一套 Java 源码，所以用 Gradle 子项目引用同一目录。[参考项目的构建配置](https://github.com/iXce903/seamless-gradient-glass/blob/26.x/settings.gradle)

[Servux 粘贴](docs/FIX-002.md) · [实体预览](docs/FIX-005.md) · [复测步骤](tests/README.md)
