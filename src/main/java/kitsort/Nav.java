package kitsort;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.*;

/** Поиск пути в обход блоков и прицел по сундуку мимо рамок. */
final class Nav {
    private static final double REACH = 4.2;
    private static final double[] POINTS = {0.5, 0.15, 0.85};

    private record Node(BlockPos pos, int cost) {}

    /** Точка сундука, которую видно из eye и не закрывает рамка. null, если такой нет. */
    static BlockHitResult aim(Minecraft mc, Vec3 eye, BlockPos chest) {
        List<BlockPos> halves = new ArrayList<>();
        halves.add(chest);
        BlockState state = mc.level.getBlockState(chest);
        if (!(state.getBlock() instanceof ChestBlock)) return null;
        if (state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            halves.add(chest.relative(ChestBlock.getConnectedDirection(state)));
        }
        List<Entity> entities = mc.level.getEntities(mc.player, new AABB(eye, Vec3.atCenterOf(chest)).inflate(2));
        for (BlockPos half : halves) {
            VoxelShape shape = mc.level.getBlockState(half).getShape(mc.level, half);
            if (shape.isEmpty()) continue;
            AABB box = shape.bounds().move(half);
            for (double fx : POINTS) for (double fy : POINTS) for (double fz : POINTS) {
                Vec3 to = new Vec3(box.minX + fx * box.getXsize(), box.minY + fy * box.getYsize(),
                        box.minZ + fz * box.getZsize());
                BlockHitResult hit = mc.level.clip(new ClipContext(eye, to,
                        ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
                if (hit.getType() != HitResult.Type.BLOCK || !halves.contains(hit.getBlockPos())) continue;
                if (eye.distanceTo(hit.getLocation()) > REACH) continue;
                if (!covered(entities, eye, hit.getLocation())) return hit;
            }
        }
        return null;
    }

    private static boolean covered(List<Entity> entities, Vec3 from, Vec3 to) {
        for (Entity e : entities) {
            if (e.isPickable() && e.getBoundingBox().inflate(e.getPickRadius()).clip(from, to).isPresent()) {
                return true;
            }
        }
        return false;
    }

    /** Путь от ног игрока до места, откуда можно открыть сундук. null, если пути нет. */
    static List<BlockPos> find(Minecraft mc, BlockPos chest) {
        BlockPos start = feet(mc);
        Map<BlockPos, BlockPos> from = new HashMap<>();
        Map<BlockPos, Integer> best = new HashMap<>();
        PriorityQueue<Node> queue = new PriorityQueue<>(Comparator.comparingInt(Node::cost));
        best.put(start, 0);
        queue.add(new Node(start, 0));
        int checked = 0;
        while (!queue.isEmpty() && checked++ < 3000) {
            Node node = queue.poll();
            BlockPos p = node.pos();
            if (node.cost() > best.get(p)) continue;
            Vec3 eye = new Vec3(p.getX() + 0.5, p.getY() + (onChest(mc, p) ? 1.495 : 1.62), p.getZ() + 0.5);
            if (eye.distanceTo(Vec3.atCenterOf(chest)) < 5.5 && aim(mc, eye, chest) != null) {
                LinkedList<BlockPos> path = new LinkedList<>();
                for (BlockPos c = p; c != null; c = from.get(c)) path.addFirst(c);
                return path;
            }
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos side = p.relative(dir);
                BlockPos next = null;
                int step = 1;
                if (standable(mc, side)) {
                    next = side;
                } else if (standable(mc, side.above()) && free(mc, p.above(2))) {
                    next = side.above(); // запрыгнуть
                    step = 3;
                } else if (free(mc, side) && free(mc, side.above())) {
                    for (int d = 1; d <= 2; d++) { // спрыгнуть
                        if (standable(mc, side.below(d))) {
                            next = side.below(d);
                            step = 2;
                            break;
                        }
                        if (!free(mc, side.below(d))) break;
                    }
                }
                if (next == null) continue;
                if (onChest(mc, next)) step += 2; // по полу лучше, чем по сундукам
                int cost = node.cost() + step;
                if (cost < best.getOrDefault(next, Integer.MAX_VALUE)) {
                    best.put(next, cost);
                    from.put(next, p);
                    queue.add(new Node(next, cost));
                }
            }
        }
        return null;
    }

    static BlockPos feet(Minecraft mc) {
        return BlockPos.containing(mc.player.getX(), mc.player.getY() + 0.2, mc.player.getZ());
    }

    private static boolean onChest(Minecraft mc, BlockPos p) {
        return mc.level.getBlockState(p.below()).getBlock() instanceof ChestBlock;
    }

    private static boolean standable(Minecraft mc, BlockPos p) {
        if (!free(mc, p) || !free(mc, p.above())) return false;
        BlockPos below = p.below();
        if (danger(mc, below)) return false;
        VoxelShape shape = mc.level.getBlockState(below).getCollisionShape(mc.level, below);
        if (shape.isEmpty()) return false;
        double top = shape.max(Direction.Axis.Y);
        return top >= 0.5 && top <= 1.0; // заборы и стены не считаются
    }

    private static boolean free(Minecraft mc, BlockPos p) {
        if (danger(mc, p)) return false;
        VoxelShape shape = mc.level.getBlockState(p).getCollisionShape(mc.level, p);
        return shape.isEmpty() || shape.max(Direction.Axis.Y) <= 0.2;
    }

    private static boolean danger(Minecraft mc, BlockPos p) {
        String n = BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(p).getBlock()).getPath();
        return n.equals("lava") || n.equals("magma_block") || n.equals("fire") || n.equals("cactus")
                || n.equals("cobweb");
    }
}
