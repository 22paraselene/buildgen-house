# 改动记录

> 状态：现行施工账 · 2026-12-19
> 只保留当前状态、未结事项、当前与最近批次、里程碑；旧批次细节查 git 历史，t991–t1039 完整过程见基线快照 `82ed21a`。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，931,180B，SHA256 `D75AF8447E986ECC900F957583BCD8C4F60BB93E63671D7EC77D1757C475002C`，`GENERATOR_VERSION 115`（2026-12-18 15:14 部署，t1032；备份 `mods/buildgen-1.0.0.jar.bak-20261218-151425`）。本地新构建 `mod/build/libs/buildgen-1.0.0.jar` 未部署。
- 仓库基线：`82ed21a` 收纳 t991–t1039 全部正式源码、配置、测试和文档（159 文件，+21876/−2193），包含统一模板/照明/配色/木材白名单/二维柜子与底座复用收口；t1040 只整理账本和本地临时产物，不改生产逻辑。
- 规范入口：动手前读 `AGENTS.md` 顶部“模板写法”“token 默认写法”“旧式模板楼层作用域”“动手写代码前必读”与 `docs/代码底座与复用清单.md`；配置改前读 `docs/配置指南-风格包与建筑.md` 对应小节；住宅未结问题见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`。
- 墙、外壳与屋顶唯一生产路径不变：`RoomPlan`/`FloorPlan` → `CsgShellPlan.wallColumns` → `ShellBuilder.wallCells` → `HouseBlockPlanner`；顶层 `RoofCatalog.generate(RoofConfig, RoofRequest)` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`；下层/平台 `LowerPlatformPlanner.plan` → `PlatformPlan` → `HouseBlockPlanner.twoFloors`；`living_atrium` 仍只在测试显式启用。
- 模板与柜子：构件、家具、柜子共用 `ComponentProfile`/`ComponentProfileRenderer`/`TokenTable`/`TokenStateResolver`；`RoomTemplatePlanner` 一条路径落位 `placement.type=room|cabinet`，`CabinetProfile`/`CabinetPlanner`/旧 `modules/layouts/rows/front` 已删除。自 t1048 起内置柜子各自完整，统一为匿名带权完整 `widths`（无 `_common`/`extends`/`use`/变体 `id`）；全部内置柜用墙面视角 `view:"wall"`（`layers` 的 `depth`/`grid`，省略 `anchors` 默认全部普通楼层），加载期由 `ConfigLoader.normalizeWallView` 展平成既有 `sections`，`mirror:true` 仅按几何变化匿名追加。组件/家具/柜子的 `sections` 或 `view:"wall"` 都可省略 `anchors`，经 `SectionSpec.appliesTo` 默认全部普通楼层；只有屋顶、确有层差的段与 `room_structures` 显式必填。token 自 t1042 起材料槽可写字符串简写，对象省略 `kind` 默认 `MATERIAL`、省略朝向默认 `INTO_ROOM`（显式 `properties.facing` 不被覆盖），其余 `kind` 必填；内置模板只保留非默认部分，解析仍走同一入口。门/床/箱自动状态走 `AutoBlockProperties`，模组方块状态走 `state_mappings.json`。
- 材料与颜色：`StylePack.materials()` → `MaterialResolver` → `MaterialPalette`（每槽保存首选、有序 `tiers` 候选池与 `scope`）→ `MaterialSampler` 唯一随机入口；共 65 槽（common 51 + plains 覆盖/新增 14）。槽规则只有 `pinned` 或 `tiers`：每级 `ids`/`tags`/`templates` 同池，按目录可用性与本栋木种/染色过滤，第一非空级独占候选池，后续级仅在前级为空时递补；没有独立 `fallback`、`weighted`、`list/tag/family` 等旧模式。`{wood}`/`{color}` 仅显式模板按角色/本栋染色展开，字面 id 原样使用；材料解析不 remap。每槽 `scope` 为 `house`（缺省，全屋同槽一次）、`component`（每个已安放组合一次）或 `block`（每个落盘格一次）；普通模板、柜子、构件与 `RANDOM` 共用 `MaterialSampler`，`RANDOM` 可显式 scope，`MATERIAL` 继承槽 scope。`SOFA`/`SOFA_SLAB` 显式 `component`：每套沙发组合统一选一个整沙发、不同组合按种子可不同；其他内置槽缺省 house，配置 `"scope":"block"` 才逐格混搭。`furniture` 角色跟随本栋所选木种，衣柜门/包边用各自云杉角色；`ColorPlan`/`BlockSelector` 仅保留给自定义 `block` token。MCW/AF 沙发共用 `SOFA` 池但映射独立，主选不能表达某形态时只做确定性兼容替代（同池可取 AF 外转角，否则退槽保底楼梯），不是随机混搭。
- 构件顺序：`AFTER_OPENINGS` 为 `doors → windows → attic_ladder → dormer → living_atrium → exterior_wall_light → terrace_railing_light → ceiling_light → cabinets → 房间家具`；可选 `MATERIAL` token（`chance`）随模板落位，台灯在床/书桌等模板里，餐桌与厨房柜不放灯；`AFTER_FURNITURE` 仅 `wall_light`，用含全部已落位光源的 `LightField` 补光，并按 `wall_light.json` 的 `cabinetClearance:1` 避开全部实际柜体格（不含前景椅）。不再有独立 `table_light` 组件或 `surfaceLightChances`。
- `house` 是唯一内置建筑；`plains` 保留 `dining_table_set`/`sofa_set`/`bed_set`/`desk_set` 四个参考家具模板，书桌已入书柜变体，`house` 只按现有房间规则引用。配置、照明细节以 `AGENTS.md` 与配置指南为准。

