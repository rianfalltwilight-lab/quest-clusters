package com.questclusters.mixin.forge;

import com.questclusters.platform.Ftbq;
import dev.ftb.mods.ftblibrary.ui.Panel;
import dev.ftb.mods.ftblibrary.util.client.ClientUtils;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.FTBQuestsNetClient;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.20.1: FTB Quests' "moved" packet only finds quests and links. With the id ChapterImageIdMixin gives them, images
 * are moved by it too: the open quest screen stays and only its canvas is laid out again, as for a quest.
 */
@Mixin(value = FTBQuestsNetClient.class, remap = false)
public abstract class MoveImageMixin {
    @Inject(method = "moveQuest", at = @At("HEAD"), cancellable = true)
    private static void quest_clusters$moveImage(long id, long chapter, double x, double y, CallbackInfo ci) {
        if (!(Ftbq.movable(ClientQuestFile.INSTANCE, id) instanceof ChapterImage img)) return;
        img.onMoved(x, y, chapter);
        QuestScreen screen = ClientUtils.getCurrentGuiAs(QuestScreen.class);
        if (screen != null) screen.questPanel.withPreservedPos(Panel::refreshWidgets);
        ci.cancel();
    }
}
