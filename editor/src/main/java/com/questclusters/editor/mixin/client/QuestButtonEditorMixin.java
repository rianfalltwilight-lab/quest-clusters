package com.questclusters.editor.mixin.client;

import com.questclusters.editor.client.ClientEditor;
import com.questclusters.mixin.client.QuestButtonAccessor;
import dev.ftb.mods.ftblibrary.ui.Theme;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestButton;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestLinkButton;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Quest box background and Quest Chain Spotlight halos / shape-matched dimming. */
@Mixin(value = QuestButton.class, remap = false)
public abstract class QuestButtonEditorMixin {
    @org.spongepowered.asm.mixin.Shadow(remap = false)
    protected abstract String getShape();

    @Inject(method = "draw", at = @At(value = "INVOKE", ordinal = 2,
            target = "Ldev/ftb/mods/ftblibrary/icon/ImageIcon;draw(Lnet/minecraft/client/gui/GuiGraphics;IIII)V"))
    private void quest_clusters_editor$boxBackground(GuiGraphics g, Theme theme, int x, int y, int w, int h, CallbackInfo ci) {
        if ((Object) this instanceof QuestLinkButton) {
            return;
        }
        long id = ((QuestButtonAccessor) this).quest_clusters$getQuest().id;
        String bg = ClientEditor.book().quest(id).boxBackground();
        if (!bg.isEmpty()) {
            ClientEditor.icon(bg).draw(g, x, y, w, h);
        }
    }

    @Inject(method = "draw", at = @At("TAIL"))
    private void quest_clusters_editor$spotlightOverlay(GuiGraphics g, Theme theme, int x, int y, int w, int h, CallbackInfo ci) {
        if (com.questclusters.editor.client.gui.QuestChainHud.isSpotlightActive()) {
            com.questclusters.editor.client.gui.FloatingPanel.CHAIN.draw(g, () -> quest_clusters_editor$drawSpotlight(g, x, y, w, h));
        }
    }

    @org.spongepowered.asm.mixin.Unique
    private void quest_clusters_editor$drawSpotlight(GuiGraphics g, int x, int y, int w, int h) {
        var snap = com.questclusters.editor.client.gui.QuestChainHud.currentSnapshot();
        if (snap == null) return;

        long id = ((QuestButtonAccessor) this).quest_clusters$getQuest().id;
        var role = snap.roleOf(id);
        var shape = dev.ftb.mods.ftbquests.quest.QuestShape.get(getShape());
        if (role == null) {
            com.questclusters.editor.client.gui.QuestChainHud.lastDimmedNodes++;
            if (shape != null && shape.shouldDraw()) {
                shape.getShape().withColor(dev.ftb.mods.ftblibrary.icon.Color4I.rgb(0x0D0F15).withAlpha(168)).draw(g, x, y, w, h);
            } else {
                g.fill(x, y, x + w, y + h, 0x880D0F15);
            }
            return;
        }

        com.questclusters.editor.client.gui.QuestChainHud.lastHighlightedNodes++;
        float pulse = 0.78F + 0.22F * net.minecraft.util.Mth.sin(
                (System.currentTimeMillis() % 1400L) * ((float) Math.PI * 2F / 1400F));
        boolean vivid = role == com.questclusters.editor.data.QuestChainGraph.Role.TARGET
                || role == com.questclusters.editor.data.QuestChainGraph.Role.UPSTREAM_ACTIONABLE;
        int alpha = vivid ? Math.round(255F * pulse) : 228;
        int rgb = role.argb() & 0xFFFFFF;

        if (shape != null && shape.shouldDraw()) {
            var col = dev.ftb.mods.ftblibrary.icon.Color4I.rgb(rgb).withAlpha(alpha);
            shape.getOutline().withColor(col).draw(g, x - 2, y - 2, w + 4, h + 4);
            if (role == com.questclusters.editor.data.QuestChainGraph.Role.TARGET) {
                shape.getOutline().withColor(dev.ftb.mods.ftblibrary.icon.Color4I.rgb(rgb).withAlpha(alpha / 2))
                        .draw(g, x - 4, y - 4, w + 8, h + 8);
            }
        } else {
            g.renderOutline(x - 2, y - 2, w + 4, h + 4, (alpha << 24) | rgb);
        }

        if (w >= 12) {
            String badge = switch (role) {
                case TARGET -> "◎";
                case UPSTREAM_ACTIONABLE -> "★";
                case DOWNSTREAM -> "↳";
                default -> null;
            };
            if (badge != null) {
                var font = net.minecraft.client.Minecraft.getInstance().font;
                int bw = font.width(badge) + 4;
                int bx = x - 2, by = y - 3;
                g.fill(bx, by, bx + bw, by + 10, 0xEE12151E);
                g.renderOutline(bx, by, bw, 10, 0xCC000000 | rgb);
                g.drawString(font, badge, bx + 2, by + 1, 0xFF000000 | rgb, false);
            }
        }
    }
}
