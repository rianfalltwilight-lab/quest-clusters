package com.questclusters.editor.server;

import com.questclusters.data.QuestCluster;
import com.questclusters.editor.data.CanvasElement;
import com.questclusters.editor.data.ChapterExtras;
import com.questclusters.editor.data.EditorPatch;
import com.questclusters.editor.data.ModClassifier;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.editor.data.QuestAutoLayout;
import com.questclusters.platform.Ftbq;
import com.questclusters.platform.History;
import com.questclusters.platform.Rl;
import com.questclusters.server.ClusterChangeEvent;
import com.questclusters.server.ServerClusters;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestLink;
import dev.ftb.mods.ftbquests.quest.QuestObject;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Server-side lossless canvas & chapter refactoring engine:
 * <ul>
 *   <li><b>Lossless Cut & Move ({@code cut_move})</b>: moves any multi-selection of Quests, QuestLinks, ChapterImages,
 *       and QuestClusters within or across chapters while 100% preserving original IDs and player/team progress,
 *       migrating internal decorative/hidden lines, and optionally leaving {@link QuestLink} portals across chapter boundaries.</li>
 *   <li><b>Topological Auto-Layout</b>: arranges selected quests/links into layered horizontal tech trees or vertical
 *       flowcharts as a single undoable step.</li>
 *   <li><b>Mod Namespace Archiver & Chapter Splitter ({@code mod_archive})</b>: packs quests by Mod ID into themed
 *       {@link QuestCluster}s, moves them to an existing chapter, or backs up the book and splits multiple Mods into
 *       dedicated auto-laid-out chapters in one transaction.</li>
 * </ul>
 */
public final class ChapterRefactor {
    public static final String ACTION_CUT_MOVE = "cut_move";
    public static final String ACTION_MOD_ARCHIVE = "mod_archive";

    private ChapterRefactor() {
    }

    public static void handleCutMove(ServerPlayer player, ServerQuestFile file, CompoundTag req) {
        // looks at the objects first: with nothing to move, no new chapter is made either
        Set<Long> ids = new LinkedHashSet<>();
        int locked = 0;
        for (long id : req.getLongArray("ids")) {
            Movable m = Ftbq.movable(file, id);
            if (m == null || !ids.add(id)) continue;
            if (History.locked(m)) locked++;
        }
        if (ids.size() == locked) {
            nothingToMove(player);
            return;
        }

        long targetChapterId = req.getLong("target_chapter");
        String newTitle = req.getString("new_chapter_title").strip();
        Chapter targetChapter;
        if (!newTitle.isEmpty()) {
            long groupId = req.getLong("new_chapter_group");
            ItemStack icon = parseItemIcon(req.getString("new_chapter_icon"));
            targetChapter = Ftbq.serverCreateChapter(file, groupId, newTitle, icon);
        } else {
            targetChapter = file.getChapter(targetChapterId);
        }
        if (targetChapter == null) {
            return;
        }

        double anchorX = clampCoord(req.getDouble("anchor_x"));
        double anchorY = clampCoord(req.getDouble("anchor_y"));
        boolean anchorIsCenter = req.getBoolean("anchor_is_center");
        boolean keepCurrentCenter = req.getBoolean("keep_current_center");
        int autoLayout = req.contains("auto_layout", Tag.TAG_INT) ? req.getInt("auto_layout") : -1;
        boolean createLinks = req.getBoolean("create_links");
        boolean includeAnchors = !req.contains("include_anchors") || req.getBoolean("include_anchors");

        int moved = moveObjectsToChapter(file, List.copyOf(ids), targetChapter, anchorX, anchorY,
                anchorIsCenter, keepCurrentCenter, autoLayout, createLinks, includeAnchors);
        if (moved > 0 && (!newTitle.isEmpty() || req.getBoolean("notify"))) {
            player.displayClientMessage(Component.translatable("quest_clusters_editor.refactor.moved_done",
                    moved, targetChapter.getTitle()).withStyle(ChatFormatting.GREEN), false);
        }
        if (locked > 0) {
            player.displayClientMessage(Component.translatable("quest_clusters_editor.refactor.locked_left", locked)
                    .withStyle(ChatFormatting.YELLOW), false);
        }
    }

