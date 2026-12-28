# 施工账

## 当前状态

- BuildGen 面向 Minecraft 1.21.1 / NeoForge 21.1.268 / JDK 21。`plains` 注册 24 个正式建筑，`house` 仍为默认蓝图。使用 `/buildgen generate <building> [style] [seed]`；生成不可由本 MOD 撤销，实测用独立世界。
- v197 检查点为 `03a4ef0`，v198–v209 的代码、配置、测试与文档已推送 `origin/main`，本批未部署。当前 v209 构建 JAR 为 `buildgen-1.0.0.jar`，1,394,625 字节，SHA256 `2449DBD7510390164075CEC72533825B71DF0672EDA7841E52D52576FB5BB2A5`。

## 2026-12-28 · 建筑预览图片交付与远端发布

- 建筑 Skill 与预览指南增加正文图片交付规则；核对当前 DSH 的 Markdown 本地路径改写与 Windows 路径解析，说明此前 `/D:/…` 被解析到 `D:\D:\…` 的原因。发布提交 `84f8b37`（151 个共享文件）、`9d8f187`；`AGENTS.local.md` 保持本地忽略。纯文档批次未运行 Gradle，不改变生成器或构建产物。用户已确认修正语法嵌入的两张预览图直接可见。
- 状态：已完成

## 2026-12-28 · v209 广场家具与建材兼容

- 建筑 Skill 加入家具及建材兼容规则；广场长椅和树下桌凳转用 `BENCH`、`STOOL`、`TABLE`，铺面与砖基优先 Domum Ornamentum，砌体复用公共石材族。`VillagePackIntegrationTest` 4、`ConfigLoaderTest` 37 共 41 项通过，含 96 组广场和 24 组兼容目录样本；汇合点种子 0/1 原版回退预览已目视，离线打包与 16 份资源逐字节比对通过。核对本地 MOD 资源，未跑全量、未实机、未部署。

## 2026-12-28 · v208 三座广场主景与多轮拼接

- 无顶单层复用 `layout.compose`，9 份开放模板；花园、喷泉、汇合点各 32 种子按宿主、边和成员统计 23/19/23 种组合，房间数 3–4、3–5、3–5。无顶预览省略屋面图，已目视三栋 v207 种子 0 和 v208 种子 0/1。`VillagePackIntegrationTest` 3、`ConfigLoaderTest` 37、`BuildingPreviewTest.previewBuilding` 1 共 41 项通过；离线打包及差异空白检查通过，未跑全量、未实机或部署。含水半砖实际出水与邻居更新待实机验证。

## 2026-12-28 · v207 默认风格露天九宫格蓝图

- `garden`、`fountain`、`meeting_point` 保留 ID，改用 `roof.kind: none` 及普通九宫格；花园和钟坪各拼两间，喷泉为单间。`VillagePackIntegrationTest` 3、`RoomStructureRendererTest` 28、`DoorPlannerTest` 6，共 37 项通过；涵盖 21 栋各 16 种子，广场专项另覆盖 3 栋各 16 种子及四向旋转，验证尺寸、拼缝、双层水源围池和钟的朝向/操作位。离线打包与差异空白校验通过；未跑全量、未出预览、未实机、未部署。

## 上一批次：v206 接管改动审查与修正

