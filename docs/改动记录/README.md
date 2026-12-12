# 改动记录

> 状态：现行施工账 · 2026-12-11
> 只保留当前状态、最近收口与未结事项；旧批次细节查 git 历史。
> 房间/屋顶现状以 `设计/住宅详细施工流程方案.md`（v3）与当前代码/测试为准；1F/2F/下层屋顶问题以 `docs/BUG报告-住宅-1F与2F-2026-12-08.md` 为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，357,131B，SHA256 `607cbdf7…`，`GENERATOR_VERSION 15`（2026-12-11 23:35 用户实机确认“没问题了”）；回滚 `.bak-v14-20261211-2325`、`.bak-v13-20261211-2310`、`.bak-v12-20261211-2252`。
- 已实机确认：E1、B2/C2、D1、B5、F5（不处理）、F6 楼梯朝向、F7 斜面翼端山墙、t901 的 2F 天花板与去阁楼、t907 的 2F 外挑柱/托架、t910–t913 的 1F 下层屋顶重做（2026-12-11“没问题，总算对了”）、t914 主屋顶立方体投影+后置檐、t915 角柱/天花板随裁剪对齐与屋顶规则2（2026-12-11 23:35“没问题了”）。
- 生产路径（唯一）：
  - 房间顶：`RoomPlan.ceilingPlan`（随 `withCells` 重算）→ `HouseBlockPlanner.addRoomCeilings`；屋顶**没有**阁楼板。
  - 1F 下层屋顶：`LowerPlatformPlanner.plan`（矩形分解 + 薄 L 包裹 + 局部檐 + 檐角）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。
  - 主屋顶：`RoofGenerator.generateRectangular` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`（矩形分解；楼梯朝向按片自身脊线）。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 体块外凸角 − 1F 结构膨胀 2 格 → 柱；角柱两条外边界各一托架，背面贴柱）。
- 测试口径：`com.buildgen.plan.*`/`com.buildgen.csg.*`/`com.buildgen.preview.*` 共 206 个用例，仅 2 个预存在失败（`HouseGeneratorTest.openingsNeverLeaveHollowFrames`、`HouseBlockPlannerWindowAuditTest`，见 BUG 报告 §10 T1/T3）。
- 现行屋顶规则（t915 收口，代码为准）：
  - 投影：房间初始立方体（§2.4）；主屋顶片=立方体矩形，`baseY = wallTopY + 2`；檐由 `RoofEaves.addOutside/addCorners` 后置补。
  - 并檐：目标格已有屋面时，同格同高檐对檐反向 → 规则2；更低的**檐** → 叠檐两层次；山墙端（脊轴端行）的坡面檐可越到更低屋面；同一片内部与一般坡/脊接触不补。
  - 转角转向：`describeCell` 仍按本片坡向；两片重叠 1~2 格时保持现状（v12 行为，用户 2026-12-11 确认“转角转向是正确的”）。
  - 规则2（谷底）：分层判定（`cells` 与 `underRoofs` 各自独立）；非檐格用 `plateauTowards`（SLOPE/VALLEY/EAVE 高 1 格、朝外）判对称/三面谷；檐格用 `risingTowards`（SLOPE/VALLEY）+ 背后有面 + 非檐角；命中 → `SOLID` + 上方 `minecraft:tripwire`（不接钩、连接全关）。
  - 脊端跨檐：`replaceRidgeAtEaveCrossings`——脊格（含单宽脊）与高 1 格、垂直脊轴的檐相邻时，改为该檐的楼梯。
- 用户复核（2026-12-11 23:44）：A3、B4/C4、F1/F3/F4 判定已修复；挂起只剩 C10（未再出现，待留意）与预存在测试 T1/T3，见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md` §3。
- 未结（讨论/待实机）：规则1（正上方 1~2 格有反方向檐 → 下方不补）、1F 檐并入全局后置阶段。

## 本批（t915）：角柱/天花板对齐 + 屋顶规则2（已收口）

- 要改什么：`RoomPlan.withCells` 随裁剪重算角柱/天花板（投影立方体不缩）；`RoofEaves` 并檐只放行叠檐与山墙端坡面檐；`RoofGenerator` 规则2 改为分层判定（顶/under），新增 `plateauTowards` 与檐/坡谷判据、脊端跨檐替换；`HouseBlockPlanner` 的 tripwire 回查 underRoofs；`isEaveCorner` 排除檐角。
- 影响面：`RoofGenerator`、`RoofEaves`、`RoofPlan`、`HouseBlockPlanner`、`LowerPlatformPlanner`、`RoomPlan`；断言更新 `RoofGeneratorTest`、`HouseBlockPlannerTest`、`HousePlanTest`。
- 状态：已完成（2026-12-11 23:35 实机确认）
- 结果：
  - 测试：`plan.* + csg.* + preview.*` 全绿，仅预存在 T1/T3；rule2 线的数量 0~18/栋（v12 baseline 0~16）。
  - 验收种子 `184492299545572472`（三处羊毛点，EAST/NORTH 朝向分别验证）：脊端跨檐格变檐楼梯、under 层檐谷变 SOLID、檐/坡谷变 SOLID、坡面夹在两坡之间变 SOLID；檐转角不再被换块。
  - 部署：`mods/buildgen-1.0.0.jar` 357,131B，SHA256 `607cbdf7…`。

