package com.questclusters.server;

import com.questclusters.platform.Ftbq;
import com.questclusters.platform.Net;
import com.questclusters.data.SafeFiles;
import com.questclusters.data.ScoreCalc;
import com.questclusters.data.ScoreEntry;
import com.questclusters.data.ScoringNbt;
import com.questclusters.data.SettlementSettings;
import com.questclusters.net.ClusterPayloads;
import dev.ftb.mods.ftblibrary.snbt.SNBTCompoundTag;
import dev.ftb.mods.ftbquests.events.ObjectCompletedEvent;
import dev.ftb.mods.ftbquests.quest.BaseQuestFile;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import dev.ftb.mods.ftbquests.quest.TeamData;
import com.questclusters.platform.History;
import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Server side of scoring: per-quest scores/nodes and settlement settings, stored in
 * {@code config/ftbquests/quests/quest_clusters/scoring.snbt}. Scores are never stored per team; they are computed
 * from FTB Quests' own completion data whenever needed.
 */
public final class ServerScoring {
    private static final String FILE = "scoring.snbt";
    private static final Map<Long, ScoreEntry> ENTRIES = new LinkedHashMap<>();
    private static SettlementSettings settings = SettlementSettings.DEFAULT;
    private static boolean dirty;
    /** Settlement pages to open shortly after a quest completes: player id → server tick to open at. */
    private static final Map<UUID, Integer> PENDING_OPEN = new LinkedHashMap<>();
    private static int ticks;
    /**
     * Scores to set. Those of a selection arrive one by one, but are one undo step: they are set when no other has come
     * for a moment. That is measured in time, as a server that lags runs its next ticks without a pause.
     */
    private static final Map<Long, ScoreEntry> REQUESTED = new LinkedHashMap<>();
    private static final long QUIET_NANOS = 200_000_000L;
    private static long lastRequest;
    /** Entries changed since the last tick: everyone gets them once, however many there are. */
    private static boolean syncSoon;
    /** Every team's standing, worked out at most once a second however often players ask. */
    private static List<Standing> standings;
    private static int standingsAt;

    private record Standing(UUID team, String name, int quests, int score) {
    }

    private ServerScoring() {
    }

    public static Map<Long, ScoreEntry> entries() {
        return ENTRIES;
    }

    public static SettlementSettings settings() {
        return settings;
    }

    public static void init() {
        ObjectCompletedEvent.QUEST.register(event -> {
            ScoreEntry e = ENTRIES.get(event.getQuest().id);
            if (e != null && e.opensSettlement()) {
                for (ServerPlayer p : event.getOnlineMembers()) {
                    PENDING_OPEN.put(p.getUUID(), ticks + 40); // let the completion toast show first
                }
            }
            return dev.architectury.event.EventResult.pass();
        });
    }

    // ---------------------------------------------------------------- lifecycle (from ServerClusters)

    static void load(ServerQuestFile file) {
        ENTRIES.clear();
        settings = SettlementSettings.DEFAULT;
        dirty = false;
        REQUESTED.clear();
        standings = null;
        Path p = path(file);
        SNBTCompoundTag tag = p == null ? null : SafeFiles.read(p);
        if (tag != null) {
            ScoringNbt.readEntries(tag).forEach((id, e) -> {
                if (file.getBase(id) instanceof Quest || !BookHealth.complete()) {
                    ENTRIES.put(id, e);
                } else {
                    dirty = true; // quest gone since last start: drop (undo history doesn't survive restarts)
                }
            });
            settings = ScoringNbt.readSettings(tag);
        }
        broadcast();
    }

    static void save(ServerQuestFile file) {
        applyRequested(file);
        if (!dirty) return;
        Path p = path(file);
        if (p == null) return;
        dirty = !SafeFiles.write(p, ScoringNbt.write(ENTRIES, settings, SNBTCompoundTag::new));
    }

    static void unload() {
        ENTRIES.clear();
        settings = SettlementSettings.DEFAULT;
        PENDING_OPEN.clear();
        REQUESTED.clear();
        syncSoon = false;
        standings = null;
    }

