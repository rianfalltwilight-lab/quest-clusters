package com.questclusters.mixin.neoforge;

import com.questclusters.platform.History;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import dev.ftb.mods.ftbquests.quest.history.HistoryStack;
import dev.ftb.mods.ftbquests.quest.history.QuestBookEditEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every edit of the quest book passes through here: those made during a {@link History#step} become part of it. */
@Mixin(value = HistoryStack.class, remap = false)
public abstract class HistoryStackMixin {
    @Inject(method = "addAndApply", at = @At("HEAD"), cancellable = true)
    private void quest_clusters$addToStep(ServerQuestFile file, QuestBookEditEvent edit, CallbackInfo ci) {
        if (History.addToStep(file, edit)) ci.cancel();
    }
}
