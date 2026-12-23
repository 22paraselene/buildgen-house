# 房间模板（参考模板）

> 状态：现行摘要 · 2026-12-21。详细字段契约以 `docs/配置指南-风格包与建筑.md` 为唯一现行权威；改 Java 规划/渲染代码前请先读 `docs/代码底座与复用清单.md`。

本目录的 `*.json` 由 `styles/plains/pack.json` 的 `furniture` 清单显式登记，只含**普通房间家具**，与 `components/*.json` 使用同一套 `ComponentProfile` 模板格式；每个文件本身就是一个可在 building 房间 `components` 中引用的模板 id。模板只写 `glyphSlots`、`tokens`（`slot` 引用）与字形网格，**内置模板不写 `block` 选择器**。

**棚屋专用家具不在本目录**：`anvil`/`forging_furnace`/`smelting_furnace`/`smithing_table` 位于 `../annex_templates/blacksmith/`，由 `pack.json` 的 **`shackFurniture`** 清单以 `blacksmith/<id>` 登记并经 `StylePack.shackFurnitureTemplates()` 读取，不出现在 `furnitureTemplates()`；由 `shack` 组件统一放置。详见 `../annex_templates/blacksmith/README.md`。

**柜子模板不在本目录**：4 个内置柜子（`kitchen_cabinet`、`living_cabinet`、`bookcase`、`wardrobe`）位于 `../cabinets/`，和本目录家具一样是 `ComponentProfile`，使用 `widths[].layers` 墙面视角完整变体（`view:"wall"`，加载期规范化为既有 `sections`），只是 `placement.type="COUNTER"`、按完整宽度加权抽取，由同一个 `RoomTemplatePlanner` 在家具之前落位。完整配置见 `docs/配置指南-风格包与建筑.md` 第 11 节。

## 内置模板

| 模板 id | 形状（grid，按 `widths` 顺序回退） | 组成与材料槽 | `wall` / `origin` | 启用房间 |
|---|---|---|---|---|
| `dining_table_set` | 5 宽 `["~~~~~","~↓↓↓~","~TTT~","~TTT~","~↑↑↑~","~~~~~"]` → 4 宽 `["~~~~","~↓↓~","~TT~","~↑↑~","~~~~"]`；桌面仍为 3/2 格，外圈 AIR 保持通行 | 椅：字形 `↓`（INTO_ROOM）/`↑`（TOWARD_WALL），`glyphSlots.STAIR=CHAIR`；桌 `T` 是 `MATERIAL` 槽 `TABLE`；`~`=AIR | `distance: [1]`；`origin: [0,1]` | `dining`、`upper_dining` 按 `widthPriority:[4]` 固定小餐组 |
| `sofa_set` | 5 宽 `["┌───┐","│....","└.■■■"]` → 4 宽 `["┌──┐","│...","└.■■"]` → 3 宽 `["┌─┐","└.."]` | L 形沙发：方块字形 `┌───┐/│/└`，`glyphSlots.STAIR=SOFA`；茶几 `■`（下半砖），`glyphSlots.SLAB=TEA_TABLE`；`tokens:{}`。实际方块由用户当前材料配置与实现决定 | `distance: [0]`、`corner: [0, "2+"]`、`cornerSide: "start"`；`origin: [0,1]` | `living`（含 2F `upper_living`） |
| `bed_set` | 4 宽 `["NBBN",".BB."]` → 2 宽 `["NB",".B"]` → 1 宽 `["B","B"]` | 床 `B`=`"BED"`（材料槽名字符串，等价 `{"slot":"BED"}`；省略默认 `kind` 与语义朝向 `INTO_ROOM`，无 `properties`；沿进深成对时自动 `part: head/foot`、`facing: TOWARD_WALL`、`occupied: false`）；床头柜 `N` 对象只写 `slot:"NIGHTSTAND"` 与显式 `properties`（`facing: INTO_ROOM`、`open: false`），省略默认 `kind` 与语义朝向 | `distance: [0]`；`origin: [0,1]` | `bedroom`、`bedroom_2`（1F 与 upper 条目） |
| `desk_set` | 3 宽 `["DDD",".↑."]` → 2 宽 `["DD",".↑"]` | 站立层书桌 `D`=`TABLE`、椅 `↑`=`CHAIR`；高层 `L`=`TABLE_LAMP`（可选 chance40）、`B`=`LARGE_SHELVES` | `distance: [0]`；`origin: [0,0]` | 保留参考模板；`house.json` 默认不启用（学习桌已整合进 `bookcase` 的 `study_desk`） |

