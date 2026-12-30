# 线缆连接与敷设设计提案

一根九芯电缆在 Lattice 中只占一条 `Line`，有一条路径和两个外部线头。跨越等接入模组自行管理九芯的接法、用途与通断。线缆、线管和线槽中的连续隔间都使用同一个模型。

## 接线和敷设

`LineNetwork` 按服务端维度保存线路及接口间的物理连接。使用它的模组可以按施工需求选择操作。

| 操作 | Lattice 的处理 |
| --- | --- |
| 在分线盘上绑定设备 | 接入模组可创建一条空路径的隐藏线路，把两个线头分别接到设备和分线盘 |
| 敷设实体线路 | 安装后得到两个独立的自由线头。可以先挂牌、后接线 |
| 安装分支线夹 | 在线材的指定距离上安装带接口的附件。接入模组决定如何取电或传输 |
| 拔掉插头 | 解除这一对接口的连接，保留线路、路径和原来的线头 |
| 剪断线路 | 外侧线头和插接关系保持原样，切口生成两个新的自由线头 |

每个设备插口由设备身份和局部插口名确定。线头与分支接口各自有稳定身份。`Label` 可以记录显示文字和自定义字段。整条线、线头和沿途挂牌都可以有自己的标签，允许重名。更改标签只影响标识。

## 共用路径

`slots` 表示允许多少条独立敷设的线路并排经过。这个数字与电缆芯数无关。普通九芯电缆可以有零个槽位。已安装的两槽金属管可以有自己的接口和标签，同时容纳两条电缆。

`Section.Run` 保存世界坐标下的线形和可选挂点。`Section.Pass` 引用另一条线路的 ID、起止距离及槽位。每条线可以交替使用独立路径和共用区间。允许反向穿入、多层嵌套和相邻区间复用槽位。提交前检查路径连续性、容纳循环及槽位冲突。

一根电缆从 A 端量起，贴地 6 m、穿墙 4 m，在管道的 32 m 处进入、8 m 处离开，最后悬垂 8 m。安装长度合计 42 m。在电缆第 18 m 处剪断时，切口在管道的 32 − (18 − 10) = 24 m 处。电缆的两段分别保留 18 m 与 24 m。管内其他线路保持原位。

## 固定预装

```java
var span = Line.create(carrierType, radius, route).withSlots(1).enclosed();
var insert = new LinePreset(0, LinePreset.Mode.FIXED,
        sections -> Line.create(conductorType, 0, sections));
network.install(span, List.of(insert));
```

载体和固定线在同一次提交中安装。单槽载体的唯一槽位编号为 0。`enclosed()` 让载体负责槽内部分的外观。服务端用 `fixedInsert(span.id(), 0)` 查询导线，用 `reshape` 一次更新多跨曲线和导线。要拆除固定线，请拆除整跨载体，相关接头随之释放。

## 双接口附件

在固定导线上安装一只附件。示例占用槽位 0 中距 A 端 9 到 11 格的区间，中心位于第 10 格。两侧各需留出一段导线。

```java
var device = Line.Attachment.inline(deviceType, 0, 10, 2);
var fitted = network.attach(span, device);
var station = network.path(span.id()).project(contactPoint);
var wire = network.fixedInsertAt(span.id(), 0, station);
var restored = network.detach(fitted, device);
```

载体保持原有身份。附件占用闭区间，在这个区间内查询导线返回空。两个接口沿 A 到 B 的方向分别连接两侧导线，接口间的传输规则由使用方提供。每次安装或拆卸只发布一次变更。调整线形后按最新的载体和附件记录操作，附件中心按相对位置移动，自身长度保持不变。用 `LineViews.registerInline` 注册载体类型，可在安装附件期间接收 `INLINE` 标记。线路存档格式为第 3 版。

## 方块线槽和自动穿线

方块通过 `LineBlocks` 的 NeoForge 能力按隔间提供线路模板。宿主在放置或首次使用时请求安装。连续、开口对齐且规格相同的已加载区段合并为一条线路。直线部分共用首尾两个采样点，普通线槽可以使用方块状态提供模板。

改造方块线槽时，参见[线槽改向、出线孔与斜槽](../guides/line-trays.md)。

实际拆除或更换槽体时，宿主通知 `LineBlocks` 释放受影响的区间。原来经过这段槽体的线保留原有线形、长度与接线。区块卸载时保留安装记录。

`LinePull` 从指定入口沿可穿行的线路、已接合的端口和分支接口寻找通往接收端的最短可用径路。仅仅交叉、共用挂点或碰巧相邻的线路保持独立。接入模组可以在预览后核算用量，安装时重新检查槽位。已安装路线按实际经过的区间保存。

## 线路分段数据

在两端的公共初始化阶段注册 `LineData`。同一条线可同时保存多个独立数据项。示例中每次连续经过一个 X/Z 区块有 16 个两位冰量值，共用 4 字节。温度沿全线每格取一个样本，默认值为 20。

```java
var ice = LineData.register(ResourceLocation.parse("example:ice"),
        LineData.packed(16, 2).track(carrierType, 32).persistent().synchronizedToClient());
var heat = LineData.register(ResourceLocation.parse("example:heat"),
        LineData.perLength(1, 8).defaultValue(20).persistent());
```

`packed` 按区块内实际弧长等分。线路折返时，每次经过同一区块都有独立的 `Part.visit()` 编号。`perLength` 从 A 端连续计距，以采样段中点所属区块保存数值，只有末段可以短于指定长度。位宽支持 1～32，每段全为默认值时释放数值存储。

