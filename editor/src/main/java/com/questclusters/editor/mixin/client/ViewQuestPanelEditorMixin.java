package com.questclusters.editor.mixin.client;

import com.questclusters.editor.client.ClientEditor;
import dev.ftb.mods.ftblibrary.ui.Theme;
import dev.ftb.mods.ftbquests.client.gui.quests.ViewQuestPanel;
import dev.ftb.mods.ftbquests.quest.Quest;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ViewQuestPanel.class, remap = false)
public abstract class ViewQuestPanelEditorMixin {
    @Shadow
    private Quest quest;
    @Shadow
    private dev.ftb.mods.ftblibrary.ui.BlankPanel panelText;
    @Shadow
    @org.spongepowered.asm.mixin.Final
    private dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen questScreen;

    /** Details background: over the theme's panel background, under the title, icon and borders. */
    @Inject(method = "drawBackground", at = @At(value = "INVOKE", ordinal = 0, shift = At.Shift.AFTER,
            target = "Ldev/ftb/mods/ftblibrary/icon/Icon;draw(Lnet/minecraft/client/gui/GuiGraphics;IIII)V"))
    private void quest_clusters_editor$viewBackground(GuiGraphics g, Theme theme, int x, int y, int w, int h, CallbackInfo ci) {
        if (quest != null) {
            String bg = ClientEditor.book().quest(quest.id).viewBackground();
            if (!bg.isEmpty()) {
                ClientEditor.icon(bg).draw(g, x, y, w, h);
            }
        }
    }

    /** Adds quick-action buttons ("Highlight Quest Chain" and "Track Route") to the quest details bottom bar. */
    @Inject(method = "addButtonBar", at = @At("TAIL"))
    private void quest_clusters_editor$chainButtons(boolean canEdit, CallbackInfo ci) {
        if (quest == null || panelText == null || panelText.width < 80) return;
        long qid = quest.id;
        var row = new dev.ftb.mods.ftblibrary.ui.BlankPanel(panelText);
        int rw = panelText.width;
        row.setSize(rw, 15);

        int half = Math.max(36, (rw - 6) / 2);
        var chainBtn = new dev.ftb.mods.ftblibrary.ui.SimpleTextButton(
                row,
                net.minecraft.network.chat.Component.translatable("quest_clusters_editor.chain.view_btn"),
                dev.ftb.mods.ftblibrary.icon.Icons.COMPASS) {
            @Override
            public void onClicked(dev.ftb.mods.ftblibrary.ui.input.MouseButton button) {
                playClickSound();
                questScreen.closeQuest();
                com.questclusters.editor.client.gui.QuestChainHud.focus(qid);
            }
        };
        chainBtn.setPosAndSize(0, 1, half, 14);
        row.add(chainBtn);

        var trackBtn = new dev.ftb.mods.ftblibrary.ui.SimpleTextButton(
                row,
                net.minecraft.network.chat.Component.translatable(
                        com.questclusters.editor.client.gui.RouteTrackerHud.isTracking(qid)
                                ? "quest_clusters_editor.chain.untrack_btn"
                                : "quest_clusters_editor.chain.track_btn"),
                dev.ftb.mods.ftblibrary.icon.Icons.MARKER) {
            @Override
            public void onClicked(dev.ftb.mods.ftblibrary.ui.input.MouseButton button) {
                playClickSound();
                boolean nowOn = com.questclusters.editor.client.gui.RouteTrackerHud.toggleTrack(qid);
                setTitle(net.minecraft.network.chat.Component.translatable(
                        nowOn ? "quest_clusters_editor.chain.untrack_btn" : "quest_clusters_editor.chain.track_btn"));
            }
        };
        trackBtn.setPosAndSize(half + 4, 1, Math.max(36, rw - half - 4), 14);
        row.add(trackBtn);

        panelText.add(row);
    }

    /**
     * "Disable scroll paging": the wheel still scrolls the description, but never flips pages. Placed where FTB Quests
     * starts its paging check, i.e. after the description did not use the scroll.
     */
    @Inject(method = "mouseScrolled", cancellable = true, at = @At(value = "FIELD", ordinal = 0,
            opcode = org.objectweb.asm.Opcodes.GETFIELD,
            target = "Ldev/ftb/mods/ftbquests/client/gui/quests/ViewQuestPanel;lastScrollTime:J"))
    //? if neoforge {
    private void quest_clusters_editor$noPaging(double mx, double my, double dx, double dy, CallbackInfoReturnable<Boolean> cir) {
    //?} else {
    /*private void quest_clusters_editor$noPaging(double scroll, CallbackInfoReturnable<Boolean> cir) {
    *///?}
        if (quest != null && ClientEditor.book().quest(quest.id).disableScrollPaging()) {
            cir.setReturnValue(true);
        }
    }
}
