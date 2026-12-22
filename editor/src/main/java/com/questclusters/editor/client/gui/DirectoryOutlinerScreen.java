package com.questclusters.editor.client.gui;

import com.questclusters.editor.client.EditorActions;
import com.questclusters.editor.server.DirectoryAndReplaceServer;
import dev.ftb.mods.ftblibrary.icon.Icon;
import dev.ftb.mods.ftblibrary.icon.Icons;
import dev.ftb.mods.ftblibrary.ui.BaseScreen;
import dev.ftb.mods.ftblibrary.ui.ContextMenuItem;
import dev.ftb.mods.ftblibrary.ui.Theme;
import dev.ftb.mods.ftblibrary.ui.input.Key;
import dev.ftb.mods.ftblibrary.ui.input.KeyModifiers;
import dev.ftb.mods.ftblibrary.ui.input.MouseButton;
import dev.ftb.mods.ftbquests.client.ClientQuestFile;
import dev.ftb.mods.ftbquests.client.gui.quests.QuestScreen;
import dev.ftb.mods.ftbquests.quest.Chapter;
import dev.ftb.mods.ftbquests.quest.ChapterGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Visual Directory Outliner & ChapterGroup Organizer:
 * edits the entire left-sidebar hierarchy of {@link ChapterGroup}s and {@link Chapter}s in an interactive working tree
 * (checkbox multi-select, mouse drag-and-drop across groups, inline new-group creation, up/down/top/bottom/A–Z
 * ordering) and commits all changes to the server in one atomic packet.
 */
public final class DirectoryOutlinerScreen extends BaseScreen {
    private static final int ROW_H = 17;

    /** Last opened instance for deterministic in-game self-testing. */
    public static DirectoryOutlinerScreen last;

    public static final class GroupNode {
        public final long id; // 0L = default group, >0 = existing ChapterGroup, <0 = pending new group
        public final boolean isDefault;
        public String title;
        public boolean expanded = true;
        public final List<Chapter> chapters = new ArrayList<>();

        GroupNode(long id, boolean isDefault, String title) {
            this.id = id;
            this.isDefault = isDefault;
            this.title = title;
        }

        public boolean isPendingNew() {
            return id < 0L;
        }
    }

    private sealed interface TreeRow {
        record GroupHeader(GroupNode group, int groupIndex) implements TreeRow {
        }

        record ChapterEntry(GroupNode group, Chapter chapter, int indexInGroup) implements TreeRow {
        }
    }

    private final QuestScreen questScreen;
    private final List<GroupNode> groups = new ArrayList<>();
    private final Set<Long> checkedChapters = new LinkedHashSet<>();
    private final List<TreeRow> visibleRows = new ArrayList<>();

    private long focusedGroupId;
    private long nextPendingGroupId = -1L;
    private String newGroupText = "";
    private boolean inputFocused;
    private int scrollRow;

    // Drag-and-drop state
    private Chapter dragAnchorChapter;
    private int dragStartY;
    private boolean dragging;

    private final int[] BTN_CLOSE = new int[4];
    private final int[] BTN_ALL = new int[4];
    private final int[] BTN_UNGROUPED = new int[4];
    private final int[] BTN_NONE = new int[4];
    private final int[] BOX_NEW_GROUP = new int[4];
    private final int[] BTN_ADD_GROUP = new int[4];

    private final int[] ACT_MOVE_GROUP = new int[4];
    private final int[] ACT_TOP = new int[4];
    private final int[] ACT_UP = new int[4];
    private final int[] ACT_DOWN = new int[4];
    private final int[] ACT_BOTTOM = new int[4];
    private final int[] ACT_SORT_AZ = new int[4];
    private final int[] ACT_APPLY = new int[4];

    private int listX, listY, listW, listH, listRowsCap;

    public DirectoryOutlinerScreen(QuestScreen questScreen) {
        this.questScreen = questScreen;
        loadWorkingTree();
        checkedChapters.addAll(DirectoryClipboard.selectedIds());
        rebuildRows();
        last = this;
    }

    private void loadWorkingTree() {
        groups.clear();
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        if (file == null) return;
        for (ChapterGroup cg : file.getChapterGroups()) {
            boolean def = cg.isDefaultGroup();
            String t = def
                    ? Component.translatable("quest_clusters_editor.outliner.default_group").getString()
                    : cg.getTitle().getString();
            if (t.isBlank()) t = "Group " + Long.toHexString(cg.id);
            GroupNode node = new GroupNode(def ? 0L : cg.id, def, t);
            node.chapters.addAll(cg.getChapters());
            groups.add(node);
        }
        if (!groups.isEmpty()) focusedGroupId = groups.get(0).id;
    }