```java
var grades = network.data(line.id(), ice);
grades.set(2.5, 3);
int grade = grades.get(worldPoint);
grades.visit(from, to, (part, slot) -> {
    double distance = part.distance(slot, part.random(slot).nextDouble(.1, .9));
    if (distance < Math.min(from, to) || distance > Math.max(from, to)) return;
    if (part.get(slot) > 0) {
        part.set(slot, 0);
        part.signal(1 << slot);
    }
});
```

示例假定线长至少 2.5 格，且起止距离都在线上。`visit` 按走行顺序访问首尾所在的采样段及中间各段。示例额外检查段内固定随机点，扫过该点才清零。只想处理已加载区域时检查 `part.loaded()`。

宿主调用 `network.forEachDue(ice, level.getGameTime(), part -> { ... })` 推进模拟。这里的 32 表示每个已加载区块每 32 游戏刻轮到一次。宿主自行决定是否调用、如何更新和是否补算停用时间。直接读写某个距离无需开启周期调度。

持久化值在维度的 `lattice_line_samples` 中单独保存。标签和插接变化保留数值，替换路径或移除线路会清空相应数据。修改采样布局时请使用新的数据项 ID。

客户端用 `ice.client(lineId, path)` 读取当前追踪的值，传入完整且方向相同的中心线。每个区块只发送勾选同步的数据项，变更在刻末合并。单次经过的同步数值上限为 512 KiB，较大的区块批次自动分页。`part.signal` 的标志位按位或合并，客户端在本刻结束前通过 `part.flags()` 读取。存档和新订阅的快照仅含当前数值。

## 局部查询与验证

空间索引沿线路覆盖的区块建立。10 km 直线在水平面从 (0.5, 0.5) 到 (6000.5, 8000.5) 时，中心线经过 876 个区块。实际登记还会计入线径。在中部选线或剪线可以直接使用已保存的几何。接入模组可订阅提交后的变化，或查询移动接触体与线路相遇的时间区间。

开发环境可以用 `/lattice_cable demo 18` 预览 42 m 算例的剪断结果，用 `/lattice_cable ground 12` 预览前方 12 格的贴地线形。两个命令都只生成临时预览。

## 机柜接入与束线

方块通过 `LineEntry.CAPABILITY` 接收线种、插头类型、接近面、局部点击位置和可选插口名。机柜选择插口，给出从入口到插口的局部折点。装线时按首尾方向解析路径，安装成功后把线头插到对应插口。柜内需要共用理线通道时，在路径上指定一段 `LineEntry.Lane`，由宿主管理通道和槽位。

设备安装时用 `LineNetwork.installSocket` 登记 `LineSocket`，提供插口地址、接受的插头类型、插合点世界坐标和朝外法向。线头的 `Line.End.fitting` 与插口使用相同的类型标识，例如网线用 RJ45，光纤用 LC。连接时校验类型，拔线保留插头，拆设备时调用 `removeSocket` 释放连接。区块卸载时保留登记。

测试机柜左右各有一条带 36 个槽位的竖向 `Line`。每个模块的两排插口各占六个位置。三层模块共用同一侧通道，线到达对应高度后分到各自的插口。`Section.Pass` 可记录单位为格的世界坐标偏移，整段等量平移，正穿、反穿、剪开和拆槽后都保留各自的位置。

## 显示线路与标签

通用初始化时用 `LineViews.register` 选择公开显示的线种。客户端初始化时在 `LineRenderers` 注册线缆和标签渲染器。可继承 `DefaultLineRenderer` 调整护套和标记环，直接复用 `DefaultLabelRenderer` 显示准星指向的标签。线头和沿途挂牌优先，其他位置显示线身标签。服务端按附近区段同步几何与可见文字，标签自定义字段和设备插口身份留在服务端。

用 `LineViews.registerSockets` 选择公开的插口类型，再用 `LineRenderers.registerInterface` 为同一类型注册 `DefaultInterfaceRenderer`。可分别重写 `socket` 和 `plug`。空插座单独显示，插拔时更新对应插头和面板的占用状态。

线身先合并连续直段，再与接头共用单位模型。每个实例缓存 12 个浮点数表示相对局部原点的变换，另存颜色和光照。已有 NeoKuayue 风格矩阵缓存可通过 `Mesh.instances` 传入列主序的 4×4 矩阵和每个实例的 0 至 15 亮度值。

客户端按优先级选择可用的 `LineRenderBackend`。带 Create 适配模块时，Flywheel 在当前世界可用就接管提交（优先级 100）。关闭 Flywheel 或单独使用核心模块时，内置 OpenGL 后端按区段批量实例化（优先级 0）。切换时复用缓存，先释放原后端的实例。

在 `contentTesting` 的创造模式「功能方块」中取出机柜、网线盘、光纤盘和标签。测试网线外径为 6.8 毫米，光纤外径为 3 毫米，按一格一米换算。

- 手持线盘依次右键两个端点。同列机柜之间的跳线走柜内通道。手持线盘潜行右键空气可撤销起点，空闲时循环切换直拉、悬垂、贴地、穿管和穿槽。穿槽时依次选择两端槽口。
- 用铁砧给测试标签改名。瞄准线头或它的薄片右键，只改这一端的编号。潜行右键取下薄片。线身中段的挂牌可单独安装和移除，空手瞄准即可读标签。
- 每个有标识的线头都在护套后显示双面薄片，横向线头向上伸出，垂下的线头向侧面伸出。近处可直接读编号，长文字用准星查看全文。薄片跟随线头，拔出后仍保留当端标签。
- 满配机房测试用三排共 21 柜，每柜 72 个插口，共 756 根柜间线缆。每柜连接前后两柜，首尾柜的回线沿 U 形顶部线槽使用独立槽位。
