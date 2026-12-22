package com.questclusters.visuals.client;

import com.questclusters.platform.Rl;
import com.questclusters.client.DevSelfTest;
import dev.ftb.mods.ftblibrary.icon.Icon;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestButton;
import dev.ftb.mods.ftbquests.client.gui.quests.ViewQuestPanel;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.function.IntSupplier;

/** Visuals checks for the dev self-test (only registered with -Dquest_clusters.devtest). */
final class VisualsDevTest {
    /** 12 frames of 1024 x 1024; the second has 100 KB of image data. */
    private static final ResourceLocation BIG_APNG = Rl.of("quest_clusters_visuals", "textures/devtest/big.apng.png");
    /** Named like an animated PNG, but a plain one. */
    private static final ResourceLocation PLAIN_APNG = Rl.of("quest_clusters_visuals", "textures/devtest/plain.apng.png");
    private static final java.util.Set<Integer> seen = new java.util.TreeSet<>();
    private static int asked;
    private static double size0;
    private static int zoom0;

    private VisualsDevTest() {
    }

    static void register() {
        DevSelfTest.addModuleSteps(DevSelfTest.configScreenSteps("quest_clusters_visuals", "qc_21_visuals_settings", () -> {
            var group = new dev.ftb.mods.ftblibrary.config.ConfigGroup("quest_clusters_visuals", b -> {
            });
            VisualsConfig.CONFIG.createClientConfig(group);
            List<String> keys = new java.util.ArrayList<>(List.of(group.getNameKey()));
            collect(group, keys);
            return keys;
        }));
        DevSelfTest.addModuleSteps(List.<IntSupplier>of(
                () -> {
                    var qs = ClientQuestFile.openGui();
                    qs.open(ClientQuestFile.INSTANCE.getChapter(0xC1L), false);
                    DevSelfTest.moduleCheck(VisualsConfig.QUEST_HOVER_GLOW_ALPHA.get() == 77,
                            "visuals: Certain Questing Additions settings imported (glow " + VisualsConfig.QUEST_HOVER_GLOW_ALPHA.get() + ")");
                    DevSelfTest.moduleCheck(hasField(QuestButton.class, "quest_clusters_visuals$hover")
                            && hasField(ViewQuestPanel.class, "quest_clusters_visuals$open"), "visuals: hover and details animations applied");
                    return 10;
                },
                () -> {
                    var qs = DevSelfTest.questScreen();
                    size0 = qs.getQuestButtonSize();
                    zoom0 = qs.getZoom();
                    qs.addZoom(1);
                    long started = System.nanoTime();
                    DevSelfTest.moduleCheck(qs.getZoom() == Math.min(28, zoom0 + 4), "visuals: wheel sets the zoom target at once (" + zoom0 + " -> " + qs.getZoom() + ")");
                    DevSelfTest.moduleCheck(Math.abs(qs.getQuestButtonSize() - size0) < 0.5, "visuals: button size starts gliding, not jumping");
                    // the glide runs on wall-clock time (0.2 s): sample it 60 ms in, whatever the frame rate
                    try {
                        Thread.sleep(Math.max(0, 60 - (System.nanoTime() - started) / 1_000_000));
                    } catch (InterruptedException ignored) {
                    }
                    double mid = qs.getQuestButtonSize();
                    DevSelfTest.moduleCheck(mid > size0 + 0.01 && mid < qs.getZoom() * 1.5 - 0.01,
                            "visuals: smooth zoom in between (" + String.format("%.2f", mid) + ")");
                    return 20;
                },
                () -> {
                    var qs = DevSelfTest.questScreen();
                    DevSelfTest.moduleCheck(Math.abs(qs.getQuestButtonSize() - qs.getZoom() * 1.5) < 0.01, "visuals: smooth zoom arrives");
                    qs.addZoom(-1);
                    Icon e = Icon.getIcon("entity:minecraft:creeper[rotate=true]");
                    DevSelfTest.moduleCheck(e instanceof EntityIcon, "visuals: entity icon strings give entity icons");
                    DevSelfTest.moduleCheck(!(Icon.getIcon("entity:minecraft:zombie[rotate=maybe]") instanceof EntityIcon), "visuals: invalid entity icon falls back");
                    ResourceLocation apng = Rl.of("quest_clusters_visuals", "textures/gui/example.apng.png");
                    DevSelfTest.moduleCheck(ApngTextures.bindIfAnimated(apng), "visuals: .apng.png binds an animation frame");
                    DevSelfTest.moduleCheck(!ApngTextures.bindIfAnimated(Rl.mc("textures/block/stone.png"))
                            && !ApngTextures.bindIfAnimated(PLAIN_APNG), "visuals: plain textures untouched, whatever their name");
                    DevSelfTest.moduleCheck(ApngTextures.mode(apng).equals("kept"), "visuals: a small animated PNG is decoded once (" + ApngTextures.mode(apng) + ")");
                    DevSelfTest.moduleCheck(ApngTextures.currentFrame(BIG_APNG) != null && ApngTextures.mode(BIG_APNG).equals("streamed"),
                            "visuals: one of 48 MB decoded is played from its file (" + ApngTextures.mode(BIG_APNG) + ")");
                    var ch = ClientQuestFile.INSTANCE.getChapter(0xC1L);
                    DevSelfTest.moduleCheck(ChapterShaders.shaderFor(ch) != null, "visuals: chapter background shader compiled");
                    VisualsConfig.SHADER_BACKGROUND.set(true);
                    qs.questPanel.scrollTo(0, 3);
                    return 25;
                },
                () -> {
                    // asked for some 25 times; the picture has to change, past the frame with more than 64 KB of data
                    seen.add(bigFrame());
                    if (++asked < 25) return -1;
                    seen.remove(-1);
                    DevSelfTest.moduleCheck(seen.size() >= 3 && seen.contains(1) && seen.contains(2), "visuals: ... and moves (pictures seen: " + seen + ")");
                    return 2;
                },
                () -> {
                    DevSelfTest.moduleShot("qc_20_visuals_shader_entity_apng");
                    VisualsConfig.SHADER_BACKGROUND.set(false);
                    return 5;
                }
        ));
    }

    /** Which of its 12 pictures the big animated PNG shows now, told by where the red square is; -1 if none. */
    private static int bigFrame() {
        ResourceLocation id = ApngTextures.currentFrame(BIG_APNG);
        if (id == null) return -1;
        try (var img = DevSelfTest.texturePixels(id, 1024, 1024)) {
            for (int i = 0; i < 12; i++) {
                if ((img.getPixelRGBA(i * 80 + 5, i * 80 + 5) & 0xFF) == 255) return i;
            }
        }
        return -1;
    }

    private static void collect(dev.ftb.mods.ftblibrary.config.ConfigGroup g, List<String> keys) {
        g.getValues().forEach(v -> keys.add(v.getNameKey()));
        g.getSubgroups().forEach(sub -> {
            keys.add(sub.getNameKey());
            collect(sub, keys);
        });
    }

    private static boolean hasField(Class<?> c, String name) {
        for (var f : c.getDeclaredFields()) {
            if (f.getName().contains(name)) return true;
        }
        return false;
    }
}
