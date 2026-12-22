package com.questclusters.editor.client;

import com.questclusters.client.DevSelfTest;
import com.questclusters.data.QuestCluster;
import com.questclusters.data.SafeFiles;
import com.questclusters.data.ScoreEntry;
import com.questclusters.editor.data.ExtrasNbt;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.editor.server.ChapterRefactor;
import com.questclusters.editor.server.DirectoryAndReplaceServer;
import com.questclusters.editor.server.EditorStorage;
import com.questclusters.editor.server.ServerEditor;
import com.questclusters.migration.MigrationRunner;
import com.questclusters.platform.Ftbq;
import com.questclusters.server.BookHealth;
import com.questclusters.server.ClusterStorage;
import com.questclusters.server.ServerClusters;
import com.questclusters.server.ServerScoring;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

/** Dev self-test: nothing of ours is lost when files are damaged, an import fails or an edit is undone. */
final class DataSafetyDevTest {
    private static final long C1 = 0xC1L, C2 = 0xC2L, C3 = 0xC3L, C4 = 0xC4L, D5 = 0xD5L, A20 = 0xA20L, TABLE = 0xF30L, TEMP = 0xFA20L;

    private DataSafetyDevTest() {
    }

    private static <T> T onServer(Supplier<T> task) {
        return Minecraft.getInstance().getSingleplayerServer().submit(task).join();
    }

    private static void onServer(Runnable task) {
        onServer(() -> {
            task.run();
            return null;
        });
    }

