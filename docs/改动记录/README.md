# 改动记录

> 状态：现行施工账 · 2026-12-21
> 只保留当前状态、未结事项、当前收口与里程碑；已完成批次压成一行，细节查 git 历史。基线 `82ed21a` 收纳 t991–t1039，其后以本账与提交记录为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，960,949B，SHA256 `4260A08BDAC3361768235940EA24E7F369B3B9EA4CD46C4B522FAF7F648B4AE1`，`GENERATOR_VERSION 124`（2026-12-22 00:47 构建并部署；部署前备份 `mods/buildgen-1.0.0.jar.bak-20261222-004716`，954,161B，旧 SHA256 `8098AE2F0E0D95A251057662D5102692674BDD42E7E5646B62474F34F5106897` / 版本123）。本地 `mod/build/libs/buildgen-1.0.0.jar` 同大小同哈希。本批棚屋家具独立目录/先落位与衣柜 windowPolicy=avoid；未实机目视。
- 仓库基线：`82ed21a`（t991–t1039 统一模板/照明/配色/柜子与底座复用收口）；`8bb255d` 为上一提交基线；当前收口覆盖材料、柜子、照明、墙层字形与文档测试清理。
- 规范入口：`AGENTS.md`、`docs/代码底座与复用清单.md`、`docs/配置指南-风格包与建筑.md`（3.3 字形、3.6–3.9 构件/照明/家具、3.11 用户材料边界、第 7 节 building、第 11 节柜子）；柜子逐行说明见 `styles/plains/cabinets/柜子配置说明-逐行注释.md`。
- 材料口径：风格 `colors`/`wood`/`stone` 三项独立白名单，省略或空分别等于全部 16 染色 / 11 原版木材 / `families.stone` 全部 15 变体；`maxColors`（默认 3）、`maxWoods`/`maxStones`（默认各 1）控制本栋从白名单选出的不重复类型数。`materialRoles` 显式角色（建筑覆盖优先）直接指定；未绑定角色取 `default`；无 `default` 时未绑定槽按声明顺序轮转使用本栋所选木材/石材调色板。染色槽按 `styleColorSlots` 顺序轮转所选染色；`SOFA_SLAB`/`TALLSTOOL`/`TEA_TABLE` 等旧材料口径已从现行说明清除。`common.json` 由用户专属维护，AI 只读；实际槽名、候选、颜色/木种/石材行为以磁盘配置与当前代码为准。
- 示例风格 `plains`：`pack.json` 显式 `wood:[oak,dark_oak,spruce,birch]`、`maxWoods:1`、`maxStones:1`、`colors:[]`、`maxColors:3`、`stone` 省略=全选；`material.json` 直接角色 `stairs/slab/trim_a=birch`、`roof/trim_b/door/fence=dark_oak`、`post/trapdoor_a=spruce`，`default:oak`、`furniture:oak`；所有未指定家具/柜子落橡木。旧吊盘材料槽 `CEILING_LIGHT_PLANKS` 已移除；当前公共+风格有效槽共 64 个，其中本批在风格侧新增固定槽 `COBBLED_DEEPSLATE_STAIRS`/`DEEPSLATE_TILE_STAIRS`（`common.json` 未改）。
- 柜子：唯一规划路径 `RoomTemplatePlanner`，`ComponentProfile` 统一模板；四柜自包含匿名 `view:"wall"` 宽表，无 `_common`/`extends`/`use`/变体 id。恢复可选 `length:{min,max}`、`cornerTurn`、`cornerPlaceholder`、`cornerFill`：沿墙追加模块到放不下或上限，未满上限到凸角可转相邻墙一次；路径总长含角格占位并在区间内，占位不跨方向覆盖。现行四柜 `kitchen 3..8`、`bookcase 2..6`、`living 2..6`、`wardrobe 1..4`，均 `cornerTurn:true`、`cornerPlaceholder:"A"`，厨房仅站立行占位、其余 `cornerFill:true`。旧独立 `CabinetProfile/CabinetPlanner` 类与 `modules/layouts/fill/sequence/rows/front` 不恢复；现行模板级 `windowPolicy`（allow/avoid；仅 wardrobe=avoid）为新增窗避让策略。
- 字形：柜子/家具 `view:"wall"` 的 `layers[].grid` 与旧 `sections[].grid` 共用显式 token、内置方向/半砖/原木/轮廓字形；`glyphSlots` 绑定材料槽（如 `STAIR:CHAIR` 时 `↑` 为椅子、语义 `TOWARD_WALL`=背向房间中心）。显式同名 token 优先，未知字符报 undeclared token。墙层行仍顶行高、列沿切向；全家具（含 shack 与普通 room/cabinet）均墙面基准：底行 `FLOOR+1`（world `floorY+1`），`normalizeWallView` 不按 placement 特判、不设额外基准根键。
- 室内照明：`ceiling_light.json`/`wall_light.json` 配置驱动（`lighting.mode=pendant/supplement`），Java 只保留通用选位/光场算法，不写死方块、阈值、权重或 `'L'/'F'`。吊灯配置 `F:FLOOR` 完整方块灯盘 + `⇑⇐⇒⇓` top 倒梯饰圈 + `L:LANTERN(hanging=true)`；`TOP offset:-1` 仅 pendant 可写真实顶棚行（原位置须非空气顶棚方块，可替换 top 半砖/倒梯/横梁），`offset:0` 灯体占 `ceilingY-1` 原空位，每个灯体 token 正上方须有同列 fixture token 或真实非空气顶棚。壁灯 `minExistingBrightness:6`、`minSpacing:3`、`brightnessWeight:10_000_000`、`distanceWeight:1`、`lightToken:L`、`mountToken:F` 全在 JSON；LightField 补光与 `cabinetClearance:1` 不变。
- 状态映射：模组方块经 `state_mappings.json` 按所选方块 id 改写；`TokenStateResolver` 中动态 `facing` 映射（`$facing/$facingOpposite`/VarMap）不再被显式相对 `properties.facing` 覆盖，literal facing 仍可覆盖。MCW Counter/drawer-counter 反向 facing 映射保留；AF drawer、vanilla barrel 等保持各自语义。
- 构件顺序与唯一路径：`BEFORE_OPENINGS`（`stair_rooms`、`chimney`、`support_posts`）；`AFTER_OPENINGS`：`doors` → **`shack`（含独立 `shack_furniture/` 棚屋家具）** → `windows` → `attic_ladder` → `dormer` → `living_atrium` → `terrace_railing_light` → `ceiling_light` → 普通 `cabinets` → 普通房间家具；`AFTER_FURNITURE`：`exterior_wall_light` → `wall_light`（最后）。`WindowPlanner.componentRing` 只收 `component.shack*`。墙/外壳、屋顶、平台、楼梯、门等唯一生产路径未变；`living_atrium` 住宅默认不启用。

