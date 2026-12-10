package com.questclusters.data;

/**
 * Optional look of a cluster. Colour value 0 means "automatic": title white, subtitle light grey, border follows
 * progress (like quest outlines), frame uses the box colour.
 *
 * @param background        texture of the box background ("" = plain colour), e.g. "minecraft:textures/block/stone.png"
 * @param backgroundMode    how the texture fills the box: 0 stretch, 1 tile, 2 nine-slice
 * @param sliceBorder       nine-slice border width in texture pixels
 * @param backgroundOnFrame also draw the texture behind the expanded frame
 * @param freeBox           the collapsed box keeps its own position: dragging it leaves the members where they are,
 *                          and moving the members (frame drag, FTB Quests' tools) leaves the box
 * @param icon              optional title icon drawn before the text ("" = none, "auto" = first quest's icon,
 *                          "item:<id>..." = item stack, "entity:..." = entity model, or a texture location)
 */
public record ClusterStyle(int titleColor, int subtitleColor, int borderColor, int frameColor,
                           String background, int backgroundMode, int sliceBorder, boolean backgroundOnFrame,
                           boolean freeBox, String icon) {
    public static final String AUTO_ICON = "auto";
    public static final ClusterStyle DEFAULT = new ClusterStyle(0, 0, 0, 0, "", 0, 4, false, false, "");
    public static final int DEFAULT_TITLE = 0xFFFFFFFF;
    public static final int DEFAULT_SUBTITLE = 0xFFBBBBBB;
    public static final int MODE_STRETCH = 0, MODE_TILE = 1, MODE_NINE_SLICE = 2;
    public static final int MAX_BACKGROUND_LENGTH = 256;
    public static final int MAX_ICON_LENGTH = 1024;

    public ClusterStyle {
        background = background == null ? "" : background;
        backgroundMode = Math.max(0, Math.min(2, backgroundMode));
        sliceBorder = Math.max(0, Math.min(64, sliceBorder));
        icon = icon == null ? "" : icon.strip();
    }

    public ClusterStyle(int titleColor, int subtitleColor, int borderColor, int frameColor,
                        String background, int backgroundMode, int sliceBorder, boolean backgroundOnFrame, boolean freeBox) {
        this(titleColor, subtitleColor, borderColor, frameColor, background, backgroundMode, sliceBorder, backgroundOnFrame, freeBox, "");
    }

    public ClusterStyle(int titleColor, int subtitleColor, int borderColor, int frameColor) {
        this(titleColor, subtitleColor, borderColor, frameColor, "", 0, 4, false, false, "");
    }

    public int titleOr() {
        return titleColor != 0 ? titleColor : DEFAULT_TITLE;
    }

    public int subtitleOr() {
        return subtitleColor != 0 ? subtitleColor : DEFAULT_SUBTITLE;
    }

    public boolean hasBackground() {
        return !background.isEmpty();
    }

    public boolean hasIcon() {
        return !icon.isEmpty();
    }

    public boolean isAutoIcon() {
        return AUTO_ICON.equals(icon);
    }

    public boolean isDefault() {
        return equals(DEFAULT);
    }

    public ClusterStyle withTitle(int c) {
        return new ClusterStyle(c, subtitleColor, borderColor, frameColor, background, backgroundMode, sliceBorder, backgroundOnFrame, freeBox, icon);
    }

    public ClusterStyle withSubtitle(int c) {
        return new ClusterStyle(titleColor, c, borderColor, frameColor, background, backgroundMode, sliceBorder, backgroundOnFrame, freeBox, icon);
    }

    public ClusterStyle withBorder(int c) {
        return new ClusterStyle(titleColor, subtitleColor, c, frameColor, background, backgroundMode, sliceBorder, backgroundOnFrame, freeBox, icon);
    }

    public ClusterStyle withFrame(int c) {
        return new ClusterStyle(titleColor, subtitleColor, borderColor, c, background, backgroundMode, sliceBorder, backgroundOnFrame, freeBox, icon);
    }

    public ClusterStyle withBackground(String texture, int mode, int border, boolean onFrame) {
        return new ClusterStyle(titleColor, subtitleColor, borderColor, frameColor, texture, mode, border, onFrame, freeBox, icon);
    }

    public ClusterStyle withFreeBox(boolean free) {
        return new ClusterStyle(titleColor, subtitleColor, borderColor, frameColor, background, backgroundMode, sliceBorder, backgroundOnFrame, free, icon);
    }

    public ClusterStyle withIcon(String newIcon) {
        return new ClusterStyle(titleColor, subtitleColor, borderColor, frameColor, background, backgroundMode, sliceBorder, backgroundOnFrame, freeBox, newIcon);
    }
}
