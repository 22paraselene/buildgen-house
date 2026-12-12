# 建筑生成 MOD 开发工作区

## 当前范围

- 目标是 Minecraft 1.21.1 + NeoForge 的程序化地表住宅 MOD。
- 当前只设计住宅，不参考其他建筑类型；详细施工流程见 `设计/住宅详细施工流程方案.md`。
- 当前已实现：命令、种子/复现、B1 户型、A2 净空间事务、外壳、门图与 `Passage`、真实直/旋梯、二层基础（t909：客厅/楼梯间/走廊 1:1、其他房间自由放置）、窗、顶层坡屋顶、2F 受支撑悬挑、露台/deck 与正式下层坡屋顶。目标仍是小型/中型、1～3 层中世纪住宅，常见 1～2 层；三层当前降级为两层或一层。
- 墙/外壳只有一条生产路径：`RoomPlan`/`FloorPlan` → `CsgShellPlan.wallColumns` → `ShellBuilder.wallCells` → `HouseBlockPlanner`。旧 `structural - floor - shaft` 墙公式、按包围盒反推角柱和旧测试路径已删除，不留第二套实现或回退开关。
- 屋顶只有一条生产路径：`RoofGenerator.generateRectangular`（外轮廓 + 阁楼洞 + 墙顶）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。旧 `generate(CellSet,int)`、`lowerRectPlan(BuildingDomains,...)`、`apron` 与旧测试路径已删除，不留第二套实现或回退开关。
- 2F 的 1F 露天平台只有一条生产路径：`LowerPlatformPlanner.plan`（`W1/W2/O`）→ `PlatformPlan` → `HouseBlockPlanner.twoFloors`。旧 `outdoorArea`/`terrace`/`balcony`/`lowerRectPlan`、`BuildingDomains` 的 deck/weather 语义与旧测试已删除。
- S1（CSG 接管墙/外壳）已完成；S2/S3 未做且不默认推进。2F 口径（t909 已实现并实机确认）：客厅/楼梯间/走廊与 1F 一一对应，其他房间自由生成、不受 1F 投影范围限制，支撑随 2F 生成追加。露台/deck 与正式下层坡屋顶已进入生产路径。
- 投影口径（2026-12-12 用户立规，硬）：投影 = 房间的初始立方体（含墙的大立方体，即房间矩形 `expand(1)` 的整块矩形，四角完整）；它是房间生成前未挖空的立方体，不是挖空后的体积。禁止用 `envelopeCells()` 的 4 邻膨胀（缺四角 = 十字），禁止用裁剪后的 L，也不得再额外 `expand(1)` 当投影。主屋顶/1F 屋面/柱子等一切需要房间尺寸的规则都用这个立方体；矩形并集切分与屋顶朝向分类不变。需要判断"墙/结构实际在哪"的支撑类规则（如 `OverhangSupport`）继续读结构格。
- 当前确认口径：楼梯只并 `LIVING`、不设独立楼梯间/圈层；入户门在客厅提交时提前固定；房间拼接与角柱维持现状；顶层檐口 1 格。屋顶按 `RoofGenerator`/`LowerPlatformPlanner` 的现行代码与受影响测试核对/修复；t855 已实机通过，未逐格覆盖全部种子，新问题按算法层另开。
- 生成命令：`/buildgen generate <building> [style] [seed]`；`building` 是建筑配置 id（当前 `house`、`house_chimney`），`style` 可选覆盖材料包，`seed` 可选。category 是建筑配置属性，不再作为命令参数。
- 房间类型与尺寸只有一份数据源：`RoomCatalog`（`RoomDefinition` 表）；生成程序（楼层/尺寸权重、必选/可选房间规则）由 `BuildingBlueprint` 定义、`BuildingBlueprintRegistry` 按类别映射（`residential` → `house`）。新增房间类型=目录加一条，新增功能建筑=注册蓝图+类别映射，不改生成器分支。
- 配置只有一条加载路径：`ConfigLoader` 严格解析 `/buildgen/configs/{material,building,content}` → `MaterialConfig`/`BuildingConfig`/`ContentConfig`；建筑配置只引用 style/content id，屋顶与构件只能选 `ComponentCatalog` 已注册实现，未知字段/槽/引用在加载期报错。默认样板数值与 JSON 一致。
- 材料只有一条解析路径：`StyleProfile.materials()`（`MaterialRules` 槽规则）→ `MaterialResolver`（固定 → 自定义 tag → 原版 tag → 原版保底，按种子确定并记录来源）→ `MaterialPalette` 快照。`MaterialSlot` 是风格与方块层的唯一契约；生成器不得写死方块 id。`plains` 是默认样板（`prototype()`，全 pinned），不参与群系样式选择；`StyleRegistry.biomeStyles()` 目前为空。CSG 与住宅算法不得写死 `plains`，新增样式不复制生成器。
- 构件只有一条接入路径：`HouseComponents` 注册实现（当前 `window_sill`、`chimney`），`BuildingConfig.components` 只能引用注册 id；构件从 `ComponentContext` 读已提交的计划/外壳/窗列，只追加方块，不改平面与屋顶。窗列由 `PlacedWindowRun` 记录；构件层表放 `buildgen/configs/component/*.json`（`ComponentProfile` v2：`widths` 分宽度、`anchor`+`offset`+`grid`、`NONE`/`AIR` 两类空位、段顺序即优先级、`▲▼▶◀/△▽▷◁/▁▔` 方向符号、`glyphSlots` 指定楼梯/半砖材质（烟囱当前：圆石砖/石头地板/圆石楼梯/圆石台阶）），房间级构件概率写在建筑配置的房间条目（`rooms.*.components`）。构件分 `BEFORE_OPENINGS`（烟囱：先于门窗、禁止入户面、与门窗保持 1 格、门无位置时删烟囱）与 `AFTER_OPENINGS`（窗台实现保留但已停用，配置不再启用）。烟囱屋面用 footprint 最高行做统一盖面；山墙端的坡面檐（沿坡度生长的屋檐，不叫博风）可越到更低屋面；屋檐的放置/高度/朝向只能由所属坡面推导，**禁止用列上最上方（最高层）方块检测来决定屋檐**。并檐只在原屋面更低时补（同高/更高的同格檐跳过，不覆盖屋顶方块）；更低檐可叠、允许檐压非檐层；叠檐只允许同坡线，垂直交叉时上层檐改 `SOLID`+tripwire、下层檐删除。已知偏差：檐是否补仍看 `below.y()`，见 `docs/报告-屋顶檐与交错面-2026-12-12.md`。
- 只做结构式命令放置，不做自然生成、地形选址或地形修整；家具、照明、挑空、三层仍未实现；露台/deck、受支撑 2F 悬挑的柱/梁与正式下层坡屋顶已实现。

