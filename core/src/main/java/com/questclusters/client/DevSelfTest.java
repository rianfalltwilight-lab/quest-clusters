package com.questclusters.client;

import com.questclusters.platform.Ftbq;
import com.questclusters.platform.Net;
import com.questclusters.QuestClusters;
import com.questclusters.client.gui.ClusterBoxWidget;
import com.questclusters.client.gui.ClusterEditor;
import com.questclusters.client.gui.ClusterFrameWidget;
import com.questclusters.data.QuestCluster;
import com.questclusters.net.ClusterPayloads;
import dev.ftb.mods.ftblibrary.ui.ContextMenuItem;
import dev.ftb.mods.ftblibrary.ui.Widget;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestButton;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
//? if neoforge {
import net.neoforged.neoforge.client.event.ClientTickEvent;
//?}

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;

/**
 * Development-only scripted check of the quest screen integration. Does nothing unless the JVM is started with
 * {@code -Dquest_clusters.devtest=<chapter hex id>} (see the {@code runClientDevtest} Gradle run). Expects the
 * devtest fixture: chapter C1 with quests D0..D3 and cluster F1 = {D1, D2}.
 * Writes screenshots to {@code screenshots/qc_*.png}, results to the log with prefix {@code [devtest]}, then quits.
 * Mouse input is fed through the screen's own click handlers, so no real cursor is needed.
 */
@EventBusSubscriber(modid = QuestClusters.MOD_ID, value = Dist.CLIENT)
public final class DevSelfTest {
    /** Running on Minecraft 1.20.1 (Forge). */
    //? if neoforge {
    public static final boolean LEGACY = false;
    //?} else {
    /*public static final boolean LEGACY = true;
    *///?}

    private static final String PROP = System.getProperty("quest_clusters.devtest");
    private static final long IMAGE_A3 = 0xA3L;
    /** System chat messages seen by this client (for the migration notice check). */
    private static final List<net.minecraft.network.chat.Component> SYSTEM_CHAT = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final long CLUSTER = 0xF1L, D0 = 0xD0L, D1 = 0xD1L, D3 = 0xD3L;

    private static final List<IntSupplier> STEPS = new ArrayList<>();
    private static final List<IntSupplier> MODULE_STEPS = new ArrayList<>();
    private static boolean moduleStepsAdded;

    /**
     * Other modules add their checks here during mod construction; they run after core's own steps.
     * A step returns the ticks to wait before the next one, or -1 to be called again next tick.
     */
    public static void addModuleSteps(List<IntSupplier> steps) {
        MODULE_STEPS.addAll(steps);
    }

    /** For module steps: record a check result in the same report. */
    public static void moduleCheck(boolean ok, String what) {
        check(ok, what);
    }

    /** For module steps: was a system message with this translation key shown since {@link #clearChat}? */
    public static boolean chatShown(String key) {
        return SYSTEM_CHAT.stream().flatMap(c -> java.util.stream.Stream.concat(java.util.stream.Stream.of(c), c.getSiblings().stream()))
                .anyMatch(c -> c.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t && t.getKey().equals(key));
    }

    public static void clearChat() {
        SYSTEM_CHAT.clear();
    }

    /** For module steps: the quest screen the self-test is using. */
    public static QuestScreen questScreen() {
        return screen;
    }

    public static boolean active() {
        return PROP != null;
    }
    private static int step = -1;
    private static int wait = 0;
    private static int failures = 0;
    private static QuestScreen screen;
    private static double[] before;
    private static double[] anchorBefore;
    private static int[] dragFrom;
    private static int waitedForSettlement;
    private static int pacingTicks;
    private static int limitBase, limitXp;
    private static boolean[] personalResult = new boolean[0];
    private static boolean personalSaved;
    private static int[] limitResult = new int[0];
    private static int batchBase, batchXp;
    private static int[] batchResult = new int[0];

    private DevSelfTest() {
    }

