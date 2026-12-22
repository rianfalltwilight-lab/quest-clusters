package com.questclusters.editor.client.gui;

import com.questclusters.editor.client.CanvasEdit;
import com.questclusters.editor.client.ClientEditor;
import com.questclusters.editor.client.EditorActions;
import com.questclusters.editor.client.GifTextures;
import com.questclusters.editor.data.CanvasElement;
import com.questclusters.editor.data.ChapterExtras;
import com.questclusters.editor.data.NodeKeys;
import com.questclusters.mixin.client.QuestScreenAccessor;
import dev.ftb.mods.ftblibrary.icon.Icon;
import dev.ftb.mods.ftblibrary.icon.Icons;
import dev.ftb.mods.ftblibrary.ui.ContextMenuItem;
import dev.ftb.mods.ftblibrary.ui.Widget;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.SelectQuestObjectScreen;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestButton;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterGroup;
import dev.ftb.mods.ftbquests.quest.ChapterImage;
import dev.ftb.mods.ftbquests.quest.Movable;
import dev.ftb.mods.ftbquests.quest.Quest;
import dev.ftb.mods.ftbquests.quest.QuestLink;
import dev.ftb.mods.ftbquests.quest.QuestObjectBase;
import dev.ftb.mods.ftbquests.util.ConfigQuestObject;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Editor entries in FTB Quests' right-click menus (edit mode only). */
public final class EditorMenus {
    private EditorMenus() {
    }

    static MutableComponent tr(String key, Object... args) {
        return Component.translatable("quest_clusters_editor.menu." + key, args);
    }

    private static boolean canEdit() {
        return ClientQuestFile.INSTANCE != null && ClientQuestFile.INSTANCE.canEdit();
    }

    private static List<Movable> selected(QuestScreen s) {
        return List.copyOf(((QuestScreenAccessor) s).quest_clusters$getSelectedObjects());
    }

    private static Chapter chapter(QuestScreen s) {
        return ((QuestScreenAccessor) s).quest_clusters$getSelectedChapter();
    }

    private static ContextMenuItem item(String key, Icon icon, Runnable r) {
        return new ContextMenuItem(tr(key), icon, b -> r.run());
    }

    private static Component state(boolean on) {
        return Component.translatable(on ? "quest_clusters_editor.on" : "quest_clusters_editor.off");
    }

    // ------------------------------------------------------------------ single object (quests, links, chapters)

