package com.questclusters.platform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Forge 47: what goes over the wire stays below the sizes vanilla 1.20.1 throws players out for. */
class BigPacketTest {
    //? if forge {
    /*private record Payload(String text) implements com.questclusters.compat.net.CustomPacketPayload {
        static final Type<Payload> TYPE = new Type<>(Rl.of("big_packet_test", "payload"));
        static final com.questclusters.compat.codec.StreamCodec<io.netty.buffer.ByteBuf, Payload> CODEC =
                com.questclusters.compat.codec.ByteBufCodecs.stringUtf8(1 << 22).map(Payload::new, Payload::text);

        @Override
        public Type<Payload> type() {
            return TYPE;
        }
    }

    private static net.minecraft.network.FriendlyByteBuf buffer() {
        return new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
    }

    /^* What the network does with a client's packet; throws if it is too big. ^/
    private static net.minecraft.network.FriendlyByteBuf throughVanilla(net.minecraft.network.FriendlyByteBuf data) {
        var out = buffer();
        new net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket(Rl.of("big_packet_test", "main"), data).write(out);
        return new net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket(out).getData();
    }

    private static java.util.List<Object> sent(Payload p) {
        new Net.Channel().toServer(Payload.TYPE, Payload.CODEC, (x, player) -> {
        });
        java.util.List<Object> out = new java.util.ArrayList<>();
        Net.send(p, Net.TO_SERVER_PART, Net.TO_SERVER_MAX, out::add);
        return out;
    }

    @Test
    void vanillaRefusesWhatWeSplit() {
        var data = buffer();
        data.writeBytes(new byte[32_768]);
        assertThrows(IllegalArgumentException.class, () -> throughVanilla(data));
    }

    @Test
    void aBigMessageArrivesInPartsThatFit() {
        Payload big = new Payload("任务quest".repeat(20_000));
        var messages = sent(big);
        assertTrue(messages.size() > 5, messages.size() + " parts");
        var joiner = new com.questclusters.net.Parts.Joiner(Net.TO_SERVER_MAX);
        byte[] whole = null;
        for (Object m : messages) {
            var buf = buffer();
            buf.writeByte(1); // the channel's message number
            Net.encodePart((com.questclusters.net.Parts.Part) m, buf);
            var received = throughVanilla(buf);
            received.readByte();
            whole = joiner.add(Net.decodePart(received));
        }
        var in = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.wrappedBuffer(whole));
        assertEquals(Payload.TYPE.id(), in.readResourceLocation());
        assertEquals(big, Payload.CODEC.decode(in));
    }

    @Test
    void aSmallMessageStaysOnePacket() {
        assertEquals(1, sent(new Payload("x".repeat(29_000))).size());
    }

    @Test
    void anEndlessMessageIsNotSent() {
        assertEquals(0, sent(new Payload("x".repeat(Net.TO_SERVER_MAX))).size());
    }
    *///?}
}
