# 手持单据

在客户端为已有物品注册一张有宽高的页面。主手拿着单据且副手空闲时双手展开，副手持单或双手各持物品时单手展示。物品保留原有的使用动作、物品栏模型和第三人称模型。

## 注册页面

在客户端的模组事件总线上监听 `FMLClientSetupEvent`，通过 `enqueueWork` 在主线程注册。每个物品绑定一个渲染器。以下示例用原版纸演示，实际接入时可换成自己的物品。

```java
import cn.kycraft.lattice.content.document.HandheldDocuments;
import net.minecraft.world.item.Items;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

final class PageClient {
    static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> HandheldDocuments.register(Items.PAPER, 400, 160, (stack, page) -> {
            page.fill(0, 0, page.width(), page.height(), 0xfffffdf5);
            page.line(20, 44, 380, 44, 2, 0xff152d63);
            page.text(stack.getHoverName().getString(), 20, 14, 360, 24, 0xff152d63);
        }));
    }
}
```

宽高是正整数，决定逻辑坐标范围和纸张比例。页面左上角为原点，向右、向下为正，负 Z 朝向读者。先画底色或用 `page.background(texture)` 铺满纹理，再画表格和文字。`page.text` 使用当前游戏字体，将一行文字等比缩放到指定区域并居中。

渲染时从传入的物品栈读取数据，这样同种物品可以显示不同内容。需要自定义绘制时使用 `page.pose()`、`page.buffers()` 和 `page.light()`。矩阵压栈与出栈要配对，缓冲区由调用方统一提交。

## 打开查阅界面

在自己的客户端使用动作中调用 `HandheldDocuments.inspect(stack)`。成功打开时返回 `true`。空物品栈或未绑定页面的物品返回 `false`，可继续执行原有动作。界面复制打开时的物品栈，使用同一个渲染器。滚轮以光标为中心缩放，按住左键拖动，Esc 关闭。

注册页面与 `SpecialRenderingRegistry` 共用物品绑定。若物品已绑定第一人称渲染器，请在原有渲染器中整合绘制逻辑。`ISpecialRenderingItem` 仍可用于指定双手显示的优先级。

下图来自跨越的路票物品。两种视图共用页面坐标和物品数据，手持时使用环境光，查阅时使用全亮光照。

| 双手展示 | 查阅界面 |
| --- | --- |
| ![第一人称手持路票](images/handheld-documents/held.png) | ![查阅同一张路票](images/handheld-documents/inspected.png) |
