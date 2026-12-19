# 房间模板（参考模板）

> 状态：现行摘要 · 2026-12-19。详细字段契约以 `docs/配置指南-风格包与建筑.md` 为唯一现行权威；改 Java 规划/渲染代码前请先读 `docs/代码底座与复用清单.md`。

本目录的 `*.json` 由 `styles/plains/pack.json` 的 `furniture` 清单显式登记，与 `components/*.json` 使用同一套 `ComponentProfile` 模板格式；每个文件本身就是一个可在 building 房间 `components` 中引用的模板 id。模板只写 `glyphSlots`、`tokens`（`slot` 引用）与字形网格，**内置模板不写 `block` 选择器**。

**柜子模板不在本目录**：4 个内置柜子（`kitchen_cabinet`、`living_cabinet`、`bookcase`、`wardrobe`）位于 `../cabinets/`，和本目录家具一样是 `ComponentProfile`，使用 `widths[].layers` 墙面视角完整变体（`view:"wall"`，加载期规范化为既有 `sections`），只是 `placement.type="cabinet"`、按完整宽度加权抽取，由同一个 `RoomTemplatePlanner` 在家具之前落位。完整配置见 `docs/配置指南-风格包与建筑.md` 第 11 节。

## 内置模板

| 模板 id | 形状（grid，按 `widths` 顺序回退） | 组成与材料槽 | `wall` / `origin` | 启用房间 |
|---|---|---|---|---|
| `dining_table_set` | 3 宽 `["↓↓↓","TTT","↑↑↑"]` → 2 宽 `["↓↓","TT","↑↑"]` | 椅：字形 `↓`（INTO_ROOM）/`↑`（TOWARD_WALL），`glyphSlots.STAIR=CHAIR`；桌 `T` 是 `MATERIAL` 槽 `TABLE`（`slot:TABLE`，省略默认 `kind` 与朝向 `INTO_ROOM`；保留 `bottom=true`/`distance=0`/`waterlogged=false`） | `distance: [1, 0]`；`origin: [0,1]` | `dining` |
| `sofa_set` | 5 宽 `["┌───┐","│....","└.■■■"]` → 4 宽 `["┌──┐","│...","└.■■"]` → 3 宽 `["┌─┐","└.."]` | L 形沙发：方块字形 `┌───┐/│/└`，`glyphSlots.STAIR=SOFA`（整栋首选 AF 沙发或本栋木种 MCW couch）；茶几 `■`（下半砖），`glyphSlots.SLAB=SOFA_SLAB`；`tokens:{}` | `distance: [0]`、`corner: [0, "2+"]`、`cornerSide: "start"`；`origin: [0,1]` | `living`（含 2F `upper_living`） |
| `bed_set` | 4 宽 `["NBBN",".BB."]` → 2 宽 `["NB",".B"]` → 1 宽 `["B","B"]` | 床 `B`=`"BED"`（材料槽名字符串，等价 `{"slot":"BED"}`；省略默认 `kind` 与语义朝向 `INTO_ROOM`，无 `properties`；沿进深成对时自动 `part: head/foot`、`facing: TOWARD_WALL`、`occupied: false`）；床头柜 `N` 对象只写 `slot:"NIGHTSTAND"` 与显式 `properties`（`facing: INTO_ROOM`、`open: false`），省略默认 `kind` 与语义朝向 | `distance: [0]`；`origin: [0,1]` | `bedroom`、`bedroom_2`（1F 与 upper 条目） |
| `desk_set` | 2 宽 `["DD",".↑"]` | 书桌 `D`=`TABLE`、椅 `↑`=`CHAIR`、可选台灯 `L`=`TABLE_LAMP` | `distance: [0]`；`origin: [0,0]` | 保留参考模板；`house.json` 默认不启用（学习桌已整合进 `bookcase` 的 `study_desk`） |

## 材料槽与木材白名单（摘要）