    public static void objectItems(List<ContextMenuItem> menu, QuestScreen screen, QuestObjectBase object) {
        if (!canEdit()) return;
        List<ContextMenuItem> add = new ArrayList<>();
        if (object instanceof Chapter ch) {
            String bg = ClientEditor.book().chapter(ch.id).background;
            add.add(item("chapter_background", Icons.ART, () -> EditorActions.pickImage(screen, bg,
                    v -> EditorActions.editChapter("chapter_background", ch.id, c -> c.background = v))));
            add.add(ContextMenuItem.subMenu(tr("prerequisites"), Icons.LOCK, prerequisiteItems(screen, ch)));
            // the package is written on the server, so this is the server command
            add.add(item("export_chapter", Icons.UP, () -> net.minecraft.client.Minecraft.getInstance().player.connection
                    .sendCommand("questclusters chapter export " + NodeKeys.hex(ch.id))));
            add.add(item("mod_archiver", Icons.SORT_AZ, () -> new ModArchiverScreen(screen, ch).openGui()));
            List<Long> dirTargets = DirectoryClipboard.targetChapters(ch);
            add.add(new ContextMenuItem(tr("directory.cut", dirTargets.size()), Icons.RIGHT,
                    b -> DirectoryClipboard.cutChapters(dirTargets)));
            add.add(ContextMenuItem.subMenu(tr("directory.move_to_group"), Icons.BOOK,
                    directoryGroupTargetItems(screen, dirTargets, ch.getGroup())));
            if (DirectoryClipboard.hasCut() && ch.getGroup() != null) {
                long gid = ch.getGroup().isDefaultGroup() ? 0L : ch.getGroup().id;
                add.add(new ContextMenuItem(tr("directory.paste_to_group", DirectoryClipboard.cutCount()), Icons.ACCEPT,
                        b -> DirectoryClipboard.pasteCutIntoGroup(gid)));
            }
            add.add(item("directory_outliner", Icons.BOOK, () -> new DirectoryOutlinerScreen(screen).openGui()));
            add.add(item("global_replace", Icons.REFRESH, () -> new GlobalReplaceScreen(screen, ch).openGui()));
        } else if (object instanceof ChapterGroup cg) {
            add.addAll(groupMenuEntries(screen, cg));
        } else if (object instanceof Quest q) {
            var e = ClientEditor.book().quest(q.id);
            add.add(item("quest_background", Icons.ART, () -> EditorActions.pickImage(screen, e.boxBackground(),
                    v -> EditorActions.editQuests("quest_background", List.of(q.id), x -> x.withBoxBackground(v)))));
            add.add(item("view_background", Icons.ART, () -> EditorActions.pickImage(screen, e.viewBackground(),
                    v -> EditorActions.editQuests("view_background", List.of(q.id), x -> x.withViewBackground(v)))));
            add.add(new ContextMenuItem(tr("scroll_paging", state(e.disableScrollPaging())), Icons.SETTINGS,
                    b -> EditorActions.editQuests("scroll_paging", List.of(q.id), x -> x.withDisableScrollPaging(!e.disableScrollPaging()))));
            if (!screen.isViewingQuest()) {
                add.add(item("eyedropper.sample", Icons.COLOR_RGB, () -> {
                    StyleEyedropper.sampleQuest(q);
                    StyleEyedropper.setActive(true);
                }));
                var sw = StyleEyedropper.questSwatch();
                if (sw != null) {
                    add.add(new ContextMenuItem(tr("eyedropper.apply", sw.sourceName()), Icons.COLOR_RGB,
                            b -> StyleEyedropper.applyQuestSwatch(List.of(q))));
                }
            }
        }
        if ((object instanceof Quest || object instanceof QuestLink) && !screen.isViewingQuest() && ((Movable) object).getChapter() != null) {
            Movable m = (Movable) object;
            String node = object instanceof Quest q2 ? NodeKeys.quest(q2.id) : NodeKeys.link(((QuestLink) object).id);
            add.add(ContextMenuItem.subMenu(tr("node_lines"), Icons.ART, nodeLineItems(screen, m.getChapter().id, node)));
            add.add(item("cut.single", Icons.RIGHT, () -> CanvasEdit.cutObjects(List.of(m.getMovableID()))));
            add.add(ContextMenuItem.subMenu(tr("move_to_chapter"), Icons.RIGHT,
                    moveToChapterItems(screen, List.of(m.getMovableID()), m.getChapter())));
        }
        if ((object instanceof Quest || object instanceof QuestLink) && !screen.isViewingQuest()) {
            Quest targetQuest = object instanceof Quest q3 ? q3 : ((QuestLink) object).getQuest().orElse(null);
            if (targetQuest != null) {
                add.add(item("chain.highlight", Icons.COMPASS, () -> QuestChainHud.toggleFor(targetQuest.id)));
                add.add(item(RouteTrackerHud.isTracking(targetQuest.id) ? "chain.untrack" : "chain.track",
                        Icons.MARKER, () -> RouteTrackerHud.toggleTrack(targetQuest.id)));
            }
            List<ContextMenuItem> lines = hiddenLineItems(screen, (Movable) object);
            if (!lines.isEmpty()) add.add(ContextMenuItem.subMenu(tr("hidden_lines"), Icons.SETTINGS, lines));
        }
        if (!add.isEmpty()) {
            menu.add(ContextMenuItem.SEPARATOR);
            menu.addAll(add);
        }
    }

