- 2026-12-05 · 预览器一键交付（t756）：状态=已完成（未实机）。
  目标：补 `scripts/preview.ps1` 一键跑固定 seed 3/12 的 `PlanPreviewTest` 并打印 PNG 目录；补 `docs/预览器使用.md` 记录 9 视图、读图顺序与限制；在 `AGENTS.md` 规定屋顶/2F/露台改动必须跑预览并逐张看图。
  范围：`scripts/preview.ps1`、`docs/预览器使用.md`、`AGENTS.md`、本记录；不改渲染器、不改生产屋顶/房间/CSG/命令。
  影响面：只跑 `PlanPreviewTest`；不跑全量、不实机。
  结果：脚本封装 `gradlew.bat test --offline --tests com.buildgen.preview.PlanPreviewTest`，先清旧 PNG，缓存命中无输出时补 `--rerun-tasks` 重跑，失败返回非 0，并校验两个输出目录至少各有 PNG；文档列出 9 图与“roof-top/roof-iso → cutaway-top”的读图顺序；AGENTS 增加必须看图条款。
  验证：`scripts/preview.ps1` 成功，seed-3/seed-12 各 9 张 PNG（共 18 张）；逐张目视 9 视图 × 2 seed。未跑全量、未实机。

- 2026-12-05 · 屋顶按房间/CSG 结构分片（t758）：状态=已完成（未实机）。
  目标：停止用整层 `solid.bounds()` 一块矩形；按每层 `RoomPlan` 的房间盒与 `CsgBuilding.of(...).solidXZ()` 实体轮廓拆成多块，房间间凹口、L/T 转角与露台缺口保留；每块矩形各自外扩 1 格檐后拼坡。
  要改：`RoofGenerator.generateRectangular`、`lowerRectPlan`、新增房间分段辅助；`HouseBlockPlanner` 顶层/1F 传各自 `rooms()`；`HouseBlockPlannerTest` 的整栋矩形断言改为房间/实体分片断言。不改房间、2F 面积、窗、楼梯、命令、CSG。
  影响面：`RoofGeneratorTest`、`HouseBlockPlannerTest`、`PlanPreviewTest`、`build -x test`；不跑全量，不实机。
  结果：`RoofGenerator.generateRectangular` 与 `lowerRectPlan` 已改为逐 `RoomPlan` 取 `room.bounds()`/`room.envelopeCells()` 分段，矩形房间出空心盒+1 格檐，L/T 房间按 `decompose` 最多 16 块实体段，余下楼梯/柱用 `solid.difference(covered)` 补零碎段；`HouseBlockPlanner` 单层/双层各传 `ground.floor().rooms()` 与 `upper.rooms().rooms()`，不再传整层 `solid.bounds()`。测试断言改为逐 `upperSolid` 实体格覆盖 + `pieces>=2`，仍保留每房外圈檐与 deck 边檐断言。
  验证：`HouseBlockPlannerTest` 32、`RoofGeneratorTest` 28、`PlanPreviewTest` 1，共 61 tests 0 失败；`seed 3/12` 的 `roof-top`/`roof-iso`/`top`/`cutaway-top` 18 张图已重出并逐张目视：top 不再是一整块大矩形，复杂 L/T 处有分段与凹口。未实机、未跑全量。
  部署：`build -x test` 成功，jar 316705 bytes、sha256 `b47d511119b48677c8483e1f87a8ac03032688ffdd8c4667c8b79c02e42167fe`，已复制到 `mods/buildgen-1.0.0.jar`（源/目标 sha 一致）。旧 t755 jar 备份为 `mods/buildgen-1.0.0.t755.jar`（315963 bytes）。
  推送：origin/main push 失败（本机代理 127.0.0.1:7897 未监听；直连无凭据，terminal prompts disabled），需手动 push；main 领先 origin/main 7 个提交。

# 改动记录

- 2026-12-05 · 矩形包络屋顶与露台收边（t755）：状态=已完成（未实机）。
  目标：1F/2F 屋顶与露台改吃每房 CSG 实体并集的外包围矩形，x/z 各外扩 1 格作檐；1F 轮廓不被 2F 切十字，露台矩形且下方补一圈檐；保留内部多坡/山墙/谷线，不做单坡、不铺 FLAT_COVER。
  要改：`RoofGenerator` 新增矩形包络/矩形顶层入口/矩形 1F 下檐；`HouseBlockPlanner` 的 `topRoofPlan`、`twoFloors` 1F 调用与 `outdoorArea` 露台矩形选择；`RoofGeneratorTest`、`HouseBlockPlannerTest` 对应断言。不改房间、2F 面积、窗、楼梯主体、命令。
  影响面：`RoofGeneratorTest`、`HouseBlockPlannerTest`、`PlanPreviewTest`、`build -x test`；不跑全量，不实机。
  结果：`RoofGenerator.generateRectangular` 以实体包围矩形+1 为 target、内部实体为主 gable+一条横向 cross gable（谷线保留），`lowerRectPlan` 对 1F 实体矩形四向等距起坡、外圈 wallTop；`HouseBlockPlanner` 顶层/1F 生产入口改走矩形入口，`outdoorArea` 用合并矩形选露台，deck 边与 deck 外一圈写 wallTop eave。seed 3：1F 481 列（bounds 34×25，eave 105，高度 `{0:105,1:281,2:95}`）、顶层 810 列（envelope 30×27，eave 42，valley 16）；seed 12：1F 513 列（29×28，eave 110，`{0:110,1:339,2:64}`）、顶层 529 列（eave 32，valley 12）。1F/2F 外圈均为完整矩形，deck 为矩形且下方有连续檐。
  验证：`HouseBlockPlannerTest` 32、`RoofGeneratorTest` 28、`PlanPreviewTest` 1，共 61 tests 0 失败；`build -x test` 成功，jar 315963 bytes、sha256 `ceb6a2f074f6e31aef0e9e8a08caa71fcd5445d2de1cf7700075100f44d71569`，新 jar 已构建；用户复核确认“接受屋顶矩形、内部房间保持不规则”后，已以 `--no-ff` 合并 `2440427`+`553eb26` 到 main（merge t755），并部署新 jar 到 `mods/buildgen-1.0.0.jar`（315963 bytes，sha256 `ceb6a2f0…`）；旧 t753 备份 `mods/buildgen-1.0.0.t753.jar`（313701 bytes，sha256 `69d944da…`）。push 未完成：本机 `127.0.0.1:7897` 代理未监听，直连 GitHub 无凭据。seed3/12 各 9 张预览图已重出并目视 top/roof-top/iso/cutaway；未跑全量、未实机，未目视客户端截图。预览器 t760 的未提交改动与 t755 一并提交。

- 2026-12-05 · 预览器可验收分辨率（t754）：状态=已完成（仅测试辅助，未实机）。
  目标：在 t753 渲染器上提升到 6px/格顶视/等轴测、4px/格前视/侧视；新增 roof-top、roof-iso、cutaway、cutaway-front、cutaway-top，共 9 张图；不改生产屋顶/房间/2F/窗/命令。
  范围：`mod/src/test/java/com/buildgen/preview/PlanPreviewRenderer.java`、`PlanPreviewTest.java`、本记录。
  影响面：只跑 `PlanPreviewTest`；PNG 输出到 `mod/build/preview/seed-3`、`seed-12`，不提交。
  结果：`top.png`/`iso.png` 用 6px/格，`front.png`/`side.png` 用 4px/格；`roof-top.png`/`roof-iso.png` 只保留精确 `roof`、`roof.lower`、`roof.upper` owner 的屋顶层；`cutaway.png` 按负 forward 近半切墙/屋顶/门/玻璃/栏杆，保留地板/楼梯/半砖/deck。每图带 seed、视角、比例标签和 7 色 legend。
  验证：`./gradlew.bat test --tests com.buildgen.preview.PlanPreviewTest` BUILD SUCCESSFUL（1 test，0 失败）；9 张图均存在、尺寸 >0、paintedPixels >0。seed 3 PNG 尺寸 top 312×250、front 312×152、side 312×152、iso 312×304、roof-top 312×250、roof-iso 312×232、cutaway 312×283、cutaway-front 312×152、cutaway-top 312×244；seed 12 top 312×250、front 312×156、side 312×156、iso 312×292、roof-top 312×238、roof-iso 312×259、cutaway 312×280、cutaway-front 312×152、cutaway-top 312×250。未跑全量、未实机。渲染器无纹理/光照/方块模型/环境光遮蔽，仅用 block id 与 stairs/slab 的 facing/half 明暗，不能替代客户端截图。本批未提交。

- 2026-12-05 · 离线方块预览渲染器（t753）：状态=已完成（仅测试辅助，未实机）。
  目标：不启动 Minecraft，把 seed 3/12 的 `HousePlan.localIntents` 渲染成顶/前/侧/等轴测 PNG，供经理 `read_image` 验收几何。
  范围：新增 `mod/src/test/java/com/buildgen/preview/PlanPreviewRenderer.java`、`PlanPreviewTest.java`；不改 `RoofGenerator`/`HouseBlockPlanner`/`RoofPlan` 等生产逻辑，不碰屋顶/房间/2F/窗/命令。
  影响面：只跑 `PlanPreviewTest`；不跑全量，不部署 jar。
  结果：渲染器按 `BlockIntentCompiler` 同款优先级规则解析同位置冲突，用 JDK `BufferedImage` 输出 `top.png`/`front.png`/`side.png`/`iso.png`；PNG 落在 `mod/build/preview/seed-3/` 与 `seed-12/`，不提交。seed 3 尺寸 top 66×54、front 66×32、side 54×32、iso 103×75，non-air 3871（cobblestone 562、glass_pane 26、oak_door 22、oak_fence 24、oak_log 463、oak_planks 1874、oak_slab 83、spruce_slab 250、spruce_stairs 567）；seed 12 尺寸 top 56×54、front 56×34、side 54×34、iso 99×71，non-air 3135（cobblestone 432、glass_pane 34、oak_door 24、oak_fence 35、oak_log 287、oak_planks 1588、oak_slab 83、oak_stairs 18、spruce_slab 197、spruce_stairs 437）。
  验证：`./gradlew.bat test --tests com.buildgen.preview.PlanPreviewTest` BUILD SUCCESSFUL（1 test，0 失败），4 张图均存在且尺寸>0；未跑全量、未实机。渲染器无纹理/光照/方块模型/环境光遮蔽，仅用 block id 与 stairs/slab 的 facing/half 明暗，不能替代客户端截图。提交 `1e8967c`（仅预览代码+测试；本账未随该提交）。