## 材料引用（只读用户配置）

- `configs/materials/common.json` 由用户亲自维护，是个人配置基线。AI 只读：不修改、格式化、重排、迁移、补充、删除、恢复旧版或代为调参；历史槽表、数量、模式、优先级、保底、候选池、过滤或抽样口径均不得作为当前依据。
- 风格侧 `material.json`、本目录模板的 `tokens`/`glyphSlots` 中出现的名称是对用户当前配置的引用；是否存在该槽、候选是什么、缺槽/空池时如何处理，只以磁盘上的实际配置与当前代码为准。`SOFA`、`TEA_TABLE`、`CHAIR`、`BENCH`、`STOOL`、`TABLE`、`BED` 等名称不保证具有某种固定候选或默认方块。
- 需要为其他 MOD 扩充材料时，仅在用户明确指示范围内，先读实际公共/风格材料文件及当前实现，按用户磁盘上已写结构和写法参考补充；不按旧文档或 git 历史复制旧版。具体语法边界见 `docs/配置指南-风格包与建筑.md` 的 3.11 节。

## 约定

- 根级：`id`、`kind: "furniture"`、`placement: {"type": "room"}`、`origin`、`wall`、`tokens`（可为 `{}`）、`glyphSlots`、`widths[]`。内置参考模板仍写旧式 `sections[]`；模板变体也可选用 `view:"wall"` + 可选 `anchors`（省略即全部普通楼层）+ `layers[]`（`depth>=0`，0 贴墙，各层顶行在上、底行对齐地面上一格），加载期规范化为同一 `sections`。旧式 `sections` 的 `anchors` 可省略：省略时默认适用每个普通楼层（当前 1F/2F，未来新增楼层也自动包含，不含屋顶），只用 `offset`（相对该层地面；站立层为 `1`，火把等壁挂件可用 `2`/更高）指定 Y 层；只有屋顶层（`ROOF`/`ROOF_PLUS`）或多层有差异时才显式写 `anchors`。同一宽度下同层的所有 section 同时渲染。
- `windowPolicy`（可选根级，仅 `kind:"furniture"` 的普通家具/柜子模板；构件层表写该键会被拒绝）：`"allow"`（缺省）保持原行为，可在已选窗户下方/前方安放；`"avoid"` 在窗位已选定后规划家具时，淘汰占用窗内窗帘/玻璃格或背墙落在已选窗列的候选，继续尝试其他墙段、朝向、宽度回退或更短柜子行；无可行候选则该模板让位。未知值加载期 `ConfigException`。目前仅 `../cabinets/wardrobe.json` 显式 `"avoid"`，其余普通家具与柜子（含 `bookcase`/`kitchen_cabinet`/`living_cabinet`）保持 `allow`；棚屋家具可省略。
- `tokens` 默认（t1042）：对象省略 `kind` 默认 `MATERIAL`；材料槽字符串 `"BED"` 是 `{"slot":"BED"}` 的简写。`MATERIAL` 省略 `facing` 默认语义 `INTO_ROOM`；写显式 `properties.facing` 时按原规则不写语义 `facing` 字段并保留该状态。`STAIR`/`SLAB`/`DOOR`/`RANDOM` 对象仍必须写 `kind`。内置模板与新增配置不再重复写 `kind:"MATERIAL"` 和默认 `facing:"INTO_ROOM"`。
- `widths` 按声明顺序从大到小退让：每个变体有自己的 `sections`（网格行数=深度、行宽=`width` 切向列数）；变体可加 `"roomArea": {"min": 28, "max": 60}`（房间净格数，闭区间，可只写一边）按面积分档：大组合限大房间、小组合兜底，区间重叠时仍按顺序退让；规划器另有 bbox 足迹预筛，明显放不下的变体会直接跳过（不枚举候选）。
- 网格行 0 贴墙、行号增大朝向房间，列沿切向排列。房间模板首选切向是 plan 的 `wallDir.getCounterClockWise()`（preferred 帧）；plan→world 是镜像，所以实机 preferred 帧里 col 0 在**面向墙的观察者右侧**、列增大向左（AF `type=left` 落在观察者左端）；回退切向 `wallDir.getClockWise()`（mirror 帧）col 0 在观察者左侧。`TokenStateResolver` 只对 `kind: furniture` 的房间模板在 mirror 帧自动把 `connection` 与显式 stair `shape` 左右互换（`LEFT↔RIGHT`、`INNER_*↔`、`OUTER_*↔`），并对自动识别的箱子 `type` 交换 `left/right`；组件不参与；模板按 preferred 帧书写一次即可。一 token 一方块：床只写一个 `B` token（`*_bed` 沿进深成对时自动 `part=head/foot`，不再拆 `F` token，也不再逐格写 `properties`）；`~`（AIR）不写入方块，参与候选占用与净空校验，但不计入终结点通行阻挡；`.` 是 NONE，也用作轮廓空位。
- `origin`：`[row, col]`，缺省第 1 行、列居中；窄回退宽度小于 origin 列时按该宽度最后一列锚定（`bed_set` 的 `origin:[0,1]` 配 1 宽回退即锚定列 0；`sofa_set`/`dining_table_set` 同为 `[0,1]`，最小回退宽分别为 3/4；`desk_set` 用 `[0,0]`）。
- `wall`：`distance` 是网格背边到背面墙的空白格数有序候选（`0`=贴墙；`[1,0]` 先离墙 1 格再回退贴墙），背边后面必须是同层真实墙格；`corner` 是到垂直侧墙的空格数候选（数字=精确格数，字符串 `"N+"`=至少 N 格，如 `[0,"2+"]`=贴墙或 ≥2 格、排除 1 格通道）；`cornerSide` 选量哪一端——`either`（缺省，任一端）/`start`（只量网格列 0 一侧，即 `-tangent` 侧）/`end`（只量最后一列一侧）；`start`/`end` 只取对应列的已放置格，`corner` 为空时不能写；整项省略 = 自由摆放。

