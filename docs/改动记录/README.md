# 改动记录

> 状态：现行施工账 · 2026-12-21
> 只保留当前状态、未结事项、当前收口与里程碑；已完成批次压成一行，细节查 git 历史。基线 `82ed21a` 收纳 t991–t1039，其后以本账与提交记录为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，954,636B，SHA256 `5A51CC6C91C86F34C682B6FF5CF7B719BF2626E1646AFBBB282D89F75027A9DA`，`GENERATOR_VERSION 120`（2026-12-21 22:29 构建并部署；部署前备份 `mods/buildgen-1.0.0.jar.bak-20261221-222909`，953,840B，旧 SHA256 `3BD390E283AD6C61D9FCFB899AC608E6FBF89095B92D628D3E66CD2384C200D2`）。本地 `mod/build/libs/buildgen-1.0.0.jar` 同大小同哈希。未实机目视。
- 仓库基线：`82ed21a`（t991–t1039 统一模板/照明/配色/柜子与底座复用收口）；`8bb255d` 为上一提交基线；当前收口覆盖材料、柜子、照明、墙层字形与文档测试清理。
- 规范入口：`AGENTS.md`、`docs/代码底座与复用清单.md`、`docs/配置指南-风格包与建筑.md`（3.3 字形、3.6–3.9 构件/照明/家具、3.11 用户材料边界、第 7 节 building、第 11 节柜子）；柜子逐行说明见 `styles/plains/cabinets/柜子配置说明-逐行注释.md`。
- 材料口径：风格 `colors`/`wood`/`stone` 三项独立白名单，省略或空分别等于全部 16 染色 / 11 原版木材 / `families.stone` 全部 15 变体；`maxColors`（默认 3）、`maxWoods`/`maxStones`（默认各 1）控制本栋从白名单选出的不重复类型数。`materialRoles` 显式角色（建筑覆盖优先）直接指定；未绑定角色取 `default`；无 `default` 时未绑定槽按声明顺序轮转使用本栋所选木材/石材调色板。染色槽按 `styleColorSlots` 顺序轮转所选染色；`SOFA_SLAB`/`TALLSTOOL`/`TEA_TABLE` 等旧材料口径已从现行说明清除。`common.json` 由用户专属维护，AI 只读；实际槽名、候选、颜色/木种/石材行为以磁盘配置与当前代码为准。
- 示例风格 `plains`：`pack.json` 显式 `wood:[oak,dark_oak,spruce,birch]`、`maxWoods:1`、`maxStones:1`、`colors:[]`、`maxColors:3`、`stone` 省略=全选；`material.json` 直接角色 `stairs/slab/trim_a=birch`、`roof/trim_b/door/fence=dark_oak`、`post/trapdoor_a=spruce`，`default:oak`、`furniture:oak`；所有未指定家具/柜子落橡木。旧吊盘材料槽 `CEILING_LIGHT_PLANKS` 已移除；当前公共+风格有效槽共 64 个，其中本批在风格侧新增固定槽 `COBBLED_DEEPSLATE_STAIRS`/`DEEPSLATE_TILE_STAIRS`（`common.json` 未改）。
- 柜子：唯一规划路径 `RoomTemplatePlanner`，`ComponentProfile` 统一模板；四柜自包含匿名 `view:"wall"` 宽表，无 `_common`/`extends`/`use`/变体 id。恢复可选 `length:{min,max}`、`cornerTurn`、`cornerPlaceholder`、`cornerFill`：沿墙追加模块到放不下或上限，未满上限到凸角可转相邻墙一次；路径总长含角格占位并在区间内，占位不跨方向覆盖。现行四柜 `kitchen 3..8`、`bookcase 2..6`、`living 2..6`、`wardrobe 1..4`，均 `cornerTurn:true`、`cornerPlaceholder:"A"`，厨房仅站立行占位、其余 `cornerFill:true`。旧独立 `CabinetProfile/CabinetPlanner` 类与 `modules/layouts/fill/sequence/rows/front/windowPolicy` 不恢复。
- 字形：柜子/家具 `view:"wall"` 的 `layers[].grid` 与旧 `sections[].grid` 共用显式 token、内置方向/半砖/原木/轮廓字形；`glyphSlots` 绑定材料槽（如 `STAIR:CHAIR` 时 `↑` 为椅子、语义 `TOWARD_WALL`=背向房间中心）。显式同名 token 优先，未知字符报 undeclared token。墙层行仍顶行高、列沿切向；普通 room/cabinet 底行 `FLOOR+1`，唯一例外 `placement.type:"shack"` 地面基准（底行 `floorY`）。
- 室内照明：`ceiling_light.json`/`wall_light.json` 配置驱动（`lighting.mode=pendant/supplement`），Java 只保留通用选位/光场算法，不写死方块、阈值、权重或 `'L'/'F'`。吊灯配置 `F:FLOOR` 完整方块灯盘 + `⇑⇐⇒⇓` top 倒梯饰圈 + `L:LANTERN(hanging=true)`；`TOP offset:-1` 仅 pendant 可写真实顶棚行（原位置须非空气顶棚方块，可替换 top 半砖/倒梯/横梁），`offset:0` 灯体占 `ceilingY-1` 原空位，每个灯体 token 正上方须有同列 fixture token 或真实非空气顶棚。壁灯 `minExistingBrightness:6`、`minSpacing:3`、`brightnessWeight:10_000_000`、`distanceWeight:1`、`lightToken:L`、`mountToken:F` 全在 JSON；LightField 补光与 `cabinetClearance:1` 不变。
- 状态映射：模组方块经 `state_mappings.json` 按所选方块 id 改写；`TokenStateResolver` 中动态 `facing` 映射（`$facing/$facingOpposite`/VarMap）不再被显式相对 `properties.facing` 覆盖，literal facing 仍可覆盖。MCW Counter/drawer-counter 反向 facing 映射保留；AF drawer、vanilla barrel 等保持各自语义。
- 构件顺序与唯一路径：`AFTER_OPENINGS` `doors→windows→attic_ladder→dormer→living_atrium→exterior_wall_light→terrace_railing_light→ceiling_light→cabinets→房间家具`，`AFTER_FURNITURE` 仅 `wall_light`。墙/外壳、屋顶、平台、楼梯、门等唯一生产路径未变；`living_atrium` 住宅默认不启用。

