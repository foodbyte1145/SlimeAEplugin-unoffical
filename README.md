# SlimeAE

![](https://cdn.jsdelivr.net/gh/TimetownDev/SlimeAE@master/imgs/SlimeAE.png)

SlimeAE 是一个 Slimefun 附属插件：新增完整的 ME 存储网络——上百种设备与终端、自动合成系统、世界矿石生成，让玩家获取与mod版ae近似的体验。  
可接入 10 余个其他附属。兼容无尽，逻辑工艺等的大型配方。

原项目地址：[TimetownDev/SlimeAE](https://github.com/TimetownDev/SlimeAE)（本仓库为维护分支）

> [!TIP]
> 使用前建议在配置文件中将`independent-pool`设置为`true`以使用独立数据库。
> 迁移为独立数据库的说明参考[参数说明](#参数说明)

## 项目说明

原版ae早已停止更新，最近一次更新已经是8个月前  
而ea作为一个非常强大的附属依然被众多玩家与腐竹所选择。  
但是其孱弱的性能以及成堆的bug使得玩家使用体验大幅下降。  
为此，就有了本仓库。
代码部分由[**养坤场管理员**](https://github.com/ykcgly)提供  
由[**食物字节**](https://github.com/foodbyte1145)与**芝士蛋糕**`xineloveni`提供功能测试与bug筛查。

> [!NOTE]
> 如果你遇到问题或者是有好的想法，可以在[反馈提交入口](https://github.com/foodbyte1145/SlimeAEplugin-unoffical/issues)提个issue
> 当然如果你有能力，欢迎给本仓库提个pr。awa

### 新增功能、优化以及bug修复

1. 大幅优化了机器性能。
2. 优化了编码样板的体验。
3. 新增合成任务完成提示。
4. 新增样板检查功能，用于检查无效以及重复样板。
5. 大幅优化了终端性能。
6. 修复了流程配方样板接口可以被错误放入样板的问题。
7. 修复了一些物品复制与吞物bug。
8. 优化了数据储存方式，支持储存复杂nbt物品。
9. 修复了终端ui可以被扣下的问题。
10. 简化了样板数据储存结构。
11. 取消了默认的矿物自然生成设置。
12. 新增`流程配方管理器`，用于管理流程配方。
13. 新增`量子io端口`，用于快速将盘内物品转移带量子中。
14. 优化样板管理器样板存入逻辑。
15. 新增`创世计算单元`(用于调试)，`无限并行单元`。
16. 修改了各种分子装配室的颜色，增加其辨识度。
17. 新增配方预加载机制，提升性能。
18. 解禁`me单元`，现在其功能与[网络单元](https://slimefun-addons-wiki.guizhanss.cn/networks/network-nodes/network-cell)类似。
19. 新增耗电机制，各机器耗电均可在配置文件配置。机制**默认启用**！更新到1.35版本以上的服务器可以删除原配置文件重新生成即可使用耗电机制。

## 前置

服务器须使用 **Java 21 或更高版本**，并满足所用 Paper 和 Slimefun 构建的运行要求。在旧服升级插件前，请先确认服务端支持对应的 Java 版本。Java 17 无法加载此构建。

| 插件 | 说明 |
| --- | --- |
| [Slimefun4](https://resources.guizhanss.com/plugin/Slimefun4) | 必需 |
| [鬼斩前置库 GuizhanLibPlugin](https://resources.guizhanss.com/plugin/GuizhanLibPlugin) | 必需 |
| [网络扩展](https://resources.guizhanss.com/plugin/NetworksExpansion) | 可选 |

### 可联动扩展（可选）

安装后自动接入，缺失时对应功能停用：

- [无尽贪婪（InfinityExpansion）](https://resources.guizhanss.com/plugin/InfinityExpansion)
- [蓬松机器（FluffyMachines）](https://resources.guizhanss.com/plugin/FluffyMachines)
- [网络（Networks / Networks-Changed）](https://resources.guizhanss.com/plugin/Networks)
- [网络拓展（NetworksExpansion）](https://resources.guizhanss.com/plugin/NetworksExpansion)
- [末地科技（TranscEndence）](https://resources.guizhanss.com/plugin/TranscEndence)
- [更好的粘液书（JustEnoughGuide）](https://resources.guizhanss.com/plugin/JustEnoughGuide)
- [星系（Galactifun）](https://resources.guizhanss.com/plugin/Galactifun)
- [黑曜石科技（ObsidianExpansion）](https://resources.guizhanss.com/plugin/Obsidian-Armor)
- [异域花园（ExoticGarden）](https://resources.guizhanss.com/plugin/ExoticGardenComplex)
- [逻辑工艺（LogiTech）](https://resources.guizhanss.com/plugin/LogiTech)
- [乱序技艺（FinalTECH-Changed）](https://resources.guizhanss.com/plugin/FinalTECH-Changed)

## 自动合成下单

| 终端 | 按批次下单（默认） | 按成品数量下单 |
| --- | --- | --- |
| ME合成计划终端 | 点击所需样板 | Shift + 点击样板 |
| ME综合终端 | 右键点击物品 | Shift + 右键点击物品 |

ME综合终端中，左键仍用于取物。同一物品有多张可用样板时，先选定一张再输入数量。两种终端都会沿用所选样板生产成品，前置材料可以由多张样板共同供应。

成品数量指任务完成后库存的**净增加量**，会计入前置步骤消耗或额外产出的同种物品。例如每批净增 4 个，输入 `101` 个会安排 26 批，预计净增 104 个。合成卡和 ME合成触发器也按净增量补货，可以组合多张成品样板。

样板中会返还的模具可以循环使用。若模具要到后续工序才返还，任务会分轮投料。若同一道工序等量返还模具，任务可按设备能力借用库存里的多余模具并行生产，结束时一并归还。

在聊天栏输入正整数，或输入 `cancel` 取消。计算期间聊天栏会显示「计算中...」，结果返回时显示计算耗时（毫秒）。预览时不扣料，点击「确认」才会复核库存并启动任务。

缺料时，聊天栏会逐项列出所缺材料和数量。若能完成部分订单，可点击「尽可能合成」查看缩单预览，再决定是否确认。若一批也无法完成，将自动返回终端。

已启动的合成任务被取消或意外中断时，在线的下单玩家会收到红色弹窗，例如「任务中断！原因：手动取消」，并听到铁砧落地声。取消时如果还有设备正在处理材料，提示会等到任务停止后发出。暂时断电、等待区块加载或正常挂起不会触发中断提示。

## 命令

主命令 `/ae`（别名 `/SlimeAE`），子命令：

| 子命令 | 说明 |
| --- | --- |
| `/ae help` | 查看帮助 |
| `/ae viewitems` | 查看存储元件中的物品 |
| `/ae uuid` | 获取存储元件的 UUID |
| `/ae applyuuid` | 修改存储元件的 UUID（OP） |
| `/ae cleardata` | 清空存储元件的数据（OP） |
| `/ae savedata` | 保存 AE 数据（OP） |
| `/ae reload` | 重新加载配置文件（OP） |
| `/ae status` | 查看网络/任务状态 |
| `/ae migrate` | 数据库迁移（v2 → v3） |
| `/ae rollback` | 回滚 v3 数据库到 v2 |
| `/ae repair` | 修复数据库 |
| `/ae export` / `/ae import` | 导出/导入数据 |

### 参数说明

| 命令 | 说明 |
|-----|-------|
| /ae export <元件的uuid> | 导出某个存储单元的数据 |
| /ae import <文件名> | 从导出目录导入一个.json文件 |
| /ae export-all | 导出所有元件的数据，一般用于数据库迁移 |
| /ae import-all | 导入导出目录下全部的.json文件 |

## 配置

首次启动后生成 `plugins/SlimeAEPlugin/config.yml`，常用项：

- `auto-update`：自动更新（默认关闭）注意：为了防止数据丢失，更新请前务必留意说明！
- `auto-crafting.*`：自动合成任务数上限、并行度、持久化
- `world-gen.enable-ore-gen`：世界矿石生成开关，默认`false`，因为没什么用并且会造成一些额外性能消耗..
- `reskin-machine.*`：ME 材质转换机开关与黑名单
- `storage.*`：数据库（sqlite/mysql）、备份与日志保留策略
- `network.storage-load-batch-size` 控制元件后台加载每批最多处理的库存行数，默认 128，范围 1～512。批次也会在约 8 毫秒后让出读取名额。

升级后，旧配置 `network.storage-max-custom-templates-per-cell` 自动失效。超过 2048 种 CUSTOM 模板的元件可以直接重新加载，无需清理数据。库存和过滤器全部读完后才会一起上线。

读取失败的元件会显示红色提示，其他正常元件仍可上线。模板连续三次解析失败后，驱动器每五分钟允许一次重试，成功后自动重新接入网络。请根据后台日志检查元件 UUID 和模板编号。`/ae clean customdata` 会删除该元件的全部 CUSTOM 物品，不能用于解除旧上限。

若后台提示「同一元件的多个模板解析为相同物品」，说明该元件存在多个 `tpl_id` 反序列化为同一物品（历史 MIME 换行或坏转义导致）。先备份数据库并执行 `/ae savedata`，再运行 `/ae repair --level=5 --dry-run --cell=<元件UUID>` 查看合并明细，确认无误后去掉 `--dry-run` 执行合并；命令会在事务中把重复行的数量合并到主 `tpl_id`、保持总量守恒，并自动清缓存与复位熔断，不会删除模板表记录。`--cell` 省略时检查全库。新写入的 CUSTOM 模板已统一归一化哈希并做内容级查重，避免再次产生重复。

## 构建

安装 JDK 21 后，Gradle Wrapper 会用 Java 21 工具链编译插件和运行测试。

```bash
./gradlew clean build
```

构建成功后，插件位于 `build/libs/SlimeAE-<version>.jar`。

部分扩展依赖（蓬松机器、网络拓展等）以本地 `lib/*.jar` 形式提供，编译期使用，运行时按服务器实际安装的插件接入。

## 许可

[MIT](LICENSE) © 2024 Ddggdd135

## 感谢

感谢 Zombie_2333, balugaq 帮忙测试并完善插件。

感谢 **myallworld.top** 的服主提供的测试环境。