    public List<GroupNode> groups() {
        return groups;
    }

    public Set<Long> checkedChapters() {
        return checkedChapters;
    }

    public GroupNode addPendingGroup(String title, boolean moveChecked) {
        String clean = title == null ? "" : title.strip();
        if (clean.isEmpty()) {
            clean = Component.translatable("quest_clusters_editor.outliner.new_group_fallback",
                    Math.abs(nextPendingGroupId)).getString();
        }
        GroupNode created = new GroupNode(nextPendingGroupId--, false, clean);
        groups.add(created);
        focusedGroupId = created.id;
        if (moveChecked && !checkedChapters.isEmpty()) {
            moveCheckedToGroup(created);
        }
        rebuildRows();
        return created;
    }

    public void moveCheckedToGroup(GroupNode target) {
        if (target == null || checkedChapters.isEmpty()) return;
        List<Chapter> moving = extractCheckedInVisualOrder();
        target.chapters.addAll(moving);
        target.expanded = true;
        focusedGroupId = target.id;
        rebuildRows();
    }

    private List<Chapter> extractCheckedInVisualOrder() {
        List<Chapter> out = new ArrayList<>();
        for (GroupNode g : groups) {
            var it = g.chapters.iterator();
            while (it.hasNext()) {
                Chapter ch = it.next();
                if (checkedChapters.contains(ch.id)) {
                    out.add(ch);
                    it.remove();
                }
            }
        }
        return out;
    }

    public void sortGroupAZ(GroupNode g) {
        if (g == null || g.chapters.size() < 2) return;
        g.chapters.sort(Comparator.comparing(c -> c.getTitle().getString(), String.CASE_INSENSITIVE_ORDER));
        rebuildRows();
    }

    public void sortTargetAZ() {
        boolean any = false;
        if (!checkedChapters.isEmpty()) {
            for (GroupNode g : groups) {
                if (g.chapters.stream().anyMatch(c -> checkedChapters.contains(c.id)) && g.chapters.size() >= 2) {
                    sortGroupAZ(g);
                    any = true;
                }
            }
        }
        if (!any) {
            GroupNode fg = findGroup(focusedGroupId);
            if (fg != null) sortGroupAZ(fg);
        }
    }

    public void nudgeOrder(int mode) { // -2=top, -1=up, 1=down, 2=bottom
        if (!checkedChapters.isEmpty()) {
            for (GroupNode g : groups) {
                nudgeChaptersInGroup(g.chapters, mode);
            }
            rebuildRows();
            return;
        }
        // No chapters checked: move focused non-default ChapterGroup
        int idx = -1;
        for (int i = 1; i < groups.size(); i++) {
            if (groups.get(i).id == focusedGroupId) {
                idx = i;
                break;
            }
        }
        if (idx < 1) return;
        GroupNode node = groups.get(idx);
        if (mode == -2 && idx > 1) {
            groups.remove(idx);
            groups.add(1, node);
        } else if (mode == -1 && idx > 1) {
            groups.set(idx, groups.get(idx - 1));
            groups.set(idx - 1, node);
        } else if (mode == 1 && idx < groups.size() - 1) {
            groups.set(idx, groups.get(idx + 1));
            groups.set(idx + 1, node);
        } else if (mode == 2 && idx < groups.size() - 1) {
            groups.remove(idx);
            groups.add(node);
        }
        rebuildRows();
    }

    private void nudgeChaptersInGroup(List<Chapter> list, int mode) {
        if (list.size() < 2) return;
        if (mode == -2) {
            List<Chapter> sel = new ArrayList<>(), rest = new ArrayList<>();
            for (Chapter c : list) (checkedChapters.contains(c.id) ? sel : rest).add(c);
            if (!sel.isEmpty()) {
                list.clear();
                list.addAll(sel);
                list.addAll(rest);
            }
        } else if (mode == 2) {
            List<Chapter> sel = new ArrayList<>(), rest = new ArrayList<>();
            for (Chapter c : list) (checkedChapters.contains(c.id) ? sel : rest).add(c);
            if (!sel.isEmpty()) {
                list.clear();
                list.addAll(rest);
                list.addAll(sel);
            }
        } else if (mode == -1) {
            for (int i = 1; i < list.size(); i++) {
                if (checkedChapters.contains(list.get(i).id) && !checkedChapters.contains(list.get(i - 1).id)) {
                    Chapter tmp = list.get(i - 1);
                    list.set(i - 1, list.get(i));
                    list.set(i, tmp);
                }
            }
        } else if (mode == 1) {
            for (int i = list.size() - 2; i >= 0; i--) {
                if (checkedChapters.contains(list.get(i).id) && !checkedChapters.contains(list.get(i + 1).id)) {
                    Chapter tmp = list.get(i + 1);
                    list.set(i + 1, list.get(i));
                    list.set(i, tmp);
                }
            }
        }
    }