    private static List<ContextMenuItem> prerequisiteItems(QuestScreen screen, Chapter ch) {
        List<ContextMenuItem> out = new ArrayList<>();
        List<Long> current = ClientEditor.book().chapter(ch.id).prerequisites;
        out.add(item("prerequisites.add", Icons.ADD, () -> {
            ConfigQuestObject<Quest> cfg = new ConfigQuestObject<>(o -> o instanceof Quest q && q.getChapter() != ch && !current.contains(q.id));
            new SelectQuestObjectScreen<>(cfg, accepted -> {
                EditorActions.reopen(screen);
                Quest q = cfg.getValue();
                if (accepted && q != null) {
                    EditorActions.editChapter("prerequisites", ch.id, c -> {
                        if (!c.prerequisites.contains(q.id)) c.prerequisites.add(q.id);
                    });
                }
            }).openGui();
        }));
        for (long id : current) {
            Component name = ClientQuestFile.INSTANCE.getBase(id) instanceof Quest q ? q.getTitle() : Component.literal(NodeKeys.hex(id));
            out.add(new ContextMenuItem(tr("prerequisites.remove", name), Icons.REMOVE,
                    b -> EditorActions.editChapter("prerequisites", ch.id, c -> c.prerequisites.remove(id))));
        }
        if (!current.isEmpty()) {
            out.add(item("prerequisites.clear", Icons.CANCEL, () -> EditorActions.editChapter("prerequisites", ch.id, c -> c.prerequisites.clear())));
        }
        return out;
    }

    /** Every prerequisite line touching this node: "← X" (it requires X) and "→ Y" (Y requires it). */
    private static List<ContextMenuItem> hiddenLineItems(QuestScreen screen, Movable node) {
        Chapter ch = chapter(screen);
        String self = key(node);
        if (ch == null || self == null) return List.of();
        Map<String, ContextMenuItem> out = new LinkedHashMap<>();
        for (Widget w : screen.questPanel.getWidgets()) {
            if (!(w instanceof QuestButton qb)) continue;
            String from = key(qb.moveAndDeleteFocus());
            if (from == null) continue;
            //? if neoforge {
            for (QuestButton dep : qb.getDependencies().values()) {
            //?} else {
            /*for (QuestButton dep : qb.getDependencies()) {
            *///?}
                String to = key(dep.moveAndDeleteFocus());
                if (to == null) continue;
                if (from.equals(self)) {
                    out.putIfAbsent(from + ":" + to, hiddenLineMenu(ch, from, to, Component.literal("← ").append(dep.moveAndDeleteFocus().getTitle())));
                } else if (to.equals(self)) {
                    out.putIfAbsent(from + ":" + to, hiddenLineMenu(ch, from, to, Component.literal("→ ").append(qb.moveAndDeleteFocus().getTitle())));
                }
            }
        }
        return new ArrayList<>(out.values());
    }

    private static ContextMenuItem hiddenLineMenu(Chapter ch, String source, String dependency, Component label) {
        Optional<ChapterExtras.HiddenLine> cur = ClientEditor.book().chapter(ch.id).hiddenLine(source, dependency);
        int mode = cur.isEmpty() ? 0 : cur.get().revealOnHover() ? 2 : 1;
        String[] keys = {"hidden_lines.show", "hidden_lines.hide", "hidden_lines.hover"};
        List<ContextMenuItem> choices = new ArrayList<>();
        for (int m = 0; m < 3; m++) {
            int mm = m;
            choices.add(new ContextMenuItem(tr(keys[m]), m == mode ? Icons.ACCEPT : Icon.empty(), b ->
                    EditorActions.editChapter("hidden_line", ch.id, c -> {
                        c.hiddenLines.removeIf(h -> h.source().equals(source) && h.dependency().equals(dependency));
                        if (mm > 0) c.hiddenLines.add(new ChapterExtras.HiddenLine(source, dependency, mm == 2));
                    })));
        }
        MutableComponent text = label.copy().append(Component.literal("  ")).append(tr(keys[mode]).withStyle(net.minecraft.ChatFormatting.GRAY));
        return ContextMenuItem.subMenu(text, mode == 0 ? Icons.ACCEPT_GRAY : Icons.CANCEL, choices);
    }

    // ------------------------------------------------------------------ multi-selection (quest buttons)

