package com.questclusters.platform;

import dev.architectury.networking.NetworkManager;
import dev.ftb.mods.ftbquests.integration.PermissionsHelper;
import dev.ftb.mods.ftbquests.net.DeleteObjectMessage;
import dev.ftb.mods.ftbquests.net.EditObjectMessage;
import dev.ftb.mods.ftbquests.net.MoveMovableMessage;
import dev.ftb.mods.ftbquests.quest.BaseQuestFile;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.QuestObjectBase;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** FTB Quests calls whose form differs between its 1.21.1 (2101) and 1.20.1 (2001) versions. */
public final class Ftbq {
    private Ftbq() {
    }

    public static Optional<ServerQuestFile> server() {
        return ServerQuestFile.getInstance();
    }

    /** May edit the quest book right now (editor permission and edit mode). */
    public static boolean canEdit(ServerPlayer player) {
        return PermissionsHelper.canPlayerEdit(player);
    }

    /** Has the editor permission (edit mode may be off). */
    public static boolean isEditor(ServerPlayer player) {
        return PermissionsHelper.hasEditorPermission(player);
    }

    public static void setEditMode(ServerQuestFile file, ServerPlayer player, boolean on) {
        file.getOrCreateTeamData(player).setPlayerEditMode(player, on);
    }

    // ------------------------------------------------------------------ client → server requests

    public static void delete(Collection<Long> ids) {
        NetworkManager.sendToServer(new DeleteObjectMessage(List.copyOf(ids)));
    }

    public static void sendEdit(QuestObjectBase o) {
        NetworkManager.sendToServer(EditObjectMessage.forQuestObject(o));
    }

    /** Objects in one of FTB Quests' packets; it leaves out all further ones without a word. */
    private static final int PER_PACKET = 32;

    /** As {@link #sendEdit}; each 32 objects are one undo step. */
    public static void sendEdits(Collection<? extends QuestObjectBase> objects) {
        for (var part : com.google.common.collect.Iterables.partition(objects, PER_PACKET)) {
            NetworkManager.sendToServer(EditObjectMessage.forQuestObjects(part));
        }
    }

    public static void requestMove(Movable m, long chapterId, double x, double y) {
        NetworkManager.sendToServer(new MoveMovableMessage(m.getMovableID(), chapterId, x, y));
    }

    // ------------------------------------------------------------------ objects

    /** Quest, quest link or chapter image with this id. */
    public static Movable movable(BaseQuestFile file, long id) {
        return file.getBase(id) instanceof Movable m ? m : null;
    }

    public static ChapterImage image(BaseQuestFile file, long id) {
        return file.getBase(id) instanceof ChapterImage img ? img : null;
    }

    public static long id(ChapterImage img) {
        return img.id;
    }

    /** The image's click action data (Quest Enhance stores its canvas elements there). */
    public static String clickData(ChapterImage img) {
        return img.getClickAction().actionData();
    }

    /** Registries for reading item stacks from NBT (none needed on 1.20.1). */
    public static HolderLookup.Provider registries(BaseQuestFile file) {
        return file.holderLookup();
    }

    /** The chapter's file name, e.g. "getting_started.snbt" (empty before it was saved). */
    public static Optional<String> chapterFileName(dev.ftb.mods.ftbquests.quest.Chapter chapter) {
        return chapter.getPath().map(p -> p.getFileName().toString());
    }

    /** Edits the quest's description lines (current language) and saves them through FTB Quests. */
    public static void editDescription(dev.ftb.mods.ftbquests.quest.Quest quest, java.util.function.Consumer<java.util.List<String>> edit) {
        quest.modifyTranslatableListValue(dev.ftb.mods.ftbquests.quest.translation.TranslationKey.QUEST_DESC, edit);
    }