## 字形（`glyphSlots`）

`glyphSlots` 把字形族绑定到 `material.json` 的槽：键只接受 `STAIR`、`SLAB`、`LOG`，缺省 `STAIR→STAIRS`、`SLAB→SLAB`、`LOG→CORNER_POST`。`tokens` 里显式映射的同字符**覆盖**内置字形。

**箭头楼梯（`STAIR` 族）**：`↑↓←→` 正（bottom）楼梯、`⇑⇓⇒⇐` 倒置（top）楼梯；箭头方向统一等于坡面/正面方向（语义 facing）。写方块状态：bottom 楼梯 `facing`=语义反向；top（倒置）楼梯 `facing`=语义同向；`$facing` 始终为语义世界方向；`shape` 缺省 `straight`。

| 字形 | 语义 facing | half | bottom 方块 facing | top 方块 facing |
|---|---|---|---|---|
| `↑` / `⇑` | `TOWARD_WALL` | bottom / top | `INTO_ROOM` | `TOWARD_WALL` |
| `↓` / `⇓` | `INTO_ROOM` | bottom / top | `TOWARD_WALL` | `INTO_ROOM` |
| `→` / `⇒` | `ALONG_TANGENT` | bottom / top | `AGAINST_TANGENT` | `ALONG_TANGENT` |
| `←` / `⇐` | `AGAINST_TANGENT` | bottom / top | `ALONG_TANGENT` | `AGAINST_TANGENT` |

**旧三角 `▲▼▶◀△▽▷◁` 已删除、不再识别**（网格里出现会报 `has no mapping for token`）。迁移按保持原方块状态：bottom `▲→↑ ▼→↓ ▶→→ ◀→←`；top `△→⇓ ▽→⇑ ▷→⇐ ◁→⇒`。

**半砖**：`■` 下半砖、`□` 上半砖，材质取 `glyphSlots.SLAB`。

