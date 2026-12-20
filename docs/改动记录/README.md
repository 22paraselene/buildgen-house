# 改动记录

> 状态：现行施工账 · 2026-12-21
> 只保留当前状态、未结事项、当前收口与里程碑；已完成批次压成一行，细节查 git 历史。基线 `82ed21a` 收纳 t991–t1039，其后以本账与提交记录为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，917,574B，SHA256 `813F3A2F9E9302276304C4526A69127D54D83D2C7B5AFE3E6D9A6F16A494FF79`，`GENERATOR_VERSION 115`（2026-12-20 23:55 部署；部署前备份 `mods/buildgen-1.0.0.jar.bak-20261220-235549`，历史备份在 `mods/` 同目录）。本地 `mod/build/libs/buildgen-1.0.0.jar` 同哈希。之后仅整理文档/测试，生产逻辑未变。
- 仓库基线：`82ed21a`（t991–t1039 统一模板/照明/配色/柜子与底座复用收口）；`8bb255d` 为上一提交基线；当前收口覆盖材料、柜子、照明、墙层字形与文档测试清理。
- 规范入口：`AGENTS.md`、`docs/代码底座与复用清单.md`、`docs/配置指南-风格包与建筑.md`（3.3 字形、3.6–3.9 构件/照明/家具、3.11 用户材料边界、第 7 节 building、第 11 节柜子）；柜子逐行说明见 `styles/plains/cabinets/柜子配置说明-逐行注释.md`。
- 材料口径：风格 `colors`/`wood`/`stone` 三项独立白名单，省略或空分别等于全部 16 染色 / 11 原版木材 / `families.stone` 全部 15 变体；`maxColors`（默认 3）、`maxWoods`/`maxStones`（默认各 1）控制本栋从白名单选出的不重复类型数。`materialRoles` 显式角色（建筑覆盖优先）直接指定；未绑定角色取 `default`；无 `default` 时未绑定槽按声明顺序轮转使用本栋所选木材/石材调色板。染色槽按 `styleColorSlots` 顺序轮转所选染色；`SOFA_SLAB`/`TALLSTOOL`/`TEA_TABLE` 等旧材料口径已从现行说明清除。`common.json` 由用户专属维护，AI 只读；实际槽名、候选、颜色/木种/石材行为以磁盘配置与当前代码为准。
- 示例风格 `plains`：`pack.json` 显式 `wood:[oak,dark_oak,spruce,birch]`、`maxWoods:1`、`maxStones:1`、`colors:[]`、`maxColors:3`、`stone` 省略=全选；`material.json` 直接角色 `stairs/slab/trim_a=birch`、`roof/trim_b/door/fence=dark_oak`、`post/trapdoor_a=spruce`，`default:oak`、`furniture:oak`；所有未指定家具/柜子落橡木。旧吊盘材料槽 `CEILING_LIGHT_PLANKS` 已移除，风格材料 62 槽。
- 柜子：唯一规划路径 `RoomTemplatePlanner`，`ComponentProfile` 统一模板；四柜自包含匿名 `view:"wall"` 宽表，无 `_common`/`extends`/`use`/变体 id。恢复可选 `length:{min,max}`、`cornerTurn`、`cornerPlaceholder`、`cornerFill`：沿墙追加模块到放不下或上限，未满上限到凸角可转相邻墙一次；路径总长含角格占位并在区间内，占位不跨方向覆盖。现行四柜 `kitchen 3..8`、`bookcase 2..6`、`living 2..6`、`wardrobe 1..4`，均 `cornerTurn:true`、`cornerPlaceholder:"A"`，厨房仅站立行占位、其余 `cornerFill:true`。旧独立 `CabinetProfile/CabinetPlanner` 类与 `modules/layouts/fill/sequence/rows/front/windowPolicy` 不恢复。
- 字形：柜子/家具 `view:"wall"` 的 `layers[].grid` 与旧 `sections[].grid` 共用显式 token、内置方向/半砖/原木/轮廓字形；`glyphSlots` 绑定材料槽（如 `STAIR:CHAIR` 时 `↑` 为椅子、语义 `TOWARD_WALL`=背向房间中心）。显式同名 token 优先，未知字符报 undeclared token。墙层行仍顶行高、底行 `FLOOR+1`、列沿切向。
- 室内照明：`ceiling_light.json`/`wall_light.json` 配置驱动（`lighting.mode=pendant/supplement`），Java 只保留通用选位/光场算法，不写死方块、阈值、权重或 `'L'/'F'`。吊灯配置 `F:FLOOR` 完整方块灯盘 + `⇑⇐⇒⇓` top 倒梯饰圈 + `L:LANTERN(hanging=true)`；`TOP offset:-1` 仅 pendant 可写真实顶棚行（原位置须非空气顶棚方块，可替换 top 半砖/倒梯/横梁），`offset:0` 灯体占 `ceilingY-1` 原空位，每个灯体 token 正上方须有同列 fixture token 或真实非空气顶棚。壁灯 `minExistingBrightness:6`、`minSpacing:3`、`brightnessWeight:10_000_000`、`distanceWeight:1`、`lightToken:L`、`mountToken:F` 全在 JSON；LightField 补光与 `cabinetClearance:1` 不变。
- 状态映射：模组方块经 `state_mappings.json` 按所选方块 id 改写；`TokenStateResolver` 中动态 `facing` 映射（`$facing/$facingOpposite`/VarMap）不再被显式相对 `properties.facing` 覆盖，literal facing 仍可覆盖。MCW Counter/drawer-counter 反向 facing 映射保留；AF drawer、vanilla barrel 等保持各自语义。
- 构件顺序与唯一路径：`AFTER_OPENINGS` `doors→windows→attic_ladder→dormer→living_atrium→exterior_wall_light→terrace_railing_light→ceiling_light→cabinets→房间家具`，`AFTER_FURNITURE` 仅 `wall_light`。墙/外壳、屋顶、平台、楼梯、门等唯一生产路径未变；`living_atrium` 住宅默认不启用。

