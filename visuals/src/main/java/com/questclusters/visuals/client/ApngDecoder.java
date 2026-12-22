package com.questclusters.visuals.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.questclusters.client.AnimatedPictures;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Plays an animated PNG from its file (see the APNG spec: acTL, fcTL, fdAT chunks). Each frame is turned into a PNG of
 * its own when its turn comes, read by Minecraft, and drawn on the canvas. Holds the file and one picture (two if a
 * frame is taken back after it was shown), however many frames there are.
 */
public final class ApngDecoder implements AnimatedPictures.Player {
    public static final int MAX_FRAMES = 10_000;
    /** Longest side of the picture, and of each frame in it. */
    public static final int MAX_SIDE = 4096;
    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    static final int DISPOSE_NONE = 0, DISPOSE_BACKGROUND = 1, DISPOSE_PREVIOUS = 2;
    static final int BLEND_SOURCE = 0, BLEND_OVER = 1;

    /** A piece of the file. */
    private record Slice(int at, int length) {
    }

    /** One frame, placed at (x, y) on the canvas; its image data may be spread over several chunks. */
    private record Frame(int x, int y, int width, int height, int delay, int dispose, int blend, List<Slice> data) {
    }

    private final byte[] file;
    private final int width, height, plays;
    private final Slice header;
    /** Palette and transparent colour: every frame's PNG needs them. */
    private final List<Slice> colours;
    private final List<Frame> frames;

    private final int[] canvas;
    private int[] beforeLast;
    private int next;

    private ApngDecoder(byte[] file, int width, int height, int plays, Slice header, List<Slice> colours, List<Frame> frames) {
        this.file = file;
        this.width = width;
        this.height = height;
        this.plays = plays;
        this.header = header;
        this.colours = colours;
        this.frames = frames;
        canvas = new int[width * height];
    }

    /** Reads the structure of the file, no pixels. Null if it is a plain PNG (or none at all). */
    public static ApngDecoder open(byte[] file) throws IOException {
        if (file.length < 8 || !Arrays.equals(file, 0, 8, SIGNATURE, 0, 8)) return null;
        ByteBuffer b = ByteBuffer.wrap(file);
        Slice header = null;
        int width = 0, height = 0, plays = -1;
        List<Slice> colours = new ArrayList<>(), data = null;
        List<Frame> frames = new ArrayList<>();
        // a file that ends too early plays as far as it goes
        for (int at = 8; at + 12 <= file.length; ) {
            int length = b.getInt(at);
            if (length < 0 || length > file.length - at - 12) break;
            String type = new String(file, at + 4, 4, StandardCharsets.ISO_8859_1);
            Slice body = new Slice(at + 8, length);
            at += 12 + length;
            if (header == null) {
                if (!type.equals("IHDR") || length != 13) return null;
                header = body;
                width = b.getInt(body.at());
                height = b.getInt(body.at() + 4);
                continue;
            }
            switch (type) {
                case "acTL" -> {
                    if (length < 8) throw new IOException("broken animation header");
                    plays = Math.max(0, b.getInt(body.at() + 4));
                }
                case "PLTE", "tRNS" -> colours.add(body);
                case "fcTL" -> {
                    if (length < 26) throw new IOException("broken frame header");
                    if (frames.size() >= MAX_FRAMES) throw new IOException("more than " + MAX_FRAMES + " frames");
                    data = new ArrayList<>();
                    frames.add(frame(b, body.at(), data));
                }
                case "IDAT" -> {
                    if (data != null) data.add(body); // the plain picture is a frame only if a frame header came before it
                }
                case "fdAT" -> {
                    if (data != null && length > 4) data.add(new Slice(body.at() + 4, length - 4)); // after a sequence number
                }
                default -> {
                }
            }
        }
        frames.removeIf(f -> f.data().isEmpty());
        if (plays < 0 || frames.isEmpty()) return null;
        checkSide(width, height);
        for (Frame f : frames) {
            checkSide(f.width(), f.height());
            if (f.x() < 0 || f.y() < 0) throw new IOException("frame outside of the picture");
        }
        return new ApngDecoder(file, width, height, plays, header, colours, frames);
    }

    private static Frame frame(ByteBuffer b, int at, List<Slice> data) {
        int num = b.getShort(at + 20) & 0xFFFF, den = b.getShort(at + 22) & 0xFFFF;
        int delay = Math.max(10, Math.round(1000F * num / (den == 0 ? 100 : den))); // browsers clamp tiny delays too
        return new Frame(b.getInt(at + 12), b.getInt(at + 16), b.getInt(at + 4), b.getInt(at + 8), delay, b.get(at + 24), b.get(at + 25), data);
    }

