# 改动记录

> 状态：现行施工账 · 2026-12-14
> 只保留当前状态、未结事项、最近收口与里程碑；旧批次细节查 git 历史。
> 房间与屋顶现行规则以 `AGENTS.md`、`设计/住宅详细施工流程方案.md`、生产代码及受影响测试为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，613,154B，SHA256 `f7a19eac…`，`GENERATOR_VERSION 50`（2026-12-14 21:14 部署，待实机）；回滚 `.bak-v49-20261214-2031`。
- 当前源码：t955–t959 文件夹式风格包、内联房间尺寸/房间结构/2F 上房与支撑、可配置布局/角点、特殊房间模板（楼梯间）、构件 token 显式方块状态；t960 门/楼梯间改为统一构件层表（详见当前批次）。
- Git：本地提交 t955–t960（HEAD 见 git log）；origin 仍停留在旧提交，推送待网络恢复。
- 唯一生产路径：
  - 房间顶：`RoomPlan.ceilingPlan`（随 `withCells` 重算）→ `HouseBlockPlanner.addRoomCeilings`；无阁楼板。
  - 1F 下层屋顶：`LowerPlatformPlanner.plan` → `PlatformPlan` → `HouseBlockPlanner.twoFloors`。
  - 主屋顶：`RoofCatalog.generate(RoofConfig, RoofRequest)`（`default` → `RoofGenerator.generateRectangular`）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 当前体块外凸角 − 1F 当前结构膨胀 2 格）。
  - 网格构件：`ProfiledHouseComponent` 代码选位 → `ComponentPlacement`（实际 `StoreySpan`，可选 `TOP` 向下锚点）→ `ComponentProfileRenderer`；`RoofSurfaceIndex` 合并主/下层屋面。
  - 配置：`BuildingConfig` typed 房间身份（`id`、`configRoomId`/`copyIndex`）、`RoofConfig`、`ComponentRule`/`CountSpec`；`ComponentRuleResolver` 按房子默认→房子楼层→房间规则→房间楼层解析。
  - 窗户：`WindowComponent`（`AFTER_OPENINGS`）→ `WindowPlanner`（按实际房间/楼层规则选位）+ `RoofPlan.GableWindow`（roof 的 `GableWindowRule` 动态高度）；五张层表外观不变。
  - 阁楼梯子：房子规则顶层 chance/count/`secondChance`，房间规则过滤候选；`AtticLadderComponent` → `AtticLadderPlanner.plan` → 统一 renderer。
  - 门：`DoorVariantPlanner` 只选单/双叶 → `DoorSite`；`DoorComponent`（`doors`）用四张 3×3/4×3 层表写门方块，`DOOR` token 的 facing 由 placement 推导；双门不合法回退单门。
  - 楼梯间：`BuildingConfig.specialRooms` + `StylePack.specialRooms` → `SpecialRoomPlan` → `SpecialRoomHandler` 选位/保留 → `StairRoomComponent`（`stair_rooms`）用 11×4/5×7/7×7 表逐层写墙圈与梯级；模板不再有 `walls`。
  - 配置/风格：`styles/<id>/` 文件夹包由 `StylePackRegistry` 注册，building 内联尺寸/结构/布局/支撑/特殊房间/门权重。
- 最近验证：`plan`/`config`/`style` 333 用例通过，`csg`/`world`/`command`/`seed`/`geom`、`PlanPreviewTest` 均通过；规定脚本 4 种子 36 张并目视 iso/cutaway/屋顶；`build -x test` 通过。未跑全量测试。

## 未结事项

