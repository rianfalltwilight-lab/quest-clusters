package com.questclusters.editor.client.gui;

import com.questclusters.editor.client.ClientEditor;
import com.questclusters.editor.client.EditorActions;
import com.questclusters.editor.data.BookExtras;
import com.questclusters.editor.data.ChapterExtras;
import com.questclusters.editor.data.EditorPatch;
import com.questclusters.editor.data.LinePreset;
import dev.ftb.mods.ftblibrary.config.StringConfig;
import dev.ftb.mods.ftblibrary.config.ui.EditStringConfigOverlay;
import dev.ftb.mods.ftblibrary.icon.Color4I;
import dev.ftb.mods.ftblibrary.icon.Icon;
import dev.ftb.mods.ftblibrary.icon.Icons;
import dev.ftb.mods.ftblibrary.ui.ContextMenuItem;
import dev.ftb.mods.ftblibrary.ui.Panel;
import dev.ftb.mods.ftblibrary.ui.SimpleTextButton;
import dev.ftb.mods.ftblibrary.ui.Theme;
import dev.ftb.mods.ftblibrary.ui.input.Key;
import dev.ftb.mods.ftblibrary.ui.input.MouseButton;
import dev.ftb.mods.ftblibrary.ui.misc.AbstractButtonListScreen;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.ArrayList;
import java.util.List;

/**
 * Edit mode: the quest book's decorative line presets (name, image/built-in texture, routing, flow, tint & thickness),
 * edited on a local copy and sent as one undoable change on Accept.
 */
public final class LinePresetsScreen extends AbstractButtonListScreen {
    private final QuestScreen questScreen;
    private final List<LinePreset> presets;
    private final SimpleTextButton addButton;
    private boolean changed;

    public LinePresetsScreen(QuestScreen questScreen) {
        this.questScreen = questScreen;
        this.presets = new ArrayList<>(ClientEditor.book().linePresets);
        setTitle(Component.translatable("quest_clusters_editor.line_presets"));
        setHasSearchBox(false);
        setBorder(1, 1, 1);
        addButton = new SimpleTextButton(topPanel, Component.translatable("gui.add"), Icons.ADD) {
            @Override
            public void onClicked(MouseButton button) {
                playClickSound();
                if (presets.size() >= LinePreset.MAX) {
                    return;
                }
                askName("", name -> pickImage("", true, texture -> add(name, texture)));
            }
        };
    }

    public void add(String name, String texture) {
        presets.add(new LinePreset(LinePreset.newId(), name, texture));
        changed = true;
    }

    /** Name first (a small text box over this screen), then the image (picking "None" uses the built-in line texture). */
    private void askName(String current, java.util.function.Consumer<String> then) {
        StringConfig cfg = new StringConfig();
        cfg.setValue(current);
        EditStringConfigOverlay<String> overlay = new EditStringConfigOverlay<>(this, cfg, accepted -> {
            String name = cfg.getValue() == null ? "" : cfg.getValue().strip();
            if (accepted && !name.isEmpty()) {
                then.accept(name.length() > LinePreset.MAX_NAME ? name.substring(0, LinePreset.MAX_NAME) : name);
            }
        }, Component.translatable("quest_clusters_editor.line_presets.name")).atPosition(addButton.getX() - 120, addButton.getY() + 22);
        overlay.setExtraZlevel(300);
        pushModalPanel(overlay);
    }

    /** FTB Library's image picker; comes back to this screen either way. */
    private void pickImage(String current, boolean allowBuiltinEmpty, java.util.function.Consumer<String> then) {
        EditorActions.pickImage(null, current, texture -> {
            if (allowBuiltinEmpty || !texture.isEmpty()) {
                then.accept(texture);
                refreshWidgets();
            }
        }, () -> {
            openGui();
            refreshWidgets();
        });
    }

    @Override
    public void addButtons(Panel panel) {
        for (int i = 0; i < presets.size(); i++) {
            panel.add(new PresetButton(panel, i));
        }
    }

    @Override
    protected int getTopPanelHeight() {
        return 25;
    }

    @Override
    protected Panel createTopPanel() {
        return new TitleTopPanel();
    }

    @Override
    public boolean onInit() {
        int widest = presets.stream().mapToInt(p -> getTheme().getStringWidth(title(p))).max().orElse(0);
        setWidth(Math.max(getTheme().getStringWidth(getTitle()) + 110, widest + 60));
        setHeight(getGui().getScreen().getGuiScaledHeight() * 3 / 4);
        return true;
    }

