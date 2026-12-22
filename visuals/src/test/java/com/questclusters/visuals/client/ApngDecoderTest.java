package com.questclusters.visuals.client;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.Deflater;

import static com.questclusters.visuals.client.ApngDecoder.*;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApngDecoderTest {
    private static final int R = 0xFFFF0000, G = 0xFF00FF00, B = 0xFF0000FF;

    /** Builds an animated PNG chunk by chunk. */
    private static final class File {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        int sequence;
        boolean first = true;

        File(int w, int h, int colourType, int frames, int plays) {
            out.writeBytes(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
            chunk(out, "IHDR", ByteBuffer.allocate(13).putInt(w).putInt(h).put((byte) 8).put((byte) colourType).put(new byte[3]).array());
            chunk(out, "acTL", ByteBuffer.allocate(8).putInt(frames).putInt(plays).array());
        }

        /** @param rows raw pixel rows, each with its filter byte */
        File frame(int x, int y, int w, int h, int num, int den, int dispose, int blend, byte[] rows) {
            chunk(out, "fcTL", ByteBuffer.allocate(26).putInt(sequence++).putInt(w).putInt(h).putInt(x).putInt(y)
                    .putShort((short) num).putShort((short) den).put((byte) dispose).put((byte) blend).array());
            byte[] data = deflate(rows);
            int half = data.length / 2; // in two chunks, as encoders do
            for (byte[] part : new byte[][]{Arrays.copyOf(data, half), Arrays.copyOfRange(data, half, data.length)}) {
                if (first) chunk(out, "IDAT", part);
                else chunk(out, "fdAT", ByteBuffer.allocate(4 + part.length).putInt(sequence++).put(part).array());
            }
            first = false;
            return this;
        }

        byte[] end() {
            chunk(out, "IEND", new byte[0]);
            return out.toByteArray();
        }
    }

    private static byte[] deflate(byte[] raw) {
        Deflater d = new Deflater();
        d.setInput(raw);
        d.finish();
        var out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        while (!d.finished()) out.write(buf, 0, d.deflate(buf));
        return out.toByteArray();
    }

    /** Rows of one RGBA colour. */
    private static byte[] solid(int w, int h, int argb) {
        ByteBuffer b = ByteBuffer.allocate(h * (1 + 4 * w));
        for (int y = 0; y < h; y++) {
            b.put((byte) 0);
            for (int x = 0; x < w; x++) b.putInt(argb << 8 | argb >>> 24);
        }
        return b.array();
    }

    private static int[] next(ApngDecoder d) throws IOException {
        d.next();
        return d.argb().clone();
    }

    @Test
    void framesBuildUpAndStartOver() throws IOException {
        ApngDecoder d = open(new File(4, 1, 6, 2, 3)
                .frame(0, 0, 4, 1, 1, 10, DISPOSE_NONE, BLEND_SOURCE, solid(4, 1, R))
                .frame(1, 0, 2, 1, 30, 100, DISPOSE_NONE, BLEND_OVER, solid(2, 1, G)).end());
        assertNotNull(d);
        assertArrayEquals(new int[]{4, 1, 2, 3}, new int[]{d.width(), d.height(), d.frames(), d.plays()});
        for (int round = 0; round < 3; round++) {
            assertEquals(100, d.next());
            assertArrayEquals(new int[]{R, R, R, R}, d.argb(), "round " + round);
            assertEquals(300, d.next());
            assertArrayEquals(new int[]{R, G, G, R}, d.argb());
        }
    }

    @Test
    void framesCanClearOrUndoThemselves() throws IOException {
        ApngDecoder d = open(new File(4, 1, 6, 4, 0)
                .frame(0, 0, 4, 1, 1, 10, DISPOSE_NONE, BLEND_SOURCE, solid(4, 1, R))
                .frame(0, 0, 2, 1, 1, 10, DISPOSE_PREVIOUS, BLEND_SOURCE, solid(2, 1, G))
                .frame(3, 0, 1, 1, 1, 10, DISPOSE_BACKGROUND, BLEND_SOURCE, solid(1, 1, B))
                .frame(0, 0, 1, 1, 1, 10, DISPOSE_NONE, BLEND_SOURCE, solid(1, 1, G)).end());
        for (int round = 0; round < 2; round++) {
            assertArrayEquals(new int[]{R, R, R, R}, next(d), "round " + round);
            assertArrayEquals(new int[]{G, G, R, R}, next(d));
            assertArrayEquals(new int[]{R, R, R, B}, next(d));
            assertArrayEquals(new int[]{G, R, R, 0}, next(d));
        }
    }

    @Test
    void transparentPixelsReplaceOrBlend() throws IOException {
        ApngDecoder d = open(new File(1, 1, 6, 4, 0)
                .frame(0, 0, 1, 1, 0, 0, DISPOSE_NONE, BLEND_SOURCE, solid(1, 1, R))
                .frame(0, 0, 1, 1, 0, 0, DISPOSE_NONE, BLEND_OVER, solid(1, 1, 0x0000FF00))
                .frame(0, 0, 1, 1, 0, 0, DISPOSE_NONE, BLEND_OVER, solid(1, 1, 0x800000FF))
                .frame(0, 0, 1, 1, 0, 0, DISPOSE_NONE, BLEND_SOURCE, solid(1, 1, 0x800000FF)).end());
        assertEquals(10, d.next(), "no delay of its own: not shown for 0 ms");
        assertArrayEquals(new int[]{R}, next(d), "nothing over red");
        assertArrayEquals(new int[]{0xFF7F0080}, next(d), "half blue over red");
        assertArrayEquals(new int[]{0x800000FF}, next(d), "half blue instead of it");
    }

    @Test
    void paletteIsKept() throws IOException {
        var f = new File(3, 1, 3, 2, 0);
        chunk(f.out, "PLTE", new byte[]{(byte) 255, 0, 0, 0, (byte) 255, 0, 0, 0, (byte) 255});
        chunk(f.out, "tRNS", new byte[]{(byte) 255, 0});
        ApngDecoder d = open(f.frame(0, 0, 3, 1, 1, 10, DISPOSE_NONE, BLEND_SOURCE, new byte[]{0, 0, 1, 2})
                .frame(1, 0, 1, 1, 1, 10, DISPOSE_NONE, BLEND_SOURCE, new byte[]{0, 2}).end());
        assertArrayEquals(new int[]{R, G & 0xFFFFFF, B}, next(d));
        assertArrayEquals(new int[]{R, B, B}, next(d));
    }

    @Test
    void aFrameLargerThanTheNativeStack() throws IOException {
        byte[] noise = new byte[300 * (1 + 4 * 300)];
        new Random(1).nextBytes(noise);
        for (int y = 0; y < 300; y++) noise[y * 1201] = 0;
        byte[] file = new File(300, 300, 6, 1, 0).frame(0, 0, 300, 300, 1, 10, DISPOSE_NONE, BLEND_SOURCE, noise).end();
        assertTrue(file.length > 300_000, "far more than the 64 KB that crashed the game");
        ByteBuffer rows = ByteBuffer.wrap(noise);
        int rgba = rows.getInt(1201 * 7 + 1 + 4 * 11);
        assertEquals(rgba << 24 | rgba >>> 8, next(open(file))[7 * 300 + 11]);
    }

    @Test
    void manyLargeFramesNeedTheMemoryOfOne() throws IOException {
        var f = new File(1024, 1024, 6, 600, 0);
        byte[] red = solid(1024, 1024, R), blue = solid(1024, 1024, B);
        for (int i = 0; i < 600; i++) f.frame(0, 0, 1024, 1024, 1, 10, DISPOSE_PREVIOUS, BLEND_SOURCE, i % 2 == 0 ? red : blue);
        ApngDecoder d = open(f.end());
        assertEquals(600, d.frames());
        for (int i = 0; i < 700; i++) {
            d.next();
            assertEquals(i % 600 % 2 == 0 ? R : B, d.argb()[1024 * 512 + 512], "frame " + i);
        }
    }

    @Test
    void sizesAreCheckedBeforeAnythingIsDecoded() {
        byte[] row = solid(1, 1, R);
        assertThrows(IOException.class, () -> open(new File(65535, 65535, 6, 1, 0).frame(0, 0, 1, 1, 1, 10, 0, 0, row).end()));
        assertThrows(IOException.class, () -> open(new File(4, 4, 6, 1, 0).frame(0, 0, 65535, 65535, 1, 10, 0, 0, row).end()));
        assertThrows(IOException.class, () -> open(new File(4, 4, 6, 1, 0).frame(0, 0, 0, 1, 1, 10, 0, 0, row).end()));
        assertThrows(IOException.class, () -> open(new File(4, 4, 6, 1, 0).frame(-1, 0, 1, 1, 1, 10, 0, 0, row).end()));
    }

    @Test
    void aFramePartlyOutsideThePictureIsCut() throws IOException {
        byte[] file = new File(4, 1, 6, 2, 0).frame(2, 0, 6, 3, 1, 10, DISPOSE_BACKGROUND, BLEND_SOURCE, solid(6, 3, G))
                .frame(9, 9, 1, 1, 1, 10, DISPOSE_BACKGROUND, BLEND_SOURCE, solid(1, 1, R)).end();
        ApngDecoder d = open(file);
        assertArrayEquals(new int[]{0, 0, G, G}, next(d));
        assertArrayEquals(new int[]{0, 0, 0, 0}, next(d));
        assertArrayEquals(new int[]{0, 0, G, G}, next(d));
    }

    @Test
    void plainPngIsNotAnimated() throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", out);
        assertNull(open(out.toByteArray()));
        assertNull(open(new byte[]{1, 2, 3}));
        assertNull(open(new byte[0]));
    }

    @Test
    void aBrokenFileFailsWithoutHanging() {
        byte[] whole = new File(64, 64, 6, 2, 0).frame(0, 0, 64, 64, 1, 10, DISPOSE_NONE, BLEND_SOURCE, solid(64, 64, R))
                .frame(0, 0, 64, 64, 1, 10, DISPOSE_NONE, BLEND_SOURCE, solid(64, 64, G)).end();
        for (int n = 0; n < whole.length; n++) {
            for (boolean flip : new boolean[]{false, true}) {
                byte[] broken = flip ? whole.clone() : Arrays.copyOf(whole, n);
                if (flip) broken[n] ^= 0x55;
                try {
                    ApngDecoder d = open(broken);
                    for (int i = 0; d != null && i < 4; i++) d.next();
                } catch (IOException | RuntimeException expected) {
                    // callers log it and show the picture without animation
                }
            }
        }
    }
}
