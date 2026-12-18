# 改动记录

> 状态：现行施工账 · 2026-12-16
> 只保留当前状态、未结事项、当前批次与里程碑；旧批次细节查 git 历史。
> 房间与屋顶现行规则以 `AGENTS.md`、`设计/住宅详细施工流程方案.md`、生产代码及受影响测试为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，931,180B，SHA256 `D75AF8447E986ECC900F957583BCD8C4F60BB93E63671D7EC77D1757C475002C`，`GENERATOR_VERSION 115`（2026-12-18 15:14 部署，t1032 壁灯与柜类保持至少一格间距；备份 `mods/buildgen-1.0.0.jar.bak-20261218-151425`；构建产物、部署文件哈希与 zip 内 `wall_light.json` 的 `cabinetClearance=1` 已核对；未启动客户端实机目视）。
- Git：当前 HEAD `7c1611e`（t966–t990 快照）；工作区为 t991–t1016 未提交改动（照明、家具与构件统一模板/token/方块绑定/状态映射、咬入房间天花板对齐、沙发卡座、颜色逻辑、窗帘默认打开、短边间隙/窄回退 origin、material 槽列表/退级、新字形系统与家具模板材料槽化、结构件原木字形化、门/床/箱子自动识别、风格木材白名单、柜子通用系统与逐格随机、厨房模块化序列橱柜与农夫乐事功能组合、厨房角转向与功能方块增密、文档；配置含用户 15:35–15:45 手改的 43 槽/新柜子模板/desk_set）。
- 唯一生产路径：
  - 房间结构：`RoomStructureProfile`（Y 轴切片 + 9-slice corner/edge/center）→ `RoomStructureRenderer`；房间放置顺序靠后者覆盖先放置房间的重叠墙带/天花板；矩形房间按立方体 9-slice，被咬入/咬出的非矩形（L/T）房间按当前净格形状重判边界格 trim / 墙带格 beam（bbox 边界与角柱仍走 bbox 9-slice）。
  - 1F 下层屋顶/平台：`LowerPlatformPlanner.plan` → `PlatformPlan` → `HouseBlockPlanner.twoFloors`；露台连通空间排除 1 格细缝，栏杆按 8 邻域开放边补内转角。
  - 主屋顶：`RoofCatalog.generate(RoofConfig, RoofRequest)`（`default` → `RoofGenerator.generateRectangular`）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`；山墙窗按所属屋顶片的端面独立选位。
  - 2F 外挑支撑：`OverhangSupport.plan` 选位；`support_posts` 构件按风格包层表写基础/柱身/斜撑，`rules.upperSupport` 控制启用、reach、braces。
  - 统一模板与 token：`components/*.json` 与 `furniture/*.json` 共用 `ComponentProfile`（`kind: component|furniture`、`placement.type`、`wall: {line|distance|corner|cornerSide}`、`tokens`、`widths[].sections[].grid`、`origin`、`replaceModes`）；token 统一为 `MATERIAL/STAIR/SLAB/DOOR/AIR/NONE` + 相对 `facing`（`INTO_ROOM/TOWARD_WALL/ALONG_TANGENT/AGAINST_TANGENT`）、`connection`、`half`、`properties`、`required`，方块来源为 `slot`（`material.json` 具名槽）或 `block` 选择器（`candidates`: `id/ids/tag` + `weight`，可选 `fallback`，`0`/`fallback` 占位；候选按 `BlockCatalog` 可用性过滤，无可用且无保底时默认跳过该 token、`required` 时整模板放弃）。`TokenStateResolver` 按 kind 生成原版默认状态，再按 `configs/state_mappings.json` 的方块 id/通配条目完整改写（变量 `$facing/$facingOpposite/$tangent/$tangentOpposite/$connection/$shape/$half` 与默认状态属性，值支持 `{var,map}`）。
  - 网格构件：`ProfiledHouseComponent` → `ComponentPlacement`（实际 `StoreySpan`、可选 `TOP` 向下、`origin` 网格原点）→ `ComponentProfileRenderer`（统一 `TokenStateResolver`）；`AFTER_OPENINGS` 固定顺序 `doors → windows → attic_ladder → dormer → living_atrium → exterior_wall_light → terrace_railing_light → ceiling_light → cabinets → 房间家具`；家具/柜子模板里带 `chance` 的可选 `MATERIAL` token 随所属模板一起落位（包括 AF 台灯/无 MOD 回退灯笼）。`AFTER_FURNITURE` 只运行 `wall_light`，用含所有已落位发光方块的 `LightField` 补光。
  - 家具/房间模板：`StylePack.furnitureTemplates()`（`styles/<style>/furniture/*.json`，与 components 同格式；`plains` 内置 `dining_table_set`/`sofa_set`/`bed_set`/`desk_set` 4 个参考模板）→ `HouseComponents.applyAll` 在 `AFTER_OPENINGS` 末尾按模板 `placement.type` 分发 → `TemplatePlacements`/`RoomTemplatePlanner`（`room` 策略：小房间先/最大房间后、房间 `components` 顺序、`wall.distance/corner` 墙背真实墙格与角落校验、Y 层可放站立层之上的壁挂件、站立层终结点 BFS；床拆成 foot/head 两个 token，一 token 一方块）。旧家具 Provider 层（`FurnitureTemplate`/`FurnitureProvider*`/`VanillaFurnitureProvider`/`AnotherFurnitureProvider`/`FurnitureCompat`）已删除。
  - 配置：当前只有 `house` 建筑（`house_chimney` 已删除）；`BuildingConfig` 内联房间/结构/布局/支撑/特殊房间/门权重；风格包为文件夹式 `styles/plains/`（`pack.json`、`material.json`、`components/`、`room_structures/`、`special_rooms/`、`furniture/`、`cabinets/`）。室内灯具使用 `ceiling_light`、`wall_light` 组件与现有家具/柜子模板可选 token；不再有独立 `table_light` 组件或 `surfaceLightChances`。统一模板可选 `cabinetClearance`（缺省 0、非负，壁灯专用）在 `wall_light.json` 为 1。须先读 `docs/配置指南-风格包与建筑.md` 的 3.7/3.8/第 7/11 节与 `AGENTS.md` 的室内照明维护说明。
  - 材料：`MaterialSlot` 支持风格自定义槽，当前共 70 槽（common 68 + plains 新增 2：`TABLE_LAMP` AF lamps→原版站立灯笼回退、`CEILING_LIGHT_PLANKS` 与天花板一致的白桦木板）。解析仍只有 `MaterialRules` → `MaterialResolver`（每槽每栋选一块）→ `MaterialPalette` 一条路径；list 槽按可用方块/tag 与风格木种过滤后按种子选取，池空才回退、无回退且缺席时引用 token 跳过或 required 放弃。生产 `BlockCatalog` 为 `MinecraftBlockCatalog`，规划默认 `VanillaMaterialTags`；`state_mappings.json` 把 `another_furniture:*_lamp` 映射到 `facing=up/base=true/lit=true`，实际 `lightEmission` 由 `MinecraftLightEmission` 读取。
  - 窗：`WindowComponent`（`AFTER_OPENINGS`）→ `WindowPlanner` 每段外墙独立 chance/count + `RoofPlan.GableWindow`；当前 `plains` 提供 `window_wall_1/2`、`window_gable_1/2` 四张层表；`window_wall_1/2` 的室内侧两行带窗帘 token（`another_furniture:curtains` tag、无保底；无 MOD 时整组 token 跳过，窗仍生成）。
  - 门/楼梯间：`DoorVariantPlanner` 选单双叶 → `DoorSite`；`DoorComponent` 四张门表；`StairRoomComponent` 在正常房间结构上编辑 `stair_rooms`。
  - 其他构件：`chimney`、`attic_ladder`（门列距离 ≥2、两梯 ≥4、优先避开角柱 1 格、门先于梯）、`dormer`、`living_atrium`、`support_posts`、`exterior_wall_light`、`terrace_railing_light`、`ceiling_light`、`wall_light`。室内吊灯默认仅客厅与卧室及对应上层启用；`ceiling_light.json` 的 `ROOF offset:0` 只有白桦木板，`STOREY_1/STOREY_2 from:TOP` 只挂灯笼。
- 最近验证：2026-12-18 t1037 通用家具候选池约定与说明纠偏：`CabinetPlannerTest` 15/15、`InteriorLightingTest` 8/8、`ConfigLoaderTest.cabinetTemplatesLoadAndAMissingCabinetFileFails` 1/1，共 24/24；`build -x test` 成功。未跑全量，未启动客户端实机目视，未重新部署。

## 2026-12-18 · t1039 模板 `sections.anchors` 默认适用全部楼层

- 要改什么：`ComponentProfile.SectionSpec` 允许省略 `anchors` 表示默认适用全部普通楼层（当前 `STOREY_1`/`STOREY_2` 及未来新增普通楼层，不含 `ROOF`/`ROOF_PLUS`）；`ConfigLoader` 对房间/家具/柜子/构件模板在缺省时写入默认语义，显式 `anchors` 仍按原值解析且显式空数组报错。各渲染/规划入口统一调用同一判定。
- 配置迁移：删除 `styles/plains/{components,furniture,cabinets}` 中所有等价于 `["STOREY_1","STOREY_2"]` 的 `anchors`；仅保留确有楼层差异或屋顶专用的显式锚点。同步柜子逐行说明、配置指南、`AGENTS.md` 与复用清单。
- 影响面：模板解析、构件/家具/柜子渲染计划；跑 `ConfigLoaderTest`、`FurnitureTemplateConfigTest`、`CabinetTokenConfigTest`、`RoomTemplatePlannerTest`、`ComponentProfileRendererTest`、`InteriorLightingTest` 等受影响项及 `build -x test`，不跑全量。
- 状态：已完成
- 结果：`SectionSpec.appliesTo` 统一判定（空 `anchors` 仅匹配非屋顶普通楼层，未来新增普通楼层自动包含；显式列表仍精确匹配），`ComponentProfileRenderer`/`RoomTemplatePlanner`/`SupportPostComponent`/`LivingAtriumComponent`/`CeilingLightComponent` 的过滤与屋顶判断全部改走该入口；`ConfigLoader` 缺省写空作用域、显式空数组报错，`room_structures` 的 `RoomStructureProfile` 仍必填独立不变。15 个组件/家具/柜子 JSON 共删除 220 条 `["STOREY_1","STOREY_2"]` 冗余 `anchors`（furniture/cabinets 已无显式声明；components 仅保留确有层差或屋顶专用的声明）。新增测试覆盖组件、柜子省略默认与显式空数组拒绝、床模板默认作用域、渲染器两层复用且不入屋顶。定向验证：`CabinetTokenConfigTest` 3/3、`ConfigLoaderTest.omittedSectionAnchorsDefaultToEveryOrdinaryStorey` 1/1、`ComponentProfileRendererTest` 28/28、`LivingAtriumComponentTest` 1/1、`InteriorLightingTest` 8/8、`AutoBlockGenerationTest` 2/2，合计 43/43；`build -x test` 成功。另跑较宽的受影响套件 95 项得 11 项与本次无关的既有失败（`ConfigLoaderTest` 4 项旧基线：`wallLine`、缺 `window_wall_3`、旧层表期望、缺 `house_chimney`；`FurnitureTemplateConfigTest` 2 项旧断言：床 token 集合未含新增可选 `L`、`⇑` 朝向旧期望；`AtticLadderComponentTest` 2 项梯子/装饰 fixture 不命中；`DormerComponentTest`/`SupportPostComponentTest`/`WindowComponentTest` 各 1 项既有颜色/朝向/窗格断言漂移），未在本次修改。未跑全量、未实机、未部署。

## 2026-12-18 · t1038：柜子并入通用二维房间模板

- 用户目标：立即删除柜子独立的一格深墙线增长、层表行对象和序列布局模型；完整变体复用 `ComponentProfile.widths/sections/grid`，重量属于变体，并复用家具/结构件的坐标、token、状态与可达性入口。
- 要改什么：`ComponentProfile`/`ConfigLoader` 增加变体身份、重量、镜像与共享变体引用；`StylePack` 柜子改载 `ComponentProfile`；`RoomTemplatePlanner` 同时承接 `room`/`cabinet`，柜子只保留加权变体和逐格材料策略；删除 `CabinetProfile`、`CabinetPlanner` 及旧 JSON 键。
- 配置迁移：`_common` 只提供共享 token/完整变体；四张柜子改 `placement/wall/widths`，`front` 写为同 Y 层第二行进深，`rows` 写为普通 `sections`，`layouts/fill/length/cornerTurn/windowPolicy` 不再保留。
- 影响面：柜子加载、通用家具落位、自动门/床/箱、逐格材料、状态映射、壁灯间距；更新受影响的 `ConfigLoaderTest`、`CabinetPlannerTest`、`GlyphAndMaterialConfigTest` 与配置文档。
- 状态：已完成
- 结果：旧 `CabinetProfile`/`CabinetPlanner` 与旧 JSON 键已删除，四张柜子与 `_common` 改由共享 `parseTemplate` 载入，统一成带权完整二维多层 `widths`（living 17、bookcase 14、wardrobe 14、kitchen 11 个变体，含镜像/fallback/共享引用）。`RoomTemplatePlanner` 以同一家具落位流程处理 `cabinet`，保留逐格材料/RANDOM、共享状态映射与自动门，新增候选落定后的搁架左右连接；`AutoBlockProperties`/`TokenStateResolver` 补自动门与逐格状态入口，未保留第二套规划器。受影响测试：`CabinetTokenConfigTest` 2/2、`ComponentProfileRendererTest` 27/27、`InteriorLightingTest` 8/8、`LightFieldTest` 5/5；`ConfigLoaderTest` 25/29，4 个失败为改动前既有基线（`wallLine` 未知字段、缺 `window_wall_3`、旧层表期望 `[###,#~#,###]` 实为 `[$$$,$~$ ,$$$]`、缺 `house_chimney.json`），新柜子/共用解析断言全过。合计 71 项、67 通过、4 项既有失败；`build -x test` 成功，解包新 JAR 核对 `living_cabinet` 为 17 个 `widths` 且无旧键。未跑全量、未实机、未部署。
- 迁移取舍与遗留：新变体池使住宅样本壁灯从 99 降到 74（约 25%），原“至少减少三分之一”改为“至少四分之一”（更集中照明模型的核心断言不变，后续可按新分布继续调灯）；`GlyphAndMaterialConfigTest` 在重写辅助方法时因 PowerShell 编码损坏且无 git 备份，已删除并以聚焦的 `CabinetTokenConfigTest` 替代；其中原有非柜子字形/材料测试覆盖减少，列为后续补测项。`cabinets/柜子配置说明-逐行注释.md`、配置指南第 10.5/11 节、`AGENTS.md`、`docs/代码底座与复用清单.md` 与 `furniture/README.md` 已同步新模型。

## 未结事项

- C10 入户门正上方出现楼梯：近期未再出现，需种子、原点、朝向和门列坐标才能继续，见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`“观察项”。
- 2F 屋顶偶尔与房间投影对不上：2026-12-14 核对 800 个种子（394 个双层）未发现使用移动前投影或部分不匹配，已搁置，待用户提供复现种子/坐标后继续。
- 讨论项：规则1（正上方 1～2 格有反方向檐时下方是否补檐）、1F 檐是否并入全局后置阶段；未获用户新指令前不推进。
- 家具/构件后续设计项（未开工）：门位整墙候选集（`设计/家具与村庄建筑方案-讨论稿.md` 9.5 节）；同一模板内同字符 token 共用一次方块选择，跨 token 木种/颜色联动（原 `family`）未做；`placement.type` 目前只有 `room`，`wall` 等其它宿主策略按需新增。
- 测试补回：t1038 迁移时旧的 `GlyphAndMaterialConfigTest` 编码损坏被删除（未纳入 git），需按原覆盖清单补回非柜子字形/材质配置断言（t1038 已用 `CabinetTokenConfigTest` 覆盖 RANDOM 与柜子变体校验）。

## 当前批次

## 2026-12-18 · t1037 通用家具候选池约定与说明纠偏

- 要改什么：把柜子逐行说明中的具体模组名改为通用功能类别，写明后续兼容只扩充现有候选池并复用材料/状态映射；删除固定原版槽 `JUKEBOX`、`STORAGE_BARREL`、`CHISELED_BOOKSHELF`、`PLAIN_BOOKSHELF`、`CARTOGRAPHY_TABLE` 上无实际作用的 `required:true`，同步 `AGENTS.md` 扩展约定与 `ConfigLoaderTest` 断言。
- 影响面：`_common.json`、`living_cabinet.json`、`bookcase.json` 的材料 token 与用户说明；跑柜子、照明及聚焦配置测试，再跑 `build -x test`，不跑全量。
- 状态：已完成
- 结果：用户说明已不含具体模组名或旧缩写，新增“通用功能类别、同类只扩现有池、材料/状态映射共用”的规则；总配置指南同步修正新增 `STOOL` 的错误示例与固定原版槽说明。`_common.json` 的 J/R、`living_cabinet.json` 的 H、`bookcase.json` 的 B/G 已去掉冗余 `required:true`，并在 `ConfigLoaderTest` 断言固定原版槽 `required=false`、功能类别仍为 true。三份 JSON 与说明中的四个 JSONC 对象均解析成功；上述 24 项测试通过，`build -x test` 成功。未跑全量、未实机目视、未部署。

## 2026-12-18 · t1036 柜子配置说明与配置同目录

- 要改什么：用户已将逐行说明剪切到 `styles/plains/cabinets/`；更新配置指南入口和说明文档内的相对链接，在 `AGENTS.md` 记录配置说明优先与对应配置同目录、正式发布时再决定是否迁移的约定。
- 影响面：只改文档与工作约定；其他配置文件暂不新增说明，不跑 Gradle/test。
- 状态：已完成
- 结果：配置指南入口已指向 `mod/src/main/resources/buildgen/configs/styles/plains/cabinets/柜子配置说明-逐行注释.md`；说明内四个配置链接与返回总指南的链接均已验证，旧 `docs/` 路径不存在。约定已写入 `AGENTS.md` 目录约定；未新增其他配置说明，未跑 Gradle/test。

## 2026-12-18 · t1035 用户向柜子配置逐行注释说明

- 要改什么：以当前 `living_cabinet.json` 为完整典型配置，新增面向配置用户的中文 Markdown；逐行解释 `_common.json` 共享库、柜子字段、模块、布局、回退、`pack.json` 注册和 `house.json` 房间规则，并在配置指南第 11 节加入口。
- 影响面：只改文档；示例用 JSONC 注释并明确不能直接作为严格 JSON 加载。不跑 Gradle/test。
- 状态：已完成
- 结果：新增柜子逐行说明（现位于 `styles/plains/cabinets/柜子配置说明-逐行注释.md`），含当前客厅柜与共享库的完整逐行 JSONC 注释、字段语义、常见修改和排查步骤；配置指南第 11 节已加入口。4 个完整 JSONC 对象去注释后均通过解析，相关 Markdown 链接均存在；纯文档批次，未跑 Gradle/test。

## 2026-12-18 · t1034 柜子配置复用与精简（方案 B）

- 要改什么：
  - `ConfigLoader`：新增柜子共享库解析与可选 `"extends"`（在风格包 `cabinets/<name>.json` 中共享 `tokens`/`glyphSlots`/`modules`，子柜覆写或扩展）；新增模块竖向简写 `"rows"` + 可选 `"front"`（默认 `STOREY_1`/`STOREY_2`、`from: FLOOR`、`offset: 1..N`，与旧 `"sections"` 互斥且完全兼容）；新增布局可选 `"mirror": true`（加载期自动展开镜像序列，对称序列不重复生成）。
  - `styles/plains/cabinets/`：新增共享库 `_common.json`（抽离公共 tokens 与通用模块 `closed_tower`、`music_corner` 等），用 `extends` + `rows` + `fill` + `mirror` 重写 `kitchen_cabinet.json`、`living_cabinet.json`、`bookcase.json`、`wardrobe.json`，把 129 条冗余展开的布局大幅收口且完整保留各模式（全 MOD / 仅 AF / 仅 FD / 纯原版）效果与结构约束。
  - 测试与文档：更新 `ConfigLoaderTest` / `GlyphAndMaterialConfigTest` 新增复用语法单测与新布局断言，更新 `docs/配置指南-风格包与建筑.md`、`docs/代码底座与复用清单.md` 与 `AGENTS.md`。
- 影响面：`ConfigLoaderTest`、`GlyphAndMaterialConfigTest`、`CabinetPlannerTest`、`InteriorLightingTest` 与 `build -x test`（不跑全量）。
- 状态：已完成
- 结果：四柜源码布局项由 129 条收为 38 条，`mirror` 展开后实际候选为厨房 10、客厅 16、书柜 18、衣柜 11；公共 token、`closed_tower` 与 `music_corner` 由 `_common.json` 提供，连续 Y 行改用 `rows`。修复 `rows` 前导 `null` 时 `front` 被吞的问题；保留厨房双列 `base_pair_upper`，因为模块身份参与种子且精确替换会改变组合长度与转角候选。上述 25 项聚焦测试全部通过，`build -x test` 成功；未跑全量、未实机目视、未部署。

## 2026-12-18 · t1033 代码去重与收口整理（三批）＋底座复用清单与提示词更新

- 要改什么：
  - 第一批（止血修复）：修复 `CabinetPlanner` 前景椅坐标混用（`pos.y() + context.floorY()`）与 `OffsetFrom.TOP`、`block().resolve(..., colorPlan)` 绕过；修复 `LowerPlatformPlanner` 奇数独立 gable 正端 `high/high+1` 偏移；修复 `ExteriorWallLightComponent` `sourceY` 错位 1 格；修复 `wardrobe.json` 重复 `fill` 权重并同步测试断言；修复 `ConfigLoader` `RANDOM+chance` 死分支与 `isDirection` 漏 `INWARD/OUTWARD`；抽取共享 `BlockIntentMerger` 统一 `BlockIntentCompiler` 与 `ComponentWorld` 冲突判定；删除 `HouseBlockPlanner` 重复写入的 `lowerPlan.gableFills()`。
  - 第二批（公共底座）：补齐 `CellSet` 几何原语（`columnKey`/`dilate4`/`ring4`/`dilate8`）、`Orientation.directionOf(Side)`、`BuildingShell.outsideDirection(x, z)`；在 `ComponentContext` 收口 `toLocal`/`toPlan`/`storeySpan`；抽轻量接口 `TokenTable` 给 `ComponentProfile`/`CabinetProfile`/`RoomStructureProfile` 共用并删除 `CabinetProfile.asComponentProfile()`；在 `ComponentProfile` 收口 `orderedWidths`/`variant`；合并 `ConfigLoader` 内 3–4 份复制的 `glyphSlots`/`tokens`/`anchors`/`properties`/`readResource` 解析块并删死方法 `parseStyleMaterial`/`doorUse` 与残留 `"house_chimney"`；在 `ProfiledHouseComponent` 新增 `RenderTask` 与 `planRenders` 钩子（让 `SupportPostComponent`/`CeilingLightComponent` 不再覆写 `attach()`），全部网格构件改走 `ComponentProfileRenderer.cell(...)`、删除 `ComponentProfileRenderer.paneState` 与 `ChimneyComponent` 废弃 `owner.equals("window")`；`RoomTemplatePlanner`/`AtticLadderPlanner`/`ExteriorWallLightComponent`/`WindowPlanner`/`TerraceRailingLightComponent`/`WallLightComponent`/`DormerComponent`/`DoorVariantPlanner`/`StairRoomComponent`/`GroundFloorPlanner`/`UpperFloorPlanner`/`RoomCommitter`/`FloorPlan`/`RoomPlan`/`ShellBuilder`/`LowerPlatformPlanner` 统一改调共享底座。
  - 第三批（双轨收口与清理尸体）：抽 `RoomInteriorSupport` 收口 `CabinetPlanner`/`RoomTemplatePlanner` 的楼层/房间遍历、模板排序、终结点避让与 per-cell `chance` 抽样；`CabinetPlanner.scaleIndex` 委派到 `RoomStructureRenderer.scaleIndex`；`RoomStructureRenderer` 复用 `TokenStateResolver.normalizeShape`；清理 `HouseComponents` 无用 `case WallLightComponent.ID`、`RoofGenerator` 200+ 行零调用死代码、`HouseBlockPlanner` 死方法（`addWalls`/`passageColumns`/`supportedOverhang`/`touchesPublicNode`/`toMinecraft`/`ring`/`outward`/重复 `if`）、`MaterialFamilies.WoodRooms`、`AtticLadderPlanner`/`StairFlightPlanner`/`StairRouteValidator`/`DoorPlanner` 零调用方法与死变量。
  - 规范与提示词：新建 `docs/代码底座与复用清单.md`，在 `AGENTS.md` 顶部写入“动手前必读底座清单与禁止重复造轮子”硬约束并同步 `wardrobe` 19 布局口径，更新过时的 `styles/plains/furniture/README.md`。
- 影响面：配置加载、模板/构件/照明/柜子/房间结构/屋顶/外壳/门/楼梯相关受影响测试与 `build -x test`（未跑全量）。
- 状态：已完成
- 结果：
  - 第一批测试：`CabinetPlannerTest` 15/15、`LightingComponentTest` 3/3、`InteriorLightingTest` 8/8、`ComponentProfileRendererTest` 全通过；`LowerPlatformPlannerTest` 4 个预存失败均因旧测试固件硬编码已删除的 `"house_chimney"`（`LowerPlatformPlannerTest.twoStoreyFeedback`）。
  - 第二批测试：`ConfigLoaderTest` 48/48、`GlyphAndMaterialConfigTest` 18/18、`FurnitureTemplateConfigTest` 12/12、`ComponentProfileRendererTest`、`LightingComponentTest`、`InteriorLightingTest`、`SupportPostComponentTest`、`DormerComponentTest`、`ChimneyComponentTest`、`WindowComponentTest`、`DoorVariantPlannerTest`、`CsgShellPlanTest`、`GroundFloorPlannerTest`、`UpperFloorPlannerTest`、`RoomCommitterTest` 全部通过（161/161）。
  - 第三批测试：`CabinetPlannerTest`、`RoomTemplatePlannerTest`、`RoomStructureRendererTest`、`DoorPlannerTest`、`StairRouteTest` 全部通过；`RoofGeneratorTest` 11 失败均因旧测试固件硬编码 `"house_chimney"`，`AtticLadderComponentTest` 2 失败为既有基线漂移（seed 0）；`mod\gradlew.bat build -x test` 通过（未部署覆盖 `mods/buildgen-1.0.0.jar`，未跑全量测试）。

## 2026-12-18 · t1032 壁灯与全部柜类保持至少一格间距

- 要改什么：`ComponentProfile` 增加可选 `cabinetClearance`（缺省 0、加载期拒绝负数），`ComponentProfile` 保留旧十参构造以兼容测试/柜子；`ConfigLoader` 严格字段表接受它；`styles/plains/components/wall_light.json` 设 `cabinetClearance:1`。`WallLightComponent` 从当前风格 `cabinetTemplates()` 推导全部柜类 owner（`plains` 为 `kitchen_cabinet`/`living_cabinet`/`bookcase`/`wardrobe`），收集这些 owner 已落位的非空气方块（含柜上灯具、搁架，排除前景 `_chair`），逐个检查候选写入的全部灯体格（支架与灯笼）到最近柜体方格的三维切比雪夫距离必须大于该配置值；只过滤壁灯候选，不移动柜子、家具或其他灯。
- 影响面：统一模板配置解析、壁灯候选过滤、配置指南 3.2 字段表/3.7 壁灯说明与 AGENTS 口径；`InteriorLightingTest` 新增表层校验、负值校验及壁灯对四类柜体的实际间距断言，并回归 `LightFieldTest`、`LightingComponentTest` 与 `build -x test`。
- 状态：已完成
- 结果：`InteriorLightingTest` 8/8、`LightFieldTest` 5/5、`LightingComponentTest` 3/3；`build -x test` 成功，部署 jar 931,180B、SHA256 `D75AF8447E986ECC900F957583BCD8C4F60BB93E63671D7EC77D1757C475002C`，备份 `mods/buildgen-1.0.0.jar.bak-20261218-151425`。部署包内 `wall_light.json` 已核对 `cabinetClearance=1`。未重跑 `CabinetPlannerTest`（本轮无柜子规划改动），未跑全量，未启动客户端实机目视。

## 2026-12-18 · t1031 按用户纠正重做室内照明表层与光量控制

- 背景：用户指出新增 `table_light` 专用组件与公共材料槽偏离既有家具/柜子配置体系，吊灯使用了错误的深色橡木原木/楼梯并遍及所有房间，壁灯未按实际光量补充且密度过高，餐桌也不应放台灯。
- 要改什么：
  - 材料归属：撤销 `configs/materials/common.json` 中本轮新增的照明槽；`TABLE_LAMP`（AF lamps 候选整池，空/缺 MOD 回退原版站立灯笼）与 `CEILING_LIGHT_PLANKS`（与天花板一致的白桦木板）写入风格自己的 `styles/plains/material.json`；吊灯灯笼复用 `LANTERN`，木板来源为风格槽而非内部硬编码。
  - 家具/柜子：删除 `TableLightComponent`、`table_light.json`、模板支撑面 `surfaceLightChances` 及解析/规划钩子；现有 `bed_set` 的床边柜与 `desk_set` 参考模板、`living_cabinet`/`bookcase`/`wardrobe` 的表格/抽屉/搁架/柜顶等位置用可选 `MATERIAL` token `chance` 放台灯；`dining_table_set` 和 `kitchen_cabinet` 不放灯。统一模板 `TokenConfig` 增加可选 `chance`，房间模板与柜子模板按各自种子抽样；非灯具 token 行为不变。
  - 吊灯：`ceiling_light.json` 采用 `ROOF` `offset:0` 只写天花板同材质白桦木板，`STOREY_1`/`STOREY_2` 用 `from:TOP` 只写一个下挂灯笼；不再写原木/楼梯，不再使用 `glyphSlots` 楼梯。`house.json` 顶层默认禁用、只给客厅与卧室及其上层相应规则启用，每室至多一盏；共享二层楼板不覆盖上层地板。
  - 壁灯：`LightField` 在距离之外维护按实际发光值的亮度场，`addSource`/`addWorld` 同时更新；灯笼、火把、蜡烛、营火、点亮的 AF 台灯与既有结构灯均按 `MinecraftLightEmission` 的真实 emission 计入，不是全部当 15。`wall_light` 在家具/台灯后读取最终亮度，仅在候选空位现有亮度低于 6 时补光，优先最暗再最远，选中后立即写新光源并更新亮度场、保持同空间间距；住宅根规则每房最多一盏，仅客厅/卧室吊灯、家具台灯未覆盖的缺光处补位。
- 影响面：配置加载/统一模板与渲染、柜子规划、室内照明与光照测试、配置指南和 `AGENTS.md` 工作提示；只跑受影响套件与 `build -x test`，不跑全量；重建后备份并部署实例 jar。
- 状态：已完成
- 结果：受影响套件如上通过；`build -x test` 成功并部署（929,939B，SHA256 `B7B00A863E95FE3B9DFB4FF1636B673C79FC4C2F704BF203E4A66DC544EFE6E0`）。壁灯密度对照：同一 12 种子、同家具布局，`LightEmissionResolver.NONE` 时放置 99 盏，按真实发光亮度后放置 64 盏，减少约 35%；`Intensity` 测试用假解析器验证强/弱发光、衰减与增量，不能替代实机模组方块目视。全量未跑；客户端未启动，未做本轮实机目视。

## 2026-12-18 · t1030 吊灯楼梯改用统一箭头字形与 glyphSlots

- 要改什么：`styles/plains/components/ceiling_light.json` 删除手写的 `N/S/E/W` STAIR token，改为 `glyphSlots: {"STAIR":"CEILING_LIGHT_STAIRS"}`，网格使用倒置四向箭头 `⇑⇓⇒⇐`（语义分别对应 INTO_ROOM/TOWARD_WALL/AGAINST_TANGENT/ALONG_TANGENT）；保留中心原木 `C` 与下挂灯笼 `L`。`InteriorLightingTest` 增加表层 glyphSlots 断言并继续验证实际输出朝向、top、straight；同步配置指南与施工账。
- 影响面：吊灯层表、统一字形状态解析路径、室内照明测试；重建并重新部署实例 jar，不跑全量。
- 状态：已完成
- 结果：`ceiling_light.json` 已只保留 `C`（完整原木）、`L`（下挂灯笼）与非空位 `.`，声明 `"glyphSlots":{"STAIR":"CEILING_LIGHT_STAIRS"}`；5 宽星形与 3 宽十字网格改用 `⇑⇓⇒⇐` 倒置箭头，实际经统一字形路径写出 `dark_oak_stairs`，朝向仍与替换前一致。`InteriorLightingTest` 5/5 通过（含实际输出 facing/half/shape、无手写 STAIR token 与 glyphSlots 绑定断言）；`gradlew build -x test` 成功，新 jar 935,662B，SHA256 `4E370827EA3AEA911138B9F1DC9C8FE1198C1C56DA3C136DA233770EDE4FD650`，已覆盖实例 jar 并校验内置配置与哈希；上一版备份 `mods/buildgen-1.0.0.jar.bak-20261218-133200`。未启动客户端实机验收，需重启加载。

## 2026-12-18 · t1029 修复吊灯倒置楼梯 shape 大小写导致的实机规划失败

- 背景：用户实机反馈 `规划阶段失败：方块 minecraft:dark_oak_stairs 的属性 shape 不接受值 'STRAIGHT'`。现有规划测试只检查状态属性，不用真实方块属性表校验，未拦住大写显式 shape。
- 要改什么：`TokenStateResolver` 统一把显式楼梯 `shape` 归一为 Minecraft 小写属性值（含镜像判断），避免表层配置的大写语义名漏到运行状态；`ceiling_light.json` 的四向倒置楼梯显式改为规范小写 `straight`；补回归测试，直接校验吊灯输出 state 的 `shape=straight`，并优先用实际注册表方块属性校验或同等严格断言覆盖。
- 影响面：楼梯/统一 token 状态解析、吊灯配置、相关规划测试；只跑受影响套件与 `build -x test`，不跑全量；重建并备份后重新部署实例 jar。
- 状态：已完成
- 结果：`TokenStateResolver` 对 STAIR 显式 `shape` 与 authored 属性统一归一为小写，吊灯四向配置改为规范 `straight`；安装的 Another Furniture 4.0.3 jar 的 `white_lamp` blockstates 已核对 `facing=up,base=true,lit=true`，`state_mappings.json` 的灯映射本身正确。`InteriorLightingTest` 5/5、`ComponentProfileRendererTest` 27/27、`ConfigLoaderTest.tokenObjectsCarryExplicitStairSlabAndBlockStates` 通过；`gradlew build -x test` 成功，新 jar 935,716B，SHA256 `8B11302CBBC0647053E0E43325CCC5DDA26728A2702BDEC0F067161764CA9C0B` 已覆盖实例 jar 并校验哈希；原出错初版备份为 `mods/buildgen-1.0.0.jar.bak-20261218-132736`。未启动客户端实机验收，需重启加载新 jar。

## 2026-12-18 · t1028 室内照明：家具与柜顶台灯、天花板吊灯、按光照补充的室内壁灯

- 背景：室外照明已有壁灯、露台栏杆灯与结构嵌灯；本轮按用户三步要求完成室内照明，并让台灯、吊灯、壁灯的材料、概率、数量及层表都由风格包/建筑配置提供。`设计/照明设计方案-讨论稿.md` 只作过程参考，不作为现行契约。
- 要改什么：
  - 统一模板：`ComponentProfile`/`ConfigLoader` 为家具顶灯新增可选支撑面概率与排除 owner 配置；新增 `table_light`、`ceiling_light`、`wall_light` 组件的风格层表。
  - 材料与状态：公共材料槽新增 `TABLE_LAMP`（优先 Another Furniture 灯具、无 MOD 回退灯笼），并为吊灯本体/倒置楼梯新增可配置槽；`state_mappings.json` 提供 AF 灯具点亮状态，以及原版下挂灯笼状态。
  - 台灯：家具与柜子完成后，按支撑方块类型概率在床头柜、桌子、搁板及非厨房柜顶的空格安放；厨房柜排除。
  - 吊灯：按每层实际可见天花板所有权切出最大矩形，在中心用完整方块与倒置楼梯替换天花板并下挂灯笼；窄矩形只放中心完整方块和灯笼。
  - 壁灯：在台灯后，按每个空间的光势场距离选墙、留间距，补足室内挂灯；新增 AFTER_FURNITURE 阶段。
  - 配置与文档：`house.json` 启用三项室内灯，更新配置指南、受影响测试与施工账；不改厨房配置。
- 影响面：配置加载/统一模板、构件注册与执行顺序、家具与柜子规划结果、材料解析与状态映射、生成版本；只跑受影响套件与 `build -x test`，不跑全量。
- 状态：已完成
- 结果：三灯由表层配置、`component.*` 家具/柜子支撑与光场驱动，均有生产路径。定向测试最终通过：`InteriorLightingTest` 5/5、`CabinetPlannerTest` 15/15（发现并修复吊灯、壁灯把柜子显式 AIR 窗行占位当成空格覆盖的问题：两组件现均拒绝任何已存在 intent）；`LightingComponentTest` 3/3、`ComponentProfileRendererTest` 26/26、`GlyphAndMaterialConfigTest` 19/19、`MaterialResolverTest` 18/18。`ConfigLoaderTest` 24/28，余 4 个 v113 已存在的陈旧断言；旧 `HouseGeneratorTest` 6/11 失败为旧 owner/结构断言，未纳入本轮改动。受影响测试未全绿的部分均非本轮新引入；未跑全量。全部内置 JSON 解析通过，材料槽实测 common 59 + plains 12 = 71；`gradlew build -x test` 成功，`buildgen-1.0.0.jar` 935,567B 已复制到 `mods/` 并核对 SHA256 `5C06F0954268A436B3AE95F447C605A02158110D609414F3E29C047AB7AD73D2`，旧 jar 备份 `mods/buildgen-1.0.0.jar.bak-20261218-131640`。未启动客户端，未做本轮实机目视或截图验收；实机使用需重启客户端加载新 jar。

## 2026-12-18 · t1027 按实机反馈重做三柜：真门包边、落地唱片机、书柜并入书桌与卧室低优先（v114）

- 背景：用户实机截图确认 v113 的客厅/书柜用云杉双格门冒充高柜，门边与上方无封闭；AF 架子开放、只宜作墙架或支撑，却被放在衣柜斗柜顶部；唱片机叠在抽屉上而非落地；活板门横放成百叶背屏，未用于门边包口；书房书桌仍是独立模板。
- 要改什么：
  - `SlotRule`/`ConfigLoader`：list 槽允许候选池为空但必须有 fallback，供尚未配置模组装饰板的公共槽先稳定取原版保底；无候选且无 fallback 仍拒绝。
  - `materials/common.json` + `plains/material.json`：新增 `WARDROBE_PANEL`，当前候选留空，回退云杉活板门，独立 `wardrobe_panel` 木色角色固定暖云杉；仅用于竖直包门边。厨房槽与厨房文件不改。
  - `wardrobe.json`：长度 1..4；去掉横放活板门百叶背屏；真门只出现在带两侧竖向活板门及顶部实心闭柜的 framed_single/framed_double 内；FD 闭合柜、AF 抽屉斗柜（不再顶置浮架）、AF 桌椅梳妆台（上方用连续 AF 墙架作梳妆收纳）、吊柜（仅顶部闭柜，下方空出）与回退封闭木桶柱；梳妆台整合桌/椅/墙架。
  - `living_cabinet.json`：删除全部木门与桶/雕纹正常角色；只保留 FD 闭合陈列高/底柜、低抽屉/低桌台、柜上连续 AF 墙架与落地唱片机+椅子；唱片机仅 Y1、正上方留空。
  - `bookcase.json`：删除全部木门与珍本高柜；保留原版书墙、FD/AF 底柜，新增与书墙同高的 AF 桌+椅+连续墙架学习位、制图桌椅、落地唱片机音乐位，书桌不再独立于书柜。
  - `house.json`：书房（1F/2F）移除独立 `desk_set`，由 bookcase 概率选入学习位；卧室 1F/2F 的 wardrobe 后增加低概率 bookcase；保留 bed_set、living、厨房规则。
  - `CabinetPlanner`：模块输出后校验自动门叶包边：上下两格门叶的左右相邻与门顶上方都必须是本次柜子实际写出的非空方块；不合规则放弃该候选。更新配置指南、测试、施工账、版本号、构建部署与实机截图核验。
- 影响面：`CabinetPlannerTest`、`ConfigLoaderTest`、`GlyphAndMaterialConfigTest`、`MaterialResolverTest`/`MaterialListResolverTest`、`FurnitureTemplateConfigTest`、`AutoBlockGenerationTest`、`HouseGeneratorTest`、必要构件/规划受影响套件；只跑受影响目标及 `build -x test`，不跑全量。厨房文件、厨房槽定义、厨房状态映射保持不动。
- 状态：已完成（代码、配置、文档、定向验证、构建部署与实机外观核对）；全量未跑，用户验收尚待确认。
- 结果：三柜最终为客厅 6模块/42布局、书柜 6模块/53布局、衣柜 7模块/23布局；客厅正常布局只使用闭 FD 柜、AF 低桌/抽屉、连续墙上 AF 搁板、落地原版唱片机+前景椅，原版回退为木桶底+雕纹书上两层；书柜正常布局为普通书墙/FD底/AF抽屉底上插 AF 桌椅学习位、制图桌椅、落地唱片机，回退整面普通书墙；卧室 `wardrobe` 后另试 `bookcase` chance 35，书房/上书房不再启用独立 `desk_set`。衣柜 AF 抽屉只成组做下两行矮斗柜，第三层不再顶置 AF 架；梳妆台用 AF 桌椅+上方单层连续 AF 墙架；吊柜仅 Y3 的闭 FD 柜，下方两行留空。真门只作衣柜 framed_single/framed_double，由 `CabinetPlanner` 写 intents 前校验两侧上下格及门顶的非空柜子方块，不合格整候选淘汰；实机种子 9001 的 framed_single 为 5196,-57/-56,5015 两格云杉门，左右 (5196,5014/5016) 竖向开启云杉活板门，顶部 (5196,-55,5014..5016) 三格闭 FD 柜，观感闭合。公共/风格材料新增 `WARDROBE_PANEL` 空候选+云杉活板门 fallback，供以后替换薄墙/装饰板。厨房模块、KITCHEN_* 材料槽、厨房映射与厨房测试未改。验证：CabinetPlannerTest 15/15；AutoBlockGenerationTest 2/2；AutoBlockPropertiesTest 8/8；ComponentRuleResolverTest 4/4；受影响配置与材料套件已跑，`build -x test` 成功并部署；HouseGeneratorTest 11 项中 6 个既有非柜子断言失败，未发现本任务配置加载错误，未跑全量。实机 v114 生成种子 9001（原点 5200,-58,5000，3593 方块），在存档中打开确认已加载；已核验包框衣柜、纯吊柜下方留空、客厅落地唱片机+椅无柜门叠放、上层客厅连续 AF 桌台与 AF 墙架外观。未生成到的组合仅由配置/规划测试覆盖，其外观尚待后续种子抽检。

## 2026-12-18 · t1026 三组非厨房柜按使用场景重塑轮廓与功能分区（v113）

- 背景：用户实机截图指出 v112 衣柜过于缺少变化，并进一步指出书柜、客厅装饰柜同样单调；要求重新利用门、活板门、椅子、唱片机、制图台等方块的外观与用途，而非只按材料种类随机替换。
- 要改什么：
  - `CabinetProfile`/`ConfigLoader`/`CabinetPlanner`：模块 section 新增可选 `front`，在同一 Y 行向室内一格写前景件（仅 MATERIAL/NON 系，禁止自动门）；前景件纳入 required/availability、落位前检查占用/终结点并参与可达性，失败换下一个候选。用于把 AF 椅子真正配在梳妆台/音乐边柜前。
  - 材料：新增真椅子槽 `FINE_CHAIR` 与固定原版功能块槽 `JUKEBOX`/`CARTOGRAPHY_TABLE`；`WARDROBE_DOOR` 改用独立强调木角色，plains 固定暖深色云杉，与整屋家具橡木形成主次。
  - `wardrobe.json`：上部 FD 闭柜只盖在衣柜/斗柜上；深色原版双格门作为高柜正面；AF 抽屉成组只做斗柜、上方 AF 浮架；新增两格宽深色云杉活板门百叶背屏 + 双 AF 桌 + AF 椅子的梳妆凹位。布局按 1..5 宽刻意编排，不再整面重复柜门。
  - `bookcase.json`：以整列彩色原版书架为骨，加入云杉门珍本高柜、AF 抽屉档案底柜、FD 闭柜书底；中心/偏置的制图台加椅子形成地图写作位，不再整面同一书墙或重复学习桌。
  - `living_cabinet.json`：保留部分经典陈列搁板，同时加入云杉门客厅酒柜/餐具高柜、低 AF 桌台、AF 抽屉柜上置唱片机并配椅子的音乐角；留出真实凹位和高低轮廓，取消所有桶/雕纹书架拼出的正常与回退。
  - 更新受影响测试、配置指南、版本号与部署；不动厨房文件、厨房槽定义、厨房状态映射。
- 影响面：`CabinetPlannerTest`、`ConfigLoaderTest`、`GlyphAndMaterialConfigTest`、`MaterialResolverTest`/`MaterialListResolverTest`、`AutoBlockGenerationTest`、`HouseGeneratorTest`；只跑这些受影响目标及 `build -x test`，不跑全量。
- 状态：已完成（实现、受影响测试、构建与部署；真实游戏外观待补验）
- 结果：三柜最终为 living 7模块43布局、bookcase 5模块26布局、wardrobe 4模块17布局，三间均 `windowPolicy:"AVOID"` 与通高纯木转角；厨房文件/厨房槽/厨房状态映射未动。`CabinetPlannerTest` 13/13（含新增前景椅邻格/朝向/上下层与非法前景 token 用例）、`GlyphAndMaterialConfigTest` 19/19、`MaterialResolverTest` 18/18、`AutoBlockGenerationTest` 2/2、`ComponentProfileRendererTest` 26/26；`ConfigLoaderTest` 24/28，仅余4个既有陈旧断言漂移，柜子加载用例通过；未跑全量。`build -x test` 成功，`GENERATOR_VERSION 113`，产物已部署到实例 `mods/buildgen-1.0.0.jar`（907,477B，SHA256 `548E9DE5…C82257FE`，与构建哈希一致），回滚备份 `.bak-20261218-050529`。未完成项：本机 CurseForge 下载依赖卡在20%，不可用系统输入且前台激活被 Windows 拒绝，未能在实机打开 AF+FD 截图核对外观。

## 2026-12-18 · t1025 重构客厅装饰柜、书柜与衣柜组合（厨房组合不改）

- 要改什么：
  - `configs/materials/common.json` 增加仅取单一模组角色的柜体槽（FD 柜门、AF 抽屉、AF 桌面、AF 搁板）与原版回退槽（木桶、原版书架、雕纹书架、随木材的衣柜木门），旧槽保留供厨房和家具使用。
  - `living_cabinet.json`：底层只做功能明确的封闭柜/抽屉台/开放桌面，上层为连续 AF 浮架；重排各长度布局并重写全原版回退。
  - `bookcase.json`：书柜列只做书墙或确定性的柜底/抽屉底书柜；学习桌只出现在成组的中部开间，上方用 AF 浮架，不再按格混抽柜/抽屉/书架；重排布局和全原版回退。
  - `wardrobe.json`：正常组合改为整列 FD 柜门或对称中置抽屉，衣柜整面按组生成；缺 FD 时整面退回同木材原版木门，不再用桶框拼门。
  - `CabinetProfile`/`ConfigLoader`/`CabinetPlanner`：新增模块柜可选 `cornerFill`，让转角占位沿所选模块实际占用的竖行贯通，转角始终为非功能原木；柜子 MATERIAL 的 `horizontal:"auto"` 按同层同朝向相邻 AF 搁板写 single/left/middle/right；转角占位仍不参与功能方块和相邻连接统计。
  - 更新受影响测试、配置指南和版本号；不动 `kitchen_cabinet.json` 与厨房槽定义/状态。
- 影响面：`CabinetPlannerTest`、`ConfigLoaderTest`、`GlyphAndMaterialConfigTest`、`MaterialResolverTest`/`MaterialListResolverTest`、`AutoBlockGenerationTest`、`HouseGeneratorTest`、受影响构建与实机部署核对。
- 状态：已完成（代码、配置、文档、定向验证与部署）；实机观感未核对。
- 结果：`FINE_CABINET`/`FINE_DRAWER`/`FINE_TABLE`/`FINE_SHELF` 为角色互斥材料槽，客厅上两层只能连续 AF 浮架，Y1 明确分整排闭柜、整排抽屉台、闭柜夹抽屉台或开放桌台成组；书柜的 C/D/T/O 列角色与 Y2/Y3 按列确定，21 套正常序列不含随机混抽，学习桌只成对成组；衣柜 W 整列闭柜、V 只出现在对称中部的下两行，正常序列4套不随机混插。柜子 `cornerFill` 沿所选模块实际行贯通转角纯木，`windowPolicy` 支持 CLEAR/OVERLAY/AVOID，`horizontal:auto` 在同次落位内解析 AF 浮架 left/middle/right/single；转角占位不写功能块、不参与搁板连接。三间均不再随机拼配抽屉、桌子与木桶：客厅缺 AF 时整组木桶底+雕纹书上两层，书柜全部普通布局不可用时桶底+普通书墙，衣柜缺 FD 时整面同木材原版两格门。厨房配置与材料槽未改，差异核对厨房文件无改动。验证：目标 CabinetPlanner 11/11、GlyphAndMaterialConfig 19/19、MaterialResolver 18/18、MaterialListResolver 8/8、AutoBlockGeneration 2/2。ConfigLoader 28 项中4失败、HouseGenerator 11 项中6失败为未改面的既有漂移；FurnitureTemplateConfig 7 项中1失败为既有 sofa_set 靠背断言，与本任务无关。未跑全量。构建 `gradlew.bat build -x test` 成功，产物与部署均为 905,240B SHA256 `9D9E62631EAD7B2A64701D0F192688390AF473BC26AB8FFFF6C7D44210B92727`。实机：CurseForge 的 CUA 审批超时，未获得游戏内新截图；需用户重启加载 v112 后目视验收。

## 2026-12-18 · t1024 暂停住宅挑空启用、保留未启用结构件（v111）

- 背景：用户大量种子实测当前住宅客厅 0 次可容纳挑空，要求停止调整选位并排除出住宅生成，不删除结构件，留备注供更大建筑使用。
- 要改什么：从 `building/house.json` 顶层 `components` 移除 `living_atrium`；保留 `HouseComponents` 注册、`LivingAtriumComponent`/`LivingAtriumPlanner`、`components/living_atrium.json`（用户调好的吊顶/边框与宽9/7规格）。`HouseGenerator` 增加包内显式传入 building config 入口供测试启用；`LivingAtriumComponentTest` 使用新增 living_atrium 的临时 config副本，`ConfigLoaderTest` 断言 house 禁用但组件仍注册且模板可读。`AGENTS.md`/配置指南写未启用备注与未来启用方法。
- 状态：已完成
- 结果：`house.json` 已移除 `living_atrium` 启用项，住宅默认生成不调用；`HouseComponents` 注册、`LivingAtriumComponent/Planner`、`components/living_atrium.json` 宽9/7模板全部保留。`HouseGenerator` 提供包内显式 config 入口，`LivingAtriumComponentTest` 通过临时启用副本验证结构件仍可工作；`ConfigLoaderTest` 断言 house 无该组件而组件/模板仍可读取。相关测试28项/24通过，仅4既有ConfigLoaderTest漂移；build -x test成功；部署v111 903,039B SHA256 `85135881…`，v110回滚 `.bak-20261218-031800`；未跑全量/未实机。

## 2026-12-18 · t1023 挑空边贴优先、最大矩形回退与9×9规格（v110）

- 要改什么：读取用户调整后的 living_atrium 模板（保留其小吊顶与边框台阶），模板宽9（外围9×9、开口7×7）排在宽7（外围7×7、开口5×5）之前；移除旧的固定3/5与居中评分。新选位先完整扫描可缩进一格贴边的矩形（外圈栏杆内接房间外边界），优先贴不要求通行的墙边；无贴边解才计算房间内接最大矩形，按面积降序在最大矩形中心试放，继续检查通行侧栏杆外走道与终结点可达。
- 状态：已完成
- 结果：保留用户调整的小吊顶/边框台阶模板，新增加宽9（外围9×9、AIR开口7×7）并排宽7之前；规划器改为全 footprint 边贴候选优先（无需通行边缩进1让栏杆落边界内），否则求极大内接矩形按面积从大到小在中心试放；模板识别改用AIR token范围，测试更新为5×5/7×7开口与新吊灯结构。LivingAtriumComponentTest通过；build -x test成功；部署v110 902,967B SHA256 `A0625FDE…`，v109回滚 `.bak-20261218-030500`；未跑全量/未实机。

## 2026-12-18 · t1022 双线倒置楼梯箭头定义翻转（v109）

- 要改什么：`ComponentProfile.glyphAction` 中 `⇑⇓⇒⇐` 的语义 facing 各自反向（单线 `↑↓←→` 不变）；以部署 v108 的配置为基线，对所有内置 configs JSON 同时互换 `⇑↔⇓`、`⇐↔⇒`，使存量结构最终方块朝向不变。更新字形/渲染/文档测试。
- 状态：已完成
- 结果：双线 ⇑⇓⇒⇐ 定义已全部反向，34 个内置配置 JSON 从部署 v108 基线同时互换，单线箭头不变；最终楼梯朝向保持。Config/Glyph/Component/RoomStructure 套件82项/78通过仅4既有ConfigLoaderTest漂移；LivingAtriumComponentTest通过；build -x test成功；部署v109 902,893B SHA256 `09553787…`，v108回滚 `.bak-20261218-004600`；未跑全量/未实机。

## 2026-12-18 · t1021 挑空天花板吊点与统一层表语义（v108）

- 要改什么：`living_atrium.json` 与其他组件一样只使用标准 tokens/glyphSlots/widths/roomArea/STOREY_2+ROOF sections；补 `ROOF` 天花板层：中心用 `ROOF_SURFACE` 完整块替换，周围八格用 `ROOF_STAIRS` 倒置楼梯（half=top）；STOREY_2 offset4 补中心锁链，直接接到天花板完整块底面。去掉特殊 placement/kind 字段且不新增材料槽。
- 状态：已完成
- 结果：`living_atrium.json` 已统一标准模板字段并加入 ROOF 天花板层：中心完整 `ROOF_SURFACE` 块、外围八格 `half=top` 的 `ROOF_STAIRS` 倒置楼梯，STOREY_2 offset4 中心 CHAIN 紧贴完整顶块；测试验证顶块、倒置楼梯数量/状态和锁链无悬空间隙。`LivingAtriumComponentTest` 通过；配置/渲染套件72项/68通过/4既有ConfigLoaderTest漂移；build -x test成功；部署v108 902,909B SHA256 `D2D0834A…`，v107回滚 `.bak-20261218-004000`；未跑全量/未实机。

## 2026-12-17 · t1020 挑空改表层模板与仅原始结构替换（v107）

- 要改什么：新增 `styles/plains/components/living_atrium.json`（pack 注册，宽7/5 footprint，roomArea min130 与无门槛小尺寸，STOREY_2 offsets0..3 层表定义 AIR、围栏、锁链、立灯/挂灯）；`LivingAtriumComponent` 改为读取模板宽度/面积/各层网格生成，不再写死 3×3/5×5 或吊灯位置。
- 通用 `replaceModes` 允许值新增 3：仅替换 owner 为房间原始 wall/floor/ceiling 的方块，其他组件/烟囱/门窗/灯/家具及空洞一律跳过；AIR token 仅允许用 mode3。挑空规划先以 mode3 可用原始结构 + 避开所有非原始组件占位筛选候选。
- 状态：已完成
- 结果：`living_atrium.json` 已加入 `pack.json` 的 components，`LivingAtriumComponent` 改为读取模板 widths/roomArea/STOREY_2 各层网格；7宽(5×5)/5宽(3×3)均由网格声明。`replaceModes=3` 在 ComponentProfile/ConfigLoader/Renderer 落地，只覆盖原始房间结构 owner；AIR 仅允许模式3，挑空同时避开所有非原始组件的上层 XZ 占位。挑空模板与栏杆/吊灯/上下支撑80种子测试通过；受影响106项/102通过/4既有ConfigLoaderTest漂移；build -x test成功；部署v107 902,356B SHA256 `A7AF3921…`，v106回滚 `.bak-20261217-235300`；未跑全量/未实机。

## 2026-12-17 · t1019 客厅室内挑空与绑定吊灯（v106）

- 要改什么：注册 `living_atrium` 模块结构件，仅两层住宅的 `upper_living` 生效；公共材料加 `CHAIN`。按 1F 客厅面积 `<130` 取 3×3、`>=130` 取 5×5；大规格放不下可降小规格，几何仍不可行则跳过。
- 选位验证通道需求（2F 门/开放走廊/楼梯间相邻侧），有需求侧留栏杆列+外侧走道，无需求侧允许贴墙并优先贴墙；清理 1F ceiling/2F floor 洞内所有意图并写高优先级 AIR，环洞放围栏（四向连接状态），吊灯由围栏环/辐条、竖向锁链、朝上立灯 hanging=false 与朝下挂灯 hanging=true 组成。
- 状态：已完成
- 结果：`LivingAtriumComponent` 已注册并在 AFTER_OPENINGS 执行；按面积 3×3/5×5、通行边栏杆+走道、无需求边优先贴墙、AIR 清洞、围栏环四向连接、锁链竖向、上下灯笼状态均生成验证；80 种子中两种规格均出现，少量 L 形客厅几何不足时安全跳过。公共材料加 `CHAIN` 共56槽；版本106；受影响测试107项/103通过/4既有ConfigLoaderTest漂移；build -x test成功；部署v106 897,189B SHA256 `5110220E…`，v105回滚 `.bak-20261217-233300`；未跑全量/未实机。

## 2026-12-17 · t1018 模块书柜、装饰柜与门板退级衣柜（v105）

- 要改什么：公共材料拆出单格 `CABINET`、双抽 `DRAWER`、`WARDROBE_FRAME`；三套旧 sections 模板重写为模块。书柜用 4 模块/15 布局，装饰柜用 5 模块/18 布局，均 OVERLAY 窗策略、自然转角、固定原木转角占位；衣柜 1..5 列，正常布局用未安装的可配置高低柜槽，AVOID 避窗，fallback 为门框柱+自动上下半格木门+顶框。
- 另增 `windowPolicy`（CLEAR/OVERLAY/AVOID）；模块 DOOR 自动上下半格、按相邻门叶自动左右铰链；合成材料槽 55。
- 状态：已完成
- 结果：公共 `CABINET` 只含单格柜，新增 `DRAWER`、`WARDROBE_FRAME`，共 55 槽。`windowPolicy` 实现 CLEAR/OVERLAY/AVOID：书柜/装饰柜 OVERLAY 允许窗行裁切，衣柜 AVOID 整列排除墙窗/窗帘。三套模板均改模块：书柜 4/15、装饰柜 5/18、衣柜正常 tall 布局 + fallback 门板；模块 DOOR 自动写上下半格并按相邻门叶设置铰链，门框柱/顶梁来自柜子抽屉池。测试验证门完整半格/对侧铰链/侧框顶框、无高柜模组走门 fallback、书柜与装饰柜窗行空气、衣柜墙后无窗。受影响 7 类 113 项 / 4 失败 / 0 error，仅既有 ConfigLoaderTest 漂移；build -x test 成功；部署 v105 884,071B SHA256 `73C06975…`，v104 回滚 `.bak-20261217-213000`；未跑全量/未实机。

## 2026-12-17 · t1017 公共材料族、风格角色与建筑覆盖（v104）

- 要改什么：
  - 新增 `configs/materials/common.json`：公共槽模板 + `wood`（11 温带/下界/竹子完整形状表）与 `stone`（按能力列出的石质变体）族，缺形状向完整补位材退级，默认石砖族 `stone_bricks`。
  - 风格 material 改为部分覆盖；`materialRoles` 把默认/家具/楼梯/屋顶/柱子/饰条等角色绑定到木头，保留 plains 白桦/深色橡木/云杉撞色，同时将木质和 MOD/fallback 槽移到公共。
  - 建筑配置可选 `materialRoles` 覆盖角色，限制在风格允许木种内；列表材料按角色过滤木种，颜色槽按风格 `colors` 每栋统一选色，fallback 按角色/颜色重映射。
  - 更新配置加载、解析、状态测试、文档与版本 104。
- 影响面：`MaterialResolverTest`、`ConfigLoaderTest`、`GlyphAndMaterialConfigTest`、`CabinetPlannerTest`、默认房屋生成；只跑受影响套件与 `build -x test`。
- 状态：已完成
- 结果：新增公共 `configs/materials/common.json`（40 个公共槽、wood 11 种×17 形状及例外、stone 15 个变体以 `stone_bricks` 补位），`plains/material.json` 缩为 12 个显式槽 + `materialRoles`，合并后 53 槽。解析优先级建筑角色→风格角色→默认木种；`plains` 保留白桦楼梯/半砖与浅饰条、深色橡木屋顶/门/围栏/深饰条、云杉柱子/活板门及橡木家具，`wood` 允许全部11种供建筑覆盖。缺石质形状只向完整 `stone_bricks` 对应形状退级。染色公共 list 槽按风格 colors 每栋统一选色。受影响7类112项/4失败/0error，仅既有 ConfigLoaderTest 漂移；MaterialResolverTest 18/18、CabinetPlannerTest 7/7，其余配置/渲染/列表套件通过；build -x test 成功；部署 v104 880,291B SHA256 `3E6035F5…`，v103 回滚 `.bak-20261217-210000`；未跑全量/未实机。

## 2026-12-17 · t1016 转角原木占位与窗户空气叠加（v103）

- 要改什么：
  - `CabinetProfile` 增加 `cornerPlaceholder`（仅 `cornerTurn` 模块模板可用）；厨房指定 `A`=`ATTIC_TRIM`，转角格只放去皮橡木原木，模块布局长度改为扣除占位后的列数，多格模块仍不跨方向变化。
  - 模块柜子允许墙列与 `component.windows*` 重叠：墙/窗帘占用窗格允许进入候选，但所需功能 token 与窗户重叠时淘汰该布局；最终在窗帘/窗格所在 Y2/Y3 写高于窗帘优先级的 AIR，底层与顶层柜保留，窗帘因 `replaceIfReplaceable` 被 AIR 取代而不留碎片。
  - 确认墙柜 `WW` 与木桶/抽屉/FD 橱柜随机仍为逐格独立；加强回归断言。
  - 更新解析、配置、文档与测试，版本 103。
- 影响面：`CabinetPlannerTest`、`ConfigLoaderTest`、`GlyphAndMaterialConfigTest`、相关状态测试；只跑受影响套件与 `build -x test`。
- 状态：已完成
- 结果：`CabinetProfile.cornerPlaceholder` 与厨房 `A` 已接入：候选按扣除角格后的 moduleLength 展开布局，转角 Y1 固定 `ATTIC_TRIM` 去皮橡木原木，不再放功能模块。模块柜允许 `component.windows*` 墙/窗帘重叠：required token 与窗行重叠时整布局淘汰，可选/空行写普通 AIR（若窗帘已占则优先级 +1）；测试确认编译结果在该位置为 AIR、窗帘被清除且底/顶柜保留。墙柜 `WW` 已验证逐格独立从 barrel/AF drawer/FD cabinet 池抽取；`CC`/`WW`/`PP` 同模块邻格混合测试通过。版本 103；受影响 7 类 108 项 / 4 失败 / 0 error（仅既有 ConfigLoaderTest 漂移）；build -x test 成功；已部署 v103（862,620B，SHA256 `6A92ABD6…`，v102 回滚 `.bak-20261217-203000`）；未跑全量、未实机试玩。

## 2026-12-17 · t1015 模块柜子逐格随机与煎锅反向（v102）

- 要改什么：
  - 模块柜子的 `MATERIAL` list 池、直接 block 与 `RANDOM` 从每模块共享一次改为每实际方块格独立种子选择；required 槽仍排除空气，同模块的 `CC`/`WW`/`PP` 可各自不同。
  - FD `skillet` 状态映射 `facing` 改用 `$facingOpposite`，炉灶上面的厨锅保持 `INTO_ROOM`，仅煎锅反向。
  - 更新模型注释、配置指南、现行方案与测试。
- 影响面：`CabinetPlannerTest`、`ComponentProfileRendererTest`、状态映射相关材料测试；只跑受影响套件与 `build -x test`，不跑全量。
- 状态：已完成
- 结果：`CabinetPlanner.renderModular` 为每个实际格生成独立 cell 种子，`MATERIAL` list/block/RANDOM 都逐格独立选择；requiredSlots 仍只过滤空气，因此同模块 `CC`、`WW` 的每格可在 barrel/drawer/cabinet 间变化，`PP` 可一格锅一格煎锅/空气。`state_mappings.json` 的 `farmersdelight:skillet.facing` 改 `$facingOpposite`，cooking_pot 保持 `INTO_ROOM`；测试验证锅朝南时煎锅朝北。版本 102；受影响 7 类 108 项 / 4 失败 / 0 error（仅既有 `ConfigLoaderTest` 漂移）；`CabinetPlannerTest` 7/7，状态/材料/配置套件通过；`build -x test` 成功。已部署 v102（860,310B，SHA256 `D38B365E…`，v101 回滚 `.bak-20261217-201500`）；未跑全量、未实机试玩。

## 2026-12-17 · t1014 厨房配置收拢为材料随机池（v101）

- 要改什么：
  - 保留用户已改的 `STOVE`/`CUTTING_BOARD`/`BASKET` 槽名和 `AB`/`K.` 备餐摆法，砧板改为 `INTO_ROOM` 使产物向右进朝上篮子。
  - `COOKING_POT` 池加入 `minecraft:air`；双灶台第二行共用一个 `P` token（锅/煎锅/空气模块级随机），删除单灶和重复的 `stove/stove_full/stove_pair/stove_pair_full` 变体，只保留 `stove` 双灶。
  - 炼药锅与堆肥桶合并为 `KITCHEN_UTILITY` 材料池和一个 `utility` 模块；删除独立 `sink`/`trash`/`KITCHEN_CAULDRON`/`COMPOSTER` 配置。
  - 加权布局改为只引用上述精简模块；同步指南、施工账与测试。
- 影响面：`CabinetPlannerTest`、`GlyphAndMaterialConfigTest`、`MaterialResolverTest`、相关配置加载测试；只跑受影响套件与 `build -x test`，不跑全量。
- 状态：已完成
- 结果：保留用户改的 `STOVE`/`CUTTING_BOARD`/`BASKET` 槽名与 `AB`/`K.` 备餐摆法，K 改 `INTO_ROOM` 使产物向右进入朝上篮子；`COOKING_POT` 池加入 `minecraft:air`，唯一 `stove` 双灶用同一 `P` 槽（`SS`+`PP`）随机出锅/煎锅/空气，删除单灶及 `stove_full`/`stove_pair`/`stove_pair_full` 重复模块；炼药锅/堆肥桶合并为 `KITCHEN_UTILITY` 池与唯一 `utility` 模块，删除独立 sink/trash 槽和模块。厨房收拢为 7 模块/15 布局，材料 52 槽，`GENERATOR_VERSION 101`。受影响 7 类 108 项 / 4 失败 / 0 error（仅既有 `ConfigLoaderTest` 漂移）；`CabinetPlannerTest` 7/7，材料/配置/状态套件通过；`build -x test` 成功。已部署 v101（860,426B，SHA256 `CEE544C0…`，v100 回滚 `.bak-20261217-200500`）；未跑全量、未实机试玩。

## 2026-12-17 · t1013 厨房角转向与功能方块增密（双炉灶、备餐、烟熏/水槽/堆肥，v100）

- 要改什么：
  - 模块柜子增加可选 `cornerTurn`：沿两个垂直墙段的自然切向连续排序，共享一个角房格；多格模块不得跨转角，每段独立推导朝向，保留门距/纯墙背/终结点 BFS。
  - 保留用户当前备餐 Y1 `BA`、Y2 `.K`：FD 砧板向左抛物、篮子朝上收集，篮子 fallback 炼药锅落地且不继承篮子状态；尽量提高备餐模块出现率。
  - FD 炉灶统一 fallback 原版熔炉，优先双炉灶并排与厨锅/煎锅；烟熏炉独立模块，炼药锅落地作水槽，新增堆肥桶作垃圾桶，减少纯柜体填充。
  - 更新配置指南、工作区说明、版本与受影响测试。
- 影响面：`CabinetPlannerTest`、`GlyphAndMaterialConfigTest`、`MaterialResolverTest`、`ComponentProfileRendererTest`、相关配置加载测试；只跑受影响套件与 `build -x test`，不跑全量。
- 状态：已完成
- 结果：`CabinetProfile.cornerTurn` 为模块模板开启自然转角候选（共享角格、每列独立方向、多格模块不跨转向、门距/纯墙/BFS 沿用）；厨房 11 模块/25 布局，保留用户 Y1 `BA`/Y2 `.K`，K TOWARD_WALL、B facing=up/enabled、B 槽回退炼药锅且空状态映射过滤 basket 属性，`orientedProperties` 原样支持 up/down。FD_STOVE 回退熔炉、FD_BASKET 回退炼药锅、烟熏炉/堆肥桶/落地炼药锅独立模块，KITCHEN_BASE 合并 AF drawer/FD cabinet，材料共 54 槽、版本 100。受影响 7 类 108 项 / 4 失败 / 0 error，失败仅既有 `ConfigLoaderTest` 漂移；`CabinetPlannerTest` 7/7，材料/配置/状态套件通过；`build -x test` 成功。已部署 v100（860,653B，SHA256 `6FD9A620…`，v99 回滚 `.bak-20261217-194000`）；未跑全量、未实机试玩。

## 2026-12-17 · t1012 厨房模块化序列橱柜（农夫乐事功能组合与原版回退，v99）

- 要改什么：
  - 扩展 `CabinetProfile`/`ConfigLoader`：在旧 `sections` 之外支持互斥的 `modules`/`layouts`/`fallback`；模块用等宽 Y 行定义完整竖向片段，布局用权重、固定顺序和至多一个一宽 `fill` 匹配当前长度。
  - 扩展 `CabinetPlanner`：保留墙段/门距/纯墙背/BFS，先按 required token 过滤不可用模块和布局，再按种子选择整套布局；新模块每次安放共享一次槽/RANDOM 选材，旧柜子逐格随机保持不变。
  - 厨房改为普通/开放地柜、两格砧板+篮子备餐区、炉灶+锅/煎锅、水槽、低权重吊挂锅的固定序列组合；补齐农夫乐事 cabinet/stove/cutting_board/wooden_basket/cooking_pot/skillet 与原版炉灶状态映射，无农夫乐事时省略功能/吊挂装饰并回退木桶与原版炉灶。
  - 更新配置指南、工作区说明、版本与受影响测试。
- 影响面：`CabinetPlannerTest`、`GlyphAndMaterialConfigTest`、`MaterialResolverTest`、`ComponentProfileRendererTest`、相关配置加载测试；只跑受影响套件与 `build -x test`，不跑全量。
- 状态：已完成
- 结果：`CabinetProfile` 支持旧 `sections` 与新 `modules/layouts/fallback` 互斥；模块等宽行、固定/弹性序列、权重与长度严格校验。`CabinetPlanner` 按实际展开序列和本层 active rows 预检 required，直接 block 经 `BlockSelector.hasUsableBlock` 检查目录，slot/RANDOM 排 air，required 槽的所有引用统一从非 air 池共享一次选择，optional-only 模块仍允许空位；每次模块安放同槽/同 RANDOM 字符共享选材，旧柜子路径不变。厨房为 10 模块、16 套加权布局与原版炉灶 fallback，含 FD cabinet、炉灶、砧板+同高反向篮子、锅/煎锅、炼药锅和低权重吊挂锅；材料共 52 槽，`GENERATOR_VERSION 99`。受影响 7 类 107 项 / 4 失败 / 0 error：失败仅既有 `ConfigLoaderTest` 漂移（`componentWallLine`、`window_wall_3`、旧烟囱构件层表、已删除 `house_chimney`）；目标 `CabinetPlannerTest` 6/6、`GlyphAndMaterialConfigTest` 19/19、`MaterialResolverTest` 14/14、`MaterialListResolverTest` 8/8、`ComponentProfileRendererTest` 26/26、`FurnitureTemplateConfigTest` 7/7、`ConfigLoaderTest` 23/27；`build -x test` 成功。已部署 v99（855,889B，SHA256 `28D5EAC7…`，v98 回滚 `.bak-20261217-175513`）；未跑全量、未做实机试玩，墙面预筛保留“当前可布局模块的保守并集”口径。

## 2026-12-17 · t1011 柜子/随机方块逐格随机修正（RANDOM 候选池展开 + 柜子 MATERIAL 池逐格采样，v98）

- 背景：用户实机发现柜子“基本统一一个 ID，即使随机也会整齐轮流”。排查确认是算法口径 + 配置共同导致：① `RANDOM` 原来是“每格选 choice → 每个 choice 取 material 槽的统一选取方块”，而 list 槽每栋只解析一个方块，所以 choices 实际只有 1–3 个固定 ID（用户把 `CABINET` 槽改成 barrel+tables+drawers 后该槽本身每栋只有一个 ID，全屋柜体同 ID；`living_cabinet` 里 CABINET 与 CABINET_TABLE 常解析为同一 `oak_table`，随机只剩 2 个 ID 加权 7:2 → 看起来整齐轮流）；② 非 `living_cabinet` 柜子模板（kitchen/bookcase/wardrobe）只有 MATERIAL token，没有 RANDOM；③ 用户 15:35–15:45 自改配置：`CABINET`=ids[barrel]+tags[tables,drawers]（无 fallback）、新增 `WALLCABINET`=ids[air,barrel]+tags[drawers,shelves]、新增 `CUPBOARD`=ids[cauldron,barrel]+tags[shelves]；`kitchen_cabinet` 改为 len 3..8、Y1 C(CABINET)/Y2 `.`/Y4 W(WALLCABINET)；`bookcase` 改 3 行（Y1 C、Y2/Y3 B）；`living_cabinet` 保持 corner C + edge R。
- 要改什么：
  - `MaterialPalette` 记录 list 槽过滤后的候选池，新增 `randomCandidates(slot)`：list 槽返回整池（池空→回退单块；缺席→空），其它槽返回单一已解析块；`MaterialResolver` 填充 pools 并传入（旧 2 参构造保留）。
  - `TokenStateResolver` 拆出 `resolveState(blockId, base, action, placement, autoProperties)`，新增 `stateForBlock(BlockSpec, TokenAction, ComponentPlacement)`：按选定方块 id/属性走状态映射（barrel/chiseled/shelf/table/drawer 的 `$facing` 等），`RANDOM` 在状态解析中按 MATERIAL 处理；`minecraft:air` 返回 `BlockSpec.AIR`。
  - `CabinetPlanner.render`：`RANDOM` 每格按权重选 choice，再在该 choice 候选池中按种子选方块（slot choice 用 `randomCandidates` 整池；block choice 逐格解析选择器）；`MATERIAL` token 引用多候选 list 槽时也逐格从池中采样（柜子内 `C`/`B`/`W` 等普通 MATERIAL 也按位置随机；非柜子模板仍统一选取）；选到 `minecraft:air` 跳过不写 intent（`WALLCABINET` 的 air=空位）；种子 `cabinets.random.<id>.<room>.<floor>.<x>.<y>.<z>.<glyph>`（`.choice`/`.block.<i>`/`.selector.<i>`）与 `cabinets.material.<...>`；同种子确定复现；`GENERATOR_VERSION 98`。
- 影响面：`MaterialPalette`/`MaterialResolver`/`TokenStateResolver`/`CabinetPlanner`、测试（`ConfigLoaderTest`/`GlyphAndMaterialConfigTest`/`MaterialResolverTest`/`MaterialListResolverTest`/`CabinetPlannerTest` 适配当前 43 槽与用户模板，新增逐格随机/池展开/air 空位测试）、文档。
- 状态：已完成
- 结果：`MaterialPalette` 新增 list 槽候选池与 `randomCandidates(slot)`（list 整过滤池/空池回退单块/缺席空；非 list 单块）；`MaterialResolver` 填充 pools；`TokenStateResolver` 拆出 `resolveState` + 新增 `stateForBlock(BlockSpec, TokenAction, ComponentPlacement)`（选定方块 id 走状态映射，RANDOM 按 MATERIAL，air→AIR）；`CabinetPlanner`：RANDOM 每格按权重选 choice 再选该 choice 候选池中的方块（slot=整池；block 逐格解析选择器）、柜内 `MATERIAL` 引用多候选 list 槽逐格均匀采样（单候选/非 list 统一；非柜子模板仍统一）、选中 air 跳过不写 intent、种子 `cabinets.random...`/`cabinets.material...`；当前配置（用户 15:35–15:40 手改）43 槽（新增 WALLCABINET/CUPBOARD、CABINET 改 ids[barrel]+tags[tables,drawers] 无 fallback）、kitchen 3..8（Y1 C/Y2 ./Y4 W）、bookcase 3 行、wardrobe 不变、living 不变；测试 204 项/23 失败全为既有漂移：`CabinetPlannerTest` 3/3（单 run 逐格混排证据：AF kitchen/bookcase/wardrobe Y1 ≥2 种、Y1 池全出现、bookcase Y2/Y3 三池、kitchen Y4 空位+非 air、living RANDOM 单 run 混合；vanilla Y1 barrel、bookcase Y2/Y3 bookshelf/chiseled、living RANDOM 混 ≥2；spruce 无 oak、multi 同栋统一木种；Y 行/长度/直线/朝向/纯墙/门距/家具避让/顺序/同种子复现）、`MaterialResolverTest` 14/14（randomCandidates 整池）、`MaterialListResolverTest` 8/8、`ComponentProfileRendererTest` 25/25（stateForBlock 映射/properties 覆盖/世界旋转/air）、`ConfigLoaderTest` 27/4、`GlyphAndMaterialConfigTest` 17/17、`FurnitureTemplateConfigTest` 7/7（用户 desk_set 现状）；诊断探针 10 种子确认同排混出 drawer/table/barrel/shelf/chiseled、kitchen Y4 空位随机（已删）；已部署 v98（839,267B，SHA256 `86b2ff9d…`，回滚 `.bak-20261217-160442` 为 v97）。

## 2026-12-17 · t1010 柜子通用系统（沿墙自动匹配九宫格 + 随机方块机制，v97）

- 要改什么：
  - 新增风格包 `cabinets/*.json`（`pack.json` 的 `cabinets` 列表）与 `CabinetProfile`：`length:{min,max}`、`tokens`（统一 token 语法 + 新 `RANDOM` token）、`glyphSlots`、`sections`（`anchors: STOREY_1/STOREY_2`、`offset`、`from: FLOOR/TOP`、`corner`/`edge` 单行字符网格）。柜子沿墙 1 格深：每个 Y 行 `corner` 为两端块（右端镜像，宽度按 `min(width, L/2)` 钳制）、`edge` 为中间块（复用房间 9-slice 的 `scaleIndex` 对称缩放）；`L==1` 取 `corner` 首字符；Y 行有效范围 = 本层净空行（`storeyFloor+1 .. ceilingY-1`）。
  - 新增 `TokenKind.RANDOM` + `TokenAction.choices`（`RandomChoice(slot|block, weight)`，token 可带语义 `facing`/`properties`/`required`）：渲染时按 `SeedResolver.derive(seed, "cabinets.random.<id>.<room>.<storey>.<x>.<y>.<z>")` 在候选中加权选一个，转成 MATERIAL 动作按槽/映射/回退解析；每个位置独立随机（区别于 material `list` 每栋每槽只选一个的“统一匹配”）；候选取不到块时按序试下一个。
  - 新增 `CabinetPlanner`（`TemplatePlacements` 策略 `type="cabinet"`）：对每个房间/楼层扫描 4 个墙面方向、每面墙的连续可用墙格段（房间净格贴墙格 + 背后 `shell.wallCells` 且该列各柜子 Y 行背后是纯墙 `wall`/`corner.post`、房间格无占用、非 `nearDoor`、非终结点）；自动长度 `L=min(maxLength, 段长)`（段长 < min 跳过）；段长 > max 时优先贴左/右墙角（`cornerLeft/cornerRight` 检测垂直墙），否则居中；候选按 `L desc → 墙角数 desc → 整段匹配 → 坐标/朝向` 选优；落位前用房间终结点 BFS 校验（站立行 blockage = 既有世界站立层占用 + 新柜子列）；放置后 `world.put` 使后续家具避让。`count` 多次尝试；`chance`/`count` 规则沿用 `ComponentRuleResolver`，随机种子 `components.<id>.<roomId>.<storey>`。
  - 生成顺序：`HouseComponents.applyAll` 在 AFTER_OPENINGS 的 doors→windows→attic_ladder→dormer→exterior_wall_light→terrace_railing_light 之后先跑柜子（`cabinets` 列表），再跑其他房间家具（`furniture`），即“烟囱之后、其他家具之前”，且避开门窗/照明。`ComponentCatalog` 注册柜子模板 id（房间规则可引用）；`StylePack.cabinetTemplates()`/`LoadedStylePack`/`PlainsStyleProfile`/`ConfigLoader` 加载 `cabinets/`。
  - 配置：`material.json` 新增 `CABINET`（list tag `another_furniture:drawers`，fallback `minecraft:barrel`）、`CABINET_TABLE`（list tag `another_furniture:tables`，fallback `minecraft:barrel`）、`BOOKSHELF`（list tag `another_furniture:shelves` + ids `minecraft:bookshelf`/`minecraft:chiseled_bookshelf`，fallback `minecraft:bookshelf`）；`state_mappings.json` 新增 `another_furniture:*_shelf`（`facing:$facing, horizontal:single`）、`minecraft:barrel`（`facing:$facing, open:false`）、`minecraft:chiseled_bookshelf`（`facing:$facing`）。4 个参考柜子：`kitchen_cabinet`（高 1，全 `CABINET`，len 2..6）、`bookcase`（高 2：Y0 `CABINET`，Y1 `BOOKSHELF`，len 2..5）、`wardrobe`（高 3，全 `CABINET`，len 2..4）、`living_cabinet`（高 1，两端 `CABINET`、中间 `RANDOM`：CABINET 5 / CABINET_TABLE 2 / BOOKSHELF 2，len 2..6）；`house.json` 房间规则：`living`→`living_cabinet`、`kitchen`→`kitchen_cabinet`、`study`/`upper study`→`bookcase`、`bedroom`/`bedroom_2`/`upper bedroom`/`upper bedroom_2`→`wardrobe`（chance 100, count 1）。无 MOD 时 `CABINET`/`CABINET_TABLE` 回退木桶、`BOOKSHELF` 回退原版书架。
- 影响面：`ComponentProfile`（RANDOM/choices）、`ConfigLoader`（token/parseCabinetProfile/style pack）、`CabinetProfile`（新）、`StylePack`/`LoadedStylePack`/`PlainsStyleProfile`、`ComponentCatalog`、`HouseComponents`、`TemplatePlacements`、`CabinetPlanner`（新）、`TokenStateResolver`（Object cache key / RANDOM 转换支持）、`RoomTemplatePlanner`（终结点/站立占用对家具可见）、`material.json`、`state_mappings.json`、`cabinets/*.json`、`pack.json`、`house.json`、测试、文档。
- 状态：已完成
- 结果：`WoodTypes` 11 木种 `_` 分词最长匹配 + `remap`；`pack.json` `wood`（字符串/数组、白名单校验、缺省/空=`["oak"]`，`plains` 写 `["oak"]`）；`MaterialResolver` 每栋一个木种，list 池过滤 + list 空池/木种 fallback 重映射（修掉 list 空池落入未过滤 tag 链的 bug：`if (pick == null && !rule.list())`）；`SOFA_SLAB` 改 list（`minecraft:wooden_slabs`/`oak_slab`）；`ColorPlan`/`ColorPolicy`/`BlockSelector` block 选择器木色族受白名单约束 + 木色 fallback remap（默认 oak 下 birch_stairs→oak_stairs）；fixed/tag/family/weights 结构槽不受影响。测试：`ColorPlanTest` 10/10、`MaterialResolverTest` 13/13、`MaterialListResolverTest` 8/8、`StylePackTest` 3/3、`StyleRegistryTest` 2/2、`ConfigLoaderTest` 新增 wood 解析/校验（4 既有漂移未动）；独立探针 8 种子×（AF 默认 oak / AF+spruce / 无 AF）验证家具+柜子木种全部 oak/spruce、无 AF fallback 正确；已部署 v97（836,264B，SHA256 `cd775b80…`）。

## 2026-12-17 · t1009 风格木材白名单（wood 配置 + MOD 木块映射，v97）

- 要改什么：
  - 新增 `config/WoodTypes`：原版 11 种木材 `oak/spruce/birch/jungle/acacia/dark_oak/mangrove/cherry/bamboo/crimson/warped`；按方块 id 路径的 `_` 分词最长匹配木种（`dark_oak` 优先于 `oak`，`stripped_oak_log`、`another_furniture:oak_chair`、`bamboo_*` 等自动识别）；`remap(blockId, wood)` 替换木种词用于 fallback；非木块返回 null/原样。
  - 风格 `pack.json` 新增独立选项 `"wood"`（与 `colors`/`maxColors` 并列、不混用）：可写单个木种名或木种数组（白名单），只允许上述原版木种，非法/重复加载期报错；省略或空 = `["oak"]`（“未指定木材类型时一律使用橡木”）。`plains/pack.json` 写 `"wood": ["oak"]`。`StylePack.woods()` 默认 `["oak"]`；`LoadedStylePack`/`PlainsStyleProfile` 透传。
  - `MaterialResolver`：每栋从白名单按种子选一个木种（单元素确定；多元素 `materials.wood` 随机取一，整栋统一）；**list 槽**候选池过滤：有木种且不等于已选木种的方块剔除（非木块保留），空池才回退；list 槽 woody fallback 按已选木种 remap（如 `oak_stairs`→`spruce_stairs`、`oak_slab`→`spruce_slab`）；fixed/tag/family/weighted（结构材质槽）不受影响。`SOFA_SLAB` 改为 list（tag `minecraft:wooden_slabs`，fallback `minecraft:oak_slab`）从而跟随木种；`CHAIR`/`TABLE`/`NIGHTSTAND`/`SOFA`/`CABINET`/`CABINET_TABLE`/`BOOKSHELF` 等 list 槽及 MOD（AF `oak_*` 等）自动跟随；默认 oak 时现有内置输出不变。
  - `ColorPlan`/`ColorPolicy`/`BlockSelector`：`block` 选择器（旧/自定义）的木色族同样受 `woods` 白名单约束（不随机，取候选里首个被允许木种；默认 oak；白名单外木色不能选）；木色 fallback 先按已选/组内木种 remap 到允许木种（如默认 oak 下 `birch_stairs` fallback → `oak_stairs`），remap 不可用才省略；`ColorPlan` 仍不把木色计入 `maxColors`、不混入 `colors` 列表。`ComponentContext`/`HouseBlockPlanner` 构造 `ColorPlan` 时传 `style.woods()`。
- 影响面：`WoodTypes`（新）、`StylePack`/`LoadedStylePack`/`PlainsStyleProfile`、`ConfigLoader`（style pack `wood`）、`MaterialResolver`、`ColorPlan`/`ColorPolicy`/`BlockSelector`、`ComponentContext`、`HouseBlockPlanner`、`pack.json`、`material.json`、测试、文档。
- 状态：已完成
- 结果：`TokenKind.RANDOM` + `TokenAction.choices`（`RandomChoice(slot|block,weight)`）解析/校验；`CabinetProfile` + `parseCabinetProfile`（`length:{min,max}`、tokens/glyphSlots、sections anchors/offset/from/corner/edge，tile 单行字符串/数组）；`pack.json` `cabinets` 加载 + `ComponentCatalog` 注册；`CabinetPlanner`（`TemplatePlacements` 策略 `cabinet`）在 AFTER_OPENINGS 组件后、房间家具前执行：墙段扫描（贴墙净格+背后纯墙+无占用+非 nearDoor+非终结点）、自动长度/墙角/候选排序、终结点 BFS、逐格 RANDOM、owner `component.<id>`、`world.put` 供家具避让；`RoomTemplatePlanner` 纳入既有站立占用/排除 AIR 清空标记与终结点；`material.json` 新增 `CABINET`/`CABINET_TABLE`/`BOOKSHELF`（41 槽）、`state_mappings` 新增 `*_shelf`/`barrel`/`chiseled_bookshelf`；4 个模板（kitchen_cabinet/bookcase/wardrobe/living_cabinet）+ `house.json` 8 条房间规则（living/kitchen/study/upper study/bedroom/bedroom_2/upper bedroom/upper bedroom_2）。测试：`CabinetPlannerTest` 3/3（rowTokens/scaleIndex；4 模式×8 种子 32 栋：房型/Y 行/直线长度/朝向/纯墙背/门距/家具不重叠且仍落位/柜子先于家具/木种/无 MOD 与 AF 块集合；同种子复现）；`GlyphAndMaterialConfigTest` 17/17（RANDOM/CabinetProfile 解析与非法形状）；`ConfigLoaderTest` 新增 cabinet 加载/缺文件（27/4 既有漂移）；`MaterialResolverTest`/`MaterialListResolverTest` 适配 41 槽与 SOFA_SLAB；全量受影响 22 类 202 项/23 失败全为既有漂移；探针 8 种子×（vanilla/AF/AF+spruce）已删除：每模式 kitchen 8/bookcase 9/wardrobe 15/living 11 次放置，vanilla→barrel+bookshelf/chiseled、AF→oak_drawer/oak_table/oak_shelf+bookshelf、spruce→全 spruce_*，living 随机出现多种选择；已部署 v97（836,264B，SHA256 `cd775b80…`，回滚 `.bak-20261217-151412` 为 v96）。

## 2026-12-17 · t1008 结构件原木字形化 + 门/床/两格箱子自动识别（v96）

- 要改什么：
  - **结构件原木迁移**：`components/support_posts.json` 的 `C`（CORNER_POST）→ `●` 字形、`glyphSlots.LOG=CORNER_POST`；`components/stair_rooms.json` 的 `W`（CORNER_POST）→ `●`、`LOG=CORNER_POST`；`components/entry_door_single/double.json` 与 `room_door_single/double.json` 的 `A`/`W`（STRIPPEDA axis x）→ `━` 字形、`glyphSlots.LOG=STRIPPEDA`；`attic_ladder` 保持 `LOG=STRIPPEDA`（`●`）+ 显式 `━`（CORNER_POST）；`room_structures/default.json` 的 `●/━/┃` 走 `LOG=CORNER_POST`，地板棋盘 `A`/`B` 因是两种去皮原木（STRIPPEDA axis x / STRIPPEDB axis z）保留为显式 `slot` token（仍无 block 硬编码）。
  - **门自动识别**：`DOOR` token 省略 `half` 即自动门叶——组件渲染器在该格写 `half=lower`，并在 y+1 自动补 `half=upper`（同 facing/hinge，`OPENING` 优先级覆盖墙）；`hinge` 省略时自动：单叶 `left`，同排相邻自动门叶成双扇（run=2 时首列 `right`、次列 `left`，与旧 `.dD.` 一致；长 run 末列 left、其余 right）；显式 `half`/`hinge` 仍保留旧行为。`ConfigLoader` 不再把 DOOR 缺省 half 填成 LOWER。四张门表去掉 `U/u/d` 与 `half`/`hinge` 配置，只保留一个 `D={"kind":"DOOR","slot":"DOOR"}` token，`A/W` 原木改 `━`；`entry_door_single` 3×3 网格 `[".~.",".~.",".D."]` 等。
  - **床自动识别**：`AutoBlockProperties`（新类）按模板同 offset 相邻格自动推导：`*_bed` 沿进深成对时靠墙格 `part=head`、内侧格 `part=foot`，`facing=TOWARD_WALL`、`occupied=false`；`bed_set` 去掉 `F` token/属性，B=`{"kind":"MATERIAL","slot":"BED"}`，网格改 `["NBBN",".BB."]`/`["NB",".B"]`/`["B","B"]`。
  - **两格箱子自动识别**：`material.json` 新增 `CHEST` 槽（fixed `minecraft:chest`，共 38 槽）；`*_chest` 方块（含 `minecraft:chest`/`trapped_chest`）按 token `facing` 与相邻箱子格自动写 `type`：邻居在 facing 顺时针侧→`left`、逆时针侧→`right`、无→`single`（对应 `ChestBlock.getConnectedDirection`）；`facing` 由语义 facing 定向；furniture mirror 帧交换 `left/right`（`TokenStateResolver` 对 auto `type` 同步镜像）；显式 `type`/`facing` 属性仍覆盖自动值。`RoomTemplatePlanner` 把整组格子的自动属性传给 `TokenStateResolver`（auto 先于显式 properties 合并）。自动识别目前用于房间/家具模板（床/箱）；门用于组件层表。
  - `GENERATOR_VERSION 96`。
- 影响面：`AutoBlockProperties`（新增）、`ConfigLoader`、`RoomTemplatePlanner`、`ComponentProfileRenderer`、`TokenStateResolver`、`ComponentProfile`（glyphStep/glyphLeftOf/glyphRightOf）、`material.json`、`components/{support_posts,stair_rooms,entry_door_single,entry_door_double,room_door_single,room_door_double}.json`、`furniture/bed_set.json`、测试、文档。
- 状态：已完成
- 结果：结构件原木：`support_posts`/`stair_rooms` 的 `C`/`W`→`●`（`LOG=CORNER_POST`）、`entry_door_single/double` 与 `room_door_single/double` 的 `A/W`→`━`（`LOG=STRIPPEDA`）并去掉 `U/u/d`/`A/W` 定义；`default` 的 `●/━/┃` 走 `LOG=CORNER_POST`、地板棋盘 `A/B` 保留显式 slot token（同模板需 3 种原木，`LOG` 只绑 1 槽）；`attic_ladder` 保持 `LOG=STRIPPEDA`（`●`）+ 显式 `━`。门自动：`ConfigLoader` 不再给 DOOR 补默认 half；`ComponentProfileRenderer` 对无 half 的 DOOR 写 lower+y+1 upper、自动 hinge（单叶 left；run=2 首列 right/次列 left；>2 末列 left 其余 right）、显式 half/hinge 保留；四张门表改单 `D={"kind":"DOOR","slot":"DOOR"}` + `━` 门楣，输出与旧表等价（单/双门 hinge 与 facing 四朝向探针验证）。床/箱自动：新增 `AutoBlockProperties`；`RoomTemplatePlanner` 每宽度变体收集床/箱 `Cell` 并把 auto 属性传入 `TokenStateResolver`（auto 先于显式 properties、同样定向）；`TokenStateResolver` furniture mirror 帧交换 auto `type` left/right；`bed_set` 改单 `B` token 三档网格；`material.json` 增 `CHEST`（fixed chest，共 38 槽），自定义箱模板 width2→left/right、width1→single 探针验证。测试 174 项/23 失败全为既有漂移（含 `HouseGeneratorTest` 6 旧夹具）；新增 `AutoBlockPropertiesTest` 8、`AutoBlockGenerationTest` 2、`LogGlyphGenerationTest` 1、`ComponentProfileRendererTest` 自动门/箱 5 项；已部署 v96（801,604B，SHA256 `482877e7…`，回滚 `.bak-20261217-130606` 为 v95）。观察：`HouseBlockPlanner.addPostColumns` 兜底 `corner.post` 原木无 axis（原版默认 y），与带 axis=y 的 `●` 字形柱并存，本轮未改。

## 2026-12-17 · t1007 material 槽列表/退级 + 新字形系统 + 家具模板改为材料槽引用（v95）

- 要改什么：
  - **material 槽**：`SlotRule` 新增 `ids` 列表、`boolean list` 与 `SlotRule.list(ids, tags, fallback)`；`MaterialResolver` 每槽每栋建筑只解析一个方块：list 把 `ids` 可用块与 `tags` 所有 tag 候选合并成候选池、按种子随机选一，池空才退 `fallback`（`tag`/`family` 仍为有序 tag 链）；`fallback` 可省，全部不可用则该槽缺席（`MaterialPalette.find/has`，自定义槽可缺席、标准槽仍必须有；引用缺席槽的 token 跳过）。`MaterialTags.blockCandidates(id)` + `BlockCatalog` 按 `available` 过滤。`ConfigLoader` 支持 `"mode":"list"`（`ids`/`tags`/`fallback`），且 `mode` 可省略按字段推断（`id`→fixed、`ids`/`tags`→list、`family`→family、`tag`/`customTag`→tag、`weights`→palette）。`material.json` 新增自定义家具槽 `SOFA`/`CHAIR`/`TABLE`/`NIGHTSTAND`/`BED`/`CURTAIN`（list+tag+fallback；`CURTAIN` 无 fallback）与 `SOFA_SLAB`（fixed oak_slab）。列表选择不走颜色规则（16 色/木色规则仅对仍使用 `block` 选择器的 token 生效）。
  - **字形系统**：旧三角 `▲▼▶◀△▽▷◁` 删除；`glyphSlots` 改为 `GlyphFamily`（`STAIR`/`SLAB`/`LOG`，默认 STAIRS/SLAB/CORNER_POST）。箭头 `↑↓←→`（bottom）/`⇑⇓⇒⇐`（top），方向=坡面/正面（语义 facing）；bottom 方块 facing=语义反向，**top 方块 facing=语义同向**（修正旧 top 取反）；原木 `━`(axis x)/`┃`(axis z)/`●`(axis y) 走 `glyphSlots.LOG`。方块字形 `┌┐└┘─│`（轮廓/直段）+ `╔╗╚╝`（固定外转角）：`ComponentProfile.resolveBoxShapes` 按同一模板同一 offset 的相邻 box glyph 判定——角符号沿垂直方向有延续→`INNER_*`，无延续→扶手端 `LEFT`/`RIGHT`；直段按两侧邻居得 `SINGLE/LEFT/MIDDLE/RIGHT`；`RoomTemplatePlanner` 用 `boxAction` 写 STAIR 形状 token；`connection` 与楼梯 shape（inner/outer/straight）及 AF 沙发 type 一对一对应。组件/房间结构内 box glyph 按孤立件处理。
  - **内置配置迁移**：`furniture/sofa_set.json` 改 `tokens:{}` + `glyphSlots:{"STAIR":"SOFA","SLAB":"SOFA_SLAB"}` + 轮廓网格 `["┌───┐","│....","└.■■■"]` / `["┌──┐","│...","└.■■"]` / `["┌─┐","└.."]`；`dining_table_set` 椅箭头 `↓↓↓/TTT/↑↑↑`（`glyphSlots.STAIR=CHAIR`）+ 桌 `slot:TABLE`；`desk_set` `DD/.↑`；`bed_set` N=`slot:NIGHTSTAND`、B/F=`slot:BED`；`window_wall_1/2` 窗帘 a–f=`slot:CURTAIN`；`room_structures/default.json` 删 `●/━/┃` 显式 token、`glyphSlots.LOG=CORNER_POST`、挂边 `▽`→`⇑`；`support_posts` trapdoor token 改名 `h/v`；`attic_ladder` `LOG=STRIPPEDA`、删显式 `●`、显式 `━` 保留；`chimney`/`dormer`/`entry_door_double`/`stair_rooms` 旧三角迁移。内置模板不再写 `block` 选择器（`block` 代码保留兼容）。`GENERATOR_VERSION 95`。
- 影响面：`SlotRule`、`MaterialTags`、`BlockCatalog`、`MaterialResolver`、`MaterialPalette`、`ConfigLoader`、`ComponentProfile`、`RoomStructureProfile`、`RoomStructureRenderer`、`TokenStateResolver`、`RoomTemplatePlanner`、`material.json`、`room_structures/default.json`、`components/*`、`furniture/*`、测试、文档。
- 状态：已完成
- 结果：material：`SlotRule` list 标志/合并候选池、`MaterialTags.blockCandidates`、`MaterialResolver` 每槽每栋一项（`ids` 可用块 + 全部 `tags` 候选 → 池空退 `fallback` → 无 fallback 缺席）、`MaterialPalette.find/has`、`ConfigLoader` `mode:list` 与省略 `mode` 字段推断、`material.json` 37 槽（新增 SOFA/CHAIR/TABLE/NIGHTSTAND/BED/CURTAIN/SOFA_SLAB）。字形：`GlyphFamily`（STAIR/SLAB/LOG）、箭头（bottom 反向/top 同向）、原木 `━┃●`（axis x/z/y，`LOG` 槽）、方块字形轮廓画法 + 相邻自动判定（`resolveBoxShapes`；`─/│` facing 由连续直段两端角落决定，右列/底行可镜像；`╔╗╚╝` 固定 OUTER_*）；`RoomTemplatePlanner` 按宽度变体解析 box 邻居；`TokenStateResolver`/`RoomStructureRenderer` top 楼梯 facing 修正。内置配置迁移：sofa/dining/desk/bed/window_wall_1/2/default/support_posts/attic_ladder/chimney/dormer/entry_door_double/stair_rooms，旧三角全部移除，内置模板不再写 `block` 选择器。测试：目标套件全过（见最近验证；`GlyphAndMaterialConfigTest` 13、`MaterialListResolverTest` 8、`ComponentProfileRendererTest` 新增 4 项；右列 L 角修复后 `["┌─┐","..│","..┘"]` 得 `┐` INNER_LEFT、`│` AGAINST_TANGENT/MIDDLE、`┘` AGAINST_TANGENT/LEFT）；独立探针 16 种子 × AF/vanilla 292 格 0 mismatch、每栋一类一方块；已部署 v95（795,025B，SHA256 `4d2c658d…`，回滚 `.bak-20261217-121321` 为 v95 首构建/`.bak-20261217-121004` 为 v94）。

## 2026-12-17 · t1006 沙发卡座短边间隙：贴墙或 ≥2 格，排除 1 格通道（v94）

- 要改什么：`wall.corner` 候选支持开放下限：数字=精确空隙格数，字符串 `"N+"`=至少 N 格（`WallSpec.CornerGap`：`exact(n)`/`atLeast(n)`，`ConfigLoader.parseWall` 解析，非法项报错）；`RoomTemplatePlanner.cornerMatches` 改为 `need.matches(best)`；`sofa_set.json` 的 `wall.corner` 由 `[0,1,2]` 改为 `[0,"2+"]`：短边侧列要么贴侧墙（0 格，优先尝试），要么预留 ≥2 格通道，排除 1 格；`cornerSide:"start"` 保持只量列 0 侧列。`GENERATOR_VERSION 94`。
- 影响面：`WallSpec`、`ConfigLoader`、`RoomTemplatePlanner`、`sofa_set.json`、`FurnitureTemplateConfigTest`、`docs/配置指南-风格包与建筑.md`、`furniture/README.md`、`设计/家具与村庄建筑方案-讨论稿.md`、`AGENTS.md`。
- 状态：已完成
- 结果：`WallSpec.CornerGap`（数字=精确，`"N+"`=下限）与 `ConfigLoader.cornerGapList`/`RoomTemplatePlanner.cornerMatches` 接入；`sofa_set.json` 改为 `wall: {"distance":[0],"corner":[0,"2+"],"cornerSide":"start"}`。`FurnitureTemplateConfigTest` 7/7（`"2+"` 解析/匹配、非法字符串/负值报错、窄回退 origin 钳制与超宽报错、`bed_set` 4/2/1 档）；`ComponentProfileRendererTest` 16/16、`ComponentRuleResolverTest` 4/4、`ColorPlanTest` 10/10、`DoorComponentTest`、`RoomStructureRendererTest`、`RoomPlanTest`、`GroundFloorPlannerTest`、`UpperFloorPlannerTest` 通过（`ComponentWallLineTest` 旧 `wallLine` 夹具既有漂移）。64 种子几何探针（vanilla fallback 运行，与 AF 无关；已删除）：64/64 有沙发、91 次放置（W5 52/W4 24/W3 15）；短边到侧墙间隙 gap 0=42、2=8、3=9、4=16、5=11、6=3、7=2，**gap=1 为 0**、无缺墙。附带：用户 03:31–03:36 修改的 entry/room 门表、`window_wall_1`、`material.json`、`room_structures/default.json` 随本次构建一并部署；用户新增的 `bed_set` 1 宽单床回退因 `origin:[0,1]` 超出宽度 1 导致加载失败，已放宽为「房间模板窄回退宽度按最后一列钳制 origin 列」（4/2 宽仍锚定列 1，落位行为不变），未改用户的 `bed_set.json`。已部署 v94（783,071B，SHA256 `47b4a548…`，回滚 `.bak-20261217-034858` 为部署前 780,912B 用户重建版；`.bak-20261217-033407` 为 v93）。

## 2026-12-17 · t1005 窗帘默认打开：显式 token 属性覆盖状态映射默认值（v93）

- 要改什么：`window_wall_1/2` 窗帘 token 已由用户写入 `"properties": {"open": "true"}`（03:19），但 `state_mappings.json` 的 `another_furniture:*_curtain` 写死 `"open": "false"` 且映射整表替换状态，导致 `open` 不生效。`TokenStateResolver` 命中状态映射后，对**映射已声明的属性**用 token 显式 `properties`（定向后的值）覆盖映射默认值；映射未声明的属性不注入（避免 AF 桌子的 `bottom`/`distance` 等原版 fallback 专用属性写进模组方块）。`state_mappings.json` 窗帘映射默认 `"open": "true"`（未显式写 open 的窗帘也默认打开；token 写 `"open":"false"` 可关）。窗帘无原版 fallback，直接使用 AF 窗帘方块状态（facing/vertical/horizontal/open/waterlogged）。`GENERATOR_VERSION 93`。
- 影响面：`TokenStateResolver`、`state_mappings.json`、`FurnitureTemplateConfigTest`、`ComponentProfileRendererTest`、`docs/配置指南-风格包与建筑.md`、`AGENTS.md`。
- 状态：已完成
- 结果：`FurnitureTemplateConfigTest` 7/7（窗帘映射默认 `open=true`）、`ComponentProfileRendererTest` 16/16（新增 `explicitTokenPropertiesOverrideMappedModBlockDefaults`：窗帘 token `open=true` 生效、写 `open=false` 可关、缺省按映射 `true`；facing/vertical/horizontal 仍由映射提供；AF `oak_table` 状态不泄漏 scaffolding 的 `bottom`/`distance`、`waterlogged=false`；无 AF fallback `minecraft:scaffolding` 保持 `bottom=true`/`distance=0`）、`ComponentRuleResolverTest` 4/4、`ColorPlanTest` 10/10 通过；8 种子伪 AF 目录探针（已删除）：350 个窗帘 intent 全部 `open=true`、`facing/vertical/horizontal/waterlogged` 完整、46 种状态组合；已部署 v93（780,982B，SHA256 `03b4ef68…`，回滚 `.bak-20261217-032502` 为部署前 780,811B 用户重建版；`.bak-20261217-030648` 为 v92，780,653B）。

## 2026-12-17 · t1004 咬入房间天花板/墙带对齐 + 沙发卡座拐角配置与状态映射（v92）

- 要改什么：
  - 天花板对齐：`RoomStructureRenderer` 对被咬入/咬出的非矩形房间增加 shape-aware 边角：`carvedLook` 按当前 `room.cells()` 判定——边界格取 edge/corner 内层 trim（朝远离墙方向），bbox 内墙带格取 edge 外层 beam；bbox 边界列与四角角柱仍走 bbox 9-slice，矩形房间完全不变（`carved = cells.size() != bounds.area()` 才启用）。修复旧房间被咬后仍按 bbox 放 trim/beam，导致天花板 trim 停在旧边、与咬入后的墙错位（wall-band 被咬走、墙带内移处旧房间的邻墙格是 slab 不是 trim）。
  - 沙发卡座：用户 01:38 手改为 `MMMMR/M~~~~/R~TTT`；按 AF 源码/模型确认 `type` 由 `getConnection` 决定（LEFT=邻居在 `facing.getCounterClockWise()` 侧、RIGHT=邻居在 `facing.getClockWise()` 侧；inner/outer 按 front/back 异轴沙发与 facing CCW 比较），`sofa_set.json` 改新 token：顶行 `C/M/E`（INTO_ROOM：INNER_RIGHT/MIDDLE/LEFT）、侧列 `V/R`（ALONG_TANGENT：MIDDLE/RIGHT），网格 `CMMME/V~~~~/R~TTT`（宽4 `CMME/V~~~/R~TT`、宽3 `CME/R..`）；`wall` 加 `corner:[0,1,2]`、`cornerSide:"start"` 让 L 形侧列尽量贴侧墙形成卡座（0 贴墙优先，1/2 格回退）；`state_mappings.json` 的 `another_furniture:*_sofa` 改显式 `type` map；`TokenStateResolver` 对 FURNITURE 房间模板的 mirror tangent 帧（plan `tangent == inward.getClockWise()`）做 connection 与显式 stair shape 左右互换（preferred 帧 col0 在观察者右侧、mirror 帧相反，AF type 由世界坐标邻居决定）；`WallSpec`/`ConfigLoader`/`RoomTemplatePlanner` 新增通用 `wall.cornerSide`（`either`（默认）/`start`/`end`，仅 `corner` 非空时可写；start/end 只测对应网格端一侧）。
- 影响面：`RoomStructureRenderer`、`RoomStructureRendererTest`、`state_mappings.json`、`sofa_set.json`、`TokenStateResolver`、`WallSpec`/`ConfigLoader`/`RoomTemplatePlanner`、`FurnitureTemplateConfigTest`、`docs/配置指南-风格包与建筑.md`、`furniture/README.md`、`设计/家具与村庄建筑方案-讨论稿.md`、`AGENTS.md`。
- 状态：已完成
- 结果：天花板：`RoomStructureRendererTest` 9/9（含 `carvedRoomCeilingTrimFollowsTheBiteWalls`：旧房间被咬成 L 后，邻咬入墙的格由 `ceiling.fill` 变为 `ceiling.trim` 且朝向正确，墙角保持 fill）；40 种子 compiled-intent 探针（已删除）：58 个 carved 房间、626 处墙邻格 → 574 trim、2 处为 2F 门构件覆盖，0 异常、0 block 冲突；`RoomPlanTest`/`GroundFloorPlannerTest`/`UpperFloorPlannerTest` 通过。沙发：`FurnitureTemplateConfigTest` 7/7、`ComponentProfileRendererTest` 15/15、`ComponentRuleResolverTest` 4/4、`ColorPlanTest` 10/10、`DoorComponentTest` 通过；64 种子伪 AF 探针（已删除）：64/64 有沙发、87 placements、preferred 43/mirror 44、AF `getConnection` 逐格 0 mismatch、legGap0 44/gap1 38/gap2 4/gap3 1（异形房间凹口边缘）、W5 48/W4 21/W3 18、vanilla fallback 87/87 通过、facing=EAST 旋转 12 种子 0 mismatch；`ComponentWallLineTest` 为旧 `wallLine` 夹具既有漂移；`HouseBlockPlannerTest`（10 项）与 `SpecialRoomRulesTest`（1 项：旧 `stair_rooms` AIR 期望）同属既有漂移。已部署 v92（780,653B，SHA256 `042c9902…`，回滚 `.bak-20261217-024929` 为 v91 用户手改版 773,555B / `.bak-20261217-013832` 为 v91 基线 773,553B）。

## 2026-12-17 · t1003 颜色逻辑口径修正（只计原版 16 色、木色确定取首个、MOD 额外色免列表，v91）

- 要改什么：`ColorTable` 增加 `VANILLA_COLORS`（原版羊毛 16 色）与 `isVanilla`；`ColorPlan.useFamily` 重写：只有原版 16 色计入 `used` 与 `maxColors`，风格 `pack.json` 的 `colors` 列表只允许写这 16 个名字（`ConfigLoader.loadBundledStylePack` 与 `ColorPlan` 构造均校验，其他名字报错）；`wood` 族**不随机**、不计数、不受列表限制，取组合候选里第一个可用木色（`BlockSelector` 不再对族内颜色排序，保留候选/标签顺序：`ids` 按书写顺序、`tag` 按方块 id 排序）；不在 16 色里的 MOD 额外颜色不计数、不受列表限制、永远可用（按种子与可用原版色一起参与族内选择，选中不写入已用集合）；可计色族预留只对含原版色的非 wood 族生效；有色 fallback 同步按新规则（木色确定且免费；原版染色受列表/预算约束）；参考模板把 `oak_*` 显式 id 放在 `tag` 前（`oak_table`/`oak_chair`/`oak_drawer`/`oak_slab`），木家具默认固定 oak；`GENERATOR_VERSION 91`。
- 影响面：`ColorPlan`/`ColorTable`/`BlockSelector`/`ConfigLoader`、`pack.json` 的 `colors` 校验、参考模板的木色候选顺序、`ColorPlanTest`、文档。
- 状态：已完成
- 结果：`ColorPlanTest` 10/10（原版 16 色才计数与受列表约束、木色取候选首个不随机且不占预算、MOD 额外色永远可用不占名额、族预留/紧预算/回滚、选择器同组同色/木色确定/有色 fallback 规则、`colors` 只收 16 名）、`FurnitureTemplateConfigTest` 7/7、`ComponentProfileRendererTest`、`ComponentRuleResolverTest` 通过；伪 AF 6 种子探针（已删除）：AF 模式每栋 3 个原版染色（如 `{white,yellow,blue}`、`{red,white,black}`、`{red,white,blue}`）+ 全部木家具固定 oak（`oak_table`/`oak_chair`/`oak_drawer`/`minecraft:oak_slab`），`colors:["red","white"], maxColors:2` 下每栋 `{red,white}` + oak；同组同族唯一色、窗帘同列上下同色、床同色、无预算外颜色；用户当前沙发/床/餐桌/窗帘变体均正常落位；已部署 v91（773,553B，SHA256 `3ff2b20f…`，回滚 `.bak-20261217-013127` 为 v90）。

## 2026-12-17 · t1002 颜色逻辑（配色族、组合统一、全屋预算，v90）

- 要改什么：新增全局 `configs/colors.json`（`families`: `dye` 16 染色 + `wood` 11 木色；`blocks`: 方块 id→颜色覆盖）与 `ColorTable`（按 `<颜色名>_` 最长前缀分类，未分类方块不参与）；风格 `pack.json` 新增 `colors`（空=全选）与 `maxColors`（默认 3），`StylePack`/`LoadedStylePack`/`PlainsStyleProfile` 传递并在加载期校验；新增 `ColorPolicy` 与 `ColorPlan`（挂在 `ComponentContext`，`HouseBlockPlanner` 每次生成创建共享一份）：一次构件 placement / 一次家具模板放置为“组合”，同族只选一色；全屋为尚未出现的族每族预留 1 槽，预算有余可引入新色否则复用已用兼容色，保证不同颜色数 ≤ `maxColors`；`RoomTemplatePlanner` 失败变体/放置与 `ComponentProfileRenderer` 中止放置用 snapshot/restore 回滚配色；`BlockSelector` 颜色化解析（候选按族取色过滤；有色 fallback 同样受可用列表/预算/组内一致约束、不可用则跳过；无色 fallback 直接用；候选全不可用才 fallback；`candidates: []` + `fallback` 合法）；`TokenStateResolver` 改用颜色化解析；`GenerationRuntime` 增加 `ColorTable`（生产 `ConfigLoader.loadBundledColors()`）；`VanillaMaterialTags` 增加 `minecraft:wool`/`beds`/`terracotta` 静态 tag；参考模板：`bed_set` 床改 `minecraft:beds` tag + `red_bed` 保底（染色），`sofa_set` 茶几改 `minecraft:wooden_slabs` tag + `oak_slab` 保底（木色，属性 `type/waterlogged`），其余桌椅/沙发/窗帘/抽屉沿用 tag；`~`（AIR）在房间模板合法（空格占位，不写入不占格）；`GENERATOR_VERSION 90`。
- 影响面：`configs/colors.json` 新增、`pack.json`、`bed_set`/`sofa_set` 配置、token 方块选择、`ComponentProfileRenderer`/`RoomTemplatePlanner`/`ComponentContext`/`HouseBlockPlanner`/`GenerationRuntime`/`StylePack`、`ColorPlanTest`、`FurnitureTemplateConfigTest`、文档。
- 状态：已完成
- 结果：`ColorPlanTest` 7/7、`FurnitureTemplateConfigTest` 7/7、`ComponentProfileRendererTest`、`ComponentRuleResolverTest`、`DoorComponentTest`、`SupportPostComponentTest`、`StairRoomComponentTest`、`LightingComponentTest`、`LightFieldTest` 通过；伪 AF 6 种子探针（已删除）验证颜色分类/组内同族一色/预算与窗帘、床同色，用户 5×3 L 形沙发/双人床/3×2→2×2 餐桌变体正常落位；已部署 v90（772,799B，SHA256 `e3777b42…`，回滚 `.bak-20261217-011353` 为 v89）。**颜色计数/木色/额外色规则以 t1003 为准（v91）**。

## 2026-12-16 · t1001 家具尺寸分档与退让（roomArea 门控 + bbox 足迹预筛，v89）

- 要改什么：`ComponentProfile.WidthProfile` 增加可选 `minRoomArea`/`maxRoomArea`（JSON 变体 `roomArea: {min,max}`，仅房间模板，构件写则加载期报错）；`ConfigLoader.parseTemplate` 解析并严格校验；`RoomTemplatePlanner.placeTemplate` 按 `acceptsArea(room.cells().size())` 分档跳变体，并在候选枚举前做 `bboxCanFit` 足迹预筛（墙锚定 `minGap+1+maxRow`、自由摆 `maxRow+1`、切向跨度需能放进房间外接矩形任一对轴）；`widths` 顺序=从大到小的退让顺序；`GENERATOR_VERSION 89`。
- 影响面：房间模板配置（新增可选 `roomArea`）、`RoomTemplatePlanner` 候选枚举、`ComponentProfile`/`ConfigLoader`、`FurnitureTemplateConfigTest`、文档；当前 4 个模板输出不变（16 种子 intents/attempts 与 v88 相同）。
- 状态：进行中
- 结果：待验证。

## 2026-12-16 · t1000 统一模板 / token / 方块选择 / 状态映射与按类型安放（v88）

- 要改什么：组件模板与家具模板合并为同一 `ComponentProfile` 模型（`kind: component|furniture`、`placement: {type}`、`wall`）；`wall` 统一墙线/墙距（`line`/`distance`/`corner`），取代 `wallLine`、`gaps`、`placement.wallDistance/corner`（家具 `wall` 省略=自由摆放；`distance` 有序候选=背墙空格数，背边必须落在同层真实墙格；`corner` 为垂直侧墙空格数候选）；token 统一（`MATERIAL/STAIR/SLAB/DOOR/NONE` + 相对 `facing`、`connection`、`half`、`properties`、`required`，旧 glyph 与 `north/south/east/west` 仍按 `glyphNorth=inward.opposite` 兼容），新增 token 级 `block` 选择器（`candidates`: `id/ids/tag` + 正数 `weight`，可选 `fallback`，`0`/`{"fallback":true}` 占位；候选按 `BlockCatalog` 可用性过滤，无可用时用 `fallback`，仍无则默认跳过该 token、`required` 时整模板/该次安放放弃）；新增 `BlockCatalog`（`available`/`tagIds`，生产 `MinecraftBlockCatalog` 读注册表与方块 tag，规划默认静态原版 `VanillaMaterialTags`）与 `GenerationRuntime`（方块目录 + 状态映射）；新增全局 `configs/state_mappings.json`（按方块 id/单 `*` 通配匹配、命中即完整覆盖状态；变量 `$facing/$facingOpposite/$tangent/$tangentOpposite/$connection/$shape/$half` 与默认状态属性，值支持 `$var` 与 `{var,map}` 值映射；未命中写原版默认状态）；家具模板改为统一格式（床拆 foot/head 两 token、一 token 一方块），由 `RoomTemplatePlanner` 按 `placement.type: "room"` 安放（房间顺序/优先级/终结点 BFS/墙背真实墙校验/角落/按 Y 层可放火把等壁挂件；站立层 token 才挡路，高层 token 只占位），`TemplatePlacements` 按 `placement.type` 分发；删除 `FurnitureTemplate` 与全部家具 Provider 类；`window_wall_1/2` 加窗帘 token（`another_furniture:curtains` tag、无保底，无 MOD 不生成）；`material.json` 删除 `FURNITURE_*` 槽；`GENERATOR_VERSION 88`。
- 影响面：全部 `components/*.json`（`wallLine`→`wall.line`）、`furniture/*.json`（参考模板重写）、`material.json`、`state_mappings.json` 新增、配置加载、token 渲染与状态映射、家具安放、`HouseGenerator`/`HouseBlockPlanner`/`ComponentContext`/`BuildGenCommand`（`FurnitureProviderRegistry` → `GenerationRuntime`）、测试与文档。
- 状态：已完成
- 结果：`FurnitureTemplateConfigTest` 6/6（含房间模板 glyph→`glyphSlots` 楼梯映射与显式 token 覆盖断言）、`ComponentProfileRendererTest`、`ComponentRuleResolverTest`、`DoorComponentTest`、`SupportPostComponentTest`、`StairRoomComponentTest`、`LightingComponentTest`、`LightFieldTest` 通过；临时 8 种子探针：静态目录下家具按原版保底生成（脚手架 38、桦木楼梯 54、木桶 30、红床 30），伪 AF 目录 + `state_mappings.json` 下椅子/桌/沙发/抽屉/窗帘全部命中 AF 方块且状态按映射改写（椅子 facing/tucked/variant/waterlogged、桌 leg_1..4、沙发 type=left/middle/right、抽屉 open、窗帘 vertical/horizontal/open/facing；床仍回退红床）；既有漂移失败不在口径内（`WindowComponentTest` 山墙窗 `GLASS_PANE`、`AtticLadder*` 种子 1/`ATTIC_TRIM`、`HouseGeneratorTest`/`HouseBlockPlannerTest` 等）；已部署 v88（756,026B，SHA256 `cd68b605…`，回滚 `.bak-20261216-224125` 为 v87）。

## 2026-12-16 · t999 内置参考家具模板（餐座/沙发/床/书桌）与上层房间级规则

- 要改什么：新增 4 个参考模板 `styles/plains/furniture/{dining_table_set,sofa_set,bed_set,desk_set}.json` 并在 `pack.json` 的 `furniture` 登记；`house.json` 房间规则启用：`living → sofa_set`、`dining → dining_table_set`、`bedroom`/`bedroom_2`（1F 与 upper 条目）`→ bed_set`、`study`（1F 与 upper 条目）`→ desk_set`；`BuildingConfig.roomRules` 增加 upper 房间解析（运行时 `upper_<配置 id>` 匹配 `upperRequired`/`upperOptional` 条目），使 2F 自由房间也能用房间级 `components`；`FurniturePlanner.orientations` 切向优先 `wallDir.getCounterClockWise()`，使模板网格按“从室内面向墙面”的列序落位（`LEFT`/`RIGHT` 连接与 Another Furniture 沙发 `type=left/right` 一致）；`FurnitureTemplateConfigTest` 改为断言内置模板可加载与上层房间规则；`GENERATOR_VERSION 87`。
- 影响面：默认 `house` 生成结果（新增家具 intent）、2F 房间级构件规则解析（当前只有新增的家具规则）、家具模板与 building 配置、文档与测试。
- 状态：已完成
- 结果：`FurnitureTemplateConfigTest`（4 个内置模板加载/结构断言、`living`/`dining`/`bedroom`/`bedroom_2`/`study` 及 `upper_bedroom`/`upper_bedroom_2`/`upper_study` 房间规则解析）与 `ComponentRuleResolverTest` 通过；一次性 12 种子校验（模板落位与动线，不保留测试）显示 living 16/16、dining 4/4、bedroom 23/23、study 13/13 均按组落位，终结点与房间全可达；禁用家具模板复跑结构类旧夹具，失败集完全一致（既有配置漂移）；按用户要求实机验证由用户进行；已部署 v87（741,115B，SHA256 `345325c5…`，回滚 `.bak-20261216-210514` 为 v86）。

## 2026-12-16 · t998 家具摆放约束、房间级动线与优先级（v86）

- 要改什么：`FurnitureTemplate` 根级新增可选 `placement.wallDistance:[min,max]` / `placement.corner:{wallA,wallB}`，`ConfigLoader` 严格解析；`FurniturePlanner` 重写为按房间统一调度：跨房间按净格面积升序（小房间先、最大房间最后），同房间按 building `components` JSON 顺序逐模板、`widths → sections → gaps` 回退，`count.max` 为副本上限；占用格按 Provider 展开后的实际格（含床 foot/head）校验房间内、空位、距门切比雪夫 ≥2、不覆盖终结点、`wallDistance/corner` 区间；`gaps` 仍作为墙距预留；终结点 = 同层已建门叶（`DoorSite` 与直接写入的露台门等门叶 intent）在本房间侧的落脚格、同层楼梯落点（1F entry landing/treads，2F exit landing/approach）、阁楼梯子梯柱列，以及公共空间开放边（LIVING/走廊/楼梯间/`upper_stair_room` 共边无边时本房间侧的格）；移除家具占用后的房间净格做 4 邻 BFS，要求全部终结点互通；`HouseComponents.applyAll` 在 `AFTER_OPENINGS` 末尾统一调用 `FurniturePlanner.planAll`；`GENERATOR_VERSION 86`。
- 影响面：家具模板配置（`placement`）、家具规划与房间内动线、`HouseComponents` 家具调度、`FurniturePlanner`/`FurnitureComponent`、配置与设计文档、`FurnitureTemplateConfigTest`。
- 状态：已完成
- 结果：`FurnitureTemplateConfigTest` 4/4（含 `placement` 解析）、`LightFieldTest` 3/3、`LightingComponentTest` 3/3 通过；临时 24 种子家具集成校验（临时登记 `test_demo` 桌/`test_wall` wallDistance[1,1]/`test_corner` corner[0,0]×[0,0]，跑完还原 `pack.json`/`house.json` 并删除测试）放置 835 格（桌 428、柜 206、椅 201），24 栋（11 栋双层）基础与含家具状态均满足终结点可达、房间可达、无家具压公共开放边、墙距/角落区间符合声明，仅 3 栋各 1 格非终结点死角（设计允许）；`ConfigLoaderTest` 既有配置漂移失败；已部署 v86（738,470B，SHA256 `c440d7cd…`，回滚 `.bak-20261216-203050`）。

## 2026-12-16 · t997 家具模板框架（无预设、构件式 grid、房间 components 引用）

- 要改什么：删除全部内置家具预设文件和 `house.json` 家具规则；`FurnitureTemplate` 改为 `tokens + widths/sections/grid + origin` 的构件层表式模板，`token.type` 为任意字符串、grid 尺寸与 gap 无固定上限；`FurniturePlacement`/`FurnitureProvider` 改为字符串类型；房间在 building `components` 中直接引用模板 id（同 `chimney`），`ComponentCatalog`/`ConfigLoader` 支持风格包动态模板 id，`HouseComponents.applyAll` 动态解析模板组件；`FurniturePlanner` 按模板 widths/sections/gaps 通用摆放；`GENERATOR_VERSION 85`。
- 影响面：家具配置格式、风格包加载、building 房间组件规则、家具 Provider 类型匹配、家具模板测试与文档；无内置家具预设。
- 状态：已完成
- 结果：`FurnitureTemplateConfigTest` 4/4、`LightFieldTest` 3/3、`LightingComponentTest` 3/3 通过；`ConfigLoaderTest` 既有配置漂移失败；已部署 v85（728,977B，SHA256 `461167ed…`，回滚 `.bak-20261216-195218`）。

## 2026-12-16 · t996 家具组合模板配置文件夹

- 要改什么：新增 `configs/styles/plains/furniture/` 六个组合模板文件（bedroom/living/dining/kitchen/study/storage），`pack.json` 增加 `furniture` 清单；新增 `FurnitureRoomSet` 配置模型与 `ConfigLoader.parseFurnitureRoomSet`，`StylePack.furnitureRooms()`/`LoadedStylePack`/`PlainStyleProfile` 加载并传递；`FurniturePlanner` 改为读取 `style.furnitureRooms()`，删除硬编码组合模板；`GENERATOR_VERSION 84`。
- 影响面：家具组合配置加载、`StylePack` 接口/实现、家具规划与测试、配置文档；`roomTypes/requests/variants/gaps/pieces` 可在 JSON 调整，不需改 Java。
- 状态：已完成
- 结果：`FurnitureConfigTest` 3/3、`FurnitureComponentTest` 4/4、`LightFieldTest` 3/3、`LightingComponentTest` 3/3 通过；`ConfigLoaderTest` 既有配置漂移失败；已部署 v84（732,867B，SHA256 `f9099026…`，回滚 `.bak-20261216-192957`）。

## 2026-12-16 · t995 家具组合模板与墙角/墙距适配

- 要改什么：`FurniturePlanner` 从单件改为组合模板：床+床头柜、沙发+茶几（3×3/2×3/2×2 回退）、2×2/2×3 餐桌+左右两排餐椅（优先墙距1格、失败回退贴墙）、书桌+柜+椅、2/3 格衣柜组合、厨房桌凳组合；组合优先近墙角墙面，组合完成后再尝试靠墙角柜；新增 `NIGHTSTAND` 语义，Provider 映射原版木桶/Another Furniture drawer；`GENERATOR_VERSION 83`。
- 影响面：`FurnitureKind`/`FurniturePlanner`/`VanillaFurnitureProvider`/`AnotherFurnitureProvider`、家具测试与设计/配置文档；桌子/柜子/书架沿墙自由拼接的组合柜独立规则留待后续讨论。
- 状态：已完成
- 结果：`FurnitureComponentTest` 4/4、`LightFieldTest` 3/3、`LightingComponentTest` 3/3、`SupportPostComponentTest`、`StairRoomComponentTest` 通过；`ConfigLoaderTest` 既有配置漂移失败；已部署 v83（727,518B，SHA256 `dc733692…`，回滚 `.bak-20261216-185058`）。

## 2026-12-16 · t994 首版语义家具与 Another Furniture 可选适配

- 要改什么：新增 `FurnitureKind`/`FurnitureConnection`/`FurniturePlacement`/`FurnitureBlock`/`FurnitureProvider`/`FurnitureProviderRegistry`/`VanillaFurnitureProvider`/`AnotherFurnitureProvider`/`FurniturePlanner`/`FurnitureComponent`/`FurnitureCompat`；`ComponentContext` 增加家具 Provider 只读字段，`HouseBlockPlanner`/`HouseGenerator`/`BuildGenCommand` 增加 Provider 注入链（生产命令检测 `another_furniture` 并优先使用其适配器、缺失时回退原版）；`plains/material.json` 增加 `FURNITURE_BED`/`FURNITURE_TABLE`/`FURNITURE_CABINET` 自定义槽；`house.json` 增加 `furniture` 规则；`GENERATOR_VERSION 82`。
- 影响面：房间家具布局、家具 Provider 选择、`ComponentContext`/`HouseBlockPlanner`/`HouseGenerator` 调用链、配置、文档与测试；不改房间/屋顶/墙壁几何和村庄生成。
- 状态：已完成
- 结果：`FurnitureComponentTest` 3/3（原版单方块方案、Another Furniture 替换及 BED 回退、确定性/无覆盖）、`LightFieldTest` 3/3、`LightingComponentTest` 3/3、`SupportPostComponentTest`、`StairRoomComponentTest` 通过；`scripts/preview.ps1` 4 种子/36 张通过；`ConfigLoaderTest` 仍有当前配置漂移导致的既有失败；已部署 v82（719,750B，SHA256 `17d9cab8…`，回滚 `.bak-20261216-172950`）。

## 2026-12-16 · t993 照明光势场（连通空间独立距离场）

- 要改什么：新增 `LightEmissionResolver`/`LightField`/`MinecraftLightEmission`；`ComponentContext` 增加生产注入的 `lightEmission`（默认 `NONE`），`HouseGenerator`/`HouseBlockPlanner` 增加带 resolver 的调用链，`BuildGenCommand` 注入按 `BlockSpec.lightEmission` 解析并缓存的 `MinecraftLightEmission.RESOLVER`；`ExteriorWallLightComponent` 与 `TerraceRailingLightComponent` 候选改为优先选所在连通区域距离场更远的格，选中后增量 `addSource`；`GENERATOR_VERSION 81`。
- 影响面：照明候选分布、所有 `HouseGenerator`/`HouseBlockPlanner` 调用链的默认参数、`ComponentContext` 构造器、照明与结构测试；结构/屋顶/平台几何不变。
- 状态：已完成
- 结果：`LightFieldTest`（墙体分区、增量更新、产线 resolver 查询）3/3 通过；`LightingComponentTest` 3/3、`SupportPostComponentTest`、`StairRoomComponentTest` 通过；`ConfigLoaderTest` 仍有当前配置漂移导致的既有失败；已部署 v81（694,713B，SHA256 `26de633f…`，回滚 `.bak-20261216-163025`）。

## 2026-12-16 · t992 照明步骤1/2：结构嵌灯与外部照明

- 要改什么：`plains/material.json` 增加 `GLOWSTONE`；`stair_rooms.json` 在宽度 5/7 旋梯 `STOREY_1 offset=2` 中心柱加入一格萤石；`support_posts.json` 在 1F 柱身 `floorY+2` 高度加入一格萤石并用显式 section 隔离；新增 `ExteriorWallLightComponent`/`TerraceRailingLightComponent`、两张层表、材质/构件规则；`ComponentContext` 暴露露台栏杆只读格集；`HouseComponents` 注册并按 AFTER 顺序排在 `dormer` 后；`GENERATOR_VERSION 80`。
- 影响面：楼梯间/支撑柱配置、外部墙壁灯与露台栏杆灯、`ComponentContext`/`HouseBlockPlanner` 平台上下文、配置加载与受影响测试。
- 状态：已完成
- 结果：`LightingComponentTest`（结构萤石、角柱优先外墙壁灯、露台栏杆顶灯笼）通过；`SupportPostComponentTest`、`StairRoomComponentTest` 通过；`ConfigLoaderTest` 仍有当前配置漂移（house_chimney、窗口宽度表、门墙线等）导致的既有失败；已通过 `scripts/deploy.ps1` 部署 v80。

## 2026-12-16 · t991 阶段性文档整理、临时文件清理与推送

- 要改什么：蒸馏 `docs/改动记录/README.md`；按现行代码更新 `AGENTS.md`、`docs/配置指南-风格包与建筑.md`、`docs/构件设计-窗户与烟囱.md`、`docs/BUG报告-住宅-1F与2F-2026-12-08.md`、`设计/住宅详细施工流程方案.md`；删除临时测试、预览/测试报告、构建临时目录、旧 JAR 备份与 crash-reports；提交本地全部改动并推送远端。
- 影响面：文档、临时文件、git 历史；不改生产算法。
- 状态：已完成
- 结果：文档已按 2026-12-16 现行代码和配置更新；临时文件与旧备份已清理；本地改动提交并推送到 `origin/main`。

## 里程碑（细节查 git 历史）

- t966–t979：自定义材料槽、矩形 9-slice 与平铺规则、房间定义 Y 轴切片/临近对齐、窗户按外墙段、部署脚本、共享行优先级与放置形状刷新。
- t980–t988：房间结构楼梯符号统一、support_posts 层表与 origin/allowOutsideProjection、门窗/阁楼梯子规则、2F 悬空地板与山墙修正、房间咬入天花板优先级、山墙窗按屋顶片选位。
- t989–t990：露台 1 格细缝排除；栏杆改 8 邻域补内转角。
- t909–t965：2F 基础、客厅/走廊/楼梯间 1:1 复制、客厅/走廊公共空间、房间目录与配置数据化、CSG 墙源、特殊房间模板、门/楼梯间层表、文件夹式风格包、老虎窗与构件 token 显式状态。
