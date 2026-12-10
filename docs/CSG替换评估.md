# CSG 替换评估

> 状态：留档（仅历史评估，非执行计划） · 批次 t685 · 2026-12-03
> 只读评估，不改生产代码；本文件不是待开工计划，S2/S3 未做且不默认推进。
> 文中的版本号、文件行号与测试数是 2026-12-03 评估时快照，不作为当前代码标准。
>
> 决策已完成：S1 已落地（t690/t691）；本文件保留为评估记录，当前以主方案为准。
>
> 口径（历史）：评估时生产入口仍是 `HouseGenerator` 的 B1/B2/B3/D/E 路径；CSG 当时只是 `com.buildgen.csg` 的原型。本文的“替换”指以后把 CSG 接入生产，不是本轮已发生的事。

## 1. 结论先行

- **现在不能全量替换。** CSG 已经有“房间实体盒 → 并集 → 减 air/开洞 → 单遍 `BlockIntent`”的完整闭环，但只覆盖单层/两层主体，缺门图、窗、屋顶、外扩支撑、世界写入和 2F 角柱的完整输入。
- **建议分阶段：当前 S0；第一次替换做 S1（只替换墙/外壳派生）；S2 必须等 S1 的墙归属和开口接口稳定；S3 不建议。**
- **未替换前，旧路径是唯一生产路径。** 任何“影子运行”只能生成对照结果，不能同时把两套 `BlockIntent` 写进世界。

## 2. 当前生产路径分层

### 2.1 计划层