## 当前批次

### 2026-12-19 · t1048 柜子宽度候选去重并恢复楼层默认

- 要改什么：四份内置柜子 JSON 展开为自包含匿名 `widths[]`（`view:"wall"`、`layers`，省略同层 `anchors`），删除 `_common.json` 及 `extends`/`use`/变体 `id`；`ConfigLoader.normalizeWallView` 沿用 `SectionSpec.appliesTo`，`ComponentProfile.WidthProfile` 去掉变体身份；镜像只在几何变化时匿名追加，权重不同的重复几何合并。
- 影响面：柜子配置加载、`RoomTemplatePlanner` 变体抽取与壁灯避柜；同步柜子说明、配置指南、底座清单与 `AGENTS.md`；只跑柜子/配置/规划相关套件及 `build -x test`，不跑全量、不部署。
- 状态：已完成
- 结果：Node 审计发现 `bookcase` 原 14 条源候选中正常一宽高架书墙（权重 4）与 `fallback_tall`（权重 1）几何、token 完全相同；正常候选可用时 fallback 不参与，正常候选不可用时 fallback 也因同样尺寸/area 不可用，已删除冗余副本。最终源条数/运行时条数/唯一几何数：`bookcase` 13/18/18（宽 1..3）、`kitchen_cabinet` 11/21/21（3..8）、`living_cabinet` 17/24/24（1..4）、`wardrobe` 14/19/19（1..4）。`ConfigLoaderTest.bundledCabinetsAreAnonymousUniqueAndApplyToAllOrdinaryStoreys` 锁定匿名柜目录、源+按需镜像条数、默认全部普通楼层、非屋顶及无重复几何/冗余 fallback。定向 `ConfigLoaderTest`、`WallViewConfigTest`、`CabinetTokenConfigTest`、`RoomTemplatePlannerTest` 共 46 项全部通过；`build -x test` 成功。未跑全量（用户未要求），未部署实例或改实例配置。

## 未结事项

