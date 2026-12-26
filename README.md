# RIA Xaero Map

RIA 服务器专用的 Xaero 世界地图/小地图附属，面向 Minecraft 26.2。

## 功能

- 卫星底图覆盖：RIA LiveAtlas/Dynmap `flat` 图层，作为 Xaero 地图的最底层
- 全屏地图上的 RIA 共鸣地标图标，可点击打开 RIA Wiki 卡片
- 世界边界、月建、共鸣地标、普通标记、铁路（线路 + 车站 + 私铁车站）独立开关
- 铁路相关图层合并为一个开关
- 工具栏图标使用 `11x12` PNG，未激活状态只对非透明像素加深灰色遮罩
- 小地图不渲染卫星底图；RIA 标记不进入 HUD/小地图，全屏地图仍显示
- 瓦片磁盘缓存，默认 30 天有效，缓存上限默认 8 GB
- 工具栏刷新按钮：删除当前视野瓦片缓存并重新请求

## 构建

需要 JDK 25、Gradle wrapper、Xaero 26.2 的本地 jar（见 `gradle.properties`）。

```bat
dev.bat clean build
```

产物：

```text
build/libs/ria-xaero-map-26.2-1.0.0.jar
```

## 安装

把 jar 放进实例的 `mods/`，并安装：

- Fabric Loader >= 0.17.0
- Fabric API 26.2
- Xaero's World Map >= 1.47.0
- Xaero's Minimap >= 26.6.0

## Diorama 支持

同一份 jar 也提供可选的 Diorama addon：

- 通过 `diorama` entrypoint 注册 `ria-markers` 图层；
- RIA 地标以 Diorama **map marker** 形式显示在 Diorama 地图和小地图上；
- 使用 marker 而不是 waypoint，因此不会在世界中生成/显示新的路径点；
- 图标固定为 11 GUI 像素并使用 11×12 原始像素图，缩放地图时保持固定屏幕尺寸；
- 不创建覆盖 Diorama 全屏地图的自定义 Screen，因此不会遮挡 Diorama 的拖拽和 UI。

Diorama addon API 的 marker 没有点击回调，因此原版 Diorama 全屏地图上目前只显示 RIA 地标；点击地标打开 Wiki 卡片仍使用 Xaero 地图界面。

## 版本兼容

正式构建提供两个独立 jar：

```text
dist/ria-xaero-map-26.2-1.0.0.jar
dist/ria-xaero-map-26.3-1.0.0.jar
```

26.3 构建使用 Fabric API `0.169.0+26.3` 和 Xaero 26.3 jars。  
不要混用：每个 jar 只在自己的 Minecraft 版本加载。

26.1 仍需要单独针对 26.1 的 Minecraft/Xaero jar 编译，仓库没有把未验证的版本写进兼容范围。

## 调试

配置在 `config/ria-xaero-map.json`。测试开关默认关闭：

- `debugAutoOpenMap`
- `debugWikiPage`
- `debugOfflineMarkers`

日志会保留：

```text
RIA tile cache hits=... misses=...
RIA tile requests=... pending=... textures=... uploaded=...
RIA base plan ...
RIA waypoint clicked ...
```

## License

MIT.
