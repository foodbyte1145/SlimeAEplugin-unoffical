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
代码部分由[养坤场管理员](https://github.com/ykcgly)提供  
由[食物字节](https://github.com/foodbyte1145)与`xineloveni`提供功能测试与bug筛查。

> [!NOTE]
> 在该优化项目中
> 95%以上代码均由ai提供！（仅针对新增代码）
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

## 前置

| 插件 | 说明 |
| --- | --- |
| [Slimefun4](https://resources.guizhanss.com/plugin/Slimefun4) | 必需 |
| [鬼斩前置库 GuizhanLibPlugin](https://resources.guizhanss.com/plugin/GuizhanLibPlugin) | 必需 |
| [GuguSlimefunLib](https://resources.guizhanss.com/plugin/GuguSlimefunLib) | 必需 |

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

## 构建

```bash
./gradlew clean build
```

产物：`build/libs/SlimeAE-<version>.jar`（Java 17+，Gradle 9.8 wrapper 自动下载）。

部分扩展依赖（蓬松机器、网络拓展等）以本地 `lib/*.jar` 形式提供，编译期使用，运行时按服务器实际安装的插件接入。

### 自动化

GitHub Actions 使用 **Temurin JDK 21**：推送到 `main` 或提交面向 `main` 的 Pull Request 时，自动运行测试和完整构建，并把构建出的插件 JAR 上传为 Actions 产物；也可以在 Actions 页面手动触发。

向 `main` 推送新的 `gradle.properties` 中 `version` 后，会自动创建 `v<version>` 标签并发布附带构建后 JAR 的 GitHub Release；如果该标签已存在则跳过，避免重复发布。

## 下载

[![构建状态](https://builds.guizhanss.com/api/badge/balugaq/SlimeAE/master/latest)](https://builds.guizhanss.com/balugaq/SlimeAE/master)

## 许可

[MIT](LICENSE) © 2024 Ddggdd135

## 感谢

感谢 Zombie_2333, balugaq 帮忙测试并完善插件。

感谢 **myallworld.top** 的服主提供的测试环境。
