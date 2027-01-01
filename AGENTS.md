# AGENTS.md — SlimeAE 操作契约

> 本文件是 AI 编程助手与本仓库开发者的**操作契约**。所有改动（代码、构建、文档）均须遵守本文约定；当本文与代码冲突时，以代码为准并向开发者报告差异。

## TL;DR（太长了不看）

1. 本仓库是 **Minecraft Paper + Slimefun4 附属插件**（Java 21 目标 / Gradle Kotlin DSL / Shadow），所有改动必须通过 `./gradlew clean build` 验收后才能提交，禁止提交未编译验证的代码。
2. 玩家可见文案散落在代码中，项目没有统一的 lang 目录。颜色处理走 `utils.ColorService`，日志一律走 `getLogger()`。**禁止** `System.out.println`、改动已注册的 Slimefun 物品 ID 或执行 `git push -f`。
3. 功能分支合入 `main`（origin 默认分支）。提交信息遵循 Conventional Commits（`feat:`/`fix:`/`docs:`/`refactor:`/`chore:`）。
4. 样式/视觉类改动由开发者目视确认，AI 只做静态核对（编译 + grep + YAML 解析），不启动浏览器或截图工具。

---

## 1. 项目身份与边界

| 维度 | 事实 |
| --- | --- |
| 定位 | Minecraft Paper 服务器插件，**Slimefun4 附属**：AE 风格的 ME 存储网络（控制器、终端、总线、存储元件、自动合成） |
| 入口类 | `me.ddggdd135.slimeae.SlimeAEPlugin`（`extends JavaPlugin implements SlimefunAddon`） |
| 版本目标 | 编译目标 Java 21（`options.release = 21`）、Paper 1.20.1 API、Slimefun4 2025.1.2、`api-version: 1.16` |
| 仓库策略 | `origin` 指向 `foodbyte1145/SlimeAEplugin-unoffical`。当前工作副本未配置 `upstream`，原项目为 `TimetownDev/SlimeAE`。推送由开发者执行 |
| AI 职责范围 | 编写/修改功能代码、Bug 修复、构建/CI 维护、文档维护 |
| AI 不负责 | 发布版本、推送远端、git 历史改写 |

### 1.1 代码包地图（改代码前先定位）

| 包 | 职责 |
| --- | --- |
| `me.ddggdd135.slimeae`（根） | `SlimeAEPlugin` 主类：启动顺序、集成实例化、任务调度、命令注册 |
| `api.abstracts` | ME 物品与机器基类包括 `MEObject`、`MEBus`、`MEAdvancedBus`、`MEChainedBus`、`AEMachineBlock`、`Card` |
| `api.autocraft` | `CraftPlanner` 生成 `CraftPlan`，`CraftingSimulation` 试算复杂配方，`AutoCraftingTask` 执行任务，`CraftTypeRegistry` 管理配方类型映射，`CraftTaskSerializer` 负责序列化。详见 2.4 节 |
| `api.items` | `StorageCollection` 聚合各类 `IStorage`，`MEStorageCellCache` 缓存存储元件数据并标记变更 |
| `api.database.v3` | `V3DatabaseManager` 管理连接、变更日志、检查点、备份与 v2 → v3 迁移，`CraftTaskPersistence` 负责合成任务持久化 |
| `api.blockdata` / `api.interfaces` | 方块数据持久化（各总线/接口的 `*Data` + `*DataAdapter`）、能力接口 |
| `core` | `NetworkData` 管理全局网络索引、拓扑扫描及存储与配方刷新。`NetworkInfo` 保存单个网络的节点、存储、配方和合成任务队列 |
| `core.items` | `SlimeAEItemGroups.onSetup(this)` 注册分组，`SlimeAEItems.onSetup(this)` 注册物品和配方 |
| `core.slimefun` | `MEController`、`MEUnit`、`MEDrive`、`terminals.*`（`METerminal` 及 8 个子类）、`buses.*`（总线族）、`assembler.*`（分子装配室族）、`cards.*`、`tools.*`（含 `WirelessTerminal`） |
| `core.recipes` | 自定义配方类型：`WorldGeneratingRecipeType`、`BlockDestroyRecipeType` 等 |
| `core.generations` | 世界生成：`OreGenerator` + `SlimefunBlockPopulator` |
| `core.listeners` / `core.commands` | `BlockListener`、`NetworkListener` 等事件监听器，以及 `/SlimeAE`（别名 `/ae`）的 16 个子命令，含 `clean` 和 `cleardata` |
| `integrations` | 11 个 `*Integration` 类通过 `isLoaded()` 探测联动。涉及配方的联动另有 `*RecipeRegistration`，由 `RecipeUtils.init()` 按加载状态和配置调用 |
| `tasks` | 主线程运行 `NetworkTickerTask`（按需刷新拓扑、分帧重建存储和配方、推进设备与合成任务）及 `NetworkTimeConsumingTask`（调用节点的 `onNetworkTimeConsumingTick`）。`DataSavingTask` 和 `TaskBackupTask` 异步保存数据与备份合成任务 |