| 层 | 位置 | 当前职责 |
|---|---|---|
| 房间净格 | `mod/src/main/java/com/buildgen/plan/RoomPlan.java:33-41` | `cells` 是净格；`envelopeCells()` 在 `:110-121` 做 4 邻域外扩；`cornerPostCells`（字段 `:40`）由 `:132-146` 的 `cornerCellsOf` 按**创建时的矩形包围盒**算出，`withCells` 在 `:152-155` 故意保留旧柱位；`openRoomIds` 在 `:162-171` 表达无墙共边。 |
| 楼层集合 | `mod/src/main/java/com/buildgen/plan/FloorPlan.java:38-110` | 构造校验净格/外壳在 `allowedFootprint` 内、净格两两不重叠、开敞边双向声明且真的共边（`:74-95`）；`:173-189` 派生 `structural = ∪E`、`floor = ∪R`、`wall = structural - floor`。 |
| 房间事务 | `mod/src/main/java/com/buildgen/plan/RoomCommitter.java:88-96` | 候选净格、外壳、protected、房间最小尺寸/连通/薄 Appendage、旧房被外壳覆盖后的剩余、共享边/入口锚点、提交后围死空腔（`OutlineExtractor`）；接受后追加房间，拒绝返回原 floor 引用。 |
| 外壳投影 | `mod/src/main/java/com/buildgen/plan/ShellBuilder.java:35-212` | 由 floor 派生 `BuildingShell`：`structural`、`floor`、`shaft`、`wall` 的分区；`wall = structural - floor - shaft`（`:58-67`）；每个墙格要有相邻 floor/shaft（`:85-97`）；禁止围死室外空腔（`:110-119`）；入口墙由 anchor 推导（`:121-149`）；`WallInfo` 在 `:161-197` 记录 exterior/roomIds/shared/shaft。 |
| 门下计划 | `mod/src/main/java/com/buildgen/plan/DoorPlan.java:33-45` | 门图 + passage：`doors`、`passages`、`openRooms`、`reachableRoomIds`、`roomDegrees`、`roomTypes`、`entryWallCell`、`shell`；构造器校验一个 ENTRY、ROOM 两端房、passage 两端房/墙/floor、树状连通。 |
| 门图生成 | `mod/src/main/java/com/buildgen/plan/DoorPlanner.java:49-383` | 入口必须开进 `LIVING`（`:127-135`、`:166-167`）；楼梯房是开敞 annex（`:169-197`）；候选墙来自 `WallInfo.roomIds().size()==2`（`:199-217`）；公共 BFS、私房挂公共根、`roomDoors + openRooms == rooms - 1`（`:309-313`）；`CORRIDOR` 端点的门在 `:320-328` 转成 `Passage`。 |
| 楼梯预留 | `mod/src/main/java/com/buildgen/plan/StairReservation.java:26-36` | `kind`、`hostRoomId`、`cells`、`entryDoorEdge`、`upperDoorEdge`、`turnDirection`、`ascent`、`treadCount`；楼梯房与 host 共边开敞，不占 host 净格。 |
| 楼梯几何 | `mod/src/main/java/com/buildgen/plan/StairFlightPlanner.java:48-73`；`mod/src/main/java/com/buildgen/plan/StairFlight.java:21-34` | `StairFlight` 携带 entry/exit landing、`openingCells`、`centerColumn`、踏面、`upperDoorEdge`；直梯 5 踏、旋梯 10 半踏，rise 5。 |
| 上层计划 | `mod/src/main/java/com/buildgen/plan/UpperFloorPlanner.java:76-77` | `allowed = 1F structural ∪ 1 格受支撑外扩`；`:89-94` 走廊从楼梯出口外第一格起；`:167-178` 上层 `structural = 房间 structural ∪ dilate(core)`，`stairCore` 首次出现。 |
| 跨层校验 | `mod/src/main/java/com/buildgen/plan/MultiFloorPlan.java:21-130` | 上层结构只能落在 1F structural 或受支撑外扩（`:51-58`）；上层结构 = 房间 + 楼梯外壳（`:59-67`）；楼梯 core/opening/landing/approach/中柱与 flight 对齐（`:68-89`）；楼板不得盖踏面/洞（`:95-130`）。 |
| 块计划 | `mod/src/main/java/com/buildgen/plan/HouseBlockPlanner.java:59-95`（单层）、`:97-227`（双层） | 依次生成 foundation、floor、walls、posts、support beam/columns、upper floor、stair infill、lower deck、upper walls、stairs、doors、windows、pitched roof。优先级在 `:37-46`：foundation 0、floor 10、wall 20、corner post 21、support 22/23、stair column 25、tread 30、opening 40、roof 50。 |
| 组装/重试 | `mod/src/main/java/com/buildgen/plan/HouseGenerator.java:59-144` | `SITE`、`GENERATOR_VERSION=2`；`assemble` 先选 policy，失败按“去可选房 → 降单层”重试（`:75-94`）；`assembleWithKind` 固定调用顺序（`:122-144`）：GroundFloorPlanner → ShellBuilder → DoorPlanner → StairFlightPlanner → UpperFloorPlanner → ShellBuilder.buildUpper → MultiFloorPlan → HouseBlockPlanner。 |
| 世界位置冲突 | `mod/src/main/java/com/buildgen/plan/BlockIntentCompiler.java:19-50` | 把 local `BlockIntent` 经 `Orientation.toWorld` 映射；同位置同状态去重，不同状态按 priority 高者胜，同 priority 抛 `conflict`；结果按 y/x/z 排序。 |
| 世界写入 | `mod/src/main/java/com/buildgen/world/HousePlacer.java:31-83` | 先解析全部 `BlockSpec`（`:36-43`），再 `level.getChunk` 强制加载并快照旧状态（`:45-49`），`ServerLevel.setBlock(pos,state,3)`（`:54`），异常按快照回滚（`:57-80`）。 |

### 2.2 这套路径的关键约束

- **外壳不是另一套矩形**：`FloorPlan.structuralCells()` 是房间 4 邻域外壳的并集，`wallCells` 是它的补集；开敞边因此天然没有墙格，不需要“先填墙再挖门”。
- **角柱不是外壳派生**：`RoomPlan.cornerPostCells` 是创建时矩形四角外侧的 4 格；被 `RoomCommitter` 咬成 L/T 后仍保留原柱位，`HouseBlockPlanner` 只负责按柱位铺列（`addPostColumns`、`addUpperPostColumns`）。
- **门/窗不是几何减法**：门先由 `DoorPlan` 定墙格、head、owner、exterior，再在 `HouseBlockPlanner` 落门方块；窗由 `addWindows` 按 facade 段、seed、门/柱/楼梯保护区生成。直接“在墙上挖 1×2”只能得到洞，得不到门图、可达性、窗台高度和门的 owner。
- **楼梯/挑空没有统一开口对象**：楼梯用 `StairFlight.openingCells`，上层用 `UpperFloorPlan.stairShaftOpeningCells`，多层校验用 `MultiFloorPlan` 的逐项相等；挑空当前没有生产字段。
- **屋顶独立成层**：`HouseBlockPlanner.addPitchedRoof`（`:348-364`）先铺 `attic.floor`，再用 `RoofSections.partition` 切矩形，逐段生成坡面/檐口/山墙（`:367-473`）；不依赖 CSG 的实体体积。
- **世界写入是独立阶段**：计划层任何失败都在 `BlockIntentCompiler`/`HousePlacer` 之前抛出；`HousePlacer` 只在所有方块解析成功后才开始写。CSG 目前没有这一步。

