# MC 楼梯方块状态与形状（1.21 / NeoForge 21.1.268）

本文件是后续“檐口凸角/端头能否一律用楼梯、是否删除半砖兜底分支”的裁决依据。  
目标版本：Minecraft 1.21，NeoForge 21.1.268，modid `buildgen`。  
本文件只记录资料与源码事实，不修改代码、不改变当前构建。

---

## 1. 方块状态属性全集

楼梯方块在 1.21 中共有四个状态属性：

| 属性 | 类型 | 取值 | 默认值 | 说明 |
|---|---|---|---|---|
| `facing` | `DirectionProperty` | `north` / `east` / `south` / `west` | `north` | 楼梯高侧（full-block side）朝向，也是楼梯上行方向。玩家放置时通常取玩家水平朝向。 |
| `half` | `EnumProperty<Half>` | `bottom` / `top` | `bottom` | `bottom` 为正立楼梯；`top` 为倒立楼梯（upside-down）。 |
| `waterlogged` | `BooleanProperty` | `true` / `false` | `false` | 是否含水。含水只影响流体逻辑，不改变楼梯几何形状。 |
| `shape` | `EnumProperty<StairsShape>` | `straight` / `inner_left` / `inner_right` / `outer_left` / `outer_right` | `straight` | 楼梯连接形状。默认直楼梯。 |

补充：

- 1.21 的 `StairsShape` 只有上述五种取值，没有独立的“转角变体方块”。
- `facing`、`half`、`shape`、`waterlogged` 是同一个楼梯方块的不同状态，不是五种不同方块。
- 旧版/基岩版资料里出现的 `corner`、`cornerable_stairs`、`weirdo_direction` 等属于历史或基岩版实验字段，不能直接套到 1.21 Java 版。

---

## 2. 五种 `shape` 的几何定义

以下用“2×2 顶层象限”描述。对于正立楼梯，底层半砖始终铺满整个 16×16 足迹；上层半砖只在部分象限保留。  
方向约定：

- `F` = 楼梯 `facing` 方向，即高侧/上行方向。
- 前 = `F` 方向；后 = `F` 的反方向。
- 左 = 从玩家面向 `F` 时的左手方向；右 = 右手方向。

| `shape` | 上层保留 | 上层缺失 | 侧立面特征 |
|---|---|---|---|
| `straight` | 前半（前左 + 前右两格） | 后半（后左 + 后右） | 前面为全高面；左、右、后为阶梯面。 |
| `inner_left` | 前左、前右、后左 | 后右（内角所在格） | 两个全高面（前、左）；两个阶梯面（右、后）。 |
| `inner_right` | 前左、前右、后右 | 后左（内角所在格） | 两个全高面（前、右）；两个阶梯面（左、后）。 |
| `outer_left` | 仅前左 | 前右、后左、后右 | 两个阶梯面（前、左）；两个半砖面（后、右）。 |
| `outer_right` | 仅前右 | 前左、后左、后右 | 两个阶梯面（前、右）；两个半砖面（后、左）。 |

更直观地说：

- **直楼梯**：上半砖覆盖前半，后半为空。看起来像正常的一跑楼梯。
- **内角楼梯**：两个楼梯在“内角”相接，上层保留三个象限，只缺内角一格。因此连接处不是断开，而是形成一个 L 形转角。
- **外角楼梯**：上层只保留外角一格，其余三个象限为空。外角是楼梯向外突出的转角，侧面形成两个阶梯面 + 两个半砖面。

对于倒立楼梯（`half=top`），上述上下关系整体翻转：底层变成上层，缺口位置在下方。`inner_left` / `inner_right` / `outer_left` / `outer_right` 的左右含义仍然相对 `facing` 判定。

---

## 3. `getStairsShape` 判定逻辑（以 1.21 的 `StairBlock` 为准）

### 3.1 判定顺序

`StairBlock#getStairsShape(BlockState state, BlockGetter level, BlockPos pos)` 的核心顺序如下：

