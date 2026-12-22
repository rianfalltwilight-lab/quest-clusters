package com.questclusters.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.questclusters.QuestClusters;
import com.questclusters.platform.Rl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Plays one kind of animated picture (GIF, animated PNG) from resource packs, each into one texture shared by
 * everything that shows it. The frames of short, small pictures are decoded once and kept; larger ones are played from
 * their file with one frame decoded ahead, so memory use does not grow with the number of frames. All but the first
 * frame are decoded in the background. A picture nobody has drawn for a while is let go. Render thread only.
 */
public final class AnimatedPictures {
    /** A picture file, giving one frame after the other and starting over after the last. Used by one thread at a time. */
    public interface Player {
        int width();

        int height();

        int frames();

        /** How often it is played before it stays on its last frame; 0: without end. */
        default int plays() {
            return 0;
        }

        /** Makes the next frame and returns how long it shows, in ms (at least 1). */
        int next() throws IOException;

        /** Pixels of the frame made last (ARGB, width * height); only valid until the next one is made. */
        int[] argb();
    }

    public interface Opener {
        /** Null if the file is a picture without animation. */
        Player open(byte[] file) throws IOException;
    }

    /** Largest file: it stays in memory while the picture plays. */
    public static final int MAX_FILE = 64 << 20;
    /** Decoded frames kept for one picture; above that it is played from its file. */
    private static final long KEEP_ONE = 16L << 20;
    /** Decoded frames kept for all pictures of every kind together. */
    private static final long KEEP_ALL = 192L << 20;
    private static final long UNUSED_MS = 60_000L;

