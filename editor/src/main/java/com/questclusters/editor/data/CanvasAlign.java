package com.questclusters.editor.data;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure-geometry alignment, equal-spacing distribution, grid snapping, and Adobe-style Smart Guide detection
 * in quest-canvas coordinates.
 */
public final class CanvasAlign {
    public static final int ALIGN_LEFT = 0;
    public static final int ALIGN_CENTER_X = 1;
    public static final int ALIGN_RIGHT = 2;
    public static final int ALIGN_TOP = 3;
    public static final int ALIGN_MIDDLE_Y = 4;
    public static final int ALIGN_BOTTOM = 5;
    public static final int DISTRIBUTE_H = 6;
    public static final int DISTRIBUTE_V = 7;
    public static final int SNAP_GRID = 8;

    public static final String[] ACTION_KEYS = {
            "align_left", "align_center_x", "align_right",
            "align_top", "align_middle_y", "align_bottom",
            "distribute_h", "distribute_v", "snap_grid"
    };

    private CanvasAlign() {
    }

    public record Box(long id, double x, double y, double w, double h) {
        public double left() {
            return x - w * 0.5D;
        }

        public double right() {
            return x + w * 0.5D;
        }

        public double top() {
            return y - h * 0.5D;
        }

        public double bottom() {
            return y + h * 0.5D;
        }

        public Box shifted(double dx, double dy) {
            return new Box(id, x + dx, y + dy, w, h);
        }
    }

    public record Move(long id, double x, double y) {
    }

    /** A magenta alignment guide line in canvas coordinates. */
    public record GuideLine(boolean vertical, double pos, double spanMin, double spanMax) {
    }

    /** A cyan equal-spacing indicator across two equal gaps (A..B and B..C) in canvas coordinates. */
    public record EqualGap(boolean horizontal, double crossPos,
                           double firstStart, double firstEnd,
                           double secondStart, double secondEnd, double gap) {
    }

    public record SnapResult(double dx, double dy, List<GuideLine> guides, List<EqualGap> gaps) {
        public static final SnapResult EMPTY = new SnapResult(0D, 0D, List.of(), List.of());
    }

    public static Box boundsOf(List<Box> boxes) {
        if (boxes.isEmpty()) return new Box(0L, 0D, 0D, 0D, 0D);
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (Box b : boxes) {
            minX = Math.min(minX, b.left());
            maxX = Math.max(maxX, b.right());
            minY = Math.min(minY, b.top());
            maxY = Math.max(maxY, b.bottom());
        }
        return new Box(0L, (minX + maxX) * 0.5D, (minY + maxY) * 0.5D, maxX - minX, maxY - minY);
    }

