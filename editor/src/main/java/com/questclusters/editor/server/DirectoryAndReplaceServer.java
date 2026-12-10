package com.questclusters.editor.server;

import com.questclusters.data.QuestCluster;
import com.questclusters.editor.QuestClustersEditor;
import com.questclusters.editor.data.BatchReplaceEngine;
import com.questclusters.editor.mixin.QuestObjectIconAccessor;
import com.questclusters.migration.MigrationRunner;
import com.questclusters.platform.Ftbq;
import com.questclusters.platform.History;
import com.questclusters.platform.Rl;
import com.questclusters.server.ClusterChangeEvent;
import com.questclusters.server.ServerClusters;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterGroup;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestObjectBase;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import dev.ftb.mods.ftbquests.quest.loot.RewardTable;
import dev.ftb.mods.ftbquests.quest.reward.ItemReward;
import dev.ftb.mods.ftbquests.quest.reward.Reward;
import dev.ftb.mods.ftbquests.quest.task.ItemTask;
import dev.ftb.mods.ftbquests.quest.task.Task;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-side handler for Phase 3:
 * <ul>
 *   <li><b>Directory Organizer ({@code directory_plan})</b>: batch-creates {@link ChapterGroup}s, moves multiple
 *       chapters across groups, and reorders chapter groups and chapters in one atomic request.</li>
 *   <li><b>Global Find & Replace ({@code batch_replace})</b>: backs up the quest book zip and performs book-wide or
 *       chapter-scoped text replacement (titles, subtitles, descriptions, cluster labels) or item ID replacement
 *       (item tasks, item rewards, reward tables, quest/chapter icons, and cluster title icons).</li>
 * </ul>
 */
public final class DirectoryAndReplaceServer {
    public static final String ACTION_DIRECTORY = "directory_plan";
    public static final String ACTION_BATCH_REPLACE = "batch_replace";

    private DirectoryAndReplaceServer() {
    }

    // ------------------------------------------------------------------ directory organizer

    public static void handleDirectory(ServerPlayer player, ServerQuestFile file, CompoundTag req) {
        ChapterGroup targetGroup = null;
        String newGroupTitle = req.getString("new_group_title").strip();
        if (!newGroupTitle.isEmpty()) {
            targetGroup = Ftbq.serverCreateChapterGroup(file, newGroupTitle);
        } else if (req.contains("target_group")) {
            long gid = req.getLong("target_group");
            targetGroup = gid == 0L ? file.getDefaultChapterGroup() : file.getChapterGroup(gid);
        }

        // 1. Direct batch move of chapters into targetGroup (from sidebar Ctrl+X/V or "New Group from Selected")
        long[] moveChapters = req.getLongArray("move_chapters");
        int movedToGroup = 0;
        if (targetGroup != null && moveChapters.length > 0) {
            for (long cid : moveChapters) {
                Chapter ch = file.getChapter(cid);
                if (ch != null && ch.getGroup() != targetGroup) {
                    Ftbq.serverMoveChapterToGroup(file, ch, targetGroup);
                    movedToGroup++;
                }
            }
        }

        // 2. Full outliner plan: group ordering + per-group chapter membership & ordering
        if (req.contains("groups", Tag.TAG_LIST)) {
            ListTag groupsTag = req.getList("groups", Tag.TAG_COMPOUND);
            List<Long> desiredNonDefaultGroups = new ArrayList<>();
            Map<Long, List<Long>> desiredChaptersByGroup = new LinkedHashMap<>();

            for (int i = 0; i < groupsTag.size(); i++) {
                CompoundTag gt = groupsTag.getCompound(i);
                long gid = gt.getLong("id");
                String createTitle = gt.getString("new_title").strip();
                ChapterGroup cg;
                if (!createTitle.isEmpty()) {
                    cg = Ftbq.serverCreateChapterGroup(file, createTitle);
                } else {
                    cg = gid == 0L ? file.getDefaultChapterGroup() : file.getChapterGroup(gid);
                }
                if (cg == null) continue;
                if (!cg.isDefaultGroup()) {
                    desiredNonDefaultGroups.add(cg.id);
                }
                List<Long> chIds = new ArrayList<>();
                for (long cid : gt.getLongArray("chapters")) {
                    if (file.getChapter(cid) != null && !chIds.contains(cid)) chIds.add(cid);
                }
                desiredChaptersByGroup.put(cg.id, chIds);
            }

            // First move any chapter that switched groups
            for (var e : desiredChaptersByGroup.entrySet()) {
                ChapterGroup cg = file.getChapterGroup(e.getKey());
                if (cg == null) continue;
                for (long cid : e.getValue()) {
                    Chapter ch = file.getChapter(cid);
                    if (ch != null && ch.getGroup() != cg) {
                        Ftbq.serverMoveChapterToGroup(file, ch, cg);
                        movedToGroup++;
                    }
                }
            }

            // Reorder non-default ChapterGroups (defaultChapterGroup always stays at index 0 in FTB Quests)
            List<Long> currentNonDefault = new ArrayList<>();
            for (ChapterGroup cg : file.getChapterGroups()) {
                if (!cg.isDefaultGroup()) currentNonDefault.add(cg.id);
            }
            for (var step : BatchReplaceEngine.planSwapsToOrder(currentNonDefault, desiredNonDefaultGroups)) {
                Ftbq.serverMoveChapterGroup(file, step.id(), step.moveUp());
            }

            // Reorder chapters within each ChapterGroup
            for (var e : desiredChaptersByGroup.entrySet()) {
                ChapterGroup cg = file.getChapterGroup(e.getKey());
                if (cg == null) continue;
                List<Long> curChs = cg.getChapters().stream().map(c -> c.id).toList();
                for (var step : BatchReplaceEngine.planSwapsToOrder(curChs, e.getValue())) {
                    Ftbq.serverMoveChapterWithinGroup(file, step.id(), step.moveUp());
                }
            }
        }

        if (req.getBoolean("notify")) {
            if (!newGroupTitle.isEmpty() && targetGroup != null) {
                player.displayClientMessage(Component.translatable("quest_clusters_editor.directory.group_created",
                        newGroupTitle, moveChapters.length).withStyle(ChatFormatting.GREEN), false);
            } else {
                player.displayClientMessage(Component.translatable("quest_clusters_editor.directory.saved",
                        movedToGroup).withStyle(ChatFormatting.GREEN), false);
            }
        }
    }

