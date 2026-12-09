# 改动记录

> 状态：现行施工账 · 2026-12-08
> 只保留当前状态、最近收口与未结事项；旧批次细节查 git 历史。
> 屋顶算法以 `docs/屋顶合并-设计方案.md` 为准；2F 平台/吊顶以 `docs/2F平台-BUG报告-2026-12-08.md` 为准；执行落点和测试命令见 `docs/屋顶修复任务指导书-2026-12-05.md`。

## 当前状态

- 当前部署：`mods/buildgen-1.0.0.jar`，339,593B，SHA256 `b0cf0b0280df423a5a4782fb1c86865c4d4beb5ba44698eb80b73d9cfae214fa`（t894）；源码树已还原为 t894 屋面算法（`LowerPlatformPlanner` 按备份 jar 反编译恢复），t895 距离场代码已删除，用户 2026-12-09 指出 t895 设计错误。
- 实机：t894 的 B2/C2 山墙用户 2026-12-09 01:11 确认修复；E1（t893）用户 2026-12-09 01:11 确认修复；t895 屋面场被用户否决（按旧讨论候选实现，不符合现行设计）。
- F1–F4（片端面越界/碎片不合并/反坡/楼梯朝向碎）曾判为 lower roof 按碎片矩形独立生成，t895 距离场方案被用户否决（实机“设计不对”）并已回退；现行仍是 t894 的矩形分解（`docs/屋顶合并-设计方案.md` §8.5），F1–F4 在 t894 路上的具体列待用户逐条给种子/坐标。
- t892 的下移列删除是空操作：列键用 plan z、删除判据用 `intent.pos().forward()`（=z+4），两侧永远错开 `FORWARD_OFFSET`，实测 10 个 2F 种子删除数恒为 0；t893 已修，见下节。
- t887：取消 2F 25% 投影上限；`roof.terrace.eave` 高于 lower roof；D1 空面不再落墙。t889 修正为只有 1–2 格宽屋顶基准下移一格并顶替墙格，其他 1F 屋顶回到 `upperY`；B4/C4 方案 2 外一格补墙。t890 把下移屋面的 cells/fills 提到 `ROOF_PRIORITY+3`，顶掉同一格的横木/墙。未提交。
- 2F 的 1F 露天平台只有一条生产路径：`LowerPlatformPlanner.plan`（`W1/W2/O`）→ `PlatformPlan` → `HouseBlockPlanner.twoFloors`。
- 房间顶只有一条生产路径：`RoomPlan` 创建时生成 `RoomCeilingPlan` → `HouseBlockPlanner.addRoomCeilings`；外圈横木、内圈倒置楼梯、内部上半砖，楼梯井按 `stairOpen` 扣除。
- 屋顶只有一条生产路径：`RoofGenerator.generateRectangular` → `RoofPlan` → `HouseBlockPlanner.addRoofPlan`；旧 `lowerRectPlan`/`BuildingDomains`/旧测试已删除。
- 房间投影用创建时 `envelope`（`RoomPlan.envelopeBounds()`），不用切角后的净空格反推。
- 实机：t885 用户 2026-12-08 21:18 确认当前检查项全部正确；未覆盖单层房屋、2F 房间自身顶部、楼梯间顶部的 cap。
- 已提交：`c85d2d8 t886`；t887 未提交。`push origin/main` 失败（github.com:443 连接被重置/超时），待网络恢复后重推。

## 2026-12-09 · E1 下移屋面列的天花板横木（t893）

- 要改什么：
  - `HouseBlockPlanner.twoFloors`：`descendingRoof` 的列键改用 `key(right, forward)`（与 `removeIf` 同坐标系；原键用 plan z，永远错开 `FORWARD_OFFSET`，t892 实际删 0 格）。
  - 收集条件由 `cell.y() < upperY` 放宽到 `cell.y() <= upperY`，删除条件改为"`ceiling.*` 的 local Y 严格高于该列最低屋面格"，去掉 `low - 1`（原式会删屋面下方的天花板，反而打洞）。
  - 下移屋面的重写优先级循环由跳过 `cell.y() >= upperY` 改为跳过 `> upperY`，让屋面在 `upperY` 这一行也以 `ROOF_PRIORITY+3` 顶掉同格横木/倒置楼梯。
- 影响面：`com.buildgen.plan.HouseBlockPlannerTest`、`LowerPlatformPlannerTest`、`PlanPreviewTest`；新增回归断言覆盖种子 6284/-857/466 与 4/-3666。
- 状态：已完成
- 结果：`HouseBlockPlanner.java` 两处已改（列键/收集条件/删除判据、重写循环跳过条件）；新增回归 `HouseBlockPlannerTest.noCeilingFrameSurvivesAtOrAboveTheLowerRoofSurface`，种子 4、-3666…、6284…、-857…、466…，同时断言"屋面落在 ceiling 行"（至少一列）与"下移后残留 ceiling"两类。受影响套件：HouseBlockPlannerTest 29/29、LowerPlatformPlannerTest 8/8、RoomPlanTest 1/1、PlanPreviewTest 1/1 通过；`build -x test --offline` 成功。
- 未修：窄片 gable 填底行与天花板横木同格（seed4 列 (-11,10) 等），天花板胜出，属混料，未纳入本批。
- 预存在失败：`HouseGeneratorTest.openingsNeverLeaveHollowFrames`（seed4 `door.upper_bathroom` 需实心门槛 `LocalPos[right=2, y=5, forward=4]`，该格是 `ceiling.beam`）；把本批两处回滚到 t892 后同点同报错，与本批无关，未修。
- 实机验证：待用户部署后确认 E1 是否收口；本轮无用户种子/坐标，截图未目视。

