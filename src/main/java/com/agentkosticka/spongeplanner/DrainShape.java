package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/** One translucent skin around the next drain, without a grid of interior faces. */
final class DrainShape {
    record Face(Direction side, Vec3 lo, Vec3 hi, boolean risk) {}
    private record Lane(Direction side, int across, int y, double height, boolean risk) {}

    static List<Face> mesh(SpongeSearch.Plan plan, Set<BlockPos> water, Map<BlockPos,Float> heights) {
        Set<BlockPos> cells = new HashSet<>(plan.absorbed());
        Map<Lane,TreeSet<Integer>> runs = new HashMap<>();
        for (var p : cells) {
            double h = water.contains(p.above()) ? 1 : heights.getOrDefault(p,8f/9);
            boolean risk = plan.edges().contains(p);
            for (var side : DrainRoute.SIDES) {
                if (cells.contains(p.relative(side))) continue;
                boolean spanZ = side.getAxis() == Direction.Axis.X;
                int along = spanZ ? p.getZ() : p.getX(), across = spanZ ? p.getX() : p.getZ();
                runs.computeIfAbsent(new Lane(side,across,p.getY(),h,risk),x->new TreeSet<>()).add(along);
            }
        }
        var result = new ArrayList<Face>();
        for (var e:runs.entrySet()) {
            int from=0,last=Integer.MIN_VALUE;
            for (int i:e.getValue()) {
                if (last == Integer.MIN_VALUE) from=i;
                else if (i != last+1) { result.add(face(e.getKey(),from,last+1)); from=i; }
                last=i;
            }
            result.add(face(e.getKey(),from,last+1));
        }
        return List.copyOf(result);
    }

    private static Face face(Lane l, int from, int to) {
        boolean spanZ = l.side.getAxis() == Direction.Axis.X;
        double x0 = spanZ ? l.across : from, x1 = spanZ ? l.across+1 : to;
        double z0 = spanZ ? from : l.across, z1 = spanZ ? to : l.across+1;
        return new Face(l.side, new Vec3(x0,l.y+.006,z0), new Vec3(x1,l.y+l.height+.014,z1),l.risk);
    }
}