    /** The object's title is missing in the book's current language (falls back to another one). */
    public static boolean missingTitleTranslation(BaseQuestFile file, QuestObjectBase o) {
        return file.getTranslationManager().hasMissingTranslation(o, dev.ftb.mods.ftbquests.quest.translation.TranslationKey.TITLE);
    }

    // ------------------------------------------------------------------ editing objects from the client

    /** Saves an object's data (with registries on 1.21.1). */
    public static void write(QuestObjectBase o, net.minecraft.nbt.CompoundTag tag) {
        o.writeData(tag, o.getQuestFile().holderLookup());
    }

    public static void read(QuestObjectBase o, net.minecraft.nbt.CompoundTag tag) {
        o.readData(tag, o.getQuestFile().holderLookup());
    }

    /** Asks the server to create a new object (a task, ...). */
    public static void create(QuestObjectBase o) {
        NetworkManager.sendToServer(dev.ftb.mods.ftbquests.net.CreateObjectMessage.requestCreation(o));
    }

    /** As {@link #create}; each 32 objects are one undo step. */
    public static void createAll(Collection<? extends QuestObjectBase> objects) {
        for (var part : com.google.common.collect.Iterables.partition(objects, PER_PACKET)) {
            NetworkManager.sendToServer(dev.ftb.mods.ftbquests.net.CreateObjectMessage.requestCreation(part, false));
        }
    }

    /** A new chapter image from saved data, and Quest Enhance element data for its click (null: none). */
    public static ChapterImage newImage(dev.ftb.mods.ftbquests.quest.Chapter chapter, net.minecraft.nbt.CompoundTag data, String element) {
        ChapterImage img = new ChapterImage(0L, chapter);
        if (element != null) data.putString("click_action", "none:" + element);
        img.readData(data, chapter.getQuestFile().holderLookup());
        return img;
    }

    /** Asks the server to add the image; {@code openEditor}: then open its settings. */
    public static void createImage(ChapterImage img, boolean openEditor) {
        NetworkManager.sendToServer(dev.ftb.mods.ftbquests.net.CreateObjectMessage.requestCreation(img, openEditor));
    }

    /** Changes an image through its saved data and sends it to the server. */
    public static void editImage(ChapterImage img, java.util.function.Consumer<net.minecraft.nbt.CompoundTag> change) {
        var t = new net.minecraft.nbt.CompoundTag();
        img.writeData(t, img.getQuestFile().holderLookup());
        change.accept(t);
        img.readData(t, img.getQuestFile().holderLookup());
        sendEdit(img);
    }

    /** Replaces the image's Quest Enhance element data. */
    public static void setElement(ChapterImage img, String element) {
        editImage(img, t -> t.putString("click_action", "none:" + element));
    }

    public static void copyImage(long imageId, dev.ftb.mods.ftbquests.quest.Chapter target, double x, double y) {
        NetworkManager.sendToServer(new dev.ftb.mods.ftbquests.net.CopyChapterImageMessage(imageId, target.id, x, y));
    }

    /** The quest object or chapter image with this id, or null (chapter images are not quest objects on 1.20.1). */
    public static Object lookup(BaseQuestFile file, long id) {
        Object o = file.getBase(id);
        return o != null ? o : image(file, id);
    }

    /** Sends a player FTB Quests' full data of their team again. */
    public static void syncTeamData(ServerPlayer player, dev.ftb.mods.ftbquests.quest.TeamData td) {
        dev.architectury.networking.NetworkManager.sendToPlayer(player, new dev.ftb.mods.ftbquests.net.SyncTeamDataMessage(td));
    }

    // ------------------------------------------------------------------ copies made by the server

    /** What FTB Quests does when the player asks for a copy, now instead of when a packet arrives. */
    private static NetworkManager.PacketContext asIfSentBy(ServerPlayer player) {
        return new NetworkManager.PacketContext() {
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

            @Override
            public net.minecraft.core.RegistryAccess registryAccess() {
                return player.registryAccess();
            }
        };
    }