    public void applyToServer() {
        ListTag groupsTag = new ListTag();
        for (GroupNode g : groups) {
            // Skip an empty pending group that ended up unused
            if (g.isPendingNew() && g.chapters.isEmpty() && groups.size() > 1 && g.title.isBlank()) continue;
            CompoundTag gt = new CompoundTag();
            gt.putLong("id", g.isDefault ? 0L : g.id);
            if (g.isPendingNew()) {
                gt.putString("new_title", g.title);
            }
            gt.putLongArray("chapters", g.chapters.stream().mapToLong(c -> c.id).toArray());
            groupsTag.add(gt);
        }
        CompoundTag req = new CompoundTag();
        req.put("groups", groupsTag);
        req.putBoolean("notify", true);
        EditorActions.send(DirectoryAndReplaceServer.ACTION_DIRECTORY, req);
        DirectoryClipboard.clear();
    }

    /** Whether closing the screen now would lose something: any difference to the book as it is. */
    public boolean hasUnsavedChanges() {
        ClientQuestFile file = ClientQuestFile.INSTANCE;
        if (file == null) return false;
        List<ChapterGroup> current = List.copyOf(file.getChapterGroups());
        if (current.size() != groups.size()) return true;
        for (int i = 0; i < current.size(); i++) {
            ChapterGroup cg = current.get(i);
            GroupNode g = groups.get(i);
            if (g.id != (cg.isDefaultGroup() ? 0L : cg.id)
                    || !g.chapters.stream().map(c -> c.id).toList().equals(cg.getChapters().stream().map(c -> c.id).toList())) {
                return true;
            }
        }
        return false;
    }

    private void close() {
        if (hasUnsavedChanges()) {
            openYesNo(Component.translatable("ftblibrary.unsaved_changes"), Component.empty(), questScreen::openGui);
        } else {
            questScreen.openGui();
        }
    }

    private GroupNode findGroup(long id) {
        for (GroupNode g : groups) {
            if (g.id == id) return g;
        }
        return groups.isEmpty() ? null : groups.get(0);
    }

    private void rebuildRows() {
        visibleRows.clear();
        for (int gi = 0; gi < groups.size(); gi++) {
            GroupNode g = groups.get(gi);
            visibleRows.add(new TreeRow.GroupHeader(g, gi));
            if (g.expanded) {
                for (int ci = 0; ci < g.chapters.size(); ci++) {
                    visibleRows.add(new TreeRow.ChapterEntry(g, g.chapters.get(ci), ci));
                }
            }
        }
    }

    @Override
    public boolean onInit() {
        int sw = getScreen().getGuiScaledWidth();
        int sh = getScreen().getGuiScaledHeight();
        setWidth(Math.min(416, Math.max(290, sw - 16)));
        setHeight(Math.min(246, Math.max(176, sh - 20)));
        return true;
    }

    @Override
    public void addWidgets() {
    }