- C10 入户门正上方出现楼梯：近期未再出现，需种子、原点、朝向和门列坐标才能继续，见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`“观察项”。
- 2F 屋顶偶尔与房间投影不符：2026-12-14 核对 800 个种子（394 个双层）未发现使用移动前投影或部分不匹配，已搁置，待复现种子/坐标后继续。
- 讨论项：规则1（正上方 1～2 格有反方向檐时下方是否补檐）、1F 檐是否并入全局后置阶段；未获用户新指令前不推进。
- 家具/构件后续设计项（未开工）：门位整墙候选集（`设计/家具与村庄建筑方案-讨论稿.md` 9.5 节）；同一模板内同字符 token 共用一次方块选择，跨 token 木种/颜色联动（原 `family`）未做；`placement.type` 目前为 `room`/`cabinet`，其他宿主策略按需新增。
- 测试补回：t1038 迁移时旧 `GlyphAndMaterialConfigTest` 因编码损坏被删，非柜子字形/材料的原有覆盖需按清单补回（现由 `CabinetTokenConfigTest`、`FurnitureTemplateConfigTest`、`ConfigLoaderTest` 的聚焦断言部分覆盖）。
- 既有测试基线：t1039 记录较宽套件的其他旧断言漂移（`ConfigLoaderTest` 4、`AtticLadderComponentTest` 2、`DormerComponentTest`/`SupportPostComponentTest`/`WindowComponentTest` 各 1，多为旧配置字段或 fixture），本轮只修正了 `FurnitureTemplateConfigTest` 的 2 项并重跑上列聚焦 55 项；其余未在本轮复测，不当作现行失败计数，后续动到相应逻辑时先对齐契约再更新或修复。

## 最近收口摘要（旧批次细节查 git 历史）
- t1047（已完成）：删除独立 `fallback`/`weighted`/`list/tag/family` 等旧材料模式与 `FINE_*` 槽，统一为 `pinned` 或有序 `tiers`（每级 `ids`/`tags`/`templates` 同池，第一非空级独占，显式模板才展开变量、字面 id 不 remap）；`MaterialSampler` 统一按 house/component/block 抽样普通模板、柜子、构件与 `RANDOM`。`SOFA`/`SOFA_SLAB` 缺省 component（同套沙发统一形态、不同组合可不同），槽或 `RANDOM` 配置 block 才逐格混搭；plains 65 槽，普通柜/衣柜/书柜回到真实功能槽多级优先。同步配置指南、底座清单、柜子逐行注释与 `AGENTS.md`。定向 8 套 104/104 通过（`MaterialResolverTest` 9、`MaterialListResolverTest` 6、`FurnitureTemplateConfigTest` 7、`ConfigLoaderTest` 34、`ComponentProfileRendererTest` 30、`CabinetTokenConfigTest` 5、`InteriorLightingTest` 8、`LightFieldTest` 5；0 失败/错误/跳过），`build -x test` 成功（本地 `mod/build/libs/buildgen-1.0.0.jar` 904,272B）；未跑全量、未实机、未部署。

- t1045（已完成）：`mcwfurnitures:*_couch` 独立状态映射与 `TokenStateResolver` 形态兼容替代/保底；`SOFA` 池可按木种/染色选到 MCW 或 AF，普通模板仍整栋每槽一首选（不按组合或单格随机），MCW 外转角在有 AF 时改用 AF、否则退本栋木种楼梯。公共材质扩至 73 槽（新增 `BENCH`/`STOOL`/`TALLSTOOL` 并扩充 `CHAIR`/`TABLE` 候选；其他 MCW 类别的专用状态映射未在本批核验）。定向 102/102（`CabinetTokenConfigTest` 4、`ConfigLoaderTest` 32、`FurnitureTemplateConfigTest` 7、`ComponentProfileRendererTest` 29、`MaterialListResolverTest` 8、`MaterialResolverTest` 22；0 失败/错误/跳过），`build -x test` 成功（本地 `buildgen-1.0.0.jar` 901,728B）。配置指南、家具 README、底座清单、`AGENTS.md` 与施工账已同步；未跑全量、未实机、未部署。
- t1044（已完成）：`SlotRule`/`FallbackTemplate`/`ConfigLoader` 支持 `{wood}`/`{color}` 声明式材料保底，`MaterialResolver` 只展开模板、固定 id 原样使用；`SOFA`/`CHAIR`/`WARDROBE_DOOR`/`WARDROBE_PANEL`/`BED` 等保底随角色/染色，`WoodTypes.remap` 仅保留给旧 `block` 选择器。定向 61/61、`build -x test` 成功。
- t1043（已由 t1044 接续）：删除 `styles/plains/material.json` 的 `materialRoles.furniture="oak"` 角色覆盖，使家具槽跟随风格所选木种；未改 `WoodTypes` 映射。首版依赖运行时改写字面保底，用户指出公共配置仍写死橡木红床且字面 id 不得被改名，配置表达由 t1044 的模板保底替换。
- t1042：模板 token 允许材料槽字符串简写、对象省略 `kind` 默认 `MATERIAL`、省略朝向默认语义 `INTO_ROOM`，显式 `properties.facing` 保留；37 份内置配置对象无冗余 `kind:MATERIAL`/默认 `facing:INTO_ROOM`，其余需显式；配置指南、逐行柜子说明、家具 README、窗户烟囱决议文档及 `AGENTS.md` 已同步。定向 75/75（`ConfigLoaderTest` 30、`CabinetTokenConfigTest` 4、`FurnitureTemplateConfigTest` 7、`WallViewConfigTest` 6、`ComponentProfileRendererTest` 28），`build -x test` 成功；未跑全量、未实机、未部署。
- t1041：统一模板新增 `view:"wall"` 墙面视角并在加载期规范化为既有 `sections`，五份内置柜配置及文档全迁；定向 52/52、`build -x test` 成功。
- t1040：核对底座复用与配置提示词生效；对齐 `FurnitureTemplateConfigTest` 旧期望后 55 项聚焦通过、`build -x test` 成功；清理旧崩溃日志、构建/测试临时产物和 48 份旧 JAR 备份并把施工账压回活文档。
- t1039：模板 `sections.anchors` 省略默认全部普通楼层；`SectionSpec.appliesTo` 统一入口，15 个组件/家具/柜子 JSON 共删 220 条冗余两层列表，显式空数组仍拒绝；`room_structures` 独立必填。定向 43/43、`build -x test` 成功。
- t1038：柜子并入统一二维 `ComponentProfile` 与 `RoomTemplatePlanner`，旧 `CabinetProfile`/`CabinetPlanner` 与旧 JSON 键删除；四柜变体 living 17、bookcase 14、wardrobe 14、kitchen 11；壁灯样本 99→74，`cabinetClearance:1` 保留。柜子/照明/字形聚焦测试通过，旧 `GlyphAndMaterialConfigTest` 删除留下补测项。
- t1037：柜子说明改为通用功能类别、同类只扩候选池、材料/状态映射共用；固定原版槽去掉冗余 `required:true`。
- t1036–t1033：逐行柜子配置说明落在 `styles/plains/cabinets/`；三批去重收口（共享几何/坐标/模板/token/状态/合并/渲染入口、删除死代码）；新增底座复用清单并把“动手前必读”写入 `AGENTS.md`。细节见 `82ed21a` 历史版本。
- 更早里程碑：t966–t990 自定义材料槽/矩形与咬入房间 9-slice/共享行/支撑柱/露台栏杆；t909–t965 2F 基础、公共空间、CSG 墙、特殊房间、文件夹式风格包与构件层表。

## 里程碑

- `7c1611e`（2026-12-16）：t966–t990 收口快照。
- `82ed21a`（2026-12-19）：t991–t1039 照明/家具/柜子/复用收口与提示词规则入库；含 t1040 对齐 `FurnitureTemplateConfigTest` 的修订。