    public static void selectionItems(List<ContextMenuItem> menu, QuestScreen screen) {
        if (!canEdit()) return;
        List<Movable> sel = selected(screen);
        // FTB Quests opens this menu also for a selection of one
        if (sel.size() == 1 && sel.get(0) instanceof QuestObjectBase o) {
            objectItems(menu, screen, o);
            return;
        }
        List<ContextMenuItem> add = new ArrayList<>();
        if (sel.size() >= 2 && sel.stream().allMatch(m -> m instanceof Quest)) {
            List<Long> ids = sel.stream().map(Movable::getMovableID).toList();
            List<Quest> quests = sel.stream().map(m -> (Quest) m).toList();
            add.add(item("bulk_edit", Icons.SETTINGS, () -> com.questclusters.editor.client.BulkEdit.edit(screen, quests)));
            add.add(ContextMenuItem.subMenu(tr("bulk_add_task"), Icons.ADD, com.questclusters.editor.client.BulkEdit.addTaskItems(screen, quests)));
            String first = ClientEditor.book().quest(ids.get(0)).boxBackground();
            String firstView = ClientEditor.book().quest(ids.get(0)).viewBackground();
            add.add(item("bulk_quest_background", Icons.ART, () -> EditorActions.pickImage(screen, first,
                    v -> EditorActions.editQuests("quest_background", ids, x -> x.withBoxBackground(v)))));
            add.add(item("bulk_view_background", Icons.ART, () -> EditorActions.pickImage(screen, firstView,
                    v -> EditorActions.editQuests("view_background", ids, x -> x.withViewBackground(v)))));
            var sw = StyleEyedropper.questSwatch();
            if (sw != null) {
                add.add(new ContextMenuItem(tr("eyedropper.apply_bulk", sw.sourceName()), Icons.COLOR_RGB,
                        b -> StyleEyedropper.applyQuestSwatch(quests)));
            }
        }
        add.addAll(lineAndTransformItems(screen, sel));
        if (!add.isEmpty()) {
            menu.add(ContextMenuItem.SEPARATOR);
            menu.addAll(add);
        }
    }

    private static List<ContextMenuItem> lineAndTransformItems(QuestScreen screen, List<Movable> sel) {
        List<ContextMenuItem> add = new ArrayList<>();
        Chapter ch = chapter(screen);
        List<String> nodes = new ArrayList<>();
        for (Movable m : sel) {
            String k = key(m);
            if (k == null) {
                nodes = null;
                break;
            }
            if (!nodes.contains(k)) nodes.add(k);
        }
        if (ch != null && nodes != null && nodes.size() >= 2) {
            List<String> line = nodes;
            List<List<String>> lines = ClientEditor.book().chapter(ch.id).decorativeLines;
            if (lines.stream().noneMatch(l -> l.containsAll(line))) {
                add.add(item("decorative.add", Icons.ADD, () -> EditorActions.editChapter("decorative_line", ch.id, c -> c.decorativeLines.add(line))));
            }
            if (lines.stream().anyMatch(l -> l.containsAll(line))) {
                add.add(item("decorative.remove", Icons.REMOVE, () -> EditorActions.editChapter("decorative_line", ch.id, c -> {
                    for (int i = 0; i < c.decorativeLines.size(); i++) {
                        if (c.decorativeLines.get(i).containsAll(line)) {
                            c.decorativeLines.remove(i);
                            return;
                        }
                    }
                })));
            }
        }
        if (sel.size() >= 2) {
            List<Long> selIds = sel.stream()
                    .filter(m -> m instanceof Quest || m instanceof QuestLink || m instanceof ChapterImage)
                    .map(Movable::getMovableID)
                    .toList();
            if (!selIds.isEmpty()) {
                add.add(new ContextMenuItem(tr("cut.selection", selIds.size()), Icons.RIGHT,
                        b -> CanvasEdit.cutObjects(selIds)));
                if (ch != null) {
                    add.add(ContextMenuItem.subMenu(tr("move_to_chapter"), Icons.RIGHT,
                            moveToChapterItems(screen, selIds, ch)));
                }
            }
            add.add(ContextMenuItem.subMenu(tr("align"), Icons.SETTINGS, alignItems(screen, sel.size())));
            add.add(ContextMenuItem.subMenu(tr("auto_layout"), Icons.SORT_AZ, autoLayoutItems(screen)));
            add.add(ContextMenuItem.subMenu(tr("transform"), Icons.SETTINGS, transformItems(screen)));
        }
        return add;
    }

