package com.questclusters.editor.server;

import com.questclusters.data.QuestCluster;
import com.questclusters.editor.data.BatchReplaceEngine;
import com.questclusters.editor.mixin.QuestObjectIconAccessor;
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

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
    /** The client asks for the texts of all languages, to preview replacing in them. */
    public static final String ACTION_TEXTS = "book_texts";

    private DirectoryAndReplaceServer() {
    }

    /** {@code have}: number of texts per language the client already has. */
    public static void handleTexts(ServerPlayer player, ServerQuestFile file, CompoundTag req) {
        CompoundTag tag = req.getCompound("have");
        Map<String, Integer> have = new LinkedHashMap<>();
        for (String locale : tag.getAllKeys()) have.put(locale, tag.getInt(locale));
        Ftbq.sendTexts(file, player, have);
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
        // exactly the languages chosen in the workbench: the preview shows these and no others
        List<String> locales = req.getList("locales", Tag.TAG_STRING).stream().map(Tag::getAsString).distinct().toList();
        List<Chapter> chapters = scopeChapter != null ? List.of(scopeChapter) : file.getAllChapters();
        int[] matches = {0}, objects = {0};

        // looks at everything first: nothing to replace means no backup either (only the newest ones are kept)
        Function<String, String> count = s -> {
            matches[0] += BatchReplaceEngine.replaceText(s, find, replace, caseSensitive).replacements();
            return s;
        };
        replaceTexts(file, chapters, scopeChapter == null, locales, count, doTitle, doSubtitle, doDesc);
        List<History.Change> clusterChanges = new ArrayList<>();
        if (doClusters) {
            for (QuestCluster c : List.copyOf(ServerClusters.store().all())) {
                if (scopeChapter != null && c.chapterId() != scopeChapter.id) continue;
                var rt = doTitle ? BatchReplaceEngine.replaceText(c.title(), find, replace, caseSensitive)
                        : new BatchReplaceEngine.TextResult(c.title(), 0);
                var rs = doSubtitle ? BatchReplaceEngine.replaceText(c.subtitle(), find, replace, caseSensitive)
                        : new BatchReplaceEngine.TextResult(c.subtitle(), 0);
                if (rt.replacements() > 0 || rs.replacements() > 0) {
                    matches[0] += rt.replacements() + rs.replacements();
                    objects[0]++;
                    clusterChanges.add(new ClusterChangeEvent(c, c.withText(rt.text(), rs.text())));
                }
            }
        }
        if (matches[0] == 0) {
            nothingFound(player);
            return;
        }
        if (!BookBackup.make(player, file, "text_replace")) return;

        objects[0] += replaceTexts(file, chapters, scopeChapter == null, locales,
                s -> BatchReplaceEngine.replaceText(s, find, replace, caseSensitive).text(), doTitle, doSubtitle, doDesc);
        if (!clusterChanges.isEmpty()) {
            History.record(file, clusterChanges);
        }
        player.displayClientMessage(Component.translatable("quest_clusters_editor.replace.done_text",
                matches[0], objects[0]).withStyle(ChatFormatting.GREEN), false);
    }

    /** Runs every text of the chapters through {@code replacer}. Returns the number of objects that changed. */
    private static int replaceTexts(ServerQuestFile file, List<Chapter> chapters, boolean chapterTitles, List<String> locales,
                                    Function<String, String> replacer, boolean doTitle, boolean doSubtitle, boolean doDesc) {
        int changed = 0;
        for (Chapter ch : chapters) {
            if (chapterTitles && doTitle && Ftbq.serverReplaceObjectText(file, ch, locales, replacer, true, false, false) > 0) {
                changed++;
            }
            for (Quest q : ch.getQuests()) {
                if (Ftbq.serverReplaceObjectText(file, q, locales, replacer, doTitle, doSubtitle, doDesc) > 0) changed++;
                if (!doTitle) continue;
                for (Task t : q.getTasks()) {
                    if (Ftbq.serverReplaceObjectText(file, t, locales, replacer, true, false, false) > 0) changed++;
                }
            }
        }
        return changed;
    }

    private static void nothingFound(ServerPlayer player) {
        player.displayClientMessage(Component.translatable("quest_clusters_editor.replace.preview_none")
                .withStyle(ChatFormatting.YELLOW), false);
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

        int found = 0;
        List<Runnable> edits = new ArrayList<>(); // collected first: nothing to replace means no backup either
        List<Chapter> chapters = scopeChapter != null ? List.of(scopeChapter) : file.getAllChapters();
        for (Chapter ch : chapters) {
            if (doIcons && matchesItem(rawIconOf(ch), oldIdNorm)) {
                edits.add(() -> replaceRawIcon(file, ch, newItem));
                found++;
            }
            for (Quest q : ch.getQuests()) {
                if (doIcons && matchesItem(rawIconOf(q), oldIdNorm)) {
                    edits.add(() -> replaceRawIcon(file, q, newItem));
                    found++;
                }
                if (doTasks) {
                    for (Task t : q.getTasks()) {
                        if (t instanceof ItemTask it && matchesItem(it.getItemStack(), oldIdNorm)) {
                            edits.add(() -> replaceTaskItem(file, it, newItem));
                            found++;
                        }
                    }
                }
                if (doRewards) {
                    for (Reward r : q.getRewards()) {
                        if (r instanceof ItemReward ir && matchesItem(ir.getItem(), oldIdNorm)) {
                            edits.add(() -> Ftbq.serverModifyObject(file, ir, tag -> putItem(tag, ir, newItem)));
                            found++;
                        }
                    }
                }
            }
        }

        if (doTables && scopeChapter == null) {
            for (RewardTable table : file.getRewardTables()) {
                Map<Integer, ItemReward> entries = new LinkedHashMap<>();
                for (int i = 0; i < table.getWeightedRewards().size(); i++) {
                    if (table.getWeightedRewards().get(i).getReward() instanceof ItemReward ir && matchesItem(ir.getItem(), oldIdNorm)) {
                        entries.put(i, ir);
                    }
                }
                if (!entries.isEmpty()) {
                    edits.add(() -> replaceTableItems(file, table, entries, newItem));
                    found += entries.size();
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
                    found++;
                }
            }
            if (!clusterChanges.isEmpty()) {
                edits.add(() -> History.record(file, clusterChanges));
            }
        }

        if (edits.isEmpty()) {
            nothingFound(player);
            return;
        }
        if (!BookBackup.make(player, file, "item_replace")) return;
        edits.forEach(Runnable::run);
        player.displayClientMessage(Component.translatable("quest_clusters_editor.replace.done_item",
                found, oldIdNorm, newIdNorm).withStyle(ChatFormatting.GREEN), false);
    }

    private static void replaceTaskItem(ServerQuestFile file, ItemTask task, Item newItem) {
        int count = Math.max(1, (int) Math.min(Integer.MAX_VALUE, task.getMaxProgress()));
        CompoundTag before = new CompoundTag();
        Ftbq.write(task, before);
        task.setStackAndCount(new ItemStack(newItem), count);
        CompoundTag after = new CompoundTag();
        Ftbq.write(task, after);
        Ftbq.read(task, before);
        Ftbq.serverModifyObject(file, task, tag -> {
            tag.getAllKeys().clear();
            tag.merge(after);
        });
    }

    /**
     * The table itself is not touched here, only its data: FTB Quests compares the new data with the table to see
     * whether there is anything to save, send and undo.
     *
     * @param entries position in the table → reward
     */
    private static void replaceTableItems(ServerQuestFile file, RewardTable table, Map<Integer, ItemReward> entries, Item newItem) {
        Ftbq.serverModifyObject(file, table, tag -> {
            ListTag rewards = tag.getList("rewards", Tag.TAG_COMPOUND);
            entries.forEach((i, reward) -> putItem(rewards.getCompound(i), reward, newItem));
        });
    }

    /** The other item, the same amount, in the saved data of an item reward. */
    private static void putItem(CompoundTag tag, ItemReward reward, Item newItem) {
        CompoundTag t = new CompoundTag();
        Ftbq.write(new ItemReward(reward.id, reward.getQuest(), new ItemStack(newItem), Math.max(1, reward.getCount())), t);
        if (t.contains("item")) tag.put("item", t.get("item"));
        if (t.contains("count")) tag.put("count", t.get("count"));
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
}