1. 读取当前楼梯 `direction = state.getValue(FACING)`。
2. 取前方方块：`front = level.getBlockState(pos.relative(direction))`。
3. 若前方是楼梯，且 `half` 与当前相同：
   - 取前方楼梯朝向 `direction1 = front.getValue(FACING)`。
   - 若 `direction1` 与当前 `direction` 的轴不同（即垂直），且 `canTakeShape(...)` 通过：
     - `direction1 == direction.getCounterClockWise()` → `outer_left`
     - 否则 → `outer_right`
4. 再取后方方块：`behind = level.getBlockState(pos.relative(direction.getOpposite()))`。
5. 若后方是楼梯，且 `half` 与当前相同：
   - 取后方楼梯朝向 `direction2 = behind.getValue(FACING)`。
   - 若 `direction2` 与当前 `direction` 的轴不同（即垂直），且 `canTakeShape(...)` 通过：
     - `direction2 == direction.getCounterClockWise()` → `inner_left`
     - 否则 → `inner_right`
6. 以上都不满足时，返回 `straight`。

因此判定优先级是：**先外角，后内角，最后直楼梯**。  
一个楼梯如果同时满足外角和内角条件，会先返回外角；内角条件不再参与。

### 3.2 相邻楼梯“朝向相同 / 相反 / 垂直”的处理

- **朝向相同**：`direction1` 与 `direction` 轴相同，第 3 步条件失败，不会形成外角。  
- **朝向相反**：例如当前朝南、前方朝北，轴仍然相同（都是 Z 轴），同样不会形成外角或内角。  
- **朝向垂直**：例如当前朝南、前方朝东，轴不同，才可能进入外角/内角判断。  
- **相同朝向但 `half` 不同**：不满足 `half` 相同条件，不会连接，保持直楼梯。

`canTakeShape` 的作用是：检查前方/后方楼梯的“反方向格”是否已经是同朝向同 `half` 的楼梯。如果是，说明两个楼梯其实在同一条直线上继续延伸，不应误判为转角。  
该方法只检查**楼梯**，不检查完整方块、半砖、玻璃等。

### 3.3 完整方块出现在哪一侧时取内角/外角？

这是本文件需要特别纠正的一点：

- **1.21 的 `StairBlock#getStairsShape` 不读取完整方块**。  
- `canTakeShape` 只判断 `blockState` 是否为楼梯、`facing` 是否相同、`half` 是否相同；完整方块会返回“不是同朝向楼梯”，因此探针通过，但完整方块本身不会直接触发 `inner` / `outer`。
- 完整方块的作用只有两个：
  1. 占据相邻格，使那里不可能有楼梯，从而不产生连接。
  2. 出现在 `canTakeShape` 的探针格时，作为非楼梯方块使探针通过，但它不是“因为完整方块在那一侧所以取内角/外角”的代码分支。

Wiki 中“full-block side 相邻另一楼梯时形成外角”的说法是几何叙述，不是 1.21 Java 源码中的分支条件。  
**本版应以源码为准：只有相邻楼梯参与形状判定，完整方块不直接决定 `shape`。**

### 3.4 无法连接时的默认形状

如果前方和后方都不满足“同 `half` + 垂直朝向 + `canTakeShape` 通过”，`getStairsShape` 返回 `straight`。  
所以独立放置、端头无相邻楼梯、相邻完整方块、相邻半砖时，默认形状都是 `straight`。

### 3.5 `isDifferentOrientation` 是什么

在 mappings.dev 的 Yarn 命名里，`canTakeShape` 对应 `isDifferentOrientation`。  
它不是另一个独立方法，而是同一个逻辑的映射名：

- `canTakeShape(...)` = “相邻格不是同朝向、同 `half` 的楼梯”。
- 返回 `true` 表示可以参与转角判定；返回 `false` 表示相邻格是同朝向同 `half` 楼梯，应保持直线。

