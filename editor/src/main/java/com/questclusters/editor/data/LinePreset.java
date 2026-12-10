package com.questclusters.editor.data;

import java.util.List;

/**
 * A named look for decorative lines: an image (or {@code ""} for the built-in texture) repeated along the line,
 * with optional scrolling flow, tint colour, thickness multiplier, and path routing mode.
 *
 * @param id      stable id referenced by chapters and nodes (short random hex)
 * @param name    shown in menus
 * @param texture image reference as FTB Library's image picker returns it (sprite id or texture path), a .gif
 *                texture, or {@code ""} to use the built-in decorative line texture
 * @param scroll  how fast the image flows along the line, in image repeats per second (negative: towards the
 *                start); 0 = still
 * @param color   tint multiplied with the image (ARGB); white keeps the image's own colours (or built-in teal when
 *                {@code texture} is empty)
 * @param width   line thickness relative to the built-in line, 0.25 to 4
 * @param routing path geometry: {@code straight}, {@code bezier}, {@code orthogonal}, or {@code arc}
 */
public record LinePreset(String id, String name, String texture, float scroll, int color, float width, String routing) {
    public static final int MAX = 64;
    public static final int MAX_NAME = 64;
    public static final float MAX_SCROLL = 20F;
    public static final float MIN_WIDTH = 0.25F, MAX_WIDTH = 4F;
    public static final int WHITE = 0xFFFFFFFF;

    public static final String ROUTING_STRAIGHT = "straight";
    public static final String ROUTING_BEZIER = "bezier";
    public static final String ROUTING_ORTHOGONAL = "orthogonal";
    public static final String ROUTING_ARC = "arc";
    public static final List<String> ROUTINGS = List.of(
            ROUTING_STRAIGHT, ROUTING_BEZIER, ROUTING_ORTHOGONAL, ROUTING_ARC);

    public LinePreset {
        id = id == null ? "" : id;
        name = name == null ? "" : name;
        texture = texture == null ? "" : texture;
        routing = routing != null && ROUTINGS.contains(routing) ? routing : ROUTING_STRAIGHT;
    }

    public LinePreset(String id, String name, String texture) {
        this(id, name, texture, 0F);
    }

    public LinePreset(String id, String name, String texture, float scroll) {
        this(id, name, texture, scroll, WHITE, 1F, ROUTING_STRAIGHT);
    }

    public LinePreset(String id, String name, String texture, float scroll, int color, float width) {
        this(id, name, texture, scroll, color, width, ROUTING_STRAIGHT);
    }

    public LinePreset withName(String newName) {
        return new LinePreset(id, newName, texture, scroll, color, width, routing);
    }

    public LinePreset withTexture(String newTexture) {
        return new LinePreset(id, name, newTexture, scroll, color, width, routing);
    }

    public LinePreset withScroll(float newScroll) {
        return new LinePreset(id, name, texture, newScroll, color, width, routing);
    }

    public LinePreset withLook(int newColor, float newWidth) {
        return new LinePreset(id, name, texture, scroll, newColor, newWidth, routing);
    }

    public LinePreset withRouting(String newRouting) {
        return new LinePreset(id, name, texture, scroll, color, width, newRouting);
    }

    public boolean isValid() {
        return !id.isEmpty() && id.length() <= 32 && id.matches("[0-9a-z_]+") && name.length() <= MAX_NAME
                && texture.length() <= 256 && Float.isFinite(scroll) && Math.abs(scroll) <= MAX_SCROLL
                && Float.isFinite(width) && width >= MIN_WIDTH && width <= MAX_WIDTH
                && ROUTINGS.contains(routing);
    }

    public static String newId() {
        return Long.toHexString(java.util.concurrent.ThreadLocalRandom.current().nextLong() & 0xFFFFFFFFFFFFL);
    }
}