- 公共槽定义在 `configs/materials/common.json`（56 槽），`styles/plains/material.json` 覆盖角色与风格专用槽（含 `TABLE_LAMP`、`CEILING_LIGHT_PLANKS`，合并共 73 槽）。
- 家具常用槽：`SOFA`、`CHAIR`、`BENCH`、`STOOL`、`TALLSTOOL`、`TABLE`、`NIGHTSTAND`、`BED`、`SOFA_SLAB`、`CURTAIN`（窗帘，无 fallback）、`TABLE_LAMP`（台灯，回退站立灯笼）。`SOFA`/`CHAIR`/`BENCH`/`STOOL`/`TALLSTOOL`/`TABLE` 同时服务 Another Furniture 和 MrCrayfish's Furniture Mod（MCW）的对应家具。
- 风格木材白名单由 `pack.json` 的 `"wood"` 控制（省略 = `["oak"]`）。每栋从白名单选一个木种，用于过滤 `list` 材料槽：MCW 木家具跟随本栋木种，AF 染色沙发还要命中本栋 `materials.color`，两套候选取并集后每栋每槽只选一个普通模板首选，不按家具组合或单格再抽。只有柜子模板的多候选 `list` 槽和 `RANDOM` 逐格采样，普通家具/组件没有逐格随机混搭开关。固定 id 的 `fallback` 原样保留，只有显式写 `{wood}`/`{color}` 的模板才按本槽的角色木种/本栋染色展开。`plains` 的 `furniture` 不固定木种，所以 `SOFA`/`CHAIR`/`SOFA_SLAB` 的模板保底跟随本栋所选木种；`WARDROBE_DOOR`/`WARDROBE_PANEL` 的云杉是独立角色覆盖，结构固定槽仍按各自规则解析（见 3.11）。
- 完整槽清单与解析规则见 `docs/配置指南-风格包与建筑.md` 第 2.4 节与 3.11 节。

## 约定

- 根级：`id`、`kind: "furniture"`、`placement: {"type": "room"}`、`origin`、`wall`、`tokens`（可为 `{}`）、`glyphSlots`、`widths[]`。内置参考模板仍写旧式 `sections[]`；模板变体也可选用 `view:"wall"` + 单个普通楼层 `anchors` + `layers[]`（`depth>=0`，0 贴墙，各层顶行在上、底行对齐地面上一格），加载期规范化为同一 `sections`。旧式 `sections` 的 `anchors` 可省略：省略时默认适用每个普通楼层（当前 1F/2F，未来新增楼层也自动包含，不含屋顶），只用 `offset`（相对该层地面；站立层为 `1`，火把等壁挂件可用 `2`/更高）指定 Y 层；只有屋顶层（`ROOF`/`ROOF_PLUS`）或多层有差异时才显式写 `anchors`。同一宽度下同层的所有 section 同时渲染。
- `tokens` 默认（t1042）：对象省略 `kind` 默认 `MATERIAL`；材料槽字符串 `"BED"` 是 `{"slot":"BED"}` 的简写。`MATERIAL` 省略 `facing` 默认语义 `INTO_ROOM`；写显式 `properties.facing` 时按原规则不写语义 `facing` 字段并保留该状态。`STAIR`/`SLAB`/`DOOR`/`RANDOM` 对象仍必须写 `kind`。内置模板与新增配置不再重复写 `kind:"MATERIAL"` 和默认 `facing:"INTO_ROOM"`。
- `widths` 按声明顺序从大到小退让：每个变体有自己的 `sections`（网格行数=深度、行宽=`width` 切向列数）；变体可加 `"roomArea": {"min": 28, "max": 60}`（房间净格数，闭区间，可只写一边）按面积分档：大组合限大房间、小组合兜底，区间重叠时仍按顺序退让；规划器另有 bbox 足迹预筛，明显放不下的变体会直接跳过（不枚举候选）。
- 网格行 0 贴墙、行号增大朝向房间，列沿切向排列。房间模板首选切向是 plan 的 `wallDir.getCounterClockWise()`（preferred 帧）；plan→world 是镜像，所以实机 preferred 帧里 col 0 在**面向墙的观察者右侧**、列增大向左（AF `type=left` 落在观察者左端）；回退切向 `wallDir.getClockWise()`（mirror 帧）col 0 在观察者左侧。`TokenStateResolver` 只对 `kind: furniture` 的房间模板在 mirror 帧自动把 `connection` 与显式 stair `shape` 左右互换（`LEFT↔RIGHT`、`INNER_*↔`、`OUTER_*↔`），并对自动识别的箱子 `type` 交换 `left/right`；组件不参与；模板按 preferred 帧书写一次即可。一 token 一方块：床只写一个 `B` token（`*_bed` 沿进深成对时自动 `part=head/foot`，不再拆 `F` token，也不再逐格写 `properties`）；`~`（AIR）在房间模板里是空格占位（不写入、不占格），`.` 是 NONE，也用作轮廓空位。
- `origin`：`[row, col]`，缺省第 1 行、列居中；窄回退宽度小于 origin 列时按该宽度最后一列锚定（`bed_set` 的 `origin:[0,1]` 配 1 宽回退即锚定列 0；`sofa_set`/`dining_table_set` 同为 `[0,1]`，最小回退宽分别为 3/2；`desk_set` 用 `[0,0]`）。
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

