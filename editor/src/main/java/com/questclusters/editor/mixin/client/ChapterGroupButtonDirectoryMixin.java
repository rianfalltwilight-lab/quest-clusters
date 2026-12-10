package com.questclusters.editor.mixin.client;

import com.questclusters.editor.client.gui.EditorMenus;
import dev.ftb.mods.ftblibrary.ui.ContextMenuItem;
import dev.ftb.mods.ftblibrary.ui.Widget;
import dev.ftb.mods.ftblibrary.ui.input.MouseButton;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.ChapterPanel;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.ChapterGroup;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Enables a right-click directory context menu on FTB Quests' default {@link ChapterGroup} header button (non-default
 * groups already build their right-click menu via {@code QuestScreen.addObjectMenuItems}).
 */
@Mixin(value = ChapterPanel.ChapterGroupButton.class, remap = false)
public abstract class ChapterGroupButtonDirectoryMixin {
    @Shadow
    @Final
    public ChapterGroup group;

    @Inject(method = "onClicked", at = @At("HEAD"), cancellable = true)
    private void quest_clusters_editor$defaultGroupMenu(MouseButton button, CallbackInfo ci) {
        if (!button.isRight() || group == null || !group.isDefaultGroup()
                || ClientQuestFile.INSTANCE == null || !ClientQuestFile.INSTANCE.canEdit()) {
            return;
        }
        Widget self = (Widget) (Object) this;
        if (self.getGui() instanceof QuestScreen qs) {
            List<ContextMenuItem> menu = new ArrayList<>();
            EditorMenus.groupItems(menu, qs, group);
            menu.removeIf(i -> i == ContextMenuItem.SEPARATOR);
            if (!menu.isEmpty()) {
                qs.openContextMenu(menu);
                ci.cancel();
            }
        }
    }
}
