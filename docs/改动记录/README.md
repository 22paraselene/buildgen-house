# 改动记录

> 状态：现行施工账 · 2026-12-10
> 只保留当前状态、最近收口与未结事项；旧批次细节查 git 历史。
> 房间/屋顶方案以 `设计/住宅详细施工流程方案.md`（v3）与 `docs/屋顶合并-设计方案.md` 为准；2F 平台/吊顶/外挑支撑问题以 `docs/2F平台-BUG报告-2026-12-08.md` 为准。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，345,728B，SHA256 `d8870a27…`（t909）；回滚备份 `mods/buildgen-1.0.0.jar.bak-t909-20261210-1629`。
- 已实机确认（2026-12-09～10）：E1、B2/C2、D1、B5、F5（不处理）、F6 楼梯朝向、F7 斜面翼端山墙、t901 的 2F 天花板与去阁楼、t907 的 2F 外挑柱/托架。
- 生产路径（唯一）：
  - 房间顶：`RoomPlan.ceilingPlan` → `HouseBlockPlanner.addRoomCeilings`（1F/2F 同一套：外圈横木、内圈倒置楼梯、内部上半砖，井口扣除）；屋顶**没有**阁楼板。
  - 屋顶：`RoofGenerator.generateRectangular` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`（矩形分解；楼梯朝向按片自身脊线）。
  - 2F 外挑支撑：`OverhangSupport.plan`（2F 体块外凸角 − 1F 结构膨胀 2 格 → 柱；角柱两条外边界各一托架，背面贴柱）。
- 测试口径：HouseBlockPlannerTest 29/29、MultiFloorPlanTest 5/5、LowerPlatformPlannerTest 11/11、RoofGeneratorTest 22/22、PlanPreviewTest 1/1；预存在失败 `HouseGeneratorTest.openingsNeverLeaveHollowFrames`、`HouseBlockPlannerWindowAuditTest`（见 BUG 报告 §10 T1/T3）。

## 本批（t909）：整体调整——窗、门位、楼梯/房间、25% 偏斜、2F 独立放置

- 已改（代码）：
  - 窗：`HouseBlockPlanner.addWindows` 每段外墙 30%→75%；山墙窗概率 55%→25% 跳过（75%），且只在外露山墙生成（跳过 contact 端、跳过外侧被其他屋面覆盖的端），屋顶结构不变。
  - 入户门：`GroundFloorPlanner.entranceFor` 在北墙合法区间按种子随机取位（离墙角各 ≥2 格）；门洞/门廊周边 1 格禁止新房间。
  - 楼梯/房间：楼梯侧向按种子洗牌；房间候选从随机前 3 名起试、宿主顺序轮转；25% 偏斜（1F 偏斜侧不拼房、楼梯间也不放；`GroundFloorPlan` 增 `skewSide`）。
  - 1F 走廊格落账：`GroundFloorPlan.corridorCells`（`extendLivingWithCorridor` 产出）；`layoutLegal` 对声明为 open 的房间对不再按“墙冲突”拒绝。
  - 2F 按设计重写：客厅/楼梯间/走廊 1:1 复制 1F（楼梯井同格、楼板开洞接出口）；其他房间用 1F 规则自由生成，**不受 1F 投影限制**；`MultiFloorPlan` 删除“上层必须在 1F 投影内”；支撑仍由 `OverhangSupport` 在 2F 生成时追加（非放置约束）。
  - 2F 门：`HouseBlockPlanner.addUpperDoors` 把复制的 upper_living 视作公共区；`StairRouteValidator`（仅测试用）接受 living 作为上层公共区。
  - CSG 对照工具 `CsgShellPlan.of` 补入房间角柱 extra solid（仅对照入口，非生产墙源）。
  - `GENERATOR_VERSION` 2→3。
- 影响面：GroundFloorPlanner/Plan、UpperFloorPlanner、MultiFloorPlan、HouseBlockPlanner、RoofGenerator 与相关测试；所有种子布局变化（同种子可复现）。
- 状态：已完成（实机确认，2026-12-10 用户“确认没问题”）
- 结果：
  - 测试：`com.buildgen.plan.*` 1m22s，全绿，只剩预存在 `HouseGeneratorTest.openingsNeverLeaveHollowFrames`（T1）与 `HouseBlockPlannerWindowAuditTest`（T3）。
  - 性能：地面规划 60–270ms；2F 规划约 0.1–1.2s（候选只在结构邻域内枚举，不再扫全 site）。
  - 28 种子探针：14 个两层种子全部生成成功；2F 外露 47–167 格，支撑柱 1–9 根；1F 14 个。
  - 预览：seed-12 与 seed--8678329067310088068 已目视，2F 外挑与角柱可见，屋面完整。
  - 实机：用户确认 t909 无问题。

## 最近收口（一行一条，细节查 git 历史）

- t893 下移屋面列的天花板横木（E1）；t894 1F 独立屋顶山墙（B2/C2）。
- t899 屋顶楼梯朝向按自身片几何（F6）。
- t900 斜面附属翼端山墙只填自由端墙平面（F7）。
- t901 2F 天花板同步到 1F 机制、删除屋顶阁楼板。
- t907 2F 外挑支撑重写：体块外凸角 + 1F 膨胀 2 格 + 角柱托架（背面贴柱）。
- t909 窗/门位/楼梯/25% 偏斜 + 2F 改为 1:1 复制与自由放置（实机确认）。

## 未结与边界

- 挂起项见 `docs/2F平台-BUG报告-2026-12-08.md` §10（A3、B4/C4、C3、F1–F4、C10 与预存在测试失败）；修 F 类前需要种子/F3 坐标。
- 已撤销且不恢复：内腔放空气、同格同 y 反向替换、投影差/条带/深度版支撑。
- F5 用户裁定属已修复范围，不再改。

## 验证命令

- `mod/gradlew.bat test --tests "com.buildgen.plan.HouseBlockPlannerTest"`（其余受影响套件同名替换）。
- `mod/gradlew.bat build -x test`（出 jar；部署前先备份 `mods/` 现有 jar）。
