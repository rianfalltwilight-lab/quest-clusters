package com.questclusters.platform;

import com.questclusters.compat.image.ImageId;
import dev.ftb.mods.ftbquests.integration.PermissionsHelper;
import dev.ftb.mods.ftbquests.net.DeleteObjectMessage;
import dev.ftb.mods.ftbquests.net.EditObjectMessage;
import dev.ftb.mods.ftbquests.net.MoveMovableMessage;
import dev.ftb.mods.ftbquests.quest.BaseQuestFile;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.QuestObjectBase;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** FTB Quests calls whose form differs between its 1.21.1 (2101) and 1.20.1 (2001) versions. */
public final class Ftbq {
    private Ftbq() {
    }

    public static Optional<ServerQuestFile> server() {
        return Optional.ofNullable(ServerQuestFile.INSTANCE);
    }

    /** May edit the quest book right now (editor permission and edit mode). */
    public static boolean canEdit(ServerPlayer player) {
        return ServerQuestFile.INSTANCE != null && ServerQuestFile.INSTANCE.getOrCreateTeamData(player).getCanEdit(player);
    }

    /** Has the editor permission (edit mode may be off). */
    public static boolean isEditor(ServerPlayer player) {
        return PermissionsHelper.hasEditorPermission(player, false);
    }

    public static void setEditMode(ServerQuestFile file, ServerPlayer player, boolean on) {
        file.getOrCreateTeamData(player).setCanEdit(player, on);
    }

    // ------------------------------------------------------------------ client → server requests

    public static void delete(Collection<Long> ids) {
        for (long id : ids) new DeleteObjectMessage(id).sendToServer();
    }

    public static void sendEdit(QuestObjectBase o) {
        new EditObjectMessage(o).sendToServer();
    }

    public static void sendEdits(Collection<? extends QuestObjectBase> objects) {
        objects.forEach(Ftbq::sendEdit);
    }

    public static void requestMove(Movable m, long chapterId, double x, double y) {
        new MoveMovableMessage(m, chapterId, x, y).sendToServer();
    }

    // ------------------------------------------------------------------ objects

    /** Quest, quest link or chapter image with this id. */
    public static Movable movable(BaseQuestFile file, long id) {
        if (file.getBase(id) instanceof Movable m) return m;
        return image(file, id);
    }

    /** Chapter images are not quest objects on 1.20.1: found by the id the mixin gives them. */
    public static ChapterImage image(BaseQuestFile file, long id) {
        if (id == 0L) return null;
        ChapterImage[] found = {null};
        file.forAllChapters(ch -> {
            if (found[0] != null) return;
            for (ChapterImage img : ch.getImages()) {
                if (id(img) == id) {
                    found[0] = img;
                    return;
                }
            }
        });
        return found[0];
    }

    public static long id(ChapterImage img) {
        return ((ImageId) (Object) img).quest_clusters$id();
    }

    /** The image's click text (Quest Enhance stores its canvas elements there). */
    public static String clickData(ChapterImage img) {
        return img.getClick();
    }

    /** Registries for reading item stacks from NBT (none needed on 1.20.1). */
    public static net.minecraft.core.HolderLookup.Provider registries(BaseQuestFile file) {
        return null;
    }

    /** The chapter's file name, e.g. "getting_started.snbt" (empty before it was saved). */
    public static Optional<String> chapterFileName(dev.ftb.mods.ftbquests.quest.Chapter chapter) {
        return chapter.getPath().map(p -> p.substring(p.lastIndexOf('/') + 1));
    }

    /** Edits the quest's description lines and sends the quest to the server (1.20.1 keeps them on the quest). */
    public static void editDescription(dev.ftb.mods.ftbquests.quest.Quest quest, java.util.function.Consumer<java.util.List<String>> edit) {
        edit.accept(quest.getRawDescription());
        quest.clearCachedData();
        sendEdit(quest);
    }

    /** FTB Quests for 1.20.1 has one language per book: nothing can be missing. */
    public static boolean missingTitleTranslation(BaseQuestFile file, QuestObjectBase o) {
        return false;
    }

    // ------------------------------------------------------------------ editing objects from the client

    public static void write(QuestObjectBase o, net.minecraft.nbt.CompoundTag tag) {
        o.writeData(tag);
    }

