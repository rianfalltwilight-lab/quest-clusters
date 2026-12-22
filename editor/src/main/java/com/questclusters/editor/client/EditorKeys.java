package com.questclusters.editor.client;

import com.questclusters.client.gui.ScreenKeys;
import com.questclusters.editor.client.gui.LayersPanel;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;

/** {@link ScreenKeys}, also knowing the filter box of the Layers panel (not one of FTB Library's text boxes). */
public final class EditorKeys {
    private EditorKeys() {
    }

    /** The canvas has the keyboard: nothing is open on top of it and no text box is in use. */
    public static boolean onCanvas(QuestScreen screen) {
        return ScreenKeys.onCanvas(screen) && !LayersPanel.isSearchFocused();
    }
}
