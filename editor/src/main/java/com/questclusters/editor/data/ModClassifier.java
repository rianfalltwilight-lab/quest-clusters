package com.questclusters.editor.data;

import com.questclusters.editor.mixin.AdvancementTaskAccessor;
import com.questclusters.editor.mixin.KillTaskAccessor;
import com.questclusters.editor.mixin.QuestObjectIconAccessor;
import dev.ftb.mods.ftbquests.item.MissingItem;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.reward.ItemReward;
import dev.ftb.mods.ftbquests.quest.reward.Reward;
import dev.ftb.mods.ftbquests.quest.task.AdvancementTask;
import dev.ftb.mods.ftbquests.quest.task.FluidTask;
import dev.ftb.mods.ftbquests.quest.task.ItemTask;
import dev.ftb.mods.ftbquests.quest.task.KillTask;
import dev.ftb.mods.ftbquests.quest.task.Task;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Analyzes quests to determine which Mod namespace each quest primarily belongs to (prioritizing content mods such as
 * {@code create} or {@code mekanism} over framework namespaces {@code ftbquests} / {@code quest_clusters*} and over
 * secondary vanilla XP/coin rewards), groups chapters by Mod, picks representative icons, and assigns harmonious
 * cluster colours.
 */
public final class ModClassifier {
    public static final String MISC_MOD = "misc";
    public static final String MINECRAFT_MOD = "minecraft";

    private static final Set<String> FRAMEWORK_NAMESPACES = Set.of(
            "ftbquests", "ftblibrary", "ftbteams", "ftbfiltersystem", "itemfilters", "ftbxmodcompat",
            "quest_clusters", "quest_clusters_editor", "quest_clusters_visuals",
            "quest_clusters_filters", "quest_clusters_xmod", "quest_enhance", "certain_questing_additions"
    );

    private static final int[] CLUSTER_PALETTE = {
            0xFF2B6CB0, 0xFF2F855A, 0xFF975A16, 0xFF6B46C1,
            0xFFB83280, 0xFF2C7A7B, 0xFFC05621, 0xFF4C51BF,
            0xFF2B6CB8, 0xFF744210
    };

    /** Summary of one Mod's quests inside a chapter. */
    public record ModBucket(
            String modId,
            String displayName,
            List<Quest> quests,
            ItemStack representativeItem,
            int suggestedColor
    ) {
        public String representativeItemId() {
            if (representativeItem == null || representativeItem.isEmpty()) return "";
            return BuiltInRegistries.ITEM.getKey(representativeItem.getItem()).toString();
        }
    }

    private ModClassifier() {
    }

    /**
     * Pure-Java namespace scorer (unit-testable without Minecraft registries booted):
     * <ul>
     *   <li>Tasks carry weight {@code 3}, explicit quest icon weight {@code 2}, rewards weight {@code 1}.</li>
     *   <li>Content-mod namespaces always beat {@code minecraft} (so a quest asking for {@code mekanism:ingot_osmium}
     *       and rewarding {@code minecraft:cooked_beef} + XP is classified as {@code mekanism}, not {@code minecraft}).</li>
     *   <li>Framework namespaces ({@code ftbquests}, {@code quest_clusters*}, etc.) are ignored unless nothing else exists.</li>
     * </ul>
     */
    public static String pickPrimaryNamespace(List<String> taskNamespaces,
                                              String iconNamespace,
                                              List<String> rewardNamespaces) {
        Map<String, Integer> moddedScores = new LinkedHashMap<>();
        int vanillaScore = 0;

        if (taskNamespaces != null) {
            for (String ns : taskNamespaces) {
                vanillaScore += accumulate(ns, 3, moddedScores);
            }
        }
        if (iconNamespace != null && !iconNamespace.isBlank()) {
            vanillaScore += accumulate(iconNamespace, 2, moddedScores);
        }
        if (rewardNamespaces != null) {
            for (String ns : rewardNamespaces) {
                vanillaScore += accumulate(ns, 1, moddedScores);
            }
        }

        if (!moddedScores.isEmpty()) {
            String best = null;
            int bestScore = -1;
            for (var e : moddedScores.entrySet()) {
                if (e.getValue() > bestScore) {
                    bestScore = e.getValue();
                    best = e.getKey();
                }
            }
            return best;
        }
        return vanillaScore > 0 ? MINECRAFT_MOD : MISC_MOD;
    }