- 要改什么：审查统一咬入、整房渲染、走廊/公共空间和多层测试。恢复三层固定种子的硬成功验收，合并三份派生配置夹具且保留可选房覆盖；修正 `LoadedStylePack.specialRooms` 丢失 `pack.json` 声明顺序导致的直接规划夹具跨 JVM 波动；让柱规划测试使用优先级结算后的可见意图，并按生产后处理扣除合法开口/楼梯洞；上层双叶门测试补可触发双叶的夹具。上层门按门朝向公共空间判断，不被墙格另一方向的室外接触误拒；上层窗对 annex 按实际高度避让，高炉占用的窗行必须避开，低棚屋上方仍可开窗。
- 影响面：`StylePackTest`、`MultiStoreyTest`、`HouseBlockPlannerTest`、`SpecializedBuildingTest`、`RoomCommitterTest`、`CorridorSpliceTest`、`GroundFloorPlannerTest`、`HouseGeneratorTest`、`RoomStructureRendererTest`；生成器因门/窗输出修正升至 206。不跑全量，不实机、不部署。
- 状态：已完成
- 结果：九套分批共 136 项通过；`HouseBlockPlannerTest` 33 项与 `MultiStoreyTest` 5 项组合连续两个测试 JVM 均通过，消除模板顺序波动。三层种子 3 恢复硬成功断言，派生配置只保留原 2F 必需程序、重定向可选房楼层而不再直接清空；新增每个上层私房有门且门轴任一侧连接公共区的检查。`LoadedStylePack.specialRooms` 保留 `pack.json` 顺序。柱模板地面入口包含 annex、上层剔除梯井楼板行、楼梯延伸恢复原始角柱口径；实际柱按优先级可见意图统计，双叶门测试强制现有双叶规则权重 100。生产上允许墙格另一方向朝室外、但门朝向公共空间的内部门；上层窗对实际伸入窗行的 annex 结构/家具按列避让，低棚屋仍可上方开窗。`RoomCommitterTest` 新增等面积由新房咬入、连续咬入按当前面积定向；`CorridorSpliceTest` 新增保留格、整房凸角、连通及真实墙带接触。`gradlew build -x test --offline` 通过，`git -c core.whitespace=cr-at-eol diff --check` 通过；临时探针已清理。未跑全量、未实机、未部署。

## 上一批次：v205 走廊独立短边拼接与优先拼接

- 要改什么：`GroundFloorPlanner.extendLivingWithCorridor` 改为走廊从客厅边界垂直向外延伸，只允许 2 格宽短端与客厅相接；若走廊长边或另一端再碰到客厅则拒绝，不再沿客厅长边贴附。走廊仍在非公共主房和卫生间之前并入客厅；`attachedCandidates`/评分及咬入候选接收走廊格，凡拼接接触走廊的候选获得最高排序优先级，使其余房间先试走廊、再试其他宿主/位置。并入走廊的客厅以 `wholeShapeCorners` 按最终整房轮廓的全部凸角计算角柱，不再沿用外接框四角；渲染时真实凸角若落在其他房净格或墙带内，仅保留该房的有效角柱列，由邻房写该列，不叠写冲突柱。公共空间约束收紧：`RoomCommitter` 中走廊、楼梯、旋转楼梯等非程序公共房既不作咬入者也绝不入选受害房；走廊客厅作咬入者时以主机身（扣除保留的走廊格）计算，候选若侵入保留的走廊格直接 `PUBLIC_SPACE_BITE` 拒绝。角点吸附按最新决议改为：走廊与楼梯均可作为其他房间的吸附目标，`RoomAlignment` 恢复使用所有房间声明的实际角柱与全部净格边界墙线（并入走廊的客厅用整房凸角）；但走廊、楼梯、旋转楼梯自身作为候选时 `snap` 原样返回，不进行角点移动，也不对其调用 `pressCandidates` 扩展。
- 影响面：`RoomPlanTest`、`RoomStructureRendererTest`、`HouseBlockPlannerTest`、`RoomCommitterTest`、`RoomAlignmentTest`、`CorridorSpliceTest`、`GroundFloorPlannerTest`、`HouseGeneratorTest`、`SpecializedBuildingTest`、`MultiStoreyTest`、`meeting_point` 预览及离线构建。未获全量授权，不实机、不部署。
- 状态：并入 v206 审查批次收口
- 结果：除 `HouseBlockPlannerTest` 外的七套共 98 项通过：`RoomCommitterTest` 25（含新增 4 项公共空间/走廊保留格正反例）、`RoomAlignmentTest` 6（走廊/楼梯可作为角柱与墙线吸附目标，自身作为候选时 `snap` 原样返回；并入走廊客厅的整房凸角也可吸附）、`CorridorSpliceTest` 2、`RoomStructureRendererTest` 28、`GroundFloorPlannerTest` 20、`HouseGeneratorTest` 10、`SpecializedBuildingTest` 7；八套定向同时运行共 131 项、127 通过、4 失败，失败全部来自 `HouseBlockPlannerTest`（33 项中 29 通过）：`upperStoreyWindowsNeverLookIntoTheGroundStoreyRoof`（种子12 窗 `(9,-5)` y71 邻列均被家具/墙占用，实为朝向棚屋炉体）、`generatedHousesCarryTheirRoomCornersIntoTheBlockPlan`（种子0 模板柱 `(9,-1)`、`(9,6)` 被开放厅通道 `doors.gate_clear` 清空，测试模板未扣这些门洞）、`twoStoreyWidenedDoorsKeepTheMirrorRule`（固定测试种子未产生加宽上层门，能力未被夹具覆盖）、`upperPostsFollowTheUpperRoomsAndAreNotMovedForSupport`（模板期望比最终计划多两列 `(-6,7)`、`(-6,11)`，实际被屋顶/楼板覆盖）。这些不是本次吸附规则改动的额外失败，但尚未修复或完成断言口径复核。`gradlew build -x test --offline` 通过。`meeting_point` 种子15 已用当前代码重渲并目视 `plains/seed-15/at-y1/slice-y1.png`，`(10,-1)`、`(10,9)`、`(14,4)`、`(14,7)` 均为 `spruce_log corner.post`，漂移外角 `(14,9)` 为 EMPTY。未跑全量、未实机、未部署。

