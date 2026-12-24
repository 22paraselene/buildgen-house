# 铁匠棚屋模板（`annex_templates/blacksmith/`）

> 状态：现行摘要。目录与字段见 `docs/配置路径树规划.md` 和 `docs/配置指南-风格包与建筑.md` 第 3.8、7.3 节。

本目录只放**铁匠棚屋专用模板**：`anvil`、`forging_furnace`、`smelting_furnace`、`smithing_table`。它们由 `styles/plains/pack.json` 的独立清单 **`shackFurniture`** 以 `blacksmith/<id>` 相对路径登记，经 `StylePack.shackFurnitureTemplates()` 按 JSON 内 id 读取；不进入 `furniture` 清单，也不在普通 `furnitureTemplates()` 中。普通房间家具在 `../../furniture/`，普通柜子在 `../../cabinets/`；三套目录与三个 accessor 分开，`RoomTemplatePlanner` 不会把棚屋模板当普通家具/柜子放置。其他 `annex_templates/<annexType>/` 当前仅为预留目录。

## 共同规则

- 家具声明 `kind:"furniture"`、`placement.type:"shack"`。`AnnexPlanner` 预演并选址，`ShackFurnitureComponent` 在门后、窗前仅渲染已提交的家具。
- 底行贴 `FLOOR+1`。棚屋结构属于 `FloorPlan.annexes()`，地面、柱、檐和棚顶由 `RoomStructureRenderer.renderFloor` 按 `../../room_structures/annexes/shack.json` 的区域生成。
- 模板不能出现在普通 `furniture` 清单；`ConfigLoader` 严格校验目录与 placement：`furniture/` 中出现 `placement:"shack"`、或 `shackFurniture` 清单中出现非 `shack` 模板、或 id 与普通家具/柜子重复，加载期直接 `ConfigException`。
- 棚屋家具不根据后置窗口选位。一层窗避开棚屋结构和家具，上层窗排除棚屋列。

## 四件模板

| id | 文件/形状 | 基准与关键内容 |
|---|---|---|
| `anvil` | `anvil.json`；旧式 `sections` 用户手改版（去尾 `~`），4×3×1 | 底行 FLOOR+1；`A=ANVIL`、`W`/`s` 由当前材料槽/状态解析；以磁盘文件为准 |
| `forging_furnace` | `forging_furnace.json`；旧式 `sections`（root 改写版），4×4×3 | 底行 FLOOR+1；深板岩/楼梯/高炉/岩浆配置按磁盘文件与材料槽；保持两行净空；以磁盘文件为准 |
| `smelting_furnace` | `smelting_furnace.json`；**旧式 `sections`，无 `view:"wall"`**，用户手改版 | 底行 FLOOR+1；按用户当前磁盘 `sections` offsets 1,2,3,7、`V=magma_block`（无 `properties`）；+40 优先级仍可顶穿棚屋屋顶并在高层继续向上；以磁盘文件为准 |
| `smithing_table` | `smithing_table.json`；旧式 `sections` 用户手改版，2×1×1 | 底行 FLOOR+1；`G`/`S` 槽 token；以磁盘文件为准 |

## 放置与几何

- 两座炉子须靠主体墙或矩形边线。`ShackFurniturePacker` 预留深度取实体进深加二与显式占位深度的较大值，家具预留互斥。内部地面检查四邻连通及开放边，最终还检查从入口到预留空间的路径。熔炼炉自带烟道，与主体烟囱无关。