## 当前批次：2026-12-21 日志/文档口径清理与过时断言删除

- 要清理什么：
  - 重写 `cabinets/柜子配置说明-逐行注释.md`：一份全面伪代码示例（根键、组合/转角字段、tokens/全部字形族、block selector、各宽度选项、depth/layers/mirror/fallback/roomArea）逐条行内注释，其余只留简短要点；删除旧双轨、旧 slot/材料口径长文。
  - 同步现行说明到磁盘实际配置：`dining_table_set` 宽3补 `TTT` 行；`sofa_set` 茶几槽 `SOFA_SLAB→TEA_TABLE`；`desk_set` 现行 3宽/2宽、台灯/搁架层；`bookcase` 椅子用 `↑` + `glyphSlots.STAIR:CHAIR`；柜子说明恢复长度/转角字段并指向配置指南；`ColorPlan` 注释标为旧 `block` 选择器，不再称风格木材默认 oak。
  - 删除过时测试断言：`ColorPlanTest` 示例风格默认木材由旧 `[oak]` 改为当前四项白名单；`HouseGeneratorTest` 删除旧屋面檐口必须正好在墙顶、走廊地板必须从楼梯出口后第一格起、三层降级 notes、旧地面窗密度/必有窗断言；门框支撑保留检查并接受当前 `door.*` 自身门框/门楣与 `floor.ground/porch` 支撑。保留的生成断言覆盖单/双层、无悬空/冲突、窗覆盖墙、门上下叶、确定性等。
  - 清理临时文件：删除 `crash-reports/`（含 23:47 旧 JAR 对未适配箭头墙层报错的崩溃记录，23:55 后已修复）、`mod/build/tmp/*.log`、过期临时待办 `docs/待办-柜子排布绕过项.md` 与已完成 `docs/待办-材料匹配口径修正.md`、旧实机截图 `docs/实机核验/2026-12-20/`；保留未来自动分类计划 `docs/计划-新MOD-ID自动分类与近似匹配.md`。压缩本施工账为当前状态+本次批次+一行摘要。