- 2026-12-21 19:22 上一版：贴真实外墙的 L 形阶梯轮廓棚屋（自造 L 形/入口通道并集/版本117）——已由本批矩形差集重写取代，细节查 git `a9eb892`。

## 当前批次：2026-12-22 棚屋专用家具独立目录、shack先落位/窗前家具后置、wardrobe windowPolicy=avoid（版本124）

- **棚屋家具有独立新目录**：`styles/plains/shack_furniture/`（四件 `anvil`/`forging_furnace`/`smelting_furnace`/`smithing_table`），`pack.json` 独立 `shackFurniture` 清单登记；`StylePack.shackFurnitureTemplates()` 新增 accessor（`LoadedStylePack` 新增独立 map 字段，`PlainsStyleProfile` 委托）。普通 `furniture/` 与 `furnitureTemplates()` 仅剩 `bed_set`/`desk_set`/`dining_table_set`/`sofa_set`；`ConfigLoader` 加载 `shack_furniture/` 并严格校验：`furniture` 清单出现 `placement:"shack"` 报错、`shackFurniture` 非 shack 报错、重复 id/跨清单重复报错；棚屋模板不进 `ComponentCatalog` 普通家具集合、不由 `RoomTemplatePlanner` 放置，只由 `ShackComponent.pieces` 读独立 accessor。四个文件含用户手改 smelt（`V=magma_block` 无 `properties`、旧式 `sections`、无 `view`）原样移动保留；新增 `shack_furniture/README.md`，更新 `furniture/README.md` 与指南/底座。
- **windowPolicy**：`ComponentProfile` 新增嵌套枚举 `WindowPolicy {ALLOW, AVOID}` 与 record 字段（缺省 null→ALLOW）；`ConfigLoader` 根键新增 `windowPolicy`，仅 `kind:"furniture"`（普通家具/柜子/棚屋模板均可用）可写，值 `allow`/`avoid`（忽略大小写），其他值 `ConfigException`，构件层表写该键也报错。普通家具、bookcase/living_cabinet/kitchen_cabinet、棚屋家具未写默认 `allow`；`wardrobe.json` 显式 `"windowPolicy":"avoid"`。
- **执行顺序**：`ShackComponent.phase` 改为 `AFTER_OPENINGS`；`WindowComponent.phase` 改回 `AFTER_OPENINGS`；`HouseComponents.applyAll` 在 AFTER_OPENINGS 固定排序 `doors(0) → shack(1) → windows(2) → attic_ladder(3) → dormer(4) → living_atrium(5) → terrace_railing_light(6) → ceiling_light(7) → 未知组件(10,保持相对顺序)`，随后 cabinets → 普通 room furniture；`ExteriorWallLight`/`WallLight` 仍 `AFTER_FURNITURE`，实际顺序 exterior→wall_light 最后。`WindowPlanner.componentRing` 仍只收 `component.shack*`；窗在屋顶/棚屋结构就绪后、普通室内家具/柜子/灯之前选位，不再被后置室内件屏蔽。
- **衣柜避窗实现**：`ComponentWorld` 增缓存 `windowColumns(storeyFloor, ceiling)`（当前层 `component.windows*` 意图的 plan XZ 列，put 清缓存）；`RoomTemplatePlanner` 对 `windowPolicy=AVOID` 模板在 `tryCandidate` 校验整段候选：每个切向列 `anchor` 背墙格或自身为窗列即淘汰（另查 gap 内格），已放置 token（含 AIR 占位）若在窗列亦淘汰，使普通家具换朝向/墙段/宽度退让；柜子 `placeTemplate` 同样走 `tryCandidate`，某模块碰撞则换起点/长度/宽度/fallback；`cornerPlaceholderResult` 对占位格自身与四邻墙列查窗，窗前不再写占位。`ALLOW` 完全不调用窗列过滤（仅保留既有 exact world.get 逐格占用/阻挡校验）。判据不新增窗方块/窗帘白名单，复用共享世界已选 owner `component.windows*`。
- **实测（种子0/2/3/4/6/11/12/29/104/109/1896005419575819629，1F/2F）**：全部有墙窗（`component.windows` 26~74 token），`component.wardrobe` 6~41 token 且仍正常生成；逐 token 审计 wardrobe 同层无任何一列等于窗玻璃/窗帘格或紧邻/背墙为已选窗列（0 违规）；允许家具/柜子（bed/sofa/dining/bookcase/kitchen/living 等）仍在窗前直接放置（多 owner 观测），窗编译后全部保留；棚屋四件计数与 smelt35/穿顶、支撑柱穿透、外墙/露台/壁灯与 wall_light 数量正常。
- 改动文件：`ComponentProfile.java`、`ConfigLoader.java`、`StylePack.java`、`LoadedStylePack.java`、`PlainsStyleProfile.java`、`ShackComponent.java`、`WindowComponent.java`、`WindowPlanner.java`（注释）、`HouseComponents.java`、`ComponentWorld.java`、`RoomTemplatePlanner.java`、`HouseGenerator.java`（123→124）；`pack.json`、`furniture/{anvil,forging_furnace,smelting_furnace,smithing_table}.json`→`shack_furniture/`、`wardrobe.json`、`furniture/README.md`、新增 `shack_furniture/README.md`、`cabinets/柜子配置说明-逐行注释.md`；测试 `ShackBlacksmithTest`、`FurnitureTemplateConfigTest`、`ConfigLoaderTest`、`InteriorLightingTest`、新增 `WindowPolicyOrderTest`；`AGENTS.md`、指南、底座清单、本账。`common.json`/`support_posts.json`/`house.json` 未改。
- 测试：受影响/相关 **18套 154项，151通过 / 3项既有基线失败**：`WindowPolicyOrderTest`2、`ShackBlacksmithTest`9、`HouseGeneratorTest`10、`UpperFloorPlannerTest`6、`RoomStructureRendererTest`10、`ComponentProfileRendererTest`32、`LogGlyphGenerationTest`1、`LightingComponentTest`3、`AutoBlockGenerationTest`3、`InteriorLightingTest`10、`LightFieldTest`5、`UpperOverhangCeilingTest`1、`ConfigLoaderTest`37、`CabinetTokenConfigTest`5、`FurnitureTemplateConfigTest`7、`WallViewConfigTest`7 全部通过；`WindowPolicyTest` 3项/2失败（旧夹具引用已删 `window_wall_3`）与 `WindowComponentTest` 3项/1失败（`gableWindows...` 旧断言只认 `glass_pane`，实际为风格染色玻璃板）为仓库既有基线失败。另 `HouseBlockPlannerTest` 33项/11失败，失败集合与 HEAD `c10e8c9` 基线一致（旧 posts/window/door/roof 断言），本批无新增。未跑全量。
- 状态：已完成；`build -x test` 成功并部署。
- 结果：JAR **960,949B**，SHA256 `4260A08BDAC3361768235940EA24E7F369B3B9EA4CD46C4B522FAF7F648B4AE1`，版本 **124**；本地/部署同哈希。前版本备份 `mods/buildgen-1.0.0.jar.bak-20261222-004716`（954,161B，旧 SHA256 `8098AE2F0E0D95A251057662D5102692674BDD42E7E5646B62474F34F5106897`）。临时探针已删除，`mod/build/tmp` 无本轮文件。未实机目视。
- 遗留：① 仓库既有基线失败（HouseBlockPlannerTest 11、WindowPolicyTest 2、WindowComponentTest gable 1；此前 WindowAudit/TopRoofCoverage/Chimney 旧基线）未在本批处理；② 棚屋仍为独立 AFTER_OPENINGS 矩形差集，未并入正式 annex 九宫格；③ 未实机复测用户手改 smelt 岩浆块效果与 wardrobe 窗前新位置。

