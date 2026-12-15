# 建筑生成 MOD 开发工作区

## 当前范围

- 目标是 Minecraft 1.21.1 + NeoForge 的程序化地表住宅 MOD。
- 当前只设计住宅，不参考其他建筑类型；详细施工流程见 `设计/住宅详细施工流程方案.md`。
- 当前已实现：命令、种子/复现、B1 户型、A2 净空间事务、外壳、门图与 `Passage`、真实直/旋梯、二层基础（t909：客厅/楼梯间/走廊 1:1、其他房间自由放置）、窗、顶层坡屋顶、2F 受支撑悬挑、露台/deck 与正式下层坡屋顶、露台外沿护栏、阁楼梯子、五种窗户结构件（`windows`）、老虎窗结构件（`dormer`）、文件夹式 `StylePack`、building 内联房间尺寸/房间结构/2F 上房与支撑规则、可配置布局顺序与角点、特殊房间模板（仅决定楼梯间位置/尺寸）、楼梯间层表 `stair_rooms`（墙+梯级）、四种门层表（entry/room × single/double，3×3/4×3，building 权重）。建筑配置已承载房间身份、必选/可选房间、房间与楼层级组件规则、屋顶 kind 与山墙窗规则、`rules.layout`/`rules.upperSupport`、`specialRooms` 与 `doors`。目标仍是小型/中型、1～3 层中世纪住宅，常见 1～2 层；三层当前降级为两层或一层。
- 墙/外壳只有一条生产路径：`RoomPlan`/`FloorPlan` → `CsgShellPlan.wallColumns` → `ShellBuilder.wallCells` → `HouseBlockPlanner`。旧 `structural - floor - shaft` 墙公式、按包围盒反推角柱和旧测试路径已删除，不留第二套实现或回退开关。
- 屋顶只有一条生产路径：`RoofCatalog.generate(RoofConfig, RoofRequest)`（当前 `default` → `RoofGenerator.generateRectangular`：外轮廓 + 阁楼洞 + 墙顶）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。`RoofConfig.kind` 只能取 `RoofCatalog` 已注册实现；旧 `generate(CellSet,int)`、`lowerRectPlan(BuildingDomains,...)`、`apron` 与旧测试路径已删除，不留第二套实现或回退开关。
- 2F 的 1F 露天平台只有一条生产路径：`LowerPlatformPlanner.plan`（`W1/W2/O`）→ `PlatformPlan` → `HouseBlockPlanner.twoFloors`。旧 `outdoorArea`/`terrace`/`balcony`/`lowerRectPlan`、`BuildingDomains` 的 deck/weather 语义与旧测试已删除。
- 阁楼梯子只有一条生产路径：`AtticLadderComponent`（`AFTER_OPENINGS`）→ 房子/房间/楼层规则解析（顶层一次 chance，`count.max` 为总量上限，`secondChance` 为第二把概率，房间规则只过滤候选房间）→ `AtticLadderPlanner.plan`（顶层主屋顶 = 顶层屋顶片列表第一个、面积最大的第一刀矩形；失败再换其他顶层片；候选 = 房间净格贴墙、墙背整列实心、距该片矩形边界 ≥2、与门切比雪夫距离 ≥2；种子确定，第一个成功后按 `secondChance` 在主片下另一房间放第二个）→ `ComponentProfileRenderer`（梯柱、天花板开口、背墙与局部 3×3 结构全部由层表 token 写入，没有隐藏固定梯柱）。只有 NONE 保留原格，其他 token 默认对任何结构都替换（`replaceModes` 2 例外）；`LADDER` token 在背侧为空时补支撑，`ATTIC_TRIM` 槽=去皮橡木原木。
- S1（CSG 接管墙/外壳）已完成；S2/S3 未做且不默认推进。2F 口径（t909 已实现并实机确认）：客厅/楼梯间/走廊与 1F 一一对应，其他房间自由生成、不受 1F 投影范围限制，支撑随 2F 生成追加。露台/deck 与正式下层坡屋顶已进入生产路径。
- 投影口径（2026-12-13 用户修订，硬）：投影 = 房间角点移动后的**当前外接矩形立方体**，即当前净格外接矩形 `expand(1)` 的整块矩形，四角完整；唯一入口是 `RoomPlan.projectionCube()`。`withCells` 同步重算投影、角柱与天花板，不保留创建或移动前的包络。净格为 L/T 时仍取其当前外接矩形，不直接把 L/T 净格当投影；禁止用 `envelopeCells()` 的 4 邻膨胀（缺四角 = 十字），也不得在 `projectionCube()` 上再 `expand(1)` 当投影。主屋顶、1F/2F 屋面与平台使用该立方体；天花板和角柱分别使用同一当前净格及其角点；2F 后加支撑柱继续读同一批当前房间生成的结构格，以判断墙/结构实际位置，不读任何历史包络。矩形并集切分与屋顶朝向分类不变。
- 当前确认口径：楼梯只并 `LIVING`，楼梯间是模板化 annex、不成为独立门图节点/圈层；入户门在客厅提交时提前固定；房间拼接与角柱维持现状；顶层檐口 1 格。屋顶按 `RoofGenerator`/`LowerPlatformPlanner` 的现行代码与受影响测试核对/修复；t855 已实机通过，未逐格覆盖全部种子，新问题按算法层另开。
- 生成命令：`/buildgen generate <building> [style] [seed]`；`building` 是建筑配置 id（当前 `house`、`house_chimney`），`style` 可选覆盖材料包，`seed` 可选。category 是建筑配置属性，不再作为命令参数。
- 房间类型与尺寸只有一份数据源：building 配置内联的 `rooms.required/optional/upperRequired/upperOptional`（`RoomDimensionsConfig`）；生成程序（楼层/尺寸权重、必选/可选房间规则）由 `BuildingBlueprint` 定义、`BuildingBlueprintRegistry` 按类别映射（`residential` → `house`）。每个 required/optional 房间条目有稳定 `id`，运行时 `RoomRequest`/`RoomPlan` 保留 `configRoomId + copyIndex`；同类型不同条目、同一条目多副本不再按 RoomType 合并，2F 一一对应房间继承 1F 身份、2F 自由房间来自 building 的 upper 列表。`RoomCatalog` 仅作旧测试/兼容表面保留，生产尺寸不读它；新增房间=building 加条目，新增功能建筑=注册蓝图+类别映射，不改生成器分支。
- 配置只有一条加载路径：`ConfigLoader` 严格解析 `/buildgen/configs/{styles,building,content}`；`styles/<id>/` 文件夹组成 `StylePack`（`pack.json` + `material.json` + `components/` + `room_structures/` + `special_rooms/`），building 配置使用 typed 结构：`RoofConfig`（kind + `GableWindowRule`）、`components` 为 id→`ComponentRule`（enabled/chance/`CountSpec`/`storeys`/组件专属 `widthPriority`、`storeyLimit`、`fallbackOne`、`secondChance`），房间条目必需稳定 `id` 并可有自己的 `components`。未知字段/槽/引用、跨包引用、非法 chance/count/storey/height、未知 roof kind 在加载期报错；building 另有内联 `dimensions`/`roomStructure`、`rules.upperSupport`/`rules.layout`、`specialRooms`、`doors` 权重；旧 `roof` 字符串、`weight` 与扁平组件参数不再接受。默认样板数值与 JSON 一致。构件层表顶层可选 `wallLine`（0=网格第0行贴墙/墙在网格外，1=第0行是墙，2=第1行是墙；阁楼梯子=1，烟囱、四张门表、五张窗表=2；楼梯间/老虎窗不声明）与 `replaceModes`（token 字符→1 全部替换或 2 仅填计划空位且世界目标必须为原版可替换方块；`.`/`~`不可配置）；现有墙贴附组件通过 `ComponentPlacement.atWall` 从真实墙格计算 anchor。
- 材料只有一条解析路径：`StylePack.materials()`（`MaterialRules` 槽规则）→ `MaterialResolver`（固定 → 自定义 tag → 原版 tag → 原版保底，按种子确定并记录来源）→ `MaterialPalette` 快照。`MaterialSlot` 是风格与方块层的唯一契约；生成器不得写死方块 id。屋顶材质分整体槽（`ROOF_SURFACE`/`ROOF_STAIRS`/`ROOF_SLAB`）与可选区域槽（屋檐 `ROOF_EAVE_STAIRS`、屋脊 `ROOF_RIDGE_STAIRS`/`ROOF_RIDGE_SLAB`、平铺 `ROOF_FLAT_SLAB`、交接 `ROOF_SEAM_BLOCK`），区域槽缺省继承整体槽、显式配置只覆盖对应区域；默认 `plains` 屋顶为深色橡木。`plains` 是默认样板（`prototype()`，全 pinned），不参与群系样式选择；`StyleRegistry.biomeStyles()` 目前为空。CSG 与住宅算法不得写死 `plains`，新增样式不复制生成器。
- 构件只有一条接入路径：`HouseComponents` 注册实现（当前 `windows`、`doors`、`stair_rooms`、`chimney`、`attic_ladder`、`dormer`），`BuildingConfig.components` 只能引用注册 id；构件从 `ComponentContext` 读已提交计划/外壳、`ComponentWorld`、顶层 `RoofPlan`、`RoofSurfaceIndex` 与 `BuildingConfig`，不改房间平面与屋顶几何。网格构件统一走 `ProfiledHouseComponent`（代码选位）→ `ComponentPlacement` → `ComponentProfileRenderer`；已选格没有 owner、方块 id、材料或结构白名单；只有 NONE 保留，其他 token 默认（replaceMode 1）对墙、地板、天花板、横木、门窗、屋面、其他组件及未知 owner 一律替换，优先级自动取 `max(COMPONENT_PRIORITY, 原优先级+1)`；`replaceModes` 中值为 2 的 token 只填计划空位且不覆盖任何已有计划方块（含显式 AIR），世界放置时仅替换原版可替换方块，多个模式 2 竞争同一空位先写入者占用。`profileVariant` 只选择层表/诊断 owner，不是替换权限。token 值可写字符串或显式状态对象：`STAIR` 可写 `facing`/`half(TOP/BOTTOM)`/`shape`/`waterlogged`，`SLAB` 可写 `half(TOP/BOTTOM)`/`waterlogged`，`MATERIAL` 可写 `properties` 任意状态；不再依赖默认楼梯组合。墙窗由 `WindowPlanner` 按房间+楼层解析后的规则选位并产出 `WindowSite`，顶层山墙窗由 `RoofConfig.gableWindows` 选位、`RoofPlan.GableWindow` 记录真实动态 `height`；旧 `window_sill`/`PlacedWindowRun` 已删除；构件层表放 `buildgen/configs/styles/<style>/components/*.json`（`ComponentProfile` v3：`widths` 分宽度 3..15（含偶数）、`anchors`+`offset`+`from`+`grid`、1F/2F/屋顶层级、`NONE`/`AIR` 两类空位、段顺序即优先级、方向符号与 `glyphSlots`；层高读取实际 `StoreySpan(floorY,ceilingY)`，有效行到天花板下，缺行只在同层复制上一行，超过实际层高的段跳过；同一 section 可共用 1F/2F；`from` 缺省 FLOOR，`from=TOP` 从本层最高可用格向下数且只用于 STOREY_1/2。屋顶 `PER_COLUMN` 每列独立，`FOOTPRINT_MAX` 共用 footprint 最高屋面；`ROOF` 只写屋面下，`ROOF_PLUS+0` 是屋面行、`+1` 长出屋面，无屋面列不写），构件规则按“房子默认 → 房子楼层 → 房间规则 → 房间楼层”解析（`ComponentRuleResolver`）：同一房间+楼层粒度整体替换 enabled/chance/count，未写楼层继续继承，`enabled=false` 阻断房子默认；组件宽参数保留在顶层规则。构件只分 `BEFORE_OPENINGS`（烟囱：先于门窗、禁止入户面、与门窗保持 1 格、门无位置时删烟囱）与 `AFTER_OPENINGS`（窗户组件直接选位写墙窗与顶层山墙窗；阁楼梯子直接规划，梯柱与局部层表全部由 token 写入；老虎窗在顶层 `RoofPlan` 的 `SLOPE` 坡面选位，全部由 `dormer` 层表的 `ROOF_PLUS` 段写入）。门与楼梯间都走通用层表：`DoorComponent`（`doors`，`AFTER_OPENINGS`）用 `entry/room × single/double` 四张 3×3/4×3 表写门方块，`DOOR` token 的 `facing` 由 placement 推导、`half/hinge` 可配；`DoorVariantPlanner` 只选单/双叶并给 `DoorSite`，不再写门方块。楼梯间由 `SpecialRoomHandler` 选位/保留，`StairRoomComponent`（`stair_rooms`，`BEFORE_OPENINGS`）用 11×4（直梯）/5×7（顺时针旋梯）/7×7（逆时针旋梯）表逐层写墙圈、直梯踏步与反填、旋梯半砖和中心柱；`W` 可换材料或 `AIR` 拆墙，梯级不再由 `HouseBlockPlanner.addStairs` 写；模板不再有 `walls`。烟囱所有屋顶段用 `FOOTPRINT_MAX`，屋面行由 `ROOF_PLUS+0` 接管，盖面在共同最高屋面 +3；烟囱与所有其他组件使用同一非占位符替换规则，可穿透 `roof.lower`、`support.beam` 和其他已选格结构，无专用权限；山墙端的坡面檐（沿坡度生长的屋檐，不叫博风）可越到更低屋面；屋檐的放置/高度/朝向只能由所属坡面推导，**禁止用列上最上方（最高层）方块检测来决定屋檐**。上下层的檐只能从真实坡面或本批初始檐行推导，后生成的 `EAVE`/`SOLID` 不得继续当檐源；`FLAT_COVER` 只放半砖，不额外放 `roof.lower.eave-string`；单宽屋脊端部的外伸补檐格使用 `RIDGE_OVERHANG` 下半砖；高 1 格且垂直脊轴的檐接到任意宽度的 `RIDGE` 本体时，本体改为该檐朝向的楼梯，`RIDGE_OVERHANG` 不参与此替换；`LowerPlatformPlanner` 的奇数跨独立 gable 没有 `Piece owner`，补檐阶段须按本 piece 的 ridgeLine/端行把端部外伸格转为 `RIDGE_OVERHANG` 半砖；1F 下层屋顶的最低屋面行同时读取 `cells` 与 `underRoofs`，两层中 `y <= upperY` 的屋面都以 `ROOF_PRIORITY + 3` 重断言，覆盖同行天花板横梁/挂边；`shed` 的高侧已封顶时，`raw == maxY` 且高侧仍有邻格的边界也转为半砖，避免完整楼梯到半砖的半格回落，坡向不变。主表面并檐只在原屋面更低时补（同高/更高的同格檐跳过，不覆盖顶层屋顶方块）；下层坡面被更高屋顶遮住时，`RoofEaves.addLowerGableEnds` 只向空 `underRoofs` 补所属面的山墙端檐，不替换顶层、同 Y 方块或已有下层，也不得进入其他屋顶片的严格内部（阁楼）。更低檐可叠、允许檐压非檐层；垂直檐交叉仅在上下檐相邻 1 格且位于源屋顶面内时把上层改 `SOLID`+tripwire、删除下层檐；源屋顶面外的凹口以及高度差更大的交叉保留两层楼梯。同 XZ 的上层 `EAVE` 与下一行 `SLOPE`/`VALLEY` 朝向呈 90°/270° 时，下层保留 role/owner/Y，仅把朝向改为檐朝向；同向/反向及其他高度差不改。谷底对称判据包含檐格，三面谷仍只用于非檐格；单侧檐谷的背后格必须同高或高 1 格，一宽脊下半砖可作为垂直脊轴方向的高 1 格上升面；生成并合并下层后统一判定，不向同行相邻檐延伸；谷底候选 tripwire 若落在 `gableFills` 范围内则不得放置，不能替换山墙方块。
- 只做结构式命令放置，不做自然生成、地形选址或地形修整；家具、照明、挑空、三层仍未实现；露台/deck、受支撑 2F 悬挑的柱/梁与正式下层坡屋顶已实现。

