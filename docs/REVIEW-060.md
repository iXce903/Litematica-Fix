# Litematica Fix 0.6.0 代码审查

后续处理见 [0.7.0 分区加载与稳定性回归](LOAD-070.md)。本文记录 0.6.0 审查时的状态，行号对应当时的源码。

2026-12-14 · Minecraft 26.1.2、26.2、26.3 · 当前工作区，含未提交的实现

**建议先修前置兼容和失败恢复，再做加载提速。** 下文的高优先级指可能影响投影显示或客户端稳定性。没有确认远程执行、越权粘贴或改写源投影的路径。审查覆盖本仓库客户端、构建和测试代码，未对第三方模组做完整安全审计。超出建筑高度的不可见行为按预期处理。

## 发布前优先处理

### 1. 旧版前置可能让快速移动投影缺块或完全不显示

**已核对 JAR 字节码。** [覆盖层构造](../render/common/java/ml/mypals/litematicafastmove/mesh/OverlayMeshBuilder.java#L57)直接读取 IGNORE_CROP_AGE，后续调用 areStatesEqualIgnoringAge。26.1.2 的 Litematica 0.27.11 和 26.2 的 0.28.5 均缺少这两个成员，版本声明却允许安装。开启覆盖层时，构造阶段就会遇到字段链接错误。此时[上游渲染](../render/26.2_26.3/java/ml/mypals/litematicafastmove/mixin/MixinChunkRendererSchematicVbo.java#L45)已按接管条件排除该投影。可选的异步校验也读取该字段。

另一个问题在[旧数据转换](../src/main/java/litematica/fix/TileConversions.java#L87)。本机逐个检查的 0.27.11、0.27.14、0.28.5、0.28.6、0.28.7、0.28.8 均缺少双参数 checkForIdTag。触发方块实体转换时会走异常回退，部分大投影还会在主线程重新尝试并行转换后再交给上游。0.27.15、0.28.9、0.29.0 和 0.29.2 具备上述成员。这些结论仅涉及被检查的成员，未推断其他版本兼容性。

建议按版本探测能力一次。旧版缺少作物选项时保留旧版判断逻辑，缺少转换方法时提前选用对应上游路径。若暂不维护旧接口，可先将依赖范围收紧到实测组合。验收应同时覆盖最低版与推荐版，实际显示带覆盖层的方块，读取含容器的旧档，并检查工作线程日志。

### 2. 连续失败后，网格可能保持空白或停在旧变换

**已用真实 [MeshBuildQueue](../render/common/java/ml/mypals/litematicafastmove/mesh/MeshBuildQueue.java#L126) 和模拟构建器复现。** 单个分区前两次返回失败，第三次允许成功。连续调度 100 次后，首次构建只有 2 次尝试、0 次上传，initialComplete 已为 true。再次标记脏区后能恢复。替换已有网格时，第二次失败会把 requestedGeneration 设为 -1。再次标脏并调度 100 次仍只有 2 次尝试、0 次上传。[周期检查](../render/common/java/ml/mypals/litematicafastmove/mesh/PlacementMeshManager.java#L156)只补建缺失对象，失败对象仍留在表内。手动触发完整重建仍可重新开始。

建议分开标记失败与完成。对临时错误延迟重建，超过重试上限时退出该放置的接管并刷新上游区块。成功后清除该分区的重试历史。旋转、镜像、初次放置都要覆盖。

### 3. 异步读错文件时可能跨线程写界面并重复加载

**已核对 26.3 的 MaLiLib 0.30.3 字节码。** [读取线程](../src/main/java/litematica/fix/SchematicLoads.java#L70)调用 DataFileUtils.readFromNbtStream。遇到读取异常或大小超限且启用报错时，函数会直接调用 InfoUtils，打开 MaLiLib 界面时可一路写到 MessageRenderer 的 ArrayList。该路径没有切回客户端线程。尚未实测界面崩溃。

此外，解析返回空、转换失败或后台异常都会进入 [finish](../src/main/java/litematica/fix/SchematicLoads.java#L129)，可能在主线程经[读取拦截](../src/main/java/litematica/fix/mixin/SchematicReadMixin.java#L26)和原始读取器重复解压。建议只在后台做无界面副作用的解析，保留原有大小和深度限制。明确区分未压缩文件、读取失败和转换失败，后者复用已解析的原始数据。对资源耗尽等严重错误禁止重复读取。界面提示统一回到主线程。

## 其他正确性与资源问题

| 范围 | 审查结果 | 建议 |
| --- | --- | --- |
| 实体平滑位移 | **隔离复现**。平移 5 格后调用 [forget](../render/common/java/ml/mypals/litematicafastmove/sync/MoveInterpolator.java#L119)，目标位置仍返回 X 偏移 -5。再调用 update 才清空。最后一个网格移除后，三个版本的[绘制入口](../render/26.3/java/ml/mypals/litematicafastmove/mesh/PlacementMeshRenderer.java#L53)都会提前返回 | 为偏移框记录所属放置，移除时同步失效。复测平移途中关快速移动和删除重叠投影 |
| Servux 粘贴 | [请求去重](../src/main/java/litematica/fix/mixin/ServuxPasteStorageMixin.java#L35)按连接生效。首次无回复或 onPacketFailure 只清除 confirmed 时，requested 仍能阻止本连接后续协商，影响关闭实体同步时的粘贴路径 | 临时失败加超时、有限重试和退避。协议不匹配保持停用，明确提示当前粘贴路径。只重试协商，避免重复粘贴 |
| 可选异步校验 | [扫描失败](../render/26.2_26.3/java/ml/mypals/litematicafastmove/verify/AsyncSchematicVerifier.java#L86)后只记日志。区块仍标为已提交，又没有成功结果供[主线程移除](../render/26.2_26.3/java/ml/mypals/litematicafastmove/mixin/MixinSchematicVerifier.java#L187)，可永久等待。默认关闭，26.1.2 有相同路径 | 主线程消费失败结果，限次重试或结束并报错。切换校验模式时取消旧会话 |
| 半透明排序 | 两套 [排序实现](../render/26.2_26.3/java/ml/mypals/litematicafastmove/mesh/TranslucentSorter.java#L53)都只在成功结果出队时清除 pending。排序异常后此层会一直跳过重排，直到重建 | 成功和失败都回传渲染线程。上传及异常退出用 finally 释放索引内存和标志 |
| 堆外内存 | 三版 [MeshSectionBuilder](../render/26.3/java/ml/mypals/litematicafastmove/mesh/MeshSectionBuilder.java#L110) 在保护范围外创建 64 KiB 排序缓冲。当前分区已复制但尚未加入 sections 的原生缓冲也不在批次异常清理列表内 | 从首次分配起保护资源，分区完成后明确转交所有权。注入构造和分层复制失败，验证分配与释放配对 |
| 加载反馈 | [完成回调](../src/main/java/litematica/fix/SchematicLoads.java#L147)先显示成功再创建放置。放置异常不在 try 内，回调返回的 Future 也无人观察 | 区分文件已读入和放置失败，记录最终异常，保留已加载文件供手动放置 |

## 后续性能优化

1. **先量实际可见时间。** [0.6.0 测试](LOAD-060.md)中的 26.3 首次 6.55 秒只到加入列表，每组一次。建议拆出读取、数据转换、主线程收尾、首个可见分区、全部近处分区和跨维度恢复。每版分别统计冷启动和热缓存，先做 5 轮，报告中位数、范围、最长帧间隔及堆外内存。
2. **优先裁剪分区。** [距离判断](../render/common/java/ml/mypals/litematicafastmove/mesh/PlacementMeshManager.java#L49)只要一个子区域靠近就会[枚举全部启用区域](../render/common/java/ml/mypals/litematicafastmove/mesh/PlacementMeshManager.java#L239)并排序。改为按分区或区域逐步入队，给移动中的相机重新排优先级。测试同一投影含一个近区和一个相距万格的远区。
3. **限制在途数据。** [转换](../src/main/java/litematica/fix/TileConversions.java#L96)虽然每批 64 条，仍会保留全文件原始标签、输入列表、输出数组及映射。24 MiB 仅限制缓存的序列化数据。建议按区域限制并发和临时内存，分别测重复容器和大量不同物品的投影。切维度时在读取和收集阶段也检查取消，防止失效任务继续占用单个读取线程。
4. **减少重复扫描。** [每分区读取](../render/common/java/ml/mypals/litematicafastmove/mesh/DetachedBlockView.java#L56)遍历 18³ 个位置，每次[查找方块](../render/common/java/ml/mypals/litematicafastmove/access/PlacementBlockAccessor.java#L70)都可能遍历多个子区域。按分区预筛相交区域，保持重叠顺序和一格邻接边界。另需评估工作线程读取活动世界和可编辑投影时的一致性。

## 验证范围与缺口

- 使用 JDK 25 离线强制重跑三个目标的 build，15 个任务执行成功。dist 中三个 JAR 与重新构建的文件逐字节一致，内嵌 EXIT 校验值符合锁定值，未发现测试探针类，补丁中英语言键一致。
- 根工程 test 均为 NO-SOURCE。另行编译运行 [SchematicFilesTest](../tests/SchematicFilesTest.java) 和 [CubeOutlineTest](../tests/CubeOutlineTest.java)，两项通过。建议将这两项和故障回归接入 Gradle check。
- 本轮没有启动游戏客户端或专用服。隔离测试使用生产队列和插值类，外部游戏对象用替身模拟。未验证实际 GPU、光影包、网络异常、旧版组合启动或真实帧率。配置快捷键、纯实体预览、光影通道和构建脚本本轮未发现其他确定的发布阻断问题。
- [专用服测试探针](../tests/src/main/java/probe/ServerProbe.java)会给测试账号授予管理员权限。[Gradle 任务](../tests/build.gradle)已检查回环地址，但默认路径与[复测文档](../tests/README.md)不一致。建议统一为本地隔离目录，并在探针内再次检查测试环境。发行包不含此探针。
