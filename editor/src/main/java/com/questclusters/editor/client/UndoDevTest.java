package com.questclusters.editor.client;

import com.questclusters.client.ClusterClipboard;
import com.questclusters.client.DevSelfTest;
import com.questclusters.data.ClaimLimits;
import com.questclusters.data.QuestCluster;
import com.questclusters.data.ScoreEntry;
import com.questclusters.editor.client.gui.DirectoryOutlinerScreen;
import com.questclusters.editor.client.gui.EditorMenus;
import com.questclusters.editor.client.gui.GlobalReplaceScreen;
import com.questclusters.editor.client.gui.LinePresetsScreen;
import com.questclusters.editor.client.gui.SmartGuidesHud;
import com.questclusters.editor.client.gui.StyleEyedropper;
import com.questclusters.editor.data.CanvasAlign;
import com.questclusters.editor.data.EditorPatch;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.editor.server.ChapterRefactor;
import com.questclusters.editor.server.SelectionServer;
import com.questclusters.editor.server.ServerEditor;
import com.questclusters.mixin.client.QuestScreenAccessor;
import com.questclusters.net.ClusterPayloads;
import com.questclusters.platform.Ftbq;
import com.questclusters.platform.History;
import com.questclusters.platform.Net;
import com.questclusters.server.ServerLimits;
import com.questclusters.server.ServerScoring;
import dev.ftb.mods.ftblibrary.ui.ContextMenuItem;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestObjectBase;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import dev.ftb.mods.ftbquests.quest.TeamData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Dev self-test: whatever an editor does with one action, one undo takes back completely. Also the small promises of
 * menus and screens around it. FTB Quests has no history on 1.20.1: there only edits of our own data are undone here.
 */
final class UndoDevTest {
    private static final long C1 = 0xC1L, C2 = 0xC2L, C3 = 0xC3L, D1 = 0xD1L, D2 = 0xD2L, D4 = 0xD4L, D5 = 0xD5L, D6 = 0xD6L, D8 = 0xD8L,
            A6 = 0xA6L, A7 = 0xA7L, REWARD = 0xB9L;
    //? if neoforge {
    private static final boolean FTB_HISTORY = true;
    //?} else {
    /*private static final boolean FTB_HISTORY = false;
    *///?}
    private static String before = "", clipboard = "";
    private static Map<String, byte[]> files = Map.of();
    /** Ticks a step has waited for what it expects. */
    private static int waited;
    private static final Set<Long> KNOWN = new HashSet<>();

    private UndoDevTest() {
    }

    private static <T> T onServer(Supplier<T> task) {
        return Minecraft.getInstance().getSingleplayerServer().submit(task).join();
    }

    private static ServerQuestFile server() {
        return ServerQuestFile.INSTANCE;
    }