## 2026-12-09 · B2/C2 1F 独立屋顶山墙（t894）

- 要改什么：
  - `LowerPlatformPlanner.addGablePlane`：山墙平面改取长轴（`alongX` 时平面固定 z），格沿用 `RoofGenerator.gableFills` 的 `{low+1}` / `{low+1, high-2}` 约定；列由 `alongX ? plane : p` 组出。原实现取短轴又按长轴组列，平面被转置成"固定 z、逐 z 上色"的横条。
  - `LowerPlatformPlanner.addGablePlane`：顶高改成本片自身斜面解析 `floor(halfSpan - |p - ridgeLine|)`，不再读共享 `cells`（重叠片先写入会让同一平面顶高恒等）。
  - `HouseBlockPlanner.twoFloors`：lower-roof 山墙填块由"只放 `max(fromY, upperY-1) .. upperY-1` 一行"改为 `fromY .. toY` 全高；`upperY` 以上用 `WALL_PRIORITY`，让门洞仍压过山墙。
- 影响面：`LowerPlatformPlannerTest`（新增 `gableFacesRiseInTrianglesInsteadOfFlatBands`）、`HouseBlockPlannerTest`、`HouseGeneratorTest`、`PlanPreviewTest`。
- 状态：已完成（待实机）
- 结果：根因是山墙的"算 rise 的轴"与"铺 fill 的轴"错配——仪器化实测基线每个山墙平面 `tops=69..69` 为单行，即只在 `upperY`（2F 楼板行）铺一条，被楼板吃掉；修复后同一平面 `tops=69..72` 为三角。第二处缺陷在消费端：`twoFloors` 只发射 `upperY-1` 一行，所以只改生成端看不到效果。装配后实测 seed3 山墙块 83 格、seed12 31 格落地（各 1 列 `y=69` 被 `corner.post.ceiling` p=60 顶替）。受影响套件：LowerPlatformPlannerTest 9/9、HouseBlockPlannerTest 29/29、PlanPreviewTest 1/1 通过；HouseGeneratorTest 仍 1 条预存在失败（与 t893 基线同点同报错）；`build -x test --offline` 成功并部署 t894。预览图未目视。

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

## 2026-12-09 · 还原 t894 屋面算法（恢复，无算法改动）
- 要改什么：
  - `LowerPlatformPlanner`：把 t895 的 BFS 距离场（`skirtPlane`/`wallFills`）换回 t894 的矩形分解（`roof` + `narrow`/`shed`/`gable`/`addGablePlane`/`putGableTop`/`bestWallEdge`/`fullWallEdge`/`fromLow`，`cells.putIfAbsent`、`mergedRectangles(remainder,true)`、`expand(rect)-w2-reservedEave`、`pieceBase = narrowRoof ? baseY-1 : baseY`）。
  - 依据：t894 部署 jar 反编译，反编译源 `mod/build/tmp/decomp/src894/`；备份 jar `mod/build/tmp/buildgen-1.0.0.t894-backup.jar`（SHA256 b0cf0b02…）。
  - 未改：`plan()` 的露台/门/檐口台阶/栏杆选择；`HouseBlockPlanner` 的 t893/t894 修复；平顶盖线（tripwire，priority 0，仅空气格，用户 m01634 规则 1）。
- 影响面：`LowerPlatformPlannerTest` 断言改写为 §8.5 语义（EAVE/SLOPE/RIDGE/FLAT_COVER 的 role↔高度、gable fills 跟随表面）、`HouseBlockPlannerTest`、`HouseGeneratorTest`、`PlanPreviewTest`。
- 状态：已完成（2026-12-09 03:48 用户决定算法由其本人设计，t894 作为现状保留）
- 结果：受影响套件 HouseBlockPlannerTest 29/29、LowerPlatformPlannerTest 11/11、RoofGeneratorTest 21/21 通过；HouseGeneratorTest 11 项 1 条预存在失败 `openingsNeverLeaveHollowFrames`（door.upper_bathroom 门槛格是 ceiling.beam，与本次无关）；`build -x test` 成功；预览 8 个种子 72 张已生成，seed-12/6284/3 的 roof-iso 已目视（seed-3 仍可见多片交错山墙，= t894 原型行为）。部署 jar 未动，仍是 t894。
- 未结：t895 场模型源码无单独备份（工作树已被还原覆盖）；F1–F4 的四条现象需在 t894 路上按具体种子/坐标逐条修，不再整段重写。

## 2026-12-09 · 种子 4285796574368714247 取证与文档记录（t896，无代码改动）
- 要改什么：
  - `docs/2F平台-BUG报告-2026-12-08.md`：§1 表 B5/C10/F5/F6 状态更新；§7.7/§7.8 两节（t895 已回退 WIP 细节）删除，只留"已回退方案的反证要点"三条约束；新增 §9.1 取证结果（三角分解、fills 列、门列 y=69 intents、F5 冲突格）。
  - 不改生产代码、不改 `docs/屋顶合并-设计方案.md` §8.5。
- 影响面：文档批次，不跑 Gradle/test。
- 状态：已完成
- 结果：无测试（纯文档）。B5 根因已定：附属屋顶 = `shed`(5×7，fullWall=north) + 两条 `narrow`（2×7、1×3），`narrow` 不产 `gableFills`、`shed` 只在两端补 fill；C10 候选为门列 `ceiling.trim`（oak_stairs half=top），待用户坐标；F5 冲突格证据为 `floor.upper p=10` vs `ceiling.trim p=52`。
- 未结：B5 修法（narrow 是否补山墙、shed 中段补 fill）、C10/F6 待实机坐标；"屋檐保留/删除"设计级问题见 BUG §7.9，由用户想算法。