    private static void nothingToMove(ServerPlayer player) {
        player.displayClientMessage(Component.translatable("quest_clusters_editor.refactor.nothing_moved")
                .withStyle(ChatFormatting.YELLOW), false);
    }

    public static void handleModArchive(ServerPlayer player, ServerQuestFile file, CompoundTag req) {
        Chapter sourceChapter = file.getChapter(req.getLong("source_chapter"));
        if (sourceChapter == null) return;

        String mode = req.getString("mode");
        boolean autoLayout = req.getBoolean("auto_layout");
        boolean createLinks = req.getBoolean("create_links");

        Set<String> selectedMods = new LinkedHashSet<>();
        ListTag modsTag = req.getList("mods", Tag.TAG_STRING);
        for (int i = 0; i < modsTag.size(); i++) {
            String m = modsTag.getString(i).strip();
            if (!m.isEmpty()) selectedMods.add(m);
        }
        if (selectedMods.isEmpty()) return;

        List<ModClassifier.ModBucket> buckets = ModClassifier.analyzeChapter(sourceChapter).stream()
                .filter(b -> selectedMods.contains(b.modId()))
                .toList();
        if (buckets.isEmpty()) return;

        switch (mode) {
            case "cluster" -> archiveIntoClusters(player, file, sourceChapter, buckets, autoLayout);
            case "move" -> {
                Chapter target = file.getChapter(req.getLong("target_chapter"));
                if (target == null || target == sourceChapter) return;
                List<Long> allIds = new ArrayList<>();
                for (var b : buckets) {
                    for (Quest q : b.quests()) allIds.add(q.id);
                }
                double[] spot = freeSpotRightOf(target);
                int moved = moveObjectsToChapter(file, allIds, target, spot[0], spot[1],
                        true, false, autoLayout ? QuestAutoLayout.HORIZONTAL_LR : -1, createLinks, true);
                if (moved > 0) {
                    player.displayClientMessage(Component.translatable("quest_clusters_editor.refactor.moved_done",
                            moved, target.getTitle()).withStyle(ChatFormatting.GREEN), false);
                } else {
                    nothingToMove(player);
                }
            }
            case "split" -> splitIntoModChapters(player, file, sourceChapter, buckets, autoLayout, createLinks);
        }
    }

    private static void archiveIntoClusters(ServerPlayer player, ServerQuestFile file, Chapter chapter,
                                            List<ModClassifier.ModBucket> buckets, boolean autoLayout) {
        Set<Long> alreadyClustered = new HashSet<>();
        for (QuestCluster existing : ServerClusters.store().byChapter(chapter.id)) {
            alreadyClustered.addAll(existing.members());
        }

        List<History.Change> changes = new ArrayList<>();
        int createdClusters = 0;
        for (ModClassifier.ModBucket bucket : buckets) {
            List<Quest> freeQuests = bucket.quests().stream()
                    .filter(q -> !alreadyClustered.contains(q.id) && !History.locked(q))
                    .toList();
            if (freeQuests.isEmpty()) continue;

            List<Long> memberIds = freeQuests.stream().map(q -> q.id).toList();
            Map<Long, double[]> newPos = new HashMap<>();
            if (autoLayout && freeQuests.size() >= 2) {
                for (var p : QuestAutoLayout.layoutKeepCenter(toInputNodes(freeQuests), QuestAutoLayout.HORIZONTAL_LR)) {
                    newPos.put(p.id(), new double[]{p.x(), p.y()});
                }
                for (Quest q : freeQuests) {
                    double[] xy = newPos.get(q.id);
                    if (xy != null) {
                        History.move(q, chapter, xy[0], xy[1]).ifPresent(changes::add);
                    }
                }
            }

            QuestCluster draft = ServerClusters.draft(file, chapter.id, bucket.displayName(), memberIds)
                    .withColor(bucket.suggestedColor());
            String itemId = bucket.representativeItemId();
            if (!itemId.isEmpty()) {
                draft = draft.withStyle(draft.style().withIcon("item:" + itemId));
            }
            if (!newPos.isEmpty()) {
                double[] center = centerOfCoords(newPos.values());
                draft = draft.withBoxPosition(center[0], center[1]);
            }
            changes.add(new ClusterChangeEvent(null, draft));
            alreadyClustered.addAll(memberIds);
            createdClusters++;
        }

        if (!changes.isEmpty()) {
            History.record(file, changes);
            player.displayClientMessage(Component.translatable("quest_clusters_editor.refactor.clusters_done",
                    createdClusters).withStyle(ChatFormatting.GREEN), false);
        }
    }

