package com.questclusters.editor.client;

import com.questclusters.client.DevSelfTest;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.server.ServerClusters;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Dev self-test of chapter export and import: a round trip of the fixture chapter C1 through the commands. */
final class TransferDevTest {
    private static final long C1 = 0xC1L, D0 = 0xD0L, D1 = 0xD1L, D3 = 0xD3L, D9 = 0xD9L;

    private TransferDevTest() {
    }

    private static <T> T onServer(Supplier<T> task) {
        return Minecraft.getInstance().getSingleplayerServer().submit(task).join();
    }

    private static void command(String cmd) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        String name = Minecraft.getInstance().player.getGameProfile().getName();
        server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), cmd.replace("@me", name)));
    }

    private static void delete(long id) {
        //? if neoforge {
        ServerQuestFile.INSTANCE.deleteObjects(List.of(id));
        //?} else {
        /*ServerQuestFile.INSTANCE.deleteObject(id);
        *///?}
    }

    private static List<Chapter> chapters() {
        return ServerQuestFile.INSTANCE.getAllChapters();
    }

    private static Quest questAt(Chapter chapter, Quest like) {
        return chapter.getQuests().stream().filter(q -> q.getX() == like.getX() && q.getY() == like.getY()).findFirst().orElse(null);
    }

    private static long clusters(long chapter) {
        return ServerClusters.store().all().stream().filter(c -> c.chapterId() == chapter).count();
    }

    private static boolean completed(long quest) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        var player = server.getPlayerList().getPlayer(Minecraft.getInstance().player.getUUID());
        var file = ServerQuestFile.INSTANCE;
        return file.getOrCreateTeamData(player).isCompleted(file.getQuest(quest));
    }

    static List<IntSupplier> steps() {
        int[] count = new int[1];
        long[] clusterCount = new long[1];
        String[] title = new String[1];
        return List.of(
                () -> {
                    count[0] = onServer(() -> chapters().size());
                    clusterCount[0] = onServer(() -> clusters(C1));
                    title[0] = onServer(() -> ServerQuestFile.INSTANCE.getQuest(D9).getTitle().getString());
                    command("ftbquests change_progress @me complete 00000000000000D0");
                    command("questclusters chapter export 00000000000000C1");
                    return 40;
                },
                () -> {
                    var zip = onServer(() -> com.questclusters.editor.server.ChapterTransfer.exportFolder(ServerQuestFile.INSTANCE)
                            .resolve("cluster_test.zip"));
                    DevSelfTest.moduleCheck(Files.isRegularFile(zip), "transfer: chapter exported to a package");
                    command("questclusters chapter import cluster_test"); // already there: refused
                    return 40;
                },
                () -> {
                    DevSelfTest.moduleCheck(onServer(() -> chapters().size()) == count[0], "transfer: importing an existing chapter is refused");
                    command("questclusters chapter import cluster_test copy");
                    return 80;
                },
                () -> {
                    String result = onServer(() -> {
                        var file = ServerQuestFile.INSTANCE;
                        if (chapters().size() != count[0] + 1) return "chapters " + chapters().size();
                        Chapter original = file.getChapter(C1);
                        Chapter copy = chapters().stream().filter(c -> c.id != C1
                                && c.getQuests().size() == original.getQuests().size()
                                && questAt(c, file.getQuest(D9)) != null).findFirst().orElse(null);
                        if (copy == null) return "no copy";
                        Quest d0 = questAt(copy, file.getQuest(D0)), d1 = questAt(copy, file.getQuest(D1));
                        Quest d9 = questAt(copy, file.getQuest(D9));
                        if (d0 == null || d1 == null || d0.id == D0) return "quests " + d0 + " " + d1;
                        if (d1.streamDependencies().noneMatch(d -> d.id == d0.id)) return "dependency not rewired";
                        if (!d9.getTitle().getString().equals(title[0])) return "title " + d9.getTitle().getString();
                        if (clusters(copy.id) != clusterCount[0]) return "clusters " + clusters(copy.id) + " of " + clusterCount[0];
                        return "ok " + NodeKeys.hex(copy.id);
                    });
                    DevSelfTest.moduleCheck(result.startsWith("ok"), "transfer: copy has new ids, prerequisites, titles and clusters ("
                            + result + ")");
                    DevSelfTest.moduleCheck(ClientQuestFile.INSTANCE.getAllChapters().size() == count[0] + 1,
                            "transfer: the imported chapter reached the client");
                    // remove the copy again, and a quest of the original that the package brings back
                    onServer(() -> {
                        var file = ServerQuestFile.INSTANCE;
                        Chapter original = file.getChapter(C1);
                        chapters().stream().filter(c -> c.id != C1 && questAt(c, file.getQuest(D9)) != null
                                && c.getQuests().size() == original.getQuests().size()).map(c -> c.id).toList()
                                .forEach(TransferDevTest::delete);
                        delete(D3);
                        file.markDirty();
                        file.saveNow();
                        return null;
                    });
                    return 20;
                },
                () -> {
                    DevSelfTest.moduleCheck(onServer(() -> ServerQuestFile.INSTANCE.getQuest(D3) == null), "transfer: quest removed before replace");
                    command("questclusters chapter import cluster_test replace");
                    return 80;
                },
                () -> {
                    String result = onServer(() -> {
                        var file = ServerQuestFile.INSTANCE;
                        if (chapters().size() != count[0]) return "chapters " + chapters().size() + " of " + count[0];
                        if (file.getChapter(C1) == null || file.getQuest(D3) == null) return "chapter or quest missing";
                        if (!file.getQuest(D9).getTitle().getString().equals(title[0])) return "title";
                        if (clusters(C1) != clusterCount[0]) return "clusters " + clusters(C1) + " of " + clusterCount[0];
                        if (!completed(D0)) return "progress lost";
                        return "ok";
                    });
                    DevSelfTest.moduleCheck(result.equals("ok"), "transfer: replace restores the chapter and keeps progress (" + result + ")");
                    command("ftbquests change_progress @me reset 00000000000000D0");
                    return 20;
                },
                () -> {
                    // the usual case: a book that does not have the chapter at all
                    onServer(() -> {
                        delete(C1);
                        ServerQuestFile.INSTANCE.markDirty();
                        ServerQuestFile.INSTANCE.saveNow();
                        return null;
                    });
                    return 40;
                },
                () -> {
                    DevSelfTest.moduleCheck(onServer(() -> ServerQuestFile.INSTANCE.getChapter(C1) == null
                            && ServerQuestFile.INSTANCE.getQuest(D9) == null), "transfer: chapter removed from the book");
                    command("questclusters chapter import cluster_test");
                    return 80;
                },
                () -> {
                    String result = onServer(() -> {
                        var file = ServerQuestFile.INSTANCE;
                        if (chapters().size() != count[0]) return "chapters " + chapters().size() + " of " + count[0];
                        if (file.getChapter(C1) == null || file.getQuest(D9) == null) return "chapter or quest missing";
                        if (!file.getQuest(D9).getTitle().getString().equals(title[0])) return "title " + file.getQuest(D9).getTitle().getString();
                        if (clusters(C1) != clusterCount[0]) return "clusters " + clusters(C1) + " of " + clusterCount[0];
                        return "ok";
                    });
                    DevSelfTest.moduleCheck(result.equals("ok"), "transfer: import into a book without the chapter (" + result + ")");
                    return 20;
                });
    }
}