## 本批（t916）：门双开

- 要改什么：
  - `BlockSpec.door` 增加 hinge 重载（默认仍 left）。
  - `HouseBlockPlanner`：入户门大概率双开（镜像铰链对）、室内门与 2F 房间门在共墙宽度允许时小概率双开；双开列并入门窗/角柱的保留列；双开判定用 `StableRandom` 派生种子，保持可复现。
  - 测试：`HouseBlockPlannerTest` 增双开结构断言（宽度 1/2、镜像铰链、同 facing、不与窗同列）；受影响套件回归。
- 影响面：`BlockSpec`、`HouseBlockPlanner`；`HouseBlockPlannerTest`、`StairStatePlanTest`。
- 状态：已完成（2026-12-12 00:19）
- 结果：
  - 入户门 80% 双开、室内门 25% 双开（墙宽允许时；24 个 fixed-seed 平面：入户 18/24 双开、室内 12/72）。双开=两片相邻、同 facing、`hinge` 镜像；原门列 + 第二列都进门/窗/角柱保留列。
  - 2F：房间门按同一规则小概率双开；主列先全部预留再决定第二片，避免抢另一扇门；2F 只给私有房间门（公共 living/corridor/开放边不再长出多余门）。
  - `hinge=left` 口径：实机确认“放门玩家视角相反”，最终 left 叶取 `leftCell=(-dz,dx)`（2026-12-12 00:30 用户确认方向正确）。
  - 测试：`HouseBlockPlannerTest` 31/31（新增 2 条双开断言）、`plan.* + preview.*` 全绿，仅预存在 T1/T3；`build -x test` 通过。
  - 入户地板：用户 2026-12-12 决定删掉门外入户地板与 porch 地基（生成器不写门外表面，以后由道路材质决定）；`addFoundation` 只铺结构体，`porch`/`foundation.porch` 两个 owner 已删除。
  - 部署：`mods/buildgen-1.0.0.jar` 361,683B，SHA256 `ba7eb17e…`，`GENERATOR_VERSION 18`；回滚备份 `.bak-v15-20261212-0018`、`.bak-v16-20261212-0031`、`.bak-v17-20261212-0035`。

## 本批（t917）：M1 房间目录 + 功能蓝图数据化

- 要改什么：
  - 新增 `RoomDefinition`/`RoomCatalog`：房间类型由数据表定义尺寸（SMALL/MEDIUM 目标、spec、面积/最小边），`GroundFloorSizing` 的 `switch` 删除，改为目录查询（保留 API 供调用方）。
  - 新增 `BuildingBlueprint`/`BuildingBlueprintRegistry`：楼层权重、尺寸权重、必选房间、可选房间规则（类型/权重/上限/尺寸限制）；`RoomProgramPolicy.choose(seed, blueprint)` 由蓝图生成 `RoomProgram`，默认 `house` 蓝图；`residential` 类别映射到 `house`。
  - `RoomProgram` 移除“必须含 LIVING/KITCHEN/BATHROOM/BEDROOM”硬校验，该口径移到蓝图校验（允许未来 smithy 等不同必选集）。
  - 测试：新增 `RoomCatalogTest`、`BuildingBlueprintTest`；`RoomProgramPolicyTest` 增蓝图驱动断言；现有 sizing 断言走目录仍需全绿。
- 影响面：`plan/` 的房间程序与尺寸表；不动平面拼接、屋顶、方块放置。受影响套件：`RoomProgramPolicyTest`、`plan.*` 回归 + `preview.*`。
- 状态：已完成（2026-12-12 01:01）
- 结果：
  - 尺寸表全部迁到 `RoomCatalog.DEFAULT`；`GroundFloorSizing` 只剩目录查询（无 switch）。房间定义含 SMALL/MEDIUM 目标与按类型扩展位（`RoomDefinition.functions`）。
  - `BuildingBlueprint` 定义楼层权重（50/40/10）、尺寸权重（55/45）、必选/可选房间规则（权重、上限、尺寸限制）；`BuildingBlueprintRegistry` 把 `residential` 映射到 `house`。`RoomProgram` 不再硬校验“四类必选”，该口径在蓝图校验（要求含 LIVING 作入户锚点）。
  - 同种子输出不变：默认蓝图复刻旧可选房间的构造顺序（首条固定+其余 shuffle，权重 100 不吃随机数），`GENERATOR_VERSION` 仍 18；`RoofGeneratorTest` 的种子夹具仍命中三宽山墙。
  - 测试：新增 `RoomCatalogTest` 3 条、`BuildingBlueprintTest` 4 条、`RoomProgramPolicyTest` 3 条（蓝图控楼层/尺寸/房间集、尺寸过滤与数量上限、50% 权重可跳过）；`plan.* + csg.* + preview.*` 全绿，仅预存在 T1/T3。
  - 扩展点：新房间类型=目录加一条；新功能建筑=注册蓝图 + 类别映射；两者都不改编排代码。