    // ------------------------------------------------------------------ global find & replace

    public static void handleBatchReplace(ServerPlayer player, ServerQuestFile file, CompoundTag req) {
        String mode = req.getString("mode");
        long scopeChapterId = req.getLong("scope_chapter");
        Chapter scopeChapter = scopeChapterId == 0L ? null : file.getChapter(scopeChapterId);

        if ("item".equals(mode)) {
            executeItemReplace(player, file, scopeChapter, req);
        } else {
            executeTextReplace(player, file, scopeChapter, req);
        }
    }

    private static void executeTextReplace(ServerPlayer player, ServerQuestFile file,
                                           Chapter scopeChapter, CompoundTag req) {
        String find = req.getString("find");
        String replace = req.getString("replace");
        if (find.isEmpty()) return;

        boolean caseSensitive = req.getBoolean("case_sensitive");
        boolean doTitle = req.getBoolean("do_title");
        boolean doSubtitle = req.getBoolean("do_subtitle");
        boolean doDesc = req.getBoolean("do_desc");
        boolean doClusters = req.getBoolean("do_clusters");
        String clientLocale = req.getString("locale");

        backupBook(player, file, "text_replace");

        int[] matchCounter = {0};
        int objectsTouched = 0;

        java.util.function.Function<String, String> replacer = s -> {
            var r = BatchReplaceEngine.replaceText(s, find, replace, caseSensitive);
            matchCounter[0] += r.replacements();
            return r.text();
        };
        List<String> locales = clientLocale.isBlank() ? List.of() : List.of(clientLocale);

        List<Chapter> chapters = scopeChapter != null ? List.of(scopeChapter) : file.getAllChapters();
        for (Chapter ch : chapters) {
            if (scopeChapter == null && doTitle) {
                if (Ftbq.serverReplaceObjectText(file, ch, locales, replacer, true, false, false) > 0) {
                    objectsTouched++;
                }
            }
            for (Quest q : ch.getQuests()) {
                if (Ftbq.serverReplaceObjectText(file, q, locales, replacer, doTitle, doSubtitle, doDesc) > 0) {
                    objectsTouched++;
                }
                if (doTitle) {
                    for (Task t : q.getTasks()) {
                        if (Ftbq.serverReplaceObjectText(file, t, locales, replacer, true, false, false) > 0) {
                            objectsTouched++;
                        }
                    }
                }
            }
        }

        if (doClusters) {
            List<History.Change> clusterChanges = new ArrayList<>();
            for (QuestCluster c : List.copyOf(ServerClusters.store().all())) {
                if (scopeChapter != null && c.chapterId() != scopeChapter.id) continue;
                var rt = doTitle ? BatchReplaceEngine.replaceText(c.title(), find, replace, caseSensitive)
                        : new BatchReplaceEngine.TextResult(c.title(), 0);
                var rs = doSubtitle ? BatchReplaceEngine.replaceText(c.subtitle(), find, replace, caseSensitive)
                        : new BatchReplaceEngine.TextResult(c.subtitle(), 0);
                if (rt.replacements() > 0 || rs.replacements() > 0) {
                    matchCounter[0] += rt.replacements() + rs.replacements();
                    objectsTouched++;
                    clusterChanges.add(new ClusterChangeEvent(c, c.withText(rt.text(), rs.text())));
                }
            }
            if (!clusterChanges.isEmpty()) {
                History.record(file, clusterChanges);
            }
        }

        player.displayClientMessage(Component.translatable("quest_clusters_editor.replace.done_text",
                matchCounter[0], objectsTouched).withStyle(ChatFormatting.GREEN), false);
    }