    private static int accumulate(String rawNs, int weight, Map<String, Integer> moddedScores) {
        if (rawNs == null || rawNs.isBlank()) return 0;
        String ns = rawNs.trim().toLowerCase(Locale.ROOT);
        if (FRAMEWORK_NAMESPACES.contains(ns)) return 0;
        if (MINECRAFT_MOD.equals(ns)) return weight;
        moddedScores.merge(ns, weight, Integer::sum);
        return 0;
    }

    /** Harmonious dark-slate-compatible ARGB colour deterministic for a given {@code modId}. */
    public static int colorForMod(String modId) {
        if (MINECRAFT_MOD.equals(modId)) return 0xFF2F6F4E;
        if (MISC_MOD.equals(modId)) return 0xFF3B4252;
        int idx = Math.floorMod(modId.hashCode(), CLUSTER_PALETTE.length);
        return CLUSTER_PALETTE[idx];
    }

    /** Classifies a live {@link Quest} into its primary Mod ID. */
    public static String classifyQuest(Quest quest) {
        if (quest == null) return MISC_MOD;
        List<String> taskNs = new ArrayList<>();
        for (Task t : quest.getTasks()) {
            if (t instanceof ItemTask it) {
                ItemStack taskStack = it.getItemStack();
                if (dev.ftb.mods.ftbquests.integration.item_filtering.ItemMatchingSystem.INSTANCE.isItemFilter(taskStack)) {
                    List<ItemStack> display = it.getValidDisplayItems();
                    int lim = Math.min(16, display.size());
                    for (int i = 0; i < lim; i++) {
                        String dns = stackNamespace(display.get(i));
                        if (dns != null) taskNs.add(dns);
                    }
                } else {
                    String ns = stackNamespace(taskStack);
                    if (ns != null) taskNs.add(ns);
                }
            } else if (t instanceof FluidTask ft) {
                ResourceLocation fk = BuiltInRegistries.FLUID.getKey(ft.getFluid());
                if (fk != null) taskNs.add(fk.getNamespace());
            } else if (t instanceof KillTask kt) {
                ResourceLocation ek = ((KillTaskAccessor) kt).quest_clusters_editor$entity();
                if (ek != null) taskNs.add(ek.getNamespace());
            } else if (t instanceof AdvancementTask at) {
                ResourceLocation ak = ((AdvancementTaskAccessor) at).quest_clusters_editor$advancement();
                if (ak != null) taskNs.add(ak.getNamespace());
            }
        }

        ItemStack rawIcon = ((QuestObjectIconAccessor) (Object) quest).quest_clusters_editor$rawIcon();
        String iconNs = stackNamespace(rawIcon);

        List<String> rewardNs = new ArrayList<>();
        for (Reward r : quest.getRewards()) {
            if (r instanceof ItemReward ir) {
                String ns = stackNamespace(ir.getItem());
                if (ns != null) rewardNs.add(ns);
            }
        }
        return pickPrimaryNamespace(taskNs, iconNs, rewardNs);
    }