## 本批（t918）：M2 材料槽 + tag 解析 + 默认样板归类

- 要改什么：
  - 新增 `MaterialSlot`（14 个槽：地基/地板/墙/角柱/屋面/屋面梯/屋面半砖/玻璃/门/楼梯/半砖/栅栏/玻璃板/谷底线）与 `SlotRule`（固定方块或 tag 链+原版保底）、`MaterialRules`、`MaterialTags`/`VanillaMaterialTags`、`MaterialResolver`；解析顺序：固定 → 自定义 tag → 原版 tag → 原版保底，按种子确定性挑选并记录来源。
  - `MaterialPalette` 由记录改为槽 map（保留现有访问器），生成器只经解析器取材料；`glass_pane`/`tripwire` 两处硬编码改为槽。
  - `StyleProfile` 增加 `prototype()`：现行 `plains` 标记为“默认样板”，`StyleRegistry` 分 `prototypes()`/`biomeStyles()`（后者暂为空），样板不参与未来群系样式生成。
  - 测试：新增 `MaterialResolverTest`、`StyleRegistryTest`；现有 4 处测试的 PALETTE 初始化改为解析器。
- 影响面：`style/`、`HouseGenerator`、`HouseBlockPlanner` 的材料取用点；不改几何算法。受影响套件：`plan.* + preview.* + csg.*`。
- 状态：已完成（2026-12-12 01:51）
- 结果：
  - `MaterialSlot` 14 个槽；`SlotRule` 支持“固定方块”或“tag 链+原版保底”；`MaterialRules` 要求覆盖全部槽。`MaterialResolver` 顺序：固定 → tag 链（自定义 tag 在前）→ 原版保底；tag 挑选按 `materials.<slot>.<tag>` 派生种子确定，并记录来源（pinned/tag:<id>/fallback）。
  - `VanillaMaterialTags` 提供原版保底候选表（planks/logs/stairs/slabs/doors/fences/glass_panes/主世界石材）；`MaterialTags` 接口留给后续世界 registry 实装。
  - `MaterialPalette` 改为槽 map + 现有访问器 + `require(slot)`/`source(slot)`；`glass_pane`/`tripwire` 两处硬编码改为 `GLASS_PANE`/`VALLEY_MARKER` 槽。
  - `StyleProfile` 增加 `prototype()`；`plains` 标记为“默认样板”（全部槽 pinned，与 seed 无关）；`StyleRegistry` 分 `prototypes()`/`biomeStyles()`，样板不参与群系选择（`biomeStyles()` 暂为空）。
  - 同种子输出不变（样板全 pinned，不消耗 tag 随机数），`GENERATOR_VERSION` 仍 18。
  - 测试：新增 `MaterialResolverTest` 6 条、`StyleRegistryTest` 2 条；`HousePlanTest.planUsesMaterialsFromTheStyleProfile` 改为槽规则构造；`plan.* + csg.* + preview.* + style.*` 全绿，仅预存在 T1/T3；`build -x test` 通过。

## 本批（t919）：M2.5 JSON 配置层（结构/材料/内容）

- 要改什么：
  - 新增 `config` 包：`MaterialConfig`（槽规则 fixed/tag/palette/family + 群系标签）、`BuildingConfig`（楼层/尺寸权重、必选/可选房间、屋顶 kind、构建件列表、引用 style/content）、`ContentConfig`（战利品表/实体 tag/家具 tag），`ConfigLoader` 严格解析与校验（未知槽、缺槽、权重和、未知房间/构件/引用一律报错）。
  - `SlotRule` 增加 family 与加权候选；`MaterialResolver` 支持家族共享挑选与加权挑选。
  - 默认数据改为 JSON 资源：`buildgen/configs/material/plains.json`、`buildings/house.json`、`content/house_content.json`；`PlainsStyleProfile` 与 `BuildingBlueprintRegistry` 从配置加载（数值与硬编码一致，输出不变）。
  - 测试：`ConfigLoaderTest`（默认配置装载、全部校验失败路径、配置→蓝图/槽解析一致）；现有套件回归。