1.21 Mojang 源码中不存在名为 `isDifferentOrientation` 的方法；这是 Yarn 映射名称，不是本版实际方法名。

---

## 4. 形状何时更新

### 4.1 放置时立即计算

`StairBlock#getStateForPlacement` 在放置时立即调用 `getStairsShape` 计算 `shape`。  
也就是说，新放下的楼梯会根据**当时已经存在的相邻楼梯**决定自己是 `straight`、`inner_*` 还是 `outer_*`。

放置时还会设置：

- `facing`：玩家水平朝向或命令指定朝向。
- `half`：点击顶面/上半侧一般为 `bottom`，点击底面/下半侧一般为 `top`。
- `waterlogged`：所在位置是否为水。
- `shape`：上述计算值。

### 4.2 相邻方块变化时重算

`StairBlock#updateShape` 会在相邻方块变化时被调用。  
在 1.21 中，它主要处理水平方向：

- 若变化方向是水平方向，重新计算 `shape`。
- 若变化方向是垂直方向，不因上方/下方方块变化而改变楼梯形状；但含水楼梯会调度流体更新。

相邻楼梯、完整方块、半砖、推动方块等变化，都可能触发邻居更新，从而让楼梯重新计算形状。  
但“可能触发”不等于“没有更新也会自动重算”。

### 4.3 是否需要“更新方块”（block update）触发

需要区分两件事：

1. **新放置的楼梯自身**：  
   正常放置流程会在 `getStateForPlacement` 中立即算出形状，不需要额外 block update 才拥有正确形状。

2. **已经存在的相邻楼梯**：  
   如果只是直接改写方块状态、而没有触发邻居更新，相邻楼梯不会自动重算。  
   正常玩家放置、`Level#setBlock` 带 `UPDATE_NEIGHBORS` 标志、或模组显式调用刷新逻辑时，才会让邻居重算。

因此：

- **“不更新也能直接放置拐角楼梯”这个说法，只对“新楼梯自身在正常放置流程中立即计算”成立。**
- 对“已经存在的相邻楼梯”不成立：没有邻居更新/显式刷新，旧楼梯可能保持旧形状，转角连接可能不完整。
- 如果通过命令或直接写状态强制指定 `shape=straight`，又不触发更新，那么即使旁边有垂直楼梯，它也会保持直楼梯，直到发生一次更新。

### 4.4 触发条件与例外

**会触发形状重算：**

- 玩家正常放置楼梯。
- 相邻水平方向方块变化，且该变化触发邻居更新。
- 模组显式调用 `updateShape` / 刷新楼梯形状。
- 放置时带 `UPDATE_NEIGHBORS` 类标志。

**不会直接触发形状重算：**

- 只改变垂直方向（上方/下方）方块，且没有水平邻居更新。
- 只改 `waterlogged` 状态：形状不变，但可能调度流体 tick。
- 直接写方块状态但不带邻居更新标志。
- 只改变完整方块的材质/朝向，而不改变其占据关系：通常不触发楼梯形状变化。
- 楼梯与半砖、完整方块之间：不会形成 `inner`/`outer` 连接，形状保持 `straight`。

---

## 5. 与模组相关的结论

### 5.1 当前模组的楼梯使用位置

当前模组中与楼梯形状直接相关的路径：

- `HouseBlockPlanner#roofState`：
  - `SLOPE`、`EAVE`、`VALLEY`、`GABLE_OVERHANG` → `BlockSpec.stair(...)`
  - `RIDGE`、`RIDGE_OVERHANG` → `ridgeEdgeState(...)`
  - `FLAT_COVER` → `BlockSpec.slab(...)`
- `HouseBlockPlanner#ridgeEdgeState`：
  - 当 `ridgeWidth == 1` 或 `facing == null` 时 → `BlockSpec.slab(...)`
  - 否则 → `BlockSpec.stair(...)`
