package com.questclusters.data;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.ArrayList;
import java.util.List;

public final class ClusterCodecs {
    private ClusterCodecs() {
    }

    public static final StreamCodec<ByteBuf, List<Long>> ID_LIST = new StreamCodec<>() {
        @Override
        public List<Long> decode(ByteBuf buf) {
            int n = ByteBufCodecs.VAR_INT.decode(buf);
            if (n < 0 || n > QuestCluster.MAX_MEMBERS) {
                throw new IllegalArgumentException("Too many ids in cluster packet: " + n);
            }
            List<Long> list = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                list.add(buf.readLong());
            }
            return list;
        }

        @Override
        public void encode(ByteBuf buf, List<Long> list) {
            ByteBufCodecs.VAR_INT.encode(buf, list.size());
            for (long id : list) {
                buf.writeLong(id);
            }
        }
    };

    public static final StreamCodec<ByteBuf, ClusterStyle> STYLE = new StreamCodec<>() {
        @Override
        public ClusterStyle decode(ByteBuf buf) {
            return new ClusterStyle(buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt(),
                    ByteBufCodecs.stringUtf8(ClusterStyle.MAX_BACKGROUND_LENGTH).decode(buf),
                    buf.readByte(), buf.readByte(), buf.readBoolean(), buf.readBoolean(),
                    ByteBufCodecs.stringUtf8(ClusterStyle.MAX_ICON_LENGTH).decode(buf));
        }

        @Override
        public void encode(ByteBuf buf, ClusterStyle s) {
            buf.writeInt(s.titleColor());
            buf.writeInt(s.subtitleColor());
            buf.writeInt(s.borderColor());
            buf.writeInt(s.frameColor());
            ByteBufCodecs.stringUtf8(ClusterStyle.MAX_BACKGROUND_LENGTH).encode(buf, s.background());
            buf.writeByte(s.backgroundMode());
            buf.writeByte(s.sliceBorder());
            buf.writeBoolean(s.backgroundOnFrame());
            buf.writeBoolean(s.freeBox());
            ByteBufCodecs.stringUtf8(ClusterStyle.MAX_ICON_LENGTH).encode(buf, s.icon());
        }
    };

    public static final StreamCodec<ByteBuf, QuestCluster> CLUSTER = new StreamCodec<>() {
        @Override
        public QuestCluster decode(ByteBuf buf) {
            return new QuestCluster(
                    buf.readLong(),
                    buf.readLong(),
                    ByteBufCodecs.stringUtf8(QuestCluster.MAX_TITLE_LENGTH * 4).decode(buf),
                    ByteBufCodecs.stringUtf8(QuestCluster.MAX_SUBTITLE_LENGTH * 4).decode(buf),
                    buf.readInt(),
                    buf.readBoolean(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readDouble(),
                    ID_LIST.decode(buf),
                    STYLE.decode(buf)
            );
        }

        @Override
        public void encode(ByteBuf buf, QuestCluster c) {
            buf.writeLong(c.id());
            buf.writeLong(c.chapterId());
            ByteBufCodecs.stringUtf8(QuestCluster.MAX_TITLE_LENGTH * 4).encode(buf, c.title());
            ByteBufCodecs.stringUtf8(QuestCluster.MAX_SUBTITLE_LENGTH * 4).encode(buf, c.subtitle());
            buf.writeInt(c.color());
            buf.writeBoolean(c.defaultExpanded());
            buf.writeDouble(c.x());
            buf.writeDouble(c.y());
            buf.writeDouble(c.width());
            buf.writeDouble(c.height());
            ID_LIST.encode(buf, c.members());
            STYLE.encode(buf, c.style());
        }
    };

    public static final StreamCodec<ByteBuf, List<QuestCluster>> CLUSTER_LIST =
            CLUSTER.apply(ByteBufCodecs.list());
}
