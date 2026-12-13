# 改动记录

> 状态：现行施工账 · 2026-12-13
> 只保留当前状态、未结事项、最近收口与里程碑；旧批次细节查 git 历史。
> 房间与屋顶现行规则以 `AGENTS.md`、`设计/住宅详细施工流程方案.md`、生产代码及受影响测试为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，479,905B，SHA256 `a511d9eb…`，`GENERATOR_VERSION 41`（2026-12-13 23:26 部署，待实机）；回滚 `.bak-v40-20261213-2326`。
- 当前源码：t947 收口；v41 的受影响套件、预览与构建已通过，待实机。
- 唯一生产路径：
  - 房间顶：`RoomPlan.ceilingPlan`（随 `withCells` 重算）→ `HouseBlockPlanner.addRoomCeilings`；无阁楼板。
  - 1F 下层屋顶：`LowerPlatformPlanner.plan` → `PlatformPlan` → `HouseBlockPlanner.twoFloors`。
  - 主屋顶：`RoofGenerator.generateRectangular` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 当前体块外凸角 − 1F 当前结构膨胀 2 格）。
  - 阁楼梯子：`AtticLadderPlanner.plan` → `HouseBlockPlanner.addAtticLadders`（顶层天花板开洞 + `LADDER` 槽方块）。
  - 梯子局部布局：`attic_ladder` 组件（`AFTER_LADDERS`）→ `component/attic_ladder.json`（烟囱同套 anchor：FLOOR/STOREY_1/2/CEILING_1/2；缺层复制上一行；`.` 保留、非占位符可替换地板/墙/天花板）。
- 最近验证：v41 受影响 18 套件 158/158（阁楼梯子/组件、屋顶、下层平台、材质/配置、房屋集成与预览等）；`build -x test` 通过；全量测试未跑。

## 未结事项