## 3. CSG 原型分层

### 3.1 类型与职责

| 类型 | 位置 | 职责/现状 |
|---|---|---|
| `CsgBox` | `mod/src/main/java/com/buildgen/csg/CsgBox.java:11-50` | 三轴半开盒，`volume/contains/intersects/translate/expand/toVolume`。 |
| `CsgCell` | `mod/src/main/java/com/buildgen/csg/CsgCell.java:10-23` | 整数块坐标；排序 y→z→x，保证逐层稳定迭代。 |
| `CsgVolume` | `mod/src/main/java/com/buildgen/csg/CsgVolume.java:20-149` | `TreeSet` 体积；`union/subtract/intersection`、`sliceY`、`xzProjection`、`contains/size`；无浮点。 |
| `CsgRoomSolid` | `mod/src/main/java/com/buildgen/csg/CsgRoomSolid.java:28-130` | 固定 `FLOOR_RISE=5`、`CLEAR_HEIGHT=4`（`:29-32`）；矩形房一个 `bounds.expand(1)` 实体盒（`:64-70`）；L/T 房用 `room.envelopeCells().rectangles()` + `RoomPlan.cornerCellsOf(room.cells())`（`:71-80`）；air 用净格矩形（`:83-87`）。 |
| `CsgBuilding` | `mod/src/main/java/com/buildgen/csg/CsgBuilding.java:24-168` | 先并实体、再并 air，最后 `solid = solidUnion - airUnion - openings`（`:50-61`）；`of(FloorPlan)` 只收单层（`:69-76`）；`withOpening` 校验洞在实体、不压 air、不切地板/天花（`:78-116`）；`wallColumns` 把地板/天花之间所有实体格投到 XZ（`:151-159`）。 |
| `CsgBuilding`（t682 分支） | `paihuo/t682-csg-l-t:mod/src/main/java/com/buildgen/csg/CsgBuilding.java:111-137`、`:170-245` | 新增 `ofUpper(UpperFloorPlan)`（`:111`）、`extraSolidBoxes/extraAirBoxes`（`:120-137`）、`withSlabOpening`（`:220`）与 `checkSlabOpening`（`:170`）；楼梯井/挑空允许切楼板或天花，门/窗仍不允许。 |
| `CsgOpening` | `mod/src/main/java/com/buildgen/csg/CsgOpening.java:12-47` | `DOOR/WINDOW/STAIRWELL/VOID`；`door` y+1..y+3（`:30-33`），`window` y+2..y+4（`:36-39`）；只是减法洞，不生成门/窗方块。 |
| `CsgBlockIntents` | `mod/src/main/java/com/buildgen/csg/CsgBlockIntents.java:24-85` | solid/air 各走一遍，`HashSet<LocalPos>` 保证每格一次（`:43-67`）；固定 owner/优先级：air 0、floor/ceiling 10、wall 20（`:25-28`）；`LocalPos.y = cell.y - floorY`（`:78`）。 |
| 测试 | `mod/src/test/java/com/buildgen/csg/CsgPrototypeTest.java:41-329`（6 tests）；`paihuo/t682-csg-l-t:mod/src/test/java/com/buildgen/csg/CsgUpperPrototypeTest.java:51-311`（5 tests） | 单间、双间共享墙、L/T、悬崖、单遍 intents、shell/角柱对齐；t682 补真实 `RoomCommitter` L/T、seed 12 楼梯井、合成挑空、逐层墙列、1F/2F 单遍 intents。 |

### 3.2 原型已有事实（可直接引用）

