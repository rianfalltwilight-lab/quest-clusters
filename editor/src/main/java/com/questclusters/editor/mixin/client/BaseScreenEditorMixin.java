package com.questclusters.editor.mixin.client;

import com.questclusters.editor.client.CanvasEdit;
import com.questclusters.editor.client.gui.FloatingPanel;
import com.questclusters.editor.client.gui.LayersPanel;
import com.questclusters.editor.client.gui.NavigatorHud;
import com.questclusters.editor.client.gui.QuestChainHud;
import com.questclusters.editor.client.gui.SmartGuidesHud;
import com.questclusters.editor.client.gui.StyleEyedropper;
import dev.ftb.mods.ftblibrary.ui.BaseScreen;
import dev.ftb.mods.ftblibrary.ui.input.KeyModifiers;
import dev.ftb.mods.ftblibrary.ui.input.MouseButton;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Dispatches mouse clicks, wheel scrolls, and filter characters to the floating studio HUDs (Layers panel, Navigator
 * minimap, Align & Distribute bar, and Eyedropper painter) before {@link QuestScreen}'s underlying canvas handles them.
 * An error in one of them closes that panel only (see {@link FloatingPanel}).
 */
@Mixin(value = BaseScreen.class, remap = false)
public abstract class BaseScreenEditorMixin {
    @Inject(method = "mousePressed", at = @At("HEAD"), cancellable = true)
    private void quest_clusters_editor$mousePressed(MouseButton button, CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof QuestScreen qs) || qs.anyModalPanelOpen()) return;
        if (FloatingPanel.CHAIN.input(() -> QuestChainHud.mousePressed(qs, button))
                || FloatingPanel.LAYERS.input(() -> LayersPanel.mousePressed(qs, button))
                || FloatingPanel.NAVIGATOR.input(() -> NavigatorHud.mousePressed(qs, button))
                || FloatingPanel.GUIDES.input(() -> SmartGuidesHud.mousePressed(qs, button))
                || FloatingPanel.EYEDROPPER.input(() -> StyleEyedropper.mousePressed(qs, button))
                || FloatingPanel.CUT.input(() -> CanvasEdit.mousePressedCutHud(qs, button))) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"))
    private void quest_clusters_editor$mouseReleased(MouseButton button, CallbackInfo ci) {
        if ((Object) this instanceof QuestScreen) {
            NavigatorHud.mouseReleased();
        }
    }

    //? if neoforge {
    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void quest_clusters_editor$mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY,
                                                     CallbackInfoReturnable<Boolean> cir) {
        double scroll = scrollY;
    //?} else {
    /*@Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void quest_clusters_editor$mouseScrolled(double scroll, CallbackInfoReturnable<Boolean> cir) {
    *///?}
        if ((Object) this instanceof QuestScreen qs && !qs.anyModalPanelOpen()
                && (FloatingPanel.CHAIN.input(() -> QuestChainHud.mouseScrolled(qs, scroll))
                || FloatingPanel.LAYERS.input(() -> LayersPanel.mouseScrolled(qs, scroll)))) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
    private void quest_clusters_editor$charTyped(char c, KeyModifiers mods, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof QuestScreen qs && !qs.anyModalPanelOpen()
                && FloatingPanel.LAYERS.input(() -> LayersPanel.charTyped(qs, c, mods))) {
            cir.setReturnValue(true);
        }
    }
}
