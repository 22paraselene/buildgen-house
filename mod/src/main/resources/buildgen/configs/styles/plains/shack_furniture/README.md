# 棚屋专用家具模板（`shack_furniture/`）

> 状态：现行摘要 · 2026-12-22。字段契约以 `docs/配置指南-风格包与建筑.md` 与 `AGENTS.md` 为准；改 Java 前先读 `docs/代码底座与复用清单.md`。

本目录只放**铁匠棚屋专用家具**：`anvil`、`forging_furnace`、`smelting_furnace`、`smithing_table`。它们由 `styles/plains/pack.json` 的独立清单 **`shackFurniture`** 登记，经 `StylePack.shackFurnitureTemplates()` 读取；不进入 `furniture` 清单，也不在普通 `furnitureTemplates()` 中。普通房间家具在 `../furniture/`，普通柜子在 `../cabinets/`；三套目录与三个 accessor 分开，`RoomTemplatePlanner` 不会把棚屋模板当普通家具/柜子放置。

## 共同规则

- 均为 `kind: "furniture"`、`placement: {"type": "shack"}`，由 `HouseComponents` 的 `shack` 组件在 `AFTER_OPENINGS` **最先**统一规划：`doors → shack（含此处四件棚屋家具）→ windows → attic_ladder → dormer → living_atrium → terrace_railing_light → ceiling_light → cabinets → room furniture`；`AFTER_FURNITURE` 保留 `exterior_wall_light → wall_light`（`wall_light` 最后）。
- **墙面基准**：底行对应 `FLOOR+1`（world `floorY+1`）；不使用额外基准字段。棚屋地面/屋顶/四角柱由 `ShackComponent` 与 `components/shack_corner_posts.json` 负责，本目录模板只描述家具。
- 模板不能出现在普通 `furniture` 清单；`ConfigLoader` 严格校验目录与 placement：`furniture/` 中出现 `placement:"shack"`、或 `shackFurniture/` 中出现非 `shack` 模板、或 id 与普通家具/柜子重复，加载期直接 `ConfigException`。
- 模板可省略 `windowPolicy`（默认 `allow`）；该属性对棚屋家具无实际作用，棚屋屋顶/柱与家具对墙窗的避让由 `shack` 先落位和 `WindowPlanner.componentRing`（只收 `component.shack*`）负责。

## 四件模板

| id | 文件/形状 | 基准与关键内容 |
|---|---|---|
| `anvil` | `anvil.json`；`view:"wall"` + `layers`，4×3×1，真实 token 3 | 底行 FLOOR+1；`A=ANVIL`、`W`/`s` 支撑件由当前材料槽解析，2 行 `~` 净空保留 |
| `forging_furnace` | `forging_furnace.json`；`view:"wall"` + `layers`，4×4×3，真实 token 32 | 底行 FLOOR+1；深板岩/岩浆/高炉块与固定 `COBBLED_DEEPSLATE_STAIRS` 箭头字形；6 个 `DEEPSLATE_TILE_STAIRS` 显式状态 token 保留 |
| `smelting_furnace` | `smelting_furnace.json`；**旧式 `sections`，不写 `view:"wall"`**，3×3×6，真实 token 35 | 底行 FLOOR+1；6 个 section `offset:1..6`、每 section 5 行进深（depth0..2 实体 + 末尾两行 `~~~` 保留两格净空）。原炉体 y1..y4 不变，y+5 烟道圈（5 个真实 `D`，含中心）与 y+6 顶部楼梯圈使 +40 优先级实际顶穿棚屋屋顶；固定 `COBBLED_DEEPSLATE_STAIRS` 槽+全箭头字形、无显式 STAIR token。`D=cobbled_deepslate`、`F=blast_furnace`、`V` 按用户当前磁盘编辑为 `magma_block`（无 `properties`）。用户手动加长只需在 `sections` 顶部追加上层 `offset`。 |
| `smithing_table` | `smithing_table.json`；`view:"wall"` + `layers`，2×1×1，真实 token 2 | 底行 FLOOR+1；`G`/`S` 槽 token，`~~` 净空保留 |

## 放置与几何

- `ShackFurniturePacker` 在 `shack` 矩形内自动放四件；两件大炉（`forging_furnace`/`smelting_furnace`）必须每列背靠真实 `wallCells` 或棚屋矩形边界外（虚拟墙线），无室内自由回退；四件互不占净空，正面 `~` 保留两格深度并计入 `reservedDepth=depth+2`；内部可走地面须单一 4 邻连通且各开放边有可走格。`smelting_furnace` 排最高（+40，高于棚顶 +20 与普通家具 +30），是唯一可覆盖棚屋屋顶的家具；棚顶不覆盖主屋 roof/ceiling/corner/chimney。详见 `AGENTS.md` 铁匠棚屋条与 `ShackBlacksmithTest`。