    public static void read(QuestObjectBase o, net.minecraft.nbt.CompoundTag tag) {
        o.readData(tag);
    }

    /** Asks the server to create a new object (a task, ...). */
    public static void create(QuestObjectBase o) {
        new dev.ftb.mods.ftbquests.net.CreateObjectMessage(o, null).sendToServer();
    }

    public static void createAll(Collection<? extends QuestObjectBase> objects) {
        objects.forEach(Ftbq::create);
    }

    /** A new chapter image from saved data, and Quest Enhance element data for its click (null: none). */
    public static ChapterImage newImage(dev.ftb.mods.ftbquests.quest.Chapter chapter, net.minecraft.nbt.CompoundTag data, String element) {
        ChapterImage img = new ChapterImage(chapter);
        if (element != null) data.putString("click", element);
        img.readData(data);
        return img;
    }

    /** 1.20.1: images are part of their chapter; adding one sends the chapter. No settings screen opens. */
    public static void createImage(ChapterImage img, boolean openEditor) {
        img.getChapter().addImage(img);
        sendEdit(img.getChapter());
    }

    /** Changes an image through its saved data and sends its chapter to the server. */
    public static void editImage(ChapterImage img, java.util.function.Consumer<net.minecraft.nbt.CompoundTag> change) {
        var t = img.writeData(new net.minecraft.nbt.CompoundTag());
        change.accept(t);
        img.readData(t);
        sendEdit(img.getChapter());
    }

    /** Replaces the image's Quest Enhance element data. */
    public static void setElement(ChapterImage img, String element) {
        editImage(img, t -> t.putString("click", element));
    }

    public static void copyImage(long imageId, dev.ftb.mods.ftbquests.quest.Chapter target, double x, double y) {
        ChapterImage img = image(target.file, imageId);
        if (img != null) new dev.ftb.mods.ftbquests.net.CopyChapterImageMessage(img, target, x, y).sendToServer();
    }

    /** The quest object or chapter image with this id, or null (chapter images are not quest objects on 1.20.1). */
    public static Object lookup(BaseQuestFile file, long id) {
        Object o = file.getBase(id);
        return o != null ? o : image(file, id);
    }

    /** Sends a player FTB Quests' full data of their team again. */
    public static void syncTeamData(ServerPlayer player, dev.ftb.mods.ftbquests.quest.TeamData td) {
        new dev.ftb.mods.ftbquests.net.SyncTeamDataMessage(td, true).sendTo(player);
    }

    // ------------------------------------------------------------------ copies made by the server

    /** What FTB Quests does when the player asks for a copy, now instead of when a packet arrives. */
    private static dev.architectury.networking.NetworkManager.PacketContext asIfSentBy(ServerPlayer player) {
        return new dev.architectury.networking.NetworkManager.PacketContext() {
            @Override
            public net.minecraft.world.entity.player.Player getPlayer() {
                return player;
            }

            @Override
            public void queue(Runnable runnable) {
                runnable.run();
            }

            @Override
            public dev.architectury.utils.Env getEnvironment() {
                return dev.architectury.utils.Env.SERVER;
            }
        };
    }

    public static void serverCopyQuest(ServerPlayer player, dev.ftb.mods.ftbquests.quest.Quest quest,
                                       dev.ftb.mods.ftbquests.quest.Chapter target, double x, double y, boolean withDeps) {
        new dev.ftb.mods.ftbquests.net.CopyQuestMessage(quest, target, x, y, withDeps).handle(asIfSentBy(player));
    }