    /** Computes new positions for {@code selected} under one of the 9 align / distribute / grid actions. */
    public static List<Move> apply(int action, List<Box> selected, double gridStep) {
        if (selected == null || selected.size() < 2) return List.of();
        if ((action == DISTRIBUTE_H || action == DISTRIBUTE_V) && selected.size() < 3) return List.of();
        Box bounds = boundsOf(selected);
        List<Move> out = new ArrayList<>();

        if (action == DISTRIBUTE_H) {
            List<Box> sorted = new ArrayList<>(selected);
            sorted.sort(Comparator.comparingDouble(Box::x).thenComparingLong(Box::id));
            double firstLeft = sorted.get(0).left();
            double lastRight = sorted.get(sorted.size() - 1).right();
            double sumW = sorted.stream().mapToDouble(Box::w).sum();
            double span = lastRight - firstLeft;
            if (span - sumW >= -1e-4) {
                double gap = (span - sumW) / (sorted.size() - 1);
                double cursor = firstLeft + sorted.get(0).w();
                for (int i = 1; i < sorted.size() - 1; i++) {
                    Box b = sorted.get(i);
                    double nx = snapClean(cursor + gap + b.w() * 0.5D);
                    addIfMoved(out, b, nx, b.y());
                    cursor += gap + b.w();
                }
            } else {
                double x0 = sorted.get(0).x(), x1 = sorted.get(sorted.size() - 1).x();
                for (int i = 1; i < sorted.size() - 1; i++) {
                    Box b = sorted.get(i);
                    double nx = snapClean(x0 + (x1 - x0) * i / (sorted.size() - 1D));
                    addIfMoved(out, b, nx, b.y());
                }
            }
            return out;
        }

        if (action == DISTRIBUTE_V) {
            List<Box> sorted = new ArrayList<>(selected);
            sorted.sort(Comparator.comparingDouble(Box::y).thenComparingLong(Box::id));
            double firstTop = sorted.get(0).top();
            double lastBottom = sorted.get(sorted.size() - 1).bottom();
            double sumH = sorted.stream().mapToDouble(Box::h).sum();
            double span = lastBottom - firstTop;
            if (span - sumH >= -1e-4) {
                double gap = (span - sumH) / (sorted.size() - 1);
                double cursor = firstTop + sorted.get(0).h();
                for (int i = 1; i < sorted.size() - 1; i++) {
                    Box b = sorted.get(i);
                    double ny = snapClean(cursor + gap + b.h() * 0.5D);
                    addIfMoved(out, b, b.x(), ny);
                    cursor += gap + b.h();
                }
            } else {
                double y0 = sorted.get(0).y(), y1 = sorted.get(sorted.size() - 1).y();
                for (int i = 1; i < sorted.size() - 1; i++) {
                    Box b = sorted.get(i);
                    double ny = snapClean(y0 + (y1 - y0) * i / (sorted.size() - 1D));
                    addIfMoved(out, b, b.x(), ny);
                }
            }
            return out;
        }

        double step = gridStep > 0D ? gridStep : 0.5D;
        for (Box b : selected) {
            double nx = b.x(), ny = b.y();
            switch (action) {
                case ALIGN_LEFT -> nx = bounds.left() + b.w() * 0.5D;
                case ALIGN_CENTER_X -> nx = bounds.x();
                case ALIGN_RIGHT -> nx = bounds.right() - b.w() * 0.5D;
                case ALIGN_TOP -> ny = bounds.top() + b.h() * 0.5D;
                case ALIGN_MIDDLE_Y -> ny = bounds.y();
                case ALIGN_BOTTOM -> ny = bounds.bottom() - b.h() * 0.5D;
                case SNAP_GRID -> {
                    nx = Math.round(b.x() / step) * step;
                    ny = Math.round(b.y() / step) * step;
                }
                default -> {
                }
            }
            addIfMoved(out, b, snapClean(nx), snapClean(ny));
        }
        return out;
    }

    private static double snapClean(double v) {
        return Math.round(v * 1024D) / 1024D;
    }

    private static void addIfMoved(List<Move> out, Box b, double nx, double ny) {
        if (Math.abs(nx - b.x()) > 1e-5 || Math.abs(ny - b.y()) > 1e-5) {
            out.add(new Move(b.id(), nx, ny));
        }
    }