**原木（`LOG` 族）**：`━` 沿 tangent 的横置原木（`axis=x`，经放置框旋转到世界轴）、`┃` 沿进深（`axis=z`）、`●` Y 轴（`axis=y`）；输出 `MATERIAL` + `glyphSlots.LOG`。任何 material 槽都可用于 `LOG`（如 `attic_ladder` 用 `STRIPPEDA`；`room_structures/default.json` 用 `CORNER_POST`）；模板显式 `tokens` 中同字符仍可覆盖字形（如 `attic_ladder` 的显式 `━`=CORNER_POST axis x 保留，`●` 走字形）。**家具模板用法**：写 `"glyphSlots": {"LOG": "CORNER_POST"}`（或 `STRIPPEDA`/`ATTIC_TRIM` 等），在网格里画 `━/┃/●` 即得到对应轴的 `MATERIAL` 原木，不需要再写显式 token；默认 `LOG` 为 `CORNER_POST`。

结构件已按同一规则原木字形化（t1008）：`support_posts` 的柱身/中心柱 `●`、`stair_rooms` 的 `●` 走 `glyphSlots.LOG="CORNER_POST"`（`spruce_log{axis=y}`）；四张门表的门楣 `━` 走 `glyphSlots.LOG="STRIPPEDA"`（`stripped_birch_log`，轴按放置框旋转）；`room_structures/default.json` 的 `●/━/┃` 走 `glyphSlots.LOG="CORNER_POST"`，地板棋盘 `A`/`B` 仍是 `MATERIAL` slot token（`STRIPPEDA` axis x / `STRIPPEDB` axis z），省略默认 `kind` 与朝向。同一模板若还需要另一种原木材料（`glyphSlots.LOG` 一个模板只能绑一个原木槽），用显式 token：`{"slot":"...","properties":{"axis":"x"}}`（省略默认 `kind`，必要时写 `axis`）；详见配置指南 3.3 与第 4 节。

**方块字形（`STAIR` 族，沙发/卡座等连体家具）**：用轮廓画网格，邻接自动判定。字符 `┌ ┐ └ ┘` 轮廓角、`─` 顶行中段、`│` 左列直段、`╔ ╗ ╚ ╝` 固定外转角；空位写 `.`（或 `~`）隔开，不参与判定。`RoomTemplatePlanner` 收集**同一模板、同一 `offset`** 的全部 box glyph 后调用 `ComponentProfile.resolveBoxShapes`：

- 角符号沿垂直方向有延续（如 `┌` 下方还有 `│`/`└`）→ 真转角件 `INNER_*`；无延续 → 扶手端 `LEFT`/`RIGHT`；直段 `─│` 按两侧邻居得 `SINGLE`/`LEFT`/`MIDDLE`/`RIGHT`。
- 算法：每格先定 facing（`─`/`│` 沿连续直段两端角落推断：`─` 接顶角→INTO_ROOM、接底角→TOWARD_WALL，无角落默认 INTO_ROOM；`│` 接左列角→ALONG_TANGENT、接右列角→AGAINST_TANGENT，无角落默认 ALONG_TANGENT；`┌┐` 默认 INTO_ROOM、`└┘` 默认 TOWARD_WALL，有垂直延续时转侧向）；正面邻格是异向 box glyph → `INNER_*`；否则背面邻格是异向 box glyph → `OUTER_*`；否则看自身 facing 的左右邻居：都有→`MIDDLE`、仅左→`LEFT`、仅右→`RIGHT`、都无→`SINGLE`。
- `╔╗╚╝` 固定：`╔` INTO_ROOM/OUTER_RIGHT、`╗` INTO_ROOM/OUTER_LEFT、`╚` TOWARD_WALL/OUTER_LEFT、`╝` TOWARD_WALL/OUTER_RIGHT（无论邻居）。
- 构件层表与房间结构不做邻居推断，按孤立件解析（`╔╗╚╝` 保留固定外转角，其余 `SINGLE`）。

`sofa_set` 5 宽网格（同一 offset、preferred 帧；一行为深度、列为切向）：

| 位置（行,列） | 字形 | facing | connection |
|---|---|---|---|
| (0,0) | `┌` | `INTO_ROOM` | `INNER_RIGHT` |
| (0,1..3) | `─` | `INTO_ROOM` | `MIDDLE` |
| (0,4) | `┐` | `INTO_ROOM` | `LEFT` |
| (1,0) | `│` | `ALONG_TANGENT` | `MIDDLE` |
| (2,0) | `└` | `ALONG_TANGENT` | `RIGHT` |
| (2,2..4) | `■` | —（SLAB 下半砖） | — |

