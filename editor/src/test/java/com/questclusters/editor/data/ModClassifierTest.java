package com.questclusters.editor.data;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ModClassifierTest {

    @Test
    void prioritizesContentModsOverVanillaRewardsAndFrameworkNamespaces() {
        // Quest requiring a Mekanism machine, using an FTB custom icon wrapper, and rewarding vanilla diamonds
        assertEquals("mekanism", ModClassifier.pickPrimaryNamespace(
                List.of("mekanism"),
                "ftbquests",
                List.of("minecraft", "minecraft")
        ));

        // Quest with two Create tasks and one AE2 task -> Create wins by task weight (6 vs 3)
        assertEquals("create", ModClassifier.pickPrimaryNamespace(
                List.of("create", "ae2", "create"),
                "minecraft",
                List.of("ae2")
        ));

        // Pure vanilla quest
        assertEquals("minecraft", ModClassifier.pickPrimaryNamespace(
                List.of("minecraft"),
                "",
                List.of()
        ));

        // Pure checkmark / XP quest with no item or entity namespace
        assertEquals("misc", ModClassifier.pickPrimaryNamespace(
                List.of("ftbquests"),
                "quest_clusters_editor",
                List.of()
        ));
    }
}