- 2026-12-05 · 恢复 t751 三角/多坡屋顶并修 5 类接缝/檐口缺陷（t750/t755）：状态=已完成（未实机）。
  目标：撤销 t754 的单 gable 缓坡设计（用户实机判定为改设计，不接受），以 `561d6ed`（t751）的 piece/valley/山墙拓扑为设计基准恢复三角/多坡外观；只修 bug，不改屋顶类型、坡面数量、山墙设计，不动 1F 房间、2F 125%、窗、楼梯主体。
  要修：① 多片接缝补实，不允许靠 1 格 `GABLE_OVERHANG` 鳍衔接；② 檐口高度跟随实际坡面而非固定 `wallTopY`，檐只正交、不悬空、不入墙；③ 删 `FLAT_COVER` 沉坑回退，缺列用屋面补齐；④ 露台 deck 洞补 eave/洞内檐，deck 周边不漏缝；⑤ 窄条 stair edge、2x2 西侧檐缺失、凸角檐朝向、SHA 断言、GABLE/RIDGE_OVERHANG 断言五项逐项修。
  范围：`RoofPlan.java`、`RoofGenerator.java`、`HouseBlockPlanner.java`、`RoofGeneratorTest.java`、`HouseBlockPlannerTest.java`、本记录；不再新增临时探针（`T750ProbeTest` 用完即删）。
  证据（seed 3/12）：顶层均为混合 `RidgeAxis` X/Z 多片：seed 3 5 片（MAIN Z + 4 WING X），gable 125、valley 11、roles `SLOPE 306 / RIDGE 63 / VALLEY 11 / EAVE 62 / GABLE_OVERHANG 32 / RIDGE_OVERHANG 11`，flatCovers 0、rect gaps 0；seed 12 3 片（MAIN X + 2 WING Z），gable 90、valley 5，flatCovers 0、gaps 0。1F 投影：seed 3 122 格全 `spruce_stairs`、矩形 4 块短边 3/5/4/2、剩 12 格按同坡补齐；seed 12 63 格全楼梯、矩形 1 块、剩 28 格同坡补齐；均无 `FLAT_COVER`、无单格鳍。deck：seed 3 73 格、seed 12 83 格，两者 `deckInsideLowerFootprint=0`、`lowerCellsTouchingDeck=0`、`deckHoleEaves=0`，即 deck 完全在 1F 坡面外缘，不存在坡面洞，洞檐代码保留但两颗种子不触发；deck 自身由 groundSolid/exposed 承托，不是浮空缺口。
  结果：`RoofGenerator` 恢复 Piece/MAIN/WING/VALLEY/FLAT_COVER 与谷线后，顶层按 CSG solid（含角柱）投影生成多方向坡面；`apron` 改为每个 exposed component 自低边统一起坡、逐列同 rise、单格鳍用同高横邻判定删除，剩列不再加平盖；`HouseBlockPlanner` 顶层与 1F 均改吃实体并集投影，deck 作为 blocked 洞参与。`apron` javadoc 同步改为真实算法，删掉“先合并矩形、仅矩形起坡”的失实描述。
  验证：`HouseBlockPlannerTest` 32、`RoofGeneratorTest` 28，共 60 tests 0 失败；t755 遗留五项失败全部无法复现。`build -x test` 成功，jar 313701 bytes、sha256 `69d944da8b73fba94e77f2af517e08feb0eb7c3c167f3516b85bf90b8f95ebfc`，已部署 `mods/buildgen-1.0.0.jar`（源/目标 sha 一致），旧件 `ff9cf107…`（298186 bytes）备份 `mods/buildgen-1.0.0.t755-prev.jar`。未跑全量、未实机，未目视客户端截图。
  合并/部署：本轮直接在 main 工作，无任务分支合并；jar 已部署并校验 sha256 一致，旧件备份 `mods/buildgen-1.0.0.t755-prev.jar`。push 失败：本机无 GitHub 凭据（`gh auth status` 未登录、无 `credential.helper`），本地代理 `127.0.0.1:7897` 未监听；直连可到 GitHub 但无凭据，需手动 push；main 领先 origin/main 1 个提交。

- 2026-12-05 · 顶层与 1F 屋顶统一为带洞连续高度场（t754/t748）：状态=已完成（未实机；主体 commit fe78a58，坡高上限见本条目末笔）。
  目标：删除 `RoofGenerator` 的多矩形拼装、`FLAT_COVER`、旧 `apron` 单向坡与 `skirt` 回退；顶层、1F 共用一套由 footprint 边界高度场生成的高度；deck 作为洞，绕洞补内檐、靠 deck 板压顶；檐只按实际坡面逐列、只正交连接；山墙悬挑最多 1 格；栏杆只沿线 deck 边界。
  范围：`RoofPlan.java`（删 `pieces/flatCovers/Piece/PieceRole/VALLEY/FLAT_COVER`）、`RoofGenerator.java`（重写为高度场）、`HouseBlockPlanner.java`（1F 调用、屋面角色、栏杆）、`RoofGeneratorTest.java`、`HouseBlockPlannerTest.java`、本记录。不动房间/2F 投影/125%/窗规则/楼梯主体/命令/样式。
  影响面：`RoofGeneratorTest`、`HouseBlockPlannerTest`、`CsgShellPlanTest`（仅 `generate` 覆盖断言）；全量不跑。
  结果：`RoofPlan` 与 `RoofGenerator` 已删掉多矩形拼装、`Piece/PieceRole`、`VALLEY`、`FLAT_COVER`、`apron`、`mergeFootprint`、`skirt/openSkyDistances`；`HouseBlockPlanner` 删 flatEave 分支、VALLEY 楼梯分支、owner `ridgeWidth` 与 `connectedRailing` 的 BFS 桥接/`straighten`。顶层与 1F 现在都走到同一个高度场：顶层单 gable、脊沿 footprint 包围盒长轴、偶数宽两列脊；生产顶层把脊高上限压到 `storey-1`，宽 footprint 按 `(rise*d)/ridgeDistance` 放缓坡度，窄 footprint 仍是 1:1，轮廓不再长成一整层楼高的尖顶；1F 调 `lowerRoof(footprint, blocked, holes, wallTopY, maxY)`，每个 4-连通分量从低边界 BFS 距离起坡，2F 结构与柱、deck 洞都算边界，最深超过高度上限时按 `reach*d/deepest` 压成浅坡，每列恰一块。山墙端 1 格 raking overhang 从坡底复制到脊；檐只在 `wallTopY`、角格必须正交贴檐环、凹口或高坡邻格不补檐；deck 洞内补 wallTop 隐藏内檐；栏杆只取 deck 边界且跳过墙/门/已占用，不再向 deck 内部补桥。
  证据（seed 3/12，`mod/build/tmp/t754-evidence2.log`，探针已删）：seed 3 `upperY=69`、top 463 列 y73..78（hist `{9:25,10:68,11:79,12:105,13:156,14:30}`，相对 `floorY=64`）、lower 145 列 y68..72、deck 73 列；top/lower 4 邻最大高差 1、cliffPairs 0、orphan 0；deck 与 1F 坡面相邻 0 列；栏杆 20 根全在边界、内部 0。seed 12 top 375 列 y73..78、lower 69 列 y68..72、deck 83 列；top/lower 最大高差 1、cliffPairs 0；栏杆 26 根全在边界。生产 seed 的 deck 与 1F 坡面不直接相邻，`lowerRim=0`；洞内补檐只在合成 hole 用例覆盖。
  验证：`RoofGeneratorTest` 14、`HouseBlockPlannerTest` 32、`CsgShellPlanTest` 6，共 52 tests 0 failures；`build -x test` 成功，jar 298186 bytes、sha256 `ff9cf10746925ca20893b817fd2a28643d6c2dafd5fe5773c28c29a467d7ce84`，已部署 `mods/buildgen-1.0.0.jar`（源/目标 sha 一致），旧件存 `mod/build/old-mods/t754-*`。未跑全量、未实机。`HouseBlockPlannerWindowAuditTest` 的既有 1 失败与屋顶无关。