    @Override
    public void drawBackground(GuiGraphics g, Theme theme, int x, int y, int w, int h) {
        Font font = Minecraft.getInstance().font;
        int mx = getMouseX(), my = getMouseY();

        if (dragAnchorChapter != null && !dragging && Math.abs(my - dragStartY) >= 4) {
            dragging = true;
        }

        // Window frame
        g.fill(x + 3, y + 3, x + w + 3, y + h + 3, 0x77000000);
        g.fill(x, y, x + w, y + h, 0xF4141720);
        g.fill(x, y, x + w, y + 20, 0xFA1D2230);
        g.renderOutline(x, y, w, h, 0x66FFFFFF);

        int totalChapters = groups.stream().mapToInt(gn -> gn.chapters.size()).sum();
        String title = Component.translatable("quest_clusters_editor.outliner.title",
                groups.size(), totalChapters).getString();
        g.drawString(font, font.plainSubstrByWidth(title, w - 28), x + 8, y + 6, 0xFFF0F6FF, false);

        setBox(BTN_CLOSE, x + w - 18, y + 4, 14, 12);
        drawPill(g, font, BTN_CLOSE, "×", false, mx, my, 0x66FF4D4D);

        // Toolbar: [全选] [仅未分组] [清空]   |   [输入框: 新大类名称...] [➕ 新建大类并归入]
        int ty = y + 24;
        int bx = x + 8;
        bx = placePill(g, font, BTN_ALL, bx, ty,
                Component.translatable("quest_clusters_editor.archiver.select_all").getString(), false, mx, my, 0xAA2680EB);
        bx = placePill(g, font, BTN_UNGROUPED, bx + 3, ty,
                Component.translatable("quest_clusters_editor.outliner.ungrouped_only").getString(), false, mx, my, 0xAA2680EB);
        bx = placePill(g, font, BTN_NONE, bx + 3, ty,
                Component.translatable("quest_clusters_editor.archiver.select_none").getString(), false, mx, my, 0xAA2680EB);

        String addGroupLbl = Component.translatable("quest_clusters_editor.outliner.create_group_btn").getString();
        int addW = font.width(addGroupLbl) + 10;
        setBox(BTN_ADD_GROUP, x + w - 8 - addW, ty, addW, 13);
        drawPill(g, font, BTN_ADD_GROUP, addGroupLbl, false, mx, my, 0xAA246B48);

        int inputX = bx + 6;
        int inputW = Math.max(54, BTN_ADD_GROUP[0] - 4 - inputX);
        setBox(BOX_NEW_GROUP, inputX, ty, inputW, 13);
        g.fill(inputX, ty, inputX + inputW, ty + 13, inputFocused ? 0xFF0B0E15 : 0xCC0D1018);
        g.renderOutline(inputX, ty, inputW, 13, inputFocused ? 0xFF48E5FF : 0x44FFFFFF);
        if (newGroupText.isEmpty() && !inputFocused) {
            String ph = Component.translatable("quest_clusters_editor.outliner.new_group_hint").getString();
            g.drawString(font, font.plainSubstrByWidth(ph, inputW - 6), inputX + 4, ty + 3, 0xFF6F7B8E, false);
        } else {
            String caret = inputFocused && (System.currentTimeMillis() / 500L) % 2L == 0L ? "|" : "";
            String shown = font.plainSubstrByWidth(newGroupText, Math.max(12, inputW - 10)) + caret;
            g.drawString(font, shown, inputX + 4, ty + 3, 0xFFFFFFFF, false);
        }

        // Tree area
        listX = x + 8;
        listY = ty + 17;
        listW = w - 16;
        listH = Math.max(ROW_H * 3, h - 41 - 26);
        listRowsCap = Math.max(1, listH / ROW_H);
        int maxScroll = Math.max(0, visibleRows.size() - listRowsCap);
        scrollRow = Mth.clamp(scrollRow, 0, maxScroll);

        g.fill(listX, listY, listX + listW, listY + listH, 0xE60E1017);
        g.renderOutline(listX, listY, listW, listH, 0x38FFFFFF);

        int rowW = listW - (maxScroll > 0 ? 8 : 2);
        int end = Math.min(visibleRows.size(), scrollRow + listRowsCap);
        int dropLineY = -1;

        for (int i = scrollRow; i < end; i++) {
            TreeRow row = visibleRows.get(i);
            int ry = listY + 1 + (i - scrollRow) * ROW_H;
            boolean hov = mx >= listX + 1 && mx < listX + 1 + rowW && my >= ry && my < ry + ROW_H - 1;

            if (row instanceof TreeRow.GroupHeader gh) {
                GroupNode gn = gh.group();
                boolean focused = gn.id == focusedGroupId;
                int bg = dragging && hov ? 0x662680EB : (focused ? 0x4422304A : 0x2B1E2433);
                g.fill(listX + 1, ry, listX + 1 + rowW, ry + ROW_H - 1, bg);
                g.fill(listX + 1, ry, listX + 3, ry + ROW_H - 1,
                        gn.isPendingNew() ? 0xFF34D399 : (gn.isDefault ? 0xFF94A3B8 : 0xFF60A5FA));

                String chev = gn.expanded ? "▾" : "▸";
                g.drawString(font, chev, listX + 7, ry + 4, 0xFFD0DAE8, false);
                Icons.BOOK.draw(g, listX + 16, ry + 3, 10, 10);

                String badge = gn.isPendingNew() ? " [NEW]" : "";
                String countStr = " (" + gn.chapters.size() + ")";
                String label = gn.title + badge + countStr;
                g.drawString(font, font.plainSubstrByWidth(label, Math.max(40, rowW - 80)),
                        listX + 29, ry + 4, gn.isPendingNew() ? 0xFF6EE7B7 : 0xFFF0F6FF, false);

                // Inline mini buttons on group header: [A-Z] and (if non-default) [↑] [↓]
                int rbx = listX + 1 + rowW - 4;
                if (!gn.isDefault) {
                    rbx -= 13;
                    drawMiniTag(g, font, rbx, ry + 2, 12, 12, "↓", mx, my, gh.groupIndex() < groups.size() - 1);
                    rbx -= 14;
                    drawMiniTag(g, font, rbx, ry + 2, 12, 12, "↑", mx, my, gh.groupIndex() > 1);
                }
                if (gn.chapters.size() >= 2) {
                    rbx -= 22;
                    drawMiniTag(g, font, rbx, ry + 2, 20, 12, "A-Z", mx, my, true);
                }
            } else if (row instanceof TreeRow.ChapterEntry ce) {
                Chapter ch = ce.chapter();
                boolean isChk = checkedChapters.contains(ch.id);
                boolean isDragged = dragging && (ch == dragAnchorChapter || (checkedChapters.contains(dragAnchorChapter.id) && isChk));
                if (isDragged) {
                    g.fill(listX + 1, ry, listX + 1 + rowW, ry + ROW_H - 1, 0x33FFB830);
                } else if (isChk) {
                    g.fill(listX + 1, ry, listX + 1 + rowW, ry + ROW_H - 1, hov ? 0x502680EB : 0x342680EB);
                } else if (hov) {
                    g.fill(listX + 1, ry, listX + 1 + rowW, ry + ROW_H - 1, 0x1EFFFFFF);
                }

                g.drawString(font, isChk ? "☑" : "☐", listX + 14, ry + 4,
                        isChk ? 0xFF5CE1E6 : 0xFF8A96A8, false);
                Icon icon = ch.getIcon();
                if (icon != null && !icon.isEmpty()) {
                    icon.draw(g, listX + 26, ry + 2, 12, 12);
                }
                String qCount = ch.getQuests().size() + " Q";
                int qw = font.width(qCount) + 6;
                String chTitle = ch.getTitle().getString();
                if (chTitle.isBlank()) chTitle = Long.toHexString(ch.id);
                g.drawString(font, font.plainSubstrByWidth(chTitle, Math.max(40, rowW - 44 - qw)),
                        listX + 42, ry + 4, isChk ? 0xFFFFFFFF : 0xFFDCE4F0, false);
                g.drawString(font, qCount, listX + 1 + rowW - qw, ry + 4, 0xFF7D889A, false);

                if (dragging && hov) {
                    boolean insertAfter = (my - ry) >= (ROW_H / 2);
                    dropLineY = insertAfter ? (ry + ROW_H - 1) : ry;
                }
            }
        }

        if (dropLineY >= listY && dropLineY <= listY + listH) {
            g.fill(listX + 12, dropLineY - 1, listX + rowW, dropLineY + 1, 0xFF48E5FF);
        }

        if (maxScroll > 0) {
            int sbX = listX + listW - 5;
            int sbH = listH - 2;
            g.fill(sbX, listY + 1, sbX + 3, listY + 1 + sbH, 0x22FFFFFF);
            int th = Math.max(12, sbH * listRowsCap / Math.max(1, visibleRows.size()));
            int tyThumb = listY + 1 + (sbH - th) * scrollRow / maxScroll;
            g.fill(sbX, tyThumb, sbX + 3, tyThumb + th, 0x99FFFFFF);
        }

        // Bottom action bar
        int ay = y + h - 21;
        boolean hasChk = !checkedChapters.isEmpty();
        boolean canMoveOrder = hasChk || (focusedGroupId != 0L && groups.size() > 2);
        int bxAct = x + 8;
        bxAct = placeActionBtn(g, font, ACT_MOVE_GROUP, bxAct, ay,
                Component.translatable("quest_clusters_editor.outliner.move_to_group").getString(), hasChk, mx, my, 0xCC6B46C1) + 3;
        bxAct = placeActionBtn(g, font, ACT_TOP, bxAct, ay, "⇈", canMoveOrder, mx, my, 0xCC2B4C7E) + 2;
        bxAct = placeActionBtn(g, font, ACT_UP, bxAct, ay, "↑", canMoveOrder, mx, my, 0xCC2B4C7E) + 2;
        bxAct = placeActionBtn(g, font, ACT_DOWN, bxAct, ay, "↓", canMoveOrder, mx, my, 0xCC2B4C7E) + 2;
        bxAct = placeActionBtn(g, font, ACT_BOTTOM, bxAct, ay, "⇊", canMoveOrder, mx, my, 0xCC2B4C7E) + 3;
        bxAct = placeActionBtn(g, font, ACT_SORT_AZ, bxAct, ay, "A–Z", true, mx, my, 0xCC2B7A78) + 4;

        String applyLbl = Component.translatable("quest_clusters_editor.outliner.apply").getString();
        int applyW = Math.max(76, x + w - 8 - bxAct);
        setBox(ACT_APPLY, x + w - 8 - applyW, ay, applyW, 15);
        drawActionBtn(g, font, ACT_APPLY, applyLbl, true, mx, my, 0xCC1F8A5B);
    }