- t680：`structural=315 / shellFloor=222 / shellWall=93 / cornerPosts=17 / extraPosts=16`；CSG `solid=1056 / air=888 / solidXZ=324 / wallColumns=102`；`shellWall - csgWall = 0`，多出的 9 个墙列是外露角柱格，不是丢墙（`docs/改动记录/README.md` t680 条目）。
- t682：seed 12 的 1F 天花板 69 格、2F 地板 69 格，10 格楼梯洞；1F `csg=102 / expected=102 / missing=0`；2F `csg=70 / expected=73 / missing=3`，缺的 3 格是 `stair_room` 从 1F 带到 2F 的角柱；1F `1944 = solid 1055 + air 889`，2F `900 = solid 580 + air 320`；11 tests 全绿。
- 真实 L/T 输入：seed 0..99 的 B1 普通房没有凹格（只有 `stair_room` 天然凹）；t682 用 `RoomCommitter.tryCommit` 得到 living 10×8 + kitchen 净格 7..11/4..8，kitchen `80 -> 77 cells`，living 61 格/8 个 row 矩形；CSG 单房实体 594、`solidXZ=126`、包围盒 130、凹口 4 格。

## 4. 对照

| 维度 | 生产路径 | CSG 原型 | 结论 |
|---|---|---|---|
| 净格/外壳 | `RoomPlan.envelopeCells()` 4 邻域；`FloorPlan.structural=∪E` | 矩形 `bounds+1`；L/T 用 `envelopeCells().rectangles()` + `cornerCellsOf(cells)` | 矩形一致；L/T 的角柱来源不同，CSG 会按**当前**净格重算，生产按**创建时**矩形保留 |
| 开敞边 | `openRoomIds` 双向校验；`FloorPlan` 拒绝单边/未知/不共边 | 不读 `openRoomIds`；相邻净格的 air 并集自然抹掉墙 | 结果可能相同，但 CSG 没有“声明”语义，无法区分有意开敞与意外相邻 |
| 墙/角柱 | `wall=structural-floor`；`WallInfo` 分 exterior/shared/shaft/roomIds；角柱独立 owner/优先级 | 实体并集天然产生墙带；`wallColumns` 把角柱算进墙列 | CSG 少 `WallInfo`、少房间归属、少 exterior/shared/shaft；`wallColumns` 与生产 `wallCells` 不是同一集合 |
| 门/窗 | `DoorPlan` 门图/可达/树计数；`DoorPlanner` 规则；`addGroundDoors`/`addUpperDoors`/`addWindows` | `CsgOpening.door/window` 只是减法洞，没有门图、owner、门槛/窗台/门扇状态 | CSG 只能表达“洞”，不能表达“门/窗计划” |
| 楼梯井/挑空 | `StairFlight.openingCells`、`UpperFloorPlan.stairShaftOpeningCells`、`MultiFloorPlan` 逐项校验；楼梯踏步/中柱/landing 独立块计划 | t682 `withSlabOpening` 可以切 1F 天花/2F 地板；测试里手工遍历 `openingCells().rectangles()` | 几何减法已够，但缺统一 `OpeningPlan`，且没有踏步/中柱/路线 |
| 上层/2F 外扩 | `UpperFloorPlanner` allowed=1F structural ∪ 1 格 overhang；`UpperSupport` 25% 上限；`MultiFloorPlan` 受支撑检查；`support.post/beam` | `ofUpper` 只按 `upper.structuralCells` 建上层主体；没有 1F/2F 关系、没有外扩支撑 | CSG 的 2F 是“独立楼层”，不是“受支撑的上层” |
| 屋顶/檐口 | `RoofSections.partition` + 坡面/檐口/山墙/阁楼 + 楼梯/半砖显式状态 | 无 | CSG 完全没有屋顶，S2/S3 不能直接替换 |
| BlockIntent/世界 | 多组件各自 owner/优先级，`BlockIntentCompiler` 冲突表，`HousePlacer` 解析/快照/回滚 | `solid`/`air` 两遍，固定 owner/优先级，每格一次；无 orientation、无 `FORWARD_OFFSET`、无世界写入 | CSG 的“单遍”是优点，但当前边界不足以直接接世界 |
| 测试 | 18 套/108 tests（t679 记录），覆盖房间、外壳、门、楼梯、上层、屋顶、窗口审计 | 6 + 5 = 11 tests，只覆盖 CSG 包 | CSG 没有生产回归面，也没有旧/新 parity |

### 4.1 CSG 缺什么

