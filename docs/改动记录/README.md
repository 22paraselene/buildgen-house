# 改动记录

> 状态：现行施工账 · 2026-12-11
> 只保留当前状态、最近收口与未结事项；旧批次细节查 git 历史。
> 房间/屋顶现状以 `设计/住宅详细施工流程方案.md`（v3）与当前代码/测试为准；1F/2F/下层屋顶问题以 `docs/BUG报告-住宅-1F与2F-2026-12-08.md` 为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，353,132B，SHA256 `2d16f598…`（t914，待实机确认）；回滚备份 `.bak-t913d-20261211-1422`（t913）与 `.bak-t909-20261210-1629b`（t909 原版）。
- 已实机确认：E1、B2/C2、D1、B5、F5（不处理）、F6 楼梯朝向、F7 斜面翼端山墙、t901 的 2F 天花板与去阁楼、t907 的 2F 外挑柱/托架、t910–t913 的 1F 下层屋顶重做（2026-12-11 用户“没问题，总算对了”）。
- 生产路径（唯一）：
  - 房间顶：`RoomPlan.ceilingPlan`（随 `withCells` 重算）→ `HouseBlockPlanner.addRoomCeilings`；屋顶**没有**阁楼板。
  - 1F 下层屋顶：`LowerPlatformPlanner.plan`（矩形分解 + 薄 L 包裹 + 局部檐 + 檐角）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。
  - 主屋顶：`RoofGenerator.generateRectangular` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`（矩形分解；楼梯朝向按片自身脊线）。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 体块外凸角 − 1F 结构膨胀 2 格 → 柱；角柱两条外边界各一托架，背面贴柱）。
- 测试口径：`com.buildgen.plan.*`/`com.buildgen.csg.*`/`com.buildgen.preview.*` 共 206 个用例，仅 2 个预存在失败（`HouseGeneratorTest.openingsNeverLeaveHollowFrames`、`HouseBlockPlannerWindowAuditTest`，见 BUG 报告 §10 T1/T3）。
- 未结（讨论中，未开工）：主屋顶檐口重构——投影不 +1、檐口后置、与 1F 共用檐代码、檐角、山墙坡檐、两条反方向檐规则、附属坡与主坡重叠格的转向规则；先与挂起 BUG 清单做对照。
- 挂起 BUG：以 `docs/BUG报告-住宅-1F与2F-2026-12-08.md` 的挂起清单为准；本轮只对照，不施工。

## 本批（t914）：主屋顶立方体投影与后置檐

- 改什么（按 `docs/工单-主屋顶立方体投影与后置檐-2026-12-12.md` 执行）：
  - `RoofGenerator.generateFromProjections`：投影不再二次 `expand(1)`，片 = 房间立方体（§2.4）；footprint = 立方体并集；檐改为后置。
  - 主体基行 `wallTopY+2`（立方体缩 2、基行 +1，脊高不变）；flat 区保持 `wallTopY+1` 与自身平檐。
  - `describeCell` 不再把主体边缘判成 EAVE；`assemble` 末尾用 `RoofEaves.addOutside/addCorners` 补檐（sources = footprint − flatArea，檐行 `wallTopY+1`），footprint 并入檐列，`underRoofs` 合并檐下层。
  - 山墙填充端面改 `low / high-1`、填充扫掠覆盖整个端行（含角柱）；山墙窗平面同步。
  - `RoomPlan.withCells` 回退 t912：角柱与天花板保持创建时，`envelope` 保持初始立方体（可随扩展开长、不因裁剪缩小）。
  - `GENERATOR_VERSION` 5→6。
- 影响面：`RoofGenerator`、`RoomPlan`、`RoofEaves`；断言更新 `RoofGeneratorTest`（片 rect / baseY / 平面 / 檐不参与主体）、`TopRoofCoverageTest`（footprint 不再是行扩展，改为"覆盖 outline 且不超一圈"）、`RoomPlanTest`、`HouseBlockPlannerTest`（山墙端面）。
- 状态：代码完成（待实机确认）
- 结果：
  - 测试：`com.buildgen.plan.*` + `csg.*` + `preview.*` 全绿，只剩预存在 T1/T3（`HouseGeneratorTest.openingsNeverLeaveHollowFrames`、`HouseBlockPlannerWindowAuditTest`）。
  - 预览：8 种子 72 张重渲染；目视 seed-0 `iso`、seed-3 `roof-iso`：主屋顶轮廓、脊高、山墙端与檐环正常，无缺口。
  - 部署：`mods/buildgen-1.0.0.jar` 353,132B，SHA256 `2d16f598…`；备份 t913 于 `.bak-t913d-20261211-1422`。
  - 未做：规则 1/2（反方向檐交叉、tripwire）、转向规则、1F 檐并入同一后置阶段（A3 覆盖删除）——下一批。
- 工单：`docs/工单-主屋顶立方体投影与后置檐-2026-12-12.md`，执行完成；实机确认后删除（不留第三份账）。

## 最近收口（一行一条，细节查 git 历史）

- t913 1F 下层屋顶四轮实机反馈收口：薄 L 合并（贴墙行按臂宽定级——1 格降 1、2 格不降；拐角两平面取低；自由边全部降檐）、檐角补齐、单坡端墙不内缩、房间矩形/角柱/天花板随裁剪、删除屋面以上结构、去掉架空层（`platform.floor` 露台板上的 L 必须从 70 起）。（实机确认）
- t912 檐口取局部坡面高度、薄片基行回檐口行、房间矩形/角柱/天花板随裁剪重算。
- t911 1F 屋顶：山墙端平面回到主体端行、檐口只补低边、薄突出平檐、单坡判据收窄。
- t910 1F 屋顶“主体不 +1、檐口后置”重做。
- t909 窗/门位/楼梯/25% 偏斜 + 2F 改为 1:1 复制与自由放置（实机确认）。
- t907 2F 外挑支撑重写：体块外凸角 + 1F 膨胀 2 格 + 角柱托架（背面贴柱）。
- t901 2F 天花板同步到 1F 机制、删除屋顶阁楼板。
- t900 斜面附属翼端山墙只填自由端墙平面。
- t899 屋顶楼梯朝向按自身片几何。
- t893 下移屋面列的天花板横木（E1）；t894 1F 独立屋顶山墙（B2/C2）。