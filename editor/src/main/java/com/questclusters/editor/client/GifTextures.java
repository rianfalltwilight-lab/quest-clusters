package com.questclusters.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.questclusters.client.AnimatedPictures;
import com.questclusters.editor.QuestClustersEditor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Animated GIFs from resource packs (see {@link AnimatedPictures} for how they are played). */
public final class GifTextures {
    private static final AnimatedPictures PICTURES = new AnimatedPictures(QuestClustersEditor.MOD_ID, "GIF", GifDecoder::new);

    private GifTextures() {
    }

    /** All GIFs under textures/ in the loaded resource packs, sorted. */
    public static List<ResourceLocation> list() {
        List<ResourceLocation> out = new ArrayList<>(Minecraft.getInstance().getResourceManager()
                .listResources("textures", rl -> rl.getPath().toLowerCase(Locale.ROOT).endsWith(".gif")).keySet());
        out.sort(Comparator.comparing(ResourceLocation::toString));
        return out;
    }

    public static float aspect(ResourceLocation gif) {
        int[] size = PICTURES.size(gif);
        return size == null ? 1F : size[0] / (float) size[1];
    }

    /** Draws the current frame tinted with argb; false if the GIF cannot be decoded. */
    public static boolean draw(GuiGraphics g, ResourceLocation gif, int x, int y, int w, int h, int argb) {
        ResourceLocation frame = PICTURES.frame(gif);
        if (frame == null) return false;
        int[] size = PICTURES.size(gif);
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(((argb >> 16) & 0xFF) / 255F, ((argb >> 8) & 0xFF) / 255F, (argb & 0xFF) / 255F, (argb >>> 24) / 255F);
        g.blit(frame, x, y, w, h, 0, 0, size[0], size[1], size[0], size[1]);
        RenderSystem.setShaderColor(1F, 1F, 1F, 1F);
        return true;
    }

    /** The texture holding the GIF's current frame (for callers that draw it themselves), or null. */
    public static ResourceLocation currentFrame(ResourceLocation gif) {
        return PICTURES.frame(gif);
    }

    /** Resource reload: a pack may have replaced a GIF, or fixed one that could not be decoded. */
    public static void clear() {
        PICTURES.clear();
    }

    /** See {@link AnimatedPictures#mode}. */
    public static String mode(ResourceLocation gif) {
        return PICTURES.mode(gif);
    }
}
