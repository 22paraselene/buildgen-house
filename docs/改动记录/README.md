# 改动记录

> 状态：现行施工账 · 2026-12-19
> 只保留当前状态、未结事项、当前与最近批次、里程碑；旧批次细节查 git 历史，t991–t1039 完整过程见基线快照 `82ed21a`。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，931,180B，SHA256 `D75AF8447E986ECC900F957583BCD8C4F60BB93E63671D7EC77D1757C475002C`，`GENERATOR_VERSION 115`（2026-12-18 15:14 部署，t1032；备份 `mods/buildgen-1.0.0.jar.bak-20261218-151425`）。本地新构建 `mod/build/libs/buildgen-1.0.0.jar` 未部署。
- 仓库基线：`82ed21a` 收纳 t991–t1039 全部正式源码、配置、测试和文档（159 文件，+21876/−2193），包含统一模板/照明/配色/木材白名单/二维柜子与底座复用收口；t1040 只整理账本和本地临时产物，不改生产逻辑。
- 规范入口：动手前读 `AGENTS.md` 顶部“模板楼层作用域”“动手写代码前必读”与 `docs/代码底座与复用清单.md`；配置改前读 `docs/配置指南-风格包与建筑.md` 对应小节；住宅未结问题见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`。
- 墙、外壳与屋顶唯一生产路径不变：`RoomPlan`/`FloorPlan` → `CsgShellPlan.wallColumns` → `ShellBuilder.wallCells` → `HouseBlockPlanner`；顶层 `RoofCatalog.generate(RoofConfig, RoofRequest)` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`；下层/平台 `LowerPlatformPlanner.plan` → `PlatformPlan` → `HouseBlockPlanner.twoFloors`；`living_atrium` 仍只在测试显式启用。
- 模板与柜子：构件、家具、柜子共用 `ComponentProfile`/`ComponentProfileRenderer`/`TokenTable`/`TokenStateResolver`；`RoomTemplatePlanner` 一条路径落位 `placement.type=room|cabinet`，`CabinetProfile`/`CabinetPlanner`/旧 `modules/layouts/rows/front` 已删除。柜子统一为带权完整二维 `widths`（共享 `_common`、`use`/`mirror`/`fallback`）；`sections.anchors` 省略经 `SectionSpec.appliesTo` 默认全部普通楼层，屋顶与确有层差的段显式声明，`room_structures` 仍独立必填。门/床/箱自动状态走 `AutoBlockProperties`，模组方块状态走 `state_mappings.json`。
- 材料与颜色：`MaterialRules` → `MaterialResolver` → `MaterialPalette`；共 70 槽（common 68 + plains 的 `TABLE_LAMP`、`CEILING_LIGHT_PLANKS`）。list 槽按 `BlockCatalog` 与风格 `wood` 白名单抽候选并整屋每槽统一，无保底且缺席时跳过/放弃 required；`ColorPlan`/`BlockSelector` 保留给自定义 `block` token，木色不随机且不占 16 色预算。
- 构件顺序：`AFTER_OPENINGS` 为 `doors → windows → attic_ladder → dormer → living_atrium → exterior_wall_light → terrace_railing_light → ceiling_light → cabinets → 房间家具`；可选 `MATERIAL` token（`chance`）随模板落位，台灯在床/书桌等模板里，餐桌与厨房柜不放灯；`AFTER_FURNITURE` 仅 `wall_light`，用含全部已落位光源的 `LightField` 补光，并按 `wall_light.json` 的 `cabinetClearance:1` 避开全部实际柜体格（不含前景椅）。不再有独立 `table_light` 组件或 `surfaceLightChances`。
- `house` 是唯一内置建筑；`plains` 保留 `dining_table_set`/`sofa_set`/`bed_set`/`desk_set` 四个参考家具模板，书桌已入书柜变体，`house` 只按现有房间规则引用。配置、照明细节以 `AGENTS.md` 与配置指南为准。

## 当前批次

### 2026-12-19 · t1040 施工账整理、临时文件清理与推送