- 影响面：`style/`、`config/`、`BuildingBlueprintRegistry`；不改几何与生成输出。
- 状态：已完成（2026-12-12 02:14）
- 结果：
  - `config` 包：`MaterialConfig`（14 槽规则 fixed/tag/palette/family + `biomes`、`prototype`）、`BuildingConfig`（类别、style/content 引用、roof kind、楼层/尺寸权重、必选/可选房间、build 组件列表）、`ContentConfig`（战利品表/实体 tag/家具 tag，空壳）、`ComponentCatalog`（当前仅 roof=`default`，构件集合为空，M3 扩）。
  - `ConfigLoader` 严格解析与校验：未知字段/槽/模式、缺槽、权重合计 ≠100、未知房间/尺寸/roof/构件、跨文件引用不一致，全部加载期抛 `ConfigException`；`SlotRule` 错误统一转成 `ConfigException`。
  - 默认数据改为 JSON：`buildgen/configs/material/plains.json`、`building/house.json`、`content/house_content.json`；`PlainsStyleProfile` 从 material 配置加载，`BuildingBlueprintRegistry` 从 building 配置投影蓝图（数值/顺序与原硬编码一致）。
  - `SlotRule` 增加 `family` 与加权 `weights`；`MaterialResolver` 支持家族共享挑选（同一 family + 同 tag 取同一候选位）与加权挑选，来源仍记录为 pinned/tag:<id>/weights/fallback。
  - 测试：`ConfigLoaderTest` 7 条（默认配置 vs 蓝图/材质一致、配置驱动解析、tag/family/palette 投影、材料与结构校验失败路径、跨文件引用）；`config.* + style.* + plan.* + csg.* + preview.*` 全绿，仅预存在 T1/T3；`build -x test` 通过。同种子输出不变。

## 本批（t920）：M3 构件接缝 + 第一个构件（窗台）

- 要改什么：
  - `plan` 包新增构件 API：`HouseComponent`（id + attach）、`ComponentContext`（两层结构/门图/材质/朝向/种子/窗口记录）、`ComponentSetting`、`HouseComponents` 注册表；`ComponentCatalog` 支持 `window_sill`。
  - 窗：`addWindows` 记录 `PlacedWindow`（列 + 窗底行）供构件消费；单层/双层入口新增带构件列表的重载（旧签名委托空列表，行为不变）。
  - 新构件 `WindowSillComponent`：在窗列外侧、窗底行放一块下半砖（`SLAB` 槽），`owner=component.window_sill`；2F 窗同样处理。
  - `HouseGenerator` 从建筑配置取构件列表传给方块层。
  - 测试：新增 `WindowSillTest`（有/无构件的列数对比、外侧位置、2F）；`ConfigLoaderTest` 增加构件合法/非法 id 断言；现有套件回归（默认配置无构件，输出不变）。
- 影响面：`plan/` 窗与方块编排、`component` API、配置装配；不改几何算法与屋顶。
- 状态：已完成（2026-12-12 05:40）
- 结果：
  - 构件 API：`HouseComponent`/`ComponentContext`/`ComponentSetting`/`HouseComponents`（注册表）；`ComponentCatalog` 的构件集合改为读注册表，配置与代码不可能不一致。
  - `addWindows` 记录 `PlacedWindow`（窗列 + 窗底行）；单层/双层新增带 `components` 的重载，旧签名委托空列表 → 默认输出不变。
  - `WindowSillComponent`：窗列外侧、窗底行放 `SLAB` 槽下半砖，`owner=component.window_sill`；1F/2F 窗都处理；纯追加，不删任何已有方块。
  - `HouseGenerator` 从 `BuildingConfig.components` 映射成 `ComponentSetting` 传入方块层；默认 `house.json` 的 `components: []`，所以样板输出与之前逐字节一致。
  - 测试：新增 `WindowSillTest`（无构件无窗台 / 有构件每列都有 / 2F 也有 / 不删方块）、`ConfigLoaderTest` 增已注册构件可配置断言；`plan.* + csg.* + preview.* + config.* + style.*` 除预存在 T1/T3 外全绿；`build -x test` 通过（jar 422,593B，未部署，默认配置无可见变化）。
  - 新文档：`docs/配置说明-结构材料内容.md`（三类文件字段、模式、校验规则、加构件的步骤）。
  - 窗台已按规格重做（2026-12-12 设计定稿后）：`PlacedWindowRun` 记录窗列/宽度/窗底行/朝外方向；`WindowSillComponent` 宽度跟随窗宽、端头用台阶、中段用半砖，放置前整排检查外侧格（墙或更高优先级块 → 整排放弃），不删已有方块。`WindowSillTest` 覆盖宽度、端头/中段、整排退化与上窗台。全量受影响套件回归仅预存在 T1/T3。

## 本批（t921）：命令对齐建筑配置分类