    private static void splitIntoModChapters(ServerPlayer player, ServerQuestFile file, Chapter sourceChapter,
                                             List<ModClassifier.ModBucket> buckets,
                                             boolean autoLayout, boolean createLinks) {
        // a mod whose quests are all locked in place gets no chapter: it would stay empty
        buckets = buckets.stream().filter(b -> b.quests().stream().anyMatch(q -> !History.locked(q))).toList();
        if (buckets.isEmpty()) {
            nothingToMove(player);
            return;
        }
        if (!BookBackup.make(player, file, "mod_split")) return;

        long groupId = sourceChapter.getGroup() != null ? sourceChapter.getGroup().id : 0L;
        int createdChapters = 0;
        int totalMoved = 0;
        for (ModClassifier.ModBucket bucket : buckets) {
            List<Long> qids = bucket.quests().stream().map(q -> q.id).toList();
            Chapter dedicated = Ftbq.serverCreateChapter(file, groupId, bucket.displayName(), bucket.representativeItem());
            if (dedicated == null) continue;

            int moved = moveObjectsToChapter(file, qids, dedicated, 0.0D, 0.0D,
                    true, false, autoLayout ? QuestAutoLayout.HORIZONTAL_LR : -1, createLinks, true);
            if (moved > 0) {
                createdChapters++;
                totalMoved += moved;
            }
        }

        if (createdChapters > 0) {
            player.displayClientMessage(Component.translatable("quest_clusters_editor.refactor.split_done",
                    createdChapters, totalMoved).withStyle(ChatFormatting.GREEN), false);
        }
    }

    // ------------------------------------------------------------------ core lossless move transaction

    private record OrigPos(Chapter chapter, double x, double y) {
    }