    @Override
    public boolean mousePressed(MouseButton button) {
        int mx = getMouseX(), my = getMouseY();
        if (button.isLeft()) {
            inputFocused = inside(mx, my, BOX_NEW_GROUP);
            if (inputFocused) return true;

            if (inside(mx, my, BTN_CLOSE)) {
                playClickSound();
                close();
                return true;
            }
            if (inside(mx, my, BTN_ALL)) {
                groups.forEach(gn -> gn.chapters.forEach(c -> checkedChapters.add(c.id)));
                playClickSound();
                return true;
            }
            if (inside(mx, my, BTN_UNGROUPED)) {
                checkedChapters.clear();
                for (GroupNode gn : groups) {
                    if (gn.isDefault) gn.chapters.forEach(c -> checkedChapters.add(c.id));
                }
                playClickSound();
                return true;
            }
            if (inside(mx, my, BTN_NONE)) {
                checkedChapters.clear();
                playClickSound();
                return true;
            }
            if (inside(mx, my, BTN_ADD_GROUP)) {
                addPendingGroup(newGroupText, true);
                newGroupText = "";
                playClickSound();
                return true;
            }

            // Tree clicks
            if (mx >= listX && mx < listX + listW - 6 && my >= listY + 1 && my < listY + listH) {
                int idx = scrollRow + (my - (listY + 1)) / ROW_H;
                if (idx >= 0 && idx < visibleRows.size()) {
                    TreeRow row = visibleRows.get(idx);
                    int maxScroll = Math.max(0, visibleRows.size() - listRowsCap);
                    int rowW = listW - (maxScroll > 0 ? 8 : 2);

                    if (row instanceof TreeRow.GroupHeader gh) {
                        GroupNode gn = gh.group();
                        focusedGroupId = gn.id;
                        int rbx = listX + 1 + rowW - 4;
                        if (!gn.isDefault) {
                            rbx -= 13;
                            if (mx >= rbx && mx < rbx + 12) {
                                nudgeOrder(1);
                                playClickSound();
                                return true;
                            }
                            rbx -= 14;
                            if (mx >= rbx && mx < rbx + 12) {
                                nudgeOrder(-1);
                                playClickSound();
                                return true;
                            }
                        }
                        if (gn.chapters.size() >= 2) {
                            rbx -= 22;
                            if (mx >= rbx && mx < rbx + 20) {
                                sortGroupAZ(gn);
                                playClickSound();
                                return true;
                            }
                        }
                        gn.expanded = !gn.expanded;
                        rebuildRows();
                        playClickSound();
                        return true;
                    } else if (row instanceof TreeRow.ChapterEntry ce) {
                        focusedGroupId = ce.group().id;
                        dragAnchorChapter = ce.chapter();
                        dragStartY = my;
                        dragging = false;
                        return true;
                    }
                }
            }

            // Bottom buttons
            if (!checkedChapters.isEmpty() && inside(mx, my, ACT_MOVE_GROUP)) {
                playClickSound();
                openMoveToGroupMenu();
                return true;
            }
            if (inside(mx, my, ACT_TOP)) {
                nudgeOrder(-2);
                playClickSound();
                return true;
            }
            if (inside(mx, my, ACT_UP)) {
                nudgeOrder(-1);
                playClickSound();
                return true;
            }
            if (inside(mx, my, ACT_DOWN)) {
                nudgeOrder(1);
                playClickSound();
                return true;
            }
            if (inside(mx, my, ACT_BOTTOM)) {
                nudgeOrder(2);
                playClickSound();
                return true;
            }
            if (inside(mx, my, ACT_SORT_AZ)) {
                sortTargetAZ();
                playClickSound();
                return true;
            }
            if (inside(mx, my, ACT_APPLY)) {
                playClickSound();
                applyToServer();
                questScreen.openGui();
                return true;
            }
        }
        return super.mousePressed(button);
    }