    private static void command(String cmd) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        ServerPlayer p = server.getPlayerList().getPlayer(Minecraft.getInstance().player.getUUID());
        server.execute(() -> server.getCommands().performPrefixedCommand(p.createCommandSourceStack().withPermission(4),
                cmd.replace("@me", p.getGameProfile().getName())));
    }

    // ------------------------------------------------------------------ the book, as text

    private static void line(Set<String> out, String kind, QuestObjectBase o, Object where) {
        CompoundTag t = new CompoundTag();
        Ftbq.write(o, t);
        out.add(kind + " " + NodeKeys.hex(o.id) + " in " + where + " '" + o.getRawTitle() + "' " + t);
    }

    /** Everything in the server's quest book, FTB Quests' part and ours. */
    private static String book() {
        TreeSet<String> out = new TreeSet<>();
        List<String> groups = new ArrayList<>();
        server().getChapterGroups().forEach(g -> groups.add(NodeKeys.hex(g.id) + g.getChapters().stream().map(c -> NodeKeys.hex(c.id)).toList()));
        out.add("order " + groups);
        server().forAllChapters(ch -> {
            line(out, "chapter", ch, ch.getGroup().id);
            ch.getImages().forEach(i -> out.add("image " + NodeKeys.hex(Ftbq.id(i)) + " in " + NodeKeys.hex(ch.id) + " " + i.getX() + " " + i.getY() + " " + Ftbq.clickData(i)
                    + (History.locked(i) ? " locked" : "")));
            ch.getQuestLinks().forEach(l -> line(out, "link", l, NodeKeys.hex(ch.id)));
            for (Quest q : ch.getQuests()) {
                line(out, "quest", q, NodeKeys.hex(ch.id) + " " + q.getRawSubtitle());
                q.getTasks().forEach(t -> line(out, "task", t, NodeKeys.hex(q.id)));
                q.getRewards().forEach(r -> line(out, "reward", r, NodeKeys.hex(q.id)));
            }
        });
        ClaimLimits l = ServerLimits.limits();
        l.questRules().forEach((id, n) -> out.add("limit " + id + " " + n));
        l.batchRules().forEach((id, n) -> out.add("batch " + id + " " + n));
        l.rewardRules().forEach((id, r) -> out.add("reward limit " + id + " " + r));
        l.personalQuests().forEach(id -> out.add("personal " + id));
        return DataSafetyDevTest.ours() + "\n" + String.join("\n", out);
    }

    // ------------------------------------------------------------------ one action, checked and taken back

    /**
     * @param undos   how many undo steps the action may take
     * @param ours    only our own data changes, so that it can be undone on 1.20.1 too
     * @param problem what is wrong after the action; empty if nothing
     */
    private static void action(List<IntSupplier> steps, String name, int undos, boolean ours, Runnable action, Supplier<String> problem) {
        steps.add(() -> {
            before = onServer(UndoDevTest::book);
            KNOWN.clear();
            ClientQuestFile.INSTANCE.forAllQuests(q -> KNOWN.add(q.id));
            DevSelfTest.clearChat();
            var qs = DevSelfTest.questScreen();
            qs.openGui();
            action.run();
            return 5;
        });
        steps.add(() -> {
            String bad = onServer(UndoDevTest::book).equals(before) ? "nothing changed" : problem.get();
            if (waiting(!bad.isEmpty())) return -1;
            DevSelfTest.moduleCheck(bad.isEmpty(), "undo: " + name + (bad.isEmpty() ? "" : " - " + bad));
            if (!FTB_HISTORY && !ours) return 1;
            for (int i = 0; i < undos; i++) DevSelfTest.undo();
            return 5;
        });
        steps.add(() -> {
            if (!FTB_HISTORY && !ours) return 1;
            String after = onServer(UndoDevTest::book);
            if (waiting(!after.equals(before))) return -1;
            DevSelfTest.moduleCheck(after.equals(before), "undo: ... taken back by " + undos + " undo" + DataSafetyDevTest.diff(before, after));
            return 1;
        });
    }

    /** True while a step should wait on: a busy computer may need long for what usually takes a few ticks. */
    private static boolean waiting(boolean notYet) {
        if (notYet && waited++ < 200) return true;
        waited = 0;
        return false;
    }

    private static String unless(boolean ok, Object found) {
        return ok ? "" : String.valueOf(found);
    }

    private static Quest quest(long id) {
        return ClientQuestFile.INSTANCE.getQuest(id);
    }

    private static Tag icon(Quest q) {
        CompoundTag t = new CompoundTag();
        Ftbq.write(q, t);
        return t.get("icon");
    }

    private static Tag appleIcon() {
        CompoundTag apple = new CompoundTag();
        apple.putString("id", "minecraft:apple");
        apple.putInt(icon(quest(D8)) instanceof CompoundTag t && t.contains("Count") ? "Count" : "count", 1);
        return apple;
    }

    private static List<Movable> select(long chapter, long... ids) {
        QuestScreen qs = DevSelfTest.questScreen();
        qs.open(ClientQuestFile.INSTANCE.getChapter(chapter), false);
        List<Movable> sel = ((QuestScreenAccessor) qs).quest_clusters$getSelectedObjects();
        sel.clear();
        for (long id : ids) sel.add(Ftbq.movable(ClientQuestFile.INSTANCE, id));
        return sel;
    }

    private static List<Quest> added() {
        List<Quest> out = new ArrayList<>();
        ClientQuestFile.INSTANCE.forAllQuests(q -> {
            if (!KNOWN.contains(q.id)) out.add(q);
        });
        return out;
    }

    private static List<Long> allQuests() {
        List<Long> out = new ArrayList<>();
        ClientQuestFile.INSTANCE.forAllQuests(q -> out.add(q.id));
        return out;
    }

    private static int chapters() {
        int[] n = {0};
        ClientQuestFile.INSTANCE.forAllChapters(c -> n[0]++);
        return n[0];
    }

    private static List<String> keys(List<ContextMenuItem> menu) {
        List<String> out = new ArrayList<>();
        for (ContextMenuItem i : menu) {
            if (i.getTitle().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t) {
                out.add(t.getKey().replace("quest_clusters_editor.menu.", ""));
            }
        }
        return out;
    }

    private static boolean copyKey() {
        try {
            var m = QuestScreen.class.getDeclaredMethod("copyObjectsToClipboard");
            m.setAccessible(true);
            return (boolean) m.invoke(DevSelfTest.questScreen());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static List<IntSupplier> steps() {
        List<IntSupplier> steps = new ArrayList<>();
        int[] chaptersBefore = new int[1];
        steps.add(() -> {
            EditorDevTest.editMode(true);
            clipboard = Minecraft.getInstance().keyboardHandler.getClipboard();
            if (!FTB_HISTORY) files = onServer(UndoDevTest::readFiles);
            return 30;
        });

        // ---------------------------------------------------------------- moving
        action(steps, "aligning 3 quests", 1, true, () -> {
            select(C2, D4, D6, D8);
            SmartGuidesHud.performAction(DevSelfTest.questScreen(), CanvasAlign.ALIGN_LEFT, false);
        }, () -> unless(quest(D4).getX() == quest(D6).getX() && quest(D6).getX() == quest(D8).getX(), "x " + quest(D4).getX() + ", " + quest(D6).getX()));
        double[] at = new double[2];
        action(steps, "rotating quests and an image", 1, true, () -> {
            select(C2, D4, D6, D8, A7);
            at[0] = quest(D6).getX() - quest(D4).getX();
            CanvasEdit.transform(DevSelfTest.questScreen(), CanvasEdit.ROTATE_CW);
        }, () -> unless(Math.abs(quest(D6).getY() - quest(D4).getY() - at[0]) < 0.01, "y " + (quest(D6).getY() - quest(D4).getY()) + ", not " + at[0]));

        // ---------------------------------------------------------------- copies
        steps.add(() -> {
            select(C1, D1, D2);
            DevSelfTest.moduleCheck(copyKey() && CanvasEdit.hasMultiClipboard(), "undo: a whole cluster copied");
            return 5;
        });
        // the quests, then the cluster around them
        action(steps, "pasting it", 2, false, () -> {
            var c1 = ClientQuestFile.INSTANCE.getChapter(C1);
            ClusterClipboard.onPaste(c1, 30, 30);
            CanvasEdit.paste(c1, 30, 30, true);
        }, () -> {
            Set<Long> copies = new HashSet<>();
            added().forEach(q -> copies.add(q.id));
            var cluster = com.questclusters.client.ClientClusters.store().all().stream()
                    .filter(c -> copies.equals(Set.copyOf(c.members()))).map(QuestCluster::title).findFirst();
            return unless(copies.size() == 2 && cluster.isPresent(), copies.size() + " copies, cluster " + cluster);
        });
        action(steps, "pasting 40 quests and an image at once", 1, false, () -> {
            ListTag objects = new ListTag();
            for (int i = 0; i <= 40; i++) {
                CompoundTag o = new CompoundTag();
                o.putLong("id", i == 40 ? A7 : D4);
                o.putDouble("dx", i % 10);
                o.putDouble("dy", i / 10);
                objects.add(o);
            }
            CompoundTag req = new CompoundTag();
            req.putLong("chapter", C3);
            req.putDouble("x", 20);
            req.putDouble("y", 20);
            req.put("objects", objects);
            EditorActions.send(SelectionServer.ACTION_PASTE, req);
        }, () -> unless(added().size() == 40 && added().stream().allMatch(q -> q.getTasks().size() == 1 && q.getChapter().id == C3)
                && ClientQuestFile.INSTANCE.getChapter(C3).getImages().size() == 1, added().size() + " copies"));

        // ---------------------------------------------------------------- styles, many quests
        action(steps, "painting a style on 3 quests", 1, false, () -> {
            select(C2);
            StyleEyedropper.sampleQuest(quest(D5));
            StyleEyedropper.applyQuestSwatch(List.of(quest(D4), quest(D6), quest(D8)));
        }, () -> unless(onServer(() -> Stream.of(D4, D6, D8).allMatch(id -> ServerEditor.book().quest(id).boxBackground().endsWith("gold_block.png"))),
                "background not set"));
        action(steps, "one edit of all quests", 1, false, () -> {
            CompoundTag set = new CompoundTag();
            set.putString("shape", "hexagon");
            set.putDouble("size", 2.5);
            set.put("icon", appleIcon());
            EditorPatch patch = new EditorPatch();
            EditorActions.editQuestData(allQuests(), set, List.of("hide_dependency_lines"), patch);
        }, () -> {
            long missed = allQuests().stream().filter(id -> !quest(id).getShape().equals("hexagon")).count();
            String pig = onServer(() -> String.valueOf(icon(server().getQuest(D8)))); // its icon had data of its own
            return unless(missed == 0 && pig.contains("apple") && !pig.contains("pig"), missed + " of " + allQuests().size() + " missed, icon " + pig);
        });

        // ---------------------------------------------------------------- chapters
        action(steps, "moving quests to a new chapter", 1, false, () -> {
            chaptersBefore[0] = chapters();
            CompoundTag req = new CompoundTag();
            req.putLongArray("ids", new long[]{D5, A7});
            req.putString("new_chapter_title", "Undo test");
            req.putBoolean("create_links", true);
            EditorActions.send(ChapterRefactor.ACTION_CUT_MOVE, req);
        }, () -> unless(chapters() == chaptersBefore[0] + 1 && quest(D5).getChapter().getRawTitle().equals("Undo test"),
                chapters() + " chapters, quest in " + quest(D5).getChapter().getRawTitle()));
        action(steps, "outliner: new group, order turned around", 1, false, () -> {
            var outliner = new DirectoryOutlinerScreen(DevSelfTest.questScreen());
            outliner.openGui();
            var g = outliner.addPendingGroup("Undo group", false);
            var from = outliner.groups().get(0);
            g.chapters.addAll(from.chapters);
            java.util.Collections.reverse(g.chapters);
            from.chapters.clear();
            outliner.applyToServer();
            DevSelfTest.questScreen().openGui();
        }, () -> {
            var groups = List.copyOf(ClientQuestFile.INSTANCE.getChapterGroups());
            var last = groups.get(groups.size() - 1);
            return unless(last.getRawTitle().equals("Undo group") && last.getChapters().size() >= 2, last.getRawTitle() + " " + last.getChapters().size());
        });
        action(steps, "text replaced in the whole book", 1, false, () -> {
            var rep = new GlobalReplaceScreen(DevSelfTest.questScreen(), false);
            rep.openGui();
            rep.configureTextMode(true, "e", "@", false);
            rep.executeReplace();
            DevSelfTest.questScreen().openGui();
        }, () -> unless(onServer(() -> server().getQuest(D6).getRawTitle()).contains("@"), onServer(() -> server().getQuest(D6).getRawTitle())));

        // ---------------------------------------------------------------- scores and limits
        action(steps, "scores of a selection", 1, true,
                () -> List.of(D4, D5, D6, D8).forEach(id -> Net.sendToServer(new ClusterPayloads.SetScore(id, new ScoreEntry(33, "", false)))),
                () -> unless(onServer(() -> Stream.of(D4, D5, D6, D8).allMatch(id -> ServerScoring.entries().get(id).score() == 33))
                        && com.questclusters.client.ClientScoring.entry(D8).score() == 33, "not set"));
        action(steps, "claim limits of a quest", 1, true, () -> Net.sendToServer(new ClusterPayloads.SetQuestLimit(D4, 3, 0)),
                () -> unless(onServer(() -> ServerLimits.limits().questMax(D4)) == 3, "not set"));
        action(steps, "claim limits of a reward", 1, true, () -> Net.sendToServer(new ClusterPayloads.SetRewardLimit(REWARD, new ClaimLimits.RewardLimit(4, 2))),
                () -> unless(onServer(() -> ServerLimits.limits().reward(REWARD)).equals(new ClaimLimits.RewardLimit(4, 2)), "not set"));
        action(steps, "a quest made personal", 1, true, () -> Net.sendToServer(new ClusterPayloads.SetPersonal(D4, true)),
                () -> unless(onServer(() -> ServerLimits.limits().isPersonal(D4)), "not set"));

        // ---------------------------------------------------------------- nothing to move
        //? if neoforge {
        action(steps, "an image locked in place", 1, false, () -> Ftbq.editImage(Ftbq.image(ClientQuestFile.INSTANCE, A6), t -> t.putBoolean("position_locked", true)), () -> {
            chaptersBefore[0] = chapters();
            onServer(() -> {
                CompoundTag req = new CompoundTag();
                req.putLongArray("ids", new long[]{A6});
                req.putString("new_chapter_title", "Empty");
                ServerPlayer p = Minecraft.getInstance().getSingleplayerServer().getPlayerList().getPlayers().get(0);
                ServerEditor.handleEdit(p, ChapterRefactor.ACTION_CUT_MOVE, req);
                return null;
            });
            int now = onServer(() -> {
                int[] n = {0};
                server().forAllChapters(c -> n[0]++);
                return n[0];
            });
            return unless(now == chaptersBefore[0], "cutting it left an empty chapter");
        });
        steps.add(() -> {
            DevSelfTest.moduleCheck(DevSelfTest.chatShown("quest_clusters_editor.refactor.nothing_moved"), "undo: moving only locked objects says why nothing happens");
            return 1;
        });
        //?}

        // ---------------------------------------------------------------- menus and screens
        steps.add(() -> {
            var qs = DevSelfTest.questScreen();
            select(C2, D5);
            List<ContextMenuItem> one = new ArrayList<>();
            EditorMenus.selectionItems(one, qs);
            DevSelfTest.moduleCheck(keys(one).containsAll(List.of("quest_background", "cut.single", "chain.highlight")), "menus: a selection of one has the entries of the quest " + keys(one));
            select(C2, D5, A7);
            List<ContextMenuItem> several = new ArrayList<>();
            EditorMenus.imageItems(several, qs, Ftbq.image(ClientQuestFile.INSTANCE, A7));
            DevSelfTest.moduleCheck(keys(several).stream().filter(k -> k.equals("move_to_chapter")).count() == 1 && !keys(several).contains("cut.single"),
                    "menus: an image in a selection offers to move it once " + keys(several));
            select(C2);
            StyleEyedropper.sampleQuest(quest(D5));
            StyleEyedropper.setActive(true);
            Minecraft.getInstance().setScreen(null);
            DevSelfTest.moduleCheck(!StyleEyedropper.isActive() && StyleEyedropper.questSwatch() != null, "menus: leaving the quest book ends the style painter, its style is kept");
            StyleEyedropper.clear();
            var rep = new GlobalReplaceScreen(qs, ClientQuestFile.INSTANCE.getChapter(C1));
            rep.openGui();
            DevSelfTest.moduleCheck(rep.scopeChapter() == C1, "menus: replace opened from a chapter is for that chapter");
            new DirectoryOutlinerScreen(qs).openGui();
            return 10;
        });
        steps.add(() -> {
            DevSelfTest.moduleCheck(!DirectoryOutlinerScreen.last.hasUnsavedChanges(), "outliner: nothing changed yet");
            escape();
            DevSelfTest.moduleCheck(!(Minecraft.getInstance().screen instanceof ConfirmScreen), "outliner: closes without a question");
            var outliner = new DirectoryOutlinerScreen(DevSelfTest.questScreen());
            outliner.openGui();
            outliner.addPendingGroup("Lost?", false);
            return 10;
        });
        steps.add(() -> {
            escape();
            DevSelfTest.moduleCheck(Minecraft.getInstance().screen instanceof ConfirmScreen, "outliner: asks before changes are lost (" + screen() + ")");
            var presets = new LinePresetsScreen(DevSelfTest.questScreen());
            presets.openGui();
            presets.add("Lost?", "");
            return 10;
        });
        steps.add(() -> {
            escape();
            DevSelfTest.moduleCheck(Minecraft.getInstance().screen instanceof ConfirmScreen, "line presets: ask too (" + screen() + ")");
            DevSelfTest.questScreen().openGui();
            return 5;
        });

        // ---------------------------------------------------------------- the leaderboard
        int[] total = new int[2];
        steps.add(() -> {
            command("ftbquests change_progress @me complete 00000000000000D6");
            return 40;
        });
        steps.add(() -> {
            if (waiting(!onServer(() -> team().isCompleted(server().getQuest(D6))))) return -1;
            return 25; // so that the standings worked out before are too old
        });
        steps.add(() -> {
            onServer(() -> {
                total[0] = score();
                ServerScoring.setEntry(D6, new ScoreEntry(500, "", false));
                total[1] = score();
                return null;
            });
            DevSelfTest.moduleCheck(total[1] == total[0], "leaderboard: asked for again within a second, it is not worked out again");
            return 40;
        });
        steps.add(() -> {
            int now = onServer(UndoDevTest::score);
            if (waiting(now < total[0] + 400)) return -1;
            DevSelfTest.moduleCheck(now >= total[0] + 400, "leaderboard: then it is up to date (" + total[0] + " -> " + now + ")");
            onServer(() -> {
                ServerScoring.setEntry(D6, null);
                return null;
            });
            Minecraft.getInstance().keyboardHandler.setClipboard(clipboard);
            CanvasEdit.clear();
            if (!FTB_HISTORY) {
                onServer(() -> {
                    writeFiles(files);
                    return null;
                });
                command("ftbquests reload");
            }
            return 80;
        });
        return steps;
    }

    private static TeamData team() {
        return server().getOrCreateTeamData(Minecraft.getInstance().getSingleplayerServer().getPlayerList().getPlayers().get(0));
    }

    private static int score() {
        return ServerScoring.leaderboard(server(), team().getTeamId()).stream().mapToInt(r -> r.score()).sum();
    }

    private static String screen() {
        var s = Minecraft.getInstance().screen;
        return s == null ? "no screen" : s.getClass().getSimpleName();
    }

    private static void escape() {
        Minecraft.getInstance().screen.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0);
    }

    // ------------------------------------------------------------------ 1.20.1: the book put back from its files

    private static Map<String, byte[]> readFiles() {
        server().markDirty();
        server().saveNow();
        Map<String, byte[]> out = new TreeMap<>();
        Path root = server().getFolder();
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.filter(Files::isRegularFile).toList()) out.put(root.relativize(p).toString(), Files.readAllBytes(p));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    private static void writeFiles(Map<String, byte[]> content) {
        server().markDirty();
        server().saveNow();
        Path root = server().getFolder();
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.filter(Files::isRegularFile).toList()) {
                if (!content.containsKey(root.relativize(p).toString())) Files.delete(p);
            }
            for (var e : content.entrySet()) {
                Path p = root.resolve(e.getKey());
                if (!Files.exists(p) || !Arrays.equals(Files.readAllBytes(p), e.getValue())) Files.write(p, e.getValue());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
