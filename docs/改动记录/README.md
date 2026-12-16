# 改动记录

> 状态：现行施工账 · 2026-12-16
> 只保留当前状态、未结事项、当前批次与里程碑；旧批次细节查 git 历史。
> 房间与屋顶现行规则以 `AGENTS.md`、`设计/住宅详细施工流程方案.md`、生产代码及受影响测试为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，664,709B，SHA256 `5e8804b3…`，`GENERATOR_VERSION 79`（2026-12-16 14:35 部署）；回滚备份 `.bak-20261216-143528`。
- Git：本次整理前本地 HEAD 为 `a549647`（t965），`main` 相对 `origin/main` 领先 18 个提交；工作区累积的 t966–t990 改动、配置和文档随本次整理提交并推送。
- 唯一生产路径：
  - 房间结构：`RoomStructureProfile`（Y 轴切片 + 9-slice corner/edge/center）→ `RoomStructureRenderer`；房间放置顺序靠后者覆盖先放置房间的重叠墙带/天花板。
  - 1F 下层屋顶/平台：`LowerPlatformPlanner.plan` → `PlatformPlan` → `HouseBlockPlanner.twoFloors`；露台连通空间排除 1 格细缝，栏杆按 8 邻域开放边补内转角。
  - 主屋顶：`RoofCatalog.generate(RoofConfig, RoofRequest)`（`default` → `RoofGenerator.generateRectangular`）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`；山墙窗按所属屋顶片的端面独立选位。
  - 2F 外挑支撑：`OverhangSupport.plan` 选位；`support_posts` 构件按风格包层表写基础/柱身/斜撑，`rules.upperSupport` 控制启用、reach、braces。
  - 网格构件：`ProfiledHouseComponent` → `ComponentPlacement`（实际 `StoreySpan`、可选 `TOP` 向下、`origin` 网格原点）→ `ComponentProfileRenderer`；`AFTER_OPENINGS` 固定顺序 `doors → windows → attic_ladder → dormer`。
  - 配置：当前只有 `house` 建筑（`house_chimney` 已删除）；`BuildingConfig` 内联房间/结构/布局/支撑/特殊房间/门权重；风格包为文件夹式 `styles/plains/`（`pack.json`、`material.json`、`components/`、`room_structures/`、`special_rooms/`）。
  - 材料：`MaterialSlot` 支持注册自定义槽；当前 `plains` 共 28 槽，包含 `WALLA/WALLB`、`STRIPPEDA/B`、`LANTERN`、`TRAPDOOR` 等样板自定义槽。
  - 窗：`WindowComponent`（`AFTER_OPENINGS`）→ `WindowPlanner` 每段外墙独立 chance/count + `RoofPlan.GableWindow`；当前 `plains` 提供 `window_wall_1/2`、`window_gable_1/2` 四张层表。
  - 门/楼梯间：`DoorVariantPlanner` 选单双叶 → `DoorSite`；`DoorComponent` 四张门表；`StairRoomComponent` 在正常房间结构上编辑 `stair_rooms`。
  - 其他构件：`chimney`、`attic_ladder`（门列距离 ≥2、两梯 ≥4、优先避开角柱 1 格、门先于梯）、`dormer`、`support_posts`。
- 最近验证：v79 露台三条回归通过；v77 山墙窗主屋顶外端面回归通过；v76 房间咬入天花板回归通过；`build -x test` 通过。当前 `house_chimney` 已删除，部分旧夹具用例因此仍失败（配置漂移，不作为新改动的验证口径）。

## 未结事项

- C10 入户门正上方出现楼梯：近期未再出现，需种子、原点、朝向和门列坐标才能继续，见 `docs/BUG报告-住宅-1F与2F-2026-12-08.md`“观察项”。
- 2F 屋顶偶尔与房间投影对不上：2026-12-14 核对 800 个种子（394 个双层）未发现使用移动前投影或部分不匹配，已搁置，待用户提供复现种子/坐标后继续。
- 讨论项：规则1（正上方 1～2 格有反方向檐时下方是否补檐）、1F 檐是否并入全局后置阶段；未获用户新指令前不推进。

## 当前批次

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
