# 配置入口

核对生产配置时，以 [mod/src/main/resources/buildgen/configs/](../../mod/src/main/resources/buildgen/configs/) 这棵源资源树为准。改前先读 [工作区纪律](../../AGENTS.md)、[施工账](../改动记录/README.md)、[复用清单](../代码底座与复用清单.md) 与 [路径树](../配置路径树规划.md)。改配置还须对照 [字段指南](../配置指南-风格包与建筑.md) 的相关章节和实际文件。

## 按任务选读

| 想做什么 | 先读 | 实际样例 |
|---|---|---|
| 新增或改一栋建筑 | [造房 Skill](../../.agents/skills/buildgen-building/SKILL.md)，字段指南第 7 节 | [小屋](../../mod/src/main/resources/buildgen/configs/building/residential/small_house.json)、[藏书厅](../../mod/src/main/resources/buildgen/configs/building/public/library.json) |
| 画窗、烟囱、家具或柜子 | [构件家具与柜子](构件家具与柜子.md)，字段指南第 3、11 节 | [书桌](../../mod/src/main/resources/buildgen/configs/styles/plains/furniture/desk_set.json)、[柜子逐行示例](柜子逐行示例.md) |
| 判断楼梯厚边、坐向、讲台操作位和 MOD 差异 | [朝向与状态](朝向与状态.md) | [状态映射](../../mod/src/main/resources/buildgen/configs/state_mappings.json)、[阅读桌](../../mod/src/main/resources/buildgen/configs/styles/plains/furniture/library_reading_desk.json) |
| 调整房间尺寸、墙面、挑空和手绘屋顶 | [房间与屋顶](房间与屋顶.md)，字段指南第 4、7.1 节 | [图书馆回廊](../../mod/src/main/resources/buildgen/configs/styles/plains/room_structures/library_gallery.json) |
| 窗户烟囱选址、结构避让 | [构件设计](../构件设计-窗户与烟囱.md) | [烟囱](../../mod/src/main/resources/buildgen/configs/styles/plains/components/chimney.json) |
| 棚屋内容与普通室内家具的区别 | [棚屋家具](棚屋家具.md) | [铁匠铺](../../mod/src/main/resources/buildgen/configs/building/blacksmith/blacksmith.json) |
| 灯具与算法装饰 | 字段指南第 0、3.7、3.8、7、11、12 节 | [屋面树叶](../../mod/src/main/resources/buildgen/configs/styles/plains/decorations/roof_foliage.json) |
| 验证组合、查看选位 | [预览指南](../预览器使用.md) | 灰色样板间 → 单房间 → 实际建筑的分层图和编译清单，按问题选择 |

## 按文件找归属

- [building](../../mod/src/main/resources/buildgen/configs/building/) 管建筑 ID、功能、房间程序和屋面规则。[rooms](../../mod/src/main/resources/buildgen/configs/rooms/) 是可复用的房间预设，[content](../../mod/src/main/resources/buildgen/configs/content/) 是建筑引用的内容。房间实例 ID、房间类型和结构 profile 可以各不相同。
- [styles/plains/pack.json](../../mod/src/main/resources/buildgen/configs/styles/plains/pack.json) 是模板索引。新增风格模板须登记并找到引用它的宿主。建筑入口由加载器发现，不能把建筑 ID 填入风格组件清单。
- [风格材料](../../mod/src/main/resources/buildgen/configs/styles/plains/material.json)、[公共材料](../../mod/src/main/resources/buildgen/configs/materials/common.json)、[颜色族](../../mod/src/main/resources/buildgen/configs/colors.json) 和状态映射分工不同。只改模板朝向时不调整公共材料。
- [测试资源](../../mod/src/test/resources/) 用于验证解析和几何。仓库根的增量包、压缩包、设计稿、调研、施工记录和 build 输出均不作为运行时配置源。实例 config 目录不在本次维护范围。

## 配置可读性建议

先沿 ID 找到一条完整引用链，再在同一份样例上修改。新写的复杂层表建议依次排列身份与安放、定位与限制、字符定义、候选与层表。grid 每行一个字符串并保持等宽，非直观的字形在文档解释。JSON 中不要塞注释或未实现的说明字段。

保留现有数组次序、构件声明次序、通配映射次序和权重。部分顺序参与候选选择与相同种子的复现。仅做说明整理时不应顺手排序或转换配置格式。遇到多种等价写法，先查加载器规范化结果。