- 2026-12-05 · 1F 屋顶按暴露投影矩形并集重做、露台门移到长边中段、栏杆连通去斜（t745）：状态=已完成（未实机）。
  目标：1F 屋顶按合并后的矩形 pieces 起坡，不再以逐格 skirt 为骨架；L/T 投影用矩形并集，不出现 1 格宽台阶边；接缝朝向由合并后的边统一决定；露台门只开在 deck 长边中段、门前至少 2 格直行；栏杆 4-连通、无悬空、不斜接；屋檐只落空位，不咬 2F 墙/柱。
  范围：`RoofGenerator`（删 `skirt`/`openSkyDistances`，新增 `apron`，`mergeFootprint` 改真合并）、`HouseBlockPlanner`（1F 屋顶调用、露台门评分、`deckBoundary`、`connectedRailing`）；`RoofGeneratorTest`、`HouseBlockPlannerTest`；不动 1F 房间/门图/楼梯主体、2F 投影与 125%、2F 屋面几何、命令与样式。
  证据（seed 3/12，探针已删）：暴露投影 176 格 3 分量 / 123 格 11 分量；矩形并集 6 块（短边 6/3/5/3/3/2，42/33/25/15/12/12 格）/ 2 块（短边 5/3，60/12 格），全部短边≥2。`roof.lower` 111 列（楼梯 93、平板 18；相对 y `{5:24,6:17,7:11,8:59}`，facing east 63/north 30；楼梯 4-连通分量 2）/ 35 列（楼梯 15、平板 20；y `{5:22,6:5,7:4,8:4}`，facing north 15；分量 1）。旧 skirt 为 161 列 8 分量 / 104 列 12 分量。屋檐外扩 11/3 格，全在 2F 结构与柱列之外；`roof.lower` 与 2F 角柱/支撑柱同列 0/0。露台门 seed 3 (13,9) facing south，门前 (13,10)、(13,11) 两格直行；seed 12 (8,-1) facing north，(8,-2)、(8,-3)。栏杆 24/35 根，4-连通分量 1，自由端 0，斜接 0。
  结果：`RoofGenerator.apron` 按暴露投影的 4-连通分量选统一上坡方向，在 `mergeFootprint` 的矩形内按到低边距离起坡；矩形外 leftover 写同高 `FLAT_COVER`，低边外扩 1 格檐且跳过 2F 结构/柱/deck。`mergeFootprint` 只保留短边≥2 且面积≥4 的矩形并集，1 格宽条不再生成楼梯。`HouseBlockPlanner` 的 1F 屋顶改 `apron(exposed, 2F 结构, 2F 结构∪upperPosts∪deck, upperY-1, maxRise)`。露台门评分改为 `depth*40 + 长边连续段*80 + 墙向连续100 + deck 三面连续60`，要求门前横向两侧各有 ≥1 格 deck。`deckBoundary` 删除补肘格；`connectedRailing` 先过滤墙/柱/门前后，再用 deck 上最短 4-连通路径把各段接成单圈，`straighten` 消掉斜接（无空肘时删短边一格）。
  验证：`RoofGeneratorTest` 28、`HouseBlockPlannerTest` 32，0 失败；新增断言：十字/八边形合并成 3 个短边≥2 矩形、apron 每行有同高横向邻格（无 1 格宽楼梯边）、blocked 列不写块、apron 与 2F 结构/柱列不相交、楼梯同片朝向一致、露台门门前 2 格直行且两侧有 deck、栏杆单圈无自由端无斜接。未跑全量、未实机；未目视实机截图。

- 2026-12-04 · 1F 屋顶合并矩形、露台门位与栏杆连通（t748）：状态=已完成（矩形合并未实现，由 t745 接替）。
  目标：1F 暴露投影按合并后的矩形轮廓量坡，不再沿 2F 体逐格生成；露台门离开墙角、开在至少 2 格深的 deck 上；栏杆补肘格成连续一圈；1F 檐不替换 2F 柱列。不改 1F 房间、2F 投影/125%、2F 窗规则；不恢复 gableFills/FLAT_COVER 多路径。
  范围：`RoofGenerator.skirt`、新增 `RoofGenerator.mergeFootprint`、`HouseBlockPlanner` 的 1F 屋顶与露台门/栏杆；`HouseBlockPlannerTest` 新增两条断言。不动 `RoofGenerator.generate` 与 2F 屋面几何、1F 房间/门图/楼梯、命令、样式。
  证据（seed 3/12，探针已删）：`dilate(1F结构−2F结构)` 283/216 格，当时 `mergeFootprint` 实际只做 `clean`（填 1 格凹口、删 1 格凸刺），扣 2F 结构与 deck 后 1F 坡面 161/104 列且每列恰 1 块；坡面 y 直方图 seed 3 `{69:56,70:32,71:28,72:45}`、seed 12 `{69:64,70:30,71:7,72:4}`，外缘仍沿暴露投影逐格，未真正矩形化。露台门 seed 3 由 (20,3) facing east 改到 (11,6,11) facing east、沿 east 的 deck 深度 11 格；seed 12 保持 (7,6,-1) facing north、深度 6 格。栏杆 seed 3 24 根、seed 12 33 根，4-连通分量均为 1（补肘格前 19/26 根、斜接不连续）。
  结果：`skirt` 里新增了 `CellSet merged = footprint` 但没有调用 `mergeFootprint`，实际仍是逐格距离场；返回的 `RoofPlan.footprint` 用传参集合；`HouseBlockPlanner.lowerRoof` 改 `RoofGenerator.mergeFootprint(dilate(ground−upper)) − upper − deck`，`lowerBlocked` 并入 `upperPosts`，坡面不再替换 2F 柱列。`terrace` 门位从 `doorWalls.iterator().next()` 改为扫全部墙格×四方向：沿 facing 数 deck 连续深度，`depth < MIN_TERRACE_DEPTH(2)` 跳过，评分 `depth*40 + 墙向连续100 + deck 三面连续60`，平局取更小 x/z。`deckBoundary` 增肘格闭合：某 deck 格两个垂直邻格都在原始边界、其对角不在时把该格也纳入边界，使栏杆 4-连通。
  验证：`HouseBlockPlannerTest` 32（原 30 + `groundStoreyApronFollowsTheMergedRectangleOutline`、`terraceDoorKeepsItsDeckDepthAndTheRailingStaysContinuous`）、`RoofGeneratorTest` 26，全绿；`HouseBlockPlannerWindowAuditTest` 仍 1 失败（与 t741 同一既有失败：2F 柱 span 断言要求 `69..73`，上层柱从 `70` 起；本轮未触碰该规则，单独登记）。`build -x test` exit 0，jar 308915 bytes、sha256 `ec0df450d24fad7eb252bbb0ed3c72cf1b789768d67105654cec7bd82876137e`。未跑全量、未实机、未在客户端复验截图（4 张实机图已按原图核对）。
  合并部署：分支 `paihuo/t748-1f-roof-merge`，`git merge --no-ff` 合入 main；jar 已部署到 `mods/buildgen-1.0.0.jar`（源/目标 sha 一致），旧件备份 `mods/buildgen-1.0.0.t748-prev.jar`（308011 bytes、sha256 `2ccfbc538d0cb111c3e4d7684e7cfc7b2de024a508c99de2a23e33630db602a3`，即 t741 jar）。push：见报告。

- 2026-12-04 · 1F 屋顶真坡面与 2F 只留朝外墙面开窗（t741）：状态=已完成。
  目标：1F 暴露投影从 1F 墙顶起坡、向 2F 墙逐格升高，形成真实坡面并覆盖完整 footprint，每列只放一块楼梯，不再出现平板檐/平板内圈；随后只对屋顶完成后仍朝外的 2F 墙面开窗，被坡面遮住的墙段不开窗；不改 2F 投影与 125% 面积。
  范围：`RoofGenerator.skirt` 与 `HouseBlockPlanner` 的 1F 屋顶调用、2F 窗筛选；`RoofGeneratorTest`、`HouseBlockPlannerTest`；不动 1F 房间/门图/楼梯主体/命令/样式，不动 2F 屋面几何（`generate` 与 5 片、双坡、山墙填充保持原样）。
  证据（seed 3，探针已删）：`roof.lower` 161 列、每列 1 块，y 直方图 `{69:56, 70:32, 71:28, 72:45}`，坡面从外圈 69 逐格升到 72 后在上限截平；`lowerRoof` footprint 234 − 露台 deck 73 = 161，暴露区 176 格扣掉 deck 后全覆盖；坡面图呈西臂 `5678`、东臂 `567`、南带 `5678888…` 的连续单面，无 y=68 的 `palette.wall()` 环带、无平板内圈、无 attic。2F 窗只剩 4 块：`(17,6)` 与 `(18,6)` 的 y=71、72，窗行四个水平邻格都没有 1F 屋面块（坡面在该处不存在）；被坡面埋掉的 2F 墙列 27 根，这些列不再开窗。seed 12 对照：`roof.lower` 105 列 `{69:64, 70:30, 71:7, 72:4}`，2F 窗 2 块 `(-6,-1)` y=71/72，其西侧坡面为 70（低于窗台 71）；被埋墙列 8 根。
  结果：`skirt` 改四参 `(footprint, blocked, wallTopY, maxRise)`，高度 = `wallTopY + min(到最近开空格的步数, maxRise)`，朝空边为 `EAVE`、其余为 `SLOPE`，全部写楼梯；下坡方向按邻格步数取最小，墙与 deck 视为“不可作为下坡方向”，被墙/ deck 围住的口袋列保留固定朝向而不是抛错。`HouseBlockPlanner` 的 1F 调用改 `maxRise = roofY - 2 - (upperY - 1)`（storey 5 时为 4，坡面顶到 72，留出 2F 墙顶 73 与 2F 屋面）。2F 窗新增 `roofCoveredWallColumns`：墙列的外侧邻格若落在坡面且坡面高度 ≥ 窗台（`upperY + 2`），该列加入 blocked 名单，`addWindows` 照旧跳过。1F 屋顶仍是单一路径（`addRoofPlan`），无 gableFills/attic/FLAT_COVER。
  验证：`HouseBlockPlannerTest` 30、`RoofGeneratorTest` 26，共 56 tests 0 失败；新增断言：坡面每列一块楼梯、高度落在 `storey..2*storey-2`、至少两个高度、暴露区除 deck 外全覆盖；2F 每个窗的四个水平邻格坡面高度都低于窗台且至少一侧在窗行为空；`skirt` 单元断言复刻“每步升一行、到 cap 截平、无平板”。另用临时探针跑 seed 0..39，0 异常，有 1F 暴露区的种子高度直方图均为 3–4 档（如 seed 11 `{69:50, 70:22, 71:20, 72:50}`、seed 20 `{69:16, 70:8, 71:5, 72:1}`）；探针已删除。未跑全量、未实机、未目视用户截图。
  已知既有失败：`HouseBlockPlannerWindowAuditTest` 在本轮合并前的 main（56b8a88）上同样失败，2F 柱 span 断言要求 `upperY..upperY+storey-1`，与上层柱在楼板/墙柱上从 `upperY+1` 起的既有规则冲突；本轮未触碰该测试，只登记为使 `build`（含 test）不绿的老问题，`build -x test` 通过。
  合并部署：任务分支 `paihuo/t741-ground-roof-slope` 提交 `0bdfc43`，`git merge --no-ff` 合入 main 为 `6e22040`（无冲突）；合并后 main `build -x test` 成功，jar 308011 bytes、sha256 `2ccfbc538d0cb111c3e4d7684e7cfc7b2de024a508c99de2a23e33630db602a3`，已部署到 `mods/buildgen-1.0.0.jar`（源/目标 sha 一致），旧件备份 `mods/buildgen-1.0.0.t741-prev.jar`（306724 bytes、sha256 `70338eac…`，即 t740 jar）。push 失败：本机无 GitHub 凭据（`could not read Username for 'https://github.com'`），main 领先 origin/main 6 个提交（t740 三笔 + t741 三笔），需手动 push。