- `RoofGenerator#flatStairFacing`：
  - 四个正交邻居中只有 `outside == 1` 时返回楼梯朝向；
  - 否则返回 `null`，由上层逻辑改用 `FLAT_COVER` 半砖。

### 5.2 檐口/转角处全部用楼梯是否可行

分两种情况：

- **斜屋顶 EAVE / 凸角路径**：可行，而且当前实际上已经基本是“全部用楼梯”。  
  EAVE 单元走 `BlockSpec.stair`，凸角通过 `eaveFacing` 的对角内法向 + `HousePlacer#refreshRoofStairsShapes` 重算，能产生 `outer_left` / `outer_right` / `inner_left` / `inner_right`。

- **平屋顶边缘 / 脊端 / 单列脊**：当前不是全部用楼梯，而是有意使用半砖兜底。  
  `flatStairFacing` 在凸角、端头、单格宽条带返回 `null`，随后使用 `FLAT_COVER` 半砖；`ridgeEdgeState` 在脊宽 1 或 `facing == null` 时也使用半砖。  
  因此“檐口/转角处全部用楼梯”不是当前全局事实，只是斜屋顶 EAVE 部分的事实。

### 5.3 `inner` / `outer` 形状在什么相邻配置下出现

- **`outer_left` / `outer_right`**：
  - 前方（`facing` 方向）存在垂直朝向的楼梯；
  - 且 `half` 相同；
  - 且 `canTakeShape` 通过；
  - 前方楼梯朝向为当前 `facing` 的逆时针方向 → `outer_left`；顺时针 → `outer_right`。

- **`inner_left` / `inner_right`**：
  - 后方（`facing` 反方向）存在垂直朝向的楼梯；
  - 且 `half` 相同；
  - 且 `canTakeShape` 通过；
  - 后方楼梯朝向为当前 `facing` 的逆时针方向 → `inner_left`；顺时针 → `inner_right`。

- **独立端头**：无相邻楼梯，默认 `straight`。

- **完整方块/半砖相邻**：不产生 `inner` / `outer`，默认 `straight`。

### 5.4 哪些配置下形状不理想

1. **两个垂直楼梯相接，只有一个能成为外角**：  
   因为 `getStairsShape` 先判外角、后判内角，两个楼梯可能一个成为 `outer_*`，另一个保持 `straight` 或变成 `inner_*`，视觉上可能出现不对称缺口。

2. **楼梯紧邻半砖或完整方块**：  
   由于 `canTakeShape` 只认楼梯，不会形成转角连接；视觉上可能留下半步台阶或断开的侧边。

3. **单列宽脊 / `facing == null` 的端头**：  
   当前代码使用半砖，不是楼梯。若强行改成楼梯，端头轮廓会改变，可能失去半砖的封闭感。

4. **正立与倒立楼梯相接**：  
   `half` 不同，不连接；形状保持 `straight`。这不是 bug，是当前判定规则。

5. **形状未刷新**：  
   如果通过命令/直接写状态放置，且没有邻居更新或显式刷新，可能出现旧形状残留。

### 5.5 “凸角/端头转半砖”分支是否可以删除

结论：**当前不建议全局删除。**

理由：

- 斜屋顶 EAVE 路径本身已经使用楼梯，`getStairsShape` + 显式刷新能处理凸角/内角。
- 但“半砖兜底”并不只服务于斜屋顶凸角，它还服务于：
  - 平屋顶 `flatStairFacing == null` 的凸角、端头、单格宽条带；
  - `ridgeWidth == 1` 或 `facing == null` 的脊端。
- 这些位置删除半砖后，如果没有等价的“楼梯 + 封闭策略”，会直接暴露缺口或改变端头轮廓。视觉与连接是否可控，不能只靠源码推断，需要预览图和实机测试。

可以安全推进的方向：

- 保留斜屋顶 EAVE 的楼梯路径。
- 先针对 `flatStairFacing == null` 和 `ridgeWidth == 1` 两处，设计“全楼梯 + 端头封闭”的替代方案。
- 替代方案必须有预览图与实机连接测试，再决定是否删除半砖分支。