- 要改什么：
  - 命令改为 `/buildgen generate <building> [style] [seed]`：`building` 是建筑配置 id（当前 `house`），不再手填 category；`style` 省略时用建筑配置里的默认材料包，填了则显式覆盖。
  - 新增 `command/BuildTarget`：按 building id 解析 `BuildingConfig` + `StyleProfile`，未知 id/未知 style 给出可用列表；命令与测试共用同一解析。
  - `GenerationContext` 增加 `blueprintId`（旧 6 参构造保留，按 category 反查默认 blueprint，现有测试不变）；`HouseGenerator` 按 `blueprintId` 取蓝图，不再按 category。
  - 测试：新增 `BuildTargetTest`（默认/显式风格、未知建筑/风格、house→residential）；现有套件回归（命令不跑，生成输出不变）。
- 影响面：`command/`、`GenerationContext`、`HouseGenerator`；不改生成算法。
- 状态：已完成（2026-12-12 11:10）
- 结果：
  - 命令：`/buildgen generate <building> [style] [seed]`（building 建议来自 `BuildingBlueprintRegistry.blueprintIds()`，style 来自 `StyleRegistry.ids()`）；不再手填 category，category 由建筑配置提供并只写进 HousePlan。
  - `command/BuildTarget`：解析建筑配置 + 材质包（缺省用配置里的 style），未知建筑/风格返回可用列表；命令与测试共用。
  - `GenerationContext` 增加 `blueprintId`，旧 6 参构造保留（按 category 反查默认蓝图，现有测试与调用不变）；`HouseGenerator` 改用 `byId(blueprintId)`。
  - 成功消息改为 `已生成 house（residential/plains），种子=…`，`BuildGenCommandMessageTest` 同步。
  - 测试：新增 `BuildTargetTest` 4 条（默认/显式风格、未知 id 列表、context 蓝图 id 与旧构造）；`command.*` 全绿；全量受影响套件回归仅预存在 T1/T3；`build -x test` 通过。
  - 部署：`mods/buildgen-1.0.0.jar` 424,940B，SHA256 `b5181cf4…`（`GENERATOR_VERSION` 仍 18，生成结果不变；回滚备份 `.bak-v18-20261212-1110`）。

## 本批（t922）：烟囱构件（格式 JSON 段表 + 房间概率）

- 要改什么：
  - 材料槽新增 `CHIMNEY_BRICK`/`CHIMNEY_FLOOR`/`CAMPFIRE`/`HAY`/`CHIMNEY_STAIRS`；样板材料配置全部 pinned。
  - 房间规则支持按房间类型配构件概率：`BuildingConfig` 的房间条目可写 `"components": {"chimney": 70}`，加载期校验构件 id 与 1..100；生成时转成 `ComponentSetting` 参数 `room.<TYPE>=weight`。
  - `ComponentProfile` + 加载器：`/buildgen/configs/component/chimney.json` 用 token 层表描述底座（5/3 宽可裁）、1F 烟道环、2F 梅花、封口环；token→材料槽。
  - `ChimneyComponent`：口径 A（3×3 烟道中间行为房间外墙：1 内 + 墙 + 1 外；底座 2 内 + 墙 + 1 外，5 或 3 宽）；贴客厅/厨房等配置房间的直外墙放置；底座 3 层（单层房自动缩到 2 层）、营火+下方干草、地板换石；过渡行用倒置石砖楼梯收口；烟道环穿 2F 地板/墙/屋顶（中心列开空气），2F 用梅花，屋顶上 8 块半砖封口。
  - 新增示例建筑配置 `house_chimney`（客厅烟囱 100%、厨房 50%、带窗台），注册为第二个 blueprint；命令可直接 `/buildgen generate house_chimney`。
  - 测试：`ChimneyTest` 4 条（营火/干草/石地板、无概率无烟囱、穿 2F 地板与屋顶、梅花 4 砖）；`ConfigLoaderTest` 增房间概率数据/非法 id/非法权重；全量回归。
- 影响面：`style/`、`config/`、`plan/` 构件与生成器装配、资源 JSON；默认 `house` 输出不变。
- 状态：已完成（2026-12-12 12:10）
- 结果：
  - `house_chimney` 示例建筑可用：客厅烟囱 100%、厨房 50%、窗台构件；命令 `/buildgen generate house_chimney`。
  - 烟囱：口径 A（3×3 烟道 = 内 1 + 墙 + 外 1）；底座 5/3 宽可裁、4 行深度（内 2 + 墙 + 外 1）、3 层（单层房自动 2 层）；营火+下方干草、地板换石；过渡行倒置石砖楼梯；烟道环穿 2F 地板/墙/屋顶（中心列空气），2F 梅花 4 砖，屋顶上 8 块半砖封口；放在配置概率命中的客厅/厨房直外墙。
  - 测试：`ChimneyTest` 4 条 + `ConfigLoaderTest` 房间概率 3 条；`plan.* + csg.* + preview.* + config.* + style.* + command.*` 全绿，仅预存在 T1/T3；`build -x test` 通过。
  - 部署：`mods/buildgen-1.0.0.jar` 446,094B，SHA256 `e4a945f6…`（`GENERATOR_VERSION` 仍 18；备份 `.bak-v18b-20261212-1210`）。

