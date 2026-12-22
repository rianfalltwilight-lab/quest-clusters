package com.questclusters.editor.data;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Editor data of objects that are missing because FTB Quests could not read their chapter file. It is out of play
 * (nothing shows or edits it), but goes back into the files it came from with every save, so it is still there when
 * the chapter can be read again.
 */
public final class HeldExtras {
    /** Chapter id of the file → what belongs back into that file. */
    private final Map<Long, BookExtras> files = new LinkedHashMap<>();

    /**
     * Moves the data of missing objects out of {@code b}.
     *
     * @param home quest or image id → id of the chapter whose file it was read from
     */
    public static HeldExtras take(BookExtras b, Map<Long, Long> home, LongPredicate chapter, LongPredicate quest, LongPredicate image) {
        HeldExtras h = new HeldExtras();
        b.chapters.entrySet().removeIf(e -> {
            long id = e.getKey();
            if (!chapter.test(id)) {
                h.file(id).chapters.put(id, e.getValue());
                return true;
            }
            e.getValue().prerequisites.removeIf(q -> !quest.test(q) && h.file(id).editChapter(id).prerequisites.add(q));
            return false;
        });
        b.quests.entrySet().removeIf(e -> {
            if (quest.test(e.getKey()) || !home.containsKey(e.getKey())) return false;
            h.file(home.get(e.getKey())).quests.put(e.getKey(), e.getValue());
            return true;
        });
        b.excludedImages.removeIf(id -> !image.test(id) && home.containsKey(id) && h.file(home.get(id)).excludedImages.add(id));
        return h;
    }

    private BookExtras file(long chapter) {
        return files.computeIfAbsent(chapter, k -> new BookExtras());
    }

    public Set<Long> chapters() {
        return files.keySet();
    }

    public boolean isEmpty() {
        return files.isEmpty();
    }

    /** What to write for this chapter: the current data plus what is held for it. */
    public ChapterExtras merge(long chapter, ChapterExtras current) {
        BookExtras f = files.get(chapter);
        ChapterExtras held = f == null ? null : f.chapters.get(chapter);
        if (held == null) return current;
        if (current == null) return held;
        ChapterExtras c = current.copy();
        held.prerequisites.stream().filter(q -> !c.prerequisites.contains(q)).forEach(c.prerequisites::add);
        return c;
    }

    public Map<Long, QuestExtras> merge(long chapter, Map<Long, QuestExtras> current) {
        BookExtras f = files.get(chapter);
        if (f == null || f.quests.isEmpty()) return current;
        Map<Long, QuestExtras> all = new LinkedHashMap<>(f.quests);
        all.putAll(current);
        return all;
    }

    public Collection<Long> merge(long chapter, List<Long> current) {
        BookExtras f = files.get(chapter);
        if (f == null || f.excludedImages.isEmpty()) return current;
        Set<Long> all = new java.util.LinkedHashSet<>(current);
        all.addAll(f.excludedImages);
        return all;
    }
}