- 2026-12-21 19:22 上一版：贴真实外墙的 L 形阶梯轮廓棚屋（自造 L 形/入口通道并集/版本117）——已由本批矩形差集重写取代，细节查 git `a9eb892`。

## 当前批次：2026-12-21 实机新bug：柜子转角占位撞烟囱AIR、1F棚顶覆盖主屋、smelt烟囱加长与JSON自描述GROUND

- A 随机生成失败 `component.chimney air vs component.living_cabinet stripped_oak_log`：
  - 复现：8线程并行扫 1200 个伪随机长种子，命中 **5 例**（2922888740691765078、64435589732603273、4943985395278562861、-7644784895247527029、-8418752208640172221），全部同点 `LocalPos[right=0,y=1,forward=15]`。堆栈：`RoomTemplatePlanner.commitResult → ComponentWorld.put → BlockIntentMerger`。
  - 根因：`RoomTemplatePlanner.cornerPlaceholderResult` 写柜子转角占位 token（living_cabinet `A=ATTIC_TRIM`，材料即 stripped_oak_log）时只生成 intents，未复核共享世界；烟囱 AIR 内腔已在该格且优先级同为 60，提交时撞等优先级冲突。与棚屋/优先级/窗延迟无关，`RoomInteriorSupport.flood4` 抽取的 `terminalsReachable` 语义与原 BFS 相同；是既有柜子转角占位漏洞。
  - 修复：`cornerPlaceholderResult` 接收共享 `ComponentWorld`，对每个占位行复核 `room.cells().contains(corner)` 与 `world.get(local(...)) == null`；已有烟囱/其它构件则淘汰该柜子候选并尝试后续路径。回归 `randomConflictSeedsAndExplicitNegativeSeedCompileWithoutFailures` 覆盖5个复现种子+指定/包裹种子完整 assemble+compile 不抛错；其他套件不回退。
