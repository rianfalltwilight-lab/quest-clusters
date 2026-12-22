package com.questclusters.client.gui;

import com.questclusters.mixin.client.BaseScreenAccessor;
import dev.ftb.mods.ftblibrary.ui.BaseScreen;
import dev.ftb.mods.ftblibrary.ui.IFocusableWidget;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;

/**
 * Whether a key pressed on the quest book may be one of our shortcuts. The mixins see every key before FTB Library
 * hands it to the text box or panel it was meant for, and FTB Quests edits titles, subtitles and description lines in
 * panels on top of the same screen: each of our shortcuts has to ask here first, or typing its letter triggers it.
 */
public final class ScreenKeys {
    private ScreenKeys() {
    }

    /** The canvas has the keyboard: nothing is open on top of it and no text box is in use. */
    public static boolean onCanvas(QuestScreen screen) {
        return !typing(screen) && ((BaseScreenAccessor) screen).quest_clusters$getModalPanels().isEmpty();
    }

    /** The details of a quest have the keyboard: no editor or menu is open on top of them. */
    public static boolean onDetails(QuestScreen screen) {
        return !typing(screen) && screen.isViewingQuest() && screen.viewQuestPanel != null
                && ((BaseScreenAccessor) screen).quest_clusters$getModalPanels().peekFirst() == screen.viewQuestPanel;
    }

    /** A text box of FTB Library has the keyboard. */
    public static boolean typing(BaseScreen screen) {
        return ((BaseScreenAccessor) screen).quest_clusters$getFocusedWidget() instanceof IFocusableWidget w && w.isFocused();
    }
}
