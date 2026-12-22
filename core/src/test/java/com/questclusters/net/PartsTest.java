package com.questclusters.net;

import com.questclusters.net.Parts.Joiner;
import com.questclusters.net.Parts.Part;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Messages bigger than one packet (1.20.1): cut into parts and put together again. */
class PartsTest {
    private static byte[] bytes(int n) {
        byte[] b = new byte[n];
        new Random(n).nextBytes(b);
        return b;
    }

    /** Feeds all parts; the result of the last one. */
    private static byte[] join(Joiner j, List<Part> parts) {
        byte[] whole = null;
        for (int i = 0; i < parts.size(); i++) {
            whole = j.add(parts.get(i));
            if (i < parts.size() - 1) assertNull(whole, "complete after part " + i);
        }
        return whole;
    }

    @Test
    void roundTrip() {
        Joiner j = new Joiner(1 << 20);
        for (int n : new int[]{0, 1, 99, 100, 101, 200, 12_345}) {
            List<Part> parts = Parts.split(n, bytes(n), 100);
            assertEquals(Math.max(1, (n + 99) / 100), parts.size());
            parts.forEach(p -> assertEquals(true, p.data().length <= 100));
            assertArrayEquals(bytes(n), join(j, parts));
        }
    }

    @Test
    void anUnfinishedMessageIsDroppedByTheNextOne() {
        Joiner j = new Joiner(1 << 20);
        List<Part> lost = Parts.split(1, bytes(500), 100);
        j.add(lost.get(0));
        j.add(lost.get(1));
        assertArrayEquals(bytes(300), join(j, Parts.split(2, bytes(300), 100)));
        assertNull(j.add(lost.get(2)), "the rest of the first message is ignored");
    }

    @Test
    void partsOutOfOrderAreRefused() {
        Joiner j = new Joiner(1 << 20);
        List<Part> p = Parts.split(1, bytes(300), 100);
        assertNull(j.add(p.get(1)), "no first part");
        j.add(p.get(0));
        assertNull(j.add(p.get(2)), "one is missing");
        assertNull(j.add(p.get(1)), "too late");
        j.add(p.get(0));
        assertNull(j.add(p.get(0)), "starts over");
        j.add(p.get(1));
        assertArrayEquals(bytes(300), j.add(p.get(2)));
        j.add(p.get(0));
        assertNull(j.add(new Part(2, 1, 3, new byte[1])), "of another message");
        j.add(p.get(0));
        assertNull(j.add(new Part(1, 1, 2, new byte[1])), "changed its mind about the count");
    }

    @Test
    void neverHoldsMoreThanAllowed() {
        Joiner j = new Joiner(250);
        assertNull(join(j, Parts.split(1, bytes(251), 100)));
        assertArrayEquals(bytes(250), join(j, Parts.split(2, bytes(250), 100)));
        assertNull(j.add(new Part(3, 0, 1, new byte[251])), "even in one part");
        // a sender that claims endless parts only fills up to the limit
        assertNull(j.add(new Part(4, 0, Integer.MAX_VALUE, new byte[200])));
        assertNull(j.add(new Part(4, 1, Integer.MAX_VALUE, new byte[200])));
        assertArrayEquals(bytes(10), join(j, Parts.split(5, bytes(10), 100)));
    }

    @Test
    void nonsenseCountsAreHarmless() {
        Joiner j = new Joiner(250);
        j.add(new Part(1, 0, 0, new byte[1]));
        j.add(new Part(1, 0, -5, new byte[1]));
        j.add(new Part(1, -1, 1, new byte[1]));
        assertArrayEquals(bytes(10), join(j, Parts.split(2, bytes(10), 100)));
    }
}