## 2. 技术栈与项目结构（事实核对）

- **构建**使用 Gradle Wrapper 9.8.0、Kotlin DSL 和 Shadow 9.6.1。默认任务为 `clean build`，版本取自 `gradle.properties` 的 `version`，产物为 `build/libs/SlimeAE-<version>.jar`。
- **打包**由 `shadowJar` 将 `org.bstats`、`com.zaxxer.hikari`、`net.byteflux.libby`、`de.tr7zw.changeme.nbtapi` 分别重定位到 `me.ddggdd135.slimeae.libs` 下的 `bstats`、`hikari`、`libby`、`nbtapi`。NBT-API 排除在 `minimize` 之外，避免裁掉反射加载的类。
- **依赖管理**以 `gradle/libs.versions.toml` 为主，仓库和依赖作用域在 `build.gradle.kts` 声明。新增或调整依赖先改版本目录。现有 JUnit BOM 和测试依赖直接在构建脚本中声明。`sqlite-jdbc` 和 `pinyin` 使用 `compileOnly`，主类没有通过 Libby 下载它们的启动步骤。
- **本地依赖**通过 `compileOnly` 加载 `lib/*.jar`（蓬松机器、网络拓展、末地科技、星系、黑曜石科技、异域花园、逻辑工艺、乱序技艺）。保留 `.gitignore` 中的 `!lib/*.jar`。
- **插件依赖**在 `src/main/resources/plugin.yml` 声明。`processResources` 展开 `version: '${version}'`。`depend` 仅含 `Slimefun`。`softdepend` 共 12 项，其中 `GuizhanLibPlugin` 在启动时强制检查，缺失或未启用会导致 SlimeAE 自行禁用。**勿动 `depend` 列表与物品 ID。**

### 2.1 启动顺序

新增初始化代码应按 `SlimeAEPlugin.onEnable()` 的实际顺序放入对应阶段。

1. 设置插件实例，创建 `NetworkData`、联动实例、任务对象、命令处理器和 `PinnedManager`，检查 `GuizhanLibPlugin`。
2. 调用 `GuguLibSupport.init(this)` 读取或创建服务器 UUID 并注册 `InventoryListener`，再调用 `reloadConfig0()`。根据 `StorageConfig` 构造 `V3DatabaseManager`。仅当 `auto-update` 开启且版本号以 `Build` 开头时，`tryUpdate()` 才会启动原项目的更新器。
3. 依次注册物品组、物品，调用 `RecipeUtils.init()`。注册方块、卡片、网络及已加载联动的监听器，记录联动状态。
4. 调用 `v3DatabaseManager.init()` 初始化数据库，再创建 `CraftTaskPersistence` 并调用 `initSchema()`。
5. 注册材质转换和 `ServerLoadEvent` 监听器，为已加载的世界添加 `SlimefunBlockPopulator`。服务器加载完成后，再等待 `recipe-resolve-delay-ticks`（默认 200 tick）才调用 `Pattern.markResolutionReady()`。
6. 启动四个定时任务，注册子命令，设置 `SlimeAE` 命令的执行器和补全器，最后初始化 bStats。

### 2.2 存储与保存

- `storage.independent-pool` 默认为 `false`。`ConnectionManagerFactory` 通过 `LegacyConnectionManager` 复用 Slimefun 连接池，实际数据库类型跟随 Slimefun。
- 开启独立连接池后，`storage.backend` 决定使用 SQLite（默认，读写连接均设置 WAL）或 MySQL。`storage.*` 还包含变更日志、检查点和备份配置。检测到旧数据时，`storage.migration-mode` 默认值 `auto` 触发迁移，手动模式提示执行 `/ae migrate`。
- `DataSavingTask` 的保存间隔取自顶层 `auto-save-period`（默认 300 秒），修改 `storage.auto-save-period` 不会改变该任务的调度间隔。`TaskBackupTask` 读取 `auto-crafting.persistence.backup-interval-seconds`（默认 60 秒，非正值关闭定期任务备份）。

