package com.questclusters.editor.client;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadataNode;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GifDecoderTest {
    private static final int R = 0xFFFF0000, G = 0xFF00FF00, B = 0xFF0000FF;

    /** One frame: a rectangle of one colour, drawn at (x, y). */
    private record Frame(int x, int y, int w, int h, int argb, String disposal, int delay) {
    }

    private static byte[] gif(int width, int height, Frame... frames) throws IOException {
        var writer = ImageIO.getImageWritersByFormatName("gif").next();
        var bytes = new ByteArrayOutputStream();
        try (var out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            var stream = writer.getDefaultStreamMetadata(null);
            var root = new IIOMetadataNode("javax_imageio_gif_stream_1.0");
            var screen = new IIOMetadataNode("LogicalScreenDescriptor");
            screen.setAttribute("logicalScreenWidth", "" + width);
            screen.setAttribute("logicalScreenHeight", "" + height);
            screen.setAttribute("colorResolution", "8");
            screen.setAttribute("pixelAspectRatio", "0");
            root.appendChild(screen);
            stream.mergeTree("javax_imageio_gif_stream_1.0", root);
            writer.prepareWriteSequence(stream);
            for (Frame f : frames) {
                Color c = new Color(f.argb());
                var colors = new IndexColorModel(1, 2, new byte[]{(byte) c.getRed(), 0}, new byte[]{(byte) c.getGreen(), 0}, new byte[]{(byte) c.getBlue(), 0});
                var img = new BufferedImage(f.w(), f.h(), BufferedImage.TYPE_BYTE_BINARY, colors);
                var meta = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(img), null);
                var tree = (Element) meta.getAsTree("javax_imageio_gif_image_1.0");
                var place = (Element) tree.getElementsByTagName("ImageDescriptor").item(0);
                place.setAttribute("imageLeftPosition", "" + f.x());
                place.setAttribute("imageTopPosition", "" + f.y());
                var control = (Element) tree.getElementsByTagName("GraphicControlExtension").item(0);
                control.setAttribute("disposalMethod", f.disposal());
                control.setAttribute("delayTime", "" + f.delay());
                var old = tree.getElementsByTagName("LocalColorTable");
                for (int i = 0; i < old.getLength(); i++) tree.removeChild(old.item(i));
                var table = new IIOMetadataNode("LocalColorTable"); // without one the file's black and white palette is used
                table.setAttribute("sizeOfLocalColorTable", "2");
                table.setAttribute("sortFlag", "FALSE");
                for (int i = 0; i < 2; i++) {
                    var entry = new IIOMetadataNode("ColorTableEntry");
                    entry.setAttribute("index", "" + i);
                    entry.setAttribute("red", "" + colors.getRed(i));
                    entry.setAttribute("green", "" + colors.getGreen(i));
                    entry.setAttribute("blue", "" + colors.getBlue(i));
                    table.appendChild(entry);
                }
                tree.insertBefore(table, place.getNextSibling());
                meta.setFromTree("javax_imageio_gif_image_1.0", tree);
                writer.writeToSequence(new IIOImage(img, null, meta), null);
            }
            writer.endWriteSequence();
        }
        writer.dispose();
        return bytes.toByteArray();
    }

    /** The next picture of a 4x1 GIF. */
    private static int[] next(GifDecoder d) throws IOException {
        d.next();
        return d.argb().clone();
    }

    @Test
    void framesBuildUpAndStartOver() throws IOException {
        var d = new GifDecoder(gif(4, 1, new Frame(0, 0, 4, 1, R, "doNotDispose", 5),
                new Frame(1, 0, 2, 1, G, "none", 7), new Frame(3, 0, 1, 1, B, "none", 0)));
        assertEquals(3, d.frames());
        assertArrayEquals(new int[]{4, 1}, new int[]{d.width(), d.height()});
        for (int round = 0; round < 3; round++) {
            assertEquals(50, d.next());
            assertArrayEquals(new int[]{R, R, R, R}, d.argb(), "round " + round);
            assertEquals(70, d.next());
            assertArrayEquals(new int[]{R, G, G, R}, d.argb());
            assertTrue(d.next() >= 20, "no delay of its own: not shown for 0 ms");
            assertArrayEquals(new int[]{R, G, G, B}, d.argb());
        }
    }

    @Test
    void framesCanClearOrUndoThemselves() throws IOException {
        var d = new GifDecoder(gif(4, 1, new Frame(0, 0, 4, 1, R, "doNotDispose", 5),
                new Frame(0, 0, 2, 1, G, "restoreToPrevious", 5),
                new Frame(3, 0, 1, 1, B, "restoreToBackgroundColor", 5),
                new Frame(0, 0, 1, 1, G, "none", 5)));
        for (int round = 0; round < 2; round++) {
            assertArrayEquals(new int[]{R, R, R, R}, next(d), "round " + round);
            assertArrayEquals(new int[]{G, G, R, R}, next(d));
            assertArrayEquals(new int[]{R, R, R, B}, next(d));
            assertArrayEquals(new int[]{G, R, R, 0}, next(d));
        }
    }

    @Test
    void aFramePartlyOutsideThePictureIsCut() throws IOException {
        assertArrayEquals(new int[]{0, 0, G, G}, next(new GifDecoder(gif(4, 1, new Frame(2, 0, 6, 3, G, "none", 5)))));
    }

    @Test
    void sizesAreCheckedBeforeAnythingIsDecoded() throws IOException {
        byte[] file = gif(4, 1, new Frame(0, 0, 4, 1, R, "none", 5));
        file[6] = file[7] = file[8] = file[9] = (byte) 0xFF; // claims 65535 x 65535: 16 GB per picture
        var e = assertThrows(IOException.class, () -> new GifDecoder(file));
        assertTrue(e.getMessage().contains("65535"), e.getMessage());
        assertThrows(IOException.class, () -> new GifDecoder("not a gif, but long enough".getBytes()));
        assertThrows(IOException.class, () -> new GifDecoder(new byte[0]));
    }

    @Test
    void manyLargeFramesNeedTheMemoryOfOne() throws IOException {
        Frame[] frames = new Frame[600];
        for (int i = 0; i < frames.length; i++) frames[i] = new Frame(0, 0, 1024, 1024, i % 2 == 0 ? R : B, "none", 5);
        var d = new GifDecoder(gif(1024, 1024, frames));
        assertEquals(600, d.frames());
        assertTrue(4L * 1024 * 1024 * 600 > Runtime.getRuntime().maxMemory() / 2, "2.3 GB decoded, " + (Runtime.getRuntime().maxMemory() >> 20) + " MB of heap");
        for (int i = 0; i < 700; i++) {
            d.next();
            assertEquals(i % 600 % 2 == 0 ? R : B, d.argb()[1024 * 512 + 512], "frame " + i);
        }
    }

    @Test
    void aBrokenFileFailsWithoutHanging() throws IOException {
        byte[] whole = gif(64, 64, new Frame(0, 0, 64, 64, R, "none", 5), new Frame(0, 0, 64, 64, G, "none", 5));
        for (int n = 0; n < whole.length; n += 7) {
            byte[] part = java.util.Arrays.copyOf(whole, n);
            try {
                var d = new GifDecoder(part);
                for (int i = 0; i < 4; i++) d.next();
            } catch (IOException | RuntimeException expected) {
                // callers log it and go on without the picture
            }
        }
    }
}
