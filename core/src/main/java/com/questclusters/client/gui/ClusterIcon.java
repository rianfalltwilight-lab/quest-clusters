package com.questclusters.client.gui;

import com.questclusters.client.Textures;
import com.questclusters.compat.RawIcon;
import com.questclusters.data.ClusterStyle;
import com.questclusters.data.QuestCluster;
import com.questclusters.platform.Ftbq;
import com.questclusters.platform.Stacks;
import dev.ftb.mods.ftblibrary.icon.Icon;
import dev.ftb.mods.ftblibrary.icon.ItemIcon;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestLink;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Resolves and draws a cluster's title icon: an item stack ({@code item:...}), a texture (including block/item atlas
 * sprite ids, {@code .mcmeta} frame animations, GIFs and APNGs), an entity model ({@code entity:...} when visuals is
 * installed), or {@code auto} (the first visible quest's own icon).
 */
public final class ClusterIcon {
    private static final Map<String, Icon> ICON_CACHE = new HashMap<>();
    private static Object cachedFile;

    private ClusterIcon() {
    }

    private static void checkCache() {
        if (cachedFile != ClientQuestFile.INSTANCE || ICON_CACHE.size() > 256) {
            ICON_CACHE.clear();
            cachedFile = ClientQuestFile.INSTANCE;
        }
    }

    /** True when this cluster currently has a non-empty icon to draw on the canvas. */
    public static boolean hasDrawable(QuestCluster cluster) {
        String spec = cluster.style().icon();
        if (spec.isEmpty()) {
            return false;
        }
        if (ClusterStyle.AUTO_ICON.equals(spec)) {
            return !autoIcon(cluster).isEmpty();
        }
        if (isPlainTexture(spec)) {
            return Textures.file(spec) != null;
        }
        return !specialIcon(spec).isEmpty();
    }

    /**
     * Draws the cluster's title icon inside the {@code size x size} square at {@code (x, y)}, preserving aspect ratio
     * for non-square textures and honouring {@code .mcmeta} frame animations.
     */
    public static void draw(GuiGraphics g, QuestCluster cluster, int x, int y, int size, float alpha) {
        if (size <= 0) {
            return;
        }
        String spec = cluster.style().icon();
        if (spec.isEmpty()) {
            return;
        }
        if (ClusterStyle.AUTO_ICON.equals(spec)) {
            drawFtbIcon(g, autoIcon(cluster), x, y, size);
            return;
        }
        if (isPlainTexture(spec)) {
            drawTexture(g, spec, x, y, size, alpha);
            return;
        }
        drawFtbIcon(g, specialIcon(spec), x, y, size);
    }

    /** An FTB Library {@link Icon} for menus and search result rows ({@link Icon#empty()} if none). */
    public static Icon asFtbIcon(QuestCluster cluster) {
        String spec = cluster.style().icon();
        if (spec.isEmpty()) {
            return Icon.empty();
        }
        if (ClusterStyle.AUTO_ICON.equals(spec)) {
            return autoIcon(cluster);
        }
        if (isPlainTexture(spec)) {
            ResourceLocation rl = Textures.file(spec);
            return rl == null ? Icon.empty() : Icon.getIcon(rl);
        }
        return specialIcon(spec);
    }

    /** Current {@link ItemStack} if the cluster's icon is an {@code item:...} spec, else {@link ItemStack#EMPTY}. */
    public static ItemStack currentItemStack(QuestCluster cluster) {
        String spec = cluster.style().icon();
        if (!spec.startsWith("item:")) {
            return ItemStack.EMPTY;
        }
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        return Stacks.parseItemIcon(spec.substring(5), file == null ? null : Ftbq.registries(file));
    }

    /** Current texture location if the cluster's icon is a texture spec, else {@code null}. */
    public static ResourceLocation currentTexture(QuestCluster cluster) {
        String spec = cluster.style().icon();
        if (spec.isEmpty() || ClusterStyle.AUTO_ICON.equals(spec) || spec.startsWith("item:")
                || spec.startsWith("entity:") || spec.startsWith("#") || spec.startsWith("color:")) {
            return null;
        }
        return ResourceLocation.tryParse(spec);
    }

    /**
     * Plain PNG textures (and atlas sprite ids like {@code minecraft:item/apple}) are drawn via {@link ClusterRender}
     * so {@code .mcmeta} frame strips play frame-by-frame instead of drawing the whole strip, and non-square images
     * keep their aspect ratio. GIFs and APNGs go through FTB's {@link Icon} hooks.
     */
    public static boolean isPlainTexture(String spec) {
        if (spec.isEmpty() || ClusterStyle.AUTO_ICON.equals(spec)
                || spec.startsWith("item:") || spec.startsWith("entity:")
                || spec.startsWith("#") || spec.startsWith("color:")
                || spec.startsWith("http:") || spec.startsWith("https:")) {
            return false;
        }
        String lower = spec.toLowerCase(Locale.ROOT);
        return !lower.endsWith(".gif") && !lower.endsWith(".apng.png");
    }

    private static Icon autoIcon(QuestCluster cluster) {
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        if (file == null) {
            return Icon.empty();
        }
        boolean edit = ClusterWidgets.canEdit();
        Icon fallbackImage = Icon.empty();
        for (long id : cluster.members()) {
            Object obj = Ftbq.lookup(file, id);
            if (!(obj instanceof Movable m) || (!edit && !ClusterWidgets.isVisibleToPlayer(m))) {
                continue;
            }
            if (obj instanceof Quest q) {
                Icon ic = q.getIcon();
                if (!usable(ic)) continue;
                return ic;
            }
            if (obj instanceof QuestLink link) {
                Quest q = link.getQuest().orElse(null);
                if (q != null && usable(q.getIcon())) {
                    return q.getIcon();
                }
            }
            if (fallbackImage.isEmpty() && obj instanceof ChapterImage img
                    && !Ftbq.clickData(img).startsWith("quest_enhance:") && usable(img.getImage())) {
                fallbackImage = img.getImage();
            }
        }
        return fallbackImage;
    }

    private static Icon specialIcon(String spec) {
        checkCache();
        return ICON_CACHE.computeIfAbsent(spec, ClusterIcon::resolveSpecial);
    }

    private static Icon resolveSpecial(String spec) {
        if (spec.startsWith("item:")) {
            ClientQuestFile file = ClientQuestFile.INSTANCE;
            ItemStack stack = Stacks.parseItemIcon(spec.substring(5), file == null ? null : Ftbq.registries(file));
            if (!stack.isEmpty()) {
                return ItemIcon.getItemIcon(stack);
            }
            Icon raw = Icon.getIcon(spec);
            return usable(raw) ? raw : Icon.empty();
        }
        Icon ic = Icon.getIcon(spec);
        return usable(ic) ? ic : Icon.empty();
    }

    private static boolean usable(Icon icon) {
        return icon != null && !icon.isEmpty() && !(icon instanceof RawIcon);
    }

    private static void drawFtbIcon(GuiGraphics g, Icon icon, int x, int y, int size) {
        if (!usable(icon)) {
            return;
        }
        icon.draw(g, x, y, size, size);
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
    }

    private static void drawTexture(GuiGraphics g, String spec, int x, int y, int size, float alpha) {
        ResourceLocation rl = Textures.file(spec);
        if (rl == null) {
            return;
        }
        int dw = size, dh = size;
        int[] dims = Textures.size(rl);
        if (dims != null) {
            Textures.Animation anim = Textures.animation(rl);
            int fw = anim != null ? anim.frameWidth() : dims[0];
            int fh = anim != null ? anim.frameHeight() : dims[2];
            if (fw > 0 && fh > 0 && fw != fh) {
                if (fw > fh) {
                    dh = Math.max(1, Math.round(size * (fh / (float) fw)));
                } else {
                    dw = Math.max(1, Math.round(size * (fw / (float) fh)));
                }
            }
        }
        int dx = x + (size - dw) / 2;
        int dy = y + (size - dh) / 2;
        ClusterRender.textureFill(g, spec, ClusterStyle.MODE_STRETCH, 0, dx, dy, dw, dh, 1F, alpha);
    }
}