    private static final ExecutorService BACKGROUND = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "Quest Clusters picture decoder");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    /** Bytes of all pictures whose frames are kept. */
    private static long kept;

    private final String modId;
    private final String kind;
    private final Opener opener;
    private final Map<ResourceLocation, Picture> open = new HashMap<>();
    /** Files that are not animated or cannot be read: not looked at again until the resources are reloaded. */
    private final Set<ResourceLocation> still = new HashSet<>();
    private long lastSweep;

    /** @param kind names the pictures in the log, e.g. "GIF" */
    public AnimatedPictures(String modId, String kind, Opener opener) {
        this.modId = modId;
        this.kind = kind;
        this.opener = opener;
    }

    /** The texture with the frame to show now, or null if the file is not an animated picture (or a broken one). */
    public ResourceLocation frame(ResourceLocation file) {
        Picture p = get(file);
        if (p == null) return null;
        long now = System.currentTimeMillis();
        p.lastUsed = now;
        p.tick(now);
        if (now - lastSweep > 5_000L) {
            lastSweep = now;
            open.values().removeIf(x -> {
                boolean unused = now - x.lastUsed > UNUSED_MS;
                if (unused) x.close();
                return unused;
            });
        }
        return p.id;
    }

    /** {width, height}, or null like {@link #frame}. */
    public int[] size(ResourceLocation file) {
        Picture p = get(file);
        return p == null ? null : new int[]{p.width, p.height};
    }

    /** Resource reload: a pack may have replaced a picture, or fixed one that could not be read. */
    public void clear() {
        open.values().forEach(Picture::close);
        open.clear();
        still.clear();
    }

    /** How a picture is held, for the dev self-tests: "kept", "streamed" or "none". */
    public String mode(ResourceLocation file) {
        Picture p = open.get(file);
        return p == null ? "none" : p instanceof Kept ? "kept" : "streamed";
    }

    private Picture get(ResourceLocation file) {
        Picture p = open.get(file);
        if (p != null || still.contains(file)) return p;
        try {
            p = load(file);
        } catch (Exception | OutOfMemoryError e) {
            QuestClusters.LOGGER.warn("Could not play {} {}: {}", kind, file, e.toString());
        }
        if (p == null) still.add(file);
        else open.put(file, p);
        return p;
    }

    private Picture load(ResourceLocation file) throws IOException {
        byte[] data;
        try (InputStream in = Minecraft.getInstance().getResourceManager().open(file)) {
            data = in.readNBytes(MAX_FILE + 1);
        }
        if (data.length > MAX_FILE) throw new IOException("file larger than " + (MAX_FILE >> 20) + " MB");
        Player player = opener.open(data);
        if (player == null) return null;
        long all = 4L * player.width() * player.height() * player.frames();
        ResourceLocation id = Rl.of(modId, "animated/" + UUID.nameUUIDFromBytes(file.toString().getBytes(StandardCharsets.UTF_8)));
        String name = kind + " " + file;
        NativeImage first = new NativeImage(player.width(), player.height(), false);
        try {
            int delay = player.next();
            copy(player, first);
            return all <= KEEP_ONE && kept + all <= KEEP_ALL ? new Kept(id, name, player, first, delay, all) : new Streamed(id, name, player, first, delay);
        } catch (IOException | RuntimeException | Error e) {
            first.close();
            throw e;
        }
    }

    private static void copy(Player from, NativeImage to) {
        int[] argb = from.argb();
        int w = from.width(), h = from.height();
        for (int y = 0, i = 0; y < h; y++) {
            for (int x = 0; x < w; x++, i++) {
                int c = argb[i]; // ARGB -> ABGR
                to.setPixelRGBA(x, y, (c & 0xFF00FF00) | ((c >> 16) & 0xFF) | ((c & 0xFF) << 16));
            }
        }
    }

    /**
     * Which frame of a kept picture shows {@code t} ms after it started.
     *
     * @param n   how many frames are decoded
     * @param all whether these are all there are; until then the last one waits for the next
     */
    static int frameAt(int[] delays, int n, boolean all, int plays, long t) {
        if (all) {
            long round = 0L;
            for (int i = 0; i < n; i++) round += delays[i];
            if (plays > 0 && t >= round * plays) return n - 1;
            t %= round;
        }
        for (int i = 0; i < n; i++) {
            t -= delays[i];
            if (t < 0) return i;
        }
        return n - 1;
    }

    /** A texture without a copy of its pixels in main memory (unlike DynamicTexture). */
    private static final class FrameTexture extends AbstractTexture {
        FrameTexture(int width, int height) {
            TextureUtil.prepareImage(getId(), width, height);
        }

        void show(NativeImage img) {
            bind();
            img.upload(0, 0, 0, false);
        }

        @Override
        public void load(ResourceManager resources) {
        }
    }

    private abstract static class Picture {
        final ResourceLocation id;
        final String name;
        final int width, height;
        final FrameTexture texture;
        long lastUsed = System.currentTimeMillis();
        /** Guarded by this: the background must not touch pictures that were closed. */
        boolean closed;

        Picture(ResourceLocation id, String name, Player player, NativeImage first) {
            this.id = id;
            this.name = name;
            width = player.width();
            height = player.height();
            texture = new FrameTexture(width, height);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            texture.show(first);
        }

        abstract void tick(long now);

        /** Makes the next frame; background, holding the lock. False if there is nothing more to do. */
        abstract boolean decode() throws IOException;

        abstract void free();

        void decodeLater() {
            BACKGROUND.execute(() -> {
                boolean more = false;
                synchronized (this) {
                    if (closed) return;
                    try {
                        more = decode();
                    } catch (Exception | OutOfMemoryError e) { // goes on with the frames it has
                        QuestClusters.LOGGER.warn("Stopped decoding {}: {}", name, e.toString());
                    }
                }
                if (more) decodeLater();
            });
        }

        /** Waits for the frame being decoded, if any. */
        final void close() {
            Minecraft.getInstance().getTextureManager().release(id);
            synchronized (this) {
                closed = true;
                free();
            }
        }
    }

    /** All frames stay decoded and are shown by the clock. */
    private static final class Kept extends Picture {
        final NativeImage[] images;
        final int[] delays;
        final int plays;
        final long bytes;
        /** Gone once every frame is decoded, and the file with it. */
        Player player;
        volatile int decoded = 1;
        volatile boolean all;
        long start;
        int shown;

        Kept(ResourceLocation id, String name, Player player, NativeImage first, int delay, long bytes) {
            super(id, name, player, first);
            this.player = player;
            this.bytes = bytes;
            plays = player.plays();
            images = new NativeImage[player.frames()];
            delays = new int[images.length];
            images[0] = first;
            delays[0] = delay;
            kept += bytes;
            if (images.length == 1) all = true;
            else decodeLater();
        }

        @Override
        boolean decode() throws IOException {
            int i = decoded;
            boolean ok = false;
            NativeImage img = null;
            try {
                img = new NativeImage(width, height, false);
                delays[i] = player.next();
                copy(player, img);
                images[i] = img;
                decoded = i + 1;
                ok = true;
            } finally {
                if (!ok && img != null) img.close();
                if (!ok || i + 1 == images.length) {
                    all = true;
                    player = null;
                }
            }
            return !all;
        }

        @Override
        void tick(long now) {
            if (start == 0L) start = now;
            boolean complete = all; // before the number, which is final then
            int i = frameAt(delays, decoded, complete, plays, now - start);
            if (i != shown) {
                shown = i;
                texture.show(images[i]);
            }
        }

        @Override
        void free() {
            kept -= bytes;
            for (NativeImage img : images) if (img != null) img.close();
        }
    }

    /** Played from its file: the next frame is decoded while the current one is shown. */
    private static final class Streamed extends Picture {
        final Player player;
        final NativeImage next;
        /** Frames still to be decoded, or -1 without end. */
        long left;
        int nextDelay;
        /** {@link #next} is complete and waits for its turn; the decoder rests until it was shown. */
        volatile boolean ready;
        long due;

        Streamed(ResourceLocation id, String name, Player player, NativeImage first, int delay) {
            super(id, name, player, first);
            this.player = player;
            next = first;
            nextDelay = delay;
            left = player.frames() == 1 ? 0L : player.plays() > 0 ? (long) player.frames() * player.plays() - 1 : -1L;
            due = System.currentTimeMillis() + delay;
            if (left != 0L) decodeLater();
        }

        @Override
        boolean decode() throws IOException {
            nextDelay = player.next();
            copy(player, next);
            if (left > 0) left--;
            ready = true;
            return false; // one at a time
        }

        @Override
        void tick(long now) {
            if (!ready || now < due) return;
            texture.show(next);
            // on time: from when it was due. Late (slow decoding, not drawn for a while): from now, without catching up
            due = (now - due > nextDelay ? now : due) + nextDelay;
            ready = false;
            if (left != 0L) decodeLater();
        }

        @Override
        void free() {
            next.close();
        }
    }
}