**`connection` 映射**：模板统一用八形态 `INNER_*/OUTER_*/LEFT/MIDDLE/RIGHT/SINGLE`；楼梯 `shape=inner_*/outer_*/straight`，AF 沙发 `type=inner_*/outer_*/left/middle/right/single`，`$facing` 是沙发坐向/楼梯坡面方向。AF 映射直接写 `facing:$facing`、`type:$connection`；MCW couch 映射写 `facing` 坐向→家具正面（`north→west,east→north,south→east,west→south`），`type` 写 `single→single,left→right,middle→middle,right→left,inner_left→left_corner,inner_right→right_corner`，没有外转角。普通模板首选块不能表达请求形态时，`TokenStateResolver` 从同槽当前过滤池按排序取首个能表达该形态的候选（例如 MCW couch 选到 `┌` 时优先选 AF 蓝色沙发），否则取声明的保底（有 AF 用 AF，只有 MCW 时外转角退本栋木种楼梯）；保底也不能表达时报错。这是确定性的形态兼容替代，不改变整栋首选，也不是逐格随机。mirror 帧仍自动左右互换后，`sofa_set` 在 preferred 帧为 `┌=inner_right`、`┐=left`、`└=right`、`│=middle`（AF/楼梯对应各自 `inner_right` 等；MCW `┌→left_corner`、`└→right_corner`）。

## 自动识别与多格方块

自动识别分两处，均以 placement/模板帧定向，**显式 token `properties` 始终覆盖自动值**：

- **门（组件层表）**：由 `ComponentProfileRenderer` 在 `components/*.json`（当前四张门表）里处理。`DOOR` 省略 `half` 即自动门叶：本格写 `half=lower`，并在 y+1 自动补 `half=upper`（同 `facing`/同 `hinge`，覆盖墙）；`hinge` 省略时单叶 `left`，同一 depth 行相邻的自动门叶成组——双扇第 1 列 `right`、第 2 列 `left`（与旧 `.dD.` 一致），>2 列时末列 `left`、其余 `right`；`facing` 仍由 placement 推导。显式 `half`（`LOWER`/`UPPER`）与 `hinge`（`LEFT`/`RIGHT`）保留旧行为、覆盖自动值。当前四张门表只写一个 `D={"kind":"DOOR","slot":"DOOR"}`（无 U/u/d/half/hinge），门楣 `━` 走 `LOG=STRIPPEDA`；房间模板不允许 `DOOR`。网格见配置指南 3.4。
- **床（房间/家具模板）**：`RoomTemplatePlanner` 解析模板时经 `AutoBlockProperties` 对同一 `offset` 网格的 `*_bed` 格自动识别：`row+1` 有床（靠墙格）→ `part=head`，`row-1` 有床（内侧格）→ `part=foot`；自动 `facing=TOWARD_WALL`（世界方向由 placement 定向）、`occupied=false`。必须沿进深成对；横排或孤立床不自动，需显式写 `properties`。`bed_set` 的 `B` 只写 `"BED"`（等价 `{"slot":"BED"}`；省略默认 `MATERIAL` 与语义朝向 `INTO_ROOM`，后者不是床自动生成的方块 `facing`；无 `properties`，原 `F` token 已删），网格 `["NBBN",".BB."]` / `["NB",".B"]` / `["B","B"]`。
- **箱子（房间/家具模板）**：`blockId` 以 `chest` 结尾的 `MATERIAL` token 使用语义 `facing`，省略时默认 `INTO_ROOM`，非默认朝向才写 `facing`；若只写显式 `properties.facing` 而没有语义 `facing`，不自动识别、需自行写全状态。`AutoBlockProperties` 按同 `offset` 相邻箱子格自动写 `facing`（世界方向）与 `type`：邻格在语义 `facing` 的顺时针侧 → `left`，逆时针侧 → `right`，两侧无 → `single`（对应 `ChestBlock.getConnectedDirection`）；mirror 帧由 `TokenStateResolver` 交换 `left/right`。显式 `properties` 可覆盖自动值（但 `MATERIAL` 不能同时写语义 `facing` 字段与 `properties.facing`）。`CHEST` 槽=`minecraft:chest`，当前内置模板未放箱子；朝房间的最小用法：

  ```json
  "tokens": {"C": {"slot": "CHEST"}}
  ```

  配 `"wall": {"distance": [0]}`、`"origin": [0,0]`、`sections` 的 `offset: 1`：2 宽 `["CC"]` → 列 0 `left` + 列 1 `right`；1 宽 `["C"]` → `single`。完整模板 JSON 见配置指南 3.3「多格方块自动识别」。
