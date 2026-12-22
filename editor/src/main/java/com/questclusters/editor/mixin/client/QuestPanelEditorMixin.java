package com.questclusters.editor.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.questclusters.compat.QuestEnhanceCompat;
import com.questclusters.editor.client.gui.DecorativeLinesWidget;
import dev.ftb.mods.ftblibrary.ui.Widget;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestButton;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestPanel;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = QuestPanel.class, remap = false)
public abstract class QuestPanelEditorMixin {
    /** After FTB Quests (and core) added theirs: last in the list = drawn after all chapter images. */
    @Inject(method = "addWidgets", at = @At("TAIL"))
    private void quest_clusters_editor$addWidgets(CallbackInfo ci) {
        QuestPanel self = (QuestPanel) (Object) this;
        if (((com.questclusters.mixin.client.QuestScreenAccessor) self.getGui()).quest_clusters$getSelectedChapter() != null) {
            self.getWidgets().add(new DecorativeLinesWidget(self));
        }
    }

    @Inject(method = "alignWidgets", at = @At("TAIL"))
    private void quest_clusters_editor$alignWidgets(CallbackInfo ci) {
        for (Widget w : ((QuestPanel) (Object) this).getWidgets()) {
            if (w instanceof DecorativeLinesWidget d) d.align();
        }
    }

    @Inject(method = "draw", at = @At("HEAD"))
    private void quest_clusters_editor$beginCanvasFrame(net.minecraft.client.gui.GuiGraphics g,
                                                        dev.ftb.mods.ftblibrary.ui.Theme theme,
                                                        int x, int y, int w, int h, CallbackInfo ci) {
        com.questclusters.editor.client.gui.QuestChainHud.beginCanvasFrame();
    }

    @Inject(method = "draw", at = @At(value = "INVOKE",
            target = "Ldev/ftb/mods/ftbquests/client/gui/quests/QuestScreen;getQuestButtonSize()D"))
    private void quest_clusters_editor$smartGuidesSnapOnDraw(net.minecraft.client.gui.GuiGraphics g,
                                                             dev.ftb.mods.ftblibrary.ui.Theme theme,
                                                             int x, int y, int w, int h, CallbackInfo ci) {
        quest_clusters_editor$snap();
    }

    @org.spongepowered.asm.mixin.Unique
    private void quest_clusters_editor$snap() {
        com.questclusters.editor.client.gui.FloatingPanel.GUIDES.input(() -> {
            com.questclusters.editor.client.gui.SmartGuidesHud.snapMovingSelection((QuestPanel) (Object) this);
            return false;
        });
    }

    @Inject(method = "mousePressed", at = @At("HEAD"))
    private void quest_clusters_editor$smartGuidesSnapOnPlace(dev.ftb.mods.ftblibrary.ui.input.MouseButton button,
                                                              org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        com.questclusters.editor.client.gui.QuestChainHud.beginCanvasFrame();
        quest_clusters_editor$snap();
    }

    /**
     * Hidden prerequisite lines: purple in edit mode; for players drawn only if set to show on hover and an end is
     * hovered. No native line is drawn while the details panel is open (they would show through it).
     */
    @WrapOperation(method = "drawOffsetBackground", at = @At(value = "INVOKE",
            target = "Ldev/ftb/mods/ftbquests/client/gui/quests/QuestPanel;renderConnection(Ldev/ftb/mods/ftbquests/client/gui/quests/QuestButton;Ldev/ftb/mods/ftbquests/client/gui/quests/QuestButton;Lcom/mojang/blaze3d/vertex/PoseStack;FIIIIIFLcom/mojang/blaze3d/vertex/Tesselator;)V"))
    //? if neoforge {
    private void quest_clusters_editor$hiddenLines(QuestPanel panel, QuestButton from, QuestButton to, PoseStack ps, float s,
                                                   int r, int g, int b, int a, int a1, float mu, Tesselator t, Operation<Void> op) {
    //?} else {
    /*private void quest_clusters_editor$hiddenLines(QuestPanel panel, dev.ftb.mods.ftblibrary.ui.Widget fromW, QuestButton to, PoseStack ps,
            com.mojang.blaze3d.vertex.BufferBuilder buf, float s, int r, int g, int b, int a, int a1, float mu, Tesselator t, Operation<Void> op) {
        if (!(fromW instanceof QuestButton from)) {
            op.call(panel, fromW, to, ps, buf, s, r, g, b, a, a1, mu, t);
            return;
        }
    *///?}
        QuestScreen qs = (QuestScreen) panel.getGui();
        if (qs.isViewingQuest()) {
            return;
        }
        var chapter = ((com.questclusters.mixin.client.QuestScreenAccessor) qs).quest_clusters$getSelectedChapter();
        var hidden = QuestEnhanceCompat.hiddenLine(chapter, from.moveAndDeleteFocus(), to.moveAndDeleteFocus());
        int dr = r, dg = g, db = b;
        if (hidden.isPresent()) {
            if (ClientQuestFile.INSTANCE != null && ClientQuestFile.INSTANCE.canEdit()) {
                com.questclusters.editor.client.EditorDebug.hiddenPurple++;
                dr = 196;
                dg = 98;
                db = 255;
            } else if (hidden.get().revealOnHover() && (from.isMouseOver() || to.isMouseOver())) {
                com.questclusters.editor.client.EditorDebug.hiddenRevealed++;
            } else {
                com.questclusters.editor.client.EditorDebug.hiddenSkipped++;
                return;
            }
        }
        if (com.questclusters.editor.client.gui.QuestChainHud.isSpotlightActive()) {
            var snap = com.questclusters.editor.client.gui.QuestChainHud.currentSnapshot();
            if (snap != null) {
                long qFrom = ((com.questclusters.mixin.client.QuestButtonAccessor) from).quest_clusters$getQuest().id;
                long qTo = ((com.questclusters.mixin.client.QuestButtonAccessor) to).quest_clusters$getQuest().id;
                var kind = snap.classifyEdge(qFrom, qTo);
                dr = kind.r();
                dg = kind.g();
                db = kind.b();
                if (kind == com.questclusters.editor.data.QuestChainGraph.EdgeKind.DIMMED) {
                    a = Math.min(a, 34);
                    a1 = Math.min(a1, 34);
                    com.questclusters.editor.client.gui.QuestChainHud.lastDimmedEdges++;
                } else {
                    a = 255;
                    a1 = 255;
                    com.questclusters.editor.client.gui.QuestChainHud.lastHighlightedEdges++;
                }
            }
        }
        op.call(panel, from, to, ps, s, dr, dg, db, a, a1, mu, t);
    }
}
