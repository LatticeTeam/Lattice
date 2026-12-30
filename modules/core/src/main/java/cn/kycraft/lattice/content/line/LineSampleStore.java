package cn.kycraft.lattice.content.line;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Independent of geometry saves. Values are XOR deltas from the configured default, low bit first. */
final class LineSampleStore extends SavedData {
    static final Factory<LineSampleStore> FACTORY = new Factory<>(LineSampleStore::new, LineSampleStore::load);
    record Key(UUID line, LineData type, int visit) {}
    record Entry(Key key, byte[] bytes, int flags) {}

    final LongOpenHashSet loaded = new LongOpenHashSet();
    private final Map<UUID, Map<LineData, LineSamples>> active = new HashMap<>();
    private final Map<LineData, Map<Integer, Set<LineSamples.Part>>> buckets = new HashMap<>();
    private final Map<Long, Map<Key, byte[]>> values = new HashMap<>();
    private final Map<Long, Map<Key, Integer>> pending = new HashMap<>();

    LineSamples view(LineNetwork network, UUID line, LineData type) {
        var cached = active.get(line);
        if (cached != null && cached.containsKey(type)) return cached.get(type);
        return new LineSamples(this, network, line, type, network.path(line));
    }

    void enter(LineNetwork net, long chunk) {
        if (!loaded.add(chunk)) return;
        for (var id : net.linesInChunk(chunk)) activate(net, net.line(id), chunk);
    }

    // null selects every loaded chunk of a newly installed or moved line.
    void activate(LineNetwork net, Line line, Long chunk) {
        if (loaded.isEmpty()) return;
        for (var type : LineData.types()) {
            if (!line.type().equals(type.tracked)) continue;
            var samples = view(net, line.id(), type);
            for (var part : samples.parts()) {
                if (chunk == null ? !part.loaded() : part.chunk != chunk) continue;
                active.computeIfAbsent(line.id(), k -> new HashMap<>()).put(type, samples);
                buckets.computeIfAbsent(type, k -> new HashMap<>())
                        .computeIfAbsent(bucket(part), k -> new HashSet<>()).add(part);
            }
        }
    }

    private static int bucket(LineSamples.Part part) {
        return Math.floorMod(-Long.hashCode(part.chunk), part.key.type().period);
    }

    void forEachDue(LineData type, long time, Consumer<LineSamples.Part> action) {
        if (type.tracked == null) throw new IllegalArgumentException("Channel has no tracked line type");
        var byTime = buckets.get(type);
        if (byTime == null) return;
        var due = byTime.get(Math.floorMod(time, type.period));
        if (due != null) due.forEach(action);
    }

    void leave(LineNetwork net, long chunk) {
        if (!loaded.remove(chunk)) return;
        for (var id : net.linesInChunk(chunk)) deactivate(id, chunk);
    }

    private void deactivate(UUID id, Long chunk) {
        var views = active.get(id);
        if (views == null) return;
        views.values().removeIf(samples -> {
            boolean keep = false;
            for (var part : samples.parts()) {
                if (chunk != null && part.chunk != chunk) {
                    keep |= part.loaded();
                    continue;
                }
                var byTime = buckets.get(part.key.type());
                var bucket = byTime.get(bucket(part));
                if (bucket != null) bucket.remove(part);
            }
            return !keep;
        });
        if (views.isEmpty()) active.remove(id);
    }

    void invalidate(UUID id, LinePath old) {
        deactivate(id, null);
        if (values.isEmpty() && pending.isEmpty()) return;
        for (var range : old.chunkIntervals()) {
            long chunk = range.chunk();
            var updates = pending.get(chunk);
            if (updates != null) updates.replaceAll((key, flags) -> key.line.equals(id) ? 0 : flags);
            var group = values.get(chunk);
            if (group == null) continue;
            group.keySet().removeIf(key -> {
                if (!key.line.equals(id)) return false;
                changed(chunk, key);
                return true;
            });
            if (group.isEmpty()) values.remove(chunk);
        }
    }

    byte[] bytes(long chunk, Key key) {
        var group = values.get(chunk);
        return group == null ? null : group.get(key);
    }

    private static int size(LineSamples.Part part) {
        return Math.toIntExact(((long) part.size() * part.key.type.bits + 7) / 8);
    }

