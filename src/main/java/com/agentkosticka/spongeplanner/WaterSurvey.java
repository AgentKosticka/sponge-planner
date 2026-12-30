package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** Tracks one selected water area as drainage opens dry gaps between its remaining pools. */
final class WaterSurvey {
    static final int CAP = 2048;
    private static final Direction[] SIDES = Direction.values();

    record MapView(BlockPos seed, Set<BlockPos> water, Map<BlockPos, SpongeSearch.Cell> cells,
                   Set<BlockPos> open, Set<BlockPos> blind, Set<BlockPos> bridges, Set<BlockPos> unseenHistory, Set<BlockPos> sealed) {
        SpongeSearch.Cell cell(BlockPos p) { return cells.getOrDefault(p, SpongeSearch.Cell.UNKNOWN); }
    }

    private final BlockPos anchor;
    private final int radius, cap;
    private final Function<BlockPos, SpongeSearch.Cell> view;
    private final Predicate<BlockPos> dryPassage;
    private final boolean trackHistory;
    private final Set<BlockPos> history;
    private final Iterator<BlockPos> starts;
    private final Map<BlockPos, SpongeSearch.Cell> cells = new HashMap<>();
    private final Map<BlockPos,Boolean> passage = new HashMap<>();
    private final Set<BlockPos> wet = new LinkedHashSet<>(), open = new HashSet<>(), blind = new HashSet<>();
    private final Set<BlockPos> bridges = new LinkedHashSet<>(), unseenHistory=new LinkedHashSet<>(), sealed=new HashSet<>();
    private final ArrayDeque<BlockPos> queue = new ArrayDeque<>();
    private BlockPos seed, from;
    private boolean started;
    private int face;
    private MapView result;

    WaterSurvey(BlockPos anchor,int radius,int cap,List<BlockPos> starts,Function<BlockPos,SpongeSearch.Cell> view) {
        this(anchor,radius,cap,starts,view,null);
    }

    WaterSurvey(BlockPos anchor,int radius,int cap,List<BlockPos> starts,Function<BlockPos,SpongeSearch.Cell> view,
                Predicate<BlockPos> dryPassage) {
        this.anchor=anchor; this.radius=radius; this.cap=cap; this.starts=starts.iterator();
        this.history=Set.copyOf(starts); this.view=view; this.trackHistory=dryPassage!=null;
        this.dryPassage=trackHistory?dryPassage:p->false;
    }

    int advance(int budget) {
        int work=0;
        while(result==null && work<budget) {
            if(!started && starts.hasNext()) {
                var p=starts.next(); var c=cells.computeIfAbsent(p,view);
                if(within(p) && c.absorbable()) { seed=p; wet.add(p); queue.add(p); started=true; }
                else if(within(p) && c==SpongeSearch.Cell.DRY && passage.computeIfAbsent(p,dryPassage::test)) {
                    bridges.add(p); queue.add(p); started=true;
                } else if (within(p) && c==SpongeSearch.Cell.UNKNOWN && trackHistory) {
                    // Occlusion says nothing about whether an old cell is wet or dry. Use
                    // its prior membership only to revisit independently visible old cells.
                    blind.add(p); unseenHistory.add(p); queue.add(p); started=true;
                } else if(c==SpongeSearch.Cell.UNKNOWN) blind.add(p);
                else if(c==SpongeSearch.Cell.DRY && trackHistory) sealed.add(p);
                work++; continue;
            }
            if(from==null) from=queue.pollFirst();
            if(from==null) {
                result=new MapView(seed==null?anchor:seed,Collections.unmodifiableSet(wet),
                        Collections.unmodifiableMap(cells),Collections.unmodifiableSet(open),
                        Collections.unmodifiableSet(blind),Collections.unmodifiableSet(bridges),
                        Collections.unmodifiableSet(unseenHistory),Collections.unmodifiableSet(sealed));
                continue;
            }
            BlockPos p=from.relative(SIDES[face++]);
            // Crossing an empty gap is bookkeeping, not a way to discover a different pool.
            // From a dry cell only follow cells proven to belong to this selection before.
            if ((!bridges.contains(from) && !unseenHistory.contains(from)) || history.contains(p)) {
                var c=cells.computeIfAbsent(p,view);
                if(c==SpongeSearch.Cell.UNKNOWN) {
                    blind.add(from);
                    if (trackHistory && within(p) && history.contains(p) && !unseenHistory.contains(p)
                            && unseenHistory.size()+bridges.size()<cap*2) {
                        unseenHistory.add(p); queue.addLast(p);
                    }
                } else if(c.absorbable() && !wet.contains(p)) {
                    if(!within(p) || wet.size()>=cap) open.add(from);
                    else { if(seed==null) seed=p; wet.add(p); queue.addLast(p); }
                } else if(c==SpongeSearch.Cell.DRY && trackHistory && history.contains(p) && within(p)
                        && !bridges.contains(p)) {
                    if (!passage.computeIfAbsent(p,dryPassage::test)) sealed.add(p);
                    else if(bridges.size()+unseenHistory.size()<cap*2) { bridges.add(p); queue.addLast(p); }
                    else blind.add(from);
                }
            }
            if(face==SIDES.length) { face=0; from=null; }
            work++;
        }
        return work;
    }

    private boolean within(BlockPos p) {
        return Math.abs(p.getX()-anchor.getX())<=radius && Math.abs(p.getY()-anchor.getY())<=radius
                && Math.abs(p.getZ()-anchor.getZ())<=radius;
    }

    MapView result() { return result; }
}