**`connection` 映射**：模板统一用八形态 `INNER_*/OUTER_*/LEFT/MIDDLE/RIGHT/SINGLE`；楼梯 `shape=inner_*/outer_*/straight`，AF 沙发 `type=inner_*/outer_*/left/middle/right/single`，`$facing` 是沙发坐向/楼梯坡面方向。AF 映射直接写 `facing:$facing`、`type:$connection`；MCW couch 映射写 `facing` 坐向→家具正面（`north→west,east→north,south→east,west→south`），`type` 写 `single→single,left→right,middle→middle,right→left,inner_left→left_corner,inner_right→right_corner`，没有外转角。`connection` 的映射表只描述方块状态语义；实际选到哪种方块、当前形态无法表达时如何替代或退让，只以用户当前配置和实际实现为准，不在本文承诺顺序或保底。mirror 帧仍自动左右互换后，`sofa_set` 在 preferred 帧为 `┌=inner_right`、`┐=left`、`└=right`、`│=middle`（AF/楼梯对应各自 `inner_right` 等；MCW `┌→left_corner`、`└→right_corner`）。

## 自动识别与多格方块

自动识别分两处，均以 placement/模板帧定向，**显式 token `properties` 始终覆盖自动值**：

- **门（组件层表）**：由 `ComponentProfileRenderer` 在 `components/*.json`（当前四张门表）里处理。`DOOR` 省略 `half` 即自动门叶：本格写 `half=lower`，并在 y+1 自动补 `half=upper`（同 `facing`/同 `hinge`，覆盖墙）；`hinge` 省略时单叶 `left`，同一 depth 行相邻的自动门叶成组——双扇第 1 列 `right`、第 2 列 `left`（与旧 `.dD.` 一致），>2 列时末列 `left`、其余 `right`；`facing` 仍由 placement 推导。显式 `half`（`LOWER`/`UPPER`）与 `hinge`（`LEFT`/`RIGHT`）保留旧行为、覆盖自动值。当前四张门表只写一个 `D={"kind":"DOOR","slot":"DOOR"}`（无 U/u/d/half/hinge），门楣 `━` 走 `LOG=STRIPPEDA`；房间模板不允许 `DOOR`。网格见配置指南 3.4。
- **床（房间/家具模板）**：`RoomTemplatePlanner` 解析模板时经 `AutoBlockProperties` 对同一 `offset` 网格的 `*_bed` 格自动识别：`row+1` 有床（靠墙格）→ `part=head`，`row-1` 有床（内侧格）→ `part=foot`；自动 `facing=TOWARD_WALL`（世界方向由 placement 定向）、`occupied=false`。必须沿进深成对；横排或孤立床不自动，需显式写 `properties`。`bed_set` 的 `B` 只写 `"BED"`（等价 `{"slot":"BED"}`；省略默认 `MATERIAL` 与语义朝向 `INTO_ROOM`，后者不是床自动生成的方块 `facing`；无 `properties`，原 `F` token 已删），网格 `["NBBN",".BB."]` / `["NB",".B"]` / `["B","B"]`。
- **箱子（房间/家具模板）**：`blockId` 以 `chest` 结尾的 `MATERIAL` token 使用语义 `facing`，省略时默认 `INTO_ROOM`，非默认朝向才写 `facing`；若只写显式 `properties.facing` 而没有语义 `facing`，不自动识别、需自行写全状态。`AutoBlockProperties` 按同 `offset` 相邻箱子格自动写 `facing`（世界方向）与 `type`：邻格在语义 `facing` 的顺时针侧 → `left`，逆时针侧 → `right`，两侧无 → `single`（对应 `ChestBlock.getConnectedDirection`）；mirror 帧由 `TokenStateResolver` 交换 `left/right`。显式 `properties` 可覆盖自动值（但 `MATERIAL` 不能同时写语义 `facing` 字段与 `properties.facing`）。`CHEST` 槽的实际方块只以用户配置为准；内置模板当前未放箱子。朝房间的语法示例：

  ```json
  "tokens": {"C": {"slot": "CHEST"}}
  ```

  配 `"wall": {"distance": [0]}`、`"origin": [0,0]`、`sections` 的 `offset: 1`：2 宽 `["CC"]` → 列 0 `left` + 列 1 `right`；1 宽 `["C"]` → `single`。完整模板 JSON 见配置指南 3.3「多格方块自动识别」。