- B 指定种子 `-25793973023635057701`（1F、降层、慢、棚顶切主屋）：
  - 解析说明：报告十进制数 `-25793973023635057701` 超出 signed long 范围；按 2^64 包裹得 `-7347228949925506085`，而删末位 `-2579397302363505770` 才复现“1F + 二层未能生成降一层”。两者都纳入回归。
  - 证据（修复前）：`-2579397302363505770` 组装 3.0s、floors=1、notes=[二层未能生成，已生成一层]；2F 尝试正是在 cabinets 阶段撞上述烟囱AIR/柜子占位异常而回退 1F。修复柜子占位后同种子恢复 **floors=2、notes=[]、约1.2s**，不再降层。
  - 1F 根因：`upperProjection` 仅覆盖2F/真贯穿列；1F 主屋 roof/corner/ceiling 在 canopy 行 y+5 不在其中，`protectedRoof` 当时尚不存在，棚顶（priority+20）直接覆盖 1F `corner.post@y+5` 与主屋 `roof@y+5`（如 `-...770` 旧1F候选：roof y+5 10格、y+6 1格、corner.post y+5 1格被覆盖）；主屋 roof/天花板/角柱被切。
  - 修复：`ShackFurniturePacker` 从原始 rawOut 计算 `protectedRoof`（宿主在 y+5 的非 support_posts 列，排除 upperProjection）与 `protectedEave`（宿主/支撑柱在 y+4 的非 upperProjection 列）；`roofMain` 额外扣除 `protectedRoof`、`eaveLip` 扣除 `protectedEave`，棚顶永不写入/覆盖主屋 roof/ceiling/corner/eave；支撑柱仍只允许主屋面 y+5 覆盖、y+6 穿透；大炉 `bigAvail` 也排除 `protectedRoof`，避免加长烟道撞主屋屋顶。1F/2F 正常生成棚屋，位置/家具/窗/灯顺序保持；12 测试种子均生成，1F 棚顶沿主屋檐留空由宿主占据，2F 继续 roomProjection+真贯穿列。
- C smelt 模板真正地面基准与烟囱加长：
  - `ConfigLoader` 根键新增 `floorBaseline`（仅 furniture wall-view；仅 `GROUND`/`FLOOR+1`）：显式 GROUND 直接按底行=world floorY 展平，普通 room/cabinet 未写仍 FLOOR+1；旧 shack 未写字段保留兼容回退。四件 `furniture/*.json` 均显式写 `"floorBaseline":"GROUND"`，底行即旧 NBT y0 地面垫层（全空/净空行），家具从 y1 起。
  - `smelting_furnace.json` 地基层行数 5→7、高度 3×3×6、真实 token 26→35：保留 y1..y4 原炉体；y+5 新增烟道圈（depth0 `.D.`、depth1 `DDD`、depth2 `.D.`，共5个真实 D，含中心格，能真实替换 y+5 棚顶）；y+6 顶部楼梯圈（`.↑.`/`←.→`/`.↓.`）长出屋顶；AIR `~` 净空两列仍 7 行全 `~`。模板字形仍全箭头、无显式楼梯 token；固定槽/优先级不变。
- D 不改回上一轮靠墙/连通/2F柱穿透/窗灯顺序；`support_posts.json`/`common.json`/`house.json` 未改。
- 改动文件：`RoomTemplatePlanner.java`、`ShackFurniturePacker.java`、`ConfigLoader.java`、`HouseGenerator.java`（119→120）、`styles/plains/furniture/{forging_furnace,smelting_furnace,anvil,smithing_table}.json`、`ShackBlacksmithTest.java`（9项）、`AGENTS.md`、配置指南、本账。
- 测试：受影响10套 **125项全过**（Shack9、ConfigLoader37、Furniture7、WallView7、Cabinet5、HouseGenerator10、AutoBlock3、ComponentRenderer32、InteriorLighting10、LightField5），未跑全量。新增/加强：1F/2F全部12种子最终编译断言 roofMain=矩形\1F结构\upper/penetration\protectedRoof，eave同口径，主屋 roof/ceiling/corner 永不被棚顶覆盖；smelt y+5 5个真实token被编译保留并实际替换棚顶（compiled roof=local roof−5），y+6 长出；smelt模板原始JSON含 `"floorBaseline":"GROUND"`、offset0全空、offset5/6有真实token、parsed as room接地仍GROUND/删字段回FLOOR+1；5个冲突种子+指定负数种子 assemble+compile不抛错、<30s；模板原始JSON直读断言。
- 状态：已完成；`build -x test` 成功并部署。
- 结果：JAR **954,636B**，SHA256 `5A51CC6C91C86F34C682B6FF5CF7B719BF2626E1646AFBBB282D89F75027A9DA`，版本 **120**；本地/部署同哈希。前版本备份 `mods/buildgen-1.0.0.jar.bak-20261221-222909`（953,840B / `3BD390E2…7A9DA` 前半 `3BD390E2…`）。临时探针已删除，`mod/build/tmp` 无本轮文件。未实机目视。
- 遗留：① 仍是 AFTER_FURNITURE 独立矩形差集组件，未并入 GroundFloorPlanner/FloorPlan/RoomStructureRenderer 正式 annex 九宫格。② 1F 棚顶会在主屋屋檐/corner 列留空（由宿主占据而不被覆盖），视觉上靠墙一侧可能非完整矩形檐；若需完全矩形檐且无缺口，应进一步只选主屋顶投影外矩形或跳过（当前为保留1F棚屋与家具位置采用 host-roof 留空）。③ 未实机复测。
- 说明：上一批次“熔炉靠墙/内部连通 + 2F柱缺口与replaceModes根因”已由 root 收口进提交 `4671780`；其关键成果保留：无墙回退已删、walkable 单连通/开放边校验、flood4共享、support_posts y+5覆盖/y+6穿透、smelt/窗/灯配置沿用。