    public static void serverCopyQuest(ServerPlayer player, dev.ftb.mods.ftbquests.quest.Quest quest,
                                       dev.ftb.mods.ftbquests.quest.Chapter target, double x, double y, boolean withDeps) {
        dev.ftb.mods.ftbquests.net.CopyQuestMessage.handle(
                new dev.ftb.mods.ftbquests.net.CopyQuestMessage(quest.id, target.id, x, y, withDeps), asIfSentBy(player));
    }

    public static void serverCopyImage(ServerPlayer player, ChapterImage image,
                                       dev.ftb.mods.ftbquests.quest.Chapter target, double x, double y) {
        dev.ftb.mods.ftbquests.net.CopyChapterImageMessage.handle(
                new dev.ftb.mods.ftbquests.net.CopyChapterImageMessage(image.id, target.id, x, y), asIfSentBy(player));
    }

    // ------------------------------------------------------------------ server-side object creation

    public static dev.ftb.mods.ftbquests.quest.Chapter serverCreateChapter(
            ServerQuestFile file, long groupId, String title, net.minecraft.world.item.ItemStack icon) {
        var group = file.getBase(groupId) instanceof dev.ftb.mods.ftbquests.quest.ChapterGroup cg
                ? cg : file.getDefaultChapterGroup();
        String slug = uniqueChapterFilename(file, title);
        var proto = new dev.ftb.mods.ftbquests.quest.Chapter(0L, file, group, slug);
        if (icon != null && !icon.isEmpty()) proto.setRawIcon(icon.copy());
        long newId = file.newID();
        file.getHistoryStack().addAndApply(file, new dev.ftb.mods.ftbquests.quest.history.events.CreateQuestObjects(
                List.of(dev.ftb.mods.ftbquests.quest.history.CreateOrDeleteRecord.ofQuestObject(proto).withNewID(newId)), null));
        var created = file.getChapter(newId);
        if (created != null && title != null && !title.isBlank()) {
            dev.ftb.mods.ftbquests.quest.history.events.UpdateTranslation.create(
                    file, created, file.getFallbackLocale(),
                    dev.ftb.mods.ftbquests.quest.translation.TranslationKey.TITLE,
                    com.mojang.datafixers.util.Either.left(title)
            ).ifPresent(e -> file.getHistoryStack().addAndApply(file, e));
        }
        return created;
    }

    public static dev.ftb.mods.ftbquests.quest.QuestLink serverCreateQuestLink(
            ServerQuestFile file, dev.ftb.mods.ftbquests.quest.Chapter chapter, long targetQuestId, double x, double y) {
        var proto = new dev.ftb.mods.ftbquests.quest.QuestLink(0L, chapter, targetQuestId);
        proto.setPosition(x, y);
        long newId = file.newID();
        file.getHistoryStack().addAndApply(file, new dev.ftb.mods.ftbquests.quest.history.events.CreateQuestObjects(
                List.of(dev.ftb.mods.ftbquests.quest.history.CreateOrDeleteRecord.ofQuestObject(proto).withNewID(newId)), null));
        return file.getBase(newId) instanceof dev.ftb.mods.ftbquests.quest.QuestLink ql ? ql : null;
    }

    public static dev.ftb.mods.ftbquests.quest.ChapterGroup serverCreateChapterGroup(ServerQuestFile file, String title) {
        var proto = new dev.ftb.mods.ftbquests.quest.ChapterGroup(0L, file);
        long newId = file.newID();
        file.getHistoryStack().addAndApply(file, new dev.ftb.mods.ftbquests.quest.history.events.CreateQuestObjects(
                List.of(dev.ftb.mods.ftbquests.quest.history.CreateOrDeleteRecord.ofQuestObject(proto).withNewID(newId)), null));
        var created = file.getChapterGroup(newId);
        if (created != null && !created.isDefaultGroup() && title != null && !title.isBlank()) {
            dev.ftb.mods.ftbquests.quest.history.events.UpdateTranslation.create(
                    file, created, file.getFallbackLocale(),
                    dev.ftb.mods.ftbquests.quest.translation.TranslationKey.TITLE,
                    com.mojang.datafixers.util.Either.left(title)
            ).ifPresent(e -> file.getHistoryStack().addAndApply(file, e));
        }
        return created;
    }