    @Override
    public void mouseReleased(MouseButton button) {
        if (button.isLeft() && dragAnchorChapter != null) {
            int mx = getMouseX(), my = getMouseY();
            Chapter anchor = dragAnchorChapter;
            boolean wasDragging = dragging;
            dragAnchorChapter = null;
            dragging = false;

            if (!wasDragging) {
                if (!checkedChapters.remove(anchor.id)) checkedChapters.add(anchor.id);
                playClickSound();
            } else if (mx >= listX && mx < listX + listW && my >= listY + 1 && my < listY + listH) {
                int idx = scrollRow + (my - (listY + 1)) / ROW_H;
                if (idx >= 0 && idx < visibleRows.size()) {
                    performDropAtRow(anchor, idx, my - (listY + 1 + (idx - scrollRow) * ROW_H));
                    playClickSound();
                }
            }
        }
        super.mouseReleased(button);
    }

    private void performDropAtRow(Chapter anchor, int rowIdx, int localY) {
        TreeRow targetRow = visibleRows.get(rowIdx);
        List<Chapter> moving = new ArrayList<>();
        if (checkedChapters.contains(anchor.id)) {
            moving.addAll(extractCheckedInVisualOrder());
        } else {
            for (GroupNode g : groups) g.chapters.remove(anchor);
            moving.add(anchor);
        }
        if (moving.isEmpty()) return;

        if (targetRow instanceof TreeRow.GroupHeader gh) {
            gh.group().chapters.addAll(moving);
            gh.group().expanded = true;
            focusedGroupId = gh.group().id;
        } else if (targetRow instanceof TreeRow.ChapterEntry ce) {
            GroupNode g = ce.group();
            int pos = g.chapters.indexOf(ce.chapter());
            if (pos < 0) {
                g.chapters.addAll(moving);
            } else {
                boolean after = localY >= ROW_H / 2;
                g.chapters.addAll(after ? pos + 1 : pos, moving);
            }
            focusedGroupId = g.id;
        }
        rebuildRows();
    }