- 影响面：文档、注释、测试清理；生产代码仅 `ColorPlan` Javadoc，无行为变化；`common.json`/用户模板配置不改不格式化。定向验证 `WallViewConfigTest`、`ConfigLoaderTest`、`CabinetTokenConfigTest`、`FurnitureTemplateConfigTest`、`ComponentProfileRendererTest`、`ColorPlanTest`、`HouseGeneratorTest`；`build -x test`，提交并推送。
- 状态：已完成
- 结果：上述文档已更新，过时断言已删；定向 7 套 **108 项全部通过**（WallView 7、ConfigLoader 37、CabinetToken 5、FurnitureTemplate 7、ComponentProfileRenderer 32、ColorPlan 10、HouseGenerator 10）；`InteriorLightingTest` 10 项在前批已通过，其代码路径未变。未跑全量；提交并推送 `main`（见 git 最新提交）。

## 未结事项

- `common.json` 是用户维护文件，仍有待用户决定是否修正的条目（AI 不代改）：`COUNTER` tags 内的 `mcwfurnitures:oak_cupboard_counter` 更像 ID 而非 tag；`WARDROBE` 引用 `mcwfurnitures:wardrobe`、`mcwfurnitures:double_wardrobe` 与真实 tag 可能不符；`slotRoles` 仍含旧键 `SOFA_SLAB`、`TALLSTOOL` 且未列 `BOOKSHELF`/`DESK`/`TEA_TABLE`。当前缺失角色会走 `default`，不会崩溃，但候选池完整性由用户配置决定。
- 新 MOD ID 自动分类/近似匹配仅完成计划，待扩充模组样本后再动手。
- `docs/配置指南-风格包与建筑.md` 仍很长，历史设计稿（`设计/`）明确为留档、不作现行依据；后续按主题继续瘦身。

## 2026-12-20 收口摘要（细节查 git 历史）

- 材料匹配：实现颜色/木材/石材独立白名单与 `maxColors/maxWoods/maxStones` 调色板轮转；`default` 真正回退未绑定角色；示例恢复橡木家具并明确四项木白名单；新增石材配置、校验与多类型测试。
- MCW 状态映射与朝向：按已安装 3.4.1/AF/Farmer’s Delight 实际 blockstate 校准 Counter/Tall/Wide/Couch/Desk/Chair/Stool/Drawer 等属性；修复显式 `properties.facing` 覆盖动态映射导致床头柜反向的问题，AF/vanilla 对照保留。
- 柜子组合：从旧 JAR 备份反编译确认旧规则，按现行 `widths[]` 在 `RoomTemplatePlanner` 恢复长度上下限、沿墙追加、凸角自动转折、角格占位/填充、前景深度防重叠与候选选优；四柜采用现行长度/转角配置。
- 室内照明：`ceiling_light`/`wall_light` 改为 `lighting` 配置驱动；移除旧整块木板吊盘，改用用户指定 `F:FLOOR` 完整方块灯盘 + 倒梯饰圈挂在真实顶棚行，灯笼紧贴灯盘下方；`TOP offset:-1` 只对 pendant 开放；壁灯阈值/间距/权重/令牌全入 JSON。
- 墙层字形：`view:"wall"` 接受内置方向/半砖/原木/轮廓字形；`glyphSlots.STAIR:CHAIR` + `↑` 等可直接用于 `bookcase` 椅子，朝向沿用地面基准语义。

## 里程碑

- `8bb255d`（2026-12-19）：柜子变体自包含匿名重构基线。
- `82ed21a`（2026-12-19）：t991–t1039 照明/家具/柜子/复用收口；更早 `7c1611e`、`a549647`、`fc2189e` 等查 git 历史。