    /** Groups all quests in {@code chapter} by primary Mod ID, sorted by quest count descending. */
    public static List<ModBucket> analyzeChapter(Chapter chapter) {
        if (chapter == null) return List.of();
        Map<String, List<Quest>> grouped = new LinkedHashMap<>();
        Map<String, ItemStack> repItem = new LinkedHashMap<>();

        for (Quest q : chapter.getQuests()) {
            String modId = classifyQuest(q);
            grouped.computeIfAbsent(modId, k -> new ArrayList<>()).add(q);
            if (!repItem.containsKey(modId)) {
                ItemStack candidate = pickRepresentativeStack(q, modId);
                if (!candidate.isEmpty()) {
                    repItem.put(modId, candidate);
                }
            }
        }

        List<ModBucket> buckets = new ArrayList<>(grouped.size());
        for (var e : grouped.entrySet()) {
            String modId = e.getKey();
            ItemStack icon = repItem.getOrDefault(modId, new ItemStack(
                    MINECRAFT_MOD.equals(modId) ? Items.GRASS_BLOCK : Items.BOOK));
            buckets.add(new ModBucket(modId, displayNameOf(modId), List.copyOf(e.getValue()), icon, colorForMod(modId)));
        }
        buckets.sort(Comparator.comparingInt((ModBucket b) -> -b.quests().size())
                .thenComparing(ModBucket::modId));
        return buckets;
    }

    /** Human-readable Mod Display Name from {@link ModList} (falls back to capitalized Mod ID). */
    public static String displayNameOf(String modId) {
        if (modId == null || modId.isBlank() || MISC_MOD.equals(modId)) {
            return "General / Misc";
        }
        if (MINECRAFT_MOD.equals(modId)) {
            return "Minecraft";
        }
        try {
            var opt = ModList.get().getModContainerById(modId);
            if (opt.isPresent()) {
                String dn = opt.get().getModInfo().getDisplayName();
                if (dn != null && !dn.isBlank()) return dn;
            }
        } catch (Throwable ignored) {
        }
        String[] parts = modId.split("[_\\-]+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.isEmpty() ? modId : sb.toString();
    }

    /** True if {@code quest} matches a {@code @mod} filter token (by Mod ID or Mod Display Name). */
    public static boolean matchesModQuery(Quest quest, String modQueryLower) {
        if (quest == null || modQueryLower == null || modQueryLower.isEmpty()) return true;
        String modId = classifyQuest(quest);
        if (modId.contains(modQueryLower)) return true;
        return displayNameOf(modId).toLowerCase(Locale.ROOT).contains(modQueryLower);
    }

    private static ItemStack pickRepresentativeStack(Quest q, String modId) {
        ItemStack rawIcon = ((QuestObjectIconAccessor) (Object) q).quest_clusters_editor$rawIcon();
        if (matchesNamespace(rawIcon, modId)) return rawIcon.copyWithCount(1);
        for (Task t : q.getTasks()) {
            if (t instanceof ItemTask it) {
                if (matchesNamespace(it.getItemStack(), modId)) {
                    return it.getItemStack().copyWithCount(1);
                }
                if (dev.ftb.mods.ftbquests.integration.item_filtering.ItemMatchingSystem.INSTANCE.isItemFilter(it.getItemStack())) {
                    for (ItemStack ds : it.getValidDisplayItems()) {
                        if (matchesNamespace(ds, modId)) return ds.copyWithCount(1);
                    }
                }
            }
        }
        for (Reward r : q.getRewards()) {
            if (r instanceof ItemReward ir && matchesNamespace(ir.getItem(), modId)) {
                return ir.getItem().copyWithCount(1);
            }
        }
        if (rawIcon != null && !rawIcon.isEmpty() && !(rawIcon.getItem() instanceof MissingItem)) {
            return rawIcon.copyWithCount(1);
        }
        for (Task t : q.getTasks()) {
            if (t instanceof ItemTask it && !it.getItemStack().isEmpty() && !(it.getItemStack().getItem() instanceof MissingItem)) {
                return it.getItemStack().copyWithCount(1);
            }
        }
        return ItemStack.EMPTY;
    }

    private static boolean matchesNamespace(ItemStack stack, String modId) {
        return modId.equals(stackNamespace(stack));
    }

    private static String stackNamespace(ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.getItem() instanceof MissingItem) return null;
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return key == null ? null : key.getNamespace();
    }
}