## 上一批次：2026-12-21 棚屋细节修正：精确2F投影、四角柱、窗户延迟、外墙装饰mode2

- 屋顶多咬一格修正：新增 `HouseBlockPlanner.upperFloorColumns(UpperFloorPlan)`，与 `twoFloors` 原1F屋顶口径一致，取上层各 `RoomPlan.projectionCube()` 并集。`ShackFurniturePacker` 屋顶主面与檐口的扣除/大件避让改用该精确2F房间投影，并叠加真实上层竖向结构列（从原始 `out` 读取 corner/support posts、wall、floor.upper、ceiling.*、stair_rooms、chimney，避免被 `roof.lower` 胜出覆盖后漏判）。`roof.upper/roof.lower` 屋檐、外墙壁灯/吊灯等非结构装饰不再咬屋顶；1F结构仍按差集咬入。
- 四角柱配置化：新增 `components/shack_corner_posts.json`（`LOG:CORNER_POST`、墙线0、宽3、depth0..2 居中 `●` 5层）并登记 `pack.json.components`；`ShackComponent.cornerPostIntents` 按完整棚屋矩形四角应用该模板，`baseOffset` 对齐 world `floorY` 起5格。被建筑咬掉的角格不在 usable，天然不写；其余写 `spruce_log[axis=y]`。当前种子2~4根随咬入自然变化，不再只写2根入口柱。
- 窗户延迟：`WindowComponent.phase` AFTER_OPENINGS→AFTER_FURNITURE；`HouseComponents` 对 AFTER_FURNITURE 显式排序 shack→windows→exterior_wall_light→未知构件→wall_light。窗规划读取含棚屋柱/家具的 `ComponentWorld`，避开贴外墙遮挡窗位的家具；山墙窗沿用原选择。
- 外墙装饰不咬屋顶：保留用户手改 `support_posts.json.replaceModes`；`ConfigLoader` 允许 replaceModes 使用字形族别名 `STAIR/SLAB/LOG`，展开为内置箭头+轮廓梯/半砖/原木字符（`STAIR:2,$:2,h:2,v:2` 合法且生效）。`ExteriorWallLightComponent.phase` 改 AFTER_FURNITURE 排在 shack 后，其既有 `F:2,L:2` 只填未被占用的空位；`support_posts` 仍 BEFORE_OPENINGS、`wall_light` 最后。棚顶+20 高于普通构件，最终编译保留棚顶且灯具/支柱仍正常。
- 影响面：上述构件/解析/规划/测试/文档，不改家具模板、`common.json`、`house.json`或普通住宅主屋顶。`GENERATOR_VERSION` 维持118。受影响10套 **123项全过**（Shack7、ConfigLoader37、Furniture7、WallView7、Cabinet5、HouseGenerator10、AutoBlock3、ComponentRenderer32、InteriorLighting10、LightField5），未跑全量。已构建部署 `952,077B`/`ADD69212…537D97`/版本118，备份 `mods/buildgen-1.0.0.jar.bak-20261221-204332`；未实机目视。
- 状态：已完成。

## 上一批次：2026-12-21 铁匠棚屋回归矩形差集：完整矩形屋檐、入口留距、2F 咬入与家具避让

- 要改什么/用户最终口径：棚屋回到完整矩形候选而非自定义阶梯多边形；不能紧贴入户门，墙面距门至少留 2 格；建筑本体以差集方式咬入棚屋矩形（仅靠建筑墙面处非矩形），棚屋地面/屋顶/外围檐口保持完整矩形规律（被建筑咬掉处除外）；允许棚屋在入户门旁、建筑拐角与侧面生成；允许在 2F 下方生成，2F 投影列不生成棚屋屋顶、2F 已有结构/柱子自然穿透，地面仍归棚屋；家具自动推算，熔炉/锻造炉避开 2F 投影优先落露天/檐下，四件前方 2 格 `~` 净空保留且通道可达；沿用地面基准、glyphSlots、smelt 穿顶优先级。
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
