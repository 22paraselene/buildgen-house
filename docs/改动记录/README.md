# 改动记录

> 状态：现行施工账 · 2026-12-08
> 只保留当前状态、最近收口与未结事项；旧批次细节查 git 历史。
> 屋顶算法以 `docs/屋顶合并-设计方案.md` 为准；2F 平台/吊顶以 `docs/2F平台-BUG报告-2026-12-08.md` 为准；执行落点和测试命令见 `docs/屋顶修复任务指导书-2026-12-05.md`。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，338,976B，SHA256 `9f6d3d403b3a2a792be4289b41b966444cf1371506a9f2160108cecddd3d8edb`（t890）。
- t887：取消 2F 25% 投影上限；`roof.terrace.eave` 高于 lower roof；D1 空面不再落墙。t889 修正为只有 1–2 格宽屋顶基准下移一格并顶替墙格，其他 1F 屋顶回到 `upperY`；B4/C4 方案 2 外一格补墙。t890 把下移屋面的 cells/fills 提到 `ROOF_PRIORITY+3`，顶掉同一格的横木/墙。未提交。
- 2F 的 1F 露天平台只有一条生产路径：`LowerPlatformPlanner.plan`（`W1/W2/O`）→ `PlatformPlan` → `HouseBlockPlanner.twoFloors`。
- 房间顶只有一条生产路径：`RoomPlan` 创建时生成 `RoomCeilingPlan` → `HouseBlockPlanner.addRoomCeilings`；外圈横木、内圈倒置楼梯、内部上半砖，楼梯井按 `stairOpen` 扣除。
- 屋顶只有一条生产路径：`RoofGenerator.generateRectangular` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`；旧 `lowerRectPlan`/`BuildingDomains`/旧测试已删除。
- 房间投影用创建时 `envelope`（`RoomPlan.envelopeBounds()`），不用切角后的净空格反推。
- 实机：t885 用户 2026-12-08 21:18 确认当前检查项全部正确；未覆盖单层房屋、2F 房间自身顶部、楼梯间顶部的 cap。
- 已提交：`c85d2d8 t886`；t887 未提交。`push origin/main` 失败（github.com:443 连接被重置/超时），待网络恢复后重推。

## 最近收口

- t886 平台窄残差/侧墙/限高/侧靠山墙：`LowerPlatformPlanner.roof` 用 `mergedRectangles(remainder, true)` 保留单格矩形，1F 单格突出不再整列无屋顶；`shed` 侧墙从 `baseY` 起补；`narrow/shed/gable` 用未截断 `raw` 判定 `FLAT_COVER`，只有越限列换半砖；`RoofGenerator` 的 2 格 `contactEnd` 附属片不再把檐口列当山墙，`perpendicular<=2` 改 lean；新增 B3/D1 断言。
- t885 吊顶角楼梯按贴边判定：内圈只看贴 `innerBounds` 的哪条边，角格同时贴 x/z 时固定 x 边；部署 340,759B，测试 31/31。
- t884 子房间咬入母房间：房间按面积升序 + `ceilingSeen` 先到先得；1F 角柱不再扣 `floorCells`，只扣门列；吊顶楼梯本地朝向写世界时 `.getOpposite()`。
- t883 房间顶创建期化：新增 `RoomCeilingPlan`，`RoomPlan` 保存 `ceilingPlan`，`withCells` 不丢；`HouseBlockPlanner` 只写 plan。
- t876 投影改创建时矩形：`RoomPlan.envelope`，`envelopeBounds()`；平台/屋顶/楼梯包络不再用 `bounds()`。
- t855 屋顶九步收口：山墙翼移一格、片端山墙、相对翼内部端；顶层 `RoofGeneratorTest` 20 条为回归基线。

## 未结与边界

- 单层房屋 cap、2F 房间顶、楼梯间顶未做；当前只补 1F 房间的顶。
- BUG 报告里 A3/A4 等未单独复测项保留为跟踪项，不因为当前实机通过就标“已修”。
- 不再保留 `BuildingDomains`、`lowerRectPlan`、`outdoorArea/terrace/balcony` 等旧路径；不要再加回退开关或第二套实现。
- 露天平台/屋顶的坐标问题必须先拿到种子和坐标，按 `PlatformPlan`/`RoofPlan` 列检查，不按截图猜。

## 验证命令

```bash
cd mod
set JAVA_HOME=C:\Program Files\Java\jdk-21
gradlew.bat test --offline --no-daemon --tests com.buildgen.plan.HouseBlockPlannerTest --tests com.buildgen.plan.LowerPlatformPlannerTest --tests com.buildgen.plan.RoomPlanTest --tests com.buildgen.preview.PlanPreviewTest
gradlew.bat build -x test --offline --no-daemon
```

预览：`mod/build/preview/seed-0/`、`seed-3/`、`seed-12/`、`seed--8678329067310088068/`、`seed--3666926356359618212/`、`seed-6284605438433549558/`、`seed--857647304325170318/`、`seed-4665667935005930965/`；`PlanPreviewTest` 生成 72 张。预览只定位，不作为验收。
