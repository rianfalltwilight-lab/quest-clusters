package com.questclusters.platform;

import com.questclusters.QuestClusters;
import com.questclusters.compat.codec.StreamCodec;
import com.questclusters.compat.net.CustomPacketPayload;
import com.questclusters.net.Parts;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Packets of one mod, the same API on every loader. Handlers run on the main thread. A channel is required on both
 * sides: a client or server without the mod (or with another protocol version) is refused.
 * <p>
 * Forge 47: each mod has one SimpleChannel ({@code <modid>:main}) carrying an envelope with the payload's id and its
 * encoded body; the id picks the codec and handler. Minecraft 1.20.1 throws a player out who sends more than 32 KB in
 * one packet and cannot build one of more than 1 MB for a client, so a bigger envelope travels as {@link Parts}.
 */
public final class Net {
    public interface ClientHandler<T> {
        void handle(T payload);
    }

    public interface ServerHandler<T> {
        void handle(T payload, ServerPlayer sender);
    }

    private record Entry(StreamCodec<ByteBuf, Object> codec, ClientHandler<Object> client, ServerHandler<Object> server) {
    }

    /** {@code payload} is set on the receiving side, {@code encoded} (id and body) on the sending side. */
    private record Envelope(ResourceLocation id, Object payload, byte[] encoded) {
    }

    /** Vanilla's limits are 32767 and 1048576 bytes; these leave room for what is written around a part. */
    static final int TO_SERVER_PART = 30_000, TO_CLIENT_PART = 1_000_000;
    /** The biggest message put together again. Anyone can send to the server; the server itself is trusted. */
    static final int TO_SERVER_MAX = 4 << 20, TO_CLIENT_MAX = 64 << 20;

    private static final AtomicInteger MESSAGES = new AtomicInteger();
    /** Only used on the client's main thread. */
    private static final Parts.Joiner FROM_SERVER = new Parts.Joiner(TO_CLIENT_MAX);
    /** Only used on the server's main thread; an entry goes when its connection does. */
    private static final Map<Connection, Parts.Joiner> FROM_CLIENTS = new WeakHashMap<>();

    // written from the mods' constructors, which Forge runs at the same time (it does not wait for dependencies)
    private static final Map<ResourceLocation, Entry> ENTRIES = new ConcurrentHashMap<>();
    private static final Map<String, SimpleChannel> CHANNELS = new ConcurrentHashMap<>();

    private Net() {
    }

    public static Channel channel(ModContext ctx, String protocol) {
        SimpleChannel ch = NetworkRegistry.newSimpleChannel(Rl.of(ctx.modId(), "main"), () -> protocol, protocol::equals, protocol::equals);
        ch.messageBuilder(Envelope.class, 0)
                .encoder(Net::encode)
                .decoder(Net::decode)
                .consumerMainThread(Net::handle)
                .add();
        ch.messageBuilder(Parts.Part.class, 1)
                .encoder(Net::encodePart)
                .decoder(Net::decodePart)
                .consumerMainThread(Net::handlePart)
                .add();
        CHANNELS.put(ctx.modId(), ch);
        return new Channel();
    }

    public static final class Channel {
        Channel() {
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        public <T extends CustomPacketPayload> Channel toClient(CustomPacketPayload.Type<T> type, StreamCodec<ByteBuf, T> codec, ClientHandler<T> handler) {
            ENTRIES.put(type.id(), new Entry((StreamCodec) codec, (ClientHandler) handler, null));
            return this;
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        public <T extends CustomPacketPayload> Channel toServer(CustomPacketPayload.Type<T> type, StreamCodec<ByteBuf, T> codec, ServerHandler<T> handler) {
            ENTRIES.put(type.id(), new Entry((StreamCodec) codec, null, (ServerHandler) handler));
            return this;
        }
    }

    private static void encode(Envelope e, FriendlyByteBuf buf) {
        buf.writeBytes(e.encoded());
    }

    private static Envelope decode(FriendlyByteBuf buf) {
        ResourceLocation id = buf.readResourceLocation();
        Entry entry = ENTRIES.get(id);
        if (entry == null) throw new IllegalStateException("Unknown Quest Clusters packet " + id);
        return new Envelope(id, entry.codec().decode(buf), null);
    }

    private static void handle(Envelope e, Supplier<NetworkEvent.Context> ctx) {
        Entry entry = ENTRIES.get(e.id());
        if (ctx.get().getDirection().getReceptionSide().isClient()) {
            if (entry.client() != null) entry.client().handle(e.payload());
        } else if (entry.server() != null && ctx.get().getSender() != null) {
            entry.server().handle(e.payload(), ctx.get().getSender());
        }
    }

    static void encodePart(Parts.Part p, FriendlyByteBuf buf) {
        buf.writeVarInt(p.message()).writeVarInt(p.index()).writeVarInt(p.count()).writeByteArray(p.data());
    }

    static Parts.Part decodePart(FriendlyByteBuf buf) {
        return new Parts.Part(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readByteArray(TO_CLIENT_PART));
    }

    private static void handlePart(Parts.Part p, Supplier<NetworkEvent.Context> ctx) {
        Parts.Joiner joiner = ctx.get().getDirection().getReceptionSide().isClient() ? FROM_SERVER
                : FROM_CLIENTS.computeIfAbsent(ctx.get().getNetworkManager(), c -> new Parts.Joiner(TO_SERVER_MAX));
        byte[] whole = joiner.add(p);
        if (whole == null) return;
        Envelope e;
        try {
            e = decode(new FriendlyByteBuf(Unpooled.wrappedBuffer(whole)));
        } catch (RuntimeException ex) {
            QuestClusters.LOGGER.warn("Ignored a broken packet of {} bytes", whole.length, ex);
            return;
        }
        handle(e, ctx);
    }

    /** For tests: whether a payload with this id was registered. */
    static boolean isRegistered(ResourceLocation id) {
        return ENTRIES.containsKey(id);
    }

    private static SimpleChannel channelOf(CustomPacketPayload payload) {
        return CHANNELS.get(payload.type().id().getNamespace());
    }

    private static byte[] encoded(CustomPacketPayload payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeResourceLocation(payload.type().id());
        ENTRIES.get(payload.type().id()).codec().encode(buf, payload);
        byte[] out = new byte[buf.readableBytes()];
        buf.readBytes(out);
        return out;
    }

    static void send(CustomPacketPayload payload, int partSize, int max, Consumer<Object> out) {
        byte[] data = encoded(payload);
        if (data.length <= partSize) {
            out.accept(new Envelope(payload.type().id(), null, data));
        } else if (data.length <= max) {
            Parts.split(MESSAGES.incrementAndGet(), data, partSize).forEach(out);
        } else {
            QuestClusters.LOGGER.error("Not sending {}: {} bytes are more than the limit of {}", payload.type().id(), data.length, max);
        }
    }

    public static void sendToPlayer(ServerPlayer player, CustomPacketPayload payload) {
        SimpleChannel ch = channelOf(payload);
        send(payload, TO_CLIENT_PART, TO_CLIENT_MAX, m -> ch.send(PacketDistributor.PLAYER.with(() -> player), m));
    }

    public static void sendToAll(CustomPacketPayload payload) {
        SimpleChannel ch = channelOf(payload);
        send(payload, TO_CLIENT_PART, TO_CLIENT_MAX, m -> ch.send(PacketDistributor.ALL.noArg(), m));
    }

    public static void sendToServer(CustomPacketPayload payload) {
        SimpleChannel ch = channelOf(payload);
        send(payload, TO_SERVER_PART, TO_SERVER_MAX, ch::sendToServer);
    }
}
