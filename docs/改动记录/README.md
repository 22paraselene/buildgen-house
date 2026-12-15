# 改动记录

> 状态：现行施工账 · 2026-12-14
> 只保留当前状态、未结事项、当前批次与里程碑；旧批次细节查 git 历史。
> 房间与屋顶现行规则以 `AGENTS.md`、`设计/住宅详细施工流程方案.md`、生产代码及受影响测试为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，645,711B，SHA256 `33c5e022…`，`GENERATOR_VERSION 55`（2026-12-15 21:00 部署，9-slice 平铺规则修正，待实机）；回滚 `.bak-v54-20261215-2100`。
- 当前源码：t955–t965（文件夹式风格包、内联房间尺寸/结构/2F 上房与支撑、可配置布局/角点、特殊房间模板、构件 token 显式状态、门/楼梯间统一构件层表、老虎窗构件、构件墙线与替换模式、房间类型属性与公共空间墙体规则、Y 轴切片 9-slice 房间定义与临近对齐、9-slice 平铺规则）。
- Git：本地提交 t955–t965（HEAD 见 git log）；origin 仍停留在旧提交，推送待网络恢复。
- 唯一生产路径：
  - 房间结构：`RoomStructureProfile`（Y 轴切片 + 9-slice corner/edge/center）→ `RoomStructureRenderer` 接管地板/墙体/角柱/天花板；`rules.slabMode` 选择 1F 天花板/2F 地板共享行。
  - 1F 下层屋顶/平台：`LowerPlatformPlanner.plan` → `PlatformPlan` → `HouseBlockPlanner.twoFloors`。
  - 主屋顶：`RoofCatalog.generate(RoofConfig, RoofRequest)`（`default` → `RoofGenerator.generateRectangular`）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 当前体块外凸角 − 1F 当前结构膨胀；`rules.upperSupport`）。
  - 网格构件：`ProfiledHouseComponent` 代码选位 → `ComponentPlacement`（实际 `StoreySpan`，可选 `TOP` 向下锚点）→ `ComponentProfileRenderer`；`RoofSurfaceIndex` 合并主/下层屋面。
  - 配置：`BuildingConfig` typed 房间身份（`id`、`configRoomId`/`copyIndex`）、`RoofConfig`、`ComponentRule`/`CountSpec`；`ComponentRuleResolver` 按房子默认→房子楼层→房间规则→房间楼层解析。
  - 窗户：`WindowComponent`（`AFTER_OPENINGS`）→ `WindowPlanner`（按实际房间/楼层规则选位）+ `RoofPlan.GableWindow`；五张层表。
  - 阁楼梯子：房子规则顶层 chance/count/`secondChance`，房间规则过滤候选；`AtticLadderComponent` → `AtticLadderPlanner.plan` → 统一 renderer。
  - 门：`DoorVariantPlanner` 只选单/双叶 → `DoorSite`；`DoorComponent`（`doors`）用四张 3×3/4×3 层表写门方块；双门不合法回退单门。
  - 楼梯间：`BuildingConfig.specialRooms` + `StylePack.specialRooms` → `SpecialRoomPlan` → `SpecialRoomHandler` 选位/保留 → `StairRoomComponent`（`stair_rooms`）在正常房间结构上编辑梯级/局部覆盖；`.` 保留、`~` 才挖空、`DOOR` 可替换墙。
  - 配置/风格：`styles/<id>/` 文件夹包由 `StylePackRegistry` 注册，building 内联尺寸/结构/布局/支撑/特殊房间/门权重。
- 最近验证：`plan`/`config`/`style` 351/351 用例通过；`scripts/preview.ps1` 4 种子 36 张通过；`build -x test` 通过；未跑全量测试。

## 未结事项