## 当前批次：2026-12-22 窗位避让只避棚屋室外构件（版本123）

- 现象：实装棚屋后绝大多数窗户消失。根因：`WindowComponent` 延后到 `AFTER_FURNITURE` 后，`WindowPlanner.componentRing` 对所有 `owner.startsWith("component.")` 的意图按2D x,z周围1格全部屏蔽；此时普通室内房间家具/柜子/吊灯等早已写入，导致几乎所有墙窗候选都被室内家具误判为遮挡。
- 修复：`componentRing` 仅收录 `owner.startsWith(ShackComponent.OWNER)` 的棚屋室外柱/贴外墙家具/棚顶件；室内房间家具、柜子、室内外灯具等一律不参与窗位避让。山墙窗逻辑不变。`WindowPlanner.componentRing` 改包级可见以便直接回归。
- 测试：新增 `WindowComponentTest.onlyOutdoorShackPiecesJoinTheWindowClearanceRing`：`component.living_cabinet/bed_set/ceiling_light/terrace_railing_light` 不入环，`component.shack.furniture.smelting_furnace` 邻域入环；新增项通过。复核 `ShackBlacksmithTest`9、`HouseGeneratorTest`10、`InteriorLightingTest`10 均通过。既有 `WindowComponentTest.gableWindows...`（旧断言只认 `glass_pane`，实际风格产出 `light_blue_stained_glass_pane`，1失败）与 `WindowPolicyTest` 2项（旧夹具期望已不存在的 `window_wall_3`）为仓库基线失败，与本批无关。未跑全量。
- 状态：已完成；已构建部署 `954,161B` / SHA `8098AE2F0E0D95A251057662D5102692674BDD42E7E5646B62474F34F5106897` / 版本123，备份 `mods/buildgen-1.0.0.jar.bak-20261222-000517`（同次首次部署另生成同内容 `bak-20261222-000455`）。未实机目视，用户 `magma_block` 手改保留。

