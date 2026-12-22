package com.questclusters.editor.data;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Phase3RefactorTest {

    @Test
    void textReplaceHandlesCaseInsensitiveAndSelfContainingReplacementsSafely() {
        var r1 = BatchReplaceEngine.replaceText("Copper Coin x10 and copper coin x5", "copper coin", "Silver Coin", false);
        assertEquals(2, r1.replacements());
        assertEquals("Silver Coin x10 and Silver Coin x5", r1.text());

        // Case-sensitive
        var r2 = BatchReplaceEngine.replaceText("Copper Coin and copper coin", "Copper", "Gold", true);
        assertEquals(1, r2.replacements());
        assertEquals("Gold Coin and copper coin", r2.text());

        // Replacement containing needle must not infinite-loop
        var r3 = BatchReplaceEngine.replaceText("Tier 1 -> Tier 1", "Tier 1", "Tier 1 (Legacy)", true);
        assertEquals(2, r3.replacements());
        assertEquals("Tier 1 (Legacy) -> Tier 1 (Legacy)", r3.text());
    }

    @Test
    void clusterIconItemReplacementPreservesComponentsAndNormalizesDefaultNamespace() {
        assertEquals("item:minecraft:gold_ingot",
                BatchReplaceEngine.replaceClusterIconItem("item:copper_ingot", "minecraft:copper_ingot", "gold_ingot"));
        assertEquals("item:mekanism:ingot_osmium{CustomModelData:3}",
                BatchReplaceEngine.replaceClusterIconItem("item:minecraft:iron_ingot{CustomModelData:3}",
                        "iron_ingot", "mekanism:ingot_osmium"));
        assertNull(BatchReplaceEngine.replaceClusterIconItem("minecraft:textures/item/apple.png", "apple", "golden_apple"));
    }

    @Test
    void swapPlannerReachesExactTargetOrderWithMinimalMoveUpSteps() {
        List<Long> start = List.of(10L, 20L, 30L, 40L);
        List<Long> desired = List.of(40L, 10L, 30L, 20L);

        List<BatchReplaceEngine.SwapStep> steps = BatchReplaceEngine.planSwapsToOrder(start, desired);
        List<Long> sim = new ArrayList<>(start);
        for (var s : steps) {
            int idx = sim.indexOf(s.id());
            assertTrue(s.moveUp() && idx > 0);
            long prev = sim.get(idx - 1);
            sim.set(idx - 1, s.id());
            sim.set(idx, prev);
        }
        assertEquals(desired, sim);
        assertTrue(BatchReplaceEngine.planSwapsToOrder(desired, desired).isEmpty());
    }

    @Test
    void ignoringCaseKeepsPositionsWithSpecialLetters() {
        // "İ" is one character, its lower case two: positions in a lower-cased copy do not fit the original
        var r = BatchReplaceEngine.replaceText("İİİ Copper, İ COPPER!", "copper", "Tin", false);
        assertEquals("İİİ Tin, İ Tin!", r.text());
        assertEquals(2, r.replacements());
        assertEquals("İİİİİ x", BatchReplaceEngine.replaceText("İİİİİ y", "Y", "x", false).text());
        assertEquals("铜锭 a", BatchReplaceEngine.replaceText("铁锭 a", "铁锭", "铜锭", false).text());
        assertEquals("aa", BatchReplaceEngine.replaceText("aaa", "aa", "a", true).text());
    }
}
