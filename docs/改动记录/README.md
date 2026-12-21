# 改动记录

> 状态：现行施工账 · 2026-12-21
> 只保留当前状态、未结事项、当前收口与里程碑；已完成批次压成一行，细节查 git 历史。基线 `82ed21a` 收纳 t991–t1039，其后以本账与提交记录为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，948,719B，SHA256 `C3FE2684A137EB36167B1EF6DB1570D4A4599AF4E68371786B61BF5DBB6C84FF`，`GENERATOR_VERSION 117`（2026-12-21 19:22 部署；部署前备份 `mods/buildgen-1.0.0.jar.bak-20261221-192227`，944,170B，旧 SHA256 `F147D1FDDA3D9C1271DC3D22DEDA658B266718E681823A33ED54483CCDB26954`）。本地 `mod/build/libs/buildgen-1.0.0.jar` 同大小同哈希。本轮为贴真实外墙的 L 形棚屋改版，未实机目视。
- 仓库基线：`82ed21a`（t991–t1039 统一模板/照明/配色/柜子与底座复用收口）；`8bb255d` 为上一提交基线；当前收口覆盖材料、柜子、照明、墙层字形与文档测试清理。
- 规范入口：`AGENTS.md`、`docs/代码底座与复用清单.md`、`docs/配置指南-风格包与建筑.md`（3.3 字形、3.6–3.9 构件/照明/家具、3.11 用户材料边界、第 7 节 building、第 11 节柜子）；柜子逐行说明见 `styles/plains/cabinets/柜子配置说明-逐行注释.md`。
- 材料口径：风格 `colors`/`wood`/`stone` 三项独立白名单，省略或空分别等于全部 16 染色 / 11 原版木材 / `families.stone` 全部 15 变体；`maxColors`（默认 3）、`maxWoods`/`maxStones`（默认各 1）控制本栋从白名单选出的不重复类型数。`materialRoles` 显式角色（建筑覆盖优先）直接指定；未绑定角色取 `default`；无 `default` 时未绑定槽按声明顺序轮转使用本栋所选木材/石材调色板。染色槽按 `styleColorSlots` 顺序轮转所选染色；`SOFA_SLAB`/`TALLSTOOL`/`TEA_TABLE` 等旧材料口径已从现行说明清除。`common.json` 由用户专属维护，AI 只读；实际槽名、候选、颜色/木种/石材行为以磁盘配置与当前代码为准。
- 示例风格 `plains`：`pack.json` 显式 `wood:[oak,dark_oak,spruce,birch]`、`maxWoods:1`、`maxStones:1`、`colors:[]`、`maxColors:3`、`stone` 省略=全选；`material.json` 直接角色 `stairs/slab/trim_a=birch`、`roof/trim_b/door/fence=dark_oak`、`post/trapdoor_a=spruce`，`default:oak`、`furniture:oak`；所有未指定家具/柜子落橡木。旧吊盘材料槽 `CEILING_LIGHT_PLANKS` 已移除；当前公共+风格有效槽共 64 个，其中本批在风格侧新增固定槽 `COBBLED_DEEPSLATE_STAIRS`/`DEEPSLATE_TILE_STAIRS`（`common.json` 未改）。
- 柜子：唯一规划路径 `RoomTemplatePlanner`，`ComponentProfile` 统一模板；四柜自包含匿名 `view:"wall"` 宽表，无 `_common`/`extends`/`use`/变体 id。恢复可选 `length:{min,max}`、`cornerTurn`、`cornerPlaceholder`、`cornerFill`：沿墙追加模块到放不下或上限，未满上限到凸角可转相邻墙一次；路径总长含角格占位并在区间内，占位不跨方向覆盖。现行四柜 `kitchen 3..8`、`bookcase 2..6`、`living 2..6`、`wardrobe 1..4`，均 `cornerTurn:true`、`cornerPlaceholder:"A"`，厨房仅站立行占位、其余 `cornerFill:true`。旧独立 `CabinetProfile/CabinetPlanner` 类与 `modules/layouts/fill/sequence/rows/front/windowPolicy` 不恢复。
- 字形：柜子/家具 `view:"wall"` 的 `layers[].grid` 与旧 `sections[].grid` 共用显式 token、内置方向/半砖/原木/轮廓字形；`glyphSlots` 绑定材料槽（如 `STAIR:CHAIR` 时 `↑` 为椅子、语义 `TOWARD_WALL`=背向房间中心）。显式同名 token 优先，未知字符报 undeclared token。墙层行仍顶行高、列沿切向；普通 room/cabinet 底行 `FLOOR+1`，唯一例外 `placement.type:"shack"` 地面基准（底行 `floorY`）。
- 室内照明：`ceiling_light.json`/`wall_light.json` 配置驱动（`lighting.mode=pendant/supplement`），Java 只保留通用选位/光场算法，不写死方块、阈值、权重或 `'L'/'F'`。吊灯配置 `F:FLOOR` 完整方块灯盘 + `⇑⇐⇒⇓` top 倒梯饰圈 + `L:LANTERN(hanging=true)`；`TOP offset:-1` 仅 pendant 可写真实顶棚行（原位置须非空气顶棚方块，可替换 top 半砖/倒梯/横梁），`offset:0` 灯体占 `ceilingY-1` 原空位，每个灯体 token 正上方须有同列 fixture token 或真实非空气顶棚。壁灯 `minExistingBrightness:6`、`minSpacing:3`、`brightnessWeight:10_000_000`、`distanceWeight:1`、`lightToken:L`、`mountToken:F` 全在 JSON；LightField 补光与 `cabinetClearance:1` 不变。
- 状态映射：模组方块经 `state_mappings.json` 按所选方块 id 改写；`TokenStateResolver` 中动态 `facing` 映射（`$facing/$facingOpposite`/VarMap）不再被显式相对 `properties.facing` 覆盖，literal facing 仍可覆盖。MCW Counter/drawer-counter 反向 facing 映射保留；AF drawer、vanilla barrel 等保持各自语义。
- 构件顺序与唯一路径：`AFTER_OPENINGS` `doors→windows→attic_ladder→dormer→living_atrium→exterior_wall_light→terrace_railing_light→ceiling_light→cabinets→房间家具`，`AFTER_FURNITURE` 仅 `wall_light`。墙/外壳、屋顶、平台、楼梯、门等唯一生产路径未变；`living_atrium` 住宅默认不启用。