    static void tick(MinecraftServer server) {
        ticks++;
        if (!REQUESTED.isEmpty() && System.nanoTime() - lastRequest >= QUIET_NANOS) {
            Ftbq.server().filter(f -> !f.isLoading()).ifPresent(ServerScoring::applyRequested);
        }
        if (syncSoon) broadcast();
        if (PENDING_OPEN.isEmpty()) return;
        PENDING_OPEN.entrySet().removeIf(e -> {
            if (e.getValue() > ticks) return false;
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p != null) Net.sendToPlayer(p, new ClusterPayloads.OpenSettlement());
            return true;
        });
    }

    private static Path path(ServerQuestFile file) {
        return file.getFolder() == null ? null : ClusterStorage.folder(file.getFolder()).resolve(FILE);
    }

    // ---------------------------------------------------------------- sync

    public static void sendTo(ServerPlayer player) {
        Net.sendToPlayer(player, new ClusterPayloads.ScoringSync(new LinkedHashMap<>(ENTRIES), settings));
    }

    static void broadcast() {
        syncSoon = false;
        MinecraftServer s = ServerLifecycleHooks.getCurrentServer();
        if (s != null) s.getPlayerList().getPlayers().forEach(ServerScoring::sendTo);
    }

    // ---------------------------------------------------------------- edits (undoable)

    public static void handleSetEntry(ServerPlayer player, long questId, ScoreEntry entry) {
        Ftbq.server().ifPresent(file -> {
            if (!Ftbq.canEdit(player)) {
                player.displayClientMessage(Component.translatable("quest_clusters.error.no_permission").withStyle(ChatFormatting.RED), false);
                return;
            }
            if (!(file.getBase(questId) instanceof Quest) || entry.node().length() > ScoreEntry.MAX_NODE_LENGTH) {
                return;
            }
            REQUESTED.put(questId, entry);
            lastRequest = System.nanoTime();
        });
    }

    private static void applyRequested(ServerQuestFile file) {
        if (REQUESTED.isEmpty()) return;
        List<History.Change> changes = new ArrayList<>();
        REQUESTED.forEach((id, entry) -> {
            ScoreEntry before = ENTRIES.get(id), after = entry.isEmpty() ? null : entry;
            if (file.getBase(id) instanceof Quest && !java.util.Objects.equals(before, after)) {
                changes.add(new EntryChange(id, before, after));
            }
        });
        REQUESTED.clear();
        History.record(file, changes);
    }

    public static void handleSetSettings(ServerPlayer player, SettlementSettings s) {
        Ftbq.server().ifPresent(file -> {
            if (!Ftbq.canEdit(player)) {
                player.displayClientMessage(Component.translatable("quest_clusters.error.no_permission").withStyle(ChatFormatting.RED), false);
                return;
            }
            if (s.intro().size() > SettlementSettings.MAX_LINES || s.outro().size() > SettlementSettings.MAX_LINES) return;
            if (!s.equals(settings)) {
                History.record(file, new SettingsChange(settings, s));
            }
        });
    }

    /** Scripts / API: set without history. */
    public static void setEntry(long questId, ScoreEntry e) {
        if (e == null || e.isEmpty()) ENTRIES.remove(questId);
        else ENTRIES.put(questId, e);
        dirty = true;
        Ftbq.server().ifPresent(ServerQuestFile::markDirty);
        syncSoon = true;
    }

    private static Component questTitle(BaseQuestFile file, long id) {
        var o = file.getBase(id);
        return o != null ? History.logText(o.getTitle()) : Component.literal(com.questclusters.data.QuestCluster.idToString(id));
    }

    record EntryChange(long questId, ScoreEntry before, ScoreEntry after) implements History.Change {
        @Override
        public boolean apply(ServerQuestFile file) {
            setEntry(questId, after);
            return true;
        }

        @Override
        public boolean applyUndo(ServerQuestFile file) {
            setEntry(questId, before);
            return true;
        }

        @Override
        public List<Component> description(BaseQuestFile file) {
            return List.of(Component.translatable("quest_clusters.event.score", questTitle(file, questId)));
        }
    }

    record SettingsChange(SettlementSettings before, SettlementSettings after) implements History.Change {
        @Override
        public boolean apply(ServerQuestFile file) {
            set(after);
            return true;
        }

        @Override
        public boolean applyUndo(ServerQuestFile file) {
            set(before);
            return true;
        }

        private static void set(SettlementSettings s) {
            settings = s;
            dirty = true;
            Ftbq.server().ifPresent(ServerQuestFile::markDirty);
            broadcast();
        }

        @Override
        public List<Component> description(BaseQuestFile file) {
            return List.of(Component.translatable("quest_clusters.event.settlement"));
        }
    }

    // ---------------------------------------------------------------- scores and leaderboard

    public static ScoreCalc.Progress progress(BaseQuestFile file, TeamData td) {
        return progress(file, td, false);
    }

    /** @param teamOnly leave out personal quests (each member has their own; the leaderboard ranks teams) */
    public static ScoreCalc.Progress progress(BaseQuestFile file, TeamData td, boolean teamOnly) {
        return new ScoreCalc.Progress() {
            public boolean questExists(long id) {
                return file.getBase(id) instanceof Quest && !(teamOnly && PersonalProgress.isPersonalObject(id));
            }

            public boolean isCompleted(long id) {
                return file.getBase(id) instanceof Quest q && td.isCompleted(q);
            }

            public OptionalLong completedAt(long id) {
                return td.getCompletedTime(id).map(d -> OptionalLong.of(d.getTime())).orElse(OptionalLong.empty());
            }

            public long chapterOf(long id) {
                return file.getBase(id) instanceof Quest q ? q.getChapter().id : 0L;
            }
        };
    }

    public static List<ScoreCalc.Row> leaderboard(ServerQuestFile file, UUID viewerTeam) {
        if (standings == null || ticks - standingsAt >= 20) {
            standings = standings(file);
            standingsAt = ticks;
        }
        List<ScoreCalc.Row> rows = new ArrayList<>();
        for (Standing s : standings) {
            boolean own = s.team().equals(viewerTeam);
            if (own || s.quests() != 0 || s.score() != 0) rows.add(new ScoreCalc.Row(s.name(), s.quests(), s.score(), own));
        }
        return ScoreCalc.sort(rows);
    }

    private static List<Standing> standings(ServerQuestFile file) {
        List<Standing> out = new ArrayList<>();
        var teams = FTBTeamsAPI.api().isManagerLoaded() ? FTBTeamsAPI.api().getManager() : null;
        for (TeamData td : file.getAllTeamData()) {
            String name = td.getName();
            if (teams != null) {
                var team = teams.getTeamByID(td.getTeamId()).orElse(null);
                if (team == null) continue;
                // a player who joined a party still has an old personal team: count only the party
                if (team.isPlayerTeam() && teams.getTeamForPlayerID(team.getOwner()).map(t -> !t.getId().equals(team.getId())).orElse(false)) {
                    continue;
                }
                name = team.getName().getString();
            }
            PersonalProgress.unload(td); // the team's own state, not one member's personal one
            int[] quests = {0};
            file.forAllQuests(q -> {
                if (td.isCompleted(q) && !PersonalProgress.isPersonalObject(q.id)) quests[0]++;
            });
            int score = ScoreCalc.compute(ENTRIES, progress(file, td, true)).total();
            out.add(new Standing(td.getTeamId(), name, quests[0], score));
        }
        return out;
    }

    public static void handleLeaderboard(ServerPlayer player) {
        if (!settings.leaderboard()) return;
        Ftbq.server().ifPresent(file -> {
            UUID team = file.getOrCreateTeamData(player).getTeamId();
            List<ScoreCalc.Row> rows = leaderboard(file, team);
            Net.sendToPlayer(player, new ClusterPayloads.Leaderboard(rows.size() > 200 ? rows.subList(0, 200) : rows));
        });
    }
}
