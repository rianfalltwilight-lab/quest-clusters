package com.questclusters.editor.client;

import com.questclusters.client.AnimatedPictures;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStreamImpl;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;

/**
 * Plays a GIF from its file: hands out one frame after the other, each composited to the full picture, and starts over
 * after the last one. Holds the file and one picture, however many frames there are.
 */
public final class GifDecoder implements AnimatedPictures.Player {
    /** Longest side of a picture, and of each frame in it. */
    public static final int MAX_SIDE = 2048;
    private static final int MIN_DELAY = 20;

    private final int width, height, frames;
    private final ImageReader reader;
    private BufferedImage canvas;
    private BufferedImage beforeLast;
    private int[] lastRect;
    private String lastDisposal = "none";
    private int next;

    /** Reads the sizes only; no pixel is decoded and nothing is allocated before they are known to be reasonable. */
    public GifDecoder(byte[] file) throws IOException {
        if (file.length < 13 || file[0] != 'G' || file[1] != 'I' || file[2] != 'F') throw new IOException("not a GIF file");
        reader = ImageIO.getImageReadersByFormatName("gif").next();
        reader.setInput(new Bytes(file), false);
        frames = reader.getNumImages(true);
        if (frames < 1) throw new IOException("no picture in it");
        int w = unsignedShort(file, 6), h = unsignedShort(file, 8);
        width = w > 0 && h > 0 ? w : reader.getWidth(0);
        height = w > 0 && h > 0 ? h : reader.getHeight(0);
        checkSide(width, height);
    }

    private static void checkSide(int w, int h) throws IOException {
        if (w > MAX_SIDE || h > MAX_SIDE) throw new IOException("too large: " + w + " x " + h + " px, at most " + MAX_SIDE);
    }

    private static int unsignedShort(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8;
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
        return frames;
    }

    @Override
    public int[] argb() {
        return ((DataBufferInt) canvas.getRaster().getDataBuffer()).getData();
    }

    @Override
    public int next() throws IOException {
        int i = next;
        if (i == 0 || canvas == null) {
            canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            beforeLast = null;
            lastRect = null;
            lastDisposal = "none";
        }
        disposeLast();
        checkSide(reader.getWidth(i), reader.getHeight(i));
        BufferedImage frame = reader.read(i);
        Node meta = reader.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0");
        Node place = child(meta, "ImageDescriptor"), control = child(meta, "GraphicControlExtension");
        int x = attribute(place, "imageLeftPosition", 0), y = attribute(place, "imageTopPosition", 0);
        String disposal = control == null ? "none" : control.getAttributes().getNamedItem("disposalMethod").getNodeValue();
        beforeLast = "restoreToPrevious".equals(disposal) ? copy(canvas) : null;
        Graphics2D g = canvas.createGraphics();
        g.drawImage(frame, x, y, null);
        g.dispose();
        lastRect = new int[]{x, y, frame.getWidth(), frame.getHeight()};
        lastDisposal = disposal;
        next = (i + 1) % frames;
        return Math.max(MIN_DELAY, attribute(control, "delayTime", 10) * 10);
    }

    /** What the frame before asked to happen to it once it has been shown. */
    private void disposeLast() {
        if ("restoreToBackgroundColor".equals(lastDisposal) && lastRect != null) {
            Graphics2D g = canvas.createGraphics();
            g.setComposite(AlphaComposite.Clear);
            g.fillRect(lastRect[0], lastRect[1], lastRect[2], lastRect[3]);
            g.dispose();
        } else if ("restoreToPrevious".equals(lastDisposal) && beforeLast != null) {
            canvas = beforeLast;
            beforeLast = null;
        }
    }

    private static BufferedImage copy(BufferedImage src) {
        BufferedImage c = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        c.setData(src.getRaster());
        return c;
    }

    private static Node child(Node n, String name) {
        for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (name.equals(c.getNodeName())) return c;
        }
        return null;
    }

    private static int attribute(Node n, String name, int otherwise) {
        NamedNodeMap all = n == null ? null : n.getAttributes();
        Node a = all == null ? null : all.getNamedItem(name);
        try {
            return a == null ? otherwise : Integer.parseInt(a.getNodeValue());
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    /** The file as ImageIO wants it; its own memory stream would keep a second copy. */
    private static final class Bytes extends ImageInputStreamImpl {
        private final byte[] file;

        Bytes(byte[] file) {
            this.file = file;
        }

        @Override
        public int read() {
            bitOffset = 0;
            return streamPos < file.length ? file[(int) streamPos++] & 0xFF : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            bitOffset = 0;
            if (streamPos >= file.length) return len == 0 ? 0 : -1;
            int n = (int) Math.min(len, file.length - streamPos);
            System.arraycopy(file, (int) streamPos, b, off, n);
            streamPos += n;
            return n;
        }

        @Override
        public long length() {
            return file.length;
        }
    }
}