    public static int moveObjectsToChapter(ServerQuestFile file,
                                           List<Long> requestedIds,
                                           Chapter targetChapter,
                                           double anchorX,
                                           double anchorY,
                                           boolean anchorIsCenter,
                                           boolean keepCurrentCenter,
                                           int autoLayout,
                                           boolean createLinks,
                                           boolean includeAnchors) {
        Map<Long, Movable> toMove = new LinkedHashMap<>();
        Map<Long, Chapter> sourceChapters = new LinkedHashMap<>();
        for (long id : requestedIds) {
            Movable m = Ftbq.movable(file, id);
            if (m != null && m.getChapter() != null && !History.locked(m)) {
                toMove.put(id, m);
                sourceChapters.putIfAbsent(m.getChapter().id, m.getChapter());
            }
        }
        if (toMove.isEmpty()) return 0;

        // Automatically bring along decorative guide-point anchors exclusively serving moved nodes
        if (includeAnchors) {
            for (Chapter srcCh : sourceChapters.values()) {
                if (srcCh == targetChapter) continue;
                addExclusiveAnchors(srcCh, toMove);
            }
        }

        // Snapshot original positions & chapters before mutation
        Map<Long, OrigPos> originals = new LinkedHashMap<>();
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (var e : toMove.entrySet()) {
            Movable m = e.getValue();
            originals.put(e.getKey(), new OrigPos(m.getChapter(), m.getX(), m.getY()));
            minX = Math.min(minX, m.getX());
            maxX = Math.max(maxX, m.getX());
            minY = Math.min(minY, m.getY());
            maxY = Math.max(maxY, m.getY());
        }
        double oldCenterX = (minX + maxX) * 0.5D;
        double oldCenterY = (minY + maxY) * 0.5D;

        // Compute new coordinates for every moved movable
        Map<Long, double[]> targetCoords = new LinkedHashMap<>();
        if (autoLayout >= 0) {
            List<QuestAutoLayout.InputNode> graphNodes = new ArrayList<>();
            for (var e : toMove.entrySet()) {
                Movable m = e.getValue();
                if (m instanceof Quest q) {
                    List<Long> deps = new ArrayList<>();
                    for (QuestObject d : q.streamDependencies().toList()) {
                        if (d instanceof Quest dq) deps.add(dq.id);
                    }
                    graphNodes.add(new QuestAutoLayout.InputNode(e.getKey(), q.getX(), q.getY(), q.getWidth(), q.getHeight(), deps));
                } else if (m instanceof QuestLink ql) {
                    List<Long> deps = new ArrayList<>();
                    ql.getQuest().ifPresent(tq -> {
                        for (QuestObject d : tq.streamDependencies().toList()) {
                            if (d instanceof Quest dq) deps.add(dq.id);
                        }
                    });
                    graphNodes.add(new QuestAutoLayout.InputNode(e.getKey(), ql.getX(), ql.getY(), ql.getWidth(), ql.getHeight(), deps));
                }
            }
            double cx = keepCurrentCenter ? oldCenterX : anchorX;
            double cy = keepCurrentCenter ? oldCenterY : anchorY;
            List<QuestAutoLayout.Placement> placed = QuestAutoLayout.layoutCenteredAt(graphNodes, autoLayout, cx, cy);
            for (var p : placed) {
                targetCoords.put(p.id(), new double[]{p.x(), p.y()});
            }
            double dx = cx - oldCenterX;
            double dy = cy - oldCenterY;
            for (var e : toMove.entrySet()) {
                if (!targetCoords.containsKey(e.getKey())) {
                    Movable m = e.getValue();
                    targetCoords.put(e.getKey(), new double[]{snap(m.getX() + dx), snap(m.getY() + dy)});
                }
            }
        } else {
            double refX = keepCurrentCenter ? oldCenterX : (anchorIsCenter ? oldCenterX : minX);
            double refY = keepCurrentCenter ? oldCenterY : (anchorIsCenter ? oldCenterY : minY);
            double destX = keepCurrentCenter ? oldCenterX : anchorX;
            double destY = keepCurrentCenter ? oldCenterY : anchorY;
            for (var e : toMove.entrySet()) {
                Movable m = e.getValue();
                targetCoords.put(e.getKey(), new double[]{
                        clampCoord(m.getX() - refX + destX),
                        clampCoord(m.getY() - refY + destY)
                });
            }
        }

        List<History.Change> changes = new ArrayList<>();

        // 1. Move all Quests, QuestLinks, and ChapterImages preserving 100% of IDs & player progress
        for (var e : toMove.entrySet()) {
            double[] xy = targetCoords.get(e.getKey());
            History.move(e.getValue(), targetChapter, xy[0], xy[1]).ifPresent(changes::add);
        }

        // 2. Migrate or trim QuestClusters in affected chapters
        Set<Long> movedIdSet = toMove.keySet();
        for (Chapter srcCh : sourceChapters.values()) {
            for (QuestCluster c : List.copyOf(ServerClusters.store().byChapter(srcCh.id))) {
                List<Long> movedMembers = new ArrayList<>();
                List<Long> stayingMembers = new ArrayList<>();
                for (long mid : c.members()) {
                    if (movedIdSet.contains(mid)) movedMembers.add(mid);
                    else stayingMembers.add(mid);
                }
                if (movedMembers.isEmpty()) continue;

                if (stayingMembers.isEmpty()) {
                    // Whole cluster moved! Compute new box center from its members' targetCoords
                    List<double[]> mCoords = new ArrayList<>();
                    List<double[]> oCoords = new ArrayList<>();
                    for (long mid : c.members()) {
                        double[] nxy = targetCoords.get(mid);
                        OrigPos op = originals.get(mid);
                        if (nxy != null) mCoords.add(nxy);
                        if (op != null) oCoords.add(new double[]{op.x(), op.y()});
                    }
                    double newBoxX = c.x(), newBoxY = c.y();
                    if (!mCoords.isEmpty() && !oCoords.isEmpty()) {
                        double[] newC = centerOfCoords(mCoords);
                        double[] oldC = centerOfCoords(oCoords);
                        newBoxX = autoLayout >= 0 ? newC[0] : (c.x() + (newC[0] - oldC[0]));
                        newBoxY = autoLayout >= 0 ? newC[1] : (c.y() + (newC[1] - oldC[1]));
                    }
                    QuestCluster migrated = new QuestCluster(
                            c.id(), targetChapter.id, c.title(), c.subtitle(), c.color(),
                            c.defaultExpanded(), clampCoord(newBoxX), clampCoord(newBoxY),
                            c.width(), c.height(), c.members(), c.style());
                    if (!migrated.equals(c)) {
                        changes.add(new ClusterChangeEvent(c, migrated));
                    }
                } else if (srcCh != targetChapter) {
                    // Partial cut across chapters: trim moved members out of the source cluster
                    changes.add(new ClusterChangeEvent(c, c.withMembers(stayingMembers)));
                }
            }
        }

        // 3. Migrate editor decorative lines, hidden lines, and node line presets across chapters
        EditorPatch patch = buildExtrasMigrationPatch(sourceChapters.values(), targetChapter, toMove.values());
        if (!patch.isEmpty()) {
            changes.add(new EditorChangeEvent(patch, patch.snapshot(ServerEditor.book()), "edit"));
        }

        if (changes.isEmpty()) return 0;
        History.record(file, changes);

        // 4. Optional Cross-Chapter QuestLink portals so neither chapter has dangling broken lines
        if (createLinks) {
            createCrossChapterPortals(file, originals, toMove, targetCoords, targetChapter);
        }

        return toMove.size();
    }