## 当前批次：2026-12-21 铁匠铺改版：贴真实外墙的 L 形棚屋、2 格净空与字形家具

- 要改什么/用户最终口径：
  - 选址不再固定 9×9：棚屋贴入户门左/右侧真实建筑外墙，沿实际凹凸墙段生成；两件大炉 (`forging_furnace` 4×4×3、`smelting_furnace` 3×3×4) 背靠真实外墙（可各贴同一侧不同深度/方向墙段），由两件墙边占位决定一条腿；远离入户门的回折边放 `anvil`(4×3×1) 与 `smithing_table`(2×1×1)，由它们的宽度/位置决定伸出长度，整体 L 形；近入口一侧留空通行。无可依附墙/放不下时本次不生成，不丢远处。
  - 地面/外轮廓由实际 L 形家具占位、前方 2 格净空与入口通道的并集/外包决定，允许正交阶梯形；不铺无关大矩形。室内圆石地面、入口边柱用风格 `CORNER_POST` 原木；`ShackRoofPlanner` 按实际轮廓逐列铺主屋面 (`ROOF_SLAB` bottom，`floorY+5`) 与入口边界外沿低檐 (`top`，`floorY+4`)，不超出占用轮廓。
  - 四模板 `view:"wall"` `layers` 前方各补两行全 `~`（AIR）；渲染跳过，`ShackFurniturePacker` 按深度+2 预留且其他家具/入口通道不可占。普通 room/cabinet 语义不变。
  - `smelting_furnace` 非占位 token 写出优先级高于棚顶/普通构件，可穿其他结构；`~` 不输出不替换；用 `BlockIntentCompiler` 验证无冲突。
  - `forging_furnace`/`smelting_furnace` 改用 `ComponentProfile` 内置箭头/半砖/轮廓字形 + `glyphSlots`；`plains/material.json` 增加固定深板岩楼梯槽（`COBBLED_DEEPSLATE_STAIRS`/`DEEPSLATE_TILE_STAIRS`），不改 `common.json`；锻造炉混用两种楼梯可保留少量瓦梯显式 token，熔炼炉基本全字形。棚屋四模板以世界 `floorY` 为底行（旧 NBT y0 圆石垫层由地面承担，家具 y1 起），仅 `placement.type="shack"` 显式地面基准解析/渲染，不改普通家具 `FLOOR+1`。
  - 重写 `ShackBlacksmithTest` 覆盖 L 形四件、大件靠真实外墙、小件在远门回折边、凹凸/扩大轮廓适应、每件前方两格 `~` 保留且不输出、可达、烟道穿顶优先级、house 默认启用、多种子不 detached、无墙跳过；受影响既有套件按新口径更新。