- **适用范围**：门由组件层表渲染器自动补上下半/铰链；床/箱只在 `furniture/`（房间/家具）模板解析中自动识别，组件层表与 `room_structures` 内不自动识别床/箱。

## 柜子模板（`../cabinets/`）

柜子与房间家具共用 `ComponentProfile`：`../cabinets/*.json` 由 `pack.json` 的 `cabinets` 登记（当前 `bookcase`、`kitchen_cabinet`、`living_cabinet`、`storage_cabinet`、`wardrobe`），各自完整，不保留 `_common.json` 或继承。`storage_cabinet` 第二层使用 `LARGE_SHELVES` 而非原木，篮子以 `properties.facing:"up"` 朝上。`placement.type="COUNTER"`、`wall:{"distance":[0]}`；`widths[]` 每一项是匿名完整候选（无变体 `id`），写 `width`、`view:"wall"`、`layers[]` 与可选正整数 `weight`、`roomArea`、`mirror:true`、`fallback:true`；`anchors` 可省略（默认全部普通楼层，只有不同楼层网格有差异时才显式写一个普通楼层）。`layers[]` 每项 `{depth,grid}`：`depth` 决定进深（0 贴墙、正值朝内），各层 `grid` 顶行在上、底行对齐地面上一格，行数是高度，列是切向且宽度精确等于 `width`；`layers` 内可使用与旧 `sections` 相同的显式 token 和内置字形（含方向箭头，配合 `glyphSlots`）。加载期由 `normalizeWallView` 展平成既有 `sections`；`mirror:true` 仅当反向几何不同才匿名追加镜像，几何相同、仅权重不同或冗余 fallback 的重复候选只保留一项。`extends`/`use` 共享复用与旧独立 `CabinetPlanner` 的 `modules/layouts/fill/rows/front` 已删除；柜子行长度/转角字段 `length/cornerTurn/cornerPlaceholder/cornerFill` 已恢复；新的模板级 `windowPolicy:"avoid"`（当前仅 `wardrobe`）让柜子看到先选定的窗位并避让，`allow` 保持原行为，见 `../cabinets/柜子配置说明-逐行注释.md`。

`RoomTemplatePlanner` 用与普通家具相同的墙距、朝向、材料、自动门、状态映射、占位与终结点 BFS 放置柜子；执行顺序为 `shack → windows → 其他已注册组件 → cabinets → room furniture`，所以柜子能看到已选窗位。`windowPolicy:"avoid"` 的柜子在候选校验中拒绝占用窗玻璃/窗帘格或背墙落在窗列的整行/模块/占位候选，再尝试其他墙段、长度、宽度或 fallback；`allow` 不做此额外过滤。模板取块、候选、优先级和抽样行为全部只以用户当前材料配置与实现为准；本文不保证哪些槽逐格变化、哪些全屋统一，也不规定固定块或缺失处理。`properties.horizontal:"auto"` 的搁架在候选落定后按同 owner/同层/同方块/同 facing 的切向邻格写 `single/left/middle/right`。完整结构、组合/转角/长度字段和逐行注释见 `../cabinets/柜子配置说明-逐行注释.md` 与 `docs/配置指南-风格包与建筑.md` 第 11 节。

## 沙发卡座写法（`sofa_set`）