不能直接做的方向：

- 不能因为“斜屋顶已经全部用楼梯”就把所有半砖兜底一次删掉。
- 不能在没有预览验证的情况下宣称“删除后视觉与连接可控”。

### 5.6 不更新方块是否能直接放置拐角楼梯

- **新楼梯自身**：可以。正常放置流程在 `getStateForPlacement` 中立即计算形状。
- **已有相邻楼梯**：不可以。没有邻居更新或显式刷新时，旧楼梯不会自动重算。
- **强制指定 `shape=straight` 且不更新**：不可以形成拐角连接，会保持直楼梯。

所以答案是：  
**“不更新也能直接放置拐角楼梯”只对“新放置的楼梯自身”成立；要保证完整转角连接，仍然需要邻居更新或模组显式刷新。**

---

## 6. 资料缺口与版本差异

1. **官方文章抓取超时**：  
   `minecraft.net` 的 Block of the Month 文章只取得搜索摘要，未能抓取全文；本文件未把摘要之外的细节当作已证实事实。

2. **Wiki 混有基岩版/历史版本数据**：  
   Wiki 的 `cornerable_stairs`、`corner`、`weirdo_direction` 等字段属于基岩版或旧版实验内容，不能直接用于 1.21 Java 版。  
   本文件以 1.21 `StairBlock` 源码为准。

3. **`isDifferentOrientation` 是映射名**：  
   1.21 Mojang 源码没有该名称；它是 Yarn 对 `canTakeShape` 的命名。不要把它当作独立方法或独立状态。

4. **完整方块是否参与形状判定**：  
   Wiki 的几何叙述提到 full-block side，但 1.21 源码不读取完整方块。  
   本文件按源码结论：完整方块不直接触发 `inner` / `outer`。

5. **未进行游戏内视觉验证**：  
   本文件没有运行游戏内截图或实机放置测试；视觉结论只到“源码可推导”的层级。若后续要删除半砖分支，必须先补预览图与实机连接验证。

6. **NeoForge 21.1.268 与 vanilla 1.21 的差异**：  
   本文件读取的是 NeoForge 21.1.268 源码罐中的 `StairBlock` 逻辑，并与 1.21 Java 版 Wiki/mappings 对照；未发现楼梯形状逻辑上的 NeoForge 特有分支。

---

## 7. 来源 URL 清单

- 本地 NeoForge 21.1.268 源码罐：  
  `mod/build/moddev/artifacts/neoforge-21.1.268-sources.jar`  
  其中读取：
  - `net/minecraft/world/level/block/StairBlock.java`
  - `net/minecraft/world/level/block/state/properties/StairsShape.java`

- Minecraft Wiki（英文 Stairs）：  
  https://minecraft.wiki/w/Stairs

- Minecraft Wiki（中文 台阶）：  
  https://zh.minecraft.wiki/w/台阶

- mappings.dev（1.21 `StairBlock` 映射）：  
  https://mappings.dev/1.21/net/minecraft/world/level/block/StairBlock.html

- Minecraft 官方 Block of the Month: Stairs（搜索摘要，页面抓取超时）：  
  https://www.minecraft.net/en-us/article/block-month-stairs

- 官方中文对应页（搜索摘要，页面抓取超时）：  
  https://www.minecraft.net/zh-hans/article/block-month-stairs

---

## 8. 一句话结论

1.21 楼梯有 `straight`、`inner_left/right`、`outer_left/right` 五种形状，判定只依赖相邻楼梯的 `facing` 与 `half`，不依赖完整方块；新放置的楼梯可立即算出拐角形状，但已有相邻楼梯要完整连接仍需要邻居更新或显式刷新。当前模组斜屋顶 EAVE 已基本全用楼梯，但平屋顶边缘/脊端的半砖兜底不能直接删除，需先做全楼梯端头方案与预览验证。