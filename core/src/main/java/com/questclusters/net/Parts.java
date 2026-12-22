package com.questclusters.net;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Cuts a message that is too big for one packet into parts, and puts them together on the other side. All parts of a
 * message are sent in one go, in order, so a receiver only ever has one message half done.
 */
public final class Parts {
    public record Part(int message, int index, int count, byte[] data) {
    }

    private Parts() {
    }

    /** @param message a number that tells this message from the ones sent just before it */
    public static List<Part> split(int message, byte[] data, int partSize) {
        int count = Math.max(1, (data.length + partSize - 1) / partSize);
        List<Part> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int from = i * partSize;
            byte[] piece = new byte[Math.min(partSize, data.length - from)];
            System.arraycopy(data, from, piece, 0, piece.length);
            out.add(new Part(message, i, count, piece));
        }
        return out;
    }

    /** Collects the parts sent by one side. Holds at most {@code maxBytes}, whatever the sender claims. */
    public static final class Joiner {
        private final int maxBytes;
        private ByteArrayOutputStream data;
        private int message;
        private int count;
        private int next;

        public Joiner(int maxBytes) {
            this.maxBytes = maxBytes;
        }

        /**
         * The whole message once its last part is in, null before that. A first part drops an unfinished message (its
         * sender is gone); a part that does not follow the previous one, or that makes the message too big, drops it too.
         */
        public byte[] add(Part p) {
            if (p.index() == 0) {
                data = new ByteArrayOutputStream(p.data().length);
                message = p.message();
                count = p.count();
                next = 0;
            }
            if (data == null) return null;
            if (p.message() != message || p.index() != next || p.count() != count || data.size() + p.data().length > maxBytes) {
                data = null;
                return null;
            }
            data.write(p.data(), 0, p.data().length);
            if (++next < count) return null;
            byte[] whole = data.toByteArray();
            data = null;
            return whole;
        }
    }
}