## 目录约定

- `mod/`：NeoForge 源工程根目录，已含 Gradle wrapper、`build.gradle`、`settings.gradle`、`gradle.properties`、`src/main`、`src/test`；构建命令为 `mod\gradlew.bat build` 与 `mod\gradlew.bat test`。不要把源工程直接散放到 CurseForge 实例根目录。
- 临时脚本、测试日志、探针和调试输出统一放 `mod/build/tmp/`；任务结束清理。`mod/logs/` 与项目根 `logs/` 是实例/客户端运行日志，不手动搬；源码树和项目根不放临时文件。
- `开发参考/`：概念稿与外部参考，保持只读参考属性；唯一例外是用户明确要求修正的概念稿。
- `设计/`：住宅方案与参考代码索引。
- `docs/配置指南-风格包与建筑.md`：风格包、材料、构件、房间结构、特殊房间、门、building、content 的中文配置说明；改 JSON 前先读这份。
- `docs/改动记录/README.md`：施工批次账；修改文件前先写批次，完成后补结果与验证口径。当前只保留当前批次、最近收口与里程碑，旧批次查 git 历史。
- `docs/BUG报告-住宅-1F与2F-2026-12-08.md`：住宅未结问题、2F 支撑规则与验证口径；已修问题只查施工账和 git 历史。
- 屋顶以 `RoofGenerator.generateRectangular`（顶层）与 `LowerPlatformPlanner`（下层/平台）的代码及受影响测试为标准，没有单独的屋顶方案文档；房间与整体验收范围、完成度见 `设计/住宅详细施工流程方案.md` 第七节。
- 实例自身的 `config/`、`logs/`、`options.txt` 等不是 MOD 源文件，不因设计任务修改。