### 2.3 CI 与发布

两个工作流均支持手动触发，使用 JDK 21，构建命令为 `./gradlew clean build --no-daemon --stacktrace`。

- `build.yml` 在推送到 `main` 或提交目标为 `main` 的 PR 时构建并上传 JAR。
- `release.yml` 在推送到 `main` 且变更涉及 `gradle.properties`、`build.gradle.kts` 或 `.github/workflows/release.yml` 时触发。工作流读取 `gradle.properties` 的版本号，若标签 `v<version>` 已存在则跳过构建和发布，否则构建并创建 GitHub Release。

### 2.4 自动合成规划与执行

**下单与数量**

- `MECraftPlanningTerminal` 和 `MEAllInOneTerminal` 共用 `TerminalCraftOrder`。默认输入批次，按住 Shift 下单时输入成品净增数量。手动订单锁定所选根样板，前置材料允许混用多张样板。成品预览按整条链计算，包含前置步骤消耗的目标物品、额外产物和整批余量。
- 缺料时 `NoEnoughMaterialsException` 携带缺口和可选数量。保留原订单，玩家点「尽可能合成」后重新规划并再次确认。预览和关闭预览均不扣料。
- 合成卡和触发器经 `NetworkUtils.requestRestock` 按净缺口补货，允许组合多个根样板。按网络与 `ItemKey` 去重，回调时复核来源、缺口和任务名额。`AutoCraftingTask.getCount()` 对手动订单表示实际根样板批次，对自动补货表示目标净增量，后者用 `getTarget()` 标识。

**快照与规划**

- 主线程先申请 `PLAN_ADMISSION`（最多 64 个在途请求），再取得 `NetworkInfo.PlanningSnapshot` 和 `StorageCollection.snapshotForPlanning()`。后台由 `ASYNC_PLAN_PERMITS` 限制为 2～4 个并发计算。回到主线程复核网络身份、刷新状态、配方代次和相关库存，最多重算一次。补货等待期间若已到货，放弃旧缺口，由来源重新判断。
- `NetworkInfo.RecipeRefreshState` 按接口坐标和样板槽位建立 `candidates`。只索引净产出为正的物品，`byOutput` 仅提供首选样板。使用完整 `ItemKey` 区分 NBT、PDC，保留配方内部空槽。真实设备按方块去重，后台只读已发布的能力数据。
- `CraftPlanner` 对无环、单候选且中间步骤为单产物的链按拓扑顺序汇总需求。多样板、返还和循环等复杂情况由 `CraftingSimulation` 显式栈试算，失败时回滚余额和步骤。严格试算失败后可模拟补齐基础材料来统计缺口，模拟物品不得入库。`IterativeCraftCalculator` 仅保留兼容入口，不恢复旧版 `match()` 回退。
- 数量运算使用 `Math.addExact`、`Math.multiplyExact` 和整数 `Math.ceilDiv`。单次规划、缺料模拟和缩单探测共享 `PlanningBudget` 的 100 万次工作额度，支持中断。每个模拟实例有 16 次换序与拆分重试，有限搜索不保证全局最优。用 `CraftPlanningException.Reason` 区分循环、设备不可用、溢出和预算耗尽等情况。

**实际扣料、执行与恢复**

- `CraftPlan.build` 按执行顺序先扣输入再记输出，按来源批次建立 `CraftStep` 实例间依赖。同一样板可出现多次，使用余料或副产物也要记录生产者。跨工序返还的模具按轮次复用，增殖配方必须有可用种子。
- `requiredMaterials` 是历史最大缺口对应的最低开工量，`requestedMaterials` 另含设备可利用的等量返还工具。`AutoCraftingTask.start()` 通过 `StorageCollection.takeInto` 记录实收量，额外工具不足时可降低并发。启动失败或取消只退实际持有量，部分入库失败只重试未接收的余量。
- `CraftStep.launchVirtual` 按实有材料限制投料，`rewindVirtual` 只退未完成的虚拟批次。真实设备通过 `IMERealCraftDevice.ownsCraft` 核对归属，`CookingAllocator` 交接失败只能退未投或已回收的材料。已投入外部机器的物品不能再次退款。
- `CraftTaskSerializer` 按步骤索引保存依赖，兼容缺少补货目标的旧存档。`CraftTaskPersistence` 按 `state_version` 条件写入和删除，重试时跳过已应用的版本。网络销毁和正常停服都要通过 `saveTemporaryItems` 移交临时库存余量，避免满仓退款丢失或重复发放。

