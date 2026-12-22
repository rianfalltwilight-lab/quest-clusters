package com.questclusters.editor.server;

import com.questclusters.platform.Ftbq;
import com.questclusters.platform.History;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What an editor does to a whole selection. It arrives as one request, not as one of FTB Quests' packets per object,
 * and so is one undo step (see {@link ServerEditor#handleEdit}).
 */
public final class SelectionServer {
    /** "chapter"; "ids" and "positions" (x and y of each): align, distribute, rotate, mirror. */
    public static final String ACTION_MOVE = "move_selection";
    /** "chapter", "x", "y", "deps"; "objects" of "id", "dx", "dy": paste copies of quests and images. */
    public static final String ACTION_PASTE = "paste_selection";
    /** "ids"; "set" and "remove": saved data of the quests; "patch": what the editor keeps about them, or nothing. */
    public static final String ACTION_QUESTS = "edit_quests";

    private SelectionServer() {
    }

    static void move(ServerQuestFile file, CompoundTag req) {
        Chapter chapter = file.getChapter(req.getLong("chapter"));
        long[] ids = req.getLongArray("ids");
        ListTag positions = req.getList("positions", Tag.TAG_DOUBLE);
        if (chapter == null || positions.size() != ids.length * 2) return;
        Set<Long> seen = new HashSet<>();
        List<History.Change> moves = new ArrayList<>();
        for (int i = 0; i < ids.length; i++) {
            Movable m = Ftbq.movable(file, ids[i]);
            if (m == null || m.getChapter() != chapter || History.locked(m) || !seen.add(ids[i])) continue;
            History.move(m, chapter, ChapterRefactor.clampCoord(positions.getDouble(i * 2)),
                    ChapterRefactor.clampCoord(positions.getDouble(i * 2 + 1))).ifPresent(moves::add);
        }
        History.record(file, moves);
    }

    static void paste(ServerPlayer player, ServerQuestFile file, CompoundTag req) {
        Chapter chapter = file.getChapter(req.getLong("chapter"));
        if (chapter == null) return;
        double x = req.getDouble("x"), y = req.getDouble("y");
        for (Tag t : req.getList("objects", Tag.TAG_COMPOUND)) {
            CompoundTag o = (CompoundTag) t;
            double ox = ChapterRefactor.clampCoord(x + o.getDouble("dx")), oy = ChapterRefactor.clampCoord(y + o.getDouble("dy"));
            Object source = Ftbq.lookup(file, o.getLong("id"));
            if (source instanceof Quest q) {
                Ftbq.serverCopyQuest(player, q, chapter, ox, oy, req.getBoolean("deps"));
            } else if (source instanceof ChapterImage img) {
                Ftbq.serverCopyImage(player, img, chapter, ox, oy);
            }
        }
    }

    static void editQuests(ServerQuestFile file, CompoundTag req) {
        CompoundTag set = req.getCompound("set");
        List<String> remove = req.getList("remove", Tag.TAG_STRING).stream().map(Tag::getAsString).toList();
        if (!set.isEmpty() || !remove.isEmpty()) {
            for (long id : req.getLongArray("ids")) {
                if (!(file.getBase(id) instanceof Quest q)) continue;
                Ftbq.serverModifyObject(file, q, tag -> {
                    remove.forEach(tag::remove);
                    // not CompoundTag.merge: an icon would keep the data of the one it replaces
                    set.getAllKeys().forEach(k -> tag.put(k, set.get(k).copy()));
                });
            }
        }
        if (req.contains("patch", Tag.TAG_COMPOUND)) ServerEditor.applyPatch(file, "eyedropper_style", req.getCompound("patch"));
    }
}
