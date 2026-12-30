package cn.kycraft.lattice.content.line.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.lwjgl.opengl.GL32C.*;

/** Instanced OpenGL 3.2 path. Four RGBA texels per instance, batched by section and unit model. */
final class OpenGlLineBackend implements LineRenderBackend {
    private static final int PAGE = 16384; // 65536 texels is the GL 3.2 minimum.
    private final Map<SectionPos, Cell> cells = new HashMap<>();
    private final Map<LineModel, Geometry> geometry = new EnumMap<>(LineModel.class);
    private int program, projection, offset, first, tube, pixel, darken;

    @Override public int priority() { return 0; }
    @Override public boolean available(ClientLevel level) { return true; }

    @Override
    public void add(LineInstanceCache batch) {
        var key = SectionPos.of(net.minecraft.core.BlockPos.containing(batch.origin()));
        var cell = cells.computeIfAbsent(key, k -> new Cell(Vec3.atLowerCornerOf(k.origin())));
        cell.parts.add(batch);
        cell.bounds = cell.bounds.minmax(batch.bounds());
        cell.dirty = true;
    }

    @Override
    public void remove(LineInstanceCache batch) {
        var cell = cells.get(SectionPos.of(net.minecraft.core.BlockPos.containing(batch.origin())));
        if (cell != null && cell.parts.remove(batch)) cell.dirty = true;
    }

    @Override
    public void clear() {
        cells.values().forEach(Cell::release);
        cells.clear();
        geometry.values().forEach(Geometry::release);
        geometry.clear();
        if (program != 0) glDeleteProgram(program);
        program = 0;
    }

    @Override
    public void render(RenderLevelStageEvent event) {
        cells.values().removeIf(cell -> {
            if (!cell.parts.isEmpty()) return false;
            cell.release();
            return true;
        });
        if (cells.isEmpty()) return;
        int oldProgram = glGetInteger(GL_CURRENT_PROGRAM);
        int vao = glGetInteger(GL_VERTEX_ARRAY_BINDING), array = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        int active = glGetInteger(GL_ACTIVE_TEXTURE), buffer = glGetInteger(GL_TEXTURE_BUFFER);
        glActiveTexture(GL_TEXTURE0);
        int texture = glGetInteger(GL_TEXTURE_BINDING_BUFFER);
        boolean blend = glIsEnabled(GL_BLEND), depth = glIsEnabled(GL_DEPTH_TEST);
        boolean mask = glGetBoolean(GL_DEPTH_WRITEMASK);
        int src = glGetInteger(GL_BLEND_SRC_RGB), dst = glGetInteger(GL_BLEND_DST_RGB);
        int srcA = glGetInteger(GL_BLEND_SRC_ALPHA), dstA = glGetInteger(GL_BLEND_DST_ALPHA);
        try (var stack = MemoryStack.stackPush()) {
            if (program == 0) init();
            glUseProgram(program);
            glEnable(GL_DEPTH_TEST);
            glDepthMask(true);
            glEnable(GL_BLEND);
            glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            var matrix = new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
            glUniformMatrix4fv(projection, false, matrix.get(stack.mallocFloat(16)));
            var mc = Minecraft.getInstance();
            glUniform1f(pixel, 2f / (mc.getWindow().getHeight() * event.getProjectionMatrix().m11()));
            glUniform1f(darken, mc.level.getSkyDarken());
            var eye = event.getCamera().getPosition();
            for (var cell : cells.values()) {
                if (!event.getFrustum().isVisible(cell.bounds)) continue;
                if (cell.dirty) cell.upload();
                var d = cell.origin.subtract(eye);
                glUniform3f(offset, (float) d.x, (float) d.y, (float) d.z);
                for (var page : cell.pages) {
                    glBindTexture(GL_TEXTURE_BUFFER, page.texture);
                    draw(LineModel.BOX, 0, page.boxes);
                    draw(LineModel.TUBE, page.boxes, page.count - page.boxes);
                }
            }
        } finally {
            glBindTexture(GL_TEXTURE_BUFFER, texture);
            glActiveTexture(active);
            glBindBuffer(GL_TEXTURE_BUFFER, buffer);
            glBindBuffer(GL_ARRAY_BUFFER, array);
            glBindVertexArray(vao);
            glUseProgram(oldProgram);
            glDepthMask(mask);
            glBlendFuncSeparate(src, dst, srcA, dstA);
            if (!blend) glDisable(GL_BLEND);
            if (!depth) glDisable(GL_DEPTH_TEST);
        }
    }

    private void draw(LineModel model, int start, int count) {
        if (count == 0) return;
        glBindVertexArray(geometry.get(model).vao);
        glUniform1i(first, start);
        glUniform1i(tube, model == LineModel.TUBE ? 1 : 0);
        glDrawArraysInstanced(GL_TRIANGLES, 0, model.vertexCount() / 4 * 6, count);
    }