    private void openMoveToGroupMenu() {
        List<ContextMenuItem> items = new ArrayList<>();
        for (GroupNode gn : groups) {
            String suffix = gn.isPendingNew() ? " [NEW]" : "";
            items.add(new ContextMenuItem(Component.literal(gn.title + suffix), Icons.BOOK,
                    b -> moveCheckedToGroup(gn)));
        }
        openContextMenu(items);
    }

    @Override
    public boolean keyPressed(Key key) {
        if (inputFocused) {
            if (key.is(GLFW.GLFW_KEY_ESCAPE)) {
                inputFocused = false;
                return true;
            }
            if (key.is(GLFW.GLFW_KEY_ENTER) || key.is(GLFW.GLFW_KEY_KP_ENTER)) {
                addPendingGroup(newGroupText, true);
                newGroupText = "";
                inputFocused = false;
                playClickSound();
                return true;
            }
            if (key.is(GLFW.GLFW_KEY_BACKSPACE)) {
                if (!newGroupText.isEmpty()) {
                    newGroupText = Screen.hasControlDown() ? "" : newGroupText.substring(0, newGroupText.length() - 1);
                }
                return true;
            }
            if (key.is(GLFW.GLFW_KEY_V) && Screen.hasControlDown()) {
                String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
                if (clip != null && !clip.isBlank()) {
                    String s = (newGroupText + clip.strip());
                    newGroupText = s.substring(0, Math.min(48, s.length()));
                }
                return true;
            }
            return true;
        }
        return super.keyPressed(key);
    }