    private static void addExclusiveAnchors(Chapter srcCh, Map<Long, Movable> toMove) {
        ChapterExtras ex = ServerEditor.book().chapter(srcCh.id);
        if (ex.decorativeLines.isEmpty()) return;

        Set<String> movedNodeKeys = new HashSet<>();
        for (Movable m : toMove.values()) {
            if (m.getChapter() == srcCh) {
                String k = nodeKeyOf(m);
                if (k != null) movedNodeKeys.add(k);
            }
        }
        if (movedNodeKeys.isEmpty()) return;

        Map<String, ChapterImage> anchors = new HashMap<>();
        for (ChapterImage img : srcCh.getImages()) {
            if (CanvasElement.parse(Ftbq.clickData(img)) instanceof CanvasElement.Anchor a && a.nodeKey() != null) {
                anchors.put(a.nodeKey(), img);
            }
        }
        if (anchors.isEmpty()) return;

        for (var entry : anchors.entrySet()) {
            String ak = entry.getKey();
            ChapterImage img = entry.getValue();
            long imgId = Ftbq.id(img);
            if (toMove.containsKey(imgId) || History.locked(img)) continue;

            boolean usedByMoved = false;
            boolean usedByStaying = false;
            for (List<String> line : ex.decorativeLines) {
                if (!line.contains(ak)) continue;
                for (String nk : line) {
                    if (nk.equals(ak) || anchors.containsKey(nk)) continue;
                    if (movedNodeKeys.contains(nk)) usedByMoved = true;
                    else usedByStaying = true;
                }
            }
            if (usedByMoved && !usedByStaying) {
                toMove.put(imgId, img);
            }
        }
    }