    int read(LineSamples.Part part, int slot) {
        var type = part.key.type;
        var bytes = bytes(part.chunk, part.key);
        if (bytes == null) return type.initial;
        if (bytes.length != size(part)) throw new IllegalStateException("Mismatched layout for " + type.id);
        long offset = (long) slot * type.bits;
        int pos = (int) (offset >>> 3);
        int shift = (int) offset & 7;
        long word = 0;
        for (int i = 0; i < shift + type.bits; i += 8) word |= (bytes[pos++] & 255L) << i;
        return (int) ((word >>> shift) & ((1L << type.bits) - 1)) ^ type.initial;
    }

    void write(LineSamples.Part part, int slot, int value) {
        int toggle = read(part, slot) ^ value;
        if (toggle == 0) return;
        long chunk = part.chunk;
        var key = part.key;
        int length = size(part);
        if (key.type.synced && length > LineSampleSync.PAGE_BYTES)
            throw new IllegalArgumentException("Synced sample group exceeds 512 KiB for " + key.type.id);
        var group = values.computeIfAbsent(chunk, k -> new HashMap<>());
        var bytes = group.computeIfAbsent(key, k -> new byte[length]);
        long offset = (long) slot * key.type.bits;
        int pos = (int) (offset >>> 3);
        for (long mask = Integer.toUnsignedLong(toggle) << (offset & 7); mask != 0; mask >>>= 8)
            bytes[pos++] ^= (byte) mask;
        if (value == key.type.initial && empty(bytes)) {
            group.remove(key);
            if (group.isEmpty()) values.remove(chunk);
        }
        changed(chunk, key);
    }

    private static boolean empty(byte[] bytes) {
        for (byte value : bytes) if (value != 0) return false;
        return true;
    }

    private void changed(long chunk, Key key) {
        if (key.type.saved) setDirty();
        if (key.type.synced) queue(chunk, key, 0);
    }

    void queue(long chunk, Key key, int flags) {
        pending.computeIfAbsent(chunk, k -> new HashMap<>()).merge(key, flags, (a, b) -> a | b);
    }

    int flags(long chunk, Key key) {
        var group = pending.get(chunk);
        return group == null ? 0 : group.getOrDefault(key, 0);
    }

    List<Entry> snapshot(long chunk) {
        var group = values.get(chunk);
        if (group == null) return List.of();
        var entries = new ArrayList<Entry>();
        group.forEach((key, bytes) -> {
            if (key.type.synced) entries.add(new Entry(key, bytes.clone(), 0));
        });
        return entries;
    }

    void flush(BiConsumer<Long, List<Entry>> send) {
        pending.forEach((chunk, group) -> {
            var entries = new ArrayList<Entry>(group.size());
            group.forEach((key, flags) -> {
                var bytes = bytes(chunk, key);
                entries.add(new Entry(key, bytes == null ? new byte[0] : bytes.clone(), flags));
            });
            send.accept(chunk, entries);
        });
        pending.clear();
    }

    void receive(long chunk, List<Entry> entries) {
        var group = values.computeIfAbsent(chunk, k -> new HashMap<>());
        for (var entry : entries) {
            if (entry.bytes.length == 0) group.remove(entry.key);
            else group.put(entry.key, entry.bytes);
            if (entry.flags != 0) queue(chunk, entry.key, entry.flags);
        }
        if (group.isEmpty()) values.remove(chunk);
    }

    void endTick() {
        pending.clear();
    }

    void forget(long chunk) {
        values.remove(chunk);
        pending.remove(chunk);
    }

    void clearClient() {
        values.clear();
        pending.clear();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        var list = new ListTag();
        values.forEach((chunk, group) -> group.forEach((key, bytes) -> {
            if (!key.type.saved) return;
            var row = new CompoundTag();
            row.putLong("chunk", chunk);
            row.putUUID("line", key.line);
            row.putString("channel", key.type.id.toString());
            row.putInt("visit", key.visit);
            row.putByteArray("values", bytes.clone());
            list.add(row);
        }));
        tag.put("samples", list);
        return tag;
    }

    static LineSampleStore load(CompoundTag tag, HolderLookup.Provider provider) {
        var store = new LineSampleStore();
        for (var item : tag.getList("samples", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) item;
            var type = LineData.resolve(ResourceLocation.parse(row.getString("channel")));
            if (!type.saved) continue;
            var key = new Key(row.getUUID("line"), type, row.getInt("visit"));
            store.values.computeIfAbsent(row.getLong("chunk"), k -> new HashMap<>())
                    .put(key, row.getByteArray("values").clone());
        }
        return store;
    }
}
