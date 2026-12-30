# Handheld documents

Register a page with a width and height for an existing item on the client. A main-hand page uses both hands when the off hand is empty. A page in the off hand or alongside another item uses one hand. The item keeps its use action, inventory model and third-person model.

## Register a page

Listen for `FMLClientSetupEvent` on the client mod event bus and use `enqueueWork` to register on the main thread. Bind one renderer per item. The example uses vanilla paper. Substitute your own registered item as needed.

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

Width and height are positive integers that define the logical coordinate space and aspect ratio. The origin is the top left, with X increasing to the right, Y down and negative Z toward the reader. Start with a solid fill or cover the page with `page.background(texture)`. Add rules and text on top. The `page.text` helper centers one line in the supplied rectangle and scales the active game font uniformly to fit.

Read values from the stack passed to your renderer so that individual stacks can display different content. For custom drawing, use `page.pose()`, `page.buffers()` and `page.light()`. Balance pose pushes and pops and leave buffer flushing to the caller.

## Open the inspection screen

Call `HandheldDocuments.inspect(stack)` from your client-side use action. It returns `true` when the page opens. Empty stacks and items without a bound page return `false`, allowing the normal action to continue. The screen takes a snapshot of the stack and calls the same renderer. Scroll to zoom around the pointer, drag with the left mouse button to pan and press Esc to close.

Page registration shares item bindings with `SpecialRenderingRegistry`. For an item that already has a first-person renderer, integrate the drawing logic into that renderer. Use `ISpecialRenderingItem` to customize hand selection priority.

This KuaYue ticket uses the same page coordinates and item data in both views. The held page uses ambient light and the inspection screen uses full brightness.

| Two-handed view | Inspection screen |
| --- | --- |
| ![Holding the ticket in first person](images/handheld-documents/held.png) | ![Inspecting the same ticket](images/handheld-documents/inspected.png) |
