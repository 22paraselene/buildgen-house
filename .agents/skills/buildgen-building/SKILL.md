---
name: buildgen-building
description: 在本仓库的 NeoForge BuildGen MOD 中，用现有 JSON 设计或修改建筑、房间、屋顶和构件，追查生成代码，并按建筑 ID 与种子离线读图排错。适用于配置造房、模板接入和生成器开发，不用于一般 Minecraft 搭建或部署。
---

# 从需求到可复现的建筑

在仓库根目录操作。先读 [施工账](../../../docs/改动记录/README.md) 的当前状态与批次，按 [工作区纪律](../../../AGENTS.md) 核对含未跟踪资源的工作树、记录目标和验证口径。做 Java 或 JSON 修改前读 [复用清单](../../../docs/代码底座与复用清单.md) 和 [路径树](../../../docs/配置路径树规划.md)。改配置还要读 [字段指南](../../../docs/配置指南-风格包与建筑.md) 对应小节和当前样例。下面的路径相对 `mod/src/main/resources/buildgen/configs/`。

## 配置前检查

从 [配置入口](../../../docs/配置/README.md) 选择主题。结构件、家具和柜子共读 [层表](../../../docs/配置/构件家具与柜子.md)。尺寸变化看 [房间与屋顶](../../../docs/配置/房间与屋顶.md)。

涉及方向时，在写 JSON 前读 [朝向与状态](../../../docs/配置/朝向与状态.md)。先标操作位、坐者视线、靠背或楼梯厚侧，再把目标换算成模板帧。检查显式 token 是否覆盖字形、平面与立面、上下半、转角镜像、实际材料和状态映射。讲台朝向读者，坐椅朝向桌面。同一个坐向在原版楼梯、AF 沙发、MCW 沙发上可能得到三种不同的 facing。不要把模组状态预先写进共享模板。

## 选最接近的起点

| 目标 | 打开 | 核对 |
|---|---|---|
| 小屋、职业房 | `building/residential/small_house.json` 或 `building/trade/` 同用途文件 | 第 7 节的楼层权重、必需房、预设、房间和建筑各自的 components |
| 双层、挑空、附梯 | `building/public/library.json` 和 `styles/plains/room_structures/library_gallery.json` | 第 4、5、7 节。首层 reading_room、上层 gallery、屋面 rooms.gallery 和 stairAnnex 分别对应哪个空间 |
| 大厅、礼拜空间 | `building/religious/church.json` | 入口、开间、楼高、侧室关系及屋顶剖面能否一起成立 |
| 棚屋、侧院 | `building/blacksmith/blacksmith.json`、`building/agriculture/` | 棚屋查 annex 结构和专用家具，侧院查 SideYardComponent 的选址与层表 |

先把需求分成必须可用的空间、允许变化的候选和未决定的取舍。沿用已明确的功能和审美，缺少会改变这些目标的决议时先问。记录作为对照的 ID、风格、种子、朝向和运行环境。

## 最小修改路径

1. 新增简单建筑时从同机制样例复制到 `building/<category>/<id>.json`，同步文件名、id 和 category，核实 style、content 与所有引用。建筑自动发现。不要只改 category 来选建筑。已有建筑优先就地调整对应规则。
2. 先确定楼层程序和净尺寸候选，再核实房间类型、门图、楼梯落点、上层投影和屋面覆盖。尺寸是成对候选，检查每对能否容纳模板与通道。看 [住宅流程](../../../设计/住宅详细施工流程方案.md) 和当前 HouseGenerator.assembleWithKind。检查最终 floors 和 notes，避免把降层当成功。
3. 例如只想改小屋的客厅柜数量，顺着 `rooms.required` 找 id 为 `hearth` 的条目，改其 `components.living_cabinet.count`。想改柜子外形则查风格清单 cabinets 与同名模板。只作用于这栋时复制成新模板、改 id、登记和改引用，先查其他消费者。通过操作位、门窗避让和实际落块判断能否放下，不能从 count 推断一定落满。
4. 新模板沿 `pack.json` → 对应目录 → 宿主引用追踪。普通家具查第 3.8 节，柜子查第 11 节，墙面深度与 token 查第 3 节。核对 glyphSlots、材料槽、状态映射、替换语义。已有选位策略可用时复用它。全新选位行为才检查 HouseComponents 或 TemplatePlacements 的注册与调用。公共材料维护须符合工作区授权。
5. 改手绘屋顶时把横剖宽、外檐、脊轴、沿脊 sequence 和宿主含墙尺寸一起验算。可变尺寸查看字段指南的“可变大厅”。改窗与烟囱另读 [构件设计](../../../docs/构件设计-窗户与烟囱.md)。调整照明按工作区要求追查真实发光与 LightField。

## 找到出错的层

- 未注册或加载失败，查 ConfigLoader、BuildingBlueprintRegistry、StylePackRegistry、BuildTarget.resolve。对照资源目录和包清单，避免把测试夹具当成可用建筑。
- 有配置却没选到，查 RoomProgramPolicy、HouseGenerator.attempts、特殊房与模板候选、替换和空间约束。区分无适用候选、无解和程序异常。保留失败阶段，勿加预算或绕过必需功能。
- 已选却图上不对，按 [预览指南](../../../docs/预览器使用.md) 用相同输入看整体、剖面、局部切片，再按坐标查 blocks.tsv 的 owner 和状态。看 HouseBlockPlanner、RoomStructureRenderer、ComponentProfileRenderer 到 BlockIntentCompiler。仅图形错误先查 PreviewGeometry。实机差异再查注册表、HousePlacer 和邻居更新。

## 验证与交付

按工作区纪律选 1–3 套受影响测试并打包。配置引用可选 ConfigLoaderTest、StylePackTest，布局选 HouseGeneratorTest 或对应专测，回廊查 LibraryGalleryTest。验证连通、覆盖、引用及可替换性，避免锁死候选材料。只在用户要求或空间诊断需要时从根目录执行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/preview.ps1 -Building library -Seed 0 -SliceY 2
```

按问题选最小场景，详见预览指南的“预览房间、楼层和单个构件”。

- 单看烟囱或试配家具和窗先用灰色样板间，如 `.\scripts\preview.ps1 -Studio -Window window_wall_2 -Furniture desk_set -AtWindow -Chimney`。先打开 cutaway.png，再查清单与 plan.txt。去掉 AtWindow 对照正常选位。窗和烟囱固定，平顶仅作高度参照，最后仍须回目标建筑检查。用 pack.json 已登记的 ID，未放下时检查避窗和操作位。
- 九宫格伸缩用 `-Building library -Room library_gallery -Width 11 -Depth 15 -Storey 2 -SliceY 0`。Room 用普通结构 profile ID。单房间楼板统一在 Y=0。对照另一组奇偶净尺寸后，回整栋检查共享墙、挑空和楼梯。
- 室内布局看指定建筑的 `floor-N-top.png` 与 `floor-N-iso.png`，只含楼板及上方两格。
- 拆看已落地的构件，在同种子命令追加 `-Owner` 和 blocks.tsv 的精确 owner，例如 `component.library_reading_desk`。同来源会一起显示。

实际打开图片，指出哪个部位、哪组坐标支持结论。对比同输入的改前与改后，再选有代表性的变化输入。生成输出变化按 GENERATOR_VERSION 约定处理。回填施工账，交代已验内容、未验项及复现命令。离线流程止于编译，不自动部署或放置。