## 上一批次：2026-12-21 2F悬出抹掉1F天花梁/挂边/角柱实机修复（种子 1896005419575819629）

- 实机种子 `1896005419575819629`（house plains，目标2F，原点1291,-61,-774）：`ground.floor()` 7房252净格（living/kitchen/bedroom_1/dining/study/bathroom/stair_room）；`upper` 7房208净格，`upperFloorColumns`（各上层 room.projectionCube 并集）340列，`upperProj - ground.floor().floorCells()` 悬出重叠146列（其中66列落在1F wallCells）。原 `HouseBlockPlanner.twoFloors` 的 `out.removeIf(y==upperY && upperOverlapColumns && owner wall/ceiling.*/corner.post*)` 不仅清墙/结构柱，也把1F天花板皮肤删掉。
- 根因证据（重建修复前 groundStructure）：upperY（floorY+5）处地面结构原始应有 ceiling.beam71、ceiling.fill112、ceiling.trim140、天花板皮肤原木角柱60；其中悬出重叠列上有 **ceiling.beam41 + 天花板角柱29** 被原 removeIf 全部删除。之后 `upperStructure` 以低优先级写出 floor.upper/wall/corner.post.upper 填进这些列，最终编译在重叠列只剩 0 根 ceiling.beam、0 根 ceiling 角柱，改为 floor.upper28（浅色木板底面）及上层墙/柱；1F室内 clear 格虽仍有 ceiling token，但外圈/屋檐投影环上的深色原木梁与角木在悬出边界整段消失，正是截图现象。楼梯/灯具等更高优先级覆盖只影响少量室内格，非本bug。
- 修复（现有唯一路径/优先级，不做种子特判）：`twoFloors` 的悬出清理只删除低优先级（`priority < ROOF_PRIORITY-2`，即<48）的宿主结构 `wall`/`corner.post`（结构柱21/墙20），**保留所有 `ceiling.*` 与天花板皮肤角柱（优先级 ROOF_PRIORITY-1=49）**。共享行上 1F 天花板49仍高于2F floor.upper10/wall20/corner.post.upper21（FLOOR模式抬升后48也仍低于49）；没有1F天花板的悬出列照旧由 upperStructure 写2F木板/边梁/悬挑柱；DOUBLE模式1F天花板在upperY-1不占共享行，逻辑不变。
- 语义区分：`RoomStructureRenderer.ownerFor` 在 `y==ceilingY` 的天花板皮肤角柱 owner 由 `corner.post` 改名为 **`ceiling.post`**（结构承重柱仍 `corner.post`/`corner.post.upper`）；`isAboveRoofSkin` 用 `ceiling.` 前缀覆盖该 owner，屋顶皮规则不变；外墙壁灯等只认结构 `corner.post*`，不受影响；`RoomStructureRendererTest.ceilingCornerPostStaysBelowRoofPriority` 同步断言新owner。
- 修复后实测（同种子）：重叠列编译后有 **ceiling.beam39、ceiling.post27、floor.upper20**，其余为真实超悬出墙/门/支撑；被较高优先级合法覆盖的仅 2 beam（upper doors）与 2 ceiling.post（upper doors）；7个1F房间全部 clear 格在upperY仍为 CEILING/ceiling_light/stair_rooms/door；2F 所有 clear 格在upperY均实心，超出1F天花板部分保留 floor.upper20 + wall/corner.post.upper，未开洞。9个2F悬出种子（1896005419575819629、3、4、6、11、12、29、104、109）：重叠列原始 ceiling.beam 38~66、ceiling.post 28~48；编译后 ceiling.beam 34~60、ceiling.post 26~44，其余均为合法高优先级覆盖，无任何一列被 upper floor/wall/corner.post.upper 抢走。
- 新增回归：`UpperOverhangCeilingTest.overhangKeepsGroundCeilingLogsAndStillBuildsUpperFloorBeyondThem` 覆盖上述9个2F悬出种子：断言重叠列仍有 ground ceiling.beam/post、每个 ground ceiling intent编译后只能为自身或合法更高优先级（roof/door/ceiling_light/stair/chimney/support/shack/windows），不得变为 floor.upper/wall/corner.post.upper；1F每房clear格均有天花板皮肤或灯/楼梯/门；2F所有clear格编译后非空且超悬出部分仍有 upper-owned floor/wall/corner；目标种子 beam/post/floor 低阈值。
- 改动文件：`HouseBlockPlanner.java`、`RoomStructureRenderer.java`、`HouseGenerator.java`（121→122）、`RoomStructureRendererTest.java`、新增 `UpperOverhangCeilingTest.java`、`AGENTS.md`、配置指南、本账。用户手改的 `smelting_furnace.json`（V=lava→magma_block并去掉properties）原样保留，未修改/未回退。
- 测试：新增/受影响通过 15套 **153项 / 0失败**：UpperOverhangCeilingTest 1、HouseGeneratorTest 10、UpperFloorPlannerTest 6、ComponentProfileRendererTest 32、RoomStructureRendererTest 10、ShackBlacksmithTest 9、LogGlyphGenerationTest 1、LightingComponentTest 3、AutoBlockGenerationTest 3、InteriorLightingTest 10、LightFieldTest 5、ConfigLoaderTest 37、FurnitureTemplateConfigTest 7、WallViewConfigTest 7、CabinetTokenConfigTest 5（其中部分套件为本轮并行/重复执行，最终同一构建均通过；未跑全量）。**既有基线失败（非本批引入，已在 HEAD aff6693 复测确认同套件同失败数）**：`HouseBlockPlannerTest` 33项/11失败（1F/2F posts owner、旧屋顶/window/doors断言等基线即失败；本批修复前后同为该11项，未新增）；`HouseBlockPlannerWindowAuditTest` 1项/1失败（基线同）；`TopRoofCoverageTest` 3项/2失败（基线同）；`ChimneyTest` 4项失败为已删除 `house_chimney` 蓝图旧测试（unknown building blueprint，与本批无关）。
- 状态：已完成；`build -x test` 成功并部署。
- 结果：JAR **954,145B**，SHA256 `2376EFE04F993F9B002FCC0678059C1D23C200E1A9E5507B7E3E58C5F1439E76`，版本 **122**；本地/部署同哈希。前版本备份 `mods/buildgen-1.0.0.jar.bak-20261221-235249`（954,178B，旧 SHA256 `272E5ADF43E156E21E271FB9BFBB2E812831CA27F7B8D51C1B02E490E46D4826`）。临时探针/日志已删除，`mod/build/tmp` 无本轮文件。未实机目视。
- 遗留：① 1F天花板外圈梁在无上层悬出时仍按既有屋顶/下层檐优先级被屋檐/门/灯合法覆盖（例如本种子部分 beam 被 roof.lower/terrace.eave 取代），属原屋顶规则，非上层地板导致；② HouseBlockPlannerTest 等基线失败属既有技术债，未在本批处理；③ 未实机复测，建议用目标种子重新生成目视1F顶棚悬出边界。