    private static void command(String cmd) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        // run by the player, so that the answer is shown in chat
        server.execute(() -> server.getCommands().performPrefixedCommand(player().createCommandSourceStack().withPermission(4), cmd));
    }

    private static ServerPlayer player() {
        return Minecraft.getInstance().getSingleplayerServer().getPlayerList().getPlayer(Minecraft.getInstance().player.getUUID());
    }

    private static Path quests() {
        return ServerQuestFile.INSTANCE.getFolder();
    }

    private static void save() {
        ServerQuestFile.INSTANCE.markDirty();
        ServerQuestFile.INSTANCE.saveNow();
    }

    private static Path chapterFile(long id) {
        return quests().resolve("chapters").resolve(Ftbq.chapterFileName(ServerQuestFile.INSTANCE.getChapter(id)).orElseThrow());
    }

    /** All our data about the book, in an order that does not depend on how it was loaded. */
    private static String ours() {
        CompoundTag all = ExtrasNbt.writeAll(ServerEditor.book());
        TreeSet<String> out = new TreeSet<>();
        for (Tag t : all.getList("chapters", Tag.TAG_COMPOUND)) out.add("chapter " + t);
        for (Tag t : all.getCompound("objects").getList("quests", Tag.TAG_COMPOUND)) out.add("quest " + t);
        ServerEditor.book().excludedImages.forEach(i -> out.add("image " + NodeKeys.hex(i)));
        ServerClusters.store().all().forEach(c -> out.add("cluster " + c));
        ServerScoring.entries().forEach((id, e) -> out.add("score " + NodeKeys.hex(id) + " " + e));
        return String.join("\n", out);
    }

    /** Every file of the book with its content. */
    private static Map<String, String> files() {
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> all = Files.walk(quests())) {
            for (Path p : all.filter(Files::isRegularFile).toList()) {
                out.put(quests().relativize(p).toString(), Arrays.toString(Files.readAllBytes(p)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    private static byte[] bytes(Path p) {
        try {
            return Files.readAllBytes(p);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(Path p, byte[] content) {
        try {
            Files.write(p, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int backups() {
        try (Stream<Path> all = Files.list(MigrationRunner.backupFolder(quests()))) {
            return (int) all.filter(p -> p.toString().endsWith(".zip")).count();
        } catch (IOException e) {
            return 0;
        }
    }

    private static CompoundTag itemReplace(String from, String to) {
        CompoundTag req = new CompoundTag();
        req.putString("mode", "item");
        req.putString("old_item", from);
        req.putString("new_item", to);
        for (String k : List.of("do_tasks", "do_rewards", "do_tables", "do_icons")) req.putBoolean(k, true);
        return req;
    }

    /** What the crate holds: on the server, on the client, in the file. */
    private static String crate(String item) {
        String server = onServer(() -> count(ServerQuestFile.INSTANCE.getRewardTable(TABLE), item));
        String client = count(ClientQuestFile.INSTANCE.getRewardTable(TABLE), item);
        String file = onServer(() -> {
            save();
            return new String(bytes(quests().resolve("reward_tables/qc_test_crate.snbt")), java.nio.charset.StandardCharsets.UTF_8)
                    .contains(item) ? "1" : "0";
        });
        return server + client + file;
    }

    private static String count(dev.ftb.mods.ftbquests.quest.loot.RewardTable table, String item) {
        return "" + table.getWeightedRewards().stream().filter(w -> w.getReward() instanceof dev.ftb.mods.ftbquests.quest.reward.ItemReward r
                && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(r.getItem().getItem()).toString().equals(item)).count();
    }

    static List<IntSupplier> steps() {
        String[] before = new String[1];
        Path[] broken = new Path[3];
        byte[][] content = new byte[3][];
        Object[] snapshot = new Object[1];
        int[] zips = new int[1];
        boolean[] wasEditing = new boolean[1];
        return List.of(
                // ---------------------------------------- two chapter files are damaged, the book is loaded, edited and saved
                () -> {
                    onServer(() -> {
                        save();
                        before[0] = ours();
                        broken[0] = chapterFile(C1);
                        broken[1] = chapterFile(C2);
                        for (int i = 0; i < 2; i++) content[i] = bytes(broken[i]);
                        write(broken[0], Arrays.copyOf(content[0], content[0].length / 2));
                        write(broken[1], new byte[0]);
                    });
                    DevSelfTest.moduleCheck(before[0].contains("decorative_lines") && before[0].contains("hidden_lines")
                            && before[0].contains("cluster ") && before[0].contains("score "), "safety: the test book has data of every kind");
                    DevSelfTest.clearChat();
                    command("ftbquests reload");
                    return 80;
                },
                () -> {
                    String state = onServer(() -> {
                        var file = ServerQuestFile.INSTANCE;
                        if (file.getChapter(C1) != null || file.getChapter(C2) != null || file.getChapter(C4) == null) return "chapters";
                        if (BookHealth.complete() || BookHealth.missingChapters().size() != 2) return "health " + BookHealth.missingChapters();
                        if (ServerClusters.store().get(0xF1L).isPresent()) return "cluster of a missing chapter in use";
                        // edits of what is left, then a save
                        ServerScoring.setEntry(A20, new ScoreEntry(7, "", false));
                        ServerEditor.book().editChapter(C4).background = "minecraft:textures/block/dirt.png";
                        ServerEditor.changed(file);
                        var bad = ServerClusters.applyChecked(file, new QuestCluster(TEMP, C4, "Temp", "", QuestCluster.DEFAULT_COLOR,
                                true, 1, 0, 4, 1, List.of(A20, 0xA21L)));
                        if (bad.isPresent()) return "cluster " + bad.get();
                        save();
                        return "ok";
                    });
                    DevSelfTest.moduleCheck(state.equals("ok"), "safety: book loads without the damaged chapters (" + state + ")");
                    DevSelfTest.moduleCheck(DevSelfTest.chatShown("quest_clusters.files.title"), "safety: the admin is told about the damaged files");
                    String kept = onServer(() -> {
                        if (bytes(broken[1]).length != 0) return "chapter file overwritten";
                        Path ours = ClusterStorage.folder(quests()), editor = EditorStorage.folder(quests());
                        CompoundTag c1 = SafeFiles.read(ours.resolve(NodeKeys.hex(C1) + ".snbt")), c2 = SafeFiles.read(editor.resolve(NodeKeys.hex(C2) + ".snbt"));
                        if (c1 == null || c1.getList("clusters", Tag.TAG_COMPOUND).isEmpty()) return "clusters of C1";
                        if (c2 == null || !c2.contains("decorative_lines") || !c2.contains("quests")) return "editor data of C2";
                        if (SafeFiles.read(ours.resolve(NodeKeys.hex(C4) + ".snbt")) == null) return "new cluster not saved";
                        return "ok";
                    });
                    DevSelfTest.moduleCheck(kept.equals("ok"), "safety: data of the damaged chapters is still saved (" + kept + ")");
                    onServer(() -> {
                        ServerScoring.setEntry(A20, null);
                        ServerEditor.book().editChapter(C4).background = "";
                        ServerEditor.changed(ServerQuestFile.INSTANCE);
                        ServerClusters.dissolve(TEMP);
                        save();
                        for (int i = 0; i < 2; i++) write(broken[i], content[i]); // repaired
                    });
                    command("ftbquests reload");
                    return 80;
                },
                () -> {
                    String after = onServer(DataSafetyDevTest::ours);
                    DevSelfTest.moduleCheck(onServer(BookHealth::complete) && after.equals(before[0]),
                            "safety: everything is back once the chapters are repaired" + diff(before[0], after));
                    DevSelfTest.moduleCheck(com.questclusters.client.ClientClusters.store().get(0xF1L).isPresent()
                            && !ClientEditor.book().chapter(C2).decorativeLines.isEmpty(), "safety: and reached the client");

                    // ------------------------------------ an import that meets a damaged file changes nothing
                    onServer(() -> {
                        save();
                        broken[2] = ClusterStorage.folder(quests()).resolve("scoring.snbt");
                        content[2] = bytes(broken[2]);
                        write(broken[2], Arrays.copyOf(content[2], content[2].length / 2));
                        snapshot[0] = files();
                    });
                    DevSelfTest.clearChat();
                    command("questclusters chapter import cluster_test replace");
                    return 60;
                },
                () -> {
                    DevSelfTest.moduleCheck(DevSelfTest.chatShown("quest_clusters_editor.transfer.unreadable"), "safety: import says that a file cannot be read");
                    DevSelfTest.moduleCheck(onServer(DataSafetyDevTest::files).equals(snapshot[0]), "safety: a refused import leaves every file as it was");
                    onServer(() -> write(broken[2], content[2]));
                    command("ftbquests reload");
                    return 80;
                },
                // ---------------------------------------- item replace in a reward table
                () -> {
                    DevSelfTest.moduleCheck(onServer(DataSafetyDevTest::ours).equals(before[0]), "safety: scores read again after the repair");
                    onServer(() -> {
                        zips[0] = backups();
                        snapshot[0] = files();
                        DirectoryAndReplaceServer.handleBatchReplace(player(), ServerQuestFile.INSTANCE, itemReplace("minecraft:bedrock", "minecraft:nether_star"));
                    });
                    DevSelfTest.moduleCheck(onServer(() -> backups() == zips[0]), "safety: a replace without matches makes no backup");
                    onServer(() -> DirectoryAndReplaceServer.handleBatchReplace(player(), ServerQuestFile.INSTANCE,
                            itemReplace("minecraft:golden_apple", "minecraft:nether_star")));
                    return 30;
                },
                () -> {
                    DevSelfTest.moduleCheck(crate("minecraft:nether_star").equals("111") && crate("minecraft:golden_apple").equals("000"),
                            "safety: item replaced in the reward table on server, client and disk (" + crate("minecraft:nether_star") + ")");
                    //? if neoforge {
                    DevSelfTest.undo();
                    //?} else {
                    /*onServer(() -> DirectoryAndReplaceServer.handleBatchReplace(player(), ServerQuestFile.INSTANCE,
                            itemReplace("minecraft:nether_star", "minecraft:golden_apple")));
                    *///?}
                    return 30;
                },
                () -> {
                    DevSelfTest.moduleCheck(crate("minecraft:golden_apple").equals("111") && crate("minecraft:nether_star").equals("000"),
                            "safety: and back again (" + crate("minecraft:golden_apple") + ")");
                    //? if neoforge {
                    // ------------------------------------ a quest moved to another chapter and back by undo
                    onServer(() -> {
                        CompoundTag req = new CompoundTag();
                        req.putLongArray("ids", new long[]{D5});
                        req.putLong("target_chapter", C3);
                        req.putDouble("anchor_x", 6);
                        req.putDouble("anchor_y", 6);
                        ChapterRefactor.handleCutMove(player(), ServerQuestFile.INSTANCE, req);
                    });
                    //?}
                    return 60;
                },
                () -> {
                    //? if neoforge {
                    DevSelfTest.moduleCheck(onServer(() -> ServerQuestFile.INSTANCE.getQuest(D5).getChapter().id == C3
                            && ServerEditor.book().chapter(C2).decorativeLines.stream().noneMatch(l -> l.contains(NodeKeys.quest(D5)))),
                            "safety: quest moved, its lines cut");
                    DevSelfTest.undo();
                    //?}
                    return 60;
                },
                () -> {
                    //? if neoforge {
                    String after = onServer(DataSafetyDevTest::ours);
                    DevSelfTest.moduleCheck(onServer(() -> ServerQuestFile.INSTANCE.getQuest(D5).getChapter().id == C2) && after.equals(before[0]),
                            "safety: undo brings the quest back with its lines" + diff(before[0], after));
                    // ------------------------------------ a deleted quest and its data, back by undo after the clean-up
                    wasEditing[0] = ClientQuestFile.canClientPlayerEdit();
                    EditorDevTest.editMode(true);
                    Ftbq.delete(List.of(D5));
                    //?}
                    return 60;
                },
                () -> {
                    //? if neoforge {
                    DevSelfTest.moduleCheck(onServer(() -> ServerQuestFile.INSTANCE.getQuest(D5) == null
                            && ServerEditor.book().quest(D5).isEmpty()), "safety: quest deleted with its data");
                    DevSelfTest.undo();
                    //?}
                    return 60;
                },
                () -> {
                    //? if neoforge {
                    String after = onServer(DataSafetyDevTest::ours);
                    DevSelfTest.moduleCheck(onServer(() -> ServerQuestFile.INSTANCE.getQuest(D5) != null) && after.equals(before[0]),
                            "safety: undo brings a deleted quest back with its data" + diff(before[0], after));
                    EditorDevTest.editMode(wasEditing[0]);
                    //?}
                    onServer(DataSafetyDevTest::save);
                    DevSelfTest.moduleCheck(onServer(() -> SafeFiles.unreadable().isEmpty() && SafeFiles.kept().isEmpty()),
                            "safety: no damaged files left over");
                    return 10;
                });
    }

    private static String diff(String a, String b) {
        if (a.equals(b)) return "";
        var left = new TreeSet<>(List.of(a.split("\n")));
        var right = new TreeSet<>(List.of(b.split("\n")));
        var lost = new TreeSet<>(left);
        lost.removeAll(right);
        right.removeAll(left);
        return " (lost " + lost + ", new " + right + ")";
    }
}