## 工程事实

- 目标版本：MC 1.21.1，NeoForge 21.1.268，ModDevGradle 2.0.91，Gradle wrapper 8.14.2，Java toolchain 21。
- 标识：modid `buildgen`，group `com.buildgen`，主包 `com.buildgen`，主类 `com.buildgen.BuildGen`。
- 本机 `JAVA_HOME` 为空；构建前设置 `JAVA_HOME=C:\Program Files\Java\jdk-21`（JDK 21.0.8）。
- `maven.neoforged.net` 直连不可达；依赖解析需本机代理 `127.0.0.1:7897`，构建时传 `-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=7897`。
- 工程路径含中文；`mod/gradle.properties` 的 `org.gradle.jvmargs` 含 `-Dfile.encoding=GBK`，用于避开 Gradle 8.14.2 写 `@argfile` 与 JDK 启动器读取编码不一致导致的测试类 `ClassNotFound`。路径改为纯 ASCII 后可移除该参数。

## 工作与文档纪律

- 参考算法以整数方块格重新设计，不逐行翻译 JavaScript，不带入米制浮点、薄墙或其他建筑类型业务。
- 文档引用使用小节标题、函数名或类名，不使用行号；代码注释需要精确定位时才使用 `路径:行号`。
- 只运行与改动匹配的验证；没有实现代码时不编造构建或测试结果。
- 屋顶、2F、露台改动后用 `scripts/preview.ps1` 生成预览图（脚本 4 种子/36 张；`PlanPreviewTest` 8 种子/72 张），预览用于定位，不作为验收标准。旧缺陷种子不写成记录，需要复现时换新种子。验收以算法输出与受影响测试为准。使用说明见 `docs/预览器使用.md`。
- 文档批次不跑 Gradle/test；代码改动只跑受影响套件 + `build -x test`，全量测试仅在用户明确要求时跑一次。
- 屋顶标准以当前代码与受影响测试为准；已删除的旧方案只在 git 历史里，不作为改动依据。