    /**
     * Detects edge/centre alignments and equal-spacing intervals between {@code target} and {@code others},
     * optionally returning magnetic snap deltas {@code (dx, dy)} within {@code threshold}.
     */
    public static SnapResult computeGuides(Box target, List<Box> others, double threshold, boolean allowSnap) {
        if (others == null || others.isEmpty()) return SnapResult.EMPTY;

        double bestDx = 0D, bestAbsX = threshold + 1e-6;
        double bestDy = 0D, bestAbsY = threshold + 1e-6;
        boolean snappedX = false, snappedY = false;

        double[] tx = {target.left(), target.x(), target.right()};
        double[] ty = {target.top(), target.y(), target.bottom()};

        for (Box o : others) {
            double[] ox = {o.left(), o.x(), o.right()};
            for (double a : tx) {
                for (double b : ox) {
                    double d = b - a;
                    double ad = Math.abs(d);
                    if (ad <= threshold && ad < bestAbsX) {
                        bestAbsX = ad;
                        bestDx = d;
                        snappedX = true;
                    }
                }
            }
            double[] oy = {o.top(), o.y(), o.bottom()};
            for (double a : ty) {
                for (double b : oy) {
                    double d = b - a;
                    double ad = Math.abs(d);
                    if (ad <= threshold && ad < bestAbsY) {
                        bestAbsY = ad;
                        bestDy = d;
                        snappedY = true;
                    }
                }
            }
        }

        // Check equal-gap snap along X and Y against nearby row/column peers
        List<Box> rowPeers = new ArrayList<>();
        List<Box> colPeers = new ArrayList<>();
        for (Box o : others) {
            if (Math.abs(o.y() - target.y()) <= Math.max(3.5D, (o.h() + target.h()) * 1.5D)) rowPeers.add(o);
            if (Math.abs(o.x() - target.x()) <= Math.max(3.5D, (o.w() + target.w()) * 1.5D)) colPeers.add(o);
        }
        rowPeers.sort(Comparator.comparingDouble(Box::x));
        colPeers.sort(Comparator.comparingDouble(Box::y));

        Double eqDx = findEqualGapDelta(target, rowPeers, true, threshold);
        if (eqDx != null && Math.abs(eqDx) < bestAbsX) {
            bestDx = eqDx;
            bestAbsX = Math.abs(eqDx);
            snappedX = true;
        }
        Double eqDy = findEqualGapDelta(target, colPeers, false, threshold);
        if (eqDy != null && Math.abs(eqDy) < bestAbsY) {
            bestDy = eqDy;
            bestAbsY = Math.abs(eqDy);
            snappedY = true;
        }

        double dx = allowSnap && snappedX ? snapClean(bestDx) : 0D;
        double dy = allowSnap && snappedY ? snapClean(bestDy) : 0D;
        Box placed = target.shifted(dx, dy);

        // Collect all active alignment guide lines at the placed position
        double eps = allowSnap ? 0.015D : Math.min(0.05D, threshold);
        List<GuideLine> guides = new ArrayList<>();
        double[] px = {placed.left(), placed.x(), placed.right()};
        double[] py = {placed.top(), placed.y(), placed.bottom()};

        for (double xVal : px) {
            double minSpan = placed.top(), maxSpan = placed.bottom();
            boolean hit = false;
            for (Box o : others) {
                if (Math.abs(o.left() - xVal) <= eps || Math.abs(o.x() - xVal) <= eps || Math.abs(o.right() - xVal) <= eps) {
                    minSpan = Math.min(minSpan, o.top());
                    maxSpan = Math.max(maxSpan, o.bottom());
                    hit = true;
                }
            }
            if (hit) guides.add(new GuideLine(true, xVal, minSpan - 0.35D, maxSpan + 0.35D));
        }

        for (double yVal : py) {
            double minSpan = placed.left(), maxSpan = placed.right();
            boolean hit = false;
            for (Box o : others) {
                if (Math.abs(o.top() - yVal) <= eps || Math.abs(o.y() - yVal) <= eps || Math.abs(o.bottom() - yVal) <= eps) {
                    minSpan = Math.min(minSpan, o.left());
                    maxSpan = Math.max(maxSpan, o.right());
                    hit = true;
                }
            }
            if (hit) guides.add(new GuideLine(false, yVal, minSpan - 0.35D, maxSpan + 0.35D));
        }

        List<EqualGap> gaps = new ArrayList<>();
        collectEqualGaps(placed, rowPeers, true, eps, gaps);
        collectEqualGaps(placed, colPeers, false, eps, gaps);

        if (dx == 0D && dy == 0D && guides.isEmpty() && gaps.isEmpty()) {
            return SnapResult.EMPTY;
        }
        return new SnapResult(dx, dy, guides, gaps);
    }

