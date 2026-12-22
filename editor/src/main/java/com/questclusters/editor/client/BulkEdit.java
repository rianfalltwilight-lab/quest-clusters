package com.questclusters.editor.client;

import com.questclusters.editor.data.EditorPatch;
import com.questclusters.platform.Ftbq;
import dev.ftb.mods.ftblibrary.config.ConfigGroup;
import dev.ftb.mods.ftblibrary.config.ui.EditConfigScreen;
import dev.ftb.mods.ftblibrary.ui.ContextMenuItem;
import dev.ftb.mods.ftbquests.api.FTBQuestsAPI;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestObjectBase;
import dev.ftb.mods.ftbquests.quest.task.Task;
import dev.ftb.mods.ftbquests.quest.task.TaskType;
import dev.ftb.mods.ftbquests.quest.task.TaskTypes;
import net.minecraft.nbt.CompoundTag;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Bulk Edit (edit the first quest, copy every changed property to the others) and Bulk Add Task. */
public final class BulkEdit {
    private BulkEdit() {
    }

    public static void edit(QuestScreen screen, List<Quest> quests) {
        Quest first = quests.get(0);
        CompoundTag before = new CompoundTag();
        com.questclusters.platform.Ftbq.write(first, before);
        ConfigGroup group = new ConfigGroup(FTBQuestsAPI.MOD_ID, accepted -> {
            EditorActions.reopen(screen);
            if (!accepted) {
                com.questclusters.platform.Ftbq.read(first, before); // the page edits the object directly: put it back
                first.clearCachedData();
                return;
            }
            CompoundTag after = new CompoundTag();
            com.questclusters.platform.Ftbq.write(first, after);
            List<String> changed = new ArrayList<>();
            for (String k : after.getAllKeys()) if (!Objects.equals(after.get(k), before.get(k))) changed.add(k);
            for (String k : before.getAllKeys()) if (!after.contains(k)) changed.add(k);
            changed.removeAll(List.of("id", "x", "y"));
            if (changed.isEmpty()) return;
            CompoundTag set = new CompoundTag();
            for (String k : changed) if (after.contains(k)) set.put(k, after.get(k).copy());
            EditorActions.editQuestData(quests.stream().map(q -> q.id).toList(), set,
                    changed.stream().filter(k -> !after.contains(k)).toList(), new EditorPatch());
        });
        first.fillConfigGroup(first.createSubGroup(group));
        new EditConfigScreen(group).openGui();
    }

    public static List<ContextMenuItem> addTaskItems(QuestScreen screen, List<Quest> quests) {
        List<ContextMenuItem> out = new ArrayList<>();
        for (TaskType type : TaskTypes.TYPES.values()) {
            out.add(new ContextMenuItem(type.getDisplayName(), type.getIconSupplier(), b ->
                    type.getGuiProvider().openCreationGui(screen.questPanel, quests.get(0), task -> {
                        List<Task> copies = new ArrayList<>();
                        for (Quest q : quests) {
                            Task copy = QuestObjectBase.copy(task, () -> type.createTask(0L, q));
                            if (copy != null) copies.add(copy);
                        }
                        Ftbq.createAll(copies);
                    })));
        }
        return out;
    }
}