## 本批（t923）：构件层表 v2 + 方向符号 + 方块状态 + gitignore 修复

- 要改什么：
  - `ComponentProfile` v2：`widths` 按宽度分别配置；每个 section 用 `anchor`+`offset`+`grid`；token 两类空位（`NONE` 占位不写、`AIR` 写空气）；优先级=段列表顺序（先列先占）。
  - 内置方向符号：`▲▼▶◀` 正放楼梯、`△▽▷◁` 倒置楼梯（按构件局部坐标，▲=朝外，▼=朝里，▶/◀=沿墙）；`▁/▔` 下/上半砖；`glyphSlots` 指定默认楼梯/半砖材质；tokens 也支持 `STAIR:EAST:TOP:SLOT` / `SLAB:TOP:SLOT`。
  - 材料 `fixed` 模式支持 `properties` 方块状态（plains 可加状态）。
  - 修复 `.gitignore` 的 `config/` 误伤源码包 `com/buildgen/config/`（改为 `/config/`）；`config` 包源码首次进入 git。
  - chimney.json 改为新 schema（宽度 5/3 各自一套段表，过渡行用倒置楼梯符号）。
  - 测试：`ConfigLoaderTest` 增方块状态与符号解析断言；`ChimneyTest` 保持全绿。
- 影响面：`config/`、`plan/ChimneyComponent`、`style/MaterialSlot`、资源 JSON；默认 `house` 输出不变。
- 状态：已完成（2026-12-12 13:34）
- 结果：
  - 层表 v2 可用：`widths` 分宽度、`anchor`+`offset` 定位、`NONE`/`AIR` 两类空位、段顺序即优先级；chimney.json 已按新 schema 重写（5/3 宽各自段表、过渡行倒置楼梯符号）。
  - 方向符号：`▲▼▶◀`/`△▽▷◁` 楼梯、`▁▔` 半砖，按构件局部坐标（▲=朝外、▼=朝里、▶◀=沿墙）映射到实际朝向；`glyphSlots` 指定默认材质；tokens 支持 `STAIR:EAST:TOP:SLOT`、`SLAB:TOP:SLOT`。
  - 材料 `fixed` 模式支持 `properties` 方块状态。
  - `.gitignore` 的 `config/` 误伤 `com/buildgen/config/` 已修复为 `/config/`，config 包源码首次纳入 git。
  - 测试：`ChimneyTest` 4 条、`ConfigLoaderTest` 新增方块状态/符号解析 2 条；全量套件仅预存在 T1/T3；`build -x test` 通过。
  - 部署：`mods/buildgen-1.0.0.jar` 454,481B，SHA256 `de467339…`（备份 `.bak-v18c-20261212-1334`）。
  - 用户自行设计的 `chimney.json`（13 段 5 宽 / 14 段 3 宽，含 FLOOR+1..+4 过渡、STOREY_2 -1 顶行、ROOF_PLUS 1..4 封口）曾写进 `mod/build/resources/...`（构建产物，非源码），已被构建覆盖；2026-12-12 从 VS Code 本地历史（`.../Code/User/History/-2c87e1b6/SJ4s.json`）恢复进 `mod/src/main/resources/...`，并按材质要求把 `L`/glyph `SLAB` 指向新增 `CHIMNEY_SLAB`（圆石台阶）。源码路径才是配置真源，`mod/build/**` 每次构建会重生成。
  - `STOREY_1/STOREY_2` 的 offset 语义：0 = 整层范围；非 0 = 相对该层顶行的单行（便于“顶行先占、其余整层”写法）。
  - 烟囱材质按用户指定：`CHIMNEY_BRICK` 圆石、`CHIMNEY_FLOOR` 石头、`CHIMNEY_STAIRS` 圆石楼梯、新增 `CHIMNEY_SLAB` 圆石台阶（封口与 glyph 半砖默认）；重新构建部署 `454,537B`，SHA256 `cec3c1f8…`（备份 `.bak-v18d-20261212-1547`）。

## 本批（t924）：构件顺序与开口规则 + 楼梯镜像 + 2F 窗台

- 要改什么：
  - 构件分两阶段：`HouseComponent.Phase`（BEFORE_OPENINGS/AFTER_OPENINGS）；烟囱在开口之前、窗台在开口之后。方块编排顺序改为“屋顶/天花板 → 烟囱 → 地门/窗 → 窗台”。
  - 烟囱落位新增规则：禁止入户门外侧同一面；与所有门/已放置窗保持 1 格以上间距（Chebyshev ≥2）；上层房间门在烟囱占位环之外重新选墙，无墙可选时删掉整根烟囱（门优先）。20 种子实测 16/20 保留烟囱。
  - 楼梯朝向镜像：烟囱过渡楼梯与窗台端头楼梯的 facing 取反（方块状态与“看到的”方向相反）。
  - 窗台：只在 2F 生成；位置改为窗户下面一格；端头台阶朝向镜像。
  - 测试：`ChimneyTest` 改为集成装配（seed 3 保留烟囱）+ 开口间距断言；`WindowSillTest` 改为 2F-only、下移一行、端头/中段断言。