    public static void serverMoveChapterToGroup(ServerQuestFile file, dev.ftb.mods.ftbquests.quest.Chapter chapter,
                                                dev.ftb.mods.ftbquests.quest.ChapterGroup targetGroup) {
        if (chapter == null || targetGroup == null || chapter.getGroup() == targetGroup) return;
        long oldGroupId = chapter.getGroup() != null ? chapter.getGroup().id : file.getDefaultChapterGroup().id;
        file.getHistoryStack().addAndApply(file,
                new dev.ftb.mods.ftbquests.quest.history.events.MoveChapterAcrossGroup(chapter.id, oldGroupId, targetGroup.id));
    }

    public static void serverMoveChapterWithinGroup(ServerQuestFile file, long chapterId, boolean moveUp) {
        file.getHistoryStack().addAndApply(file,
                new dev.ftb.mods.ftbquests.quest.history.events.MoveChapterWithinGroup(chapterId, moveUp));
    }

    public static void serverMoveChapterGroup(ServerQuestFile file, long groupId, boolean moveUp) {
        file.getHistoryStack().addAndApply(file,
                new dev.ftb.mods.ftbquests.quest.history.events.MoveChapterGroup(groupId, moveUp));
    }

    public static void serverModifyObject(ServerQuestFile file, QuestObjectBase obj,
                                          java.util.function.Consumer<net.minecraft.nbt.CompoundTag> edit) {
        var t = new net.minecraft.nbt.CompoundTag();
        obj.writeData(t, file.holderLookup());
        edit.accept(t);
        dev.ftb.mods.ftbquests.quest.history.events.ModifyQuestObjects.fromEditRecords(
                file, List.of(new dev.ftb.mods.ftbquests.quest.history.EditRecord(obj.id, obj.getObjectType(), obj.getTitle(), t))
        ).ifPresent(m -> file.getHistoryStack().addAndApply(file, m));
    }

    // ------------------------------------------------------------------ texts by language

    private static java.util.Map<String, dev.ftb.mods.ftbquests.quest.translation.TranslationTable> tables(BaseQuestFile file) {
        return ((com.questclusters.mixin.neoforge.TranslationManagerAccessor) file.getTranslationManager()).quest_clusters$getTables();
    }

    /**
     * Languages the quest book has texts in, and how many. On a client: those it was sent (its own, the fallback and
     * English when it joins; all of them after {@link #sendTexts}). Where texts have no language (1.20.1), empty.
     */
    public static java.util.Map<String, Integer> textLanguages(BaseQuestFile file) {
        java.util.Map<String, Integer> out = new java.util.TreeMap<>();
        tables(file).forEach((locale, table) -> {
            if (table.size() > 0) out.put(locale, table.size());
        });
        return out;
    }

    /** The language texts are shown and edited in here, then the one shown where that has no text. */
    public static List<String> shownLanguages(BaseQuestFile file) {
        return List.of(file.getLocale(), file.getFallbackLocale());
    }

    /** Sends the player the texts of every language they do not have completely ({@code have}: their textLanguages). */
    public static void sendTexts(ServerQuestFile file, ServerPlayer player, java.util.Map<String, Integer> have) {
        textLanguages(file).forEach((locale, size) -> {
            if (!size.equals(have.get(locale))) file.getTranslationManager().sendTableToPlayer(player, locale);
        });
    }

    /** The title in one language, without falling back to another; "" if it has none. */
    public static String titleIn(QuestObjectBase obj, String locale) {
        return textIn(obj, locale, dev.ftb.mods.ftbquests.quest.translation.TranslationKey.TITLE);
    }

