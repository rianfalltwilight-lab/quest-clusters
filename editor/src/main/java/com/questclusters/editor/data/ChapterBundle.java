package com.questclusters.editor.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a chapter export has to know about the quest book's NBT: which ids the chapter defines, what it refers to,
 * and how to give it new ids. No game or file access, so all of it is unit tested.
 */
public final class ChapterBundle {
    /** A full FTB Quests id inside any text (dependencies, lang keys, "change_page" links, task settings). */
    private static final Pattern ID = Pattern.compile("(?<![0-9A-Fa-f])[0-9A-Fa-f]{16}(?![0-9A-Fa-f])");
    private static final Pattern PASTED = Pattern.compile(
            "(quest_clusters_editor:textures/pasted|quest_enhance:textures/ftb)/(clipboard_[0-9]+\\.png)");
    /** Rewards name their reward table by number; tables are shared between chapters and keep their id. */
    private static final String TABLE_ID = "table_id";

    private ChapterBundle() {
    }

    /** A pasted image the chapter shows: {@code legacy} ones live in Quest Enhance's old folder. */
    public record Image(boolean legacy, String file) {
    }

    /** What {@link #dropMissing} removed. */
    public record Dropped(int dependencies, int links) {
    }

    private static List<CompoundTag> compounds(CompoundTag t, String key) {
        List<CompoundTag> out = new ArrayList<>();
        ListTag l = t.getList(key, Tag.TAG_COMPOUND);
        for (int i = 0; i < l.size(); i++) out.add(l.getCompound(i));
        return out;
    }

    private static void addId(Set<Long> out, CompoundTag t) {
        Long id = NodeKeys.parseHex(t.getString("id"));
        if (id != null && id != 0L) out.add(id);
    }

    /** Ids of everything that belongs to the chapter: the chapter, quests, tasks, rewards, links, images, clusters. */
    public static Set<Long> definedIds(CompoundTag chapter, CompoundTag clusters) {
        Set<Long> out = new LinkedHashSet<>();
        addId(out, chapter);
        for (CompoundTag q : compounds(chapter, "quests")) {
            addId(out, q);
            compounds(q, "tasks").forEach(t -> addId(out, t));
            compounds(q, "rewards").forEach(r -> addId(out, r));
        }
        compounds(chapter, "quest_links").forEach(l -> addId(out, l));
        compounds(chapter, "images").forEach(i -> addId(out, i));
        if (clusters != null) compounds(clusters, "clusters").forEach(c -> addId(out, c));
        return out;
    }

    /** Reward tables the chapter's rewards use. */
    public static Set<Long> rewardTables(Tag tag) {
        Set<Long> out = new LinkedHashSet<>();
        walk(tag, "", (key, t) -> {
            if (key.equals(TABLE_ID) && t instanceof NumericTag n && n.getAsLong() != 0L) out.add(n.getAsLong());
        });
        return out;
    }

    /** Item ids of tasks, rewards, table entries and cluster item icons. */
    public static Set<String> items(Tag tag) {
        Set<String> out = new LinkedHashSet<>();
        walk(tag, "", (key, t) -> {
            if (key.equals("icon") && t instanceof StringTag st && st.getAsString().startsWith("item:")) {
                String body = st.getAsString().substring(5).strip();
                int cut = body.length();
                for (int i = 0; i < body.length(); i++) {
                    char c = body.charAt(i);
                    if (c == ' ' || c == '[' || c == '{') {
                        cut = i;
                        break;
                    }
                }
                String item = body.substring(0, cut);
                if (item.indexOf(':') > 0) out.add(item);
                return;
            }
            if (!key.equals("item")) return;
            String id = t instanceof CompoundTag c ? c.getString("id") : t instanceof StringTag ? t.getAsString() : "";
            for (String word : id.split(" ")) {
                if (word.indexOf(':') > 0) {
                    out.add(word);
                    break;
                }
            }
        });
        return out;
    }

    /** Pasted images referred to anywhere (descriptions, image elements, icons, backgrounds). */
    public static Set<Image> images(Tag tag) {
        Set<Image> out = new LinkedHashSet<>();
        walk(tag, "", (key, t) -> {
            if (!(t instanceof StringTag)) return;
            Matcher m = PASTED.matcher(t.getAsString());
            while (m.find()) out.add(new Image(m.group(1).startsWith("quest_enhance"), m.group(2)));
        });
        return out;
    }