1. **门图/开敞语义**：CSG 没有 `DoorPlan`、`Passage`、`openRoomIds`、entry 约束；`CsgOpening` 不能替代门图。
2. **窗的计划**：没有 facade、段、seed、窗台、门/柱净距；只有 `window(x,z,floorY)`。
3. **2F 角柱完整输入**：`CsgRoomSolid:76` 用 `cornerCellsOf(room.cells())`，不是 `room.cornerPostCells()`；t682 的 3 格缺失就是这一类。
4. **楼梯/挑空统一开口**：t682 需要测试手工把 `openingCells().rectangles()` 变成 `CsgBox`，生产没有“FloorOpening”对象；挑空目前还是测试合成。
5. **上层外扩/支撑**：没有 `UpperSupport`、没有 support post/beam、没有“外扩必须在 1 格内”的硬校验。
6. **屋顶/檐口**：完全没有坡屋顶、阁楼、山墙、檐口。
7. **风格/朝向/世界**：CSG 固定 5 层高、固定材质入参、固定 LocalPos；没有 `StyleProfile`、`Orientation`、`FORWARD_OFFSET`、`HousePlacer`。

### 4.2 生产多什么

- `FloorPlan` 的 protected、房间事务、开敞边双向校验、围死空腔检查。
- `ShellBuilder` 的 `WallInfo`（exterior/shared/shaft/roomIds）、入口墙、上层无入口哨兵。
- `DoorPlan` 的 ENTRY/ROOM/passage 树、可达性、度数、owner/exterior。
- 楼梯的 tread/centerColumn/landing/route；上层的 corridor/bedroom/bathroom/optional；多层交叉校验。
- `UpperSupport` 的 25% 外扩上限、`support.post/beam`、1F-only 柱、下层 deck。
- `RoofSections` 的矩形切分、坡面楼梯显式状态、檐口/山墙/阁楼。
- `BlockIntentCompiler` 的冲突表；`HousePlacer` 的解析前置、快照回滚。

## 5. 替换选项

工作量是当前代码规模下的粗估（1 人日 = 1 个熟悉该代码的工程师一天），不是承诺工期。

| 选项 | 范围 | 工作量 | 风险 | 前置 | 收益 |
|---|---|---|---|---|---|
| **S0 仅原型** | 保留 `com.buildgen.csg`，不接生产 | 0.5–1 人日（只补文档/对照） | 无 | 无 | 保留实验能力；继续验证 L/T/井/挑空；不影响生产 |
| **S1 只替换墙/外壳派生** | 用 CSG 生成每层 `wallColumns`/外角柱，替换 `ShellBuilder` 的 wall 派生与 `HouseBlockPlanner` 的墙列；保留 RoomPlan/FloorPlan/DoorPlan/楼梯/上层/屋顶 | 5–8 人日 | 中：`WallInfo`/owner/exterior/shared 需要适配；角柱与生产 `cornerPostCells` 可能冲突 | CSG 输出带房间归属的墙列；角柱改读 `RoomPlan.cornerPostCells`；S1 parity 通过 | 墙带/共墙/角柱几何集中到一处；减少 `structural-floor` 与墙列两套推导；风险面最小 |
| **S2 每层主体换 CSG** | 用 CSG 生成房间+墙+地板+天花+楼梯井/挑空；保留门/窗/屋顶/上层叠加/世界 | 12–20 人日 | 高：门/窗必须在 CSG 前计划，或把 `DoorPlan`/窗结果转成 `CsgOpening`；楼层归属、`WallInfo`、上层/外扩仍需桥接 | 完成 S1；统一 `OpeningPlan`；门/窗计划前移；2F 角柱通过 | 主体几何一次成型，减少 fill/carve 与集合差；更接近“单遍 intents”目标 |
| **S3 全替换** | 房间+墙+门窗+楼梯+上层+屋顶+外扩+世界+3F | 30+ 人日 | 极高：需重写门图/屋顶/上层/支撑/世界与全部回归 | S1/S2 完成；CSG 具备门图、屋顶、上层、支撑、世界 | 架构统一；但收益远小于风险，不建议 |

### 5.1 推荐

**推荐 S1，但要先保持 S0。**

理由：
- S1 只碰“墙/外壳派生”，不动房间事务、门图、楼梯、上层、屋顶和世界；即使出错，回滚面是墙列而不是整栋房子。
- 当前 CSG 与生产最大的重合点就是“实体盒 → 墙带/角柱”，S1 能直接利用 t680/t682 已验证的 1F/2F 墙列结果。
- S2 的真正阻塞不是“能不能生成实体”，而是“门窗计划必须前移、楼梯/挑空要有统一开口对象、2F 外扩要接支撑”；这些在 S1 之前没有稳定接口。
- S3 需要重写屋顶/门图/上层/世界，和 CSG 原型的现有能力不匹配，风险/收益比最差。

