package com.questclusters.editor.mixin.client;

import com.questclusters.editor.client.gui.DirectoryClipboard;
import dev.ftb.mods.ftblibrary.ui.Theme;
import dev.ftb.mods.ftblibrary.ui.Widget;
import dev.ftb.mods.ftblibrary.ui.input.MouseButton;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.ChapterPanel;
import dev.ftb.mods.ftbquests.quest.Chapter;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds {@code Ctrl+Click} / {@code Shift+Click} multi-select and cut/selected highlight indicators directly to
 * chapter rows in FTB Quests' left {@link ChapterPanel}.
 */
@Mixin(value = ChapterPanel.ChapterButton.class, remap = false)
public abstract class ChapterButtonDirectoryMixin {
    @Shadow
    @Final
    private Chapter chapter;

    @Inject(method = "onClicked", at = @At("HEAD"), cancellable = true)
    private void quest_clusters_editor$multiSelectClick(MouseButton button, CallbackInfo ci) {
        if (chapter == null || ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()) return;
        if (button.isLeft() && (Screen.hasControlDown() || Screen.hasShiftDown()) && !Screen.hasAltDown()) {
            DirectoryClipboard.toggleSelect(chapter, Screen.hasShiftDown());
            ((Widget) (Object) this).playClickSound();
            ci.cancel();
        }
    }

    @Inject(method = "draw", at = @At("TAIL"))
    private void quest_clusters_editor$drawDirectoryState(GuiGraphics g, Theme theme, int x, int y, int w, int h,
                                                          CallbackInfo ci) {
        if (chapter == null || ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()) return;
        if (DirectoryClipboard.isCut(chapter.id)) {
            g.fill(x + 1, y, x + w - 1, y + h, 0x38FFB830);
            g.fill(x + 1, y + 1, x + 3, y + h - 1, 0xFFFFB830);
        } else if (DirectoryClipboard.isSelected(chapter.id)) {
            g.fill(x + 1, y, x + w - 1, y + h, 0x382680EB);
            g.fill(x + 1, y + 1, x + 3, y + h - 1, 0xFF48E5FF);
        }
    }
}
