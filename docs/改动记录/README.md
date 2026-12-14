# 改动记录

> 状态：现行施工账 · 2026-12-14
> 只保留当前状态、未结事项、当前批次与里程碑；旧批次细节查 git 历史。
> 房间与屋顶现行规则以 `AGENTS.md`、`设计/住宅详细施工流程方案.md`、生产代码及受影响测试为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，613,154B，SHA256 `f7a19eac…`，`GENERATOR_VERSION 50`（2026-12-14 21:14 部署，待实机）；回滚 `.bak-v49-20261214-2031`。
- 当前源码：t955–t960（文件夹式风格包、内联房间尺寸/结构/2F 上房与支撑、可配置布局/角点、特殊房间模板、构件 token 显式状态、门/楼梯间统一构件层表）。
- Git：本地提交 t955–t960（HEAD 见 git log）；origin 仍停留在旧提交，推送待网络恢复。
- 唯一生产路径：
  - 房间顶：`RoomPlan.ceilingPlan`（随 `withCells` 重算）→ `HouseBlockPlanner.addRoomCeilings`；无阁楼板。
  - 1F 下层屋顶/平台：`LowerPlatformPlanner.plan` → `PlatformPlan` → `HouseBlockPlanner.twoFloors`。
  - 主屋顶：`RoofCatalog.generate(RoofConfig, RoofRequest)`（`default` → `RoofGenerator.generateRectangular`）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 当前体块外凸角 − 1F 当前结构膨胀；`rules.upperSupport`）。
  - 网格构件：`ProfiledHouseComponent` 代码选位 → `ComponentPlacement`（实际 `StoreySpan`，可选 `TOP` 向下锚点）→ `ComponentProfileRenderer`；`RoofSurfaceIndex` 合并主/下层屋面。
  - 配置：`BuildingConfig` typed 房间身份（`id`、`configRoomId`/`copyIndex`）、`RoofConfig`、`ComponentRule`/`CountSpec`；`ComponentRuleResolver` 按房子默认→房子楼层→房间规则→房间楼层解析。
  - 窗户：`WindowComponent`（`AFTER_OPENINGS`）→ `WindowPlanner`（按实际房间/楼层规则选位）+ `RoofPlan.GableWindow`；五张层表。
  - 阁楼梯子：房子规则顶层 chance/count/`secondChance`，房间规则过滤候选；`AtticLadderComponent` → `AtticLadderPlanner.plan` → 统一 renderer。
  - 门：`DoorVariantPlanner` 只选单/双叶 → `DoorSite`；`DoorComponent`（`doors`）用四张 3×3/4×3 层表写门方块；双门不合法回退单门。
  - 楼梯间：`BuildingConfig.specialRooms` + `StylePack.specialRooms` → `SpecialRoomPlan` → `SpecialRoomHandler` 选位/保留 → `StairRoomComponent`（`stair_rooms`）用 11×4/5×7/7×7 表逐层写墙圈与梯级。
  - 配置/风格：`styles/<id>/` 文件夹包由 `StylePackRegistry` 注册，building 内联尺寸/结构/布局/支撑/特殊房间/门权重。
- 最近验证：`plan`/`config`/`style` 333 用例通过，`csg`/`world`/`command`/`seed`/`geom`、`PlanPreviewTest` 均通过；规定脚本 4 种子 36 张并目视 iso/cutaway/屋顶；`build -x test` 通过。未跑全量测试。

## 未结事项