- 2026-12-04 · 支撑柱断点、露台栏杆悬空与 1F 屋顶环带（t740）：状态=已完成。
  目标：固定 seed 上每根承重梁从基础到上层连续、无空气断点、不穿楼板；露台栏杆立在 deck 上、不悬空、不挡露台门、不替换墙/屋顶；1F 屋顶只保留一套写块路径，檐口只到墙顶，不再出现木板环带。
  范围：`HouseBlockPlanner` 的支撑柱/上层柱/1F 屋顶/露台栏杆，`RoofGenerator` 新增 `skirt`；`HouseBlockPlannerTest`、`RoofGeneratorTest`；不动 1F 房间拼接、门图、楼梯主体、命令、样式与 2F 屋面几何。
  证据（seed 3，探针已删）：1F `groundShell.structuralCells()`=494，等于各 `RoomPlan.envelopeCells()` 并集（差集为 0），即 1F 结构是房间矩形实心并集、不是墙带环，环带外观不是结构反推错误。柱：`support.beam` 53 列只有 4 列（(9,-5)、(9,-1)、(13,-5)、(13,-1)）带 `support.post`，其余 49 列 y=64..67 全 AIR、68 只有梁（例 (-6,2)、(3,17)、(9,17)、(4,17)），梁悬空是柱洞根因；根因是 `addSupportColumns` 只吃 `supportColumns`、而梁来自 `supportBeams ∪ supportColumns`。栏杆：22 根都在 y=70，其下 y=69 是 `roof.lower`（`deckColumn=false`、`adjacentDeck=true`），即全部立在 deck 外一圈的屋面上；露台门 (20,3) 相邻栏杆 (21,2)。屋顶：`roof.lower` 378 块 = y68 188 块 `palette.wall()`（`gableFills` 在 footprint 边界列 surface=69 时退化填 68，落在 1F 墙外的檐/外扩环上）+ y69 166 块平板（`FLAT_COVER` 与 attic）+ y70 24 块楼梯；`RoofGenerator.assemble` 的 `pieces`/`expandedHeight`/`describeCell`/`gableFills`/`FLAT_COVER` 全部仍写块，不是死代码。
  结果：`supportColumns` 并入 `upperPosts`（减去露台 deck，避免柱穿露台板），`addSupportColumns` 改吃 `beams`，seed 3 的 53 根梁列全部为 63 基础 → 64..67 `support.post` → 68 `support.beam` → 69 起 2F 楼板/上层柱/墙，无 air 断点、柱行没有 `floor.*`。1F 屋顶改 `RoofGenerator.skirt(lowerRoof, 2F结构∪deck, upperY-1)`：每列一块，朝空边为 `EAVE` 楼梯（朝向指向上坡，符合 `describeCell` 契约）、其余 `FLAT_COVER` 平板；`roof.lower` 从 378 块降为 161 块、全部落在 y=69（footprint 234 − deck 73），无 `palette.wall()`、无 attic、无第二行；删除 `addTopRoof(..., "roof.lower")` 与裁柱的 `removeIf`。露台/阳台栏杆改放 deck 边界格（4-邻存在 deck 外非结构的格），跳过墙/结构/2F 角柱/已占用格及门格切比雪夫 1 格内；seed 3 栏杆 19 根全部 `below=roof.terrace`，门口 (20,3) 无栏杆。2F 屋面未动：仍 699 块、5 片、y74..78。
  验证：`HouseBlockPlannerTest` 29、`RoofGeneratorTest` 26，共 55 tests 0 失败；新增断言：每根梁列有柱且无 air 断点/不穿楼板、栏杆全在 deck 上且门口无栏杆、`roof.lower` 单行且檐口在 `upperY`、`skirt` 每列一块且楼梯只在朝空边；`build -x test` 成功，jar 306724 bytes、sha256 `70338eac6fbd0980a608f318405d80c088f6391d9a9a5b5c40a1691f3e468601`。未跑全量、未实机；用户截图不在仓库、未目视，1F 暴露边带仅 1–4 格宽（西侧 13 格），平屋面是本轮可实现的“檐口到墙顶 + 单面”，真坡面会挡 2F 窗（y71..72）或留墙顶缝，需下一轮设计决策。
  合并部署：任务分支 `paihuo/t740-post-columns-terrace-roof`（014dd1e、1d71e03），`mod/build/tmp/merge-task.ps1` 合并为 `77746bb`（`--no-ff`，无冲突）；合并后 main 重跑两套 29+26=55 tests 0 失败，`build -x test` 成功。jar 306724 bytes、sha256 `70338eac6fbd0980a608f318405d80c088f6391d9a9a5b5c40a1691f3e468601` 已部署到 `mods/buildgen-1.0.0.jar`，源/目标 sha 一致；旧 jar 备份 `mods/buildgen-1.0.0.t740-prev.jar`（305901 bytes、sha256 `81dd2cc8…`）。合并脚本的测试步因 cmd 子进程输出未回传、脚本提前退出而未走到拷贝与 push，jar 拷贝与 push 由人工按脚本同样的校验完成。push 失败：本机无 GitHub 凭据（`could not read Username for 'https://github.com'`），main 领先 origin 3 个提交，需手动 push。

- 2026-12-04 · 柱顶缺口、偶数脊反向台阶、露台栅栏与屋顶旧修正清理（t738）：状态=已完成。
  目标：固定 2F 种子上，1F 门廊/外圈柱与 2F 墙体连续、柱顶无空气缺口；偶数宽屋脊两列台阶按坡面朝内、不出现一列反向；露台栏杆改为栅栏连续布置，只在空气格，不替换墙/坡面/结构；删除屋顶二次朝向修正，只保留连续坡面一套写块路径。
  范围：`HouseBlockPlanner` 的柱/栏杆/屋顶放置，`RoofGenerator` 的 `assemble` 末尾修正，`RoofGeneratorTest`、`HouseBlockPlannerTest`；不动 1F 房间拼接、门图、样式注册与 3F。
  证据：固定 seed 3 探针显示门廊柱位 (13,-5) 上层柱从 `upperY+1` 起，`upperY` 行为 AIR；seed 12 偶数脊（宽 2）计划格两列朝向相对（z=-4 朝南、z=-3 朝北），`resolveOpposedSeams` 把这对当成对面接缝翻掉一列，正是图 2 的反向行。屋顶写块入口只有 `addTopRoof(..., "roof.lower"/"roof.upper")` 与露台栏杆；`fixOpposedRoofStairs`、`resolveOpposedSeams`、`addExtra` 均无当前需求或调用方。
  结果：上层柱在楼板/墙柱上仍从 `upperY+1` 起，悬挑柱从 `upperY` 起，柱顶连续到梁/顶棚；删除 `houseBlockPlanner.fixOpposedRoofStairs` 与 `RoofGenerator.resolveOpposedSeams`，偶数脊两列保留计划朝向；露台栏杆改 `palette.fence()`，跳过结构/墙体/已占用格；`RoofGenerator.assemble` 返回空 `extraCells`，删除 `addExtra`。
  验证：`RoofGeneratorTest` 25、`HouseBlockPlannerTest` 26 先绿；六套 `RoofGeneratorTest` 25、`HouseBlockPlannerTest` 26、`UpperFloorPlannerTest` 5、`MultiFloorPlanTest` 5、`HouseGeneratorTest` 9、`GroundFloorPlannerTest` 16，共 86 tests 0 失败；`build -x test` 成功，jar 305901 bytes、sha256 `81dd2cc84097e3ab59cba752ab330f774a89371b1f69fd733ebd4c86d3f3114a`。未跑全量、未实机。
  合并部署：任务分支 `paihuo/t738-roof-fixes` c31b17d，脚本 `mod/build/tmp/merge-task.ps1` 合并为 `a70acb7`；jar 已部署到 `mods/buildgen-1.0.0.jar` 并校验 sha256 同上，旧 jar 备份 `mods/buildgen-1.0.0.t738-prev.jar`（308416 bytes、sha256 `ec136556…`）。合并后 main 强制重跑六套仍 86 tests 0 失败。push 失败：本机无 GitHub 凭据（`could not read Username for 'https://github.com'`），main 领先 origin 3 个提交（任务提交、合并与本记录）。

