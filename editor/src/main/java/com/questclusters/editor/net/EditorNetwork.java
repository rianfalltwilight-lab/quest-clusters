package com.questclusters.editor.net;

import com.questclusters.platform.Net;
import com.questclusters.platform.Rl;
import com.questclusters.editor.QuestClustersEditor;
import com.questclusters.editor.client.ClientEditor;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Editor payloads. E1: the server sends the whole book's editor data on login and after every change. */
public final class EditorNetwork {
    public static final String PROTOCOL = "2";

    public record SyncBook(CompoundTag data) implements CustomPacketPayload {
        public static final Type<SyncBook> TYPE = new Type<>(Rl.of(QuestClustersEditor.MOD_ID, "sync_book"));
        public static final StreamCodec<ByteBuf, SyncBook> CODEC = ByteBufCodecs.TRUSTED_COMPOUND_TAG.map(SyncBook::new, SyncBook::data);

        @Override
        public Type<SyncBook> type() {
            return TYPE;
        }
    }

    /** Editor → server: apply a change (see EditorPatch). */
    public record Edit(String action, CompoundTag patch) implements CustomPacketPayload {
        public static final Type<Edit> TYPE = new Type<>(Rl.of(QuestClustersEditor.MOD_ID, "edit"));
        public static final StreamCodec<ByteBuf, Edit> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64), Edit::action, ByteBufCodecs.COMPOUND_TAG, Edit::patch, Edit::new);

        @Override
        public Type<Edit> type() {
            return TYPE;
        }
    }

    /** Whether the server will read this: it refuses more than 2 MB of data at once, and the player with it. */
    public static boolean fits(Edit edit) {
        ByteBuf buf = io.netty.buffer.Unpooled.buffer();
        try {
            Edit.CODEC.encode(buf, edit);
            // even empty tags count for at most some 50 bytes each, so a small message always passes
            if (buf.readableBytes() > 16_384) Edit.CODEC.decode(buf);
            return true;
        } catch (RuntimeException e) {
            return false;
        } finally {
            buf.release();
        }
    }

    public record PersistentRequest(java.util.List<String> keys) implements CustomPacketPayload {
        public static final Type<PersistentRequest> TYPE = new Type<>(Rl.of(QuestClustersEditor.MOD_ID, "persistent_request"));
        public static final StreamCodec<ByteBuf, PersistentRequest> CODEC = ByteBufCodecs.stringUtf8(128)
                .apply(ByteBufCodecs.list(64)).map(PersistentRequest::new, PersistentRequest::keys);

        @Override
        public Type<PersistentRequest> type() {
            return TYPE;
        }
    }

    public record PersistentResponse(java.util.List<String> keys, CompoundTag forge, CompoundTag kubejs) implements CustomPacketPayload {
        public static final Type<PersistentResponse> TYPE = new Type<>(Rl.of(QuestClustersEditor.MOD_ID, "persistent_response"));
        public static final StreamCodec<ByteBuf, PersistentResponse> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(128).apply(ByteBufCodecs.list(64)), PersistentResponse::keys,
                ByteBufCodecs.TRUSTED_COMPOUND_TAG, PersistentResponse::forge, ByteBufCodecs.TRUSTED_COMPOUND_TAG, PersistentResponse::kubejs,
                PersistentResponse::new);

        @Override
        public Type<PersistentResponse> type() {
            return TYPE;
        }
    }

    public static void sendPersistent(ServerPlayer p, java.util.List<String> keys, CompoundTag forge, CompoundTag kube) {
        Net.sendToPlayer(p, new PersistentResponse(keys, forge, kube));
    }

    private EditorNetwork() {
    }

    public static void register(com.questclusters.platform.ModContext ctx) {
        Net.channel(ctx, PROTOCOL)
                .toClient(SyncBook.TYPE, SyncBook.CODEC, p -> ClientEditor.replace(p.data()))
                .toServer(Edit.TYPE, Edit.CODEC, (p, player) -> com.questclusters.editor.server.ServerEditor.handleEdit(
                        player, p.action(), p.patch()))
                .toServer(PersistentRequest.TYPE, PersistentRequest.CODEC,
                        (p, player) -> com.questclusters.editor.PersistentData.handleRequest(player, p.keys()))
                .toClient(PersistentResponse.TYPE, PersistentResponse.CODEC,
                        p -> com.questclusters.editor.client.desc.ClientPersistentData.receive(p.keys(), p.forge(), p.kubejs()));
    }

    public static void send(ServerPlayer player, CompoundTag data) {
        Net.sendToPlayer(player, new SyncBook(data));
    }
}