## 3. 决策树

- **新增物品或机器**时，在 `core.slimefun` 及其子包选择相应的基类和能力接口（如 `MEObject`、`AEMachineBlock`、`MEBus` 或 `TickingBlock` 配合 `IMEObject`）。在 `SlimeAEItems` 定义并注册物品，使用 `SlimeAEItemGroups` 中的分组和 `SlimefunAERecipeTypes` 或标准 `RecipeType`。
- **新增自动合成设备**时，按设备行为实现 `IMECraftDevice` 的子接口 `IMERealCraftDevice` 或 `IMEVirtualCraftDevice`。新增配方类型时扩展 `CraftType`，通过 `RecipeUtils.registerType(...)` 更新 `CraftTypeRegistry` 和配方类型映射，并使旧配方索引失效。跨附属配方放在 `integrations.<Addon>RecipeRegistration`。
- **改动存储元件数据结构**时，同步核对 `MEStorageCellStorageData`、`MEStorageCellCache` 和 `V3StorageCellController`。过滤数据对应 `MEStorageCellFilterData` 与 `V3FilterController`。涉及表结构变化时更新 DDL 并提供兼容迁移，参考 `SchemaManager` 和 `MigrationV2ToV3`。禁止直接更换序列化格式而不处理旧数据。
- **改动方块数据**时，同步更新 `api.blockdata` 中对应的 `*Data` 和 `*DataAdapter`。例如 `MEAdvancedBusDataAdapter` 负责高级总线的方向数据。
- **新增子命令**时，继承 `api.SubCommand`，在 `SlimeAEPlugin.onEnable()` 中通过 `addSubCommand` 注册。新增权限写入 `plugin.yml` 的 `permissions`。
- **新增配置项**：加进 `src/main/resources/config.yml`（带中文注释），读取处集中且带默认值。
- **新增联动**时，在 `integrations` 编写 `XxxIntegration`，通过 `isLoaded()` 探测插件并在主类 `onEnable()` 中实例化。通过版本目录和 `build.gradle.kts` 添加 `compileOnly` 依赖（本地 JAR 放入 `lib/`），在 `plugin.yml` 补充 `softdepend`，在 `config.yml` 添加开关。需要联动配方时编写 `XxxRecipeRegistration`，在 `RecipeUtils.init()` 检查加载状态和开关后调用。
- **异常处理**覆盖主线程网络任务和后台保存、备份及数据库任务。捕获的异常要记日志，禁止吞掉。

## 4. CI 验收（提交前自查）

1. `./gradlew clean build` 全绿（含 `test`）。
2. `git status --short` 无意外文件；`build/`、`.gradle/` 已被忽略，`gradle/wrapper/gradle-wrapper.jar` 未被忽略（`git check-ignore` 为否）。
3. `git ls-files -s gradlew` 为 `100755`。
4. 修改工作流时，目标分支使用 `main`，调用 `./gradlew` 前执行 `chmod +x gradlew`，禁止裸调 `gradle`。
5. `plugin.yml` 版本占位符保持 `${version}`；禁止改回 `${project.version}`。

修改自动合成时，重点核对以下回归场景。

| 测试 | 验收要点 |
| --- | --- |
| `CraftPlannerTest` | 4096 步深链、10 万批订单、11 层 64 倍压缩溢出、多样板拆分、跨步骤返还。16 层共享图含 48 张配方，成功与缺料各自最多读取 192 次输入表。该计数衡量算法工作量，不能换算为服务器 TPS。 |
| `PlanningSnapshotTest`、`TerminalCraftOrderTest`、`MECraftingTriggerTest`、`RestockSourceTest` | 多样板顺序与设备去重、两个终端的下单单位、缺料缩单、补货来源复核。 |
| `AutoCraftingTaskReservationTest`、`AutoCraftingTaskDeviceTest`、`CraftTaskSuspensionTest` | 预览不扣料、库存变化、并行模具、真实设备交接、取消与重启恢复、退款失败后的幂等重试。 |

