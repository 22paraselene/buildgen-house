# 建筑生成 MOD 开发工作区

## 当前范围

- 目标是 Minecraft 1.21.1 + NeoForge 的程序化地表住宅 MOD。
- 当前只设计住宅，不参考其他建筑类型；详细施工流程见 `设计/住宅详细施工流程方案.md`。
- 当前已实现：命令、种子/复现、B1 户型、A2 净空间事务、外壳、门图与 `Passage`、真实直/旋梯、二层基础、窗、顶层坡屋顶。目标仍是小型/中型、1～3 层中世纪住宅，常见 1～2 层；三层当前降级为两层或一层。
- 墙/外壳只有一条生产路径：`RoomPlan`/`FloorPlan` → `CsgShellPlan.wallColumns` → `ShellBuilder.wallCells` → `HouseBlockPlanner`。旧 `structural - floor - shaft` 墙公式、按包围盒反推角柱和旧测试路径已删除，不留第二套实现或回退开关。
- S1（CSG 接管墙/外壳）已完成；S2/S3 未做且不默认推进。当前 2F 允许范围是整层 1F 结构投影，没有 2F 客厅/1F 一一对应、25% 受支撑外扩、2F 支撑柱/梁、露台/正式下层坡屋顶。
- 当前确认口径：楼梯只并 `LIVING`、不设独立楼梯间/圈层；入户门在客厅提交时提前固定；房间拼接与角柱维持现状；顶层檐口 1 格。屋顶仍有已知外观/几何问题，只登记为后续问题，不在当前范围扩写。
- 风格由 `StyleProfile`/`MaterialPalette` 注册，当前只保证原版材质；CSG 与住宅算法不得写死 `plains`，新增样式不复制生成器。
- 只做结构式命令放置，不做自然生成、地形选址或地形修整；家具、照明、挑空、露台、三层、正式悬挑支撑仍未实现。

## 目录约定

- `mod/`：NeoForge 源工程根目录，已含 Gradle wrapper、`build.gradle`、`settings.gradle`、`gradle.properties`、`src/main`、`src/test`；构建命令为 `mod\gradlew.bat build` 与 `mod\gradlew.bat test`。不要把源工程直接散放到 CurseForge 实例根目录。
- 临时脚本、测试日志、探针和调试输出统一放 `mod/build/tmp/`；任务结束清理。`mod/logs/` 与项目根 `logs/` 是实例/客户端运行日志，不手动搬；源码树和项目根不放临时文件。
- `开发参考/`：概念稿与外部参考，保持只读参考属性；唯一例外是用户明确要求修正的概念稿。
- `设计/`：住宅方案与参考代码索引。
- `docs/改动记录/README.md`：施工批次账；修改文件前先写批次，完成后补结果与验证口径。
- 实例自身的 `config/`、`logs/`、`options.txt` 等不是 MOD 源文件，不因设计任务修改。

## 工程事实

- 目标版本：MC 1.21.1，NeoForge 21.1.268，ModDevGradle 2.0.91，Gradle wrapper 8.14.2，Java toolchain 21。
- 标识：modid `buildgen`，group `com.buildgen`，主包 `com.buildgen`，主类 `com.buildgen.BuildGen`。
- 本机 `JAVA_HOME` 为空；构建前设置 `JAVA_HOME=C:\Program Files\Java\jdk-21`（JDK 21.0.8）。
- `maven.neoforged.net` 直连不可达；依赖解析需本机代理 `127.0.0.1:7897`，构建时传 `-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=7897`。
- 工程路径含中文；`mod/gradle.properties` 的 `org.gradle.jvmargs` 含 `-Dfile.encoding=GBK`，用于避开 Gradle 8.14.2 写 `@argfile` 与 JDK 启动器读取编码不一致导致的测试类 `ClassNotFound`。路径改为纯 ASCII 后可移除该参数。

## 工作与文档纪律

- 参考算法以整数方块格重新设计，不逐行翻译 JavaScript，不带入米制浮点、薄墙或其他建筑类型业务。
- 文档引用使用小节标题、函数名或类名，不使用行号；代码注释需要精确定位时才使用 `路径:行号`。
- 只运行与改动匹配的验证；没有实现代码时不编造构建或测试结果。
- 屋顶、2F、露台改动前必须运行 `scripts/preview.ps1`，逐张 `read_image` 检查 `mod/build/preview/seed-3/`、`seed-12/` 的预览图，并在报告写明看过哪些图；只跑测试不看图不算视觉验收。使用说明见 `docs/预览器使用.md`。
- 文档批次不跑 Gradle/test；代码改动只跑受影响套件 + `build -x test`，全量测试仅在用户明确要求时跑一次。