    private static EditorPatch buildExtrasMigrationPatch(Collection<Chapter> sourceChapters,
                                                         Chapter targetChapter,
                                                         Collection<Movable> movedObjects) {
        EditorPatch patch = new EditorPatch();
        ChapterExtras dstCopy = null;

        for (Chapter srcCh : sourceChapters) {
            if (srcCh == targetChapter) continue;
            Set<String> movedKeys = new HashSet<>();
            for (Movable m : movedObjects) {
                if (m.getChapter() == srcCh) {
                    String k = nodeKeyOf(m);
                    if (k != null) movedKeys.add(k);
                }
            }
            if (movedKeys.isEmpty()) continue;

            ChapterExtras srcOrig = ServerEditor.book().chapter(srcCh.id);
            if (srcOrig.isEmpty()) continue;
            ChapterExtras srcCopy = srcOrig.copy();
            boolean srcChanged = false;

            // lines that only connect moved objects go along; of the others, the moved ends are cut off here. That way
            // they are part of this undo step and come back with it.
            for (int i = srcCopy.decorativeLines.size() - 1; i >= 0; i--) {
                List<String> line = srcCopy.decorativeLines.get(i);
                if (line.stream().noneMatch(movedKeys::contains)) continue;
                srcChanged = true;
                if (movedKeys.containsAll(line)) {
                    srcCopy.decorativeLines.remove(i);
                    if (dstCopy == null) dstCopy = ServerEditor.book().chapter(targetChapter.id).copy();
                    if (!dstCopy.decorativeLines.contains(line)) {
                        dstCopy.decorativeLines.add(new ArrayList<>(line));
                    }
                    continue;
                }
                line.removeIf(movedKeys::contains);
                if (line.size() < 2) srcCopy.decorativeLines.remove(i);
            }

            for (int i = srcCopy.hiddenLines.size() - 1; i >= 0; i--) {
                ChapterExtras.HiddenLine hl = srcCopy.hiddenLines.get(i);
                boolean source = movedKeys.contains(hl.source()), dependency = movedKeys.contains(hl.dependency());
                if (!source && !dependency) continue;
                srcCopy.hiddenLines.remove(i);
                srcChanged = true;
                if (source && dependency) {
                    if (dstCopy == null) dstCopy = ServerEditor.book().chapter(targetChapter.id).copy();
                    if (!dstCopy.hiddenLines.contains(hl)) {
                        dstCopy.hiddenLines.add(hl);
                    }
                }
            }

            for (String mk : movedKeys) {
                String preset = srcCopy.nodeLinePresets.remove(mk);
                if (preset != null) {
                    if (dstCopy == null) dstCopy = ServerEditor.book().chapter(targetChapter.id).copy();
                    dstCopy.nodeLinePresets.put(mk, preset);
                    srcChanged = true;
                }
            }

            if (srcChanged) {
                patch.chapters.put(srcCh.id, srcCopy);
            }
        }
        if (dstCopy != null) {
            patch.chapters.put(targetChapter.id, dstCopy);
        }
        return patch;
    }

    private static void createCrossChapterPortals(ServerQuestFile file,
                                                  Map<Long, OrigPos> originals,
                                                  Map<Long, Movable> movedMap,
                                                  Map<Long, double[]> targetCoords,
                                                  Chapter targetChapter) {
        // 1. In each source chapter: if a remaining quest depends on a moved quest, leave a QuestLink at its old spot
        Set<Chapter> visitedSrc = new LinkedHashSet<>();
        for (var e : movedMap.entrySet()) {
            if (!(e.getValue() instanceof Quest movedQuest)) continue;
            OrigPos op = originals.get(e.getKey());
            if (op == null) continue;
            Chapter srcCh = op.chapter();
            double oldX = op.x(), oldY = op.y();
            if (srcCh == null || srcCh == targetChapter) continue;
            visitedSrc.add(srcCh);

            boolean neededInSource = false;
            for (Quest rq : srcCh.getQuests()) {
                if (rq.streamDependencies().anyMatch(d -> d.id == movedQuest.id)) {
                    neededInSource = true;
                    break;
                }
            }
            if (neededInSource && srcCh.getQuestLinks().stream().noneMatch(l -> l.linksTo(movedQuest))) {
                Ftbq.serverCreateQuestLink(file, srcCh, movedQuest.id, oldX, oldY);
            }
        }

        // 2. In targetChapter: if a moved quest depends on an external quest in one of the source chapters,
        //    place a clean entry QuestLink to the left of the moved group (unless already linked or in targetChapter)
        double minMovedX = Double.MAX_VALUE;
        for (double[] xy : targetCoords.values()) {
            minMovedX = Math.min(minMovedX, xy[0]);
        }
        if (!Double.isFinite(minMovedX)) minMovedX = 0D;
        double linkX = snap(minMovedX - 2.5D);
        Set<Long> linkedExternal = new HashSet<>();
        int idx = 0;

        for (Movable m : movedMap.values()) {
            if (!(m instanceof Quest mq)) continue;
            double[] mxy = targetCoords.get(mq.id);
            for (QuestObject dep : mq.streamDependencies().toList()) {
                if (!(dep instanceof Quest extQ) || extQ.getChapter() == targetChapter) continue;
                if (!visitedSrc.contains(extQ.getChapter()) || !linkedExternal.add(extQ.id)) continue;
                if (targetChapter.getQuestLinks().stream().anyMatch(l -> l.linksTo(extQ))) continue;
                double linkY = mxy != null ? snap(mxy[1] + idx * 0.25D) : (idx * 1.75D);
                Ftbq.serverCreateQuestLink(file, targetChapter, extQ.id, linkX, linkY);
                idx++;
            }
        }
    }