- C10 入户门正上方出现楼梯：近期未再出现，需种子、原点、朝向和门列坐标才能继续，见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`“观察项”。
- 讨论项：规则1（正上方 1～2 格有反方向檐时下方是否补檐）、1F 檐是否并入全局后置阶段；未获用户新指令前不推进。

## 当前批次（待实机）

## 2026-12-14 · t960 门/楼梯间统一为构件层表

- 要改什么：
  - `ComponentProfile` 新增 `DOOR` token；`DOOR` 只能配 `slot`/`half(LOWER/UPPER)`/`hinge(LEFT/RIGHT)`/`waterlogged`/`properties`，`facing` 由 placement 推导；`ComponentProfileRenderer` 写门方块并统一旋转 `facing`/`axis` 等方向状态。
  - 新增四张门层表 `entry_door_single/double`（宽 3/4）、`room_door_single/double`（宽 3/4），深度 3、墙平面为中间行；新增 `DoorSite`（单/双叶、右/左叶列、owner），`DoorComponent`（`doors`，`AFTER_OPENINGS`）负责全部门方块写入；删除固定 `addGroundDoors`/`addUpperDoors` 写字路径和 `styles/plains/doors/`、`pack.json doors`、`parseDoorProfile`。
  - 新增 `StairRoomComponent`（`stair_rooms`，`BEFORE_OPENINGS`）和 `components/stair_rooms.json`：宽 11/5/7 分别是直梯/顺时针旋梯/逆时针旋梯，深度 4/7/7；同一张表逐层写墙圈、直梯踏步与反填、旋梯半砖和中心柱，`offset 5` 是 2F 地板行的收口。删除 `HouseBlockPlanner.addStairs`、`addStairs` 的固定梯级写入，以及 `SpecialRoomTemplate.walls`/`WallSection`/`SpecialRoomPlan.wallSlots` 与 `GroundFloorPlanner` 的墙覆盖写入。
  - `house`/`house_chimney` 的 `components` 增加 `stair_rooms`、`doors`（均排在 `windows` 前）；`GENERATOR_VERSION 50`。
- 影响面：配置加载/风格包、门与楼梯间方块层、组件渲染器、房屋集成；配置指南与说明文档。
- 状态：已完成（待实机）
- 结果：`plan` 全套通过（`StairStatePlanTest` 改为按 `component.stair_rooms` + 方块状态断言，直梯踏步/反填、旋梯半砖/中心柱均逐层来自层表）；`config`/`style` 通过；新增 `StairRoomComponentTest`、`DoorComponentTest`；`build -x test` 通过；部署 613,154B SHA `f7a19eac…`，回滚 `.bak-v49-20261214-2031`；未跑全量测试。

## 2026-12-14 · t959 构件 token 显式方块状态

- 要改什么：构件层表 token 从“材质槽/固定楼梯组合”扩展为可写完整状态：`kind=STAIR` 可写 `facing`（构件坐标）、`half=TOP/BOTTOM`、`shape`、`waterlogged`，`kind=SLAB` 可写 `half=TOP/BOTTOM`、`waterlogged`，`kind=MATERIAL` 可写任意 `properties`；保留字符串 token 与方向符号兼容；renderer 按状态写 `BlockSpec`，不再只依赖默认 `BlockSpec.stair/slab`；补配置解析/渲染/含水/台阶上下测试与配置说明。
- 影响面：构件层表 schema、`ComponentProfileRenderer`、构件资源、配置文档；受影响构件/窗户/梯子/烟囱/房屋集成测试。
- 状态：已完成（待实机）
- 结果：`ConfigLoaderTest` 新增对象 token 解析/校验，`ComponentProfileRendererTest` 新增显式楼梯上下/半砖上下/含水/形状断言；`plan`/`config`/`style` 套件通过；`build -x test` 通过；`GENERATOR_VERSION 49`，已部署 607,655B SHA `8e63136b…`，回滚 `.bak-v48-20261214-1459`。

## 2026-12-14 · t955 风格包、内联房间与 2F 上房/支撑

- 要改什么：
  - 批次 A：`styles/<id>/` 文件夹包（`pack.json` + `material.json` + `components/` + `room_structures/` + `special_rooms/`）；`StylePack`/`LoadedStylePack`/`StylePackRegistry`，`PlainsStyleProfile` 委托包，`StyleRegistry`/`BuildTarget` 改返回 `StylePack`；`ComponentContext` 通过 `StylePack` 取构件层表。
  - 批次 B：`RoomDimensionsConfig` 按 `SMALL`/`MEDIUM` 提供 width/depth 与可选 `minWidth`/`minDepth`；`RoomCount`/`OptionalRoom` 内联 `dimensions`/`roomStructure`；`RoomProgramPolicy` 只从 building 生成 `RoomSpec`；2F 自由房来自 `rooms.upperRequired`/`upperOptional`，不再查 `RoomCatalog`；`OverhangSupport.reach/braces` 改读 `rules.upperSupport`；`RoomStructureProfile` 的角柱/天花板/横梁/挂边/填板开关与材料槽接入 `HouseBlockPlanner`。
- 影响面：配置加载、风格注册、房间程序、2F 上房、外挑支撑、角柱/天花板、构件材质来源、房屋集成/预览。
- 状态：已完成（批次 A/B；待实机）
- 结果：`ConfigLoaderTest`、`RoomProgramPolicyTest`、`BuildingBlueprintTest`、`HouseGeneratorTest`、`HouseBlockPlannerTest`、`UpperFloorPlannerTest`、`WindowComponentTest`、`StylePackTest`、`MaterialResolverTest` 通过；`build -x test` 通过；提交 `8d4a548`；后续 C/D/E/F 已在本批补齐。

## 2026-12-14 · t956 布局与角点配置

- 要改什么：新增 `LayoutConfig`（`roomOrder.sequence/chance`、有序 `passes`、`candidateScan.mode/headChoices`、`entranceSkew.chance/relaxFromAttempt`、`cornerAlignment.extension/includeMiddle`、`finalAlign.maxPasses/step`、`weldGaps.maxPasses/step`），作为 `building.rules.layout` 严格解析；`GroundFloorPlanner` 通过 `LayoutConfig` 选择 needed room 顺序、可选 pass 开关、候选头部数量、Skew 概率/放宽 attempt、角点偏移扩展、finalAlign/weldGaps 参数；全部默认值复现 B1 行为，硬校验不变。
- 影响面：building 配置、地面层布局、房屋集成。
- 状态：已完成
- 结果：`ConfigLoaderTest` 新增 layout typed/default 断言通过；`HouseGeneratorTest`、`HouseBlockPlannerTest`、`GroundFloorPlanTest`、`AuditTest` 通过；`build -x test` 通过；提交 `fcdaa61`。

## 2026-12-14 · t950 窗户改为统一构件（五种层表 + 天花板向下锚点）

- 要改什么：
  - `ComponentProfile`/`ConfigLoader`：宽度放宽为 3..15 任意宽度；section 新增 `"from": "TOP"`，`TOP` 的 offset 从本层最高可用格向下数（0=天花板下方一格），只用于 `STOREY_1/2`，楼层缺行仍按 Y 向下复制；`from` 缺省 `FLOOR`。
  - `ComponentProfileRenderer`：实现 `TOP` 行映射；`GLASS_PANE` 材质 token 自动写沿墙面 tangent 连接、垂直墙面断开、`waterlogged=false`；新增 `replaceRoofFill` 权限（仅梯级窗替换山墙 `roof` 填充，深度墙行，不穿透屋面）。
  - `HouseBlockPlanner.addWindows`：只做选位并产出 `WindowSite`，不再写 `GLASS_PANE`；墙窗按玻璃宽 3→2→1 顺序匹配构件宽 5/4/3，组件左右各留一列墙；山墙窗继续由 `RoofGenerator`/`RoofPlan.GableWindow` 选位，`addRoofPlan` 不再写玻璃板。
  - 新增 `WindowComponent`（唯一注册 id `windows`，`AFTER_OPENINGS`）读取 `WindowSite` 与顶层 `RoofPlan.windows()`，五张层表：墙窗 3×3/4×3/5×3（玻璃宽 1/2/3）、山墙窗 3×3/4×3（玻璃宽 1/2），墙在深度中间行；墙窗 1F/2F 共用同一组 section（可再分开写）。
  - 删除 `WindowSillComponent`、`WindowSillTest`、`PlacedWindowRun`、`ComponentContext` 窗列字段、配置/文档中的 `window_sill`，窗只留统一构件一条生产路径。
  - `house`/`house_chimney` 配置注册 `windows`（排在 `attic_ladder` 前）；`GENERATOR_VERSION 44`。
- 影响面：窗审计/房屋集成/配置加载/构件渲染器/烟囱与梯子避让；受影响套件 + `PlanPreviewTest` + `build -x test`。
- 状态：已完成（待实机）
- 结果：14 个相关套件 137/137 通过；`PlanPreviewTest` 8 种子 72 张，规定脚本 4 种子 36 张并目视窗与山墙窗；`build -x test` 通过；`GENERATOR_VERSION 44`，已部署 491,401B SHA `e53bd93b…`，回滚 `.bak-v43-20261214-0354`；全量测试未跑；待实机验收。

## 2026-12-14 · t951 窗户选位迁入 WindowPlanner，删除旧实现

- 要改什么：删除 `HouseBlockPlanner` 里的 `addWindowSites`、`chooseWindow`、`WindowSegment`/`WindowPlacement`、`windowWall`、`roofCoveredWallColumns`、`outsideSide`、`minDoorDistance`、`stairCells`、`doorColumnKeys` 及 `WindowSite` 列表；新增 `WindowPlanner`，从 `ComponentContext` + `ComponentWorld` 读取外壳、门/通道、角柱、楼梯保护区、下层屋面与构件占用，产出 `WindowSite`。`ComponentContext` 用 `lowerRoof` 替代 `windowSites`。`from` 仍为 section 级，底部 `FLOOR`（缺省），同一 profile 可混用 `FLOOR`/`TOP`。
- 影响面：窗户/房屋集成/审计/梯子/烟囱/配置/渲染器/预览；`ComponentContext` 构造器。
- 状态：已完成（待实机）
- 结果：迁移时受影响 14 套件 138/138 通过（新增 `floorAndTopSectionsCanBeMixedInOneProfile`）；`PlanPreviewTest` 与迁移前 72 张 PNG 逐字节一致；随后 t952 改默认层表，最终输出以 t952 为准。

## 2026-12-14 · t952 默认墙窗层表恢复旧外观

- 要改什么：`window_wall_1/2/3` 的默认 section 改为“`FLOOR offset=2` 放玻璃 + `TOP offset=0` 全占位（`. `）”；中间行按地板 +2 行向上复制，因此窗顶上一格是墙，玻璃高 2 格（层高 5 时），与旧窗外观一致。`GENERATOR_VERSION 45`。
- 影响面：窗户默认外观、窗口审计/房屋集成/预览；层表设计能力不变（`from` 仍是 section 级，可混用）。
- 状态：已完成（待实机）
- 结果：14 个相关套件 138/138 通过；`PlanPreviewTest` 72 张、脚本 4 种子 36 张，目视 `seed-0`/`seed-3` 墙窗为 2 格高且窗顶上方留墙；`build -x test` 通过；已部署 496,502B SHA `14373b73…`，回滚 `.bak-v43-20261214-0354`；全量测试未跑；待实机验收。

## 2026-12-14 · t954 房子/房间组件与屋顶配置

- 要改什么：
  - 批次 A：`BuildingConfig` 改为 `RoofConfig`（kind + `GableWindowRule`）与 `Map<String,ComponentRule>`；新增 `ComponentRule`/`CountSpec`/`GableWindowRule`；房间条目带稳定 `id`，可选房 `weight` 改名 `chance`；`ConfigLoader` 严格解析 typed 规则、count 简写/区间、storeys、组件专属参数、roof gable 规则；旧 `roof` 字符串/`weight`/扁平参数报错。
  - 批次 B：`BuildingBlueprint`/`RoomRequest`/`RoomPlan` 保留 `configRoomId + copyIndex`；1F 从 RoomRequest 写入，2F 一对一房间继承源身份、自由房回退房子默认；新增 `ComponentRuleResolver`（房子默认→房子楼层→房间规则→房间楼层，同粒度整体替换，`enabled=false` 阻断继承）。
  - 批次 C：`HouseGenerator` 按配置并集激活组件；`ChimneyComponent` 读房间规则 chance/count；`AtticLadderComponent` 读顶层 chance/count/`secondChance`，房间规则过滤候选，`count.max` 为总量上限。
  - 批次 D：`WindowPlanner` 改为按实际房间+楼层 chance/count/宽度优先级选位，房子默认被每房间继承，房间同层覆盖，`storeyLimit`/`fallbackOne` 来自规则；无 2F 时不执行 2F 规则。
  - 批次 E：新增 `RoofCatalog`（kind→实现，当前只注册 `default`）；`RoofGenerator` 接收 `GableWindowRule`，山墙窗按 enabled/chance/count/widthPriority/maxTotal 选位，`height=AUTO` 用真实 GableFill 可用行，`RoofPlan.GableWindow.height` 动态并传给 `WindowComponent`；保留用户 `window_gable_1/2` 的 `TOP offset=1/2`。
  - 批次 F：迁移 `house`/`house_chimney` 默认配置、AGENTS/设计/配置/构件文档；`GENERATOR_VERSION 47`。
- 影响面：配置加载、房间程序、四类组件、屋顶/山墙、房屋集成、预览。
- 状态：已完成（待实机）
- 结果：18 个相关套件 162/162 通过（新增 `ComponentRuleResolverTest`、`WindowPolicyTest`，更新配置/蓝图/房间身份/组件/屋顶测试）；`PlanPreviewTest` 72 张、脚本 4 种子 36 张，目视窗户与山墙窗；`build -x test` 通过；已部署 516,937B SHA `cf3df931…`，回滚 `.bak-v45-20261214-0943`；全量测试未跑；待实机验收。

## 2026-12-14 · t957 批次 D：特殊房间模板与楼梯间模板化

- 要改什么：
  - 配置层：`SpecialRoomTemplate` 增加固定 `storeys=[1]`、平面侧枚举（`join.side=BOTTOM` = 平面网格最后一行）与 typed 墙面 section；`BuildingConfig` 增加 `specialRooms`（规则 id → template/chance/count，chance 0..100、count 1..8）；`ConfigLoader` 严格解析，未知模板/跨包引用在 `loadBundle` 阶段拒绝；`styles/plains/special_rooms/` 增加 `stair_room_spiral.json`（3x5），`stair_room.json` 保持直梯 9x2；`pack.json` 与 `house*.json` 的 `specialRooms` 接线。
  - 计划层：新增 `SpecialRoomPlan`/`SpecialRoomHandler`；`GroundFloorPlanner` 的硬编码 `stair_room` 迁移为模板驱动（按实际 `StairKind` 选模板变体，模板矩形必须通过 `StairReservation` 实际尺寸校验）；固定 1F、BOTTOM 拼接只开接触段、未拼接底边仍放墙、`joinable=false` 全边普通墙、`mergeIntoHost` 保持 LIVING annex 语义；多层失败沿用重试/降单层链。
  - 墙面覆盖：`GroundFloorPlan.wallOverrides`（plan 阶段计算）→ `ShellBuilder` → `BuildingShell.wallSlots` → `HouseBlockPlanner.addWalls` 按槽写块；非 NONE section token 覆盖模板 `defaultSlot` 默认墙，NONE 保留。
  - 下游读取：`GroundFloorPlan.stairRoom()` 由 reservation 推导；CSG 角柱、LowerPlatform、HouseBlockPlanner 楼梯包络改读实际 reservation/房间，不再按房间名。
- 影响面：配置加载/风格包、地面层布局、外壳、1F/2F 楼梯、CSG/LowerPlatform、房屋集成；受影响套件 + `build -x test`。
- 状态：已完成（D 批；待实机）
- 结果：新增 `SpecialRoomPlanTest` 9/9；`plan`/`config`/`style` 合跑 333/333 通过（含 D/E 接线后的 `HouseBlockPlannerTest`）；`build -x test` 通过；已在 HEAD 批次提交。
- 交错文件：E 批留下的 `DoorProfile`/`DoorVariantPlanner`/`styles/plains/doors/`/`pack.json doors`/`BuildingConfig.DoorRules`/`LoadedStylePack.doors`/`house*.json doors` 在工作树中，`compileJava` 已通过；D 未回退它们。

## 2026-12-14 · t958 批次 E：四种门结构件

- 要改什么：新增 `DoorProfile`（`entry_door_single`/`entry_door_double`/`room_door_single`/`room_door_double`，ENTRY/ROOM 用途与 1/2 叶校验）与 `DoorVariantPlanner`；building `doors.entry/room` 权重列表，默认 20/80、75/25；`styles/plains/doors/` 四份资源与 `pack.json` doors 列表；双门第二叶校验同墙同侧、门洞/角柱/保护区/楼梯井/外墙性质，失败回退合法单门；第二叶先于窗等开口预留；坐标/facing/hinge 经 Orientation 转换，种子确定。
- 影响面：门图/门写块、上房门、窗户避让、配置加载、风格包。
- 状态：已完成（待实机）
- 结果：`DoorVariantPlannerTest` 13 项、`DoorPlannerTest`、`HouseBlockPlannerTest`、`HouseGeneratorTest`、配置/风格套件均通过；`plan`/`config`/`style` 333/333；`build -x test` 通过；已在 HEAD 批次提交。

## 最近收口（一行一条，细节查 Git 历史）

- t953 非占位符始终替换：删除 renderer 的 owner/材料/结构白名单、固定梯柱隐藏写入与 `replaceStructuralShell`/`replaceRoofFill` 权限；非 NONE 使用 `max(COMPONENT_PRIORITY, 原优先级+1)` 覆盖任意已有格，NONE 保留；`profileVariant` 仅选层表/owner；烟囱高优先级选位拦截移除，山墙窗两行玻璃改为合法 `TOP 0/1`，CSG/审计只把玻璃当窗口。14 套件 149/149，预览与 `build -x test` 通过；`GENERATOR_VERSION 46`，已部署，待实机。
- t949 烟囱穿透天花板：`ComponentPlacement.replaceStructuralShell` 由烟囱显式开启，允许替换双层 1F 天花板行的 `roof.lower` 与四邻 `support.beam`，其他组件/梯子默认禁止；新增单层、双层及多种子烟道中心/四邻最终获胜方块断言。11 套件 95/95，预览与 `build -x test` 通过；`GENERATOR_VERSION 43`，已部署，待实机。
- t948 统一网格构件：`ComponentProfile` v3 使用 `anchors`，实际层高由 `StoreySpan` 决定并在同层复制缺行；`ComponentProfileRenderer` 统一 token/方向/占用/屋面写入，`RoofSurfaceIndex` 支持逐列与 footprint 最高两种高度；烟囱和梯子共用该路径，旧 `AFTER_LADDERS`、`HouseBlockPlanner.addAtticLadders` 与旧 FLOOR/CEILING 锚点删除，旧设计中的未实现/待实施记录同步清掉；`GENERATOR_VERSION 42`；11 套件 94/94，预览与 `build -x test` 通过，已部署，待实机。
- t947 阁楼梯子组件与烟囱写法统一：新增 `ATTIC_TRIM` 槽（`plains` = `minecraft:stripped_oak_log`，27 槽）；`attic_ladder` 改用烟囱同一套 anchor（`FLOOR`/`STOREY_1`/`STOREY_2`/`CEILING_1`/`CEILING_2`），可写范围内缺层自动复制上一行；`.` 保留原方块，非占位符替换地板/墙/天花板，门/窗/屋顶/楼梯/角柱/梯子支撑受保护，梯子列与背后支撑固定；默认 profile 为去皮原木竖条 + 梯子两侧栅栏 + 天花板行 `.L.` 自动复制出阁楼上方一梯；`GENERATOR_VERSION 41`；受影响 18 套件 158/158，`build -x test` 通过，已部署，待实机。
- t946 阁楼梯子布局数据化：选位规则不动（`AtticLadderPlanner` 仍定 site）；`ComponentContext` 增加梯子 plan，新增 `AFTER_LADDERS` 阶段与 `attic_ladder` 组件（`component/attic_ladder.json` 3×3 逐层，`FLOOR`+offset，`offset`=本层高度+1 为上方一格；中心梯子列不可改、只写本房间净格 ±1 与上方一格、不覆盖结构）；`house`/`house_chimney` 引用组件；`GENERATOR_VERSION 40`；受影响 18 套件 153/153，`build -x test` 通过，已部署，待实机。
- t945 阁楼梯子：新增 `AtticLadderPlanner`（主屋顶=顶层片列表第一个/面积最大第一刀矩形，失败换其他顶层片；候选=房间净格贴墙、墙背整列实心、距片矩形边界 ≥2、与门切比雪夫距离 ≥2；种子确定，第一成功后 50% 在主片下另一房间放第二个、同层）→ `HouseBlockPlanner.addAtticLadders`（顶层天花板 1×1 开洞、`minecraft:ladder`、梯子顶格靠天花板梁或补墙块支撑）；新增 `LADDER` 槽、预览配色与图例；`GENERATOR_VERSION 39`；受影响 16 套件 147/147，`build -x test` 通过，已部署，待实机。
- t944 屋顶材质区域分区与默认深色橡木：`MaterialSlot` 新增 5 个可选区域槽并按继承源兜底，`MaterialResolver` 两阶段解析，`HouseBlockPlanner.roofState` 按区域取屋檐/屋脊/平铺/交接材质；`plains.json` 屋顶整体改深色橡木，`GENERATOR_VERSION 38`；硬编码 spruce 断言改为读 palette，新增区域槽解析与放置断言、预览深色橡木配色；受影响 13 套件 138/138，`build -x test` 通过，已部署，待实机。
- t943 收口：`HouseGeneratorTest` 的门槛/门楣白名单按 2F 楼板/天花板实心结构更新（实测 `ceiling.beam`/`corner.post.ceiling`），`HouseBlockPlannerWindowAuditTest` 的 1F 柱跨度改为两层到 `upperY`、单层到 `upperY-1`；文档按现行代码对齐护栏与未完成项，删除旧预览种子/视图记录与 T1/T3 门槛；受影响 12/12 通过，未跑全量。
- t942 文档与临时文件清理：删除已修屋顶交错面报告及 3 张证据图；BUG 报告仅留未结项、现行支撑和验证口径；施工账压回当前状态/最近收口/里程碑；旧 JAR 备份仅留当前回滚点，自定义探针与测试日志清零。文档批次未跑 Gradle/test。
- t941 1F 独立奇数屋脊端部：`LowerPlatformPlanner.gable` 按 ridgeLine/端行与实际屋脊高度，在补檐阶段把对应顶层/under `EAVE` 转为 `RIDGE_OVERHANG` 半砖；主屋顶接檐替换不变。受影响测试 102/102，`build -x test` 通过；`GENERATOR_VERSION 37`。
- t940 单宽屋脊本体接檐：任意宽度 `RIDGE` 被高 1 格、垂直脊轴的檐接触时，本体改为该檐朝向的楼梯；端部 `RIDGE_OVERHANG` 半砖不参与替换。受影响测试 101/101，`GENERATOR_VERSION 36`。
- t939 单宽屋脊端部外伸补檐：`RoofEaves.addOutside` 由单宽 `RIDGE` 直接生成 `RIDGE_OVERHANG` 下半砖，under 层同规；生成端部不再当檐源或转谷底整块。受影响测试 101/101，`GENERATOR_VERSION 35`。
- t938 单宽屋脊本体与两格凸起横梁：下层屋面 foot 清理和 priority 53 重断言同时覆盖 `cells`/`underRoofs`，横梁与挂边不再压住下移檐。受影响测试 95/95，`GENERATOR_VERSION 34`。
- t937 垂直檐坡与移动后投影：下层坡面 90°/270° 冲突跟随檐朝向，面外凹口保留两层楼梯；`RoomPlan.projectionCube()` 统一角点移动后的当前立方体，删除历史 envelope 与 `envelopeBounds()`。受影响测试 128/128，`GENERATOR_VERSION 33`。

## 里程碑

- t925–t936：屋顶交错面、下层独立屋顶、檐源、谷底与半砖封顶规则逐步收敛到单一路径；中间试错细节只查 git。
- t917–t919：房间目录、蓝图、材料槽与 JSON 配置数据化。
- t922–t924：烟囱构件、层表 v2、构件阶段与开口规则接入。
- t909–t915：2F、下层平台/屋顶、角柱/天花板同步及屋顶规则2 成形。
- t916：门双开与门外入户地板移除。