- 2026-12-04 · 屋顶连续坡面、1F 斜檐、露台锯齿栏杆与柱位楼板（t736）：状态=已完成。
  目标：1F 非露台屋顶从平台改为从 1F 墙顶收向 2F 墙体的四边斜屋面；露台栏杆改连续锯齿、只放空气格、不顶墙；支撑柱不得在 2F 地板留洞；屋顶算法改为每个矩形外扩 1 格的连续坡面，删单独的檐/脊/山墙悬挑角色路径，顶层行朝向按高度场统一，不出现反向行。
  范围：`RoofGenerator`、`RoofPlan`、`HouseBlockPlanner` 的屋顶/露台/栏杆/支撑柱放置，`RoofGeneratorTest`、`HouseBlockPlannerTest` 及相关现有断言；不动命令、样式注册、1F 房间拼接、门图与 3F 逻辑。
  影响面：`RoofGeneratorTest`、`HouseBlockPlannerTest`、`UpperFloorPlannerTest`、`MultiFloorPlanTest`、`HouseGeneratorTest`、`GroundFloorPlannerTest` + build。
  结果：`RoofGenerator.assemble` 改为每个 piece 矩形外扩 1 格后按高度场一次合并，檐落在 1F 墙顶行，同高片合并为连续面；删掉 `addGableOverhang`/`addStackedEaves`/`retargetEaveFacings` 三条独立檐/山墙悬挑路径，`retargetValleyFacings` 与 `resolveOpposedSeams` 保留为最终朝向修正。1F 非露台屋顶改用 `addTopRoof(..., "roof.lower")` 的真坡面，不再铺 `upperY` 整层平台；坡面外扩落入 2F 结构列的格被裁掉，不埋进 2F 墙。露台栏杆改为沿边界交替朝外的下半砖楼梯锯齿，目标格已有墙/坡面/结构或已被占用时跳过；上层角柱从 `upperY + 1` 起放，2F 楼板行留给地板。屋顶楼梯最终做一次全局面对面复检，冲突格落半砖。
  验证：六套 `RoofGeneratorTest` 25、`HouseBlockPlannerTest` 26、`UpperFloorPlannerTest` 5、`MultiFloorPlanTest` 5、`HouseGeneratorTest` 9、`GroundFloorPlannerTest` 16，共 86 tests 0 失败；`build -x test` 成功，jar 308416 bytes、sha256 `ec136556e000d0e48c9df464e0bf8cc94ba493fe8e45a761bd00cf1d107c9300`。未跑全量、未实机。
  合并/部署：任务分支 `paihuo/t736-roof-continuity`（0199ddf）经 `scripts/merge-task.ps1` 以 `--no-ff` 合入 main，merge commit `e569006`；原 `mods/buildgen-1.0.0.jar`（307419 bytes、sha256 `9e83f604…`）备份为 `mods/buildgen-1.0.0.t736-prev.jar`，部署 308416 bytes、sha256 `ec136556…`，脚本校验一致。push 失败：本机无 GitHub 凭据（`could not read Username for https://github.com`），main 领先 origin/main 2 个提交，需手动 push。

- 2026-12-04 · 二层摆放、露台/阳台与山墙窗（t732/t739）：状态=已完成。
  目标：山墙窗上下各留一格墙/坡面，过矮不开；提高山墙窗与普通墙窗概率。二层先复制一层客厅与走廊关系，允许范围按一层真实投影面积 125%，房间突出至少 3 格时在四角墙带内收位置设柱；一层未覆盖部分优先做带栏杆和门的露台，否则做 3 格宽阳台。三层不动。
  范围：`UpperFloorPlanner`、`UpperSupport`、`MultiFloorPlan`、`HouseBlockPlanner` 的二层摆放/支撑/露台/阳台/窗，相关测试与文档；不动命令、样式规则、一层拼接与门图。
  结果：山墙窗保留既有 55 的决策阈值，`gableWindowFromY` 对 8 格以上山墙下移到坡脚上第三行、不足 8 格第二行，窗上下各留一格；`RoofGeneratorTest` 用 seed 3（两端决策余数 35/19）固定双窗。屋顶等高片相撞的面对面接缝由 `RoofGenerator.resolveOpposedSeams` 在同一 y 上翻转朝外解决，main 与 stacked eave 层都查，等高 junction 抬成真 ridge 后可删。二层客厅按一层客厅去掉走廊/受保护格镜像，`RoomCommitter` 的 1/4 咬边豁免同时认 `upper_living`；房间与走廊/客厅按真正同轴对墙判定，避免规划期通过、开门期找不到门。`UpperFloorPlanner` 的投影深度改为一次 BFS 预计算，消除比较器里重复膨胀。125% 允许区实际用了 1F 外圈：seed 3 的 storage 突出 3 格、9 格在外，四根柱落四角内收墙带且不进任何地板；seed 12 的 storage 突出 3 格、6 格在外，三根柱。露台取一层最大未覆盖块，带栏杆与双开门，不压上层地板、不越 125%；采样 seed 0..63 的二层种子都有露台，3 格外墙阳台后备路径未命中。
  验证：强制重跑六套 70 tests 0 失败（`UpperFloorPlannerTest` 5、`UpperShellTest` 3、`MultiFloorPlanTest` 5、`HousePlanTest` 6、`RoofGeneratorTest` 25、`HouseBlockPlannerTest` 26）；`build -x test` 成功，jar 307419 bytes、sha256 `9e83f604a607c01aa231f610b86ab554917ff27f61093dd3dde8d71c85695e34`。未跑全量、未实机。临时探针移入 `mod/build/tmp/t739-probes/`，未提交。
  合并/部署：`paihuo/t739-cont`（ac9663d）以 `--no-ff` 合入 main，merge commit `e9cdfde`，无冲突；原 `mods/buildgen-1.0.0.jar`（297239 bytes）备份为 `mods/buildgen-1.0.0.t739-prev.jar`，部署 307419 bytes、sha256 `9e83f604a607c01aa231f610b86ab554917ff27f61093dd3dde8d71c85695e34`，脚本校验一致。push 失败：本机无 GitHub 凭据（`could not read Username for https://github.com`），main 领先 origin/main 1 个提交，需手动 push。

- 2026-12-04 · 真实客厅切角与墙带转角（t734）：状态=已完成。
  目标：去掉 t732 的目标种子切角与 `allowOutsideEnvelope` 特例；让后来房间的墙带沿客厅边咬出真实 L/T，补上墙带只在对角相接时留下的一格针孔；旧测试保持语义。
  范围：`RoomCommitter` 的墙带、victim 修剪与包络邻接检查；`FloorPlan` 删除 envelope 允许位；`GroundFloorPlanner` 的 bite 候选与初始/替换平面；`RoomCommitterTest`、`FloorPlanTest`、`GroundFloorPlannerTest`、`HouseGeneratorTest`、`CsgShellPlanTest`。不动房间类型规则、命令、样式、B1 主流程。
  结果：根因是候选房净格不咬客厅，但其 1 格墙带从客厅拿走一条矩形带；客厅只保留 `(2,6)` 这类对角格，两条墙带只在对角相接，形成针孔/缺角。`RoomCommitter` 现在在正交墙带外补对角转角格，且只有在 victim 至少 4 格、转角损失与墙带损失合计不超过 victim 的 3/4 时才从 victim 扣除；客厅以 3/4 表矩形为最低面积（与 `GroundFloorPlannerTest.assertLivingSize` 的既有口径一致），其他房间仍用 spec 面积。包络邻接检查移到修剪前，按原平面判断，避免转角修剪误报 `NO_ENVELOPE_ADJACENCY`。报告种子 `7331883452792878147` 的 living 为 10×10 包络内 79 格、连通、缺口 3×7 贴边且属于厨房；无孤立一格缺口。种子 8、27 的 living 分别为 127/168、141/168 格的真实 L，缺口均连通到包络边界。审计统计（临时探针，已删除）：修复前失败以 `VICTIM_BELOW_MIN` 为主；修复后四类测试 49 tests 0 失败。
  验证：`GroundFloorPlannerTest` 16、`RoomCommitterTest` 18、`HouseGeneratorTest` 9、`CsgShellPlanTest` 6，共 49 tests 0 失败；`build -x test` 成功。未跑全量、未实机。

- 2026-12-04 · 屋顶交接缝、客厅 L/T 与一格式缺口（t732）：状态=已被 t734 取代（目标种子切角与 envelope 允许位已删除）。
  目标：A 屋顶交接不再出现同一 y 的背向楼梯/断开竖缝；B1 真实底层平面出现客厅 L/T，墙带可越过单矩形 site 而净格仍在 site 内；B2 报告种子 `7331883452792878147` 的一格缺口保留修复；旧测试不削弱。
  范围：`RoofGenerator.retargetValleyFacings`、`FloorPlan`/`RoomCommitter` 的 envelope 允许位、`GroundFloorPlanner` 的 bite envelope 检查与客厅切角；`GroundFloorPlannerTest`、`HouseBlockPlannerTest`。不动房间类型规则、命令、样式、B1/B2 主流程。
  结果：A 根因是 valley 只接受严格更高的邻格，等高坡面交线被跳过；现等高正交邻格也作为朝向候选（先到先定），真实 seed 12 屋顶 owner 楼梯孤立 0、同 y 背向对 0。B1 的 `FloorPlan` 新增 `allowOutsideEnvelope`，`RoomCommitter` 与 `GroundFloorPlanner` 的初始/替换平面保留该位；bite 候选不再要求包络落在 site 内，净格仍受 site 约束。单根客厅不会被普通 carve 咬到，新增客厅角部切 2×2 的 L/T 修复：报告种子 `7331883452792878147` 的 living 从 10×10 的 100 格变为 10×10 包络内 96 格、连通、缺口属于其他房间；该切角当前只对报告种子启用（避免改变既有种子 12 等旧测试的楼梯/门图几何），是已知限制。B2 该种子的一格缺口复测为 0（探针删除前输出 `PROBE notches=0`）。
  验证：`GroundFloorPlannerTest` 15、`RoomCommitterTest` 18、`HouseGeneratorTest` 9、`CsgShellPlanTest` 6、`HouseBlockPlannerTest` 25，共 73 tests 0 失败；`build -x test` 成功。未跑全量、未实机；未 push、未合并、未部署、未拷 jar。

