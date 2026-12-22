package com.questclusters.visuals.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.questclusters.client.AnimatedPictures;
import com.questclusters.visuals.QuestClustersVisuals;
import net.minecraft.resources.ResourceLocation;

/**
 * Animated PNGs: any image whose name ends in {@code .apng.png} (the convention Certain Questing Additions used) plays;
 * the texture with its current frame is bound instead of the file. Works wherever FTB Library draws an image icon
 * (quest icons, description images, chapter images...).
 */
public final class ApngTextures {
    private static final AnimatedPictures PICTURES = new AnimatedPictures(QuestClustersVisuals.MOD_ID, "animated PNG", ApngDecoder::open);

    private ApngTextures() {
    }

    public static boolean isApngName(ResourceLocation rl) {
        return rl.getPath().endsWith(".apng.png");
    }

    /** The texture with the current frame; null if this is no animated PNG or cannot be played. */
    public static ResourceLocation currentFrame(ResourceLocation rl) {
        return rl == null || !isApngName(rl) ? null : PICTURES.frame(rl);
    }

    /** Binds the current frame if the texture is an animated PNG; false = let FTB Library bind it normally. */
    public static boolean bindIfAnimated(ResourceLocation rl) {
        ResourceLocation frame = currentFrame(rl);
        if (frame == null) return false;
        RenderSystem.setShaderTexture(0, frame);
        return true;
    }

    /** Resource reload: drop decoded animations so changed packs are picked up. */
    public static void clear() {
        PICTURES.clear();
    }

    /** See {@link AnimatedPictures#mode}. */
    public static String mode(ResourceLocation rl) {
        return PICTURES.mode(rl);
    }
}
