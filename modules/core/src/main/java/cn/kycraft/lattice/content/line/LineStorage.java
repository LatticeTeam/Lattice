package cn.kycraft.lattice.content.line;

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

final class LineStorage extends SavedData {
    static final Factory<LineStorage> FACTORY = new Factory<>(LineStorage::new, LineStorage::load);
    final LineNetwork network = new LineNetwork(this::setDirty);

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
            UUIDUtil.CODEC.fieldOf("carrier").forGetter(Section.Pass::carrier),
            Codec.DOUBLE.fieldOf("from").forGetter(Section.Pass::from),
            Codec.DOUBLE.fieldOf("to").forGetter(Section.Pass::to),
            Codec.INT.fieldOf("slot").forGetter(Section.Pass::slot),
            Vec3.CODEC.optionalFieldOf("offset", Vec3.ZERO).forGetter(Section.Pass::offset)
    ).apply(i, Section.Pass::new));
    private static final Codec<List<Section>> ROUTE = Codec.either(RUN, PASS).<Section>xmap(
            entry -> entry.map(run -> run, pass -> pass),
            section -> section instanceof Section.Run run ? Either.left(run) : Either.right((Section.Pass) section)
    ).listOf();
    private static final Codec<Label> LABEL = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("text").forGetter(Label::text),
            Codec.unboundedMap(Codec.STRING, Codec.STRING).fieldOf("fields").forGetter(Label::fields)
    ).apply(i, Label::new));
    private static final Codec<Line.End> END = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Line.End::id),
            ResourceLocation.CODEC.optionalFieldOf("fitting").forGetter(Line.End::fitting),
            LABEL.optionalFieldOf("label", Label.EMPTY).forGetter(Line.End::label)
    ).apply(i, Line.End::new));
    private static final Codec<Line.Port> PORT = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("owner").forGetter(Line.Port::owner),
            Codec.STRING.fieldOf("name").forGetter(Line.Port::name)
    ).apply(i, Line.Port::new));
    private static final Codec<LineSocket> SOCKET = RecordCodecBuilder.create(i -> i.group(
            PORT.fieldOf("port").forGetter(LineSocket::port),
            ResourceLocation.CODEC.fieldOf("fitting").forGetter(LineSocket::fitting),
            Vec3.CODEC.fieldOf("point").forGetter(LineSocket::point),
            Vec3.CODEC.fieldOf("normal").forGetter(LineSocket::normal)
    ).apply(i, LineSocket::new));
    private static final Codec<LineNetwork.Link> LINK = RecordCodecBuilder.create(i -> i.group(
            PORT.fieldOf("first").forGetter(LineNetwork.Link::first),
            PORT.fieldOf("second").forGetter(LineNetwork.Link::second)
    ).apply(i, LineNetwork.Link::new));
    private static final Codec<Line.Attachment> FITTING = RecordCodecBuilder.create(i -> i.group(
            ResourceLocation.CODEC.fieldOf("type").forGetter(Line.Attachment::type),
            Codec.DOUBLE.fieldOf("distance").forGetter(Line.Attachment::distance),
            LABEL.optionalFieldOf("label", Label.EMPTY).forGetter(Line.Attachment::label),
            END.listOf().fieldOf("interfaces").forGetter(Line.Attachment::interfaces),
            Codec.INT.optionalFieldOf("slot", -1).forGetter(Line.Attachment::slot),
            Codec.DOUBLE.optionalFieldOf("length", 0d).forGetter(Line.Attachment::length)
    ).apply(i, Line.Attachment::new));
    private static final Codec<Line> LINE = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Line::id),
            Codec.LONG.fieldOf("revision").forGetter(Line::revision),
            ResourceLocation.CODEC.fieldOf("type").forGetter(Line::type),
            Codec.DOUBLE.fieldOf("radius").forGetter(Line::radius),
            Codec.INT.fieldOf("slots").forGetter(Line::slots),
            ROUTE.fieldOf("route").forGetter(Line::route),
            END.fieldOf("a").forGetter(Line::a),
            END.fieldOf("b").forGetter(Line::b),
            LABEL.optionalFieldOf("label", Label.EMPTY).forGetter(Line::label),
            FITTING.listOf().fieldOf("attachments").forGetter(Line::attachments),
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.STRING).fieldOf("data").forGetter(Line::data),
            Codec.BOOL.optionalFieldOf("fixed", false).forGetter(Line::fixed),
            Codec.BOOL.optionalFieldOf("hide_contents", false).forGetter(Line::hideContents)
    ).apply(i, Line::new));

    static LineStorage load(CompoundTag tag, HolderLookup.Provider provider) {
        if (tag.getInt("version") != 3) throw new IllegalArgumentException("Unknown line data version");
        var storage = new LineStorage();
        storage.network.installAll(LINE.listOf().parse(NbtOps.INSTANCE, tag.get("lines")).getOrThrow());
        SOCKET.listOf().parse(NbtOps.INSTANCE, tag.get("sockets")).getOrThrow().forEach(storage.network::installSocket);
        for (var link : LINK.listOf().parse(NbtOps.INSTANCE, tag.get("links")).getOrThrow())
            storage.network.connect(link.first(), link.second());
        storage.setDirty(false);
        return storage;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putInt("version", 3);
        tag.put("lines", LINE.listOf().encodeStart(NbtOps.INSTANCE, network.lines()).getOrThrow());
        tag.put("sockets", SOCKET.listOf().encodeStart(NbtOps.INSTANCE, network.sockets()).getOrThrow());
        tag.put("links", LINK.listOf().encodeStart(NbtOps.INSTANCE, network.links().stream()
                .filter(link -> !network.inlineTerminal(link.first()) && !network.inlineTerminal(link.second()))
                .toList()).getOrThrow());
        return tag;
    }
}