## 当前批次：2026-12-21 纠正模板基准口径：撤回额外基准字段，smelt 改无 view 的旧式 sections 墙面基准

- 纠正：上一版误解用户对 smelting 的“地面基准”要求。正确口径：家具模板（含 shack）始终是墙面基准 FLOOR+1；smelting_furnace.json 要求不写 `view:"wall"`，改用既有旧式 `sections`。撤回上一版在 ConfigLoader 新增的垂直基准根键解析/校验/传递及四模板 JSON 中对应字段；根键白名单恢复，出现该未知字段由严格校验拒绝，不保留第二套自描述字段或 placement 特判。
- `ConfigLoader.normalizeWallView` 恢复统一 `offset=height`：wall-view 家具/柜子/构件底行均 FLOOR+1，不再按 shack 分类。四件家具 JSON 删除旧 NBT y0 的空垫层底行，底行改为真实最低家具行；这样实际方块高度与用户此前看到版本完全一致（不整体下移错位）：anvil 4×3×1（y1）、forging 4×4×3（y1..y3）、smithing 2×1×1（y1）、smelt 3×3×6（y1..y6，35个真实token）。
- 四模板格式：`anvil`/`forging_furnace`/`smithing_table` 保持 `view:"wall"`+`layers`，仅删空垫层底行，加载后 sections min offset=1；`smelting_furnace.json` 转旧式 `sections`（无 `view`、无 `layers`）：width3，6 个 section offset1..6，`grid` 行=进深0..4（前3行进深实体图案，后两行 `~~~` 保留两格净空→reservedDepth5）。offset1 `DDD/DDD/DDD`；offset2 `←D→/DVD/←F→`；offset3/4 `.D./D.D/.D.`；offset5 `.D./DDD/.D.`（5个真实D，含中心）；offset6 `.↑./←.→/.↓.`。保留 glyphSlots STAIR 固定深板岩楼梯槽+全箭头楼梯、固定 D=深板岩/F=高炉/V=岩浆 token；用户后续手动加长只需在 sections 顶部追加上层 offset。
- 烟道穿顶不变：smelt +40 在 y+5 顶穿棚屋顶（编译后 roof=local roof−5），y+6 顶部继续向上；靠墙/连通/2F柱穿透/窗灯顺序/host roof 保护均保持上一提交 `85d826c` 成果。
- 回归测试：四模板原始 JSON 不含额外基准字段、smelt 原始 JSON 无 `"view"`/`"layers"` 且有 `"sections"`；加载后底行 offset=1 且携带真实家具 token；每 section 5 行进深/anchors 省略；实际生成块高度：smelt 各 y 偏移数量 `{1:9,2:9,3:4,4:4,5:5,6:4}`、anvil/smithing 全在 y1、forging 全在 y1..3；向原始模板注入该未知根键必须抛 `ConfigException`。
- 测试：受影响 10 套 **125 项全过 / 0 失败**（ShackBlacksmithTest 9、ConfigLoaderTest 37、FurnitureTemplateConfigTest 7、WallViewConfigTest 7、CabinetTokenConfigTest 5、HouseGeneratorTest 10、AutoBlockGenerationTest 3、ComponentProfileRendererTest 32、InteriorLightingTest 10、LightFieldTest 5），未跑全量。
- 状态：已完成；`build -x test` 成功并部署。
- 结果：JAR **954,178B**，SHA256 `272E5ADF43E156E21E271FB9BFBB2E812831CA27F7B8D51C1B02E490E46D4826`，版本 **121**；本地/部署同哈希。前版本备份 `mods/buildgen-1.0.0.jar.bak-20261221-231743`（954,636B，旧 SHA256 `5A51CC6C91C86F34C682B6FF5CF7B719BF2626E1646AFBBB282D89F75027A9DA`）。临时探针已删除，`mod/build/tmp` 无本轮文件。未实机目视。
- 遗留：① 仍是 AFTER_FURNITURE 独立矩形差集组件，未并入 GroundFloorPlanner/FloorPlan/RoomStructureRenderer 正式 annex 九宫格。② 1F/贴主屋檐矩形棚顶在宿主 roof/corner 列留空由宿主占据（不覆盖主屋）；未实机复测。