    private interface Visitor {
        void visit(String key, Tag tag);
    }

    /** Every tag under {@code tag} with the compound key it (or the list holding it) is stored at. */
    private static void walk(Tag tag, String key, Visitor visitor) {
        visitor.visit(key, tag);
        if (tag instanceof CompoundTag c) {
            for (String k : c.getAllKeys()) walk(c.get(k), k, visitor);
        } else if (tag instanceof ListTag l) {
            for (Tag e : l) walk(e, key, visitor);
        }
    }

    /** The object a translation key ("quest.&lt;hex&gt;.title") belongs to, or null. */
    public static Long translationOwner(String key) {
        String[] parts = key.split("\\.");
        return parts.length >= 3 && parts[1].length() == 16 ? NodeKeys.parseHex(parts[1]) : null;
    }

    /** Copies the translations of these objects from {@code table} into {@code into}. */
    public static void copyTranslations(CompoundTag table, Set<Long> owners, CompoundTag into) {
        for (String key : table.getAllKeys()) {
            Long owner = translationOwner(key);
            if (owner != null && owners.contains(owner)) into.put(key, table.get(key).copy());
        }
    }

    public static void removeTranslations(CompoundTag table, Set<Long> owners) {
        for (String key : new ArrayList<>(table.getAllKeys())) {
            Long owner = translationOwner(key);
            if (owner != null && owners.contains(owner)) table.remove(key);
        }
    }

    // ------------------------------------------------------------------ new ids

    /** Rewrites every reference to a mapped id, in place: values, node keys ("q:d1") and compound keys. */
    public static void remap(CompoundTag tag, Map<Long, Long> ids) {
        for (String key : new ArrayList<>(tag.getAllKeys())) {
            Tag value = key.equals(TABLE_ID) ? tag.get(key) : remapped(tag.get(key), ids);
            String newKey = remap(key, ids);
            if (!newKey.equals(key)) tag.remove(key);
            tag.put(newKey, value);
        }
    }

    private static Tag remapped(Tag tag, Map<Long, Long> ids) {
        if (tag instanceof CompoundTag c) {
            remap(c, ids);
        } else if (tag instanceof ListTag l) {
            for (int i = 0; i < l.size(); i++) {
                Tag old = l.get(i), now = remapped(old, ids);
                if (now != old) l.set(i, now);
            }
        } else if (tag instanceof StringTag s) {
            String now = remap(s.getAsString(), ids);
            if (!now.equals(s.getAsString())) return StringTag.valueOf(now);
        }
        return tag;
    }

    public static String remap(String text, Map<Long, Long> ids) {
        Long node = NodeKeys.objectId(text);
        if (node != null) {
            Long now = ids.get(node);
            if (now == null) return text;
            return text.charAt(0) == 'q' ? NodeKeys.quest(now) : NodeKeys.link(now);
        }
        Matcher m = ID.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            Long now = ids.get(Long.parseUnsignedLong(m.group(), 16));
            m.appendReplacement(out, now == null ? m.group() : NodeKeys.hex(now));
        }
        return m.appendTail(out).toString();
    }

    // ------------------------------------------------------------------ references that lead nowhere

    /**
     * Removes dependencies and quest links that point to objects the target book does not have.
     *
     * @param exists whether an id is present after the import (in the chapter itself or elsewhere in the book)
     */
    public static Dropped dropMissing(CompoundTag chapter, LongPredicate exists) {
        int dependencies = 0, links = 0;
        for (CompoundTag q : compounds(chapter, "quests")) {
            if (!q.contains("dependencies")) continue;
            ListTag old = q.getList("dependencies", Tag.TAG_STRING), kept = new ListTag();
            for (Tag d : old) {
                Long id = NodeKeys.parseHex(d.getAsString());
                if (id != null && exists.test(id)) kept.add(d);
                else dependencies++;
            }
            if (kept.size() != old.size()) q.put("dependencies", kept);
        }
        if (chapter.contains("quest_links")) {
            ListTag old = chapter.getList("quest_links", Tag.TAG_COMPOUND), kept = new ListTag();
            for (int i = 0; i < old.size(); i++) {
                Long id = NodeKeys.parseHex(old.getCompound(i).getString("linked_quest"));
                if (id != null && exists.test(id)) kept.add(old.get(i));
                else links++;
            }
            if (links > 0) chapter.put("quest_links", kept);
        }
        return new Dropped(dependencies, links);
    }
}