- 要改什么：核对 `AGENTS.md` 顶部新增硬约束与 `docs/代码底座与复用清单.md` 是否实际生效；把 `FurnitureTemplateConfigTest` 对床/书桌可选台灯及倒置楼梯字形的旧断言对齐现行配置与字形契约；把施工账压回活文档；删除旧崩溃日志、测试/构建临时产物与无用的旧部署备份；提交并推送 `origin/main`。
- 影响面：仅测试期望、施工账和本机被忽略的临时产物；不改生产 Java/JSON/资源，不重新部署。跑受影响配置/字形/照明/规划套件与 `build -x test`，不跑全量。
- 状态：已完成
- 结果：
  - 提示词生效：工作区 `AGENTS.md` 已注入“改代码前必读底座清单、禁止已有入口再造第二份实现、能用 JSON 配置就不新增 Java 双轨”与模板楼层作用域硬规则；`appliesTo` 被渲染器/房间模板/支撑柱/吊顶灯/挑空等入口统一调用，柜子与家具模板已共用 `ComponentProfile`/`RoomTemplatePlanner`，未发现并行的旧规划器。只读查证后未改生产代码。
  - 测试：首次定向运行 55 项、2 项失败，均为 `FurnitureTemplateConfigTest` 的旧期望。已将其更新为：`bed_set` tokens `N/B/L`（`L` 为可选 `TABLE_LAMP`）、`desk_set` 上层 `L.B`/`LB`、倒置 `⇑` 的语义朝向 `INTO_ROOM`；不改生产实现。修订后定向 55/55 通过：`FurnitureTemplateConfigTest` 7、`ComponentProfileRendererTest` 28、`InteriorLightingTest` 8、`LightFieldTest` 5、`CabinetTokenConfigTest` 3、`AutoBlockGenerationTest` 2、`LivingAtriumComponentTest` 1、`ConfigLoaderTest` 默认楼层作用域 1；`build -x test` 成功。未跑全量，未实机，未重新部署。
  - 清理：删除 `crash-reports/` 2 份旧服务端崩溃日志、`mod/mod/` 空目录、`mod/build/{tmp,reports,test-results}` 的测试/构建过程产物，以及 `mods/` 中 48 份旧 JAR 备份；保留当前部署 JAR 与最新回滚备份 `buildgen-1.0.0.jar.bak-20261218-151425`。实例运行日志 `logs/`、`mod/logs/` 按约定保留不动。

## 未结事项

- C10 入户门正上方出现楼梯：近期未再出现，需种子、原点、朝向和门列坐标才能继续，见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`“观察项”。
- 2F 屋顶偶尔与房间投影不符：2026-12-14 核对 800 个种子（394 个双层）未发现使用移动前投影或部分不匹配，已搁置，待复现种子/坐标后继续。
- 讨论项：规则1（正上方 1～2 格有反方向檐时下方是否补檐）、1F 檐是否并入全局后置阶段；未获用户新指令前不推进。
- 家具/构件后续设计项（未开工）：门位整墙候选集（`设计/家具与村庄建筑方案-讨论稿.md` 9.5 节）；同一模板内同字符 token 共用一次方块选择，跨 token 木种/颜色联动（原 `family`）未做；`placement.type` 目前为 `room`/`cabinet`，其他宿主策略按需新增。
- 测试补回：t1038 迁移时旧 `GlyphAndMaterialConfigTest` 因编码损坏被删，非柜子字形/材料的原有覆盖需按清单补回（现由 `CabinetTokenConfigTest`、`FurnitureTemplateConfigTest`、`ConfigLoaderTest` 的聚焦断言部分覆盖）。
- 既有测试基线：t1039 记录较宽套件的其他旧断言漂移（`ConfigLoaderTest` 4、`AtticLadderComponentTest` 2、`DormerComponentTest`/`SupportPostComponentTest`/`WindowComponentTest` 各 1，多为旧配置字段或 fixture），本轮只修正了 `FurnitureTemplateConfigTest` 的 2 项并重跑上列聚焦 55 项；其余未在本轮复测，不当作现行失败计数，后续动到相应逻辑时先对齐契约再更新或修复。

## 最近收口摘要（旧批次细节查 git 历史）

- t1039：模板 `sections.anchors` 省略默认全部普通楼层；`SectionSpec.appliesTo` 统一入口，15 个组件/家具/柜子 JSON 共删 220 条冗余两层列表，显式空数组仍拒绝；`room_structures` 独立必填。定向 43/43、`build -x test` 成功。
- t1038：柜子并入统一二维 `ComponentProfile` 与 `RoomTemplatePlanner`，旧 `CabinetProfile`/`CabinetPlanner` 与旧 JSON 键删除；四柜变体 living 17、bookcase 14、wardrobe 14、kitchen 11；壁灯样本 99→74，`cabinetClearance:1` 保留。柜子/照明/字形聚焦测试通过，旧 `GlyphAndMaterialConfigTest` 删除留下补测项。
- t1037：柜子说明改为通用功能类别、同类只扩候选池、材料/状态映射共用；固定原版槽去掉冗余 `required:true`。
- t1036–t1033：逐行柜子配置说明落在 `styles/plains/cabinets/`；三批去重收口（共享几何/坐标/模板/token/状态/合并/渲染入口、删除死代码）；新增底座复用清单并把“动手前必读”写入 `AGENTS.md`。细节见 `82ed21a` 历史版本。
- 更早里程碑：t966–t990 自定义材料槽/矩形与咬入房间 9-slice/共享行/支撑柱/露台栏杆；t909–t965 2F 基础、公共空间、CSG 墙、特殊房间、文件夹式风格包与构件层表。

## 里程碑

- `7c1611e`（2026-12-16）：t966–t990 收口快照。
- `82ed21a`（2026-12-19）：t991–t1039 照明/家具/柜子/复用收口与提示词规则入库；含 t1040 对齐 `FurnitureTemplateConfigTest` 的修订。