**执行顺序**：S0 保持生产 → 完成第 6 节前置 1–3 → S1 影子对照 → S1 切默认 → 再评估 S2。S1 切换后删除旧墙派生，不保留双路径。

## 6. 前置条件

### 6.1 2F 楼梯间角柱通高

- 现状：`RoomPlan.cornerPostCells`（字段 `mod/src/main/java/com/buildgen/plan/RoomPlan.java:40`，由 `cornerCellsOf` 在 `:132-146` 算出）是计划柱位；`HouseBlockPlanner.addPostColumns`/`addUpperPostColumns`（`mod/src/main/java/com/buildgen/plan/HouseBlockPlanner.java:267-292`）按柱位铺列；`HouseBlockPlanner.twoFloors` 另把 `stair_room` 的柱位并入 2F（`:153-158`）。
- CSG 现状：`CsgRoomSolid.of` 对 L/T 用 `RoomPlan.cornerCellsOf(room.cells())`（`mod/src/main/java/com/buildgen/csg/CsgRoomSolid.java:76`），不是 `room.cornerPostCells()`；被咬过的房间会按新净格重算，计划柱位丢失。t682 的 3 格缺失（2F upper 70/73）就是这一类。
- 要求：CSG 接受 `room.cornerPostCells()`，并能在 1F/2F 把柱列接到本层楼板底/屋顶底；2F 不得把柱放在楼梯洞口/中柱/landing。验收：seed 12 的 `upper missing=0`，且 1F/2F 柱列逐 y 连续。

### 6.2 楼梯/挑空统一开口接口

- 现状：`StairFlight.openingCells`（`mod/src/main/java/com/buildgen/plan/StairFlight.java:21-34`）和 `UpperFloorPlan.stairShaftOpeningCells`（`mod/src/main/java/com/buildgen/plan/UpperFloorPlan.java:24`）是两套字段，`MultiFloorPlan` 逐项比较（`mod/src/main/java/com/buildgen/plan/MultiFloorPlan.java:74-93`）；挑空没有生产字段。
- CSG 现状：t682 测试手工 `for (RectInt run : openingCells().rectangles())` 调 `withSlabOpening`（`paihuo/t682-csg-l-t:mod/src/test/java/com/buildgen/csg/CsgUpperPrototypeTest.java:134-195`），挑空用 seed 12 的 2×2 合成（`:197-230`）。
- 要求：新增 `FloorOpening`（owner、kind=STAIRWELL/VOID、cells、centerColumn、lowerSlab/upperSlab、landing/approach），由计划层产出；CSG 只消费它，不再在测试内逐矩形拼。验收：同一 seed 的楼梯/挑空开口在 1F 天花/2F 地板/CSG 三处逐格一致。

### 6.3 普通房 L/T 输入面

- 现状：B1 seed 0..99 没有普通房凹格，只有 `stair_room` 天然凹；真实 L/T 靠 `RoomCommitter.tryCommit` 的组合（t682：living 10×8 + kitchen 7..11/4..8，80→77）。CSG 测试用手建 `FloorPlan` 或真实 committer 结果（`CsgUpperPrototypeTest:51-132`）。
- 要求：确定“替换后 L/T 的输入”是 `RoomPlan` 还是新 `RoomShape`；CSG 必须读 `RoomPlan.cells()`/`envelopeCells()`/`cornerPostCells()`/`openRoomIds`，不能只看包围盒。验收：至少一个真实 committer 的 L/T 计划 + 一个手建 L/T，CSG 投影与生产 `structural` 相等，凹口不填、角柱不丢。

### 6.4 屋顶/檐口

- 现状：`HouseBlockPlanner.addPitchedRoof`（`:348-364`）+ `addSectionRoof`/`addEaveRows`/`addGableEnds`（`:367-473`）；`RoofSections` 负责矩形切分；阁楼 `attic.floor` 在 `roofY`。
- CSG 现状：无屋顶；S1 不替换屋顶，但要保证 CSG 墙列/柱列与生产屋顶 footprint 一致（`structural ∪ posts`）；S2/S3 才需要 CSG 屋顶。
- 要求：S1 只输出墙列，屋顶继续由 `HouseBlockPlanner` 生成；S2 前把 `RoofSections` 的输入（顶层投影、角柱）统一到 CSG 的 `structural`，并补檐口/山墙/阁楼测试。验收：S1 的 `roof` 仍由旧路径产出且逐格不差；S2 前 CSG 能输出同一 footprint 的屋顶占位（不做外观）。

