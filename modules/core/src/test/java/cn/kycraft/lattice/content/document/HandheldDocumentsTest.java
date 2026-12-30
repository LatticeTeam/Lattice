package cn.kycraft.lattice.content.document;

import cn.kycraft.lattice.core.rendering.SpecialRenderingRegistry;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class HandheldDocumentsTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void ordinaryItemUsesOneBindingForBothViews() {
        var stack = new ItemStack(Items.PAPER);
        var calls = new AtomicInteger();
        MultiBufferSource buffers = type -> { throw new AssertionError("Unexpected buffer requested"); };
        HandheldDocuments.register(Items.PAPER, 400, 160, (item, page) -> {
            assertSame(stack, item);
            assertSame(buffers, page.buffers());
            assertEquals(400, page.width());
            assertEquals(160, page.height());
            assertEquals(123, page.light());
            calls.incrementAndGet();
        });
        var renderer = SpecialRenderingRegistry.rendererFor(Items.PAPER);
        assertTrue(renderer instanceof HandheldDocuments.Paper);
        var paper = (HandheldDocuments.Paper) renderer;
        paper.renderItem(stack, buffers, new PoseStack(), 123);
        paper.draw(stack, new PoseStack(), buffers, 123);
        assertEquals(2, calls.get());
        assertThrows(IllegalStateException.class,
                () -> HandheldDocuments.register(Items.PAPER, 10, 20, (s, p) -> {}));
        assertSame(renderer, SpecialRenderingRegistry.rendererFor(Items.PAPER));
    }

    @Test
    void invalidDimensionsAndUnboundStacksLeaveVanillaItemsAlone() {
        assertThrows(IllegalArgumentException.class,
                () -> HandheldDocuments.register(Items.STICK, 0, 1, (s, p) -> {}));
        assertThrows(IllegalArgumentException.class,
                () -> HandheldDocuments.register(Items.STICK, 1, -1, (s, p) -> {}));
        assertNull(SpecialRenderingRegistry.rendererFor(Items.STICK));
        assertFalse(HandheldDocuments.inspect(new ItemStack(Items.STICK)));
        assertFalse(HandheldDocuments.inspect(ItemStack.EMPTY));
    }

    @Test
    void pageRegistrationRespectsExistingSpecialRenderers() {
        var existing = new DocumentItemRenderer();
        SpecialRenderingRegistry.register(Items.BOOK, existing);
        assertThrows(IllegalStateException.class,
                () -> HandheldDocuments.register(Items.BOOK, 40, 60, (s, p) -> {}));
        assertSame(existing, SpecialRenderingRegistry.rendererFor(Items.BOOK));
        assertFalse(HandheldDocuments.inspect(new ItemStack(Items.BOOK)));
    }

    @Test
    void portraitAndLandscapeKeepTheirAspectRatioAndBottomEdge() {
        checkPose(400, 160);
        checkPose(160, 400);
        checkPose(128, 128);
    }

    private static void checkPose(int width, int height) {
        Matrix4f matrix = new Matrix4f();
        var paper = new HandheldDocuments.Paper(width, height,
                (stack, page) -> matrix.set(page.pose().last().pose()));
        paper.renderItem(new ItemStack(Items.PAPER), type -> null, new PoseStack(), 0);
        var topLeft = matrix.transformPosition(new Vector3f());
        var bottomRight = matrix.transformPosition(new Vector3f(width, height, 0));
        assertEquals(-topLeft.x, bottomRight.x, 1e-5);
        assertEquals(-0.19, bottomRight.y, 1e-5);
        assertEquals((float) width / height,
                (bottomRight.x - topLeft.x) / (topLeft.y - bottomRight.y), 1e-5);
    }
}