    @Override
    public boolean onClosedByKey(Key key) {
        if (super.onClosedByKey(key)) {
            doCancel();
            return true;
        }
        return false;
    }

    /** {@link #doCancel} goes to the next screen itself: the library must not close that one again. */
    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void onBack() { // Backspace
        doCancel();
    }

    @Override
    protected void doCancel() {
        if (changed) {
            openYesNo(Component.translatable("ftblibrary.unsaved_changes"), Component.empty(), () -> EditorActions.reopen(questScreen));
        } else {
            EditorActions.reopen(questScreen);
        }
    }

    @Override
    protected void doAccept() {
        if (changed) {
            EditorActions.send("line_presets", patch(ClientEditor.book(), presets));
        }
        EditorActions.reopen(questScreen);
    }

    /** The new list, plus every chapter that still points at a preset that is gone (cleared). */
    public static EditorPatch patch(BookExtras book, List<LinePreset> presets) {
        EditorPatch p = new EditorPatch();
        p.presets = List.copyOf(presets);
        java.util.Set<String> ids = new java.util.HashSet<>();
        presets.forEach(x -> ids.add(x.id()));
        book.chapters.forEach((id, c) -> {
            boolean stale = !c.linePreset.isEmpty() && !ids.contains(c.linePreset)
                    || c.nodeLinePresets.values().stream().anyMatch(v -> !ids.contains(v));
            if (stale) {
                ChapterExtras copy = c.copy();
                if (!ids.contains(copy.linePreset)) copy.linePreset = "";
                copy.nodeLinePresets.values().removeIf(v -> !ids.contains(v));
                p.chapters.put(id, copy);
            }
        });
        return p;
    }

    private static Component title(LinePreset p) {
        MutableComponent t = Component.literal(p.name());
        if (!LinePreset.ROUTING_STRAIGHT.equals(p.routing())) {
            t.append(Component.literal("  ")
                    .append(Component.translatable("quest_clusters_editor.line_presets.routing." + p.routing()))
                    .withStyle(ChatFormatting.AQUA));
        }
        if (p.scroll() != 0F) {
            t.append(Component.literal("  " + speed(p.scroll())).withStyle(ChatFormatting.GRAY));
        }
        return t;
    }

    private static Icon presetIcon(LinePreset p) {
        return Icon.getIcon(p.texture().isEmpty() ? DecorativeLinesWidget.texture().toString() : p.texture());
    }

    private static String speed(float v) {
        return v == 0F ? "0" : (v > 0 ? "→ " : "← ") + String.format(java.util.Locale.ROOT, "%.2g", Math.abs(v)) + "/s";
    }

    private class TitleTopPanel extends TopPanel {
        @Override
        public void addWidgets() {
            add(addButton);
        }

        @Override
        public void alignWidgets() {
            addButton.setPosAndSize(width - addButton.width - 2, 1, addButton.width, 20);
        }

        @Override
        public void draw(GuiGraphics graphics, Theme theme, int x, int y, int w, int h) {
            super.draw(graphics, theme, x, y, w, h);
            theme.drawString(graphics, getGui().getTitle(), x + 6, y + 6, Theme.SHADOW);
        }
    }

    /** One preset: its image as icon; click for rename / change image / routing / flow / look / delete. */
    private class PresetButton extends SimpleTextButton {
        private final int index;

        PresetButton(Panel panel, int index) {
            super(panel, title(presets.get(index)), presetIcon(presets.get(index)));
            this.index = index;
            setHeight(18);
        }

        @Override
        public void onClicked(MouseButton button) {
            playClickSound();
            LinePreset p = presets.get(index);
            Component routingLabel = Component.translatable("quest_clusters_editor.line_presets.routing",
                    Component.translatable("quest_clusters_editor.line_presets.routing." + p.routing()));
            getGui().openContextMenu(List.of(
                    new ContextMenuItem(Component.translatable("quest_clusters_editor.line_presets.rename"), Icons.SETTINGS,
                            b -> askName(p.name(), name -> {
                                presets.set(index, p.withName(name));
                                changed = true;
                                refreshWidgets();
                            })),
                    new ContextMenuItem(Component.translatable("quest_clusters_editor.line_presets.image"), Icons.ART,
                            b -> pickImage(p.texture(), true, texture -> {
                                presets.set(index, p.withTexture(texture));
                                changed = true;
                            })),
                    ContextMenuItem.subMenu(Component.translatable("quest_clusters_editor.line_presets.gif"), Icons.ART, gifItems(p)),
                    ContextMenuItem.subMenu(routingLabel, Icons.SETTINGS, routingItems(p)),
                    new ContextMenuItem(Component.translatable("quest_clusters_editor.line_presets.scroll", speed(p.scroll())), Icons.SETTINGS,
                            b -> askScroll(p)),
                    new ContextMenuItem(Component.translatable("quest_clusters_editor.line_presets.look"), Icons.COLOR_RGB,
                            b -> editLook(p)),
                    new ContextMenuItem(Component.translatable("gui.remove").withStyle(ChatFormatting.RED), Icons.BIN, b -> {
                        presets.remove(index);
                        changed = true;
                        refreshWidgets();
                    })));
        }