## 上一批次：2026-12-21 棚屋细节修正：精确2F投影、四角柱、窗户延迟、外墙装饰mode2

- 屋顶多咬一格修正：新增 `HouseBlockPlanner.upperFloorColumns(UpperFloorPlan)`，与 `twoFloors` 原1F屋顶口径一致，取上层各 `RoomPlan.projectionCube()` 并集。`ShackFurniturePacker` 屋顶主面与檐口的扣除/大件避让改用该精确2F房间投影，并叠加真实上层竖向结构列（从原始 `out` 读取 corner/support posts、wall、floor.upper、ceiling.*、stair_rooms、chimney，避免被 `roof.lower` 胜出覆盖后漏判）。`roof.upper/roof.lower` 屋檐、外墙壁灯/吊灯等非结构装饰不再咬屋顶；1F结构仍按差集咬入。
- 四角柱配置化：新增 `components/shack_corner_posts.json`（`LOG:CORNER_POST`、墙线0、宽3、depth0..2 居中 `●` 5层）并登记 `pack.json.components`；`ShackComponent.cornerPostIntents` 按完整棚屋矩形四角应用该模板，`baseOffset` 对齐 world `floorY` 起5格。被建筑咬掉的角格不在 usable，天然不写；其余写 `spruce_log[axis=y]`。当前种子2~4根随咬入自然变化，不再只写2根入口柱。
- 窗户延迟：`WindowComponent.phase` AFTER_OPENINGS→AFTER_FURNITURE；`HouseComponents` 对 AFTER_FURNITURE 显式排序 shack→windows→exterior_wall_light→未知构件→wall_light。窗规划读取含棚屋柱/家具的 `ComponentWorld`，避开贴外墙遮挡窗位的家具；山墙窗沿用原选择。
- 外墙装饰不咬屋顶：保留用户手改 `support_posts.json.replaceModes`；`ConfigLoader` 允许 replaceModes 使用字形族别名 `STAIR/SLAB/LOG`，展开为内置箭头+轮廓梯/半砖/原木字符（`STAIR:2,$:2,h:2,v:2` 合法且生效）。`ExteriorWallLightComponent.phase` 改 AFTER_FURNITURE 排在 shack 后，其既有 `F:2,L:2` 只填未被占用的空位；`support_posts` 仍 BEFORE_OPENINGS、`wall_light` 最后。棚顶+20 高于普通构件，最终编译保留棚顶且灯具/支柱仍正常。
- 影响面：上述构件/解析/规划/测试/文档，不改家具模板、`common.json`、`house.json`或普通住宅主屋顶。`GENERATOR_VERSION` 维持118。受影响10套 **123项全过**（Shack7、ConfigLoader37、Furniture7、WallView7、Cabinet5、HouseGenerator10、AutoBlock3、ComponentRenderer32、InteriorLighting10、LightField5），未跑全量。已构建部署 `952,077B`/`ADD69212…537D97`/版本118，备份 `mods/buildgen-1.0.0.jar.bak-20261221-204332`；未实机目视。
- 状态：已完成。

