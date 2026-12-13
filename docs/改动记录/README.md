# 改动记录

> 状态：现行施工账 · 2026-12-14
> 只保留当前状态、未结事项、最近收口与里程碑；旧批次细节查 git 历史。
> 房间与屋顶现行规则以 `AGENTS.md`、`设计/住宅详细施工流程方案.md`、生产代码及受影响测试为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，496,502B，SHA256 `14373b73…`，`GENERATOR_VERSION 45`（2026-12-14 04:46 部署，待实机）；回滚 `.bak-v43-20261214-0354`。
- 当前源码：t952 默认墙窗层表恢复旧外观；t951 已把窗户选位迁入 `WindowPlanner` 并删除 `HouseBlockPlanner` 旧实现；尚待实机验收。
- 唯一生产路径：
  - 房间顶：`RoomPlan.ceilingPlan`（随 `withCells` 重算）→ `HouseBlockPlanner.addRoomCeilings`；无阁楼板。
  - 1F 下层屋顶：`LowerPlatformPlanner.plan` → `PlatformPlan` → `HouseBlockPlanner.twoFloors`。
  - 主屋顶：`RoofGenerator.generateRectangular` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 当前体块外凸角 − 1F 当前结构膨胀 2 格）。
  - 网格构件：`ProfiledHouseComponent` 代码选位 → `ComponentPlacement`（实际 `StoreySpan`，可选 `TOP` 向下锚点）→ `ComponentProfileRenderer`；`RoofSurfaceIndex` 合并主/下层屋面。
  - 窗户：`WindowComponent`（`AFTER_OPENINGS`）→ `WindowPlanner`（从上下文/占用快照选墙窗位）读取顶层 `RoofPlan.GableWindow`，五张层表 `window_wall_1/2/3`、`window_gable_1/2`；`HouseBlockPlanner` 不再有窗户选位/写块代码。
  - 阁楼梯子：`AtticLadderComponent`（`AFTER_OPENINGS`）→ `AtticLadderPlanner.plan` → 统一 renderer；固定梯柱、天花板开口和背墙支撑都在该路径内。
- 最近验证：14 个相关套件 138/138 通过（配置/构件渲染/窗户/梯子/烟囱/房屋集成/窗口审计/CSG/屋顶/预览等）；`PlanPreviewTest` 8 种子 72 张，规定脚本 4 种子 36 张并目视 `seed-0`/`seed-3` 的 2 格高墙窗与山墙窗；`build -x test` 通过。未跑全量测试。

## 未结事项

- C10 入户门正上方出现楼梯：近期未再出现，需种子、原点、朝向和门列坐标才能继续，见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`“观察项”。
- 讨论项：规则1（正上方 1～2 格有反方向檐时下方是否补檐）、1F 檐是否并入全局后置阶段；未获用户新指令前不推进。

## 当前批次（待实机）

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

## 最近收口（一行一条，细节查 Git 历史）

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