- C10 入户门正上方出现楼梯：近期未再出现，需种子、原点、朝向和门列坐标才能继续，见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`“观察项”。
- 2F 屋顶偶尔与房间投影对不上：2026-12-14 核对 800 个种子（394 个双层）未发现使用移动前投影或部分不匹配，已搁置，待用户提供复现种子/坐标后继续。
- 讨论项：规则1（正上方 1～2 格有反方向檐时下方是否补檐）、1F 檐是否并入全局后置阶段；未获用户新指令前不推进。

## 当前批次

## 2026-12-14 · 版本整理与 t961 2F 屋顶投影核对

- 要改什么：
  - 整理施工账/计划文档：压缩当前批次，合并相似配置说明，删除过时评估，按 t960 现行代码更新设计文档与 BUG 报告。
  - 清理临时文件、旧测试报告/预览与过期 JAR 备份。
  - 核对 2F 屋顶（主屋顶与下层屋顶/平台）是否读取房间角点/裁剪移动后的当前投影；若为旧投影或部分不一致，修复并补受影响测试。
- 影响面：文档、`RoofGenerator`/`HouseBlockPlanner`/`LowerPlatformPlanner`（按排查结果）、受影响屋顶/2F/预览测试、`build -x test`。
- 状态：已完成（代码未改；屋顶项搁置待种子）
- 结果：
  - 2F 主屋顶与下层屋顶/平台核对 800 个种子、394 个双层：屋顶基础 footprint 等于当前 `RoomPlan.projectionCube()` 并集（含楼梯间投影），下层屋顶与 2F 房间投影无重叠，房间投影/角柱/天花板均为移动后当前值；未发现旧投影或部分不匹配，未改生产代码。
  - 文档：压缩本施工账；删除 `docs/CSG替换评估.md`、`docs/配置说明-结构材料内容.md`；更新 `设计/住宅详细施工流程方案.md` 到 t960 代码现状；更新 BUG 报告部署版本。
  - 清理：删除临时扫描/预览测试、`mod/build/tmp`、`mod/build/preview`、`mod/build/reports`、`mod/build/test-results`、`mod/build/backups` 与过期 JAR 备份；`mods/` 仅保留当前 jar 与 `.bak-v49-20261214-2031`。
  - 验证：`plan`/`config`/`style` 337/337 通过；`build -x test` 通过；未跑全量测试；未替换 `mods` 中 jar。按当前未提交的 `chimney.json` roof 第 0 段截面更新 `ConfigLoaderTest` 断言。

## 最近收口（一行一条，细节查 Git 历史）

- t960 门/楼梯间统一为构件层表：`DOOR` token、`DoorSite`/`DoorComponent`、`StairRoomComponent`、`stair_rooms.json`，删除固定门/楼梯写入路径与旧 `doors/` 目录、`special_rooms.walls`；`GENERATOR_VERSION 50`，已部署待实机。
- t959 构件 token 显式方块状态：`STAIR`/`SLAB`/`MATERIAL` typed 状态；`GENERATOR_VERSION 49`。
- t957–t958 模板楼梯间与四张门层表：`SpecialRoomTemplate`（直梯 9×2、旋梯 3×5）、`SpecialRoomPlan`/`SpecialRoomHandler`、`DoorProfile`/`DoorVariantPlanner`；`GENERATOR_VERSION 48`。
- t955–t956 文件夹式风格包与布局配置：`styles/<id>/` 包、内联房间尺寸/结构/2F 上房、`OverhangSupport` 读 `rules.upperSupport`、`LayoutConfig`（顺序/角点/对齐/补缝）；`GENERATOR_VERSION 47`。
- t937–t954 屋顶交错面/檐口/谷底/半砖与移动后投影收敛；烟囱/梯子/窗户统一为网格构件；构件规则按房子→房间层级解析；屋顶材质区域槽；`RoomPlan.projectionCube()` 为唯一投影入口。

## 里程碑

- t925–t936：屋顶交错面、下层独立屋顶、檐源、谷底与半砖封顶规则逐步收敛到单一路径；中间试错细节只查 git。
- t917–t919：房间目录、蓝图、材料槽与 JSON 配置数据化。
- t922–t924：烟囱构件、层表 v2、构件阶段与开口规则接入。
- t909–t915：2F、下层平台/屋顶、角柱/天花板同步及屋顶规则2 成形。
- t916：门双开与门外入户地板移除。
