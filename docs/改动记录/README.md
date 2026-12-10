# 改动记录

> 状态：现行施工账 · 2026-12-10
> 只保留当前状态、最近收口与未结事项；旧批次细节查 git 历史。
> 屋顶算法以 `docs/屋顶合并-设计方案.md` 为准；2F 平台/吊顶/外挑支撑以 `docs/2F平台-BUG报告-2026-12-08.md` 为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，343,808B，SHA256 `c06cec3a…`（t907）；jar 回滚备份在 `mod/build/backups/`。
- 已实机确认（2026-12-09～10）：E1、B2/C2、D1、B5、F5（不处理）、F6 楼梯朝向、F7 斜面翼端山墙、t901 的 2F 天花板与去阁楼、t907 的 2F 外挑柱/托架。
- 生产路径（唯一）：
  - 房间顶：`RoomPlan.ceilingPlan` → `HouseBlockPlanner.addRoomCeilings`（1F/2F 同一套：外圈横木、内圈倒置楼梯、内部上半砖，井口扣除）；屋顶**没有**阁楼板。
  - 屋顶：`RoofGenerator.generateRectangular` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`（矩形分解；楼梯朝向按片自身脊线）。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 体块外凸角 − 1F 结构膨胀 2 格 → 柱；角柱两条外边界各一托架，背面贴柱）。
- 测试口径：HouseBlockPlannerTest 29/29、MultiFloorPlanTest 5/5、LowerPlatformPlannerTest 11/11、RoofGeneratorTest 22/22、PlanPreviewTest 1/1；预存在失败 `HouseGeneratorTest.openingsNeverLeaveHollowFrames`、`HouseBlockPlannerWindowAuditTest`（见 BUG 报告 §10 T1/T3）。

## 最近收口（一行一条，细节查 git 历史）

- t893 下移屋面列的天花板横木（E1）；t894 1F 独立屋顶山墙（B2/C2）。
- t899 屋顶楼梯朝向按自身片几何（F6）。
- t900 斜面附属翼端山墙只填自由端墙平面（F7）。
- t901 2F 天花板同步到 1F 机制、删除屋顶阁楼板。
- t907 2F 外挑支撑重写：体块外凸角 + 1F 膨胀 2 格 + 角柱托架（背面贴柱）。

## 未结与边界

- 挂起项见 `docs/2F平台-BUG报告-2026-12-08.md` §10（A3、B4/C4、C3、F1–F4、C10 与预存在测试失败）；修 F 类前需要种子/F3 坐标。
- 已撤销且不恢复：内腔放空气、同格同 y 反向替换、投影差/条带/深度版支撑。
- F5 用户裁定属已修复范围，不再改。

## 验证命令

- `mod/gradlew.bat test --tests "com.buildgen.plan.HouseBlockPlannerTest"`（其余受影响套件同名替换）。
- `mod/gradlew.bat build -x test`（出 jar；部署前先备份 `mods/` 现有 jar）。