- 影响面：`HouseBlockPlanner` 编排、`ChimneyComponent`、`WindowSillComponent`、`HouseComponent/Components`；默认 house 无构件，方块集合不变（intent 顺序变化）。
- 状态：已完成（2026-12-12 16:43）
- 结果：
  - 编排顺序：屋顶/天花板 → 烟囱（BEFORE_OPENINGS）→ 地门/窗 → 2F 窗台（AFTER_OPENINGS）；默认 `house` 方块集合不变，仅 intent 顺序变化。
  - 烟囱：禁止入户面；与门/已放置窗 Chebyshev ≥2；上层房间门在占位环外重选，无墙时删除整根烟囱（门优先）。20 种子实测 16/20 保留烟囱。
  - 楼梯镜像已修（烟囱过渡 + 窗台端头）；窗台只在 2F、位于窗下一格。
  - 测试：`ChimneyTest` 4 条（集成 seed 3：穿 2F 地板/屋顶、梅花、开口间距）、`WindowSillTest` 3 条（2F-only、下移一行、端头/中段）；全量套件仅预存在 T1/T3。
  - `GENERATOR_VERSION` 19；部署 `mods/buildgen-1.0.0.jar` 457,714B，SHA256 `b93b14e8…`（备份 `.bak-v18f-20261212-1643`）。

## 本批（t925）：坡面檐跨屋面口径 B + 烟囱屋面统一高度 + 窗台停用

- 读了 `设计/住宅详细施工流程方案.md` 屋顶规则与验收节：**“山墙端（脊轴端行）可越到更低屋面”**，没有“只跨低 1 格”的限制。上一版为消除悬空檐把该规则收紧成 1 格，属于偏离设计，已恢复原规则——**坡面檐回到原位**。
- 跨到更低屋面的坡面檐最终定性：**山墙墙顶的屋檐必须存在**，由所属坡面推导（高度=该片坡面行，朝向=该片坡向），**禁止用列上最上方方块检测来决定檐的放置/高度/朝向**。此前“口径 B”把檐放到下方坡面下一格，结果藏在翼屋面里，看起来就是“不生成”；已回退为墙顶檐。回归种子 `-6610158539804817` 在 `(-2,4)`：檐恢复 y=75 朝南（`RoofGeneratorTest.gableCapEaveExistsAboveALowerRoof`）。
- 烟囱 `ROOF`/`ROOF_PLUS` 段改为取整个 footprint 的**最高屋面行**做统一盖面；`chimney.json` 已由用户收为仅 3 宽，组件按单宽度工作。
- `house_chimney` 不再启用 `window_sill`（效果不满意，先停用；代码/测试保留）。
- 测试：`ChimneyTest` 5 条、`RoofGeneratorTest`/`T06WallEaveTest`/`TopRoofCoverageTest`/`WindowSillTest` 全绿；全量套件仅预存在 T1/T3。
- 跨屋面坡面檐改为口径 B 后回归通过；`GENERATOR_VERSION 22`；部署 `mods/buildgen-1.0.0.jar` 457,717B，SHA256 `0da74623…`（备份 `.bak-v21-20261212-1845`）。
- 命名清理：代码注释/文档中的“博风/barge/rake”统一改为“坡面檐/屋檐”，避免继续把坡面衍生檐误当成独立装饰板。
- 交错面修复（种子 `22825514818511939`，原点 874,-61,1182）：独立屋顶/主屋顶附属屋顶交错处，上层檐与下层檐垂直交叉时，下层檐会渲染成“第二条平行楼梯条”。规则：**叠檐只允许同坡线（同向/反向）；垂直交叉的下层檐删除、上层保留**。新增 `RoofGeneratorTest.interleavedRoofFaceKeepsOnlySameLineEaveLayers`（该种子 `(-2,5)` 的下层檐必须移除）。
- 交错面（种子 `22825514818511939`）继续收口，按设计规则2 补两条：
  1) 檐对檐垂直交叉 = 谷底：上层檐改 `SOLID`，上方放 `tripwire`；下层檐删除，不再出现第二条平行楼梯条；
  2) （2026-12-12 20:24 纠正）设计口径是“**同一格屋顶方块与檐冲突时檐优先**”，不是删除下层坡面层；**允许檐压着非檐层**。已撤回删除非檐层的逻辑；同格冲突改为檐替换屋顶方块（不限山墙端）。
  验证：`interleavedRoofFaceKeepsOnlySameLineEaveLayers` 断言 `(-2,5)` 为 SOLID + tripwire、无下层檐。
- 最终部署：`GENERATOR_VERSION 25`，`mods/buildgen-1.0.0.jar` 458,028B，SHA256 `3dad199d…`（备份 `.bak-v24-20261212-2002`）。代码只动 `RoofEaves` 山墙端/叠檐与 `RoofGenerator` 层清理，未重写其他部分。