    public static String subtitleIn(dev.ftb.mods.ftbquests.quest.Quest quest, String locale) {
        return textIn(quest, locale, dev.ftb.mods.ftbquests.quest.translation.TranslationKey.QUEST_SUBTITLE);
    }

    public static List<String> descriptionIn(dev.ftb.mods.ftbquests.quest.Quest quest, String locale) {
        return quest.getQuestFile().getTranslationManager()
                .getEntry(quest, locale, dev.ftb.mods.ftbquests.quest.translation.TranslationKey.QUEST_DESC).right().orElse(List.of());
    }

    private static String textIn(QuestObjectBase obj, String locale, dev.ftb.mods.ftbquests.quest.translation.TranslationKey key) {
        return obj.getQuestFile().getTranslationManager().getEntry(obj, locale, key).left().orElse("");
    }

    /** Runs the object's texts in exactly these languages through {@code replacer}. Returns how many texts changed. */
    public static int serverReplaceObjectText(ServerQuestFile file, QuestObjectBase obj, Collection<String> locales,
                                              java.util.function.Function<String, String> replacer,
                                              boolean doTitle, boolean doSubtitle, boolean doDesc) {
        int changed = 0;
        for (String locale : locales) {
            if (doTitle && replaceText(file, obj, locale, dev.ftb.mods.ftbquests.quest.translation.TranslationKey.TITLE,
                    titleIn(obj, locale), replacer)) {
                changed++;
            }
            if (!(obj instanceof dev.ftb.mods.ftbquests.quest.Quest quest)) continue;
            if (doSubtitle && replaceText(file, obj, locale, dev.ftb.mods.ftbquests.quest.translation.TranslationKey.QUEST_SUBTITLE,
                    subtitleIn(quest, locale), replacer)) {
                changed++;
            }
            if (doDesc) {
                List<String> old = descriptionIn(quest, locale);
                List<String> lines = new java.util.ArrayList<>(old.size());
                for (String line : old) lines.add(replacer.apply(line));
                if (!lines.equals(old)) {
                    dev.ftb.mods.ftbquests.quest.history.events.UpdateTranslation.create(file, obj, locale,
                            dev.ftb.mods.ftbquests.quest.translation.TranslationKey.QUEST_DESC, com.mojang.datafixers.util.Either.right(lines)
                    ).ifPresent(e -> file.getHistoryStack().addAndApply(file, e));
                    changed++;
                }
            }
        }
        return changed;
    }

    private static boolean replaceText(ServerQuestFile file, QuestObjectBase obj, String locale,
                                       dev.ftb.mods.ftbquests.quest.translation.TranslationKey key, String old,
                                       java.util.function.Function<String, String> replacer) {
        if (old.isEmpty()) return false;
        String next = replacer.apply(old);
        if (next.equals(old)) return false;
        dev.ftb.mods.ftbquests.quest.history.events.UpdateTranslation.create(file, obj, locale, key,
                com.mojang.datafixers.util.Either.left(next)).ifPresent(e -> file.getHistoryStack().addAndApply(file, e));
        return true;
    }

    private static String uniqueChapterFilename(ServerQuestFile file, String title) {
        String base = (title == null ? "" : title).toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9_]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty()) base = "chapter_" + Integer.toHexString(java.util.concurrent.ThreadLocalRandom.current().nextInt(0x1000, 0xFFFF));
        java.util.Set<String> used = new java.util.HashSet<>();
        file.forAllChapters(ch -> chapterFileName(ch)
                .map(n -> n.endsWith(".snbt") ? n.substring(0, n.length() - 5) : n)
                .ifPresent(used::add));
        if (!used.contains(base)) return base;
        int n = 2;
        while (used.contains(base + "_" + n)) n++;
        return base + "_" + n;
    }
}
