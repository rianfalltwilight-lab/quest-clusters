package com.questclusters.mixin.client;

import dev.ftb.mods.ftblibrary.ui.BaseScreen;
import dev.ftb.mods.ftblibrary.ui.ModalPanel;
import dev.ftb.mods.ftblibrary.ui.Widget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Deque;

@Mixin(value = BaseScreen.class, remap = false)
public interface BaseScreenAccessor {
    /** Panels open on top of the screen, the topmost first. */
    @Accessor("modalPanels")
    Deque<ModalPanel> quest_clusters$getModalPanels();

    @Accessor("focusedWidget")
    Widget quest_clusters$getFocusedWidget();
}
