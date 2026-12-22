package com.questclusters.editor.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.questclusters.editor.QuestClustersEditor;
import com.questclusters.editor.client.CanvasEdit;
import dev.ftb.mods.ftblibrary.ui.misc.SimpleToast;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The panels floating over the quest book and the game. All of their drawing and input goes through here: an error in
 * one of them closes that panel (with the details in the log) instead of crashing the game. Opening the panel again
 * tries again; those that cannot be opened by hand come back when the world is entered again.
 */
public enum FloatingPanel {
    GUIDES("guides", SmartGuidesHud::clear),
    EYEDROPPER("eyedropper", () -> StyleEyedropper.setActive(false)),
    CUT("cut", CanvasEdit::clearCut),
    NAVIGATOR("navigator", NavigatorHud::mouseReleased),
    LAYERS("layers", () -> LayersPanel.setOpen(false)),
    CHAIN("chain", QuestChainHud::clearSpotlight),
    ROUTE_TRACKER("route_tracker", RouteTrackerHud::clear);

    /** For the dev self-test: this panel fails once, halfway through its next drawing. */
    public static FloatingPanel failNext;

    private final String id;
    private final Runnable close;
    private boolean off;

    FloatingPanel(String id, Runnable close) {
        this.id = id;
        this.close = close;
    }

    /** Closed by an error and not opened again since. */
    public boolean isOff() {
        return off;
    }

    /** The player opened the panel: give it another try. */
    public void opened() {
        off = false;
    }

    public static void reset() {
        for (FloatingPanel p : values()) p.off = false;
    }

    public void draw(GuiGraphics g, Runnable body) {
        if (off) return;
        PoseStack.Pose before = g.pose().last();
        try {
            body.run();
            if (failNext == this) {
                failNext = null;
                g.pose().pushPose();
                g.pose().translate(40F, 40F, 0F);
                throw new IllegalStateException("devtest");
            }
        } catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
            restore(g, before);
            failed(e);
        }
    }

    /** Runs a mouse or drawing hook that may take over the event; false if the panel is off or fails. */
    public boolean input(BooleanSupplier body) {
        return !off && key(body);
    }

    /** Like {@link #input}, also for a panel that is off: its key opens it again. */
    public boolean key(BooleanSupplier body) {
        try {
            return body.getAsBoolean();
        } catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
            failed(e);
            return false;
        }
    }

    /** A value computed for the panel, or null if it is off or fails. */
    public <T> T compute(Supplier<T> body) {
        if (off) return null;
        try {
            return body.get();
        } catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
            failed(e);
            return null;
        }
    }

    /** Leaves the drawing state as the panel found it: whatever is drawn next must not be shifted or tinted. */
    private static void restore(GuiGraphics g, PoseStack.Pose before) {
        while (g.pose().last() != before && !g.pose().clear()) {
            g.pose().popPose();
        }
        try {
            g.flush(); // a half-built batch would fail later, outside of our reach
        } catch (RuntimeException e) {
            QuestClustersEditor.LOGGER.debug("Dropped a half-drawn batch: {}", e.toString());
        }
        RenderSystem.enableDepthTest();
        RenderSystem.setShaderColor(1F, 1F, 1F, 1F);
        RenderSystem.defaultBlendFunc();
    }

    private void failed(Throwable e) {
        off = true;
        QuestClustersEditor.LOGGER.error("The {} panel of the quest book failed and was closed", id, e);
        try {
            close.run();
        } catch (RuntimeException e2) {
            QuestClustersEditor.LOGGER.error("Closing the {} panel failed too", id, e2);
        }
        // a toast's title is one line of some 20 letters; the text below it may be longer
        SimpleToast.error(Component.translatable("quest_clusters_editor.panel.failed"), Component.translatable(
                "quest_clusters_editor.panel.failed.hint", Component.translatable("quest_clusters_editor.panel." + id)));
    }
}