## 上一批次：v204 异形整房按实际拥有列渲染

- 要改什么：`RoomStructureRenderer.renderRoom` 把基础空心立方体及切片画布从外接投影矩形改为房间整体实际拥有列：净格、四邻紧贴墙带与声明角柱的并集一次计算为 `ownedColumns`。矩形房的拥有列等于原投影立方体，输出不变；走廊拼接或咬入后的非矩形房不再在投影外缺口写基础地板、墙圈和天花，真实凹口墙面按既有 `carvedWall` 保留。`projectionCube()` 仍只作外接投影，不改房间模型或咬入方向。
- 影响面：`RoomStructureRendererTest` 新增异形不写投影外列、真实墙保留、矩形立方体不变断言；复渲 `toolsmith` 目标种子并核对红框格；`GroundFloorPlannerTest`、`HouseGeneratorTest`、`SpecializedBuildingTest`、`MultiStoreyTest` 定向回归及离线构建。未跑全量、未实机、未部署。
- 状态：已完成
- 结果：`RoomStructureRendererTest` 28 项（含旧九宫格咬后自适应收边、相位、凹角、开放边、复制楼梯测试）及规划器、住宅生成、专用建筑、多层、图书馆共 44 项，六套共 72 项通过；`gradlew build -x test --offline` 通过。只对非矩形有效房形收窄基础渲染列，矩形房仍完整绘制原立方体；显式 cube 覆盖框（复制楼梯）仍拥有整框，不被掩码裁切。最终六组预览统一重渲到 `mod/build/preview`，标记 `version=204`；`toolsmith` 原种子 `right=10, forward=11` 在 `Y=0..5` 已无任何块，红框假墙圈、假地板和天花消失，真实凹口墙与相邻柱保留；预览图已目视。未跑全量、未实机、未部署。

## 上一批次：预览产物清理与统一输出根目录

- 要改什么：清除 `mod/build/preview` 下遗留的 `seed-*` 目录与 `seed-*.png` 旧预览，不改已跟踪源码/资源；为预览测试工具新增唯一默认根目录，命令行脚本、建筑预览、固定住宅计划预览、教堂/图书馆等预览写出共用该根，避免从不同工作目录运行时散落到别处；重渲当前 v203 代表切片并给出绝对路径。
- 影响面：`PreviewPaths`、`BuildingPreviewTest`、`PlanPreviewTest`、`ChapelPreviewTest`、`ChapelInteriorTest`、`LibraryGalleryTest`、`scripts/preview.ps1`、预览指南与施工账。只跑预览相关定向测试与离线构建；不改生成器版本、不跑全量、不实机、不部署。
- 状态：已完成
- 结果：已清空旧 `mod/build/preview` 的 1,543 个未跟踪预览文件，其中 65 个 `seed-*` 目录、4 个 `seed-*.png`，删除旧 `buildgen-preview-path.txt`；正式资源 `seed_counter.json` 保留。新增 `PreviewPaths` 统一绝对默认根，命令行默认指向仓库 `mod/build/preview`（`-OutputRoot` 可显式覆盖），建筑预览、固定计划预览、教堂、教堂内装、图书馆预览全部共用；路径指针也迁入根下 `.last-output.txt`。`PlanPreviewTest` 通过并确认输出位于 `preview/plan/plains/seed-*`，验证后清理这批测试夹具输出。最终由脚本按默认根重渲六组 v203 预览，根下 6 个 seed 目录、91 个文件，根外无散落 seed 目录；`plan.txt` 均为 `version=203`，`block`/切片存在，已目视部分最终图。离线 `build -x test --offline` 通过，JAR 未变；未跑全量、未实机、未部署。