- 影响面：`Shack*`、`ConfigLoader`/renderer 的 shack 地面基准、`HouseComponents`/版本、`plains/furniture/{anvil,forging_furnace,smelting_furnace,smithing_table}.json`、`plains/material.json`、`house.json`、`AGENTS.md`、配置指南、改动记录；不跑全量。
- 实际改动文件：
  - `ShackComponent`/`ShackFurniturePacker`/`ShackPlan`/`ShackRoofPlanner` 重写：真实外墙候选（入口左/右、沿边 12 格内、外法向/凹凸墙段、背墙须为真实 `wallCells`）；大件按高度取前两件（锻造/熔炼）背墙，小件（铁砧/砂轮台）在沿边最远离入口的回折边朝入口排列，按宽度 4+2 沿外法向展开、背边紧接墙腿最远端之后，整体 L 形；保留占地=大件+小件实际矩形（深度含两行 `~`），地板/屋顶=保留占地 ∪ 入口通道（最小连接+入口侧加宽到两列，柱子取入口侧最外两端）；全部保留格校验不压真实结构、不压 landing、不占既有硬构件（棚顶 y+5 可覆盖屋檐/山墙软梯、半砖与上层角柱，2F 真实结构仍拒绝）；超 24 格入口绕行或找不到紧凑墙对即跳过。屋顶主 bottom 在 `floorY+5` 精确覆盖 floor，入口边界外沿 top 在 `floorY+4` 一圈 lip，无侧出挑。
  - `ConfigLoader.normalizeWallView` 只对 `placement.type:"shack"` 的 furniture wall-view 用地面基准（sections offset=height-1，底行 offset=0）；普通 room/cabinet/组件保持旧基线。`ShackComponent.pieces` 从模板解析 `depth`/`reservedDepth`（`max(depth+2, 最远非 NONE 行)`）与 `height`；手动统一 `TokenStateResolver` 渲染跳过 NONE/AIR，AIR 不输出不替换。优先级 `STRUCTURE +25`、`ROOF +20`、普通家具 `+30`、`smelting_furnace +40`（均相对 `COMPONENT_PRIORITY`）；`BlockIntentCompiler` 编译通过且保留全部 smelt token。
  - `forging_furnace.json`/`smelting_furnace.json`/`anvil.json`/`smithing_table.json`：全改地面基准（补 y0 空行），正面后加两层 `~`（`~:AIR`）；熔炼炉楼梯全部箭头，锻造炉 14 个深板岩圆石楼梯全部箭头（原 outer_left/right 简化为同朝向/半砖直梯）、仅 6 个深板岩瓦楼梯显式状态 token l..q（`slot:DEEPSLATE_TILE_STAIRS`）。`material.json` 加固定槽；`GENERATOR_VERSION 116→117`；`HouseGenerator` 只需版本。
  - 测试：重写 `ShackBlacksmithTest` 6 项；`ConfigLoaderTest` 槽数断言 62→64。
- 影响面：未改 `common.json`、普通住宅主屋顶/房间规则、`house.json`（默认启用沿用）。受影响 10 套：`ShackBlacksmithTest` 6、`ConfigLoaderTest` 37、`FurnitureTemplateConfigTest` 7、`WallViewConfigTest` 7、`CabinetTokenConfigTest` 5、`HouseGeneratorTest` 10、`AutoBlockGenerationTest` 3、`ComponentProfileRendererTest` 32、`InteriorLightingTest` 10、`LightFieldTest` 5，合计 **122 项全部通过**；未跑全量。
- 状态：已完成（实机未目视）。
- 结果：`mod\gradlew.bat --offline build -x test` 成功；`scripts\deploy.ps1 -NoBuild` 已部署 948,719B、SHA256 `C3FE2684A137EB36167B1EF6DB1570D4A4599AF4E68371786B61BF5DBB6C84FF`、版本 117、备份 `mods/buildgen-1.0.0.jar.bak-20261221-192227`。当前种子实测：生成 0/1/2/5/100/101（floor 面积含柱/主屋面 77/87/72/74/87/89，均为非满矩形阶梯轮廓，入口及全部净空/通道可达）；种子 3/4/11 因无紧凑可依附墙对跳过且不输出任何棚屋/家具。遗留：为满足固定规划场地（北侧 z≥-10）与“不远离入口”，只选紧凑可依附墙对，覆盖种子有限；外转角地形简化为直梯（不再保留 NBT outer_left/right）；未实机目视，建议进游戏 `/buildgen generate house plains 0` 与换种子检查观感/碰撞。

- 2026-12-21 19:22 上一版铁匠铺（固定9×9棚屋/三虚拟墙 packer/NBT四家具，版本116）已被本批 L 形改版取代；细节查 git `41d96df`。

## 上一收口：2026-12-21 日志/文档口径清理与过时断言删除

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