    /** Through a buffer, as over the network: that is where the copy becomes an image of its own. */
    public static void serverCopyImage(ServerPlayer player, ChapterImage image,
                                       dev.ftb.mods.ftbquests.quest.Chapter target, double x, double y) {
        var buf = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            new dev.ftb.mods.ftbquests.net.CopyChapterImageMessage(image, target, x, y).write(buf);
            new dev.ftb.mods.ftbquests.net.CopyChapterImageMessage(buf).handle(asIfSentBy(player));
        } finally {
            buf.release();
        }
    }

    // ------------------------------------------------------------------ server-side object creation

    public static dev.ftb.mods.ftbquests.quest.Chapter serverCreateChapter(
            ServerQuestFile file, long groupId, String title, net.minecraft.world.item.ItemStack icon) {
        var group = file.getBase(groupId) instanceof dev.ftb.mods.ftbquests.quest.ChapterGroup cg
                ? cg : file.getDefaultChapterGroup();
        String slug = uniqueChapterFilename(file, title);
        long newId = file.newID();
        var extra = new net.minecraft.nbt.CompoundTag();
        extra.putLong("group", group.id);
        var created = (dev.ftb.mods.ftbquests.quest.Chapter) file.create(
                newId, dev.ftb.mods.ftbquests.quest.QuestObjectType.CHAPTER, group.id, extra);
        var nbt = new net.minecraft.nbt.CompoundTag();
        created.writeData(nbt);
        nbt.putString("filename", slug);
        if (title != null && !title.isBlank()) nbt.putString("title", title);
        created.readData(nbt);
        if (icon != null && !icon.isEmpty()) created.setRawIcon(icon.copy());
        created.onCreated();
        file.refreshIDMap();
        file.clearCachedData();
        file.markDirty();
        var srv = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (srv != null) {
            new dev.ftb.mods.ftbquests.net.CreateObjectResponseMessage(created, extra).sendToAll(srv);
        }
        return created;
    }

    public static dev.ftb.mods.ftbquests.quest.QuestLink serverCreateQuestLink(
            ServerQuestFile file, dev.ftb.mods.ftbquests.quest.Chapter chapter, long targetQuestId, double x, double y) {
        long newId = file.newID();
        var extra = new net.minecraft.nbt.CompoundTag();
        var created = (dev.ftb.mods.ftbquests.quest.QuestLink) file.create(
                newId, dev.ftb.mods.ftbquests.quest.QuestObjectType.QUEST_LINK, chapter.id, extra);
        var nbt = new net.minecraft.nbt.CompoundTag();
        created.writeData(nbt);
        nbt.putString("linked_quest", String.format("%016X", targetQuestId));
        nbt.putDouble("x", x);
        nbt.putDouble("y", y);
        created.readData(nbt);
        created.onCreated();
        file.refreshIDMap();
        file.clearCachedData();
        file.markDirty();
        var srv = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (srv != null) {
            new dev.ftb.mods.ftbquests.net.CreateObjectResponseMessage(created, extra).sendToAll(srv);
        }
        return created;
    }

    public static dev.ftb.mods.ftbquests.quest.ChapterGroup serverCreateChapterGroup(ServerQuestFile file, String title) {
        long newId = file.newID();
        var extra = new net.minecraft.nbt.CompoundTag();
        var created = (dev.ftb.mods.ftbquests.quest.ChapterGroup) file.create(
                newId, dev.ftb.mods.ftbquests.quest.QuestObjectType.CHAPTER_GROUP, 0L, extra);
        var nbt = new net.minecraft.nbt.CompoundTag();
        created.writeData(nbt);
        if (title != null && !title.isBlank()) nbt.putString("title", title);
        created.readData(nbt);
        created.onCreated();
        file.refreshIDMap();
        file.clearCachedData();
        file.markDirty();
        var srv = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (srv != null) {
            new dev.ftb.mods.ftbquests.net.CreateObjectResponseMessage(created, extra).sendToAll(srv);
        }
        return created;
    }

    public static void serverMoveChapterToGroup(ServerQuestFile file, dev.ftb.mods.ftbquests.quest.Chapter chapter,
                                                dev.ftb.mods.ftbquests.quest.ChapterGroup targetGroup) {
        if (chapter == null || targetGroup == null || chapter.getGroup() == targetGroup) return;
        if (chapter.getGroup() != null) chapter.getGroup().removeChapter(chapter);
        targetGroup.addChapter(chapter);
        file.clearCachedData();
        file.markDirty();
        var srv = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (srv != null) {
            new dev.ftb.mods.ftbquests.net.ChangeChapterGroupResponseMessage(chapter.id, targetGroup.id).sendToAll(srv);
        }
    }

    public static void serverMoveChapterWithinGroup(ServerQuestFile file, long chapterId, boolean moveUp) {
        var ch = file.getChapter(chapterId);
        if (ch == null || ch.getGroup() == null) return;
        if (ch.getGroup().moveChapterWithinGroup(ch, moveUp)) {
            file.clearCachedData();
            file.markDirty();
            var srv = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
            if (srv != null) {
                new dev.ftb.mods.ftbquests.net.MoveChapterResponseMessage(chapterId, moveUp).sendToAll(srv);
            }
        }
    }

    public static void serverMoveChapterGroup(ServerQuestFile file, long groupId, boolean moveUp) {
        file.moveChapterGroup(groupId, moveUp);
    }

    public static void serverModifyObject(ServerQuestFile file, QuestObjectBase obj,
                                          java.util.function.Consumer<net.minecraft.nbt.CompoundTag> edit) {
        var t = new net.minecraft.nbt.CompoundTag();
        obj.writeData(t);
        edit.accept(t);
        obj.readData(t);
        obj.clearCachedData();
        file.clearCachedData();
        file.markDirty();
        var srv = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (srv != null) {
            new dev.ftb.mods.ftbquests.net.EditObjectResponseMessage(obj).sendToAll(srv);
        }
    }

    // ------------------------------------------------------------------ texts by language: 1.20.1 has just one text each

    /** Languages the quest book has texts in, and how many. Where texts have no language (1.20.1), empty. */
    public static java.util.Map<String, Integer> textLanguages(BaseQuestFile file) {
        return java.util.Map.of();
    }

    /** The language texts are shown and edited in here, then the one shown where that has no text. */
    public static List<String> shownLanguages(BaseQuestFile file) {
        return List.of();
    }

    public static void sendTexts(ServerQuestFile file, ServerPlayer player, java.util.Map<String, Integer> have) {
    }

    public static String titleIn(QuestObjectBase obj, String locale) {
        return obj.getRawTitle();
    }

    public static String subtitleIn(dev.ftb.mods.ftbquests.quest.Quest quest, String locale) {
        return quest.getRawSubtitle();
    }

    public static List<String> descriptionIn(dev.ftb.mods.ftbquests.quest.Quest quest, String locale) {
        return quest.getRawDescription();
    }

    /** Runs the object's texts through {@code replacer} ({@code locales} is for 1.21.1). Returns how many texts changed. */
    public static int serverReplaceObjectText(ServerQuestFile file, QuestObjectBase obj,
                                              Collection<String> locales,
                                              java.util.function.Function<String, String> replacer,
                                              boolean doTitle, boolean doSubtitle, boolean doDesc) {
        int changed = 0;
        if (doTitle && !obj.getRawTitle().isEmpty()) {
            String next = replacer.apply(obj.getRawTitle());
            if (!next.equals(obj.getRawTitle())) {
                obj.setRawTitle(next);
                changed++;
            }
        }
        if (obj instanceof dev.ftb.mods.ftbquests.quest.Quest q) {
            if (doSubtitle && !q.getRawSubtitle().isEmpty()) {
                String next = replacer.apply(q.getRawSubtitle());
                if (!next.equals(q.getRawSubtitle())) {
                    q.setRawSubtitle(next);
                    changed++;
                }
            }
            if (doDesc) {
                var desc = q.getRawDescription();
                boolean any = false;
                for (int i = 0; i < desc.size(); i++) {
                    String nl = replacer.apply(desc.get(i));
                    if (!nl.equals(desc.get(i))) {
                        desc.set(i, nl);
                        any = true;
                    }
                }
                if (any) changed++;
            }
        }
        if (changed > 0) {
            obj.clearCachedData();
            file.clearCachedData();
            file.markDirty();
            var srv = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
            if (srv != null) {
                new dev.ftb.mods.ftbquests.net.EditObjectResponseMessage(obj).sendToAll(srv);
            }
        }
        return changed;
    }

    private static String uniqueChapterFilename(ServerQuestFile file, String title) {
        String base = (title == null ? "" : title).toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9_]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty()) base = "chapter_" + Integer.toHexString(java.util.concurrent.ThreadLocalRandom.current().nextInt(0x1000, 0xFFFF));
        java.util.Set<String> used = new java.util.HashSet<>();
        file.forAllChapters(ch -> used.add(ch.getFilename()));
        if (!used.contains(base)) return base;
        int n = 2;
        while (used.contains(base + "_" + n)) n++;
        return base + "_" + n;
    }
}