## 目录约定

- `mod/`：NeoForge 源工程根目录，已含 Gradle wrapper、`build.gradle`、`settings.gradle`、`gradle.properties`、`src/main`、`src/test`；构建命令为 `mod\gradlew.bat build` 与 `mod\gradlew.bat test`。不要把源工程直接散放到 CurseForge 实例根目录。
- 临时脚本、测试日志、探针和调试输出统一放 `mod/build/tmp/`；任务结束清理。`mod/logs/` 与项目根 `logs/` 是实例/客户端运行日志，不手动搬；源码树和项目根不放临时文件。
- `开发参考/`：概念稿与外部参考，保持只读参考属性；唯一例外是用户明确要求修正的概念稿。
- `设计/`：住宅方案与参考代码索引。
- `docs/改动记录/README.md`：施工批次账；修改文件前先写批次，完成后补结果与验证口径。当前只保留当前批次、最近收口与里程碑，旧批次查 git 历史。
- `docs/BUG报告-住宅-1F与2F-2026-12-08.md`：1F 平台 / 2F / 下层屋顶的已修摘要、挂起清单与支撑规则。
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
- 屋顶、2F、露台改动后用 `scripts/preview.ps1` 观察 `mod/build/preview/seed-0/`、`seed-3/`、`seed-12/`、`seed--8678329067310088068/` 的预览图（脚本 4 种子/36 张；`PlanPreviewTest` 共 8 个种子、72 张）；预览用于定位，不作为验收标准。验收以算法输出与受影响测试为准。使用说明见 `docs/预览器使用.md`。
- 文档批次不跑 Gradle/test；代码改动只跑受影响套件 + `build -x test`，全量测试仅在用户明确要求时跑一次。
- 屋顶标准以当前代码与受影响测试为准；已删除的旧方案只在 git 历史里，不作为改动依据。