- **适用范围**：门由组件层表渲染器自动补上下半/铰链；床/箱只在 `furniture/`（房间/家具）模板解析中自动识别，组件层表与 `room_structures` 内不自动识别床/箱。

## 柜子模板（`../cabinets/`）

柜子与房间家具共用 `ComponentProfile`：`../cabinets/*.json` 由 `pack.json` 的 `cabinets` 登记（当前 `bookcase`、`kitchen_cabinet`、`living_cabinet`、`wardrobe`），各自完整，不保留 `_common.json` 或继承。`placement.type="cabinet"`、`wall:{"distance":[0]}`；`widths[]` 每一项是匿名完整候选（无变体 `id`），写 `width`、`view:"wall"`、`layers[]` 与可选正整数 `weight`、`roomArea`、`mirror:true`、`fallback:true`；`anchors` 可省略（默认全部普通楼层，只有不同楼层网格有差异时才显式写一个普通楼层）。`layers[]` 每项 `{depth,grid}`：`depth` 决定进深（0 贴墙、正值朝内），各层 `grid` 顶行在上、底行对齐地面上一格，行数是高度，列是切向且宽度精确等于 `width`。加载期由 `normalizeWallView` 展平成既有 `sections`；`mirror:true` 仅当反向几何不同才匿名追加镜像，几何相同、仅权重不同或冗余 fallback 的重复候选只保留一项。`extends`/`use` 共享复用，以及旧的 `modules/layouts/fill/rows/front/length/cornerTurn/cornerFill/cornerPlaceholder/windowPolicy` 已删除。

`RoomTemplatePlanner` 用与普通家具相同的墙距、朝向、材料、自动门、状态映射、占位与终结点 BFS 放置柜子，并在房间家具之前执行。差异是候选必须完整放下：按面积、适用当前楼层的 sections、`required` 预筛，再从普通可用变体中按 `cabinets.variant.<template>.<room>.<floor>.<round>` 加权无放回抽取，全不可用才用 `fallback:true` 项。材质槽的一般规则和固定原版槽、通用功能类别不变；柜子额外允许 `RANDOM`，且多候选 list 槽与 `RANDOM` 逐格独立采样。`properties.horizontal:"auto"` 的搁架在候选落定后按同 owner/同层/同方块/同 facing 的切向邻格写 `single/left/middle/right`。真实门只用于衣柜 `framed_single/framed_double`，两侧 `F` 活板门包边、顶部 `C` 闭柜；客厅与书柜不用门。完整结构、权重示例和逐行说明见 `../cabinets/柜子配置说明-逐行注释.md` 与 `docs/配置指南-风格包与建筑.md` 第 11 节。

## 沙发卡座写法（`sofa_set`）

- `tokens: {}`、`glyphSlots: {"STAIR":"SOFA","SLAB":"SOFA_SLAB"}`、`wall: {"distance":[0],"corner":[0,"2+"],"cornerSide":"start"}`、`origin: [0,1]`；三档 5/4/3 宽见上表。
- 轮廓自动推导整组 `facing`/`connection`，无需手写 `CMMME/V~~~~/R~TTT` 之类的逐字符 token（该旧写法已移除）。茶几 `■` 位于侧列转向内侧（列 2..W-1、行 2），3 宽无茶几。
- AF 沙发 `type` 在放置/邻居更新时由 `SofaBlock.getConnection` 按世界邻居重算：`facing` 是坐者面朝方向，`type` 必须与整组 `facing` 布局自洽；因此轮廓要连续、空位用 `.` 隔开。AF 映射 `another_furniture:*_sofa` = `facing: $facing` + `type: {"var":"$connection","map":{8 项一一对应}}` + `waterlogged:false`；MCW couch 映射 `mcwfurnitures:*_couch` 为独立六形态映射（见上），`facing` 是家具正面/坐者背后，不是 AF 的坐向。
- AF 染色池空或没有可表达的 AF 形态时：`SOFA` 的 `fallback` 是 `minecraft:{wood}_stairs`，按 `furniture` 角色展开为本栋所选木种的楼梯（如 `cherry_stairs`）；`SOFA_SLAB` 同样是 `{wood}_slab` 模板，不靠解析器改名（配置写固定 `oak_stairs` 就一定保留橡木）。只装 MCW 时整栋普通沙发首选云杉/所选木种的 MCW couch，直段和两个内转角合法，两个外转角没有可表达形态，退保底楼梯；同时装 AF 时外转角改用同池 AF 沙发。楼梯字形默认 half=bottom，方块 `facing`=语义反向（顶行 `INTO_ROOM` → 方块 `TOWARD_WALL` 高侧朝墙；侧列 `ALONG_TANGENT` → 方块 `AGAINST_TANGENT`），`┌` 在 preferred 帧 `connection=INNER_RIGHT`、楼梯 `shape=inner_right`，其余 `straight`，同样形成 L 形转向；mirror 帧互换左右。
- `wall` 的 `cornerSide:"start"` 让侧列（列 0）而不是顶行远端量垂直侧墙；`corner:[0,"2+"]` 先贴侧墙，否则离侧墙 ≥2 格，排除 1 格通道。