## 上一批次：v203 重做统一整房咬入提交

- 要改什么：撤掉 v202 按候选来源分叉的 `cornerMoves` 标记、`tryCornerMove` 与 `orientBySize` 参数；所有候选只走一个 `RoomCommitter.tryCommit`，生成层 `pressCandidates` 原方法不改，仍产出整块扩展矩形候选，提交时同样按整房当前净面积让小房咬大房。继续无独立 carve；保留开放对无墙格、双方受害比例和几何有效性检查。撤销第 13 轮 v203 的渲染逐格过滤实验（该实验已从工作树移除）。
- 影响面：`RoomCommitterTest`、`GroundFloorPlannerTest`、`ConfigLoaderTest`、`VillagePackIntegrationTest`、`HouseGeneratorTest`、`SpecializedBuildingTest`、`MultiStoreyTest`；重建受影响整套并复渲 `toolsmith` 与代表建筑切片；离线构建。未获全量授权，不实机、不部署。
- 状态：已完成
- 结果：七套共 102 项通过，`gradlew build -x test --offline` 通过。`RoomCommitter.tryCommit` 是唯一提交方法，已删除 `tryCornerMove`、`orientBySize` 和 `tryPlace` 的 `cornerMoves` 来源标记；`pressCandidates` 生成代码未改，扩展后的整块矩形候选和其他候选共用对称定向提交。保留每个受害房当前净格损失比例与开放公共房对无墙格检查。v203 重新生成 `toolsmith` 原种子 Y=1 预览并读取 `blocks.tsv`：红框仍为 `floor.ground`/`ceiling.trim` 等外接投影基础填充、无独立房间；该种子成功提交追踪为 `living 72→72`、`storage 24→24`、`bedroom 24/40`，没有任何成功走咬入裁剪，客厅最终 82 格来自 10 格走廊拼接。因此 1×1 假空间根因是拼接后的整体轮廓与投影立方体绘制口径未统一，不是咬入缩小；本轮不重引逐格渲染过滤，留待按整体房间模型另行修正。派生强制三层历史样本仍记录已知 `upper_bedroom_3` 上层门缺口。未跑全量、未实机、未部署。

## 上一批次：v202 删除 carve 整形并统一小房咬大房语义

- 要改什么：删除 `GroundFloorPlanner` 的 `carveIrregular` 阶段及其专用类型集合、墙段转移方法和调用；保留 `pressCandidates` 的角点移动生成。把只针对 `living` 的 `biteCandidates` 泛化为对任意现有房间生成重叠尝试；`RoomCommitter` 提交时比较新候选与每个被咬房的当前净格面积，较小者保留完整轮廓成为咬入者，较大者按重叠、墙带和规则允许的角带让格。新房更大时由旧小房反咬新房、削新候选而非拒绝；相等时新候选为咬入者。每方受害损失不超过自身当前净格的配置比例（主房/卫生间 25%），并保留最小尺寸、连通、无单格附肢和公共开放边无墙校验。该版曾把 `press` 接到独立 `tryCornerMove` 单向契约，后确认按来源拆分算法不合适，由 v203 重做。
- 影响面：`RoomCommitterTest`、`GroundFloorPlannerTest`、`ConfigLoaderTest`、`VillagePackIntegrationTest`、`HouseGeneratorTest`、`SpecializedBuildingTest`、`MultiStoreyTest`；新增双向按面积定向前提、受害者比例、`press` 独立契约与开放边检查。六组最终切片预览并目视；离线构建。未获全量授权，不实机、不部署。
- 状态：已完成
- 结果：受影响 7 套共 102 项通过；`gradlew build -x test --offline` 通过。`RoomCommitterTest` 21 项含小旧房反咬大候选（旧房保持完整、候选被削且受 25% 预算）、新小房咬大旧房、`press` 对等大房仍单向削旧房；村庄 21 栋×16 种子、住宅、专用建筑和多层其余能力通过。发现对称提交可能让公共房在角落出现隔墙，提交后新增开放对无墙格校验后 `SpecializedBuildingTest` 通过。最终六组 Y=1 切片已生成并目视（v202）：`residence` 种子 0/3、`large_farm` 种子 3、`manor` 原墙面种子、`toolsmith` 原墙面种子、`armorer` 种子 3；均为新代码输出。派生强制三层 `residence` 种子 3 现命中已记录的 `upper_bedroom_3` 上层门缺口，`MultiStoreyTest` 对该历史样本记录“成功或仅该已知缺口”，其他三层、四层和大农舍三层断言保持。配置 `carve` 阶段不再生效，文档已同步。未跑全量、未实机、未部署。