## 上一批次：2026-12-21 铁匠棚屋回归矩形差集：完整矩形屋檐、入口留距、2F 咬入与家具避让

- 要改什么/用户最终口径：棚屋回到完整矩形候选而非自定义阶梯多边形；不能紧贴入户门，墙面距门至少留 2 格；建筑本体以差集方式咬入棚屋矩形（仅靠建筑墙面处非矩形），棚屋地面/屋顶/外围檐口保持完整矩形规律（被建筑咬掉处除外）；允许棚屋在入户门旁、建筑拐角与侧面生成；允许在 2F 下方生成，2F 投影列不生成棚屋屋顶、2F 已有结构/柱子自然穿透，地面仍归棚屋；家具自动推算，熔炉/锻造炉避开 2F 投影优先落露天/檐下，四件前方 2 格 `~` 净空保留且通道可达；沿用墙面基准、glyphSlots、smelt 穿顶优先级。
- 实际改动文件：`ShackFurniturePacker.java`、`ShackComponent.java`、`ShackPlan.java`、`HouseGenerator.java`（版本 117→118）、`ShackBlacksmithTest.java`、`AGENTS.md`、`docs/配置指南-风格包与建筑.md`、本账。家具模板/`material.json`/`house.json`/`common.json` 本轮不改。
- 算法要点：
  - `ShackFurniturePacker` 枚举 9..13 完整矩形候选（整圈外檐须在 SITE 内），任一矩形格到入口锚点切比雪夫距离 ≥ `MIN_ENTRY_GAP=3`（门边留出两格以上，不压 landing），可位于入口左/右、侧面或拐角；按靠近入口/紧凑/咬入量/2F 外可用量评分，取首个可放四件家具的矩形。
  - 差集：`usable = rectangle \\ 1F groundShell.structuralCells \\ landing \\ 既有地面硬构件`，被建筑咬掉的格子保留本体结构，棚屋不再自造阶梯形状；可用矩形内铺圆石、放两根入口侧 `CORNER_POST` 原木柱（5 高，各列 `axis=y`），不建物理墙。
  - 屋顶 `ShackRoofPlanner`：主 `ROOF_SLAB` bottom 在 `floorY+5` 精确覆盖 `rectangle \\ 1F结构 \\ 既有 y>=5 的宿主列`（主屋屋顶/2F结构/柱列）；矩形外沿整圈 top 低檐在 `floorY+4`，扣除 1F结构、landing、既有 `y>=4` 宿主列。被 1F/2F 咬掉处例外，其余为完整矩形檐口，不再逐列残缺/自定义轮廓。
  - 2F：已有 upper walls/floor/support/corner posts 在 `y>=5` 的列全部不写棚屋屋顶，柱子/楼板自然穿透；`usable` 不排除 2F 结构列，因此 2F 下方可用格仍铺棚屋地面并计入室内空间。
  - 家具：四件按高度优先（锻造/熔炼在前），在最终可用格内自动搜索；两件炉优先背靠真实 `wallCells`，无背墙可行时回退到未覆盖的室内可用格，且**始终避开 2F 投影列**（`upperShell.structuralCells` + 既有 `y>=5` 非 roof 上层柱列）；铁砧/砂轮台可落 2F 下方，偏好远离入口。保留占地=实际矩形+正面两行 `~`（`reservedDepth=depth+2`），任意两件保留占地不重叠；入口/全通道从真实 landing 经留距通道 4 邻可达所有净空，且非 body/非柱可走 floor 全部可达。
  - 优先级不变并验证：结构 `+25`、屋顶 `+20`、普通家具 `+30`、`smelting_furnace +40`；`BlockIntentCompiler` 编译无冲突并保留全部 26 个 smelt token；`~`（AIR）不输出不替换。