- C10 入户门正上方出现楼梯：近期未再出现，需种子、原点、朝向和门列坐标才能继续，见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`“观察项”。
- 讨论项：规则1（正上方 1～2 格有反方向檐时下方是否补檐）、1F 檐是否并入全局后置阶段；未获用户新指令前不推进。

## 最近收口（一行一条，细节查 git 历史）

- t947 阁楼梯子组件与烟囱写法统一：新增 `ATTIC_TRIM` 槽（`plains` = `minecraft:stripped_oak_log`，27 槽）；`attic_ladder` 改用烟囱同一套 anchor（`FLOOR`/`STOREY_1`/`STOREY_2`/`CEILING_1`/`CEILING_2`），可写范围内缺层自动复制上一行；`.` 保留原方块，非占位符替换地板/墙/天花板，门/窗/屋顶/楼梯/角柱/梯子支撑受保护，梯子列与背后支撑固定；默认 profile 为去皮原木竖条 + 梯子两侧栅栏 + 天花板行 `.L.` 自动复制出阁楼上方一梯；`GENERATOR_VERSION 41`；受影响 18 套件 158/158，`build -x test` 通过，已部署，待实机。
- t946 阁楼梯子布局数据化：选位规则不动（`AtticLadderPlanner` 仍定 site）；`ComponentContext` 增加梯子 plan，新增 `AFTER_LADDERS` 阶段与 `attic_ladder` 组件（`component/attic_ladder.json` 3×3 逐层，`FLOOR`+offset，`offset`=本层高度+1 为上方一格；中心梯子列不可改、只写本房间净格 ±1 与上方一格、不覆盖结构）；`house`/`house_chimney` 引用组件；`GENERATOR_VERSION 40`；受影响 18 套件 153/153，`build -x test` 通过，已部署，待实机。
- t945 阁楼梯子：新增 `AtticLadderPlanner`（主屋顶=顶层片列表第一个/面积最大第一刀矩形，失败换其他顶层片；候选=房间净格贴墙、墙背整列实心、距片矩形边界 ≥2、与门切比雪夫距离 ≥2；种子确定，第一成功后 50% 在主片下另一房间放第二个、同层）→ `HouseBlockPlanner.addAtticLadders`（顶层天花板 1×1 开洞、`minecraft:ladder`、梯子顶格靠天花板梁或补墙块支撑）；新增 `LADDER` 槽、预览配色与图例；`GENERATOR_VERSION 39`；受影响 16 套件 147/147，`build -x test` 通过，已部署，待实机。
- t944 屋顶材质区域分区与默认深色橡木：`MaterialSlot` 新增 5 个可选区域槽并按继承源兜底，`MaterialResolver` 两阶段解析，`HouseBlockPlanner.roofState` 按区域取屋檐/屋脊/平铺/交接材质；`plains.json` 屋顶整体改深色橡木，`GENERATOR_VERSION 38`；硬编码 spruce 断言改为读 palette，新增区域槽解析与放置断言、预览深色橡木配色；受影响 13 套件 138/138，`build -x test` 通过，已部署，待实机。
- t943 收口：`HouseGeneratorTest` 的门槛/门楣白名单按 2F 楼板/天花板实心结构更新（实测 `ceiling.beam`/`corner.post.ceiling`），`HouseBlockPlannerWindowAuditTest` 的 1F 柱跨度改为两层到 `upperY`、单层到 `upperY-1`；文档按现行代码对齐护栏与未完成项，删除旧预览种子/视图记录与 T1/T3 门槛；受影响 12/12 通过，未跑全量。
- t942 文档与临时文件清理：删除已修屋顶交错面报告及 3 张证据图；BUG 报告仅留未结项、现行支撑和验证口径；施工账压回当前状态/最近收口/里程碑；旧 JAR 备份仅留当前回滚点，自定义探针与测试日志清零。文档批次未跑 Gradle/test。
- t941 1F 独立奇数屋脊端部：`LowerPlatformPlanner.gable` 按 ridgeLine/端行与实际屋脊高度，在补檐阶段把对应顶层/under `EAVE` 转为 `RIDGE_OVERHANG` 半砖；主屋顶接檐替换不变。受影响测试 102/102，`build -x test` 通过；`GENERATOR_VERSION 37`。
- t940 单宽屋脊本体接檐：任意宽度 `RIDGE` 被高 1 格、垂直脊轴的檐接触时，本体改为该檐朝向的楼梯；端部 `RIDGE_OVERHANG` 半砖不参与替换。受影响测试 101/101，`GENERATOR_VERSION 36`。
- t939 单宽屋脊端部外伸补檐：`RoofEaves.addOutside` 由单宽 `RIDGE` 直接生成 `RIDGE_OVERHANG` 半砖，under 层同规；生成端部不再当檐源或转谷底整块。受影响测试 101/101，`GENERATOR_VERSION 35`。
- t938 单宽屋脊本体与两格凸起横梁：下层屋面 foot 清理和 priority 53 重断言同时覆盖 `cells`/`underRoofs`，横梁与挂边不再压住下移檐。受影响测试 95/95，`GENERATOR_VERSION 34`。
- t937 垂直檐坡与移动后投影：下层坡面 90°/270° 冲突跟随檐朝向，面外凹口保留两层楼梯；`RoomPlan.projectionCube()` 统一角点移动后的当前立方体，删除历史 envelope 与 `envelopeBounds()`。受影响测试 128/128，`GENERATOR_VERSION 33`。

## 里程碑

- t925–t936：屋顶交错面、下层独立屋顶、檐源、谷底与半砖封顶规则逐步收敛到单一路径；中间试错细节只查 git。
- t917–t919：房间目录、蓝图、材料槽与 JSON 配置数据化。
- t922–t924：烟囱构件、层表 v2、构件阶段与开口规则接入。
- t909–t915：2F、下层平台/屋顶、角柱/天花板同步及屋顶规则2 成形。
- t916：门双开与门外入户地板移除。
