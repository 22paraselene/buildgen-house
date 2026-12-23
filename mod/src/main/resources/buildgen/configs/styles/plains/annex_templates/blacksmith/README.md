# 铁匠棚屋模板（`annex_templates/blacksmith/`）

> 状态：现行摘要 · 2026-12-22。目录归属见 `docs/配置路径树规划.md`，字段契约以 `docs/配置指南-风格包与建筑.md` 与 `AGENTS.md` 为准；改 Java 前先读 `docs/代码底座与复用清单.md`。

本目录只放**铁匠棚屋专用模板**：`anvil`、`forging_furnace`、`smelting_furnace`、`smithing_table`。它们由 `styles/plains/pack.json` 的独立清单 **`shackFurniture`** 以 `blacksmith/<id>` 相对路径登记，经 `StylePack.shackFurnitureTemplates()` 按 JSON 内 id 读取；不进入 `furniture` 清单，也不在普通 `furnitureTemplates()` 中。普通房间家具在 `../../furniture/`，普通柜子在 `../../cabinets/`；三套目录与三个 accessor 分开，`RoomTemplatePlanner` 不会把棚屋模板当普通家具/柜子放置。其他 `annex_templates/<annexType>/` 当前仅为预留目录。

## 共同规则

- 均为 `kind: "furniture"`、`placement: {"type": "shack"}`，由 `HouseComponents` 的 `shack` 组件在 `AFTER_OPENINGS` 统一规划：`doors → shack（含此处四件棚屋家具）→ windows → attic_ladder → dormer → living_atrium → exterior_wall_light → terrace_railing_light → ceiling_light → cabinets → room furniture`；`AFTER_FURNITURE` 仅保证 `wall_light` 最后。
- **墙面基准**：底行对应 `FLOOR+1`（world `floorY+1`）；不使用额外基准字段。棚屋本身的地面/四角原木柱/低檐/主棚顶现由正式 `../../room_structures/annexes/shack.json` 经主 `RoomStructureRenderer.renderFloor(FloorPlan)` 渲染：`AnnexPlanner` 产出正式 `RoomPlan(RoomType.SHACK)` 放入 `ground.floor().annexes()`，主循环按 FLOOR/POSTS/EAVE_LIP/ROOF_MAIN region 输出；`components/shack_corner_posts.json` 仅保留历史配置，不再被结构路径读取；本目录只描述棚屋家具。
- 模板不能出现在普通 `furniture` 清单；`ConfigLoader` 严格校验目录与 placement：`furniture/` 中出现 `placement:"shack"`、或 `shackFurniture` 清单中出现非 `shack` 模板、或 id 与普通家具/柜子重复，加载期直接 `ConfigException`。
- 模板可省略 `windowPolicy`（默认 `allow`）；该属性对棚屋家具无实际作用。棚屋先于窗落位，`WindowPlanner.componentRing` 收录共享世界中既有 `component.*` 的 Chebyshev-1 邻域，因此棚屋屋顶、柱和家具参与后续墙窗避让。

## 四件模板

| id | 文件/形状 | 基准与关键内容 |
|---|---|---|
| `anvil` | `anvil.json`；旧式 `sections` 用户手改版（去尾 `~`），4×3×1 | 底行 FLOOR+1；`A=ANVIL`、`W`/`s` 由当前材料槽/状态解析；以磁盘文件为准 |
| `forging_furnace` | `forging_furnace.json`；旧式 `sections`（root 改写版），4×4×3 | 底行 FLOOR+1；深板岩/楼梯/高炉/岩浆配置按磁盘文件与材料槽；保持两行净空；以磁盘文件为准 |
| `smelting_furnace` | `smelting_furnace.json`；**旧式 `sections`，无 `view:"wall"`**，用户手改版 | 底行 FLOOR+1；按用户当前磁盘 `sections` offsets 1,2,3,7、`V=magma_block`（无 `properties`）；+40 优先级仍可顶穿棚屋屋顶并在高层继续向上；以磁盘文件为准 |
| `smithing_table` | `smithing_table.json`；旧式 `sections` 用户手改版，2×1×1 | 底行 FLOOR+1；`G`/`S` 槽 token；以磁盘文件为准 |

## 放置与几何

- `ShackFurniturePacker` 在 `shack` 矩形内自动放四件；两件大炉（`forging_furnace`/`smelting_furnace`）必须每列背靠真实 `wallCells` 或棚屋矩形边界外（虚拟墙线），无室内自由回退；四件互不占净空，正面 `~` 保留两格深度并计入 `reservedDepth=depth+2`；内部可走地面须单一 4 邻连通且各开放边有可走格。`smelting_furnace` 排最高（+40，高于棚顶 +20 与普通家具 +30），是唯一可覆盖棚屋屋顶的家具；棚顶不覆盖主屋 roof/ceiling/corner/chimney。棚屋结构由 `AnnexPlanner` 预演选址（专用 `ShackFurniturePacker`）产出的 `RoomPlan(RoomType.SHACK)` 进入 `FloorPlan.annexes()`，再经 `RoomStructureRenderer.renderFloor(FloorPlan)` 主路径按 `../../room_structures/annexes/shack.json` 输出；`ShackComponent` 只保留常量/家具渲染，注册的 `ShackFurnitureComponent` 仅在 doors 后、windows 前输出已提交棚屋的家具。详见 `AGENTS.md` 铁匠棚屋条、`ShackBlacksmithTest` 与 `ShackRoomStructurePathTest`。