    private static Double findEqualGapDelta(Box target, List<Box> sortedPeers, boolean horiz, double threshold) {
        if (sortedPeers.size() < 2) return null;
        double best = 0D, bestAbs = threshold + 1e-6;
        boolean found = false;
        for (int i = 0; i < sortedPeers.size() - 1; i++) {
            Box a = sortedPeers.get(i), b = sortedPeers.get(i + 1);
            double gapAB = horiz ? (b.left() - a.right()) : (b.top() - a.bottom());
            if (gapAB < -0.05D || gapAB > 12D) continue;

            // Case 1: A -> B -> Target
            double wantAfter = horiz ? (b.right() + gapAB + target.w() * 0.5D) : (b.bottom() + gapAB + target.h() * 0.5D);
            double d1 = wantAfter - (horiz ? target.x() : target.y());
            if (Math.abs(d1) <= threshold && Math.abs(d1) < bestAbs) {
                best = d1;
                bestAbs = Math.abs(d1);
                found = true;
            }
            // Case 2: Target -> A -> B
            double wantBefore = horiz ? (a.left() - gapAB - target.w() * 0.5D) : (a.top() - gapAB - target.h() * 0.5D);
            double d2 = wantBefore - (horiz ? target.x() : target.y());
            if (Math.abs(d2) <= threshold && Math.abs(d2) < bestAbs) {
                best = d2;
                bestAbs = Math.abs(d2);
                found = true;
            }
            // Case 3: A -> Target -> B
            double innerSpan = horiz ? (b.left() - a.right() - target.w()) : (b.top() - a.bottom() - target.h());
            if (innerSpan >= -0.05D) {
                double mid = horiz ? (a.right() + innerSpan * 0.5D + target.w() * 0.5D)
                        : (a.bottom() + innerSpan * 0.5D + target.h() * 0.5D);
                double d3 = mid - (horiz ? target.x() : target.y());
                if (Math.abs(d3) <= threshold && Math.abs(d3) < bestAbs) {
                    best = d3;
                    bestAbs = Math.abs(d3);
                    found = true;
                }
            }
        }
        return found ? best : null;
    }

    private static void collectEqualGaps(Box placed, List<Box> peers, boolean horiz, double eps, List<EqualGap> out) {
        if (peers.size() < 2) return;
        List<Box> all = new ArrayList<>(peers.size() + 1);
        all.addAll(peers);
        all.add(placed);
        all.sort(horiz ? Comparator.comparingDouble(Box::x) : Comparator.comparingDouble(Box::y));
        int idx = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i) == placed) {
                idx = i;
                break;
            }
        }
        if (idx < 0) return;
        // Check triples containing idx: (idx-2, idx-1, idx), (idx-1, idx, idx+1), (idx, idx+1, idx+2)
        for (int start = Math.max(0, idx - 2); start <= Math.min(idx, all.size() - 3); start++) {
            Box a = all.get(start), b = all.get(start + 1), c = all.get(start + 2);
            double g1 = horiz ? (b.left() - a.right()) : (b.top() - a.bottom());
            double g2 = horiz ? (c.left() - b.right()) : (c.top() - b.bottom());
            if (g1 >= 0.05D && g1 <= 12D && Math.abs(g1 - g2) <= eps * 1.5D) {
                double cross = horiz ? ((a.y() + b.y() + c.y()) / 3D) : ((a.x() + b.x() + c.x()) / 3D);
                if (horiz) {
                    out.add(new EqualGap(true, cross, a.right(), b.left(), b.right(), c.left(), (g1 + g2) * 0.5D));
                } else {
                    out.add(new EqualGap(false, cross, a.bottom(), b.top(), b.bottom(), c.top(), (g1 + g2) * 0.5D));
                }
                return;
            }
        }
    }
}
