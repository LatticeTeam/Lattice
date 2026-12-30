package cn.kycraft.lattice.content.cable;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;

import java.util.List;

final class CableStorage extends SavedData {
    static final Factory<CableStorage> FACTORY = new Factory<>(CableStorage::new, CableStorage::load);
    final CableNetwork network = new CableNetwork(this::setDirty);

    private static final Codec<Section.Anchor> ANCHOR = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("support").forGetter(Section.Anchor::support),
            Codec.STRING.fieldOf("name").forGetter(Section.Anchor::name)
    ).apply(i, Section.Anchor::new));
    private static final Codec<Section.Run> RUN = RecordCodecBuilder.create(i -> i.group(
            ResourceLocation.CODEC.fieldOf("shape").forGetter(Section.Run::shape),
            Vec3.CODEC.listOf().fieldOf("points").forGetter(Section.Run::points),
            ANCHOR.optionalFieldOf("start").forGetter(Section.Run::start),
            ANCHOR.optionalFieldOf("end").forGetter(Section.Run::end)
    ).apply(i, Section.Run::new));
    private static final Codec<Section.Pass> PASS = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("bundle").forGetter(Section.Pass::bundle),
            Codec.DOUBLE.fieldOf("from").forGetter(Section.Pass::from),
            Codec.DOUBLE.fieldOf("to").forGetter(Section.Pass::to),
            Codec.INT.fieldOf("slot").forGetter(Section.Pass::slot)
    ).apply(i, Section.Pass::new));
    private static final Codec<List<Section>> ROUTE = Codec.either(RUN, PASS).<Section>xmap(
            entry -> entry.map(run -> run, pass -> pass),
            section -> section instanceof Section.Run run ? Either.left(run) : Either.right((Section.Pass) section)
    ).listOf();
    private static final Codec<Bundle> BUNDLE = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Bundle::id),
            Codec.INT.fieldOf("slots").forGetter(Bundle::slots),
            ROUTE.fieldOf("route").forGetter(Bundle::route)
    ).apply(i, Bundle::new));
    private static final Codec<Cable.Port> PORT = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("device").forGetter(Cable.Port::device),
            Codec.STRING.fieldOf("terminal").forGetter(Cable.Port::terminal)
    ).apply(i, Cable.Port::new));
    private static final Codec<Cable.Core> CORE = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("name").forGetter(Cable.Core::name),
            PORT.optionalFieldOf("a").forGetter(Cable.Core::a),
            PORT.optionalFieldOf("b").forGetter(Cable.Core::b)
    ).apply(i, Cable.Core::new));
    private static final Codec<Cable.Attachment> FITTING = RecordCodecBuilder.create(i -> i.group(
            ResourceLocation.CODEC.fieldOf("type").forGetter(Cable.Attachment::type),
            Codec.DOUBLE.fieldOf("distance").forGetter(Cable.Attachment::distance)
    ).apply(i, Cable.Attachment::new));
    private static final Codec<Cable> CABLE = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Cable::id),
            Codec.LONG.fieldOf("revision").forGetter(Cable::revision),
            ResourceLocation.CODEC.fieldOf("type").forGetter(Cable::type),
            Codec.DOUBLE.fieldOf("radius").forGetter(Cable::radius),
            CORE.listOf().fieldOf("cores").forGetter(Cable::cores),
            ROUTE.fieldOf("route").forGetter(Cable::route),
            FITTING.listOf().fieldOf("attachments").forGetter(Cable::attachments),
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.STRING).fieldOf("data").forGetter(Cable::data)
    ).apply(i, Cable::new));

    static CableStorage load(CompoundTag tag, HolderLookup.Provider provider) {
        if (tag.getInt("version") != 1) throw new IllegalArgumentException("Unknown cable data version");
        var storage = new CableStorage();
        BUNDLE.listOf().parse(NbtOps.INSTANCE, tag.get("bundles")).getOrThrow().forEach(storage.network::install);
        CABLE.listOf().parse(NbtOps.INSTANCE, tag.get("cables")).getOrThrow().forEach(storage.network::install);
        storage.setDirty(false);
        return storage;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putInt("version", 1);
        tag.put("bundles", BUNDLE.listOf().encodeStart(NbtOps.INSTANCE, network.bundles()).getOrThrow());
        tag.put("cables", CABLE.listOf().encodeStart(NbtOps.INSTANCE, network.cables()).getOrThrow());
        return tag;
    }
}
