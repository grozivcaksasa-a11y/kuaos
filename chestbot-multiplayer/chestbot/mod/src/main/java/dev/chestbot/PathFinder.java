package dev.chestbot;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.*;

/** Простой A*: ходьба, прыжок на 1 блок вверх, спуск до 3 блоков. Ничего не ломает. */
public final class PathFinder {
    private record Node(BlockPos pos, Node parent, double g, double f) {}
    private record Step(BlockPos pos, double cost) {}

    public static List<BlockPos> find(World w, BlockPos start, Vec3d target, int maxNodes) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Map<BlockPos, Double> best = new HashMap<>();
        Set<BlockPos> closed = new HashSet<>();
        open.add(new Node(start, null, 0, h(start, target)));
        best.put(start, 0.0);
        int count = 0;
        while (!open.isEmpty() && count < maxNodes) {
            Node n = open.poll();
            if (!closed.add(n.pos())) continue;
            count++;
            if (isGoal(n.pos(), target)) return rebuild(n);
            for (Step s : neighbors(w, n.pos())) {
                if (closed.contains(s.pos())) continue;
                double g = n.g() + s.cost();
                Double old = best.get(s.pos());
                if (old != null && old <= g) continue;
                best.put(s.pos(), g);
                open.add(new Node(s.pos(), n, g, g + h(s.pos(), target)));
            }
        }
        return null;
    }

    private static double h(BlockPos p, Vec3d t) {
        return Math.max(0, new Vec3d(p.getX() + .5, p.getY() + 1.62, p.getZ() + .5).distanceTo(t) - 3.0);
    }

    private static boolean isGoal(BlockPos p, Vec3d t) {
        return new Vec3d(p.getX() + .5, p.getY() + 1.62, p.getZ() + .5).distanceTo(t) < 3.5;
    }

    private static List<BlockPos> rebuild(Node n) {
        LinkedList<BlockPos> out = new LinkedList<>();
        while (n.parent() != null) { out.addFirst(n.pos()); n = n.parent(); }
        return out;
    }

    private static boolean passable(World w, BlockPos p) {
        BlockState s = w.getBlockState(p);
        return s.getCollisionShape(w, p).isEmpty() && s.getFluidState().isEmpty();
    }

    private static boolean standable(World w, BlockPos p) {
        return passable(w, p) && passable(w, p.up())
                && !w.getBlockState(p.down()).getCollisionShape(w, p.down()).isEmpty()
                && w.getBlockState(p.down()).getFluidState().isEmpty();
    }

    private static List<Step> neighbors(World w, BlockPos pos) {
        List<Step> out = new ArrayList<>(8);
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos p = pos.offset(d);
            if (standable(w, p)) { out.add(new Step(p, 1)); continue; }
            // шаг вверх на 1
            if (passable(w, pos.up(2)) && standable(w, p.up())) { out.add(new Step(p.up(), 2)); continue; }
            // спуск до 3 блоков
            if (passable(w, p) && passable(w, p.up())) {
                for (int k = 1; k <= 3; k++) {
                    if (!passable(w, p.down(k - 1))) break;
                    if (standable(w, p.down(k))) { out.add(new Step(p.down(k), 1 + 0.5 * k)); break; }
                }
            }
        }
        return out;
    }
}