## 本批（t931）：新种子 22825514818511939 的三处檐问题

- 结构判断：独立屋顶与主屋顶附属屋顶的交错面。
- 错误2（同格檐/屋顶冲突）：**同一格上檐优先**，主屋顶檐替换同格屋顶方块，原屋顶方块保留为该列下层（`underRoofs`）；不再走“山墙端才允许”的窄条件。下层屋顶传 `eaveWinsOnSameRow=false`，保持原行为（同一格不替换）。
- 错误1（檐对檐谷底）：规则2 改为**所有屋面角色复用屋顶的 `plateauTowards` 判据**（对称谷或三面谷 → `SOLID`+tripwire）；并把谷底完整方块所在行延伸到同一行相邻的檐格（`mergeSolidValleyRows`，在规则2 与交错面清理后各跑一次）。
- 错误2 回归：用户种子 `(6,-6)` 顶层为 `EAVE` 且其下方保留屋顶块（142 处同格替换）。
- 错误1 回归：`RoofGeneratorTest.userSeedEavePriorityAndValleyFloorMatch` 断言同种子**没有任何檐楼梯与同层 `SOLID` 相邻**（谷底完整块连续）。
- 验证：`RoofGeneratorTest`/`LowerPlatformPlannerTest`/`T06WallEaveTest`/`TopRoofCoverageTest` 全绿；全量仅预存在 T1/T3。
- `GENERATOR_VERSION 27`；`mods/buildgen-1.0.0.jar` 458,416B，SHA256 `2319cdb9…`（备份 `.bak-v26-20261212-2056`）。

## 本批（t932）：撤回谷底行延伸，泛化同格檐优先

- 用户反馈 v27：大量红框新错误、黄框旧错误仍在，只有“屋檐谷底换整块”真修好。
- 红框根因：`mergeSolidValleyRows` 把谷底 `SOLID` 向同一行相邻檐延伸，正常檐台阶被整条改成整块（断纹）。**已删除该延伸**，规则2 只换谷底那一格。
- 错误2（黄框之一）：同格檐优先此前只对山墙端生效。现改为**任意檐对同格屋顶方块都优先**（主屋顶），原屋顶块保留为该列下层；下层屋顶仍不启用。
- 用户种子 `22825514818511939` 复核统计：檐压非檐层 **98 列**、谷底 `SOLID` **22** 个、tripwire **24** 个。
- 验证：`RoofGeneratorTest`/`LowerPlatformPlannerTest`/`T06WallEaveTest`/`TopRoofCoverageTest` 全绿；全量仅预存在 T1/T3。
- `GENERATOR_VERSION 28`；`mods/buildgen-1.0.0.jar` 458,057B，SHA256 `1ed98ae3…`（备份 `.bak-v27-20261212-2111`）。

## 最近收口（一行一条，细节查 git 历史）

- t916 门双开：入户 80%、室内/2F 25%，镜像铰链、保留第二列、2F 公共房间不再长多余门（实机确认左右侧已修正）；门外入户地板与 porch 地基已删除（交道路材质）。
- t915 角柱/天花板随裁剪对齐；屋顶规则2 分层（顶/under）、檐/坡谷、脊端跨檐、檐角排除（实机确认）；A3/B4C4/F1F3F4 用户复核判定已修复。
- t914 主屋顶投影 = 房间立方体、檐改后置共享阶段（实机确认：轮廓/脊高一致、山墙端正常、檐口完整）。
- t913 1F 下层屋顶四轮实机反馈收口：薄 L 合并（贴墙行按臂宽定级——1 格降 1、2 格不降；拐角两平面取低；自由边全部降檐）、檐角补齐、单坡端墙不内缩、房间矩形/角柱/天花板随裁剪、删除屋面以上结构、去掉架空层（`platform.floor` 露台板上的 L 必须从 70 起）。（实机确认）
- t912 檐口取局部坡面高度、薄片基行回檐口行、房间矩形/角柱/天花板随裁剪重算。
- t911 1F 屋顶：山墙端平面回到主体端行、檐口只补低边、薄突出平檐、单坡判据收窄。
- t910 1F 屋顶“主体不 +1、檐口后置”重做。
- t909 窗/门位/楼梯/25% 偏斜 + 2F 改为 1:1 复制与自由放置（实机确认）。
- t907 2F 外挑支撑重写：体块外凸角 + 1F 膨胀 2 格 + 角柱托架（背面贴柱）。
- t901 2F 天花板同步到 1F 机制、删除屋顶阁楼板。
- t900 斜面附属翼端山墙只填自由端墙平面。
- t899 屋顶楼梯朝向按自身片几何。
- t893 下移屋面列的天花板横木（E1）；t894 1F 独立屋顶山墙（B2/C2）。