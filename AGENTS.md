# 建筑生成 MOD 开发工作区

## 当前范围

- 目标是 Minecraft 1.21.1 + NeoForge 的程序化地表住宅 MOD。
- 当前只设计住宅，不参考其他建筑类型；详细施工流程见 `设计/住宅详细施工流程方案.md`。
- 已实现占位闭环：`/buildgen generate <category> <style> [seed]`，当前仅注册 `residential` / `plains`；无种子每次随机，显式种子用于复现；只做结构式命令放置，不做自然生成、地形选址或地形修整。正式阶段 A–F（房间生长、共墙、L/T、门图、直行与旋转楼梯、挑空、悬挑、柱梁、逐层屋顶、家具照明）尚未实现。
- 首版为小型/中型、1～3 层的中世纪住宅，风格由 `StyleProfile` 提供且只保证原版材质；挑空与露台稀有，承重柱不得进入室内净空间。
- 上层平面采用底层真实投影的有限外扩边界，悬挑必须有连续支撑，不再采用“高层必须小于低层”的规则。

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