    private static List<ContextMenuItem> autoLayoutItems(QuestScreen screen) {
        return List.of(
                new ContextMenuItem(Component.translatable("quest_clusters_editor.auto_layout.horizontal"), Icons.RIGHT,
                        b -> CanvasEdit.autoLayoutSelection(screen, com.questclusters.editor.data.QuestAutoLayout.HORIZONTAL_LR)),
                new ContextMenuItem(Component.translatable("quest_clusters_editor.auto_layout.vertical"), Icons.DOWN,
                        b -> CanvasEdit.autoLayoutSelection(screen, com.questclusters.editor.data.QuestAutoLayout.VERTICAL_TB))
        );
    }

    private static List<ContextMenuItem> moveToChapterItems(QuestScreen screen, List<Long> ids, Chapter current) {
        List<ContextMenuItem> out = new ArrayList<>();
        long groupId = current != null && current.getGroup() != null ? current.getGroup().id : 0L;
        out.add(new ContextMenuItem(tr("move_to_chapter.new"), Icons.ADD,
                b -> CanvasEdit.promptMoveToNewChapter(screen, ids, groupId, "")));
        if (ClientQuestFile.INSTANCE != null) {
            List<ContextMenuItem> existing = new ArrayList<>();
            ClientQuestFile.INSTANCE.forAllChapters(ch -> {
                if (ch != current) {
                    existing.add(new ContextMenuItem(ch.getTitle(), ch.getIcon(),
                            b -> CanvasEdit.moveToChapter(screen, ids, ch, true, -1)));
                }
            });
            if (!existing.isEmpty()) {
                out.add(ContextMenuItem.SEPARATOR);
                out.addAll(existing);
            }
        }
        return out;
    }

    private static List<ContextMenuItem> alignItems(QuestScreen screen, int count) {
        List<ContextMenuItem> out = new ArrayList<>();
        for (int i = 0; i < com.questclusters.editor.data.CanvasAlign.ACTION_KEYS.length; i++) {
            int action = i;
            boolean enabled = (action == com.questclusters.editor.data.CanvasAlign.DISTRIBUTE_H
                    || action == com.questclusters.editor.data.CanvasAlign.DISTRIBUTE_V) ? count >= 3 : true;
            Component label = Component.translatable("quest_clusters_editor.align."
                    + com.questclusters.editor.data.CanvasAlign.ACTION_KEYS[action]);
            out.add(new ContextMenuItem(label, Icons.SETTINGS,
                    b -> SmartGuidesHud.performAction(screen, action, net.minecraft.client.gui.screens.Screen.hasShiftDown()))
                    .setEnabled(enabled));
        }
        return out;
    }

    private static List<ContextMenuItem> transformItems(QuestScreen screen) {
        String[] keys = {"transform.rotate_cw", "transform.rotate_ccw", "transform.mirror_h", "transform.mirror_v"};
        List<ContextMenuItem> out = new ArrayList<>();
        for (int i = 0; i < keys.length; i++) {
            int mode = i;
            out.add(item(keys[i], Icons.SETTINGS, () -> CanvasEdit.transform(screen, mode)));
        }
        return out;
    }