    private static List<QuestAutoLayout.InputNode> toInputNodes(List<Quest> quests) {
        List<QuestAutoLayout.InputNode> out = new ArrayList<>(quests.size());
        for (Quest q : quests) {
            List<Long> deps = new ArrayList<>();
            for (QuestObject d : q.streamDependencies().toList()) {
                if (d instanceof Quest dq) deps.add(dq.id);
            }
            out.add(new QuestAutoLayout.InputNode(q.id, q.getX(), q.getY(), q.getWidth(), q.getHeight(), deps));
        }
        return out;
    }

    private static double[] centerOfCoords(Collection<double[]> coords) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (double[] xy : coords) {
            minX = Math.min(minX, xy[0]);
            maxX = Math.max(maxX, xy[0]);
            minY = Math.min(minY, xy[1]);
            maxY = Math.max(maxY, xy[1]);
        }
        return new double[]{snap((minX + maxX) * 0.5D), snap((minY + maxY) * 0.5D)};
    }

    private static double[] freeSpotRightOf(Chapter target) {
        if (target.getQuests().isEmpty() && target.getImages().isEmpty()) {
            return new double[]{0.0D, 0.0D};
        }
        double maxX = -Double.MAX_VALUE, sumY = 0D;
        int n = 0;
        for (Quest q : target.getQuests()) {
            maxX = Math.max(maxX, q.getX() + q.getWidth());
            sumY += q.getY();
            n++;
        }
        for (ChapterImage img : target.getImages()) {
            maxX = Math.max(maxX, img.getX() + img.getWidth() * 0.5D);
        }
        return new double[]{snap((Double.isFinite(maxX) ? maxX : 0D) + 5.0D), n > 0 ? snap(sumY / n) : 0D};
    }

    private static String nodeKeyOf(Movable m) {
        if (m instanceof Quest q) return NodeKeys.quest(q.id);
        if (m instanceof QuestLink l) return NodeKeys.link(l.id);
        if (m instanceof ChapterImage img && CanvasElement.parse(Ftbq.clickData(img)) instanceof CanvasElement.Anchor a) {
            return a.nodeKey();
        }
        return null;
    }

    private static ItemStack parseItemIcon(String itemId) {
        if (itemId == null || itemId.isBlank()) return ItemStack.EMPTY;
        ResourceLocation rl = ResourceLocation.tryParse(itemId.strip());
        if (rl == null) return ItemStack.EMPTY;
        var key = Rl.of(rl.getNamespace(), rl.getPath());
        return BuiltInRegistries.ITEM.containsKey(key) ? new ItemStack(BuiltInRegistries.ITEM.get(key)) : ItemStack.EMPTY;
    }

    static double clampCoord(double v) {
        if (!Double.isFinite(v)) return 0D;
        return Math.max(-100_000D, Math.min(100_000D, v));
    }

    private static double snap(double v) {
        return Math.round(v * 4.0D) / 4.0D;
    }
}
