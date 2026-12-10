package com.questclusters.editor.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ChapterBundleTest {
    private static CompoundTag nbt(String s) throws Exception {
        return TagParser.parseTag(s);
    }

    private static CompoundTag chapter() throws Exception {
        return nbt("""
                {id:"00000000000000C1", quests:[
                  {id:"00000000000000D0", tasks:[{id:"00000000000000E0", item:{id:"minecraft:dirt"}}],
                   rewards:[{id:"00000000000000B0", type:"random", table_id:3888L}]},
                  {id:"00000000000000D1", dependencies:["00000000000000D0","0000000000000999"],
                   description:["{image:quest_clusters_editor:textures/pasted/clipboard_12.png width:10}"],
                   tasks:[{id:"00000000000000E1", item:"othermod:gear"}]}],
                 quest_links:[{id:"00000000000000A0", linked_quest:"00000000000000D0"},
                              {id:"00000000000000A1", linked_quest:"0000000000000999"}],
                 images:[{id:"00000000000000A2", image:"quest_enhance:textures/ftb/clipboard_3.png"}]}""");
    }

    @Test
    void collectsWhatTheChapterDefinesAndUses() throws Exception {
        CompoundTag clusters = nbt("{clusters:[{id:\"00000000000000F1\", members:[\"00000000000000D0\"], style:{icon:\"item:othermod:ruby[custom=1]\"}}]}");
        assertEquals(Set.of(0xC1L, 0xD0L, 0xD1L, 0xE0L, 0xE1L, 0xB0L, 0xA0L, 0xA1L, 0xA2L, 0xF1L),
                ChapterBundle.definedIds(chapter(), clusters));
        assertEquals(Set.of(3888L), ChapterBundle.rewardTables(chapter()));
        assertEquals(Set.of("minecraft:dirt", "othermod:gear"), ChapterBundle.items(chapter()));
        assertEquals(Set.of("othermod:ruby"), ChapterBundle.items(clusters));
        assertEquals(Set.of(new ChapterBundle.Image(false, "clipboard_12.png"), new ChapterBundle.Image(true, "clipboard_3.png")),
                ChapterBundle.images(chapter()));
    }

    @Test
    void remapsEverySpellingOfAnId() throws Exception {
        var ids = Map.of(0xD0L, 0x1234567890ABCDEFL, 0xA0L, 0x22L);
        CompoundTag t = nbt("""
                {dependencies:["00000000000000D0","00000000000000D1"], nodes:["q:d0","l:a0","q:d1","a:uuid"],
                 click:"change_page:00000000000000d0", quests:{"00000000000000D0":3},
                 table_id:208L, other:"100000000000000D0"}""");
        ChapterBundle.remap(t, ids);
        assertEquals(nbt("""
                {dependencies:["1234567890ABCDEF","00000000000000D1"], nodes:["q:1234567890abcdef","l:22","q:d1","a:uuid"],
                 click:"change_page:1234567890ABCDEF", quests:{"1234567890ABCDEF":3},
                 table_id:208L, other:"100000000000000D0"}"""), t);
    }

    @Test
    void picksAndRemovesTranslationsByOwner() throws Exception {
        CompoundTag table = nbt("""
                {"quest.00000000000000D0.title":"A", "task.00000000000000E0.title":"B",
                 "quest.00000000000000D9.title":"C", "file.0000000000000001.title":"Book"}""");
        CompoundTag picked = new CompoundTag();
        ChapterBundle.copyTranslations(table, Set.of(0xD0L, 0xE0L), picked);
        assertEquals(Set.of("quest.00000000000000D0.title", "task.00000000000000E0.title"), picked.getAllKeys());
        ChapterBundle.removeTranslations(table, Set.of(0xD0L, 0xE0L));
        assertEquals(Set.of("quest.00000000000000D9.title", "file.0000000000000001.title"), table.getAllKeys());
    }

    @Test
    void dropsReferencesThatLeadNowhere() throws Exception {
        CompoundTag c = chapter();
        var dropped = ChapterBundle.dropMissing(c, id -> id != 0x999L);
        assertEquals(new ChapterBundle.Dropped(1, 1), dropped);
        assertEquals(1, c.getList("quests", 10).getCompound(1).getList("dependencies", 8).size());
        assertEquals(1, c.getList("quest_links", 10).size());
    }
}