    /**
     * "Lines from this node": the preset of the decorative lines that start at {@code node} (Quest Enhance draws a
     * line from its first node), or the chapter's default; plus a shortcut to the preset list.
     */
    public static List<ContextMenuItem> nodeLineItems(QuestScreen screen, long chapterId, String node) {
        var book = ClientEditor.book();
        var extras = book.chapter(chapterId);
        String own = extras.nodeLinePresets.get(node);
        List<ContextMenuItem> out = new ArrayList<>();
        Component chapterDefault = book.preset(extras.linePreset) != null ? Component.literal(book.preset(extras.linePreset).name())
                : tr("line_presets.builtin");
        out.add(new ContextMenuItem(check(own == null).append(tr("node_lines.default", chapterDefault)), Icons.SETTINGS,
                b -> EditorActions.editChapter("line_preset", chapterId, c -> c.nodeLinePresets.remove(node))));
        for (var p : book.linePresets) {
            String tex = p.texture().isEmpty() ? DecorativeLinesWidget.texture().toString() : p.texture();
            out.add(new ContextMenuItem(check(p.id().equals(own)).append(p.name()), Icon.getIcon(tex),
                    b -> EditorActions.editChapter("line_preset", chapterId, c -> c.nodeLinePresets.put(node, p.id()))));
        }
        out.add(ContextMenuItem.SEPARATOR);
        out.add(item("line_presets", Icons.ART, () -> new LinePresetsScreen(screen).openGui()));
        return out;
    }

    private static net.minecraft.network.chat.MutableComponent check(boolean on) {
        return Component.literal(on ? "✔ " : "   ");
    }

    // ------------------------------------------------------------------ chapter images

    public static void imageItems(List<ContextMenuItem> menu, QuestScreen screen, ChapterImage img) {
        if (!canEdit()) return;
        List<ContextMenuItem> add = new ArrayList<>();
        CanvasElement el = CanvasElement.parse(com.questclusters.platform.Ftbq.clickData(img));
        if (el instanceof CanvasElement.Text t) {
            add.add(item("canvas_text.edit", Icons.NOTES, () -> CanvasEdit.editText(screen, img, t)));
        } else if (el instanceof CanvasElement.Video && com.questclusters.editor.client.video.VideoSupport.available()) {
            List<ContextMenuItem> videos = videoItems(path -> CanvasEdit.setPayload(img, new CanvasElement.Video(path).encode()));
            if (!videos.isEmpty()) add.add(ContextMenuItem.subMenu(tr("video.change"), Icons.ART, videos));
        } else if (el instanceof CanvasElement.Gif) {
            List<ContextMenuItem> gifs = gifItems(rl -> CanvasEdit.setPayload(img, new CanvasElement.Gif(rl.toString()).encode()));
            if (!gifs.isEmpty()) add.add(ContextMenuItem.subMenu(tr("gif.change"), Icons.ART, gifs));
        }
        if (el instanceof CanvasElement.Anchor a && a.nodeKey() != null && img.getChapter() != null) {
            add.add(ContextMenuItem.subMenu(tr("node_lines"), Icons.ART, nodeLineItems(screen, img.getChapter().id, a.nodeKey())));
        }
        boolean ex = ClientEditor.book().excludedImages.contains(com.questclusters.platform.Ftbq.id(img));
        add.add(new ContextMenuItem(tr("box_select", state(ex)), Icons.SETTINGS, b -> EditorActions.setExcluded(List.of(com.questclusters.platform.Ftbq.id(img)), !ex)));
        List<Movable> sel = selected(screen);
        boolean inSelection = sel.size() >= 2 && sel.contains(img);
        long imgId = com.questclusters.platform.Ftbq.id(img);
        // in a selection, the same two entries are there for all of it
        if (!inSelection && imgId != 0L && img.getChapter() != null) {
            add.add(item("cut.single", Icons.RIGHT, () -> CanvasEdit.cutObjects(List.of(imgId))));
            add.add(ContextMenuItem.subMenu(tr("move_to_chapter"), Icons.RIGHT,
                    moveToChapterItems(screen, List.of(imgId), img.getChapter())));
        }
        if (inSelection) add.addAll(lineAndTransformItems(screen, sel));
        // the menu starts with a title and a separator: put ours after FTB Quests' own entries
        menu.add(ContextMenuItem.SEPARATOR);
        menu.addAll(add);
    }

    // ------------------------------------------------------------------ empty canvas

