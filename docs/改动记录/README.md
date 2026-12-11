# 改动记录

> 状态：现行施工账 · 2026-12-11
> 只保留当前状态、最近收口与未结事项；旧批次细节查 git 历史。
> 房间/屋顶现状以 `设计/住宅详细施工流程方案.md`（v3）与当前代码/测试为准；1F/2F/下层屋顶问题以 `docs/BUG报告-住宅-1F与2F-2026-12-08.md` 为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，351,301B，SHA256 `a64f1e09…`（t913，2026-12-11 实机确认）；回滚备份 `mods/buildgen-1.0.0.jar.bak-t909-20261210-1629b`（t909 原版）与 `.bak-t913d-20261211-1422`（t913）。
- 已实机确认：E1、B2/C2、D1、B5、F5（不处理）、F6 楼梯朝向、F7 斜面翼端山墙、t901 的 2F 天花板与去阁楼、t907 的 2F 外挑柱/托架、t910–t913 的 1F 下层屋顶重做（2026-12-11 用户“没问题，总算对了”）。
- 生产路径（唯一）：
  - 房间顶：`RoomPlan.ceilingPlan`（随 `withCells` 重算）→ `HouseBlockPlanner.addRoomCeilings`；屋顶**没有**阁楼板。
  - 1F 下层屋顶：`LowerPlatformPlanner.plan`（矩形分解 + 薄 L 包裹 + 局部檐 + 檐角）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。
  - 主屋顶：`RoofGenerator.generateRectangular` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`（矩形分解；楼梯朝向按片自身脊线）。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 体块外凸角 − 1F 结构膨胀 2 格 → 柱；角柱两条外边界各一托架，背面贴柱）。
- 测试口径：`com.buildgen.plan.*`/`com.buildgen.csg.*`/`com.buildgen.preview.*` 共 206 个用例，仅 2 个预存在失败（`HouseGeneratorTest.openingsNeverLeaveHollowFrames`、`HouseBlockPlannerWindowAuditTest`，见 BUG 报告 §10 T1/T3）。
- 未结（讨论中，未开工）：主屋顶檐口重构——投影不 +1、檐口后置、与 1F 共用檐代码、檐角、山墙坡檐、两条反方向檐规则、附属坡与主坡重叠格的转向规则；先与挂起 BUG 清单做对照。
- 挂起 BUG：以 `docs/BUG报告-住宅-1F与2F-2026-12-08.md` 的挂起清单为准；本轮只对照，不施工。

## 本批（t914）：主屋顶檐口重构（檐后置，1F/主屋顶共用）

- 要改什么：
  - A 共享檐阶段：新增 `RoofEaves`（外侧檐 + 檐角 + 薄 L 全边降），`LowerPlatformPlanner` 委托调用，行为不变（本步已完成）。
  - B 主屋顶"投影不 +1"：`RoofGenerator.generateFromProjections` 去掉第二层 `expand(1)`，主体面按墙带；主体基行 +1 补偿（矩形缩 2 后脊高不变），檐由共享阶段补。
  - C 两条交叉檐规则（后置阶段）：①补檐时若正上方 1~2 格有反方向檐（N/S 或 E/W 朝向），本格檐不加；②所在格已有反方向檐占据时，该格檐换完整方块并在上方一格放 `minecraft:tripwire`（防刷怪，无绊线钩、不连钩）。
  - D 转向规则（后置阶段）：一对相对朝向上，高的为主坡、低的为附属坡；重叠格楼梯转向附属坡朝向。
  - E 1F 檐也移入同一后置阶段，跨屋顶判"被更高檐/坡覆盖即删"（A3/§3.1）。
- 影响面：`RoofGenerator`（投影/基行/檐环）、`RoofEaves`、`HouseBlockPlanner.addRoofPlan`；受影响套件 `RoofGeneratorTest`、`TopRoofCoverageTest`、`HouseBlockPlannerTest`、`LowerPlatformPlannerTest`、`MultiFloorPlanTest`、`PlanPreviewTest`。
- 状态：进行中（A 已完成；B–E 未开工）
- 结果：
  - A：`LowerPlatformPlannerTest` 11/11、`HouseBlockPlannerTest` 29/29、`RoofGeneratorTest` 22/22、`MultiFloorPlanTest` 5/5 全绿（行为不变）。
  - 撤回/未定：B 的基行补偿与 gable fill/flat cover 的高度口径需在 B 步用受影响测试固定。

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