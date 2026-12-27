# 施工账

## 当前状态

- BuildGen 面向 Minecraft 1.21.1 / NeoForge 21.1.268 / JDK 21。`plains` 注册 24 个正式建筑，`house` 仍为默认蓝图。使用 `/buildgen generate <building> [style] [seed]`；生成不可由本 MOD 撤销，实测用独立世界。
- 构建包 **v196**：1,361,502 字节，SHA256 `75DDEF1D0FCC1101A872BEA8DA2931DAB0241F208376B698AC28BD149BBDFD5D`。实例仍是 v194，本轮不部署。工作树生成版本为 v197，已离线打包，未部署、未提交。

## 当前批次：v197 屋顶/烟囱/门洞/露台混合修复

- 要改什么：`smelting_furnace.json` 把烟道内腔从 `.` 占位改为 AIR，`ShackComponent` 对家具实体进深内的 AIR 写清除意图、尾部预留行仍只预留；`RoofFoliageComponent` 以优先合并后的世界视图判断可见屋面与棚屋屋面，跳过被 AIR 清掉的列。`HouseBlockPlanner` 单层装配在屋顶肋条与构件之后清理室内自动拱口的门洞空间及前后各一格（含 composition arcade 与内部 HallOpening），保留拱肩楼梯。`RoofEaves`/`RoofGenerator` 最外圈屋檐按朝内一格是否由同一屋片生成决定保留（`residence` 种子 10/26/37/39、`blacksmith` 种子 9、`small_house` 种子 55 有实际裁除）。`LowerPlatformPlanner.doorGap` 只去掉露台门正前一格栏杆。`GENERATOR_VERSION` 升到 197。
- 影响面：`ShackBlacksmithTest`、`RoofFoliageComponentTest`、`RoofEavesTest`/`RoofGeneratorTest`、`LowerPlatformPlannerTest`、`ChapelTest`、`HouseGeneratorTest`/`T06WallEaveTest`；补对应几何断言，更新棚屋家具与组合拱口说明。未跑全量。
- 状态：已完成
- 结果：最终定向运行 8 套共 104 项，当时 103 通过、1 失败。唯一失败是既有 `ShackBlacksmithTest.secondStoreyTakesOverRoofAndColumnsPierceWhileFloorStaysShed` 的种子 109“under 2F usable space”断言，改动前基线已同样失败，与本批五项修复无关。按用户决定已把该断言放宽为：棚屋保留可用地面并装下全部四件家具的预留，两座炉子继续避开二层投影/穿透列，`anvil`/`smithing_table` 允许使用投影下地面；随后 `ShackBlacksmithTest` 全类通过。`gradlew build -x test --offline` 通过。离线预览核对：`blacksmith/plains/seed-0` 熔炼炉 owner 视图中心贯通至岩浆块；`church/plains/seed-5` 的拱廊过道与前后一格在编译清单中为 AIR；`residence/plains/seed-10` 屋檐裁剪后屋面正常。未实机、未部署。
- 种子 109 续查（未改生产代码）：该用例经兼容构造器实际装配 `house` 蓝图。最终选中矩形 `x=10..22,z=-7..1`，`usable=90`，与二层投影及二层结构交集均为 0；它距离入口更近，分数 90。近处压到二层投影的候选（如 `x=-11..1,z=-7..1`，分数 104）有 42 格可用地面位于二层投影下，但两座炉子必须使用扣除投影、柱、protectedRoof 后的 42 格 `bigAvail`，唯一锻造炉落位与 5 个冶金炉落位全部重叠，`dfs` 直接失败；其它近处重叠候选也在两炉预留互斥、`interiorConnectivityOk` 或炉子候选为空处失败。`anvil`/`smithing_table` 使用不扣投影的 `smallAvail`，在种子 104/29/12 中确实落在二层投影下。种子 109 有一个可装下四件家具的重叠候选（`x=-13..-1,z=9..17`，分数 307，可用地面 2 格在投影下、其中 1 格在二层结构下），但分数远高于近处全外置候选，故不会选中。这是当前选址评分与两炉避让约束的取舍，不是本批修复引入，也非简单遗漏。

## 上一批次：设计目录审阅

- 按 v196 对照设计、源码与配置，修订住宅流程，把三份讨论稿明确标为留档，集中登记[未结能力与待实机项](../../设计/README.md)。纯文档，未运行 Gradle；未改建筑或实例。

## 上上批次：正式建筑与村庄示例包

- 已在正式 `church` / `library` ID 下替换旧配置。教堂为高单层、组合厅与钟塔；图书馆为双层藏书回廊、双旋梯与可选偏厅。两栋共享 `chapel_gallery` 低厅，保留各自主厅。示例村庄源码增量包同步对应资源；生成引擎不另设分支。
- 移除临时建筑入口、专用试建模板与对应测试、4 份旧构建备份、2 份 v147 基线 CSV。有效大厅/屋顶规则并入[配置指南](../配置指南-风格包与建筑.md)后删除旧总方案；保留通用回归、调研及用户资产。
- 旧夹具不再限制所有家具使用同一放置策略、所有内置房间无外扩，或将楼梯间外檐限制成上层轮廓的一圈。最终屋面覆盖按实际坐标验收，显式烟道和抬高的老虎窗须有对应编译证据，普通墙体不能代替屋面。
- 最终定向测试：正式建筑、村庄集成 6 项（村庄 21 栋 × 16 种子）；屋面、家具、外饰 16 项；配置、教堂通行、预览 51 项。共 73 项通过，离线打包通过；JAR 的 24 份建筑配置与源码一致，示例 ZIP 的 76 个条目与目录逐字节一致。未跑全量、未重新实机试建；Git 提交及远端状态以 Git 为准。

## 里程碑与维护入口

- v147–165：接入村庄扩展建筑；收敛住宅一、二层投影、支撑、屋檐和阁楼。v165 的住宅屋顶、阁楼有实机验收记录。
- v166–187：房间九宫格抽取、方向与外扩、高单层、中轴拼厅、显式屋片与连续柱廊投入使用；交付教堂的组合门厅、塔楼和内装。
- v188–195：双层藏书厅接入挑空、回廊与旋梯；低厅共享；补门窗间距。离线预览支持单房间、分层、按来源和 180° 转向，原版楼梯 40 种方向/半部/转角组合覆盖 24 种独立占形。
- [工程纪律](../../AGENTS.md) · [配置入口](../配置/README.md) · [代码底座](../代码底座与复用清单.md) · [预览指南](../预览器使用.md) · [现行观察项](../BUG报告-住宅-1F与2F-2026-12-08.md)。版本回溯用 Git 中已提交的源码重建，未单独提交的中间构建不保证可恢复，成品 JAR 不入库。
