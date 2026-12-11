# 改动记录

> 状态：现行施工账 · 2026-12-11
> 只保留当前状态、最近收口与未结事项；旧批次细节查 git 历史。
> 房间/屋顶现状以 `设计/住宅详细施工流程方案.md`（v3）与当前代码/测试为准；1F/2F/下层屋顶问题以 `docs/BUG报告-住宅-1F与2F-2026-12-08.md` 为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，354,781B，SHA256 `df2eb159…`（t915，待实机确认）；回滚备份 `.bak-t915-20261211-1900`（t915 首版）、`.bak-t914-20261211-1821`（t914）、`.bak-t913d-20261211-1422`（t913）与 `.bak-t909-20261210-1629b`（t909 原版）。
- 已实机确认：E1、B2/C2、D1、B5、F5（不处理）、F6 楼梯朝向、F7 斜面翼端山墙、t901 的 2F 天花板与去阁楼、t907 的 2F 外挑柱/托架、t910–t913 的 1F 下层屋顶重做（2026-12-11 用户“没问题，总算对了”）。
- 生产路径（唯一）：
  - 房间顶：`RoomPlan.ceilingPlan`（随 `withCells` 重算）→ `HouseBlockPlanner.addRoomCeilings`；屋顶**没有**阁楼板。
  - 1F 下层屋顶：`LowerPlatformPlanner.plan`（矩形分解 + 薄 L 包裹 + 局部檐 + 檐角）→ `RoofPlan` → `HouseBlockPlanner.addRoofPlan`。
  - 主屋顶：`RoofGenerator.generateRectangular` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`（矩形分解；楼梯朝向按片自身脊线）。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 体块外凸角 − 1F 结构膨胀 2 格 → 柱；角柱两条外边界各一托架，背面贴柱）。
- 测试口径：`com.buildgen.plan.*`/`com.buildgen.csg.*`/`com.buildgen.preview.*` 共 206 个用例，仅 2 个预存在失败（`HouseGeneratorTest.openingsNeverLeaveHollowFrames`、`HouseBlockPlannerWindowAuditTest`，见 BUG 报告 §10 T1/T3）。
- 未结（讨论中，未开工）：主屋顶檐口重构——投影不 +1、檐口后置、与 1F 共用檐代码、檐角、山墙坡檐、两条反方向檐规则、附属坡与主坡重叠格的转向规则；先与挂起 BUG 清单做对照。
- 挂起 BUG：以 `docs/BUG报告-住宅-1F与2F-2026-12-08.md` 的挂起清单为准；本轮只对照，不施工。

## 本批（t915）：角柱/天花板对齐 + 屋顶并檐与反方向檐规则 2

- 改什么：
  - 角柱与天花板随房间当前净格重算（`RoomPlan.withCells`）：裁成 L/T 后角柱/梁跟着现有墙走，不再留在创建矩形上（种子 `-857647304325170318` 探针：全部房间 posts 匹配 `cornerCellsOf(cells)`、梁不在墙带邻接数 0）。投影立方体仍不缩小（§2.4）。
  - 主屋顶并檐判断（修正）：撤回"允许越过任意更低格"的开关；`RoofEaves.addOutside` 只在**跨片**时才允许檐越过另一片更低的面（`surface.owner()` 与邻格 owner 不同且更低，下层进 `underRoofs`），同一片内部的低格一律不越过。上一版开关把同坡内部低格也当可越过，产生了大量叠檐/檐位错误。
  - 规则 2：檐放置时的同格占用检查——`cells` 里同格同高已有反方向檐 → 该格换完整屋面方块（`Role.SOLID` + `palette.roof()`），上方一格放 `minecraft:tripwire`（`attached/disarmed/powered=false`，四向连接 false，不接绊线钩）；`RoofPlan.tripwires` 输出，`HouseBlockPlanner` 以 `roof.line` 放置，并在放置阶段对跨屋顶同格反方向檐做一次同样处理。种子扫描触发：`-3666926356359618212` 8 处、`6284605438433549558` 2 处、`-857647304325170318` 4 处。
  - `GENERATOR_VERSION` 6→8（本批两次改动）。
- 影响面：`RoomPlan`、`RoofEaves`、`RoofPlan`、`RoofGenerator`、`LowerPlatformPlanner`、`HouseBlockPlanner`；断言更新 `RoomPlanTest`、`HouseBlockPlannerTest`（SOLID 例外）。
- 状态：代码完成（待实机确认）
- 结果：
  - 测试：`plan.* + csg.* + preview.*` 全绿，只剩预存在 T1/T3；`HouseBlockPlannerTest` 形状检查允许 `SOLID`（只此一处整块）。
  - 部署：`mods/buildgen-1.0.0.jar` 354,781B，SHA256 `df2eb159…`；备份 t915 首版于 `.bak-t915-20261211-1900`。
  - 未做：规则 1（正上方 1~2 格有反方向檐 → 下方不补）、附属坡转向规则、1F 檐并入全局后置阶段（A3 覆盖删除）。

## 最近收口（一行一条，细节查 git 历史）

- t914 主屋顶投影 = 房间立方体、檐改后置共享阶段（实机确认：轮廓/脊高一致、山墙端正常、檐口完整）。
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