    private void init() {
        int id = glCreateProgram();
        try {
            shader(id, GL_VERTEX_SHADER, "line.vsh");
            shader(id, GL_FRAGMENT_SHADER, "line.fsh");
            glBindAttribLocation(id, 0, "Position");
            glBindAttribLocation(id, 1, "Normal");
            glLinkProgram(id);
            if (glGetProgrami(id, GL_LINK_STATUS) == GL_FALSE) throw new IllegalStateException(glGetProgramInfoLog(id));
            for (var model : LineModel.values()) geometry.put(model, Geometry.create(model));
            projection = glGetUniformLocation(id, "Projection");
            offset = glGetUniformLocation(id, "Offset");
            pixel = glGetUniformLocation(id, "Pixel");
            darken = glGetUniformLocation(id, "Darken");
            first = glGetUniformLocation(id, "First");
            tube = glGetUniformLocation(id, "Tube");
            program = id;
        } finally {
            if (program == 0) glDeleteProgram(id);
        }
    }

    private static void shader(int program, int type, String name) {
        int shader = glCreateShader(type);
        try (var stream = OpenGlLineBackend.class.getResourceAsStream("/assets/lattice/shaders/line/" + name)) {
            if (stream == null) throw new IllegalStateException("Missing " + name);
            glShaderSource(shader, new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            glCompileShader(shader);
            if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) throw new IllegalStateException(glGetShaderInfoLog(shader));
            glAttachShader(program, shader);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            glDeleteShader(shader);
        }
    }

    private record Geometry(int vao, int vbo) {
        static Geometry create(LineModel model) {
            int vao = glGenVertexArrays(), vbo = glGenBuffers();
            glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, vbo);
            float[] data = new float[model.vertexCount() / 4 * 36];
            int cursor = 0;
            int[] order = {0, 1, 2, 0, 2, 3};
            for (int i = 0; i < model.vertexCount(); i += 4)
                for (int j : order)
                    for (int k = 0; k < 6; k++) data[cursor++] = model.component(i + j, k);
            glBufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
            for (int i = 0; i < 2; i++) {
                glEnableVertexAttribArray(i);
                glVertexAttribPointer(i, 3, GL_FLOAT, false, 24, i * 12L);
            }
            return new Geometry(vao, vbo);
        }

        void release() {
            glDeleteVertexArrays(vao);
            glDeleteBuffers(vbo);
        }
    }

    private record Page(int texture, int buffer, int boxes, int count) {
        static Page create(FloatBuffer data, int boxes) {
            int buffer = glGenBuffers(), texture = glGenTextures();
            glBindBuffer(GL_TEXTURE_BUFFER, buffer);
            glBufferData(GL_TEXTURE_BUFFER, data, GL_STATIC_DRAW);
            glBindTexture(GL_TEXTURE_BUFFER, texture);
            glTexBuffer(GL_TEXTURE_BUFFER, GL_RGBA32F, buffer);
            return new Page(texture, buffer, boxes, data.remaining() / 16);
        }

        void release() {
            glDeleteTextures(texture);
            glDeleteBuffers(buffer);
        }
    }

    private static final class Cell {
        final Set<LineInstanceCache> parts = new LinkedHashSet<>();
        final List<Page> pages = new ArrayList<>();
        final Vec3 origin;
        AABB bounds;
        boolean dirty;

        Cell(Vec3 origin) {
            this.origin = origin;
            bounds = new AABB(origin, origin);
        }

        void release() {
            pages.forEach(Page::release);
            pages.clear();
        }

        void upload() {
            release();
            int count = 0;
            bounds = new AABB(origin, origin);
            for (var part : parts) {
                count += part.size();
                bounds = bounds.minmax(part.bounds());
            }
            var data = MemoryUtil.memAllocFloat(Math.min(PAGE, count) * 16);
            try {
                var m = new Matrix4f();
                int boxes = 0;
                for (var model : LineModel.values()) for (var part : parts) for (int i = 0; i < part.size(); i++) {
                    if (part.model(i) != model) continue;
                    part.transform(i, origin, m);
                    data.put(m.m00()).put(m.m10()).put(m.m20()).put(m.m30());
                    data.put(m.m01()).put(m.m11()).put(m.m21()).put(m.m31());
                    data.put(m.m02()).put(m.m12()).put(m.m22()).put(m.m32());
                    int c = part.colour(i);
                    data.put((c >> 16) / 255f).put((c >> 8 & 255) / 255f).put((c & 255) / 255f).put(part.light(i));
                    if (model == LineModel.BOX) boxes++;
                    if (!data.hasRemaining()) {
                        pages.add(Page.create(data.flip(), boxes));
                        data.clear();
                        boxes = 0;
                    }
                }
                if (data.position() > 0) pages.add(Page.create(data.flip(), boxes));
                dirty = false;
            } finally {
                MemoryUtil.memFree(data);
            }
        }
    }
}