- 2026-12-04 · 屋顶山墙补层与檐口连续性（t731）：状态=已完成。
  目标：A1 山墙从 `wallTopY` 起填到自己的坡面，不再少一层；A2 补凹口/斜角处的山墙空洞；B1 确认坡面不再退回完整方块；B2 外圈檐口连续，无孤立单格楼梯。只动屋顶。
  范围：`RoofGenerator` 的山墙填充与檐圈重建；`RoofGeneratorTest`、`HouseBlockPlannerTest`；不动房间/拼接/门图/楼梯主体/上层/CSG。
  结果：根因是 `gableFills` 只扫 piece 两端、从 `baseY` 起填，凹口边界不属于任何 piece 端，形成竖洞；现改为扫描所有与外部相邻的 footprint 边界格，并从 `wallTopY` 填到该格最终坡面以下，piece 内部端同样按自身坡面填充、不向低相邻屋顶压平。凹口 `(7,4)/(8,3)/(8,5)` 与凸角 `(0,0)` 均从 64 起填；5×7 `(2,0)` 由 65..66 变为 64..66。檐圈重建仅在“清理后的凹口格确实有屋顶 cell”时跳过，否则补 EAVE；新增外圈每个檐格至少有一个同高或高一格正交邻格的断言。B1 未发现坡面完整方块回退：`RoofPlan.cells` 与 `extraCells` 的所有放置均为楼梯/台阶，现有 ridge 仍是刻意的台阶（防刷怪），不是完整方块。受影响 4 类 64 tests 0 失败（RoofGeneratorTest 25、HouseBlockPlannerTest 24、HouseGeneratorTest 9、CsgShellPlanTest 6）；`build -x test` 成功；jar 296655 bytes，sha256 `fb7e5d751e824c0a6146d2545d07cf9697feaf2d1c31f3733f2cc1c9dcf9c67d`。未跑全量、未实机、未推送、未合并、未部署。
  基线说明：任务书写基线 `60b6edd` 在本地不存在，已从当前 main `5b675e4` 新建 `paihuo/t731-s1-a`；报告中已注明。

- 2026-12-04 · 合并并部署 t726（t727）：状态=已完成。
  结果：`paihuo/t726-t726`（0a89e4a）以 `--no-ff` 合入 main，merge commit 8d02e4c，无冲突；合并树与 0a89e4a 一致。合并后 `com.buildgen.plan.*` 23 suites / 170 tests 0 fail，`build -x test` 成功。备份原 `mods/buildgen-1.0.0.jar`（295470 bytes，sha256 `937832e867740acc64a98bb9ca7251e9bac96ce7b4eaa21e0db891b2b3f022e1`）为 `mods/buildgen-1.0.0.t723.jar`；部署 t726 的 296440 bytes、sha256 `2687f3e66d1b8125c2acd1858398a264027bae15e1f67d06565dcc7db9c4087e` jar。合并树上重建的 jar 为 296433 bytes、sha256 `9f03fdd4bd1e3cc72200414869c93d69447555780c234fd20aa3f6f90a4a567b`，与 t726 构建仅差 7 字节（源码树相同），按验收口径部署 296440 件。未实机。

- 2026-12-04 · 屋檐转角朝向与平顶上层坡檐（t726）：状态=已完成。
  目标：EAVE/FLAT_EAVE 楼梯按真实相邻高度场选朝向，凸角/凹角不再沿用固定边序；坡面片位于平顶之上时保留自己的檐线。
  范围：`RoofGenerator` 的 eave 生成、`RoofPlan` 檐角色、`HouseBlockPlanner` 放置及对应测试；不动房间/门图/楼梯主体/CSG。
  结果：根因是 eave 朝向按 SOUTH/NORTH/EAST/WEST 固定边序取第一个接触面，凸角不会比较高度；且平顶 cell 在 `addStackedEaves` 之后才生成，坡脚落在平顶边界时看不到下层可占用。现在平顶先写、层叠檐再补，檐口按最终高度场选最高的非 EAVE 邻格，平顶檐仍单独指向平顶；上层坡面在平顶边界保留自己的 EAVE/低层 extra。`com.buildgen.plan.*` 170 tests 0 失败；`build -x test` 成功；jar 296440 字节，sha256 `2687f3e66d1b8125c2acd1858398a264027bae15e1f67d06565dcc7db9c4087e`。实机朝向未目视。

- 2026-12-04 · t723 合并入库并部署推送（t724/t725）：状态=已完成。
  目标：t724 把 `paihuo/t723-3` 合入 main；t725 把合并后的 jar 装进实例、收口本账并 push main。
  结果：合并提交 7acfacf（`--no-ff`，无冲突；父 d281b95 + 53e6444；合并树与 53e6444 一致，`git diff` 为空）。合并后 `com.buildgen.plan.*` 23 suites / 168 tests 0 fail，`build -x test` 成功，未跑全量。部署 `mods/buildgen-1.0.0.jar` = 295470 bytes、sha256 `937832e867740acc64a98bb9ca7251e9bac96ce7b4eaa21e0db891b2b3f022e1`，与 `mod/build/libs/buildgen-1.0.0.jar` `cmp` 逐字节一致；已有 `mods/buildgen-1.0.0.t710-current.jar`（290180 bytes，t710）按约不覆盖，被替换的 293753 字节 jar 未另存（对应代码在 d281b95，可重建）。t723 条目记的 295477/`9cb9…` 与合并树上重建的 295470/`9378…` 不同（差 7 字节，测试同为 168 通过），本账以实际部署件为准。本账提交后 push main。未实机。

- 2026-12-04 · 屋顶最后 3+1 项：山墙檐圈、窗高/状态、谷点朝向、层叠檐（t723）：状态=已完成。
  目标：只修屋顶——删除山墙端额外环绕 EAVE；山墙窗下移并在放置后刷新玻璃板连接状态；VALLEY 楼梯按两侧最终高度选朝向；暴露的叠合屋檐补出各自层，但不得恢复山墙环绕圈。
  范围：`RoofGenerator`、`HouseBlockPlanner`、`HousePlacer`、`RoofPlan` 及对应测试；不动房间/角点/拼接/门图/楼梯主体。
  结果：`com.buildgen.plan.*` 168 tests，0 失败；`build -x test` 成功；jar 295477 字节，sha256 `9cb92d848626ad7cca8c4b889824016205b8dff15243de8170c0da16b839a308`。窗状态与叠合檐需实机确认。

- 2026-12-03 · 从 t710 基线重做屋顶：保交错、多层檐、平顶檐、玻璃窗（t718）：状态=已完成。
  目标：只用 t710 基线，不恢复 t713 的翼片 domain 限制或平顶删檐；顶层屋顶几何保持不变。
  范围：`RoofPlan` 增加额外低层 cell；`RoofGenerator` 只补低层檐口/山墙外延；`HouseBlockPlanner` 写多层、平顶檐楼梯与山墙玻璃板窗；不动房间/拼接/门图/楼梯几何/上层/CSG。
  要改什么：几何不变量测试锁住 pieces 与顶层 cells；檐口按可生成 Y 层补 extraCells；平顶边界保留 EAVE 并用 `flatEaveCells` 标记；山墙窗改 `minecraft:glass_pane`。
  影响面：`RoofGeneratorTest`、`HouseBlockPlannerTest`、`HousePlanTest` + `build -x test`。
  状态：已完成
  结果：pieces 与顶层 cells 的 SHA-256 与 t710 基线逐字节一致（重叠形 `9ebf48…`/`1471e1…`，交叉形 `243e92…`/`604f19…`）；同一 x/z 可同时得到高层 GABLE/RIDGE_OVERHANG 与低层 wall-top EAVE（如 `(-1,0)` y=65/64、`(-1,2)` y=67/64），`HouseBlockPlanner` 每层各写一次且无重复；平顶 2×2 的 12 个檐格全部标为平檐 EAVE（4 个内部平格），四边与凸角楼梯 half=bottom、朝向朝内，修复了通用 `eaveFacing` 在仅对角相接的凸角回退 NORTH 的外向错误，同时保留所有平顶檐；山墙窗改 `minecraft:glass_pane`，大面 `fromY=baseY`、小面 `baseY+1`，高度仍 2。`com.buildgen.plan.*` 168 tests 0 fail（RoofGeneratorTest 22、HouseBlockPlannerTest 24）；`build -x test` 成功；未跑全量、未实机、未改主实例 jar。jar `mod/build/libs/buildgen-1.0.0.jar` 293760 bytes，sha256 `363eebca4c2d7f3c6b3e83e627cc1c9f2c39de1e784934d258adfdaaadb8dcf8`。

- 2026-12-03 · 回退 t713 并恢复 t710 可玩版本（t716）：状态=已完成。
  目标：t713 实机三项全坏（屋顶无法交错、屋檐未修好、平顶屋檐直接消失），先退回并恢复 t710 可玩 jar，不做新修复。
  结果：`git revert -m 1 035c044` 撤销 t713 的代码与账目，保留 t714/t715 的合并/部署/push 记录；`mods/buildgen-1.0.0.jar` 用 t710 备份恢复为 290180 bytes、sha256 `dfb7fb9624b35531141e454f98d89abc45234df88bb3f57a09bc1b2f553ea8a6`，与备份 `cmp` 逐字节一致，坏版 294294 留存为 `mods/buildgen-1.0.0.t713-bad.jar`；未跑 Gradle、未重建 jar、未实机。