    private static void executeItemReplace(ServerPlayer player, ServerQuestFile file,
                                           Chapter scopeChapter, CompoundTag req) {
        String oldIdNorm = BatchReplaceEngine.normalizeItemId(req.getString("old_item"));
        String newIdNorm = BatchReplaceEngine.normalizeItemId(req.getString("new_item"));
        if (oldIdNorm.isEmpty() || newIdNorm.isEmpty() || oldIdNorm.equals(newIdNorm)) return;

        ResourceLocation newRl = ResourceLocation.tryParse(newIdNorm);
        if (newRl == null) return;
        var newKey = Rl.of(newRl.getNamespace(), newRl.getPath());
        if (!BuiltInRegistries.ITEM.containsKey(newKey)) {
            player.displayClientMessage(Component.translatable("quest_clusters_editor.replace.unknown_item",
                    newIdNorm).withStyle(ChatFormatting.RED), false);
            return;
        }
        Item newItem = BuiltInRegistries.ITEM.get(newKey);

        boolean doTasks = req.getBoolean("do_tasks");
        boolean doRewards = req.getBoolean("do_rewards");
        boolean doTables = req.getBoolean("do_tables");
        boolean doIcons = req.getBoolean("do_icons");

        backupBook(player, file, "item_replace");

        int updated = 0;
        List<Chapter> chapters = scopeChapter != null ? List.of(scopeChapter) : file.getAllChapters();
        for (Chapter ch : chapters) {
            if (doIcons && matchesItem(rawIconOf(ch), oldIdNorm)) {
                replaceRawIcon(file, ch, newItem);
                updated++;
            }
            for (Quest q : ch.getQuests()) {
                if (doIcons && matchesItem(rawIconOf(q), oldIdNorm)) {
                    replaceRawIcon(file, q, newItem);
                    updated++;
                }
                if (doTasks) {
                    for (Task t : q.getTasks()) {
                        if (t instanceof ItemTask it && matchesItem(it.getItemStack(), oldIdNorm)) {
                            int count = Math.max(1, (int) Math.min(Integer.MAX_VALUE, it.getMaxProgress()));
                            CompoundTag snap = new CompoundTag();
                            Ftbq.write(it, snap);
                            it.setStackAndCount(new ItemStack(newItem), count);
                            CompoundTag after = new CompoundTag();
                            Ftbq.write(it, after);
                            Ftbq.read(it, snap);
                            Ftbq.serverModifyObject(file, it, tag -> {
                                tag.getAllKeys().clear();
                                tag.merge(after);
                            });
                            updated++;
                        }
                    }
                }
                if (doRewards) {
                    for (Reward r : q.getRewards()) {
                        if (r instanceof ItemReward ir && matchesItem(ir.getItem(), oldIdNorm)) {
                            int count = Math.max(1, ir.getCount());
                            ItemReward temp = new ItemReward(ir.id, q, new ItemStack(newItem), count);
                            CompoundTag after = new CompoundTag();
                            Ftbq.write(temp, after);
                            Ftbq.serverModifyObject(file, ir, tag -> {
                                if (after.contains("item")) tag.put("item", after.get("item"));
                                if (after.contains("count")) tag.put("count", after.get("count"));
                            });
                            updated++;
                        }
                    }
                }
            }
        }

        if (doTables && scopeChapter == null) {
            for (RewardTable table : file.getRewardTables()) {
                boolean tableChanged = false;
                for (var wr : table.getWeightedRewards()) {
                    if (wr.getReward() instanceof ItemReward ir && matchesItem(ir.getItem(), oldIdNorm)) {
                        int count = Math.max(1, ir.getCount());
                        ItemReward temp = new ItemReward(ir.id, ir.getQuest(), new ItemStack(newItem), count);
                        CompoundTag after = new CompoundTag();
                        Ftbq.write(temp, after);
                        CompoundTag cur = new CompoundTag();
                        Ftbq.write(ir, cur);
                        if (after.contains("item")) cur.put("item", after.get("item"));
                        if (after.contains("count")) cur.put("count", after.get("count"));
                        Ftbq.read(ir, cur);
                        tableChanged = true;
                        updated++;
                    }
                }
                if (tableChanged) {
                    CompoundTag tTag = new CompoundTag();
                    Ftbq.write(table, tTag);
                    Ftbq.serverModifyObject(file, table, tag -> {
                        tag.getAllKeys().clear();
                        tag.merge(tTag);
                    });
                }
            }
        }

        if (doIcons) {
            List<History.Change> clusterChanges = new ArrayList<>();
            for (QuestCluster c : List.copyOf(ServerClusters.store().all())) {
                if (scopeChapter != null && c.chapterId() != scopeChapter.id) continue;
                String nextIcon = BatchReplaceEngine.replaceClusterIconItem(c.style().icon(), oldIdNorm, newIdNorm);
                if (nextIcon != null) {
                    clusterChanges.add(new ClusterChangeEvent(c, c.withStyle(c.style().withIcon(nextIcon))));
                    updated++;
                }
            }
            if (!clusterChanges.isEmpty()) {
                History.record(file, clusterChanges);
            }
        }

        player.displayClientMessage(Component.translatable("quest_clusters_editor.replace.done_item",
                updated, oldIdNorm, newIdNorm).withStyle(ChatFormatting.GREEN), false);
    }