    @Override
    public boolean charTyped(char c, KeyModifiers mods) {
        if (inputFocused && c >= 32 && c != 127 && newGroupText.length() < 48) {
            newGroupText += c;
            return true;
        }
        return super.charTyped(c, mods);
    }

    //? if neoforge {
    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (scrollBy(sy)) return true;
        return super.mouseScrolled(mx, my, sx, sy);
    }
    //?} else {
    /*@Override
    public boolean mouseScrolled(double scroll) {
        if (scrollBy(scroll)) return true;
        return super.mouseScrolled(scroll);
    }
    *///?}

    private boolean scrollBy(double scroll) {
        int maxScroll = Math.max(0, visibleRows.size() - listRowsCap);
        if (maxScroll <= 0) return false;
        scrollRow = Mth.clamp(scrollRow + (scroll > 0 ? -2 : 2), 0, maxScroll);
        return true;
    }

    @Override
    public boolean onClosedByKey(Key key) {
        if (inputFocused && !key.esc()) return false;
        if (super.onClosedByKey(key)) {
            close();
            return true;
        }
        return false;
    }

    /** {@link #close} goes to the next screen itself: the library must not close that one again. */
    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void onBack() { // Backspace
        close();
    }

    private static void drawMiniTag(GuiGraphics g, Font font, int x, int y, int w, int h, String label,
                                    int mx, int my, boolean enabled) {
        boolean hov = enabled && mx >= x && mx < x + w && my >= y && my < y + h;
        g.fill(x, y, x + w, y + h, hov ? 0x55FFFFFF : 0x1EFFFFFF);
        g.renderOutline(x, y, w, h, hov ? 0xAAFFFFFF : 0x33FFFFFF);
        g.drawCenteredString(font, label, x + w / 2, y + 2,
                !enabled ? 0xFF5A6577 : (hov ? 0xFFFFFFFF : 0xFFC5D1E0));
    }

    private static int placePill(GuiGraphics g, Font font, int[] box, int x, int y, String label,
                                 boolean active, int mx, int my, int activeBg) {
        int pw = font.width(label) + 8;
        setBox(box, x, y, pw, 13);
        drawPill(g, font, box, label, active, mx, my, activeBg);
        return x + pw;
    }

    private static void drawPill(GuiGraphics g, Font font, int[] box, String label, boolean active,
                                 int mx, int my, int activeBg) {
        boolean hov = inside(mx, my, box);
        g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3],
                active ? activeBg : (hov ? 0x36FFFFFF : 0x1AFFFFFF));
        g.renderOutline(box[0], box[1], box[2], box[3], active ? 0xAAFFFFFF : 0x38FFFFFF);
        g.drawCenteredString(font, label, box[0] + box[2] / 2, box[1] + 2,
                active || hov ? 0xFFFFFFFF : 0xFFC2CEDE);
    }

    private static int placeActionBtn(GuiGraphics g, Font font, int[] box, int x, int y, String label,
                                      boolean enabled, int mx, int my, int bg) {
        int bw = Math.max(16, font.width(label) + 10);
        setBox(box, x, y, bw, 15);
        drawActionBtn(g, font, box, label, enabled, mx, my, bg);
        return x + bw;
    }

    private static void drawActionBtn(GuiGraphics g, Font font, int[] box, String label, boolean enabled,
                                      int mx, int my, int bg) {
        boolean hov = enabled && inside(mx, my, box);
        int fill = !enabled ? 0x22FFFFFF : (hov ? (0xFF000000 | (bg & 0x00FFFFFF)) : bg);
        g.fill(box[0], box[1], box[0] + box[2], box[1] + box[3], fill);
        g.renderOutline(box[0], box[1], box[2], box[3], enabled ? (hov ? 0xFFFFFFFF : 0x77FFFFFF) : 0x28FFFFFF);
        String clipped = font.plainSubstrByWidth(label, Math.max(12, box[2] - 4));
        g.drawCenteredString(font, clipped, box[0] + box[2] / 2, box[1] + 4,
                enabled ? 0xFFFFFFFF : 0xFF778292);
    }

    private static void setBox(int[] box, int x, int y, int w, int h) {
        box[0] = x;
        box[1] = y;
        box[2] = w;
        box[3] = h;
    }

    private static boolean inside(int mx, int my, int[] box) {
        return box[2] > 0 && mx >= box[0] && mx < box[0] + box[2] && my >= box[1] && my < box[1] + box[3];
    }
}