    public static void canvasItems(List<ContextMenuItem> menu, QuestScreen screen, double qx, double qy) {
        if (!canEdit()) return;
        Chapter ch = chapter(screen);
        if (ch == null) return;
        List<ContextMenuItem> add = new ArrayList<>();
        add.add(item("canvas_text.add", Icons.NOTES, () -> CanvasEdit.addText(screen, ch, qx, qy)));
        add.add(item("guide_point.add", Icons.ADD, () -> CanvasEdit.addGuidePoint(ch, qx, qy)));
        add.add(item("line_presets", Icons.ART, () -> new LinePresetsScreen(screen).openGui()));
        add.add(item("layers", Icons.NOTES, LayersPanel::toggle));
        add.add(item("mod_archiver", Icons.SORT_AZ, () -> new ModArchiverScreen(screen, ch).openGui()));
        add.add(item("directory_outliner", Icons.BOOK, () -> new DirectoryOutlinerScreen(screen).openGui()));
        add.add(item("global_replace", Icons.REFRESH, () -> new GlobalReplaceScreen(screen, false).openGui()));
        add.add(item("book_check", Icons.BUG, () -> new BookCheckScreen(screen).openGui()));
        List<ContextMenuItem> gifs = gifItems(rl -> CanvasEdit.addGif(ch, qx, qy, rl));
        add.add(gifs.isEmpty() ? new ContextMenuItem(tr("gif.none"), Icons.ART, b -> {
        }).setEnabled(false) : ContextMenuItem.subMenu(tr("gif.add"), Icons.ART, gifs));
        if (com.questclusters.editor.client.video.VideoSupport.available()) {
            List<ContextMenuItem> videos = videoItems(path -> CanvasEdit.addVideo(ch, qx, qy, path));
            if (!videos.isEmpty()) add.add(ContextMenuItem.subMenu(tr("video.add"), Icons.ART, videos));
        }
        add.add(item("paste_image", Icons.ART, () -> com.questclusters.editor.client.paste.PasteActions.pasteOnCanvas(screen, false)));
        if (CanvasEdit.hasCutClipboard()) {
            add.add(new ContextMenuItem(tr("cut.paste", CanvasEdit.cutSize()), Icons.ACCEPT,
                    b -> CanvasEdit.pasteCut(screen, ch, qx, qy, true)));
        }
        if (CanvasEdit.hasMultiClipboard()) {
            add.add(new ContextMenuItem(tr("paste_many", CanvasEdit.clipboardSize()), Icons.ADD,
                    b -> {
                        com.questclusters.client.ClusterClipboard.onPaste(ch, qx, qy); // as when pasting with Ctrl+V
                        CanvasEdit.paste(ch, qx, qy, true);
                    }));
        }
        int selSize = selected(screen).size();
        if (selSize >= 2) {
            add.add(ContextMenuItem.subMenu(tr("align"), Icons.SETTINGS, alignItems(screen, selSize)));
            add.add(ContextMenuItem.subMenu(tr("transform"), Icons.SETTINGS, transformItems(screen)));
        }
        menu.add(ContextMenuItem.SEPARATOR);
        menu.addAll(add);
    }

    private static List<ContextMenuItem> videoItems(java.util.function.Consumer<String> pick) {
        List<ContextMenuItem> out = new ArrayList<>();
        for (String p : com.questclusters.editor.client.video.VideoSupport.list()) {
            out.add(new ContextMenuItem(Component.literal(p), Icons.ART, b -> pick.accept(p)));
            if (out.size() >= 64) break;
        }
        return out;
    }

    private static List<ContextMenuItem> gifItems(java.util.function.Consumer<ResourceLocation> pick) {
        List<ContextMenuItem> out = new ArrayList<>();
        for (ResourceLocation rl : GifTextures.list()) {
            out.add(new ContextMenuItem(Component.literal(rl.toString()), Icons.ART, b -> pick.accept(rl)));
            if (out.size() >= 64) break;
        }
        return out;
    }

    // ------------------------------------------------------------------ quest book title button (sidebar)