- `tokens: {}`、`glyphSlots: {"STAIR":"SOFA","SLAB":"TEA_TABLE"}`、`wall: {"distance":[0],"corner":[0,"2+"],"cornerSide":"start"}`、`origin: [0,1]`；三档 5/4/3 宽见上表。
- 轮廓自动推导整组 `facing`/`connection`，无需手写 `CMMXXX/V~~~~/R~TTT` 之类的逐字符 token（该旧写法已移除）。茶几 `■` 位于侧列转向内侧（列 2..W-1、行 2），3 宽无茶几。
- AF 沙发 `type` 在放置/邻居更新时由 `SofaBlock.getConnection` 按世界邻居重算：`facing` 是坐者面朝方向，`type` 必须与整组 `facing` 布局自洽；因此轮廓要连续、空位用 `.` 隔开。AF 映射 `another_furniture:*_sofa` = `facing: $facing` + `type: {"var":"$connection","map":{8 项一一对应}}`；MCW couch 映射 `mcwfurnitures:*_couch` 为独立六形态映射，`facing` 是家具正面/坐者背后，不是 AF 的坐向。
- 候选如何根据木种、染色或形态筛选，抽到 AF 还是 MCW、缺某个形态时如何替代或退让，都只以用户当前材料配置与实际实现为准；本文不规定默认方块、优先级或保底，也不承诺整栋、组合或逐格的变化频率。
- `wall` 的 `cornerSide:"start"` 让侧列（列 0）而不是顶行远端量垂直侧墙；`corner:[0,"2+"]` 先贴侧墙，否则离侧墙 ≥2 格，排除 1 格通道。

## 状态、颜色与新增模板

- 状态：原版方块按 `kind` 的默认状态写；Another Furniture 等模组方块由 `configs/state_mappings.json` 的 `another_furniture:*` 条目及新增的 `minecraft:barrel`、`minecraft:chiseled_bookshelf` 条目完整改写（变量 `$facing`/`$connection`/`$half` 等；`minecraft:bookshelf`/`minecraft:cauldron` 无映射/无朝向属性、不写状态）。t1045 新增 `mcwfurnitures:*_couch` 独立映射：`facing` 坐向转家具正面、`shape` 六形态转 MCW 的 `single/left/right/middle/left_corner/right_corner`，**不得与 AF 八形态混写**。映射声明的变量若当前值不在 `map` 中视为当前映射不支持该形态；运行时如何选择可表达的候选、如何退让或报错只以实际实现与用户配置为准。材料取块后的状态由当前统一状态解析入口按**所选方块 id** 命中映射；token 显式 `properties` 只覆盖映射已声明的同名属性（如窗帘 `open:true`；脚手架专用的 `bottom`/`distance` 不会写进 AF 桌子）。其他 MCW 家具若实际被模板取到，仍须按各自方块状态表单独核对，不能套用 couch 映射。
- 颜色：旧 `block` 选择器的颜色规则保留给自定义/旧模板；公共材料槽的实际颜色、木种、候选、优先级与抽样只以用户当前配置和当前代码为准，本文不复述、不承诺任何旧口径。
- 新增模板：普通房间家具放 JSON 到本目录 → 在 `pack.json` 的 `furniture` 登记 id → 在 `building/residential/house.json` 对应房间条目 `components` 引用模板 id（2F 自由房间改 `upperRequired`/`upperOptional` 里的条目）。棚屋专用家具放 `../annex_templates/blacksmith/` 并以 `blacksmith/<id>` 登记到 `shackFurniture`，不在 building 房间条目中引用；`furniture` 清单拒绝 `placement:"shack"`，`shackFurniture` 清单只接受 `placement:"shack"`。房间模板按房间 `components` 顺序决定优先级，小房间先、最大房间后；站立层家具不得堵住门/楼梯/梯子/公共开放边，高层壁挂件不受此限制。材料名称只引用用户当前配置中已有的槽；公共材料文件由用户维护，AI 不自动新增或调整。
- 窗帘见 `components/window_wall_1.json` / `window_wall_2.json` 的 `a..f`：`slot: "CURTAIN"`，实际候选与缺失行为以用户当前配置和代码为准；映射 `$half`→`vertical=up/down`、`$connection`→`horizontal`、`facing` 等状态语义。壁挂火把/灯笼可用同一 `room` 机制（`wall.distance:[0]` + `offset: 2`，token 用 `MATERIAL` + `slot`）。
- 详细字段与示例见 `docs/配置指南-风格包与建筑.md` 的 3.3、3.8、3.9、3.10、3.11（用户材料配置边界）与第 11 节（`cabinets/`/模板语法）。历史设计讨论稿不作为材料配置依据；材料现状只查磁盘上的实际配置与当前实现。
