package com.questclusters.editor.server;

import com.questclusters.editor.QuestClustersEditor;
import com.questclusters.migration.MigrationRunner;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.nio.file.Path;

/** The zip made before a change that goes through much of the quest book. */
final class BookBackup {
    private BookBackup() {
    }

    /**
     * Saves and zips the book, and tells the player where. If that fails the change must not be made: returns false,
     * and the player has been told.
     */
    static boolean make(ServerPlayer player, ServerQuestFile file, String reason) {
        try {
            file.saveNow();
            Path zip = MigrationRunner.backup(file.getFolder(), System.currentTimeMillis(), reason);
            player.displayClientMessage(Component.translatable("quest_clusters_editor.backup.done",
                    zip.getFileName().toString()).withStyle(ChatFormatting.GRAY), false);
            return true;
        } catch (Exception e) {
            QuestClustersEditor.LOGGER.error("Could not back up the quest book ({}): nothing was changed", reason, e);
            player.displayClientMessage(Component.translatable("quest_clusters_editor.backup.failed",
                    String.valueOf(e.getMessage())).withStyle(ChatFormatting.RED), false);
            return false;
        }
    }
}