### 6.5 单遍 BlockIntent 与生产冲突表

- 现状：CSG `CsgBlockIntents` 每格一次（`mod/src/main/java/com/buildgen/csg/CsgBlockIntents.java:43-67`），但 owner/优先级固定为 air/floor/ceiling/wall（`:25-28`），不处理 `FORWARD_OFFSET`、`Orientation`、`StyleProfile`；生产 `BlockIntentCompiler` 用 priority 解决冲突（`mod/src/main/java/com/buildgen/plan/BlockIntentCompiler.java:31-43`），`HousePlacer` 才写世界（`mod/src/main/java/com/buildgen/world/HousePlacer.java:31-83`）。
- 要求：CSG 输出必须带可映射的 owner/priority；同一位置 solid/air 不得重复；在进入 `HousePlacer` 前仍走 `BlockIntentCompiler`；S1 只允许 CSG 贡献 wall/post 意图，floor/ceiling/roof/door/window 仍由旧组件产出。验收：对同一 seed，旧/新 `BlockIntent` 的 `(LocalPos, BlockSpec)` 集合可逐项比较，冲突表为空。

### 6.6 测试与回滚

- 先加 parity harness，再改生产；影子运行只生成计划，不写世界。
- 旧路径保持默认；S1 用构建/配置开关只开一个；parity 全绿后一次切换，删除旧墙派生。
- 任何 parity 失败都按“新路径失败、旧路径继续”处理，不能把两套结果合并写世界。

## 7. 验证计划（替换时）

### 7.1 现有套件

先跑受影响的生产套件（`--rerun-tasks`），不跑全量、不实机：

- `ShellBuilderTest`、`BuildingShellTest`、`HouseBlockPlannerTest`、`HouseBlockPlannerWindowAuditTest`
- `DoorPlannerTest`、`DoorPlanTest`、`PassageTest`
- `HouseGeneratorTest`、`HousePlanTest`
- `UpperShellTest`、`MultiFloorPlanTest`、`StairRouteTest`
- `build -x test`

t679 记录过 18 套/108 tests 作为基线；替换时以实际受影响套件为准。

### 7.2 新增 parity

1. `CsgWallParityTest`：seed 0..99，比较 CSG `wallColumns` 与生产 `shell.wallCells() ∪ 可用角柱格`；允许差异必须逐格列出（角柱/计划外柱），不能只比较数量。
2. `CsgIntentParityTest`：同一 seed 生成旧/新 `BlockIntent`，按 `(LocalPos, BlockSpec)` 规范化比较；输出 missing/extra/state-mismatch 三张表，允许差集必须为空或带白名单。
3. `CsgOpeningParityTest`：seed 12（直梯）与 seed 42（旋梯），比较 `StairFlight.openingCells`、1F 天花/2F 地板 CSG 洞、`centerColumn`；挑空用真实 seed 12 的 2×2。
4. `CsgUpperParityTest`：2F `upper.structural`、`floorCells`、3 个角柱缺失；t682 的 70/73 必须变成 73/73。
5. 属性/边界：空房、单间、相邻房、L/T、开口环、悬崖、跨 chunk；固定 seed + 随机 seed；所有集合迭代顺序固定。

### 7.3 对比与回滚

- 旧/新结果都以计划层 `BlockIntent` 比较，不比较世界状态；世界写入只在最后验收做一次（不在本轮）。
- 用 `--rerun-tasks` 保证不是缓存通过；测试失败必须保留原始差异，不降断言。
- 切换前保留旧路径的回归分支；切换后删除旧派生，避免“新旧两套实现并存”。

## 8. 未验证与边界

- 本文只读评估，**没有改生产代码，没有跑 Gradle/test，没有实机**；t680/t682 的数字来自批次记录与分支测试，不是本轮重跑。
- CSG 的真实 L/T 输入目前依赖 `RoomCommitter` 的手工组合；B1 自然扫描不产普通凹格，这一点在替换前必须由产品口径确认。
- 2F 楼梯角柱通高、统一开口、屋顶/檐口仍是替换的前置；未完成前旧路径是唯一生产路径。