package com.questclusters.editor.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java engines for Phase 3 refactoring:
 * <ul>
 *   <li>Case-sensitive / case-insensitive literal text replacement with exact match counting.</li>
 *   <li>Cluster title-icon item ID replacement (preserving optional SNBT component/tag suffixes).</li>
 *   <li>Minimal adjacent-swap sequence planner ({@link SwapStep}) that transforms a current chapter or chapter-group
 *       ordering into any user-arranged target ordering using FTB Quests' native single-step move operations.</li>
 * </ul>
 */
public final class BatchReplaceEngine {

    public record TextResult(String text, int replacements) {
    }

    /** One adjacent move step compatible with FTB Quests' {@code MoveChapter} / {@code MoveChapterGroup} events. */
    public record SwapStep(long id, boolean moveUp) {
    }

    private BatchReplaceEngine() {
    }

    /**
     * Replaces all occurrences of {@code find} with {@code replace} inside {@code input}.
     * Never enters infinite loops even when {@code replace} contains {@code find}.
     */
    public static TextResult replaceText(String input, String find, String replace, boolean caseSensitive) {
        if (input == null || input.isEmpty() || find == null || find.isEmpty()) {
            return new TextResult(input == null ? "" : input, 0);
        }
        String rep = replace == null ? "" : replace;
        String haystack = caseSensitive ? input : input.toLowerCase(Locale.ROOT);
        String needle = caseSensitive ? find : find.toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            return new TextResult(input, 0);
        }

        int idx = haystack.indexOf(needle);
        if (idx < 0) {
            return new TextResult(input, 0);
        }

        StringBuilder sb = new StringBuilder(input.length() + 16);
        int cursor = 0;
        int count = 0;
        int nLen = find.length();
        while (idx >= 0) {
            sb.append(input, cursor, idx).append(rep);
            cursor = idx + nLen;
            count++;
            idx = haystack.indexOf(needle, cursor);
        }
        sb.append(input, cursor, input.length());
        String result = sb.toString();
        if (result.equals(input)) {
            return new TextResult(input, 0);
        }
        return new TextResult(result, count);
    }

    /**
     * Replaces the item registry ID inside a cluster title icon specification ({@code "item:<ns>:<path>"} or
     * {@code "item:<ns>:<path>{...}"} / {@code "item:<ns>:<path>[...]"}), returning {@code null} if unchanged.
     */
    public static String replaceClusterIconItem(String iconSpec, String oldItemId, String newItemId) {
        if (iconSpec == null || !iconSpec.startsWith("item:") || oldItemId == null || newItemId == null) {
            return null;
        }
        String oldNorm = normalizeItemId(oldItemId);
        String newNorm = normalizeItemId(newItemId);
        if (oldNorm.isEmpty() || newNorm.isEmpty() || oldNorm.equals(newNorm)) {
            return null;
        }
        String body = iconSpec.substring("item:".length()).strip();
        int split = body.length();
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '{' || c == '[' || Character.isWhitespace(c)) {
                split = i;
                break;
            }
        }
        String curId = normalizeItemId(body.substring(0, split));
        if (!curId.equals(oldNorm)) {
            return null;
        }
        return "item:" + newNorm + body.substring(split);
    }

    public static String normalizeItemId(String raw) {
        if (raw == null) return "";
        String s = raw.strip().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return "";
        return s.contains(":") ? s : ("minecraft:" + s);
    }

    /**
     * Plans the minimal sequence of adjacent {@code moveUp = true} bubble/insertion swaps that reorders {@code current}
     * to match {@code desiredOrder}. Any IDs in {@code current} omitted from {@code desiredOrder} keep their relative
     * order at the end; any IDs in {@code desiredOrder} absent from {@code current} are ignored.
     */
    public static List<SwapStep> planSwapsToOrder(List<Long> current, List<Long> desiredOrder) {
        if (current == null || current.size() <= 1 || desiredOrder == null || desiredOrder.isEmpty()) {
            return List.of();
        }
        List<Long> working = new ArrayList<>(current);
        List<Long> target = new ArrayList<>(working.size());
        for (long id : desiredOrder) {
            if (working.contains(id) && !target.contains(id)) {
                target.add(id);
            }
        }
        for (long id : working) {
            if (!target.contains(id)) {
                target.add(id);
            }
        }

        List<SwapStep> steps = new ArrayList<>();
        for (int targetIdx = 0; targetIdx < target.size(); targetIdx++) {
            long wantId = target.get(targetIdx);
            int curIdx = working.indexOf(wantId);
            while (curIdx > targetIdx) {
                // Swap working[curIdx] with working[curIdx - 1] via moveUp(wantId, true)
                long prev = working.get(curIdx - 1);
                working.set(curIdx - 1, wantId);
                working.set(curIdx, prev);
                steps.add(new SwapStep(wantId, true));
                curIdx--;
            }
        }
        return steps;
    }
}