    private static void checkSide(int w, int h) throws IOException {
        if (w <= 0 || h <= 0 || w > MAX_SIDE || h > MAX_SIDE) throw new IOException("size " + w + " x " + h + " px, at most " + MAX_SIDE);
    }

    @Override
    public int width() {
        return width;
    }

    @Override
    public int height() {
        return height;
    }

    @Override
    public int frames() {
        return frames.size();
    }

    @Override
    public int plays() {
        return plays;
    }

    @Override
    public int[] argb() {
        return canvas;
    }

    @Override
    public int next() throws IOException {
        if (next == 0) Arrays.fill(canvas, 0);
        else takeBack(frames.get(next - 1));
        Frame f = frames.get(next);
        if (f.dispose() == DISPOSE_PREVIOUS) {
            if (beforeLast == null) beforeLast = new int[canvas.length];
            System.arraycopy(canvas, 0, beforeLast, 0, canvas.length);
        }
        // from a stream: read(byte[]) puts the file on LWJGL's 64 KB stack and dies of anything larger
        try (NativeImage img = NativeImage.read(new ByteArrayInputStream(png(f)))) {
            int w = Math.min(f.width(), width - f.x()), h = Math.min(f.height(), height - f.y());
            for (int y = 0; y < h; y++) {
                for (int x = 0, i = (f.y() + y) * width + f.x(); x < w; x++, i++) {
                    int c = img.getPixelRGBA(x, y); // ABGR -> ARGB
                    int src = (c & 0xFF00FF00) | ((c >> 16) & 0xFF) | ((c & 0xFF) << 16);
                    canvas[i] = f.blend() == BLEND_OVER ? over(src, canvas[i]) : src;
                }
            }
        }
        next = (next + 1) % frames.size();
        return f.delay();
    }

    /** What the frame asked to happen to it once it has been shown. */
    private void takeBack(Frame f) {
        if (f.dispose() == DISPOSE_BACKGROUND) {
            int to = Math.min(width, f.x() + f.width());
            for (int y = f.y(); y < Math.min(height, f.y() + f.height()); y++) {
                if (f.x() < to) Arrays.fill(canvas, y * width + f.x(), y * width + to, 0);
            }
        } else if (f.dispose() == DISPOSE_PREVIOUS && beforeLast != null) {
            System.arraycopy(beforeLast, 0, canvas, 0, canvas.length);
        }
    }

    /** The frame as a plain PNG file. */
    private byte[] png(Frame f) {
        byte[] hdr = Arrays.copyOfRange(file, header.at(), header.at() + header.length());
        ByteBuffer.wrap(hdr).putInt(0, f.width()).putInt(4, f.height());
        int size = 0;
        for (Slice s : f.data()) size += s.length();
        byte[] idat = new byte[size];
        int n = 0;
        for (Slice s : f.data()) {
            System.arraycopy(file, s.at(), idat, n, s.length());
            n += s.length();
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream(size + 1024);
        png.writeBytes(SIGNATURE);
        chunk(png, "IHDR", hdr);
        for (Slice s : colours) {
            chunk(png, new String(file, s.at() - 4, 4, StandardCharsets.ISO_8859_1), Arrays.copyOfRange(file, s.at(), s.at() + s.length()));
        }
        chunk(png, "IDAT", idat);
        chunk(png, "IEND", new byte[0]);
        return png.toByteArray();
    }

    static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] t = type.getBytes(StandardCharsets.ISO_8859_1);
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        out.writeBytes(t);
        out.writeBytes(data);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    /** Source-over blend of two ARGB pixels. */
    private static int over(int src, int dst) {
        int sa = src >>> 24;
        if (sa == 255) return src;
        if (sa == 0) return dst;
        float a = sa / 255F, b = (dst >>> 24) / 255F * (1 - a), oa = a + b;
        int r = Math.round((((src >> 16) & 255) * a + ((dst >> 16) & 255) * b) / oa);
        int g = Math.round((((src >> 8) & 255) * a + ((dst >> 8) & 255) * b) / oa);
        int bl = Math.round(((src & 255) * a + (dst & 255) * b) / oa);
        return (Math.round(oa * 255) << 24) | (r << 16) | (g << 8) | bl;
    }
}
