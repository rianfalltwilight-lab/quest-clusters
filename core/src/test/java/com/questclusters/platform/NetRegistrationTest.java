package com.questclusters.platform;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Forge 47 constructs all mods at the same time, without waiting for the ones they depend on, so the modules register
 * their packets concurrently. A lost registration kept players out of the world ("Invalid player data").
 */
class NetRegistrationTest {
    //? if forge {
    /*@Test
    void packetsRegisteredInParallelAreAllKept() throws Exception {
        int threads = 8, perThread = 2000;
        var pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "net-registration");
            t.setDaemon(true); // a corrupted map can also loop forever
            return t;
        });
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> done = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                String mod = "net_test_" + t;
                done.add(pool.submit(() -> {
                    Net.Channel channel = new Net.Channel();
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        channel.toClient(new com.questclusters.compat.net.CustomPacketPayload.Type<>(Rl.of(mod, "p" + i)), null, null);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : done) f.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        int lost = 0;
        for (int t = 0; t < threads; t++) {
            for (int i = 0; i < perThread; i++) if (!Net.isRegistered(Rl.of("net_test_" + t, "p" + i))) lost++;
        }
        assertEquals(0, lost, "lost registrations");
    }
    *///?}
}
