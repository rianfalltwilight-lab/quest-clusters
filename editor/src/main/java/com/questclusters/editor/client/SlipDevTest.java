package com.questclusters.editor.client;

import com.questclusters.client.DevSelfTest;
import com.questclusters.client.gui.ScreenKeys;
import com.questclusters.editor.client.gui.FloatingPanel;
import com.questclusters.editor.client.gui.GlobalReplaceScreen;
import com.questclusters.editor.client.gui.LayersPanel;
import com.questclusters.editor.client.gui.NavigatorHud;
import com.questclusters.editor.client.gui.QuestChainHud;
import com.questclusters.editor.client.gui.RouteTrackerHud;
import com.questclusters.editor.client.gui.StyleEyedropper;
import com.questclusters.editor.net.EditorNetwork;
import com.questclusters.editor.server.ServerEditor;
import com.questclusters.mixin.client.BaseScreenAccessor;
import com.questclusters.mixin.client.QuestScreenAccessor;
import com.questclusters.platform.Ftbq;
import com.questclusters.platform.Rl;
import dev.ftb.mods.ftblibrary.ui.Panel;
import dev.ftb.mods.ftblibrary.ui.TextBox;
import dev.ftb.mods.ftblibrary.ui.Widget;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.client.gui.quests.ViewQuestPanel;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.ServerQuestFile;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Dev self-test: typing and copying never trigger an edit by accident, and an error or a big change ends neither game nor connection. */
final class SlipDevTest {
    private static final long C2 = 0xC2L, D5 = 0xD5L, D6 = 0xD6L, A7 = 0xA7L;
    /** 12 frames of 1024 x 1024: 48 MB decoded. */
    private static final ResourceLocation BIG_GIF = Rl.of("quest_clusters_editor", "textures/devtest/big.gif");

    private SlipDevTest() {
    }

    private static <T> T onServer(Supplier<T> task) {
        return Minecraft.getInstance().getSingleplayerServer().submit(task).join();
    }

    private static Quest quest(long id) {
        return ClientQuestFile.INSTANCE.getQuest(id);
    }

    private static void type(int key, char c, int modifiers) {
        var screen = Minecraft.getInstance().screen;
        screen.keyPressed(key, 0, modifiers);
        if (c != 0) screen.charTyped(c, modifiers);
    }