    private static void replaceRawIcon(ServerQuestFile file, QuestObjectBase obj, Item newItem) {
        CompoundTag before = new CompoundTag();
        Ftbq.write(obj, before);
        obj.setRawIcon(new ItemStack(newItem));
        CompoundTag after = new CompoundTag();
        Ftbq.write(obj, after);
        Ftbq.read(obj, before);
        Ftbq.serverModifyObject(file, obj, tag -> {
            if (after.contains("icon")) tag.put("icon", after.get("icon"));
        });
    }

    private static ItemStack rawIconOf(QuestObjectBase obj) {
        return ((QuestObjectIconAccessor) (Object) obj).quest_clusters_editor$rawIcon();
    }

    private static boolean matchesItem(ItemStack stack, String normId) {
        if (stack == null || stack.isEmpty()) return false;
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return key != null && key.toString().equals(normId);
    }

    private static void backupBook(ServerPlayer player, ServerQuestFile file, String tag) {
        try {
            if (file.getFolder() != null) {
                file.saveNow();
                Path backup = MigrationRunner.backup(file.getFolder(), System.currentTimeMillis(), tag);
                if (backup != null) {
                    player.displayClientMessage(Component.translatable("quest_clusters_editor.transfer.backup",
                            backup.getFileName().toString()).withStyle(ChatFormatting.GRAY), false);
                }
            }
        } catch (Exception e) {
            QuestClustersEditor.LOGGER.warn("Could not write pre-replace backup zip: {}", e.toString());
        }
    }
}