- 影响面：仅 `Shack*`/版本/测试/文档；模板字形与地面基准配置沿用上版，`common.json`、`house.json`、普通住宅主屋顶/房间规则未改。受影响 10 套：`ShackBlacksmithTest` 7、`ConfigLoaderTest` 37、`FurnitureTemplateConfigTest` 7、`WallViewConfigTest` 7、`CabinetTokenConfigTest` 5、`HouseGeneratorTest` 10、`AutoBlockGenerationTest` 3、`ComponentProfileRendererTest` 32、`InteriorLightingTest` 10、`LightFieldTest` 5，合计 **123 项全部通过**；未跑全量。
- 状态：已完成（核心骨架落地；未完成见遗留）。
- 结果：`mod\\gradlew.bat --offline build -x test` 成功；`scripts\\deploy.ps1 -NoBuild` 部署 **950,462B**、SHA256 `31B8D9FEF99A9F967DBDD78B5EB3347D3908D8829B4D88C147E574F92A6501BA`、版本 **118**、备份 `mods/buildgen-1.0.0.jar.bak-20261221-195323`（旧 948,719B / `C3FE2684…B6C84FF`）。12 个测试种子（0/2/5/100/3/4/6/11/12/29/104/109）全部生成：矩形 9..13，均满足入口留距、建筑咬入（bite>0）、主屋面=矩形差集、外檐=完整矩形环减咬入、四件自动落位、净空/通道可达；1F+2F 种子 3/4/6/11/12/29/104/109 验证 2F 下方仍有棚屋地面、2F 结构列无棚屋屋顶且有宿主上层列穿透。临时探针已删除。
- 遗留：① 当前仍是 `AFTER_FURNITURE` 独立组件做“矩形差集 + 完整矩形主屋面/外檐环”，**尚未**把棚屋作为正式房间 annex 并入 `GroundFloorPlanner`/`FloorPlan`/`RoomStructureRenderer` 的九宫格生成；所谓“九宫格”目前体现在完整矩形外轮廓/整圈檐口，而非复用房间九宫格模板。② 两件炉优先背墙但若矩形咬入后无可容纳背墙家具的 4×6/3×5 保留块，会回退到未背墙的可用室内格（测试不强制两件皆背墙）。③ 当前 12 个测试种子均找到矩形，无自然跳过样本；候选找不到时返回空不生成。④ 未实机目视，需进游戏检查矩形屋檐与 2F 咬入观感/碰撞。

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