- C10 入户门正上方出现楼梯：近期未再出现，需种子、原点、朝向和门列坐标才能继续，见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`“观察项”。
- 2F 屋顶偶尔与房间投影对不上：2026-12-14 核对 800 个种子（394 个双层）未发现使用移动前投影或部分不匹配，已搁置，待用户提供复现种子/坐标后继续。
- 讨论项：规则1（正上方 1～2 格有反方向檐时下方是否补檐）、1F 檐是否并入全局后置阶段；未获用户新指令前不推进。

## 当前批次

## 2026-12-15 · t965 9-slice 平铺规则修正

- 要改什么：边/中心拉长不再无限重复中心点，改为去掉与首格重复的末格后的周期平铺，并以中心为轴镜像；只有目标尺寸为偶数时在中心复制一次。更新 `RoomStructureRenderer.scaleIndex`、9-slice 测试与配置指南；`GENERATOR_VERSION 55`。
- 影响面：`RoomStructureRenderer`、`RoomStructureRendererTest`、配置文档。
- 状态：已完成（待实机）
- 结果：`plan`/`config`/`style` 351/351 通过；`scripts/preview.ps1` 4 种子 36 张通过；`build -x test` 通过；未跑全量测试；已部署 `mods/buildgen-1.0.0.jar`（645,711B，SHA256 `33c5e022…`），回滚 `.bak-v54-20261215-2100`。

## 2026-12-15 · t964 房间定义 Y 轴 9-slice 与角点临近对齐

- 要改什么：
  - 用 `RoomStructureProfile` 的 Y 轴切片 + 9-slice（corner/edge/center）接管整个房间立方体的地板、墙体、角柱、天花板；`base` 为单材料空心基本立方体，详细切片覆盖；2F 无定义复制 1F，有定义分别生成。
  - 9-slice：左上角任意方形镜像四角、单条边镜像四边、中心填充；角/边/中心裁剪规则角保留外侧、边/中心保留中心，偶数尺寸中心复制 2 份（中心 2×2）；优先级角 > 边 > 中心；跨房间重叠按自有定义优先、角 > 边、再按当前面积/顺序先占。
  - building `rules.slabMode`：`CEILING`（默认）/`FLOOR`/`DOUBLE`；特殊房间模板支持 `roomStructure` 引用自己的房间定义。
  - `rules.layout.cornerAlignment` 删除 `extension/includeMiddle`，改为 `range`（默认 2，0 不调整），沿贴合边轴向吸附附近已放置房间角点，不改变既有硬校验。
  - 默认 `room_structures/default.json` 迁移为 9-slice 定义并保持现有角柱/横梁/挂边/填板外观；`GENERATOR_VERSION 54`。
- 影响面：`RoomStructureProfile`/`ConfigLoader`、`RoomStructureRenderer`、`HouseBlockPlanner`、`FloorPlan`/`RoomCommitter`、`GroundFloorPlanner` 角点候选、默认配置与测试。
- 状态：已完成（待实机）
- 结果：
  - `plan`/`config`/`style` 套件 351/351 通过；`scripts/preview.ps1` 4 种子 36 张通过；`build -x test` 通过；未跑全量测试。
  - 保留并继续包含既有 `attic_ladder.json`/`dormer.json` 本地配置修改；已部署 `mods/buildgen-1.0.0.jar`（645,702B，SHA256 `397833c5…`），回滚 `.bak-v53-20261215-1936`。

## 2026-12-15 · 房间类型属性与特殊房间墙体/规则统一

- 要改什么：
  - 房间类型统一增加两个属性：`copyToUpper`（有 2F 时复制到 2F）与 `publicSpace`（公共空间）；公共空间为客厅、走廊、楼梯间、旋转楼梯间。
  - 公共空间墙体规则：只有两个公共空间房间共享边时不生成墙；公共空间与普通房间、普通房间之间以及外墙仍正常生成墙。
  - 特殊房间可以引用房间类型属性；楼梯间/旋转楼梯间具备 `copyToUpper` 与 `publicSpace`，并在 2F 生成对应房间记录。
  - 特殊房间组件层表改为正常房间规则之上的编辑层：`.` 保留普通房间生成的地板/墙/天花板/角柱，`~` 才挖空，其他 token 覆盖；默认楼梯间层表去掉对正常墙体的重复 `W` 声明，保留楼梯/半砖及必要的空气开口。
  - 房间规则（角柱、墙体、天花板、`roomStructure`）继续统一作用于特殊房间；更新测试与文档。
- 影响面：`RoomType`/特殊房间配置、`FloorPlan`/`ShellBuilder`/CSG 墙体、上层房间复制、特殊房间组件层表、测试与文档。
- 状态：已完成（待实机）
- 结果：
  - `RoomType` 增加 `copyToUpper` / `publicSpace`；`LIVING`、`CORRIDOR`、`STAIR_ROOM`、`SPIRAL_STAIR_ROOM` 都为 true；`special_rooms` 模板支持可选 `roomType` 并校验楼梯模板类型。
  - `FloorPlan` 对公共空间共享清晰格边自动写双向开放边并拒绝非公共空间的墙无带贴合；普通房间与公共空间之间仍正常生成内部墙。
  - 楼梯间/旋转楼梯间在 2F 生成 `upper_stair_room` 房间记录（净格为 exit landing），参与房间规则与公共空间开放边；现有 1F/2F 布局保持。
  - 默认 `stair_rooms.json` 墙圈改为占位符、去掉 host 侧 `~` 挖空，只保留楼梯/半砖/中心柱/局部填充；`.` 保留正常房间地板/墙/天花板/角柱，`~` 才挖空，`DOOR`/材质 token 可替换墙；特殊房间的 ceiling/corner posts 随 building `roomStructure` 改变。
  - 保留用户先前对 `attic_ladder.json`（`replaceModes`/屋顶梯级行）与 `dormer.json`（宽度 5）的未提交配置修改并同步测试/文档；`GENERATOR_VERSION 53`。
  - 验证：`plan`/`config`/`style` 套件 348/348 通过；`scripts/preview.ps1` 4 种子 36 张通过；`build -x test` 通过；未跑全量测试；已部署 `mods/buildgen-1.0.0.jar`（627,018B，SHA256 `fb8c5ac8…`），回滚 `.bak-v52-20261215-1540`。

## 2026-12-15 · 结构件墙线位置与替换模式

- 要改什么：
  - 构件层表顶层新增可选 `wallLine`（0=墙在网格外紧贴第0行，1=第一行是墙，2=第二行是墙）；`ComponentProfile`/`ConfigLoader` 解析并校验；`ComponentPlacement.atWall` 按墙格与墙线计算 anchor；阁楼梯子设 1，烟囱、四张门表、五张窗表设 2。
  - 构件层表顶层新增可选 `replaceModes`（token 字符→1/2，默认 1）；模式 2 不覆盖任何已有计划方块（含显式 AIR），只在计划空位写入带条件替换标记的 intent；世界放置阶段仅当目标方块满足原版可替换语义时写入。
  - `BlockIntent`/`WorldIntent` 的 `onlyIfAir` 泛化为 `onlyIfReplaceable`；编译器保持模式 2 不抢占已有计划块的规则；`HousePlacer` 使用原版可替换判定并只刷新实际写入的屋顶楼梯/玻璃板。
- 更新默认层表、配置指南/构件设计文档、AGENTS 配置说明、测试与版本号。
- 影响面：构件配置解析、组件选位、渲染器、intent 编译器、世界放置、默认风格包层表、测试。
- 状态：已完成（待实机）
- 结果：
  - `plan`/`config`/`style` 套件 343/343 通过；`scripts/preview.ps1` 4 种子 36 张通过；`build -x test` 通过；未跑全量测试。
  - 默认层表 `attic_ladder.json` 墙线 1；`chimney.json`、四张门表、五张窗表墙线 2；`stair_rooms.json`/`dormer.json` 不声明墙线；现有构件输出保持原行为。
  - `replaceModes` 顶层映射：模式 2 不覆盖已有计划块（含显式 AIR），世界放置仅当 `BlockState.canBeReplaced()` 为真（空气/水/岩浆/草类植物等原版可替换方块）时写入；屋顶楼梯/玻璃板的二次形状刷新只处理实际写入格。
  - `GENERATOR_VERSION 52`；已部署 `mods/buildgen-1.0.0.jar`（624,718B，SHA256 `250869ac…`），回滚 `.bak-v51-20261215-1125`；未跑全量测试。

## 2026-12-15 · 半砖方向符号统一为 ■/□

- 要改什么：`ComponentProfile` 内置半砖符号从 `▁`/`▔` 改为 `■`（下半砖）/`□`（上半砖）；默认 `dormer.json`、`stair_rooms.json` 与配置指南、构件设计文档同步替换；更新 `ConfigLoaderTest` 断言。
- 影响面：构件层表解析与默认风格包配置；不影响楼梯方向符号和生成几何。
- 状态：已完成
- 结果：`plan`/`config`/`style` 通过；`build -x test` 通过；未跑全量测试；未重跑预览（生成几何不变）；已重新部署 `mods/buildgen-1.0.0.jar`（621,856B，SHA256 `36767375…`）。

## 2026-12-14 · t961 老虎窗构件（dormer）

- 要改什么：
  - 新增 `DormerComponent`（`dormer`，`AFTER_OPENINGS`）：在顶层 `RoofPlan` 的 SLOPE 坡面按宽度 3、深度 5 选位，避开山墙端、屋脊/谷/檐与已有非屋面构件；墙、玻璃、小屋顶全部由风格包 `components/dormer.json` 的 `ROOF_PLUS` 段写入。
  - `styles/plains/components/dormer.json` 与 `pack.json` 增加默认老虎窗层表；`house`/`house_chimney` 默认建筑配置启用 `dormer`（chance 100、count 1、widthPriority [3]）。
  - `ConfigLoader` 允许 `dormer` 的 `widthPriority`；`ComponentRuleResolver` 默认宽度 [3]；预览屋顶视图纳入 `component.dormer` 以便目视；`GENERATOR_VERSION 51`。
- 增加 `DormerComponentTest` 与配置/预览断言；补配置指南、设计文档和 AGENTS 当前注册构件列表。
- 影响面：构件注册/规则解析、风格包配置、默认 building 配置、预览器测试工具；受影响 plan/config/style 套件与 `PlanPreviewTest`。
- 状态：已完成（待实机）
- 结果：
  - `plan`/`config`/`style` 338/338 通过；`PlanPreviewTest` 8 种子 72 张、`scripts/preview.ps1` 4 种子 36 张通过，目视 `seed-0`/`seed-3` 正视图可见屋顶老虎窗；`build -x test` 通过。
  - 测试更新：`ConfigLoaderTest` 增加 dormer 配置/层表断言；`HouseGeneratorTest` 与 `TopRoofCoverageTest` 把 `component.dormer` 计入顶部覆盖；预览屋顶视图纳入 `component.dormer`。
  - `GENERATOR_VERSION 51`；已部署 `mods/buildgen-1.0.0.jar`（621,872B，SHA256 `e3be60ca…`），回滚 `.bak-v50-20261214-2346`；未跑全量测试。

## 2026-12-14 · 版本整理与 t961 2F 屋顶投影核对

- 要改什么：
  - 整理施工账/计划文档：压缩当前批次，合并相似配置说明，删除过时评估，按 t960 现行代码更新设计文档与 BUG 报告。
  - 清理临时文件、旧测试报告/预览与过期 JAR 备份。
  - 核对 2F 屋顶（主屋顶与下层屋顶/平台）是否读取房间角点/裁剪移动后的当前投影；若为旧投影或部分不一致，修复并补受影响测试。
- 影响面：文档、`RoofGenerator`/`HouseBlockPlanner`/`LowerPlatformPlanner`（按排查结果）、受影响屋顶/2F/预览测试、`build -x test`。
- 状态：已完成（代码未改；屋顶项搁置待种子）
- 结果：
  - 2F 主屋顶与下层屋顶/平台核对 800 个种子、394 个双层：屋顶基础 footprint 等于当前 `RoomPlan.projectionCube()` 并集（含楼梯间投影），下层屋顶与 2F 房间投影无重叠，房间投影/角柱/天花板均为移动后当前值；未发现旧投影或部分不匹配，未改生产代码。
  - 文档：压缩本施工账；删除 `docs/CSG替换评估.md`、`docs/配置说明-结构材料内容.md`；更新 `设计/住宅详细施工流程方案.md` 到 t960 代码现状；更新 BUG 报告部署版本。
  - 清理：删除临时扫描/预览测试、`mod/build/tmp`、`mod/build/preview`、`mod/build/reports`、`mod/build/test-results`、`mod/build/backups` 与过期 JAR 备份；`mods/` 仅保留当前 jar 与 `.bak-v49-20261214-2031`。
  - 验证：`plan`/`config`/`style` 337/337 通过；`build -x test` 通过；未跑全量测试；未替换 `mods` 中 jar。按当前未提交的 `chimney.json` roof 第 0 段截面更新 `ConfigLoaderTest` 断言。

## 最近收口（一行一条，细节查 Git 历史）

- t960 门/楼梯间统一为构件层表：`DOOR` token、`DoorSite`/`DoorComponent`、`StairRoomComponent`、`stair_rooms.json`，删除固定门/楼梯写入路径与旧 `doors/` 目录、`special_rooms.walls`；`GENERATOR_VERSION 50`，已部署待实机。
- t959 构件 token 显式方块状态：`STAIR`/`SLAB`/`MATERIAL` typed 状态；`GENERATOR_VERSION 49`。
- t957–t958 模板楼梯间与四张门层表：`SpecialRoomTemplate`（直梯 9×2、旋梯 3×5）、`SpecialRoomPlan`/`SpecialRoomHandler`、`DoorProfile`/`DoorVariantPlanner`；`GENERATOR_VERSION 48`。
- t955–t956 文件夹式风格包与布局配置：`styles/<id>/` 包、内联房间尺寸/结构/2F 上房、`OverhangSupport` 读 `rules.upperSupport`、`LayoutConfig`（顺序/角点/对齐/补缝）；`GENERATOR_VERSION 47`。
- t937–t954 屋顶交错面/檐口/谷底/半砖与移动后投影收敛；烟囱/梯子/窗户统一为网格构件；构件规则按房子→房间层级解析；屋顶材质区域槽；`RoomPlan.projectionCube()` 为唯一投影入口。

## 里程碑

- t925–t936：屋顶交错面、下层独立屋顶、檐源、谷底与半砖封顶规则逐步收敛到单一路径；中间试错细节只查 git。
- t917–t919：房间目录、蓝图、材料槽与 JSON 配置数据化。
- t922–t924：烟囱构件、层表 v2、构件阶段与开口规则接入。
- t909–t915：2F、下层平台/屋顶、角柱/天花板同步及屋顶规则2 成形。
- t916：门双开与门外入户地板移除。