        private List<ContextMenuItem> routingItems(LinePreset p) {
            List<ContextMenuItem> out = new ArrayList<>();
            for (String r : LinePreset.ROUTINGS) {
                boolean active = r.equals(p.routing());
                out.add(new ContextMenuItem(Component.translatable("quest_clusters_editor.line_presets.routing." + r),
                        active ? Icons.ACCEPT : Icon.empty(), b -> {
                    presets.set(index, presets.get(index).withRouting(r));
                    changed = true;
                    refreshWidgets();
                }));
            }
            return out;
        }

        private List<ContextMenuItem> gifItems(LinePreset p) {
            List<ContextMenuItem> out = new ArrayList<>();
            var gifs = com.questclusters.editor.client.GifTextures.list();
            if (gifs.isEmpty()) {
                out.add(new ContextMenuItem(Component.translatable("quest_clusters_editor.line_presets.gif.none"), Icons.ART, b -> {
                }).setEnabled(false));
            }
            for (var gif : gifs) {
                out.add(new ContextMenuItem(Component.literal(gif.toString()), Icons.ART, b -> {
                    presets.set(index, p.withTexture(gif.toString()));
                    changed = true;
                    refreshWidgets();
                }));
            }
            return out;
        }

        /** Tint and thickness, on FTB Library's settings screen; back to the preset list either way. */
        private void editLook(LinePreset p) {
            int[] color = {p.color()};
            double[] width = {p.width()};
            var group = new dev.ftb.mods.ftblibrary.config.ConfigGroup("quest_clusters_editor", accepted -> {
                if (accepted) {
                    float w = (float) Math.max(LinePreset.MIN_WIDTH, Math.min(LinePreset.MAX_WIDTH, width[0]));
                    presets.set(index, presets.get(index).withLook(color[0], w));
                    changed = true;
                }
                LinePresetsScreen.this.openGui();
                LinePresetsScreen.this.refreshWidgets();
            });
            group.addColor("line_color", dev.ftb.mods.ftblibrary.icon.Color4I.rgba(color[0]), v -> color[0] = v.rgba() | 0xFF000000,
                    dev.ftb.mods.ftblibrary.icon.Color4I.WHITE);
            group.addDouble("line_width", width[0], v -> width[0] = v, 1D, LinePreset.MIN_WIDTH, LinePreset.MAX_WIDTH);
            new dev.ftb.mods.ftblibrary.config.ui.EditConfigScreen(group).openGui();
        }

        /** Repeats per second along the line, -20..20 (negative flows towards the line's start); 0 = still. */
        private void askScroll(LinePreset p) {
            var cfg = new dev.ftb.mods.ftblibrary.config.DoubleConfig(-LinePreset.MAX_SCROLL, LinePreset.MAX_SCROLL);
            cfg.setValue((double) p.scroll());
            var overlay = new EditStringConfigOverlay<>(LinePresetsScreen.this, cfg, accepted -> {
                if (accepted && cfg.getValue() != null) {
                    float v = (float) Math.max(-LinePreset.MAX_SCROLL, Math.min(LinePreset.MAX_SCROLL, cfg.getValue()));
                    presets.set(index, presets.get(index).withScroll(v));
                    changed = true;
                    refreshWidgets();
                }
            }, Component.translatable("quest_clusters_editor.line_presets.scroll.title")).atPosition(getX() + 20, getY() + height);
            overlay.setExtraZlevel(300);
            pushModalPanel(overlay);
        }

        @Override
        public void drawBackground(GuiGraphics graphics, Theme theme, int x, int y, int w, int h) {
            if (isMouseOver) {
                Color4I.WHITE.withAlpha(30).draw(graphics, x, y, w, h);
            }
            Color4I.GRAY.withAlpha(40).draw(graphics, x, y + h, w, 1);
        }
    }
}