    /** FTB Quests' title editor, on the quest that is open. */
    private static void editTitle(QuestScreen qs) {
        try {
            var m = ViewQuestPanel.class.getDeclaredMethod("editTitle");
            m.setAccessible(true);
            m.invoke(qs.viewQuestPanel);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static TextBox textBox(Panel p) {
        for (Widget w : p.getWidgets()) {
            if (w instanceof TextBox t) return t;
            TextBox inside = w instanceof Panel sub ? textBox(sub) : null;
            if (inside != null) return inside;
        }
        return null;
    }

    private static Panel top(QuestScreen qs) {
        return ((BaseScreenAccessor) qs).quest_clusters$getModalPanels().peekFirst();
    }

    static List<IntSupplier> steps() {
        String[] clipboard = new String[1];
        int[] asked = new int[1];
        java.util.Set<Integer> shown = new java.util.TreeSet<>();
        return List.of(
                // ---------------------------------------------------------------- typing
                () -> {
                    EditorDevTest.editMode(true);
                    return 20;
                },
                () -> {
                    clipboard[0] = Minecraft.getInstance().keyboardHandler.getClipboard();
                    QuestChainHud.clear();
                    LayersPanel.setOpen(false);
                    StyleEyedropper.clear();
                    var qs = DevSelfTest.questScreen();
                    qs.openGui();
                    qs.open(ClientQuestFile.INSTANCE.getChapter(C2), false);
                    qs.open(quest(D5), false);
                    return 10;
                },
                () -> {
                    var qs = DevSelfTest.questScreen();
                    DevSelfTest.moduleCheck(ScreenKeys.onDetails(qs) && !ScreenKeys.onCanvas(qs), "slips: quest details have the keyboard");
                    editTitle(qs);
                    return 10;
                },
                () -> {
                    var qs = DevSelfTest.questScreen();
                    var editor = top(qs);
                    TextBox box = editor == null ? null : textBox(editor);
                    DevSelfTest.moduleCheck(box != null && editor != qs.viewQuestPanel && !ScreenKeys.onDetails(qs),
                            "slips: title editor open (" + (editor == null ? "nothing" : editor.getClass().getSimpleName()) + ")");
                    if (box == null) return 5;
                    type(GLFW.GLFW_KEY_H, 'h', 0);
                    type(GLFW.GLFW_KEY_I, 'i', 0);
                    type(GLFW.GLFW_KEY_O, 'O', GLFW.GLFW_MOD_SHIFT);
                    DevSelfTest.moduleCheck(qs.isViewingQuest() && top(qs) == editor && !QuestChainHud.isSpotlightActive()
                            && !StyleEyedropper.isActive(), "slips: typing h, i, O in a title triggers no shortcut");
                    // the editor opens with the old title selected, so typing replaces it
                    DevSelfTest.moduleCheck(box.getText().endsWith("hiO"),
                            "slips: ... and the letters end up in the title (" + box.getText() + ")");
                    qs.popModalPanel();
                    return 5;
                },
                () -> {
                    var qs = DevSelfTest.questScreen();
                    DevSelfTest.moduleCheck(!quest(D5).getRawTitle().contains("hiO"),
                            "slips: closing the editor kept the title (" + quest(D5).getRawTitle() + ")");
                    type(GLFW.GLFW_KEY_H, 'h', 0);
                    DevSelfTest.moduleCheck(!qs.isViewingQuest() && QuestChainHud.targetQuestId() == D5, "slips: H in the quest details still shows its chain");
                    QuestChainHud.clear();
                    return 5;
                },
                // ---------------------------------------------------------------- clipboard
                () -> {
                    var keyboard = Minecraft.getInstance().keyboardHandler;
                    CanvasEdit.cutObjects(List.of(D6));
                    String mark = keyboard.getClipboard();
                    DevSelfTest.moduleCheck(CanvasEdit.hasCutClipboard() && CanvasEdit.isCutPending(D6), "slips: quest cut");
                    keyboard.setClipboard("copied in the browser");
                    DevSelfTest.moduleCheck(!CanvasEdit.hasCutClipboard(), "slips: copying something else calls the cut off");
                    keyboard.setClipboard(mark);
                    DevSelfTest.moduleCheck(!CanvasEdit.hasCutClipboard() && CanvasEdit.cutSize() == 0, "slips: ... for good");
                    CanvasEdit.cutObjects(List.of(D5));
                    keyboard.setClipboard(mark);
                    DevSelfTest.moduleCheck(!CanvasEdit.hasCutClipboard(), "slips: an older cut is not taken for this one");
                    CanvasEdit.clearCut();
                    keyboard.setClipboard(clipboard[0]);
                    return 5;
                },
                // ---------------------------------------------------------------- a panel that fails
                () -> {
                    LayersPanel.setOpen(true);
                    FloatingPanel.reset();
                    return 10;
                },
                () -> {
                    DevSelfTest.moduleCheck(LayersPanel.isOpen() && LayersPanel.visibleRowCount() > 0, "slips: layers panel open");
                    FloatingPanel.failNext = FloatingPanel.LAYERS;
                    return 10;
                },
                () -> {
                    var mc = Minecraft.getInstance();
                    DevSelfTest.moduleCheck(FloatingPanel.failNext == null && FloatingPanel.LAYERS.isOff() && !LayersPanel.isOpen(),
                            "slips: a panel that fails is closed");
                    DevSelfTest.moduleCheck(mc.screen != null && NavigatorHud.lastRendered && !FloatingPanel.NAVIGATOR.isOff(),
                            "slips: ... and the quest book and the other panels go on");
                    DevSelfTest.moduleShot("qc_60_panel_failed");
                    FloatingPanel.CHAIN.input(() -> {
                        throw new IllegalStateException("devtest");
                    });
                    DevSelfTest.moduleCheck(FloatingPanel.CHAIN.isOff() && QuestChainHud.currentSnapshot() == null, "slips: the same for an error while clicking");
                    QuestChainHud.focus(D5);
                    LayersPanel.setOpen(true);
                    return 10;
                },
                () -> {
                    DevSelfTest.moduleCheck(!FloatingPanel.LAYERS.isOff() && LayersPanel.isOpen() && LayersPanel.visibleRowCount() > 0
                            && !FloatingPanel.CHAIN.isOff() && QuestChainHud.currentSnapshot() != null, "slips: opening them again brings them back");
                    LayersPanel.setOpen(false);
                    QuestChainHud.clear();
                    RouteTrackerHud.track(D5);
                    FloatingPanel.failNext = FloatingPanel.ROUTE_TRACKER;
                    Minecraft.getInstance().setScreen(null);
                    return 10;
                },
                () -> {
                    DevSelfTest.moduleCheck(FloatingPanel.failNext == null && FloatingPanel.ROUTE_TRACKER.isOff() && !RouteTrackerHud.isTracking(D5),
                            "slips: a failing route card is taken off the game screen");
                    FloatingPanel.reset();
                    return 5;
                },
                // ---------------------------------------------------------------- a big GIF
                () -> {
                    DevSelfTest.moduleCheck(Math.abs(GifTextures.aspect(BIG_GIF) - 1F) < 0.01F && GifTextures.mode(BIG_GIF).equals("streamed"),
                            "slips: a GIF of 48 MB decoded is played from its file (" + GifTextures.mode(BIG_GIF) + ")");
                    return 2;
                },
                () -> {
                    // asked for here some 25 times; the picture has to change
                    shown.add(frame());
                    if (++asked[0] < 25) return -1;
                    shown.remove(-1);
                    DevSelfTest.moduleCheck(shown.size() >= 3, "slips: ... and moves (pictures seen: " + shown + ")");
                    return 2;
                },
                // ---------------------------------------------------------------- a big change
                () -> {
                    var qs = DevSelfTest.questScreen();
                    qs.openGui();
                    var small = images(2000, true);
                    int bytes = size(small);
                    DevSelfTest.moduleCheck(bytes > 32767 && EditorNetwork.fits(new EditorNetwork.Edit("box_select", small)),
                            "slips: a change of " + bytes + " bytes is accepted");
                    var huge = images(60000, true);
                    DevSelfTest.moduleCheck(!EditorNetwork.fits(new EditorNetwork.Edit("box_select", huge)),
                            "slips: one of " + size(huge) + " bytes is refused before it is sent");
                    EditorActions.send("box_select", huge);
                    return 20;
                },
                () -> {
                    DevSelfTest.moduleCheck(Minecraft.getInstance().getConnection() != null && !onServer(() -> ServerEditor.book().excludedImages.contains(A7)),
                            "slips: the refused change was not made");
                    EditorActions.send("box_select", images(2000, true));
                    return 20;
                },
                () -> {
                    DevSelfTest.moduleCheck(onServer(() -> ServerEditor.book().excludedImages.contains(A7)) && ClientEditor.book().excludedImages.contains(A7),
                            "slips: the big change arrived on the server and came back");
                    DevSelfTest.undo();
                    return 20;
                },
                () -> {
                    DevSelfTest.moduleCheck(!ClientEditor.book().excludedImages.contains(A7), "slips: ... and is undone");
                    return 5;
                });
    }

    /** Which of its 12 pictures the big GIF shows now, told by where the red square is; -1 if none. */
    private static int frame() {
        ResourceLocation id = GifTextures.currentFrame(BIG_GIF);
        if (id == null) return -1;
        try (var img = DevSelfTest.texturePixels(id, 1024, 1024)) {
            for (int i = 0; i < 12; i++) {
                if ((img.getPixelRGBA(i * 80 + 5, i * 80 + 5) & 0xFF) == 255) return i;
            }
        }
        return -1;
    }

    /** An editor change with {@code n} images that do not exist and one that does. */
    private static CompoundTag images(int n, boolean excluded) {
        ListTag list = new ListTag();
        for (int i = 0; i <= n; i++) {
            CompoundTag t = new CompoundTag();
            t.putString("id", com.questclusters.editor.data.NodeKeys.hex(i == n ? A7 : 0x7F000000L + i));
            t.putBoolean("excluded", excluded);
            list.add(t);
        }
        CompoundTag all = new CompoundTag();
        all.put("images", list);
        return all;
    }

    private static int size(CompoundTag patch) {
        ByteBuf buf = Unpooled.buffer();
        EditorNetwork.Edit.CODEC.encode(buf, new EditorNetwork.Edit("box_select", patch));
        int n = buf.readableBytes();
        buf.release();
        return n;
    }

    // ------------------------------------------------------------------ replacing in one language

    //? if neoforge {
    private static final dev.ftb.mods.ftbquests.quest.translation.TranslationKey SUBTITLE =
            dev.ftb.mods.ftbquests.quest.translation.TranslationKey.QUEST_SUBTITLE;

    private static String serverSubtitle(String locale) {
        return onServer(() -> Ftbq.subtitleIn(ServerQuestFile.INSTANCE.getQuest(D5), locale));
    }

    /** On the server only, as in a book the client joined in another language: nothing is sent. */
    private static void setSubtitle(String locale, String text) {
        onServer(() -> {
            var file = ServerQuestFile.INSTANCE;
            if (text == null) file.getTranslationManager().removeTranslation(file.getQuest(D5), locale, SUBTITLE);
            else file.getTranslationManager().addTranslation(file.getQuest(D5), locale, SUBTITLE, text);
            return null;
        });
    }
    //?}

    static List<IntSupplier> languageSteps() {
        //? if neoforge {
        return List.of(
                () -> {
                    var file = ClientQuestFile.INSTANCE;
                    DevSelfTest.moduleCheck(!Ftbq.textLanguages(file).containsKey("fr_fr"), "slips: client has no French texts yet");
                    setSubtitle("en_us", "zqword English");
                    setSubtitle("fr_fr", "zqword French");
                    var rep = new GlobalReplaceScreen(DevSelfTest.questScreen(), false);
                    rep.openGui();
                    rep.configureTextMode(true, "zqword", "swapped", true);
                    return 20;
                },
                () -> {
                    var rep = GlobalReplaceScreen.last;
                    DevSelfTest.moduleCheck(rep.languageMatches().equals(java.util.Map.of("en_us", 1, "fr_fr", 1)),
                            "slips: replace shows the matches of every language " + rep.languageMatches());
                    DevSelfTest.moduleCheck(rep.chosenLanguages().equals(java.util.Set.of("en_us")) && rep.totalMatches() == 1 && rep.preview().size() == 1,
                            "slips: ... but only the shown one is chosen " + rep.chosenLanguages() + ", " + rep.totalMatches() + " match");
                    DevSelfTest.moduleShot("qc_61_replace_languages");
                    rep.executeReplace();
                    return 25;
                },
                () -> {
                    var rep = GlobalReplaceScreen.last;
                    DevSelfTest.moduleCheck(serverSubtitle("en_us").equals("swapped English") && serverSubtitle("fr_fr").equals("zqword French"),
                            "slips: only the chosen language was replaced (" + serverSubtitle("en_us") + ", " + serverSubtitle("fr_fr") + ")");
                    rep.chooseLanguage("en_us", false);
                    rep.chooseLanguage("fr_fr", true);
                    DevSelfTest.moduleCheck(rep.totalMatches() == 1, "slips: choosing French finds its text (" + rep.totalMatches() + ")");
                    rep.executeReplace();
                    return 25;
                },
                () -> {
                    DevSelfTest.moduleCheck(serverSubtitle("fr_fr").equals("swapped French"), "slips: ... and replaces it (" + serverSubtitle("fr_fr") + ")");
                    setSubtitle("fr_fr", null);
                    setSubtitle("en_us", null);
                    DevSelfTest.questScreen().openGui();
                    return 5;
                });
        //?} else {
        /*return List.of(
                () -> {
                    var rep = new GlobalReplaceScreen(DevSelfTest.questScreen(), false);
                    rep.openGui();
                    rep.configureTextMode(true, "Editor A", "x", true);
                    return 10;
                },
                () -> {
                    var rep = GlobalReplaceScreen.last;
                    DevSelfTest.moduleCheck(rep.chosenLanguages().isEmpty() && rep.totalMatches() >= 1, "slips: no languages to choose in this version");
                    DevSelfTest.questScreen().openGui();
                    return 5;
                });
        *///?}
    }
}
