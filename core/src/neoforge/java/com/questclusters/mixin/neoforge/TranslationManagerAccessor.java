package com.questclusters.mixin.neoforge;

import dev.ftb.mods.ftbquests.quest.translation.TranslationManager;
import dev.ftb.mods.ftbquests.quest.translation.TranslationTable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/** The quest book's texts by language; FTB Quests has no way to ask which languages there are. */
@Mixin(value = TranslationManager.class, remap = false)
public interface TranslationManagerAccessor {
    @Accessor("map")
    Map<String, TranslationTable> quest_clusters$getTables();
}