    public static void sidebarItems(List<ContextMenuItem> menu, QuestScreen screen) {
        if (!canEdit()) return;
        menu.add(ContextMenuItem.SEPARATOR);
        menu.add(item("sidebar_background", Icons.ART, () -> EditorActions.pickImage(screen, ClientEditor.book().sidebarBackground,
                EditorActions::setSidebar)));
        if (DirectoryClipboard.selectedCount() > 0) {
            List<Long> sel = DirectoryClipboard.selectedIds();
            menu.add(new ContextMenuItem(tr("directory.new_group_selected", sel.size()), Icons.ADD,
                    b -> DirectoryClipboard.promptNewGroupFrom(screen, sel)));
        }
        menu.add(item("directory_outliner", Icons.BOOK, () -> new DirectoryOutlinerScreen(screen).openGui()));
        menu.add(item("global_replace", Icons.REFRESH, () -> new GlobalReplaceScreen(screen, false).openGui()));
    }

    public static void groupItems(List<ContextMenuItem> menu, QuestScreen screen, ChapterGroup cg) {
        if (!canEdit() || cg == null) return;
        List<ContextMenuItem> add = groupMenuEntries(screen, cg);
        if (!add.isEmpty()) {
            menu.add(ContextMenuItem.SEPARATOR);
            menu.addAll(add);
        }
    }

    private static List<ContextMenuItem> groupMenuEntries(QuestScreen screen, ChapterGroup cg) {
        List<ContextMenuItem> add = new ArrayList<>();
        long gid = cg.isDefaultGroup() ? 0L : cg.id;
        if (DirectoryClipboard.hasCut()) {
            add.add(new ContextMenuItem(tr("directory.paste_to_group", DirectoryClipboard.cutCount()), Icons.ACCEPT,
                    b -> DirectoryClipboard.pasteCutIntoGroup(gid)));
        }
        if (DirectoryClipboard.selectedCount() > 0) {
            List<Long> sel = DirectoryClipboard.selectedIds();
            add.add(new ContextMenuItem(tr("directory.move_selected_here", sel.size()), Icons.RIGHT,
                    b -> DirectoryClipboard.moveChaptersToGroup(sel, gid)));
        }
        if (cg.getChapters().size() >= 2) {
            add.add(item("directory.sort_az", Icons.SORT_AZ, () -> DirectoryClipboard.sortGroupAZ(cg)));
        }
        add.add(item("directory_outliner", Icons.BOOK, () -> new DirectoryOutlinerScreen(screen).openGui()));
        add.add(item("global_replace", Icons.REFRESH, () -> new GlobalReplaceScreen(screen, false).openGui()));
        return add;
    }

    private static List<ContextMenuItem> directoryGroupTargetItems(QuestScreen screen, List<Long> chapterIds,
                                                                   ChapterGroup currentGroup) {
        List<ContextMenuItem> out = new ArrayList<>();
        out.add(new ContextMenuItem(tr("directory.new_group"), Icons.ADD,
                b -> DirectoryClipboard.promptNewGroupFrom(screen, chapterIds)));
        if (ClientQuestFile.INSTANCE != null) {
            List<ContextMenuItem> existing = new ArrayList<>();
            for (ChapterGroup cg : ClientQuestFile.INSTANCE.getChapterGroups()) {
                if (chapterIds.size() == 1 && cg == currentGroup) continue;
                long gid = cg.isDefaultGroup() ? 0L : cg.id;
                Component label = cg.isDefaultGroup()
                        ? Component.translatable("quest_clusters_editor.outliner.default_group")
                        : cg.getTitle();
                existing.add(new ContextMenuItem(label, Icons.BOOK,
                        b -> DirectoryClipboard.moveChaptersToGroup(chapterIds, gid)));
            }
            if (!existing.isEmpty()) {
                out.add(ContextMenuItem.SEPARATOR);
                out.addAll(existing);
            }
        }
        return out;
    }

    static String key(Movable m) {
        if (m instanceof Quest q) return NodeKeys.quest(q.id);
        if (m instanceof QuestLink l) return NodeKeys.link(l.id);
        if (m instanceof ChapterImage img && CanvasElement.parse(com.questclusters.platform.Ftbq.clickData(img)) instanceof CanvasElement.Anchor a) {
            return a.nodeKey();
        }
        return null;
    }
}