    static {
        // ---------------------------------------------------------------- player view
        STEPS.add(() -> ready() ? 40 : -1);
        STEPS.add(() -> {
            // somebody using the computer meanwhile must not pause the game
            Minecraft.getInstance().options.pauseOnLostFocus = false;
            // long run: keep the test player safe from mobs and hunger
            var srv = Minecraft.getInstance().getSingleplayerServer();
            var me = Minecraft.getInstance().player.getUUID();
            log("player health " + Minecraft.getInstance().player.getHealth() + " at " + Minecraft.getInstance().player.blockPosition());
            srv.execute(() -> {
                srv.setDifficulty(net.minecraft.world.Difficulty.PEACEFUL, true);
                var sp = srv.getPlayerList().getPlayer(me);
                if (sp != null) {
                    sp.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                    sp.setHealth(sp.getMaxHealth());
                    // progress lives in the world save and survives runs: start every run from a clean chapter
                    srv.getCommands().performPrefixedCommand(srv.createCommandSourceStack().withSuppressedOutput(),
                            "ftbquests change_progress " + sp.getGameProfile().getName() + " reset " + PROP);
                    // so is edit mode (and a crashed run may leave it on): the steps below expect it off
                    Ftbq.setEditMode(ServerQuestFile.INSTANCE, sp, false);
                }
            });
            Chapter ch = ClientQuestFile.INSTANCE.getChapter(QuestCluster.idFromString(PROP));
            check(ch != null, "chapter exists on client");
            // phase C: migration pipeline ran once on load, with a backup first
            var mig = com.questclusters.server.ServerClusters.lastMigration;
            check(mig != null && mig.applied().contains(com.questclusters.migration.DevProbeMigration.ID),
                    "migration ran on first load: " + (mig == null ? null : mig.applied()));
            check(com.questclusters.migration.DevProbeMigration.linesSeen == 3, "migration read the raw chapter keys ("
                    + com.questclusters.migration.DevProbeMigration.linesSeen + " lines)");
            check(mig != null && mig.backup() != null && java.nio.file.Files.exists(mig.backup()), "backup zip made before migrating: "
                    + (mig == null ? null : mig.backup()));
            // the admin (singleplayer owner) is told in chat, once; the stored notice is then gone
            check(chatShown("quest_clusters.migrate.notice.title"), "migration notice shown in chat on login");
            var folder = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE.getFolder();
            check(!java.nio.file.Files.exists(folder.resolve("quest_clusters").resolve("migration_notice.snbt")),
                    "migration notice cleared after it was shown");
            check(cluster() != null, "cluster synced to client on login");
            screen = ClientQuestFile.openGui();
            screen.open(ch, false);
            ClusterViewState.setExpanded(cluster(), true);
            return 30;
        });
        STEPS.add(() -> {
            report("expanded(default)", false);
            shot("qc_1_default");
            ClusterViewState.setExpanded(cluster(), false);
            screen.questPanel.scrollTo(cluster().x() + 2.5, cluster().y() - 1.5); // keep the box away from the cursor
            return 20;
        });
        STEPS.add(() -> {
            report("collapsed", true);
            for (long m : cluster().members()) {
                check(ClusterViewState.isHidden(m), "member " + QuestCluster.idToString(m) + " hidden when collapsed");
            }
            shot("qc_2_collapsed");
            return 5;
        });
        STEPS.add(() -> {
            check(lines().lastDrawn == 2, "collapsed: 2 merged lines drawn (" + lines().lastDrawn + ")");
            if (!net.neoforged.fml.ModList.get().isLoaded("quest_enhance")) {
                return 0;
            }
            qeHide(D3, 0xD2L, true); // Quest Enhance: hide the real line D3 -> D2 (D2 is inside the collapsed cluster)
            return 25;
        });
        STEPS.add(() -> {
            if (net.neoforged.fml.ModList.get().isLoaded("quest_enhance")) {
                check(lines().lastDrawn == 1, "QE hidden line hides the merged line for players (" + lines().lastDrawn + " drawn)");
            }
            return 0;
        });
        STEPS.add(() -> {
            screen.open((Quest) ClientQuestFile.INSTANCE.getBase(D1), true);
            check(ClusterViewState.isExpanded(cluster()), "open(quest) expands its cluster");
            screen.closeQuest();
            return 20;
        });
        STEPS.add(() -> {
            report("expanded", false);
            shot("qc_3_expanded");
            return 5;
        });

        // ---------------------------------------------------------------- editor
        STEPS.add(() -> {
            Net.sendToServer(new ClusterPayloads.Create(chapterId(), "NoPerm", List.of(D0)));
            return 20;
        });
        STEPS.add(() -> {
            check(ClientClusters.store().size() == 1, "server rejects edits outside edit mode");
            var server = Minecraft.getInstance().getSingleplayerServer();
            var uuid = Minecraft.getInstance().player.getUUID();
            server.execute(() -> {
                ServerPlayer sp = server.getPlayerList().getPlayer(uuid);
                server.getPlayerList().op(sp.getGameProfile());
                Ftbq.setEditMode(ServerQuestFile.INSTANCE, sp, true);
            });
            return 40;
        });
        STEPS.add(() -> {
            check(ClientQuestFile.INSTANCE.canEdit(), "edit mode on");
            screen = ClientQuestFile.openGui();
            screen.open(ClientQuestFile.INSTANCE.getChapter(chapterId()), false);
            ClusterViewState.setExpanded(cluster(), false);
            screen.questPanel.scrollTo(cluster().x(), cluster().y() - 2);
            return 20;
        });
        STEPS.add(() -> {
            if (net.neoforged.fml.ModList.get().isLoaded("quest_enhance")) {
                check(lines().lastDrawnHidden == 1, "QE hidden line shown in QE's edit colour in edit mode");
                qeHide(D3, 0xD2L, false);
            }
            return 0;
        });
        STEPS.add(() -> {
            int[] p = centre(box());
            click(p[0], p[1], 0);
            return 10;
        });
        STEPS.add(() -> {
            check(ClusterViewState.isExpanded(cluster()), "left click on box expands (edit mode)");
            return 10;
        });
        STEPS.add(() -> {
            ClusterFrameWidget f = frame();
            int[] p = {(int) (screenX(f) + f.width / 2), (int) (screenY(f) + 3)};
            click(p[0], p[1], 0);
            return 10;
        });
        STEPS.add(() -> {
            check(!ClusterViewState.isExpanded(cluster()), "left click on frame title strip collapses");
            before = new double[]{cluster().x(), cluster().y(), ClientQuestFile.INSTANCE.getQuest(D1).getX()};
            anchorBefore = anchorInside() == null ? null : new double[]{anchorInside().getX(), anchorInside().getY()};
            int[] p = centre(box());
            double cell = screen.getQuestButtonSize() + screen.getQuestButtonSpacing();
            press(p[0], p[1], 0);
            release(p[0] + 2 * cell, p[1] + cell, 0);
            return 30;
        });
        STEPS.add(() -> {
            QuestCluster c = cluster();
            check(Math.abs(c.x() - (before[0] + 2)) < 1e-6 && Math.abs(c.y() - (before[1] + 1)) < 1e-6,
                    "drag moves the box by (2,1): now " + c.x() + "," + c.y());
            double qx = ClientQuestFile.INSTANCE.getQuest(D1).getX();
            check(Math.abs(qx - (before[2] + 2)) < 1e-6, "drag moves member quests too: D1.x " + before[2] + " -> " + qx);
            checkMoveSynced("drag", 2, 1);
            undo();
            return 20;
        });
        STEPS.add(() -> {
            check(Math.abs(cluster().x() - before[0]) < 1e-6 && Math.abs(ClientQuestFile.INSTANCE.getQuest(D1).getX() - before[2]) < 1e-6,
                    "one undo puts box and members back (box " + cluster().x() + ", D1 " + ClientQuestFile.INSTANCE.getQuest(D1).getX() + ")");
            checkMoveSynced("undo", 0, 0);
            redo();
            return 20;
        });
        STEPS.add(() -> {
            check(Math.abs(cluster().x() - (before[0] + 2)) < 1e-6 && Math.abs(ClientQuestFile.INSTANCE.getQuest(D1).getX() - (before[2] + 2)) < 1e-6,
                    "redo moves them again");
            checkMoveSynced("redo", 2, 1);
            // ---- the same drag through Minecraft's real mouse handler (hover, press, move over frames, release)
            before = new double[]{cluster().x(), cluster().y(), ClientQuestFile.INSTANCE.getQuest(D1).getX()};
            int[] p = centre(box());
            realMove(p[0], p[1]);
            dragFrom = p;
            return 3;
        });
        // FTB widgets read the mouse position when they draw: the press must not see the previous position
        STEPS.add(waitFrames(2));
        STEPS.add(() -> {
            realButton(0, true);
            return 3;
        });
        STEPS.add(waitFrames(2));
        for (int i = 1; i <= 5; i++) {
            final int k = i;
            STEPS.add(() -> {
                double cell = screen.getQuestButtonSize() + screen.getQuestButtonSpacing();
                realMove(dragFrom[0] + 2 * cell * k / 5D, dragFrom[1] + cell * k / 5D);
                return 2;
            });
            STEPS.add(waitFrames(2));
        }
        STEPS.add(() -> {
            realButton(0, false);
            return 30;
        });
        STEPS.add(() -> {
            QuestCluster c = cluster();
            check(Math.abs(c.x() - (before[0] + 2)) < 1e-6 && Math.abs(c.y() - (before[1] + 1)) < 1e-6,
                    "real mouse drag moves the box by (2,1): " + before[0] + "," + before[1] + " -> " + c.x() + "," + c.y());
            check(Math.abs(ClientQuestFile.INSTANCE.getQuest(D1).getX() - (before[2] + 2)) < 1e-6, "real mouse drag moves members");
            undo();
            return 20;
        });
        STEPS.add(() -> {
            int[] p = centre(box());
            click(p[0], p[1], 1); // right click: cluster menu
            return 15;
        });
        STEPS.add(() -> {
            shot("qc_4_menu");
            screen.closeContextMenu();
            List<ContextMenuItem> menu = ClusterEditor.clusterMenu(screen, cluster());
            check(menu.size() >= 8, "cluster menu has " + menu.size() + " entries");
            List<ContextMenuItem> objMenu = new ArrayList<>();
            ClusterEditor.addObjectMenuItems(objMenu, screen, ClientQuestFile.INSTANCE.getQuest(D0));
            check(objMenu.size() >= 2, "quest menu gets cluster entries (" + objMenu.size() + ")");
            Net.sendToServer(new ClusterPayloads.Create(chapterId(), "Second", List.of(D0)));
            return 20;
        });
        STEPS.add(() -> {
            // real right click on quest D0: goes through FTB Quests' (or another addon's) own menu building
            for (Widget w : screen.questPanel.getWidgets()) {
                if (w instanceof QuestButton qb && qb.moveAndDeleteFocus().getMovableID() == D0 && !(w instanceof dev.ftb.mods.ftbquests.client.gui.quests.QuestLinkButton)) {
                    int[] p = centre(w);
                    click(p[0], p[1], 1);
                }
            }
            return 10;
        });
        STEPS.add(() -> {
            List<String> titles = new ArrayList<>();
            screen.getContextMenu().ifPresent(m -> m.getWidgets().forEach(w -> titles.add(w.getTitle().getString())));
            log("quest menu: " + titles);
            var owner = ClientClusters.store().clusterOfMember(D0);
            String want = owner.isPresent()
                    ? net.minecraft.network.chat.Component.translatable("quest_clusters.menu.remove_from", owner.get().title()).getString()
                    : net.minecraft.network.chat.Component.translatable("quest_clusters.menu.create").getString();
            check(titles.contains(want), "real right-click quest menu contains '" + want + "'");
            shot("qc_7_quest_menu");
            return 5;
        });
        STEPS.add(() -> {
            screen.closeContextMenu();
            return 5;
        });
        STEPS.add(() -> {
            QuestCluster second = ClientClusters.store().clusterOfMember(D0).orElse(null);
            check(second != null && second.title().equals("Second"), "create cluster in edit mode");
            if (second != null) {
                Net.sendToServer(new ClusterPayloads.Update(second.withMembers(List.of(D0, D3))));
            }
            return 20;
        });
        STEPS.add(() -> {
            QuestCluster second = ClientClusters.store().clusterOfMember(D3).orElse(null);
            check(second != null && second.members().size() == 2, "add member via update");
            Net.sendToServer(new ClusterPayloads.Update(cluster().withMembers(List.of(D1, D0))));
            return 20;
        });
        STEPS.add(() -> {
            check(!cluster().members().contains(D0), "member already in another cluster is rejected");
            QuestCluster second = ClientClusters.store().clusterOfMember(D3).orElseThrow();
            Net.sendToServer(new ClusterPayloads.Dissolve(second.id()));
            ClusterViewState.setExpanded(cluster(), true);
            return 20;
        });
        STEPS.add(() -> {
            check(ClientClusters.store().clusterOfMember(D3).isEmpty() && ClientQuestFile.INSTANCE.getQuest(D3) != null,
                    "dissolve removes cluster and keeps quests");
            screen.questPanel.scrollTo(cluster().x(), cluster().y());
            return 20;
        });
        STEPS.add(() -> {
            shot("qc_5_edit_expanded");
            return 5;
        });
        STEPS.add(() -> {
            if (!net.neoforged.fml.ModList.get().isLoaded("quest_enhance")) {
                log("skip copy/paste check (needs Quest Enhance for multi-copy)");
                return 0;
            }
            var acc = (com.questclusters.mixin.client.QuestScreenAccessor) screen;
            acc.quest_clusters$getSelectedObjects().clear();
            for (long m : cluster().members()) acc.quest_clusters$getSelectedObjects().add(com.questclusters.platform.Ftbq.movable(ClientQuestFile.INSTANCE, m));
            acc.quest_clusters$invokeCopy();
            return 5;
        });
        STEPS.add(() -> {
            if (!net.neoforged.fml.ModList.get().isLoaded("quest_enhance")) return 0;
            var acc = (com.questclusters.mixin.client.QuestScreenAccessor) screen;
            acc.quest_clusters$getSelectedObjects().clear();
            // paste 4 cells below the cluster (FTB Quests pastes at the canvas position under the mouse)
            var panelAcc = (com.questclusters.mixin.client.QuestPanelAccessor) screen.questPanel;
            panelAcc.quest_clusters$setQuestX(-3);
            panelAcc.quest_clusters$setQuestY(5);
            //? if neoforge {
            acc.quest_clusters$invokePaste(false, ClientQuestFile.INSTANCE.getChapter(chapterId()));
            //?} else {
            /*acc.quest_clusters$invokePaste(false);
            *///?}
            return 40;
        });
        STEPS.add(() -> {
            if (!net.neoforged.fml.ModList.get().isLoaded("quest_enhance")) return 0;
            var pasted = ClientClusters.store().byChapter(chapterId()).stream().filter(c -> c.id() != CLUSTER).toList();
            check(pasted.size() == 1 && pasted.get(0).members().size() == 2
                            && pasted.get(0).members().stream().noneMatch(cluster().members()::contains),
                    "copy/paste with Quest Enhance rebuilds the cluster around the copies (" + pasted + ")");
            return 0;
        });
        STEPS.add(() -> {
            var server = Minecraft.getInstance().getSingleplayerServer();
            server.execute(() -> {
                for (QuestCluster c : com.questclusters.api.QuestClustersAPI.inChapter(QuestCluster.idToString(chapterId()))) {
                    if (c.id() != CLUSTER) com.questclusters.api.QuestClustersAPI.dissolve(c.id());
                }
                com.questclusters.api.QuestClustersAPI.create(QuestCluster.idToString(chapterId()), "{quest_clusters.default_title}",
                        List.of(QuestCluster.idToString(D0)));
            });
            return 20;
        });
        STEPS.add(() -> {
            QuestCluster api = ClientClusters.store().clusterOfMember(D0).orElse(null);
            check(api != null, "API create on the server syncs to the client");
            if (api != null) {
                String shown = com.questclusters.client.gui.ClusterText.title(api).getString();
                check(shown.equals(net.minecraft.network.chat.Component.translatable("quest_clusters.default_title").getString()),
                        "{key} title is translated: " + shown);
            }
            return 0;
        });
        // ---------------------------------------------------------------- cluster gameplay
        STEPS.add(() -> {
            Quest milestone = ClientQuestFile.INSTANCE.getQuest(0xD9L);
            check(milestone != null && !milestone.getTasks().isEmpty()
                    && milestone.getTasks().iterator().next() instanceof com.questclusters.task.ClusterTask, "milestone quest has a cluster task");
            if (milestone != null && !milestone.getTasks().isEmpty()) {
                var task = milestone.getTasks().iterator().next();
                check(task.getMaxProgress() == cluster().members().size(), "cluster task counts the member quests (" + task.getMaxProgress() + ")");
                log("task title: " + task.getTitle().getString());
            }
            // whole-cluster prerequisite: D3 for every member. D3 depends on D2, so D2 must refuse (loop), D1 accepts.
            int changed = ClusterEditor.editMemberDependencies(screen, cluster(), List.of(ClientQuestFile.INSTANCE.getQuest(D3)), true);
            check(changed == 1, "batch prerequisite added to 1 member, loop rejected for the other (" + changed + ")");
            return 20;
        });
        STEPS.add(() -> {
            check(ClientQuestFile.INSTANCE.getQuest(D1).hasDependency(ClientQuestFile.INSTANCE.getQuest(D3)), "D1 now depends on D3 (synced from server)");
            check(!ClientQuestFile.INSTANCE.getQuest(0xD2L).hasDependency(ClientQuestFile.INSTANCE.getQuest(D3)), "D2 does not (would loop)");
            ClusterEditor.editMemberDependencies(screen, cluster(), List.of(ClientQuestFile.INSTANCE.getQuest(D3)), false);
            return 20;
        });
        STEPS.add(() -> {
            check(!ClientQuestFile.INSTANCE.getQuest(D1).hasDependency(ClientQuestFile.INSTANCE.getQuest(D3)), "batch prerequisite removed again");
            var server = Minecraft.getInstance().getSingleplayerServer();
            String name = Minecraft.getInstance().player.getGameProfile().getName();
            server.execute(() -> {
                for (String q : new String[]{"00000000000000D0", "00000000000000D1", "00000000000000D2"}) {
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                            "ftbquests change_progress " + name + " complete " + q);
                }
            });
            return 80; // the task re-checks every 20 ticks
        });
        STEPS.add(() -> {
            var td = ClientQuestFile.INSTANCE.selfTeamData;
            Quest milestone = ClientQuestFile.INSTANCE.getQuest(0xD9L);
            check(td.isCompleted(ClientQuestFile.INSTANCE.getQuest(D1)) && td.isCompleted(ClientQuestFile.INSTANCE.getQuest(0xD2L)), "members completed");
            check(milestone != null && td.isCompleted(milestone), "milestone completes when the whole cluster is done");
            check(milestone != null && td.hasUnclaimedRewards(Minecraft.getInstance().player.getUUID(), milestone), "milestone reward is claimable");
            return 5;
        });
        // ---------------------------------------------------------------- repeat and claim limits
        // quest DA repeats; reward BA (1 xp) may be claimed twice per team, BB (10 xp) once per player; the quest may run 3 rounds
        STEPS.add(() -> {
            var server = Minecraft.getInstance().getSingleplayerServer();
            String name = Minecraft.getInstance().player.getGameProfile().getName();
            Net.sendToServer(new ClusterPayloads.SetRewardLimit(0xBAL, new com.questclusters.data.ClaimLimits.RewardLimit(2, 0)));
            Net.sendToServer(new ClusterPayloads.SetRewardLimit(0xBBL, new com.questclusters.data.ClaimLimits.RewardLimit(0, 1)));
            server.execute(() -> {
                var src = server.createCommandSourceStack().withSuppressedOutput();
                server.getCommands().performPrefixedCommand(src, "questclusters limits reset " + name);
                server.getCommands().performPrefixedCommand(src, "ftbquests change_progress " + name + " reset 00000000000000DA");
            });
            return 10;
        });
        STEPS.add(() -> {
            var server = Minecraft.getInstance().getSingleplayerServer();
            server.execute(() -> {
                var sp = server.getPlayerList().getPlayers().get(0);
                var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
                var quest = file.getQuest(0xDAL);
                limitBase = file.getOrCreateTeamData(sp).getCompletionCount(quest);
                limitXp = sp.totalExperience;
            });
            return 5;
        });
        STEPS.add(() -> {
            Net.sendToServer(new ClusterPayloads.SetQuestLimit(0xDAL, limitBase + 3, 0));
            return 10;
        });
        for (int round = 1; round <= 4; round++) {
            int r = round;
            STEPS.add(() -> {
                var server = Minecraft.getInstance().getSingleplayerServer();
                String name = Minecraft.getInstance().player.getGameProfile().getName();
                server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                        "ftbquests change_progress " + name + " complete 00000000000000DA"));
                return 5;
            });
            STEPS.add(() -> {
                var server = Minecraft.getInstance().getSingleplayerServer();
                server.execute(() -> {
                    var sp = server.getPlayerList().getPlayers().get(0);
                    var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
                    var td = file.getOrCreateTeamData(sp);
                    var quest = file.getQuest(0xDAL);
                    for (var reward : quest.getRewards()) td.claimReward(sp, reward, true);
                    var limits = com.questclusters.server.ServerLimits.limits();
                    limitResult = new int[]{limits.teamClaims(td.getTeamId(), 0xBAL), limits.playerClaims(sp.getUUID(), 0xBBL),
                            td.getCompletionCount(quest) - limitBase, td.isCompleted(quest) ? 1 : 0, sp.totalExperience - limitXp};
                });
                return 10;
            });
            STEPS.add(() -> {
                int[] x = limitResult;
                // rounds 1, 2 reset; round 3 is the last (stays completed); round 4 changes nothing
                int[][] want = {{1, 1, 1, 0, 11}, {2, 1, 2, 0, 12}, {2, 1, 2, 1, 12}, {2, 1, 2, 1, 12}};
                check(java.util.Arrays.equals(x, want[r - 1]), "limits round " + r + ": team BA, player BB, rounds done, completed, xp gained = "
                        + java.util.Arrays.toString(x) + " (want " + java.util.Arrays.toString(want[r - 1]) + ")");
                return 0;
            });
        }
        STEPS.add(() -> {
            List<net.minecraft.network.chat.Component> tips = new ArrayList<>();
            com.questclusters.client.ClientLimits.rewardTooltip(0xBAL, tips);
            com.questclusters.client.ClientLimits.questTooltip(ClientQuestFile.INSTANCE.getQuest(0xDAL), tips);
            String all = tips.stream().map(net.minecraft.network.chat.Component::getString).toList().toString();
            String wantComp = (limitBase + 3) + " / " + (limitBase + 3);
            check(com.questclusters.client.ClientLimits.usedUp(0xBAL) && all.contains("2 / 2") && all.contains(wantComp),
                    "limits synced to the client: used up, 2 / 2 claims, " + wantComp + " completions " + all);
            check(ClientQuestFile.INSTANCE.selfTeamData.isCompleted(ClientQuestFile.INSTANCE.getQuest(0xDAL)),
                    "client keeps the last round completed too");
            // leave the book as it was
            Net.sendToServer(new ClusterPayloads.SetRewardLimit(0xBAL, com.questclusters.data.ClaimLimits.RewardLimit.NONE));
            Net.sendToServer(new ClusterPayloads.SetRewardLimit(0xBBL, com.questclusters.data.ClaimLimits.RewardLimit.NONE));
            Net.sendToServer(new ClusterPayloads.SetQuestLimit(0xDAL, 0, 0));
            return 5;
        });
        // ---------------------------------------------------------------- batch submit
        // quest DC repeats, takes 3 dirt and gives 2 xp; batch submit allows 5 rounds per click, the quest 4 rounds in all
        STEPS.add(() -> {
            var server = Minecraft.getInstance().getSingleplayerServer();
            String name = Minecraft.getInstance().player.getGameProfile().getName();
            server.execute(() -> {
                var src = server.createCommandSourceStack().withSuppressedOutput();
                server.getCommands().performPrefixedCommand(src, "ftbquests change_progress " + name + " reset 00000000000000DC");
                server.getCommands().performPrefixedCommand(src, "clear " + name + " minecraft:dirt");
                var sp = server.getPlayerList().getPlayers().get(0);
                var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
                batchBase = file.getOrCreateTeamData(sp).getCompletionCount(file.getQuest(0xDCL));
                batchXp = sp.totalExperience;
            });
            return 10;
        });
        STEPS.add(() -> {
            Net.sendToServer(new ClusterPayloads.SetQuestLimit(0xDCL, batchBase + 4, 5));
            var server = Minecraft.getInstance().getSingleplayerServer();
            String name = Minecraft.getInstance().player.getGameProfile().getName();
            server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                    "give " + name + " minecraft:dirt 7"));
            return 20;
        });
        STEPS.add(() -> {
            var file = ClientQuestFile.INSTANCE;
            check(com.questclusters.server.ServerBatch.eligible(file.getQuest(0xDCL)) && !com.questclusters.server.ServerBatch.eligible(file.getQuest(0xDAL)),
                    "batch submit only for repeatable quests whose tasks all take items");
            int rounds = com.questclusters.client.ClientLimits.batchRounds(file.getQuest(0xDCL));
            check(rounds == 2, "client: 7 dirt are enough for 2 rounds (" + rounds + ")");
            List<net.minecraft.network.chat.Component> tips = new ArrayList<>();
            com.questclusters.client.ClientLimits.batchTooltip(file.getQuest(0xDCL), tips);
            check(tips.size() == 1 && tips.get(0).getString().contains("2"), "batch submit tooltip " + tips);
            Net.sendToServer(new ClusterPayloads.BatchSubmit(0xDCL));
            return 10;
        });
        for (int pass = 1; pass <= 2; pass++) {
            int n = pass;
            STEPS.add(() -> {
                var server = Minecraft.getInstance().getSingleplayerServer();
                server.execute(() -> {
                    var sp = server.getPlayerList().getPlayers().get(0);
                    var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
                    var td = file.getOrCreateTeamData(sp);
                    var quest = file.getQuest(0xDCL);
                    batchResult = new int[]{td.getCompletionCount(quest) - batchBase, td.isCompleted(quest) ? 1 : 0,
                            sp.getInventory().countItem(net.minecraft.world.item.Items.DIRT), sp.totalExperience - batchXp};
                });
                return 5;
            });
            STEPS.add(() -> {
                // pass 1: two whole rounds, 1 dirt left over, nothing half-submitted
                // pass 2 (21 dirt): round 3 starts over, round 4 is the last allowed and stays completed; 15 dirt left
                int[][] want = {{2, 0, 1, 4}, {3, 1, 15, 8}};
                check(java.util.Arrays.equals(batchResult, want[n - 1]), "batch submit pass " + n + ": rounds done, completed, dirt left, xp gained = "
                        + java.util.Arrays.toString(batchResult) + " (want " + java.util.Arrays.toString(want[n - 1]) + ")");
                if (n == 1) {
                    var server = Minecraft.getInstance().getSingleplayerServer();
                    String name = Minecraft.getInstance().player.getGameProfile().getName();
                    server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                            "give " + name + " minecraft:dirt 20"));
                    return 10;
                }
                return 0;
            });
            if (pass == 1) STEPS.add(() -> {
                Net.sendToServer(new ClusterPayloads.BatchSubmit(0xDCL));
                return 10;
            });
        }
        STEPS.add(() -> {
            check(com.questclusters.client.ClientLimits.batchRounds(ClientQuestFile.INSTANCE.getQuest(0xDCL)) == 0,
                    "client: no batch rounds once the completion limit is reached");
            // leave the book and the player as they were
            Net.sendToServer(new ClusterPayloads.SetQuestLimit(0xDCL, 0, 0));
            var server = Minecraft.getInstance().getSingleplayerServer();
            String name = Minecraft.getInstance().player.getGameProfile().getName();
            server.execute(() -> {
                var src = server.createCommandSourceStack().withSuppressedOutput();
                server.getCommands().performPrefixedCommand(src, "clear " + name + " minecraft:dirt");
                server.getCommands().performPrefixedCommand(src, "ftbquests change_progress " + name + " reset 00000000000000DC");
            });
            return 10;
        });
        // ---------------------------------------------------------------- personal quests
        // quest DB is personal: the real player completes it; a second (made-up) member of the team has not
        STEPS.add(() -> {
            Net.sendToServer(new ClusterPayloads.SetPersonal(0xDBL, true));
            return 10;
        });
        STEPS.add(() -> {
            // the world is reused between runs and keeps personal states: start over with the admin command
            var server = Minecraft.getInstance().getSingleplayerServer();
            String name = Minecraft.getInstance().player.getGameProfile().getName();
            server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                    "questclusters personal reset " + name));
            return 10;
        });
        STEPS.add(() -> {
            var server = Minecraft.getInstance().getSingleplayerServer();
            server.execute(() -> {
                var sp = server.getPlayerList().getPlayers().get(0);
                var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
                var td = file.getOrCreateTeamData(sp); // the player's state is in
                var quest = file.getQuest(0xDBL);
                var task = quest.getTasks().iterator().next();
                td.setProgress(task, 0L);
                boolean before = td.isCompleted(quest);
                td.setProgress(task, 1L);
                boolean mine = td.isCompleted(quest);
                java.util.UUID other = new java.util.UUID(123L, 456L);
                com.questclusters.server.PersonalProgress.enterAs(td, other);
                boolean theirs = td.isCompleted(quest), teamQuestShared = td.isCompleted(file.getQuest(D1));
                long theirProgress = td.getProgress(task);
                file.getOrCreateTeamData(sp); // back to the real player
                boolean mineAgain = td.isCompleted(quest);
                personalResult = new boolean[]{!before, mine, !theirs, theirProgress == 0, teamQuestShared, mineAgain};
                // the client gets the made-up member's state from a full FTB Quests sync, and must keep its own
                com.questclusters.server.PersonalProgress.enterAs(td, other);
                com.questclusters.platform.Ftbq.syncTeamData(sp, td);
                file.getOrCreateTeamData(sp);
            });
            return 20;
        });
        STEPS.add(() -> {
            boolean[] r = personalResult;
            check(r.length == 6 && r[0] && r[1], "personal quest completes for the player " + java.util.Arrays.toString(r));
            check(r.length == 6 && r[2] && r[3], "another member of the team has their own (empty) progress");
            check(r.length == 6 && r[4], "team quests stay shared while another member's state is in");
            check(r.length == 6 && r[5], "the player's own state comes back");
            var cq = ClientQuestFile.INSTANCE.getQuest(0xDBL);
            check(ClientQuestFile.INSTANCE.selfTeamData.isCompleted(cq), "client keeps its own personal state after a full team sync");
            List<net.minecraft.network.chat.Component> tips = new ArrayList<>();
            com.questclusters.client.ClientLimits.questTooltip(cq, tips);
            check(tips.stream().anyMatch(t -> t.getString().contains("Personal")), "personal quest tooltip " + tips);
            var server = Minecraft.getInstance().getSingleplayerServer();
            server.execute(() -> {
                var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
                var td = file.getOrCreateTeamData(server.getPlayerList().getPlayers().get(0));
                td.serializeNBT(); // FTB Quests saves: the team's own state goes back in first, without anyone's personal one
                personalSaved = td.isCompleted(file.getQuest(0xDBL));
            });
            return 5;
        });
        STEPS.add(() -> {
            check(!personalSaved, "FTB Quests' team file does not get the personal quest's completion");
            Net.sendToServer(new ClusterPayloads.SetPersonal(0xDBL, false));
            return 10;
        });
        // ---------------------------------------------------------------- phase B: scoring, settlement page, leaderboard
        STEPS.add(() -> {
            check(com.questclusters.client.ClientScoring.entries().size() == 4, "scoring data synced (" + com.questclusters.client.ClientScoring.entries().size() + ")");
            var r = com.questclusters.client.ClientScoring.myResult();
            check(r.total() == 60 && r.max() == 60, "team score computed from completions: " + r.total() + "/" + r.max());
            check(r.nodes().size() == 3, "completed nodes listed: " + r.nodes().stream().map(com.questclusters.data.ScoreCalc.Node::text).toList());
            for (long q : new long[]{D0, D1, 0xD2L, 0xD9L}) {
                log("completed time " + QuestCluster.idToString(q) + " client=" + ClientQuestFile.INSTANCE.selfTeamData.getCompletedTime(q));
            }
            check(com.questclusters.client.ClientScoring.settings().rankFor(r.percent()).equals("&6S"), "rank from percentage");
            return 0;
        });
        STEPS.add(() -> {
            // completing the milestone (opens_settlement) must have opened the settlement page by now, or within a few ticks
            if (!(Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen) && waitedForSettlement++ < 100) {
                return -1;
            }
            check(Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen,
                    "settlement page opened by completing the milestone (after " + waitedForSettlement + " ticks)");
            if (Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen ss) {
                var lines = ss.plainLines();
                log("settlement lines: " + lines);
                check(lines.contains("Test Journey") && lines.contains("第一步") && lines.contains("Second step") && lines.contains("Milestone reached"),
                        "settlement page shows title and node texts in order");
                check(lines.stream().anyMatch(l -> l.contains("60") && l.contains("100")), "settlement page shows total and percentage");
                check(lines.contains("S") && lines.contains("The end"), "settlement page shows rank and closing line");
            }
            return 60; // let it scroll a little
        });
        STEPS.add(() -> {
            shot("qc_15_settlement");
            Minecraft.getInstance().screen.onClose();
            return 5;
        });
        // the page played from the start: opening, held-back rank, summary card
        STEPS.add(() -> {
            var s = new com.questclusters.data.SettlementSettings("Pacing", List.of(), List.of("The end"),
                    List.of(new com.questclusters.data.SettlementSettings.Rank(0, "S")), true, false);
            Minecraft.getInstance().setScreen(new com.questclusters.client.gui.SettlementScreen(null, s));
            pacingTicks = 0;
            return 10;
        });
        STEPS.add(() -> {
            if (Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen ss) {
                check(ss.shownCount() == ss.openingCount() && ss.openingCount() > 0 && !ss.rankRevealed(),
                        "settlement opens with the title alone (" + ss.shownCount() + " of " + ss.lineCount() + " parts)");
                ss.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE, 0, 0);
            }
            return 1;
        });
        STEPS.add(() -> {
            if (Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen ss
                    && !ss.summaryShown() && pacingTicks++ < 2000) {
                return -1;
            }
            check(Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen ss
                            && ss.rankRevealed() && ss.summaryShown() && ss.shownCount() == ss.lineCount(),
                    "settlement plays through to the rank and the summary card (after " + pacingTicks + " ticks)");
            return 20;
        });
        STEPS.add(() -> {
            shot("qc_15_settlement_summary");
            var s = new com.questclusters.data.SettlementSettings("Skip", List.of(), List.of(),
                    List.of(new com.questclusters.data.SettlementSettings.Rank(0, "S")), true, false);
            Minecraft.getInstance().setScreen(new com.questclusters.client.gui.SettlementScreen(null, s));
            if (Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen ss) {
                ss.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER, 0, 0);
                check(ss.rankRevealed() && ss.summaryShown(), "settlement: Enter jumps to the summary card");
                ss.onClose();
            }
            return 5;
        });
        // the author's staging: music while open, particles, a faster page without suspense
        STEPS.add(() -> {
            var s = new com.questclusters.data.SettlementSettings("Staging", List.of(), List.of(),
                    List.of(new com.questclusters.data.SettlementSettings.Rank(0, "S")), true, false, "credits", "", 0,
                    new com.questclusters.data.SettlementSettings.Staging(4F, 0F, "sakura", "minecraft:music.menu",
                            "minecraft:entity.player.levelup"));
            Minecraft.getInstance().setScreen(new com.questclusters.client.gui.SettlementScreen(null, s));
            pacingTicks = 0;
            return 20;
        });
        STEPS.add(() -> {
            if (Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen ss
                    && !ss.rankRevealed() && pacingTicks++ < 2000) {
                return -1;
            }
            return 10; // let the revealed rank be drawn before the screenshot
        });
        STEPS.add(() -> {
            if (Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen ss) {
                check(ss.musicStarted() && ss.rankRevealed(), "settlement staging: music plays and the rank comes (after "
                        + pacingTicks + " ticks)");
                shot("qc_15_settlement_staging");
                ss.onClose();
                check(!ss.musicStarted(), "settlement staging: music stops with the page");
            } else {
                check(false, "settlement staging page opens");
            }
            return 5;
        });
        // every theme, with an image line, a rank badge and (for some) a background image
        for (String theme : com.questclusters.data.SettlementSettings.THEMES) {
            STEPS.add(() -> {
                var base = com.questclusters.client.ClientScoring.settings();
                String img = "quest_clusters:textures/devtest/strip_h.png";
                var ranks = new ArrayList<>(base.ranks());
                ranks.replaceAll(r -> new com.questclusters.data.SettlementSettings.Rank(r.minPercent(), r.name(), img, 48));
                List<String> intro = new ArrayList<>(base.intro());
                intro.add("{image:" + img + " width:96 align:center}");
                String bg = theme.equals("credits") ? "minecraft:textures/block/stone.png" : "";
                var s = new com.questclusters.data.SettlementSettings(base.title(), intro, base.outro(), ranks, base.showMax(),
                        base.leaderboard(), theme, bg, com.questclusters.data.ClusterStyle.MODE_TILE);
                Minecraft.getInstance().setScreen(new com.questclusters.client.gui.SettlementScreen(Minecraft.getInstance().screen, s));
                if (Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen ss) ss.skipToEnd();
                return 20;
            });
            STEPS.add(() -> {
                if (Minecraft.getInstance().screen instanceof com.questclusters.client.gui.SettlementScreen ss) {
                    var lines = ss.plainLines();
                    check(ss.theme().equals(theme) && lines.contains("[image quest_clusters:textures/devtest/strip_h.png]")
                                    && lines.contains("S") && lines.stream().anyMatch(l -> l.contains("60") && l.contains("100")),
                            "settlement theme " + theme + " shows the image line, total and rank: " + lines);
                    if (theme.equals("journey")) {
                        check(ss.stopCount() == 3, "settlement journey map has a stop per node (" + ss.stopCount() + ")");
                    }
                    if (theme.equals("arcade") || theme.equals("grimoire") || theme.equals("telemetry") || theme.equals("retro")) {
                        check(ss.cardCount() == 3, "settlement card theme " + theme + " has a card per node (" + ss.cardCount() + ")");
                        ss.triggerCelebrationBurst();
                    }
                    shot("qc_15_settlement_" + theme);
                    ss.onClose();
                } else {
                    check(false, "settlement theme " + theme + " opens");
                }
                return 5;
            });
        }
        STEPS.add(() -> {
            com.questclusters.client.gui.ClusterCompletionFx.trigger(CLUSTER);
            check(com.questclusters.client.gui.ClusterCompletionFx.isCelebrating(CLUSTER),
                    "cluster 100% completion fx triggers celebration state");
            return 5;
        });
        STEPS.add(() -> {
            Net.sendToServer(new ClusterPayloads.RequestLeaderboard());
            return 20;
        });
        STEPS.add(() -> {
            check(Minecraft.getInstance().screen instanceof com.questclusters.client.gui.LeaderboardScreen, "leaderboard screen opens");
            if (Minecraft.getInstance().screen instanceof com.questclusters.client.gui.LeaderboardScreen ls) {
                var own = ls.rows().stream().filter(com.questclusters.data.ScoreCalc.Row::own).findFirst().orElse(null);
                log("leaderboard: " + ls.rows());
                check(own != null && own.score() == 60 && own.quests() >= 3, "own team on the leaderboard with its score");
            }
            shot("qc_16_leaderboard");
            return 5;
        });
        STEPS.add(() -> {
            Minecraft.getInstance().screen.onClose();
            screen = ClientQuestFile.openGui();
            screen.open(ClientQuestFile.INSTANCE.getChapter(chapterId()), false);
            check(screen.otherButtonsTopPanel.getWidgets().stream().anyMatch(w -> w.getClass().getSimpleName().equals("SettlementButton")),
                    "settlement button in the quest book");
            return 10;
        });
        // FTB Quests' own deletes can only be undone on 1.21.1 (1.20.1 has no history)
        //? if neoforge {
        // ---------------------------------------------------------------- undo of "delete cluster and members"
        STEPS.add(() -> {
            Net.sendToServer(new ClusterPayloads.Create(chapterId(), "Temp", List.of(D3)));
            return 20;
        });
        STEPS.add(() -> {
            QuestCluster temp = ClientClusters.store().clusterOfMember(D3).orElse(null);
            check(temp != null, "temp cluster created");
            if (temp != null) {
                ClusterEditor.clusterMenu(screen, temp); // builds fine
                Ftbq.delete(List.copyOf(temp.members()));
            }
            return 30;
        });
        STEPS.add(() -> {
            check(ClientQuestFile.INSTANCE.getQuest(D3) == null && ClientClusters.store().clusterOfMember(D3).isEmpty(),
                    "delete with members removes quest and cluster");
            undo();
            return 30;
        });
        STEPS.add(() -> {
            QuestCluster back = ClientClusters.store().clusterOfMember(D3).orElse(null);
            check(ClientQuestFile.INSTANCE.getQuest(D3) != null, "undo restores the deleted quest");
            check(back != null && back.title().equals("Temp"), "undo also restores its cluster (" + back + ")");
            return 0;
        });
        //?}
        STEPS.add(() -> {
            screen.questPanel.scrollTo(cluster().x(), cluster().y());
            ClusterViewState.setExpanded(cluster(), false);
            return 20;
        });
        STEPS.add(() -> {
            shot("qc_8_lines");
            ClusterViewState.setExpanded(cluster(), true);
            return 5;
        });
        // ---------------------------------------------------------------- phase A
        // A1) Quest Enhance decorative lines: inside anchor moves and hides with the cluster, outside lines reroute
        STEPS.add(() -> {
            if (!net.neoforged.fml.ModList.get().isLoaded("quest_enhance")) {
                log("skip decorative-line checks (needs Quest Enhance)");
                return 0;
            }
            var ch = ClientQuestFile.INSTANCE.getChapter(chapterId());
            var inside = com.questclusters.compat.QuestEnhanceCompat.anchorsInside(ch, cluster().members());
            check(inside.contains(0xA1L), "anchor serving only cluster lines is detected: " + inside);
            before = new double[]{(com.questclusters.platform.Ftbq.movable(ClientQuestFile.INSTANCE, 0xA1L)).getX()};
            Net.sendToServer(new ClusterPayloads.Move(CLUSTER, 1, 0));
            return 25;
        });
        STEPS.add(() -> {
            if (!net.neoforged.fml.ModList.get().isLoaded("quest_enhance")) return 0;
            double ax = (com.questclusters.platform.Ftbq.movable(ClientQuestFile.INSTANCE, 0xA1L)).getX();
            check(Math.abs(ax - (before[0] + 1)) < 1e-6, "anchor moves with the cluster: " + before[0] + " -> " + ax);
            undo();
            return 25;
        });
        STEPS.add(() -> {
            if (!net.neoforged.fml.ModList.get().isLoaded("quest_enhance")) return 0;
            double ax = (com.questclusters.platform.Ftbq.movable(ClientQuestFile.INSTANCE, 0xA1L)).getX();
            check(Math.abs(ax - before[0]) < 1e-6, "one undo puts the anchor back too");
            ClusterViewState.setExpanded(cluster(), false);
            com.questclusters.client.gui.DecorativeLineWindow.swaps = 0;
            screen.questPanel.scrollTo(cluster().x(), cluster().y());
            return 15;
        });
        STEPS.add(() -> {
            if (!net.neoforged.fml.ModList.get().isLoaded("quest_enhance")) return 0;
            check(ClusterViewState.isHiddenImage(0xA1L), "inside anchor hidden while collapsed");
            if (net.neoforged.fml.ModList.get().isLoaded("certain_questing_additions")) {
                // CQA cancels the whole line pass, so Quest Enhance draws no decorative lines at all (upstream conflict)
                log("CQA present: Quest Enhance decorative lines are not drawn by upstream; swaps=" + com.questclusters.client.gui.DecorativeLineWindow.swaps);
            } else {
                check(com.questclusters.client.gui.DecorativeLineWindow.swaps > 0,
                        "Quest Enhance's decorative lines see the box instead of hidden quests (" + com.questclusters.client.gui.DecorativeLineWindow.swaps + " frames)");
            }
            check(screen.questPanel.getWidgets().stream().noneMatch(w -> w.getClass().getSimpleName().equals("Stand")),
                    "stand-ins never leak outside the drawing window");
            shot("qc_11_decorative_collapsed");
            ClusterViewState.setExpanded(cluster(), true);
            return 5;
        });
        // A2) background image
        STEPS.add(() -> {
            Net.sendToServer(new ClusterPayloads.Update(cluster().withStyle(cluster().style()
                    .withBackground("minecraft:block/oak_planks", com.questclusters.data.ClusterStyle.MODE_TILE, 4, true))));
            return 20;
        });
        STEPS.add(() -> {
            check(cluster().style().background().equals("minecraft:block/oak_planks")
                    && cluster().style().backgroundMode() == com.questclusters.data.ClusterStyle.MODE_TILE, "background image saved and synced");
            // FTB's image picker returns block-atlas textures by sprite id: they must resolve to their file, not the
            // missing (purple-black) texture
            var planks = Textures.file("minecraft:block/oak_planks");
            check(planks.toString().equals("minecraft:textures/block/oak_planks.png") && Textures.size(planks) != null,
                    "picker sprite id resolves to its texture file: " + planks);
            check(Textures.file("minecraft:textures/block/oak_planks.png").equals(planks), "full texture paths unchanged");
            int[] water = Textures.size(Textures.file("minecraft:block/water_still"));
            check(water != null && water[2] == water[0] && water[1] > water[0], "animated texture: first frame only ("
                    + (water == null ? null : java.util.Arrays.toString(water)) + ")");
            ClusterViewState.setExpanded(cluster(), false);
            screen.questPanel.scrollTo(cluster().x(), cluster().y() + 1.5); // box above the edit-mode change log
            return 15;
        });
        STEPS.add(() -> {
            shot("qc_12_background_tile");
            Net.sendToServer(new ClusterPayloads.Update(cluster().withStyle(cluster().style()
                    .withBackground((LEGACY ? "minecraft:textures/block/stone.png" : "minecraft:textures/gui/sprites/widget/button.png"), com.questclusters.data.ClusterStyle.MODE_NINE_SLICE, 3, true))));
            return 20;
        });
        STEPS.add(() -> {
            check(cluster().style().backgroundMode() == com.questclusters.data.ClusterStyle.MODE_NINE_SLICE, "nine-slice mode synced");
            return 5;
        });
        STEPS.add(() -> {
            shot("qc_13_background_nine_slice");
            ClusterViewState.setExpanded(cluster(), true);
            return 5;
        });
        // select an image only, then "Add selected to this cluster" from the cluster's own menu
        STEPS.add(() -> {
            var selected = ((com.questclusters.mixin.client.QuestScreenAccessor) screen).quest_clusters$getSelectedObjects();
            new ArrayList<>(selected).forEach(screen::toggleSelected);
            var image = com.questclusters.platform.Ftbq.movable(ClientQuestFile.INSTANCE, IMAGE_A3);
            check(image != null && !cluster().members().contains(IMAGE_A3), "image not a member yet");
            screen.toggleSelected(image);
            var item = ClusterEditor.clusterMenu(screen, cluster()).stream()
                    .filter(i -> i.getTitle().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
                            && t.getKey().equals("quest_clusters.menu.add_selected_here")).findFirst().orElse(null);
            check(item != null, "cluster menu offers \"add selected to this cluster\" for a selected image");
            if (item != null) {
                item.onClicked(null, screen.questPanel, dev.ftb.mods.ftblibrary.ui.input.MouseButton.LEFT);
            }
            return 20;
        });
        STEPS.add(() -> {
            check(cluster().members().contains(IMAGE_A3), "selected image joined the cluster");
            screen.toggleSelected(com.questclusters.platform.Ftbq.movable(ClientQuestFile.INSTANCE, IMAGE_A3));
            var img = com.questclusters.platform.Ftbq.movable(ClientQuestFile.INSTANCE, IMAGE_A3);
            screen.questPanel.scrollTo(img.getX(), img.getY());
            return 15;
        });
        STEPS.add(() -> {
            // real right click on the image: FTB Quests builds this menu itself
            for (Widget w : screen.questPanel.getWidgets()) {
                if (w instanceof dev.ftb.mods.ftbquests.client.gui.quests.ChapterImageButton b
                        && b.moveAndDeleteFocus().getMovableID() == IMAGE_A3) {
                    int[] p = centre(w);
                    click(p[0], p[1], 1);
                }
            }
            return 10;
        });
        STEPS.add(() -> {
            String want = net.minecraft.network.chat.Component.translatable("quest_clusters.menu.remove_from", cluster().title()).getString();
            List<String> titles = new ArrayList<>();
            screen.getContextMenu().ifPresent(m -> m.getWidgets().forEach(w -> titles.add(w.getTitle().getString())));
            check(titles.contains(want), "image menu offers \"" + want + "\": " + titles);
            screen.closeContextMenu();
            List<ContextMenuItem> items = new ArrayList<>();
            ClusterEditor.addObjectMenuItems(items, screen, com.questclusters.platform.Ftbq.movable(ClientQuestFile.INSTANCE, IMAGE_A3));
            items.stream().filter(i -> i.getTitle().getString().equals(want)).findFirst()
                    .ifPresent(i -> i.onClicked(null, screen.questPanel, dev.ftb.mods.ftblibrary.ui.input.MouseButton.LEFT));
            return 20;
        });
        STEPS.add(() -> {
            check(!cluster().members().contains(IMAGE_A3), "image removed from the cluster with its own menu");
            return 1;
        });
        // A3) chapter search
        STEPS.add(() -> {
            // items and fluids inside quests: by registry id, by name, rewards too
            long recipeQuest = 0xA20L;
            java.util.function.Function<String, Boolean> byItem = q -> com.questclusters.client.gui.QuestSearch.search(q).stream()
                    .anyMatch(r -> r.quest() != null && r.quest().id == recipeQuest
                            && r.field() == com.questclusters.client.gui.QuestSearch.Field.ITEM);
            check(byItem.apply("minecraft:iron_ingot"), "search finds a quest by the item a task asks for (id)");
            // task titles already name their item / fluid, so these may match as "task" first: the quest is found
            java.util.function.Function<String, Boolean> found = q -> com.questclusters.client.gui.QuestSearch.search(q).stream()
                    .anyMatch(r -> r.quest() != null && r.quest().id == recipeQuest);
            check(found.apply("iron ingot"), "search finds a quest by the item's name");
            check(byItem.apply("diamond"), "search finds a quest by its item reward");
            check(found.apply("minecraft:water"), "search finds a quest by its fluid task (id)");
            var results = com.questclusters.client.gui.QuestSearch.search("milest");
            check(results.stream().anyMatch(r -> r.quest() != null && r.quest().id == 0xD9L), "search finds quest by title: " + results.size());
            var clusterHits = com.questclusters.client.gui.QuestSearch.search("矿石");
            check(clusterHits.stream().anyMatch(r -> r.cluster() != null && r.cluster().id() == CLUSTER), "search finds the cluster by title");
            check(com.questclusters.client.gui.QuestSearch.search("zzzz-nothing").isEmpty(), "no false matches");
            var panel = ((com.questclusters.mixin.client.QuestScreenAccessor) screen).quest_clusters$getChapterPanel();
            check(com.questclusters.client.gui.ChapterSearchWidgets.focus(panel), "search box exists and can be focused (Ctrl+F)");
            realMove(30, 60); // keep the chapter panel open under the cursor
            panel.getWidgets().stream().filter(w -> w instanceof dev.ftb.mods.ftblibrary.ui.TextBox).findFirst()
                    .ifPresent(w -> ((dev.ftb.mods.ftblibrary.ui.TextBox) w).setText("Milest")); // may refresh the panel
            return 10;
        });
        STEPS.add(() -> {
            var panel = ((com.questclusters.mixin.client.QuestScreenAccessor) screen).quest_clusters$getChapterPanel();
            Widget hit = null;
            int results = 0;
            for (Widget w : panel.getWidgets()) {
                if (w.getClass().getSimpleName().equals("ResultButton")) {
                    results++;
                    if (hit == null) hit = w;
                }
                check(!(w instanceof dev.ftb.mods.ftbquests.client.gui.quests.ChapterPanel.ChapterButton), "chapter list replaced by results");
            }
            check(results >= 1, "result buttons shown (" + results + ")");
            check(com.questclusters.client.gui.ChapterSearchWidgets.isSearchFocused(panel), "search box keeps focus while typing");
            check(((com.questclusters.mixin.client.ChapterPanelAccessor) panel).quest_clusters$isExpanded(), "chapter panel stays open while searching");
            shot("qc_14_search");
            if (hit instanceof dev.ftb.mods.ftblibrary.ui.Button b) {
                b.onClicked(dev.ftb.mods.ftblibrary.ui.input.MouseButton.LEFT);
            }
            return 10;
        });
        STEPS.add(() -> {
            check(screen.getViewedQuest() != null && screen.getViewedQuest().id == 0xD9L, "clicking a result opens the quest");
            screen.closeQuest();
            var panel = ((com.questclusters.mixin.client.QuestScreenAccessor) screen).quest_clusters$getChapterPanel();
            panel.getWidgets().stream().filter(w -> w instanceof dev.ftb.mods.ftblibrary.ui.TextBox).findFirst()
                    .ifPresent(w -> ((dev.ftb.mods.ftblibrary.ui.TextBox) w).setText("")); // may refresh the panel
            return 5;
        });
        STEPS.add(() -> {
            var panel = ((com.questclusters.mixin.client.QuestScreenAccessor) screen).quest_clusters$getChapterPanel();
            check(panel.getWidgets().stream().anyMatch(w -> w instanceof dev.ftb.mods.ftbquests.client.gui.quests.ChapterPanel.ChapterButton),
                    "clearing the search brings the chapter list back");
            return 5;
        });

        // phase C: a reload must not run the migration again
        STEPS.add(() -> {
            var srv = Minecraft.getInstance().getSingleplayerServer();
            srv.execute(() -> {
                // FTB Quests reads the teams as they were last saved: edit mode would be whatever an earlier run left
                ServerQuestFile.INSTANCE.getAllTeamData().forEach(dev.ftb.mods.ftbquests.quest.TeamData::saveIfChanged);
                srv.getCommands().performPrefixedCommand(srv.createCommandSourceStack().withSuppressedOutput(), "ftbquests reload");
            });
            return 40;
        });
        STEPS.add(() -> {
            var mig = com.questclusters.server.ServerClusters.lastMigration;
            check(mig != null && !mig.didSomething() && mig.backup() == null, "reload: already-applied migration not repeated, no new backup");
            check(ClientClusters.store().get(CLUSTER).isPresent(), "clusters still synced after /ftbquests reload");
            screen = ClientQuestFile.openGui();
            screen.open(ClientQuestFile.INSTANCE.getChapter(chapterId()), false);
            return 10;
        });

        // ---------------------------------------------------------------- user reports (v0.1.0)
        // 1) Esc / E after the editor must go back to the quest screen, then out to the game
        for (int key : new int[]{256, 69}) { // GLFW_KEY_ESCAPE, GLFW_KEY_E
            STEPS.add(() -> {
                Minecraft.getInstance().setScreen(null); // like a player: open the quest book from the game
                return 5;
            });
            STEPS.add(() -> {
                screen = ClientQuestFile.openGui();
                return 10;
            });
            STEPS.add(() -> {
                ClusterEditor.openEditor(screen, cluster());
                return 10;
            });
            STEPS.add(() -> {
                realKey(256); // Esc closes the editor (cancel)
                return 10;
            });
            STEPS.add(() -> {
                check(dev.ftb.mods.ftblibrary.util.client.ClientUtils.getCurrentGuiAs(QuestScreen.class) != null,
                        "closing the editor returns to the quest screen");
                realKey(key);
                return 10;
            });
            STEPS.add(() -> {
                // 1.20.1: vanilla opens the pause menu for an Esc that closed the last screen
                boolean closed = Minecraft.getInstance().screen == null || (LEGACY && key == 256
                        && Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.PauseScreen);
                check(closed, (key == 256 ? "Esc" : "E") + " then closes the quest book (screen now "
                        + Minecraft.getInstance().screen + ")");
                return 5;
            });
        }
        STEPS.add(() -> {
            screen = ClientQuestFile.openGui();
            screen.open(ClientQuestFile.INSTANCE.getChapter(chapterId()), false);
            // 2) FTB text formats
            var gold = com.questclusters.client.gui.ClusterText.text("&6Gold");
            var json = com.questclusters.client.gui.ClusterText.text("{\"text\":\"JSON\",\"color\":\"red\"}");
            log("parsed: " + gold + " | " + json);
            check(gold.getString().equals("Gold") && hasColor(gold, net.minecraft.ChatFormatting.GOLD), "& colour codes are parsed");
            check(json.getString().equals("JSON") && hasColor(json, net.minecraft.ChatFormatting.RED), "JSON text is parsed");
            // 3) colours are stored and synced
            Net.sendToServer(new ClusterPayloads.Update(cluster().withStyle(
                    new com.questclusters.data.ClusterStyle(0xFF00FF00, 0xFFFF00FF, 0xFFFF0000, 0xFF123456))));
            return 20;
        });
        STEPS.add(() -> {
            var st = cluster().style();
            check(st.titleColor() == 0xFF00FF00 && st.borderColor() == 0xFFFF0000 && st.frameColor() == 0xFF123456, "custom colours saved and synced: " + st);
            // 4) moving all members with FTB Quests' own move request: box follows
            before = new double[]{cluster().x(), cluster().y()};
            var ch = ClientQuestFile.INSTANCE.getChapter(chapterId());
            for (long m : cluster().members()) {
                var mv = Ftbq.movable(ClientQuestFile.INSTANCE, m);
                Ftbq.requestMove(mv, ch.id, mv.getX() + 1, mv.getY());
            }
            return 40;
        });
        STEPS.add(() -> {
            check(Math.abs(cluster().x() - (before[0] + 1)) < 1e-6 && Math.abs(cluster().y() - before[1]) < 1e-6,
                    "box follows when all members are moved with FTB Quests' move: " + before[0] + " -> " + cluster().x());
            // 4b) "box has its own position": the box and the members move independently
            Net.sendToServer(new ClusterPayloads.Update(cluster().withStyle(cluster().style().withFreeBox(true))));
            return 20;
        });
        STEPS.add(() -> {
            check(cluster().style().freeBox(), "free box option saved and synced");
            before = new double[]{cluster().x(), cluster().y(), memberX(cluster().members().get(0))};
            Net.sendToServer(new ClusterPayloads.Move(cluster().id(), 1, 0, true)); // frame drag
            return 30;
        });
        STEPS.add(() -> {
            check(Math.abs(memberX(cluster().members().get(0)) - (before[2] + 1)) < 1e-6 && Math.abs(cluster().x() - before[0]) < 1e-6,
                    "free box: moving the members leaves the box (box " + before[0] + " -> " + cluster().x() + ")");
            var ch = ClientQuestFile.INSTANCE.getChapter(chapterId());
            for (long m : cluster().members()) {
                var mv = Ftbq.movable(ClientQuestFile.INSTANCE, m);
                Ftbq.requestMove(mv, ch.id, mv.getX() - 1, mv.getY());
            }
            return 40;
        });
        STEPS.add(() -> {
            check(Math.abs(cluster().x() - before[0]) < 1e-6, "free box: FTB Quests' member move leaves the box too");
            Net.sendToServer(new ClusterPayloads.Update(cluster().withBoxPosition(cluster().x() + 2, cluster().y())));
            return 20;
        });
        STEPS.add(() -> {
            check(Math.abs(cluster().x() - (before[0] + 2)) < 1e-6 && Math.abs(memberX(cluster().members().get(0)) - before[2]) < 1e-6,
                    "free box: the box moves alone");
            Net.sendToServer(new ClusterPayloads.Update(cluster().withBoxPosition(before[0], before[1])
                    .withStyle(cluster().style().withFreeBox(false))));
            return 20;
        });
        STEPS.add(() -> {
            check(!cluster().style().freeBox() && Math.abs(cluster().x() - before[0]) < 1e-6, "free box option off again");
            // 5) drag an expanded frame by its left edge with the real mouse
            ClusterViewState.setExpanded(cluster(), true);
            double cx = 0, cy = 0;
            for (long m : cluster().members()) {
                var mv = com.questclusters.platform.Ftbq.movable(ClientQuestFile.INSTANCE, m);
                cx += mv.getX() / cluster().members().size();
                cy += mv.getY() / cluster().members().size();
            }
            screen.questPanel.scrollTo(cx, cy); // frame in the middle of the screen
            return 15;
        });
        STEPS.add(() -> {
            before = new double[]{cluster().x(), cluster().y()};
            ClusterFrameWidget f = frame();
            dragFrom = new int[]{(int) (screenX(f) + f.width - 3), (int) (screenY(f) + f.height - 2)}; // bottom edge, right end
            realMove(dragFrom[0], dragFrom[1]);
            return 3;
        });
        // FTB widgets take the mouse position from the last drawn frame: the press must not see the old position
        STEPS.add(waitFrames(2));
        STEPS.add(() -> {
            ClusterFrameWidget f = frame();
            log("frame drag: frame at " + screenX(f) + "," + screenY(f) + " " + f.width + "x" + f.height + ", press at "
                    + dragFrom[0] + "," + dragFrom[1] + ", mouse " + screen.getMouseX() + "," + screen.getMouseY()
                    + ", over=" + f.isMouseOver() + ", draw=" + f.shouldDraw());
            realButton(0, true);
            return 3;
        });
        STEPS.add(waitFrames(2));
        for (int i = 1; i <= 4; i++) {
            final int k = i;
            STEPS.add(() -> {
                double cell = screen.getQuestButtonSize() + screen.getQuestButtonSpacing();
                realMove(dragFrom[0], dragFrom[1] + cell * k / 4D);
                return 2;
            });
            STEPS.add(waitFrames(2));
        }
        STEPS.add(() -> {
            realButton(0, false);
            return 30;
        });
        STEPS.add(() -> {
            check(Math.abs(cluster().y() - (before[1] + 1)) < 1e-6, "dragging the expanded frame's edge moves the cluster: "
                    + before[1] + " -> " + cluster().y());
            shot("qc_9_colours");
            return 5;
        });
        // 6) title icon: item, texture, auto, right-click menu, collapsed + expanded rendering
        STEPS.add(() -> {
            boolean hasMenu = ClusterEditor.clusterMenu(screen, cluster()).stream()
                    .anyMatch(i -> i.getTitle().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
                            && t.getKey().equals("quest_clusters.menu.icon"));
            check(hasMenu, "cluster menu has title icon entry");
            ClusterEditor.setIcon(cluster(), "item:minecraft:apple");
            ClusterViewState.setExpanded(cluster(), false);
            screen.questPanel.scrollTo(cluster().x(), cluster().y() + 1.5);
            return 20;
        });
        STEPS.add(waitFrames(2));
        STEPS.add(() -> {
            check("item:minecraft:apple".equals(cluster().style().icon()), "item title icon saved and synced");
            check(com.questclusters.client.gui.ClusterIcon.hasDrawable(cluster()), "item title icon resolves as drawable");
            check(com.questclusters.client.gui.ClusterIcon.currentItemStack(cluster()).is(net.minecraft.world.item.Items.APPLE),
                    "item title icon parses back to apple stack");
            shot("qc_14_title_icon_item");
            ClusterEditor.setIcon(cluster(), com.questclusters.data.ClusterStyle.AUTO_ICON);
            ClusterViewState.setExpanded(cluster(), true);
            return 20;
        });
        STEPS.add(waitFrames(2));
        STEPS.add(() -> {
            check(cluster().style().isAutoIcon() && com.questclusters.client.gui.ClusterIcon.hasDrawable(cluster()),
                    "auto title icon resolves from first member quest");
            ClusterEditor.setIcon(cluster(), "");
            return 20;
        });
        STEPS.add(() -> {
            check(!cluster().style().hasIcon() && !com.questclusters.client.gui.ClusterIcon.hasDrawable(cluster()),
                    "clearing title icon restores default layout");
            ClusterEditor.openEditor(screen, cluster());
            return 15;
        });
        STEPS.add(() -> {
            check(dev.ftb.mods.ftblibrary.util.client.ClientUtils.getCurrentGuiAs(
                    dev.ftb.mods.ftblibrary.config.ui.EditConfigScreen.class) != null, "edit screen opens");
            shot("qc_6_edit_screen");
            return 5;
        });
    }

    /** Undo / redo the last edit: FTB Quests' history on 1.21.1, Quest Clusters' own list on 1.20.1. */
    public static void undo() {
        //? if neoforge {
        dev.architectury.networking.NetworkManager.sendToServer(dev.ftb.mods.ftbquests.net.UndoRedoRequestMessage.undo());
        //?} else {
        /*var server = Minecraft.getInstance().getSingleplayerServer();
        server.execute(() -> com.questclusters.platform.History.undo(dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE));
        *///?}
    }

    public static void redo() {
        //? if neoforge {
        dev.architectury.networking.NetworkManager.sendToServer(dev.ftb.mods.ftbquests.net.UndoRedoRequestMessage.redo());
        //?} else {
        /*var server = Minecraft.getInstance().getSingleplayerServer();
        server.execute(() -> com.questclusters.platform.History.redo(dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE));
        *///?}
    }

    private static boolean creatingWorld;

    @SubscribeEvent
    public static void systemChat(net.neoforged.neoforge.client.event.ClientChatReceivedEvent.System event) {
        if (PROP != null) {
            SYSTEM_CHAT.add(event.getMessage());
        }
    }
    private static volatile long frames;

    //? if neoforge {
    @SubscribeEvent
    public static void countFrame(net.neoforged.neoforge.client.event.RenderFrameEvent.Post event) {
    //?} else {
    /*@SubscribeEvent
    public static void countFrame(net.minecraftforge.event.TickEvent.RenderTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) return;
    *///?}
        frames++;
    }

    /**
     * A step that waits until {@code n} frames have been rendered since it first ran. Widgets that follow the mouse
     * while drawing need real frames; on slow renderers (software OpenGL in CI) a few ticks can pass without one.
     */
    public static IntSupplier waitFrames(int n) {
        long[] mark = {-1};
        return () -> {
            if (mark[0] < 0) {
                mark[0] = frames;
            }
            if (frames - mark[0] < n) {
                return -1;
            }
            mark[0] = -1;
            return 0;
        };
    }

    /**
     * A fresh checkout (CI) has no "devtest" world, and quick play then only shows an error screen. Create it with
     * the settings of the world the checks were written against: survival, peaceful, no cheats, normal terrain,
     * fixed seed. An existing world is left alone.
     */
    @SubscribeEvent
    public static void createMissingWorld(net.neoforged.neoforge.client.event.ScreenEvent.Opening event) {
        if (PROP == null || creatingWorld || !(event.getNewScreen() instanceof net.minecraft.client.gui.screens.DisconnectedScreen)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.getLevelSource().levelExists("devtest")) {
            return;
        }
        creatingWorld = true;
        log("no devtest world: creating one");
        mc.execute(() -> mc.createWorldOpenFlows().createFreshLevel("devtest",
                new net.minecraft.world.level.LevelSettings("devtest", net.minecraft.world.level.GameType.SURVIVAL, false,
                        net.minecraft.world.Difficulty.PEACEFUL, false, new net.minecraft.world.level.GameRules(),
                        net.minecraft.world.level.WorldDataConfiguration.DEFAULT),
                new net.minecraft.world.level.levelgen.WorldOptions(-6938601152623422702L, true, false),
                //? if neoforge {
                net.minecraft.world.level.levelgen.presets.WorldPresets::createNormalWorldDimensions,
                new net.minecraft.client.gui.screens.TitleScreen()));
                //?} else {
                /*net.minecraft.world.level.levelgen.presets.WorldPresets::createNormalWorldDimensions));
                *///?}
    }

    //? if neoforge {
    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
    //?} else {
    /*@SubscribeEvent
    public static void tick(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) return;
    *///?}
        if (PROP == null || step == Integer.MAX_VALUE) {
            return;
        }
        if (wait > 0) {
            wait--;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        try {
            if (!moduleStepsAdded) {
                moduleStepsAdded = true;
                STEPS.addAll(STEPS.size() - 2 >= 0 ? STEPS.size() : 0, MODULE_STEPS);
            }
            int idx = step < 0 ? 0 : step;
            if (idx >= STEPS.size()) {
                log(failures == 0 ? "ALL CHECKS PASSED" : failures + " CHECK(S) FAILED");
                step = Integer.MAX_VALUE;
                mc.stop();
                return;
            }
            int w = STEPS.get(idx).getAsInt();
            if (w >= 0) {
                step = idx + 1;
                wait = w;
            }
        } catch (Throwable t) {
            // a throwing step is a failed check; the run goes on, so one run shows every problem
            QuestClusters.LOGGER.error("[devtest] crashed at step {}", step, t);
            check(false, "step " + step + " threw " + t);
            step = Math.max(step, 0) + 1;
            wait = 5;
        }
    }

    // ---------------------------------------------------------------- helpers

    private static double memberX(long id) {
        return com.questclusters.platform.Ftbq.lookup(ClientQuestFile.INSTANCE, id) instanceof dev.ftb.mods.ftbquests.quest.Movable m ? m.getX() : Double.NaN;
    }

    private static boolean ready() {
        Minecraft mc = Minecraft.getInstance();
        // the team data starts as a locked "Loading..." placeholder; the quest book refuses to open until it is synced
        return mc.player != null && ClientQuestFile.exists() && ClientQuestFile.INSTANCE.selfTeamData != null
                && !ClientQuestFile.INSTANCE.selfTeamData.isLocked() && ClientClusters.store().size() > 0;
    }

    private static long chapterId() {
        return QuestCluster.idFromString(PROP);
    }

    private static QuestCluster cluster() {
        return ClientClusters.store().get(CLUSTER).orElse(null);
    }

    private static <T> T find(Class<T> type) {
        // the quest screen on display (reopening the book can make a new one)
        QuestScreen shown = dev.ftb.mods.ftblibrary.util.client.ClientUtils.getCurrentGuiAs(QuestScreen.class);
        for (Widget w : (shown != null ? shown : screen).questPanel.getWidgets()) {
            if (type.isInstance(w)) {
                return type.cast(w);
            }
        }
        throw new IllegalStateException("no " + type.getSimpleName() + " in quest panel");
    }

    private static com.questclusters.client.gui.ClusterLinesWidget lines() {
        return find(com.questclusters.client.gui.ClusterLinesWidget.class);
    }

    /** Toggle a Quest Enhance hidden line on the client copy of the chapter (reflection; QE is optional). */
    private static void qeHide(long dependent, long dependency, boolean hidden) {
        try {
            Class<?> c = Class.forName("com.quest_enhance.HiddenDependencyLines");
            var nodeKey = c.getMethod("nodeKey", dev.ftb.mods.ftbquests.quest.Movable.class);
            var set = c.getMethod("set", Chapter.class, String.class, String.class, boolean.class, boolean.class);
            var file = ClientQuestFile.INSTANCE;
            set.invoke(null, file.getChapter(chapterId()), nodeKey.invoke(null, file.getBase(dependent)),
                    nodeKey.invoke(null, file.getBase(dependency)), hidden, false);
        } catch (Throwable t) {
            check(false, "could not drive Quest Enhance hidden lines: " + t);
        }
    }

    /** Mouse move through Minecraft's own input path (GUI coordinates in). */
    /** Moves the real mouse to GUI coordinates (for module self-tests too). */
    public static void realMove(double gx, double gy) {
        Minecraft mc = Minecraft.getInstance();
        var w = mc.getWindow();
        double sx = (double) w.getScreenWidth() / w.getGuiScaledWidth();
        double sy = (double) w.getScreenHeight() / w.getGuiScaledHeight();
        try {
            var m = net.minecraft.client.MouseHandler.class.getDeclaredMethod("onMove", long.class, double.class, double.class);
            m.setAccessible(true);
            m.invoke(mc.mouseHandler, w.getWindow(), gx * sx, gy * sy);
        } catch (Throwable t) {
            check(false, "realMove: " + t);
        }
    }

    private static void realButton(int button, boolean down) {
        Minecraft mc = Minecraft.getInstance();
        try {
            var m = net.minecraft.client.MouseHandler.class.getDeclaredMethod("onPress", long.class, int.class, int.class, int.class);
            m.setAccessible(true);
            m.invoke(mc.mouseHandler, mc.getWindow().getWindow(), button, down ? 1 : 0, 0);
        } catch (Throwable t) {
            check(false, "realButton: " + t);
        }
    }

    private static boolean hasColor(net.minecraft.network.chat.Component c, net.minecraft.ChatFormatting f) {
        int want = f.getColor();
        boolean[] found = {false};
        c.visit((style, text) -> {
            if (style.getColor() != null && style.getColor().getValue() == want && !text.isEmpty()) found[0] = true;
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);
        return found[0];
    }

    private static void realKey(int glfwKey) {
        Minecraft mc = Minecraft.getInstance();
        long w = mc.getWindow().getWindow();
        mc.keyboardHandler.keyPress(w, glfwKey, 0, 1, 0);
        mc.keyboardHandler.keyPress(w, glfwKey, 0, 0, 0);
    }

    /** Widgets of the fixture cluster F1 (other clusters exist later in the test). */
    private static ClusterBoxWidget box() {
        for (Widget w : screen.questPanel.getWidgets()) {
            if (w instanceof ClusterBoxWidget b && b.clusterId() == CLUSTER) return b;
        }
        throw new IllegalStateException("no box for F1");
    }

    private static ClusterFrameWidget frame() {
        for (Widget w : screen.questPanel.getWidgets()) {
            if (w instanceof ClusterFrameWidget f && f.clusterId() == CLUSTER) return f;
        }
        throw new IllegalStateException("no frame for F1");
    }

    private static double screenX(Widget w) {
        return screen.questPanel.getX() - screen.questPanel.getScrollX() + w.posX;
    }

    private static double screenY(Widget w) {
        return screen.questPanel.getY() - screen.questPanel.getScrollY() + w.posY;
    }

    /** The fixture's guide point inside the cluster, or null if no module draws lines through it (it stays then). */
    private static dev.ftb.mods.ftbquests.quest.Movable anchorInside() {
        var inside = com.questclusters.compat.QuestEnhanceCompat.anchorsInside(ClientQuestFile.INSTANCE.getChapter(chapterId()), cluster().members());
        return inside.contains(0xA1L) ? Ftbq.movable(ClientQuestFile.INSTANCE, 0xA1L) : null;
    }

    /** Moves are sent as moves: the open quest screen stays, and images inside the cluster arrive with it. */
    private static void checkMoveSynced(String what, double dx, double dy) {
        check(dev.ftb.mods.ftblibrary.util.client.ClientUtils.getCurrentGuiAs(QuestScreen.class) == screen, what + " keeps the quest screen open");
        var a = anchorInside();
        if (a == null || anchorBefore == null) return;
        check(Math.abs(a.getX() - (anchorBefore[0] + dx)) < 1e-6 && Math.abs(a.getY() - (anchorBefore[1] + dy)) < 1e-6,
                what + " moves the guide point inside too: " + a.getX() + "," + a.getY());
    }

    private static int[] centre(Widget w) {
        return new int[]{(int) (screenX(w) + w.width / 2D), (int) (screenY(w) + w.height / 2D)};
    }

    private static net.minecraft.client.gui.screens.Screen wrapper() {
        return Minecraft.getInstance().screen;
    }

    // FTB Library only refreshes its stored mouse position while rendering (BaseScreen#updateGui),
    // so feed it before each synthetic event, as a real frame would
    private static void press(double x, double y, int button) {
        screen.updateGui((int) x, (int) y, 0F);
        wrapper().mouseClicked(x, y, button);
    }

    private static void release(double x, double y, int button) {
        screen.updateGui((int) x, (int) y, 0F);
        wrapper().mouseReleased(x, y, button);
    }

    /** A real press and release at GUI coordinates (for module self-tests too). */
    public static void click(double x, double y, int button) {
        press(x, y, button);
        release(x, y, button);
    }

    private static void report(String label, boolean collapsed) {
        int quests = 0, hidden = 0, boxesShown = 0, framesShown = 0;
        for (Widget w : screen.questPanel.getWidgets()) {
            if (w instanceof QuestButton qb) {
                quests++;
                if (!qb.shouldDraw()) hidden++;
            } else if (w instanceof ClusterBoxWidget b && b.shouldDraw()) {
                boxesShown++;
            } else if (w instanceof ClusterFrameWidget f && f.shouldDraw()) {
                framesShown++;
            }
        }
        log(label + ": quest buttons " + quests + " (hidden " + hidden + "), boxes shown " + boxesShown + ", frames shown " + framesShown);
        check(boxesShown == (collapsed ? 1 : 0) && framesShown == (collapsed ? 0 : 1), label + ": box/frame visibility");
        check(hidden == (collapsed ? cluster().members().size() : 0), label + ": hidden member count");
    }

    /**
     * Steps checking a module's "Config" button in the mods list: the screen exists, every given translation key
     * resolves, it opens, and Escape returns to the screen it was opened from.
     */
    public static List<IntSupplier> configScreenSteps(String modId, String shotName, java.util.function.Supplier<List<String>> keys) {
        net.minecraft.client.gui.screens.Screen[] parent = new net.minecraft.client.gui.screens.Screen[1];
        return List.of(
                () -> {
                    var factory = com.questclusters.platform.ModContext.configScreenOf(modId).orElse(null);
                    check(factory != null, modId + ": config button in the mods list");
                    List<String> missing = keys.get().stream().filter(k -> !net.minecraft.client.resources.language.I18n.exists(k)).toList();
                    check(missing.isEmpty(), modId + ": config labels translated" + (missing.isEmpty() ? "" : ", missing " + missing));
                    if (factory != null) {
                        parent[0] = new net.minecraft.client.gui.screens.Screen(net.minecraft.network.chat.Component.literal("parent")) {
                        };
                        Minecraft.getInstance().setScreen(factory.apply(parent[0]));
                    }
                    return 20;
                },
                () -> {
                    shot(shotName);
                    return 2;
                },
                () -> {
                    var mc = Minecraft.getInstance();
                    if (mc.screen != null) {
                        mc.screen.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE, 0, 0);
                    }
                    return 5;
                },
                () -> {
                    var mc = Minecraft.getInstance();
                    check(parent[0] != null && mc.screen == parent[0], modId + ": closing the config screen returns to the mods list"
                            + " (now " + (mc.screen == null ? "none" : mc.screen.getClass().getSimpleName()) + ")");
                    mc.setScreen(null);
                    return 5;
                });
    }

    /** What a texture really holds, read back from the graphics card. The caller closes it. */
    public static com.mojang.blaze3d.platform.NativeImage texturePixels(net.minecraft.resources.ResourceLocation texture, int width, int height) {
        var img = new com.mojang.blaze3d.platform.NativeImage(width, height, false);
        Minecraft.getInstance().getTextureManager().getTexture(texture).bind();
        img.downloadTexture(0, false);
        return img;
    }

    public static void moduleShot(String name) {
        shot(name);
    }

    private static void shot(String name) {
        Minecraft mc = Minecraft.getInstance();
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), msg -> log("screenshot " + name));
    }

    private static void check(boolean ok, String what) {
        if (!ok) failures++;
        log((ok ? "PASS " : "FAIL ") + what);
    }

    private static void log(String s) {
        QuestClusters.LOGGER.info("[devtest] {}", s);
    }
}