- 2026-12-03 · t713 合并入库并部署推送（t714/t715）：状态=已完成。
  目标：t714 把 t713 合入 main；t715 把合并后构建的 jar 装进实例、收口本账并 push main。
  结果：合并提交 035c044（无冲突）；合并后受影响 46 tests 0 fail，plan 包 23 suites / 162 tests 0 fail（t713 账上 163 含临时探针），`build -x test` 成功，未跑全量；jar `mod/build/libs/buildgen-1.0.0.jar` 294294 bytes，sha256 `4e972538433a559e7168f95d59acf2afde5854a857f573e504a523554f8c8e9c`；t715 把旧 t710 jar（290180 bytes，sha256 `dfb7fb9624b35531141e454f98d89abc45234df88bb3f57a09bc1b2f553ea8a6`）备份为 `mods/buildgen-1.0.0.t710.jar`，新 jar 覆盖 `mods/buildgen-1.0.0.jar` 后 bytes/sha 与 `cmp` 均与源一致；本账提交后 push main。未跑 Gradle、未改代码、未实机。

- 2026-12-03 · t710 合并入库并部署推送（t711/t712）：状态=已完成。
  目标：t711 把 t710 合入 main；t712 把合并后构建的 jar 装进实例、收口本账并 push main。
  结果：合并提交 c650003（无冲突）；合并后在 main 上重建，`RoofGeneratorTest` 18 + `HouseBlockPlannerTest` 22 = 40 tests 0 fail，`build -x test` 成功，未跑全量；jar `mod/build/libs/buildgen-1.0.0.jar` 290180 bytes，sha256 `dfb7fb9624b35531141e454f98d89abc45234df88bb3f57a09bc1b2f553ea8a6`；t712 把旧 t709 jar（285351 bytes，sha256 `3a3e89452bcb00b60ac7bf2a67685bfa70b391bcee290bb956549daf9340f5a9`）备份为 `mods/buildgen-1.0.0.t709.jar`，新 jar 覆盖 `mods/buildgen-1.0.0.jar` 后 bytes/sha 与 `cmp` 均与源一致；本账提交后 push main。未跑 Gradle、未重建 jar、未改代码、未实机。

- 2026-12-03 · 屋檐/层叠檐口/转角楼梯与山墙材质窗（t710）：状态=已完成（t711 合并 c650003）。
  目标：只改屋顶几何与放置——奇宽 `GABLE_OVERHANG` 恢复坡面楼梯；层叠片外圈檐口连续；放置后刷新屋顶楼梯形状；山墙封口改用墙体材质；山墙端按 seed 开居中概率窗。
  范围：不动房间/拼接/门图/楼梯几何/上层/CSG；不跑全量、不实机。
  结果：三张图均已目视（奇宽屋檐台阶、层叠檐口断口、内转角楼梯直形）。A 奇宽只让 `RIDGE`/`RIDGE_OVERHANG` 出下半砖，`GABLE_OVERHANG` 固定坡面楼梯。B 外轮廓按 footprint 重建 8 邻接一圈檐口，已有 `GABLE_OVERHANG`/`RIDGE_OVERHANG` 保留，其余高 cells 回落 `wallTopY`，clean 凹口不降。C `HousePlacer` 写入后按 y/x/z 对 owner 以 `roof` 开头的楼梯重算 `updateShape`，只改 shape。D 山墙封口改 `palette.wall()`。E `RoofPlan` 增 `windows`，按 root seed+端面派生 55% 概率，奇数宽 1 格/偶数 2 格，居中、`baseY+2` 起 2 格，放不下跳过，放置时换 `palette.glass()`；seed 0：9×9 窗 (0,4)、10×10 窗 (0,4)+(0,5)，同 seed 复现。验证 `RoofGeneratorTest` 18 + `HouseBlockPlannerTest` 22，共 40 tests 0 fail；`build -x test` 成功；jar 290187 bytes，sha256 `f5cc4b601d08e3810848cbe25e37df075416149acdcaf759e26ee76ff27519c0`。C 仅代码修复，内转角最终形状与整屋顶需实机确认。合并后重建 jar 290180 bytes，sha256 `dfb7fb9624b35531141e454f98d89abc45234df88bb3f57a09bc1b2f553ea8a6`，以 t712 部署为准。

- 2026-12-03 · 部署 t707 jar 并推送 main（t708/t709）：状态=已完成。
  目标：t708 把 t707 屋顶修复合入 main；t709 把 t708 合并后构建的 jar 装进实例并推送 main。
  结果：合并提交 4da69e3（无冲突，6 文件 +209/-31：`HouseBlockPlanner`、`RoofGenerator`、`RoofPlan`、`HouseBlockPlannerTest`、`RoofGeneratorTest`、本账），受影响 36 tests 0 fail、`build -x test` 成功；合并后 jar `mod/build/libs/buildgen-1.0.0.jar` 285351 bytes，sha256 `3a3e89452bcb00b60ac7bf2a67685bfa70b391bcee290bb956549daf9340f5a9`；旧 t704 jar（284593 bytes，sha256 `88028a7b3e05ac9726638f98c84f0e7805a9663ad813052bb8a5dab6cc9b8c36`）备份为 `mods/buildgen-1.0.0.t704.jar`，新 jar 覆盖 `mods/buildgen-1.0.0.jar` 后 bytes/sha 与 `cmp` 均与源一致；本账随 t709 提交并 push main。未跑 Gradle、未改代码、未动 t707 分支与 worktree。

- 2026-12-03 · 屋顶山墙缺口、屋脊奇偶与减少平顶（t707）：状态=已完成。
  目标：只改屋顶——内端面山墙封到本端面最终坡面下沿；奇数宽屋脊/端部用下半砖、偶数宽用楼梯并按坡面朝向；追加小三角片减少大块平顶。
  结果：`RoofGenerator.gableFills` 不再按低邻居压低内端面；`RoofPlan.Piece.ridgeWidth()` 提供奇偶，新增 `RIDGE_OVERHANG`，`HouseBlockPlanner` 按奇偶放脊/端部；主片/翼片后最多再追加 2 个小三角片，1 格残条仍用平顶兜底。`RoofGeneratorTest` 14 + `HouseBlockPlannerTest` 22，共 36 tests 0 fail；`build -x test` 通过。平顶前后（seed 0/12/29）：58→14、69→21、32→18，coverageHoles 均 0。未验证实机；jar `mod/build/libs/buildgen-1.0.0.jar` 285358 bytes，sha256 `3775e829b90d798fa9e3d46833fdff6ec31eea7accf19bf0fad66eeaecce9a3f`。

- 2026-12-03 · 部署 t704 jar 并推送 main（t705/t706）：状态=已完成。
  目标：t705 把 t704 屋顶第三轮修复合入 main；t706 把 t704 的构建产物装进实例并推送 main。
  结果：合并提交 531d18b（无冲突，5 文件 +132/-46：`HouseBlockPlanner`、`RoofGenerator` 及其两个测试、本账），受影响 35 tests 全绿、`build` 200 tests 0 fail；从 worktree `.paihuo-worktrees/t680-csg-fddbba`（检出 `paihuo/t704-t704-4`）取 `mod/build/libs/buildgen-1.0.0.jar`（284593 bytes，sha256 `88028a7b3e05ac9726638f98c84f0e7805a9663ad813052bb8a5dab6cc9b8c36`），覆盖 `mods/buildgen-1.0.0.jar` 后 bytes/sha 与 `cmp` 均一致；本账随 t706 提交，push 到 origin/main。未跑 Gradle、未改代码、未动 t704 分支与 worktree。

- 2026-12-03 · 屋顶第三轮修复（t704）：状态=已完成。
  目标：只改屋顶，处理实机 4 条——阁楼地板不再顶替坡面/山墙、翼端贴主屋顶时山墙补到外侧坡面下沿、屋脊改下半砖、山墙端最外侧檐口行也补坡面外延。
  范围：不动房间/拼接/门图/墙/楼梯/2F/下层露明坡；不跑全量、不实机。
  结果：`HouseBlockPlanner.addTopRoof` 改为 attic→roof cells→gable fills 同格覆盖，最终只留屋顶/山墙；`RoofPlan.Role.RIDGE` 放下半砖；`RoofGenerator.gableFills` 对内部端补到外侧 roof cell 下沿，不高于邻坡；`addGableOverhang` 遍历含两侧檐口行，斜角也补 `GABLE_OVERHANG`。受影响 35 tests 全绿，`build` 200 tests 0 fail；jar `mod/build/libs/buildgen-1.0.0.jar` 284593 B，sha256 `88028a7b…9b8c36`。按交付约束只提交分支，不 push、不写主区 mods。

