package cn.kycraft.lattice.content.line.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * Client render-thread consumer for immutable cable and socket batches. The highest
 * priority available backend owns all batches until it loses availability or the world
 * closes. Submissions and removals use batch identity.
 */
public interface LineRenderBackend {
    /** Higher values win. The built-in OpenGL backend has priority zero. */
    int priority();

    /** Checks the current level and active rendering engine before submission. */
    boolean available(ClientLevel level);

    /** Retains a new batch for the current world. */
    void add(LineInstanceCache batch);

    /** Releases a batch that has left the view or been replaced. */
    void remove(LineInstanceCache batch);

    /** Draws retained batches or maintains submissions owned by an external engine. */
    void render(RenderLevelStageEvent event);

    /** Releases all submissions and GPU resources. The backend can be selected again later. */
    void clear();
}