## 状态、颜色与新增模板

- 状态：原版方块按 `kind` 的默认状态写；Another Furniture 等模组方块由 `configs/state_mappings.json` 的 `another_furniture:*` 条目及新增的 `minecraft:barrel`、`minecraft:chiseled_bookshelf` 条目完整改写（变量 `$facing`/`$connection`/`$half` 等；`minecraft:bookshelf`/`minecraft:cauldron` 无映射/无朝向属性、不写状态）。t1045 新增 `mcwfurnitures:*_couch` 独立映射：`facing` 坐向转家具正面、`shape` 六形态转 MCW 的 `single/left/right/middle/left_corner/right_corner`，**不得与 AF 八形态混写**。映射声明的变量若当前值不在 `map` 中视为不支持该形态；普通模板可从同槽过滤池确定性取兼容候选，或退声明的保底，保底也不支持时报错。柜内逐格选块与 `RANDOM` 选中方块后由 `TokenStateResolver.stateForBlock` 按**该方块 id** 命中映射（`RANDOM` 按 `MATERIAL` 处理）；token 显式 `properties` 只覆盖映射已声明的同名属性（如窗帘 `open:true`；脚手架专用的 `bottom`/`distance` 不会写进 AF 桌子）。新增模组方块时补映射表条目；其他 MCW 家具虽已进入相应候选槽，仍须按各自方块状态表单独核对，不能套用 couch 映射。
- 颜色：`ColorPlan` 的 16 色预算、组合统一及旧木色/染色 remap 只作用于使用 `block` 选择器的 token；本目录内置模板已不用 `block`。材料槽按栋各选一个木种和一个染色：`list` 的木种过滤与 `{wood}` 保底使用角色木种，MCW 木家具是木种族、跟随所需木种；`styleColorSlots`（`SOFA`/`CHAIR`/`BED`/`CURTAIN`）的 `dye` 候选过滤（主要是 AF 染色沙发/窗帘/椅和原版床）与 `{color}` 保底使用本栋染色（`BED` 回退 `{color}_bed`）；两者都不消耗 `maxColors` 预算（见 3.11）。
- 新增模板：放 JSON 到本目录 → 在 `pack.json` 的 `furniture` 登记 id → 在 `house.json` 对应房间条目 `components` 引用模板 id（2F 自由房间改 `upperRequired`/`upperOptional` 里的条目）。房间模板按房间 `components` 顺序决定优先级，小房间先、最大房间后；站立层家具不得堵住门/楼梯/梯子/公共开放边，高层壁挂件不受此限制。新增材料槽只在 `material.json` 写一次，模板用 `slot`/`glyphSlots` 引用。
- 窗帘见 `components/window_wall_1.json` / `window_wall_2.json` 的 `a..f`：`slot: "CURTAIN"`（无 fallback 的 `list` 槽），无 AF 时槽缺席、token 跳过、窗照常；映射 `$half`→`vertical=up/down`、`$connection`→`horizontal`、`facing`、默认 `open:true`。壁挂火把/灯笼可用同一 `room` 机制（`wall.distance:[0]` + `offset: 2`，token 用 `MATERIAL` + `slot`）。
- 详细字段与示例见 `docs/配置指南-风格包与建筑.md` 的 2.4、3.3、3.8、3.9、3.10、3.11（`wood`）、第 11 节（`cabinets/`/`RANDOM`）；改造记录见 `设计/家具与村庄建筑方案-讨论稿.md` 第 16 节（材料槽/字形）、第 17 节（t1008 自动识别与原木字形化）与第 18 节（t1009/t1010 木材白名单与柜子通用系统）。