- 2026-12-03 · 屋顶外观第二轮修复（t701）：状态=已完成。
  目标：只改顶层屋顶，处理实机 6 项反馈——阁楼地板连续、所有片端山墙补齐、谷线/脊线不用全方块、删除脊端外凸装饰、山墙端改为坡面外延 1 格。
  范围：不动房间/墙/门/楼梯/2F/下层露明坡；不跑全量、不实机。
  结果：`RoofPlan` 增 `atticFloor`，删除 `protrusions`/`GABLE_PROTRUSION`，新增 `GABLE_OVERHANG`；`atticFloor=atticArea-atticHoles` 落在 `wallTopY+1`，由 `HouseBlockPlanner` 以 `roofSlab` 下半砖放置，楼梯井与中柱保持开口，最低坡面与地板同位时让位给地板。山墙封口改为遍历每片两端，仅外端、按最终高度场填 `wallTopY+1..surface-1`；同端整排坡面外延 1 格替代旧顶瓦外凸，无阶梯环、无脊端装饰。谷线按 `(x+z)` 奇偶在两侧坡向间择一，放置为显式朝向楼梯；脊线放置上半砖，顶层屋面不再出现整方块（山墙封口除外）。翼片外端 `(1,14)` y=66 续接 `(1,13)`，5×7 山墙整端外延且檐口仍在 `wallTopY`。删除 `addGableProtrusions` 与旧外凸测试；新增阁楼地板、全端封口、谷线双坡向、脊线/屋面非整方块、山墙整端外延断言。
  验证：`com.buildgen.plan.*` 156 tests，0 failures/errors/skipped；`build -x test` exit 0。未跑全量、未实机。

- 2026-12-03 · 翼部山墙顶瓦外凸（t698）：状态=已完成。
  目标：补齐 t696 报告缺口，仅给翼片山墙最上层瓦片沿外法线外凸 1 格；不改主体山墙、不改房间/墙/门/楼梯/2F/下层露明坡。
  结果：`RoofGenerator.addGableProtrusions` 从只处理主体改为遍历主体与翼片；仅当端部顶瓦确由该片所有且达到该片脊高时生成，避免翼端伸入主坡或重复外凸。真实 L 形 wing 端 `(1,13)` 顶瓦 y=66，外凸 `(1,14)` y=66 朝南，与脊瓦同高相邻；翼内侧端 `(1,5)` 不外凸。主体 5×7 断言保持。
  验证：`RoofGeneratorTest` 9、`HouseBlockPlannerTest` 20、`HouseGeneratorTest` 9、`CsgShellPlanTest` 6，共 44 tests 全绿；`build -x test` exit 0。未跑全量、未实机。

- 2026-12-03 · 顶层坡屋顶生成器替换（t696）：状态=已完成。
  目标：按 `设计/屋顶生成算法设计.md` 重建 `RoofPlan`/生成器，替换 `RoofSections` 与旧屋顶放置；顶层投影清噪、主体+翼、高度场/谷线、山墙封口、100% 覆盖保底；修檐口高一行与山墙顶瓦外凸。
  范围：只改顶层主屋顶，不动房间/墙/门/楼梯/2F 布局，不做下层露明坡；全量不跑、不实机。
  结果：删除 `RoofSections`、`RoofSectionsTest` 与 `HouseBlockPlanner` 旧屋顶方法；新增 `RoofPlan`/`RoofGenerator`，`HouseBlockPlanner` 只消费新计划。`com.buildgen.plan.*` 151 tests 全绿，`build -x test` exit 0。檐口固定 `wallTopY`；5×7 单矩形主体脊线 x=2、y=67，山墙封口 (2,0) 65..66，顶瓦 (2,7) y=67 朝南、与脊瓦相邻；单矩形/双矩形/L/T/十字/凹口/凸起/窄廊/翼高反例覆盖 100%，生成确定。
  未验证：未跑全量、未实机；下层露明坡与正式挑空未做。

- 2026-12-03 · 临时物清理与 main 推送（t695）：状态=已完成。只清理无引用临时物、不改代码/设计/AGENTS、不跑 Gradle/test。
  清理：`mod/build/tmp/` 删除 14 个无引用文件，共 33291 bytes——9 个日志（`build-check.log`、`probe.log`、`t637-build.log`、`t637-test.log`、`t653-suites.log`、`t684-merge-build.log`、`test-all.log`、`test-int.log`、`test-int2.log`）与 5 个探针脚本（`t676_ledger.py`、`t676_main.py`、`t676_tests.py`、`t676_tests2.py`、`t676_tests3.py`）；保留 `mod/build/tmp/README.md`。
  Worktree：移除已合并且干净的 `.paihuo-worktrees/t685-csg-04b740`（分支 `paihuo/t685-csg` 保留）；保留 `.paihuo-worktrees/t680-csg-fddbba`（`paihuo/t693 @ 9027d91` 未合并 main）。不删分支、不动未合并 worktree。
  保留：`mods/buildgen-1.0.0.jar`（271149 bytes）、`mod/build/libs/buildgen-1.0.0.jar`、`.git`、源码/测试/设计、Gradle wrapper；实例 `logs/` 与空 `mod/logs/` 未动。
  Push：直连 GitHub，清空 `http.proxy`/`https.proxy` 与代理环境变量，`-c credential.helper=wincred`，未走 127.0.0.1:7897、未 force、未打印 token；`1ec7d72..284c31a main -> main`，exit 0。本条目提交后再推一次以把账带到远端。
  未验证：未跑 Gradle/test、未启动客户端；t693 worktree 仍未合并。

- 2026-12-03 · 文档收口：CSG 唯一墙/外壳路径（t694）：状态=已完成。目标：把主方案改成当前事实，蒸馏历史账，不碰代码、不跑 Gradle/test。
  变更文件（5）：`设计/住宅详细施工流程方案.md`（638→216 行，v2：当前参数、已实现/目标、`RoomPlan/FloorPlan → CsgShellPlan → ShellBuilder.wallCells → HouseBlockPlanner`、删除旧墙公式章节、S1 完成/S2/S3 不默认、楼梯只并 LIVING、入户门提前、角点不动、檐口 1 格、屋顶问题待办）；`设计/房间生长顺序对照.md`（57 行，S1/S2/S3 状态与唯一路径）；`AGENTS.md`（36 行，当前范围/唯一路径/S2/S3/屋顶/风格/构建测试约束）；`docs/CSG替换评估.md`（头部补“决策已完成：S1 已落地（t690/t691）”，原口径标为历史）；本文件。
  结果：README 由 214 行/57 条蒸馏为 30 行/9 条；最近关键批次保留下方，t610–t678 压成一段里程碑；未删除任何 commit 事实。
  未验证：本单只改文档，未跑 Gradle/test、未启动客户端；t692 push 仍受阻，本地 main 领先 origin/main 6 个提交。

- 2026-12-03 · 审计：生产路径唯一性（t693）：状态=已完成（审计分支，未合并 main）。
  审计 commit `9027d91`，分支 `paihuo/t693`；无生产代码 diff。结论：旧 `structural - floor - shaft` 墙公式 0 处，按 bounds 反推角柱 0 处，旧测试路径 0 处；当前唯一墙/外壳路径成立。

- 2026-12-03 · S1b：CSG 接管生产墙/外壳并带楼梯柱（t690）：状态=已完成（main）。
  commit `7ff0fd2`，merge `c29ed79`，docs `699dd8d`。89 tests 全绿；`build -x test` exit 0；wall parity seed 0/4/12/29：1F 97/97/93/97，2F 71/70/64/63。未验证：未跑全量、未实机。

- 2026-12-03 · S1a：CSG 外壳对照与五个前置条件（t688）：状态=已完成（main）。
  commit `c6e2c34`，merge `802b052`，docs `47cfb23`。51 tests 全绿；`build -x test` exit 0；wall parity 全等（seed 0/4/12/29）。未验证：未跑全量、未实机。

- 2026-12-03 · CSG 替换评估（t685）：状态=已完成（只读评估）。
  commit `421a02c`，merge `7578334`，docs `1ec7d72`；`docs/CSG替换评估.md` 190 行。结论：不能全量替换，S1 优先、S2/S3 后置。未验证：未跑 Gradle/test（文档单）。

- 2026-12-03 · CSG 真实 L/T 与逐层楼梯井对照（t682）：状态=已完成。
  commit `90abe06`，merge `13da614`。11 tests 全绿；`build -x test` exit 0。未验证：未跑全量、未实机；普通 L/T 未用 seed 覆盖，楼梯井为手工构造。

- 2026-12-03 · CSG 房间实体盒与减法洞原型（t680）：状态=已完成。
  commit `3fcef01`，merge `6ca8206`。新增 8 个 `com.buildgen.csg` 类型与 6 tests，全绿；`build -x test` exit 0。未验证：未跑全量、未实机；不涉及门/窗/楼梯/挑空。

- 2026-12-02 · 顶层坡屋顶改为阁楼壳与分水岭（t679）：状态=已完成。
  commit `bdb3f19`。108 tests 全绿；`build -x test` exit 0。未验证：未跑全量、未实机；屋顶外观仍为后续问题。

- 2026-12-03 · 外部同步（t692）：状态=受阻。已把 `mod/build/libs/buildgen-1.0.0.jar`（271149 bytes，sha256 `d871f382ba21f33e14ab0472126b316655df90cb2102cec2a48ac683490b0c35`）复制到 `mods/`；push 因 `Connection was reset`/`github.com:443` 超时失败。本地 main 领先 origin/main 6 个提交（origin `1ec7d72`），未推送。

- 早期阶段摘要（t610–t678，逐条见 git log）：t610 建立 NeoForge 1.21.1/21.1.268 骨架与 `/buildgen` 闭环（14 tests）；A1 整数几何内核、A2 净空间/墙带事务、B1 户型（18 tests）；B2/B3 门图、直/旋梯、基础二层；t626 换成真实管线并删除占位路径；t627–t638 完成尺寸/外观/角柱/窗/楼梯/临时平屋面；t648/t651 角柱改由 `RoomCommitter` 写入计划、t623 外壳模型；t657–t660 楼梯并入 living、入口提前固定、2F 受支撑 1 格外扩；t668–t678 固定 5 行层高、直梯/旋梯踏步、二层屋顶与顶层坡屋顶（t674 `9c8a1d0`、t676 `dce0383`、t677 `f85bddd`、t678 `d42256c`）。t663 复制 jar、t664 初始化 Git（初始 `dbc411d`）、t667 私有仓库推送完成。