## 5. 红线

1. 不改动既有 Slimefun 物品 ID 与 `plugin.yml` 的 `name`/`main`。
2. 不引入新的私有 Maven 仓库。远程依赖使用公开源，新增依赖的坐标和版本记录在 `gradle/libs.versions.toml`。
3. 不删除或绕过 GuizhanLibPlugin 启动检查。
4. 不在主线程做数据库 IO（走 `api.database.v3` 的连接管理与后台策略）。
5. 不提交 `lib/` 之外的新二进制文件。保留已跟踪的 `gradle/wrapper/gradle-wrapper.jar` 和 `lib/*.jar` 的忽略例外，其他 JAR 一律忽略。
6. 不改写 git 历史；推送由开发者本人执行。

## 6. 兼容性与已知债务

- `CMILib`、`GuguSlimefunLib` 依赖已移除：`CMIMaterial` 显示用途改为 `utils.MaterialUtils`；GuguLib 最小闭包源码内嵌在 `libs.gugulib`，`GuguLibSupport` 沿用 `plugins/GuguSlimefunLib/server-uuid` 保证存档兼容；NBT-API 直接内嵌并 relocate 到 `libs.nbtapi`，MatLib 调用已改为纯 Bukkit API；内嵌类不使用 Lombok（1.18.36 在 JDK 25 下注解处理器崩溃），getter 均手写。
- **颜色解析统一走 `utils.ColorService`**，基于 Paper 提供的 Adventure（`MiniMessage` 和支持十六进制颜色的 `LegacyComponentSerializer`）。源码中既有 `<#RRGGBB>` 标签，也有 `&` 颜色码。消息使用 `ColorService.component(...)` 并传给 `sendMessage(Component)`，Slimefun 的 String 边界使用 `ColorService.asLegacyString(...)`，纯文本使用 `ColorService.stripColor(...)`。旧 `CMIChatColor`、`CMIColors`、`CMICustomColors` 已删除，勿再新增 CMIC 专属颜色语法。
- **跨版本兼容目标**是使用同一份 JAR 支持 MC 1.20.1～1.21.x 和 26.x。保持 `paper-api 1.20.1` 和 Java 21 编译基线。跨版本枚举变化统一走 `utils.VersionCompat`，粒子按候选名查找，附魔按注册键查找，勿直接引用 `Enchantment.LUCK` 或旧粒子别名。`libs.gugulib.libraries.version.Version` 能探测 26.x，遇到更高的未知版本时按已定义的最高版本处理。在 26.x 上运行需使用支持该版本的 Slimefun4 构建。
- **1.23 审查修复约定**：所有 journal 写入经 `JournalWriter.flushRows` 单队列串行化，整盘删除是 checkpoint 顺序边界；`server-uuid` 首次创建与读取统一派生；合成任务持久化使用单调 `state_version` 条件更新；元件冷加载走 `MEStorageCellCache.preloadAsync` 后台查询并回主线程发布；缓存统一通过 `core.slimefun.BoundedCache` 限界，活跃元件与未落盘变更受保护；`NetworkTickerTask` 所有网络共享最多 8ms 的单帧刷新预算并轮转，设备与合成任务按 `TickQueue` 分帧推进；异步规划只读取 `NetworkInfo.PlanningSnapshot` 同一代快照，且受 `PLAN_ADMISSION` 准入上限约束。勿绕过这些入口直接操作 `DirtyTracker`、菜单或静态缓存。
- `lib/*.jar` 是本地编译依赖，升级需手动更换对应 JAR。
- `onEnable()` 的数据库初始化仍含同步数据库操作。挂起任务恢复由 `CraftTaskPersistence.requestRestore()` 排队，后台读取后通过 `advanceRestores()` 在主线程按预算应用。后续改动须遵守第 5 节的主线程 I/O 约束。
- 部分管理命令检查 `slimeae.admin`，当前 `plugin.yml` 的 `permissions` 尚未声明该节点。`/ae clean` 和 `/ae cleardata` 共用 `slimeae.cleardata`。
- 语言文案未抽离，散落代码中；国际化为待办方向。