## 上一批次：v199 三层及以上九宫格与连续层级

- 生成器支持 1–8 层与连续 flight，78 项定向回归、`LowerPlatformPlannerTest` 和离线构建通过；后续 v200 已停用当前风格包三层权重。未跑全量、未实机、未部署。

## 文档批次：建筑技巧整合进 Skill

- 通用技巧已改写为 AI 设计房屋的比例、功能、材质、细部与照明指导，不包含算法任务书；纯文档，未运行 Gradle。

## 2026-12-27 · 补回建筑 Skill 的造型做法与验收判据

- [buildgen-building](../../.agents/skills/buildgen-building/SKILL.md) 补回尺度、厚墙与外饰的区别、支撑组合和非完整方块造型，明确承托、防刷怪与藤蔓例外；逐项回读和 `git diff --check` 通过。仅文档，未跑 Gradle、预览或实机。

- “验证与交付”增加预览出图后必须目视验证的一句提醒；回读和 `git diff --check` 通过，仅文档，未跑 Gradle 或预览。

## 上一批次：v201 干草 NONE 留边与墙面切片诊断

- 要改什么：将 `hay_store`、`hay_bedding` 的背面和两侧留边从 `~` 改为 `.`，避免实体进深内写出 AIR；尾部两行 `~` 继续只作净空。用整栋 `SliceY`、分层图和 blocks.tsv 定位三个墙面种子的实际异常，不再仅凭整体轴测图判断。
- 影响面：`AnnexContentTest` 增加干草不得写 AIR 的断言；三个墙面种子的切片预览与坐标核对；离线构建。未获全量授权，不实机、不部署。
- 状态：已完成
- 结果：`AnnexContentTest` 2 项通过，覆盖两种农牧建筑各 16 个种子的干草实体、NONE 留边不写 AIR 及墙栏不侵柱。v201 预览目视确认 `stable` 非空气块由 417 增至 421、`animal_pen` 由 383 增至 386，留边不再挖墙。三个墙面种子已生成并目视 Y=1/2/3 整栋切片及 blocks.tsv：梯子支撑和栅栏有明确独立 owner，目标墙列未随高度平移；`mason` 无梯子，差异来自房间折角与门窗替换。墙面算法未改，坐标证据保留在观察表。`gradlew build -x test --offline` 通过；未跑全量、未实机、未部署。

## 上一批次：v200 棚屋细节、墙面与三层回退修复

- 新增三类紧凑职业棚屋，调整农牧干草位置，当前风格包停用三层并禁止多层可进入露台；20 项定向测试及离线构建通过。墙面与上层门问题只记录，后续 v201 将干草留边改为 NONE。未跑全量、未实机、未部署。

## 上一批次：v198 风格包空间与照明整体调整

- 完成 8 类建筑外附件解绑、农牧正式 annex、房间尺寸与家具回退及图书馆/教堂蜡烛补光；8 套 68 项测试与离线打包通过，未跑全量、未实机、未部署。

## 上一批次：v197 屋顶/烟囱/门洞/露台混合修复

- 修复烟道贯通、棚屋家具清腔、屋面树叶、组合门洞、屋檐与露台门栏；定向测试及离线打包通过，生成版本 197，未实机、未部署。

## 设计目录审阅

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
