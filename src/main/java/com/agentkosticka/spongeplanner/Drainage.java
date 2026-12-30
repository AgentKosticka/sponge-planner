package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import java.util.*;

/** Conservative, source-fed settlement over already surveyed cells. No world access. */
final class Drainage {
    private static final Direction[] DOWNSTREAM={Direction.DOWN,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};
    private static final Direction[] INCOMING={Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};
    private static final Direction[] SIDES={Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};
    /** Amount/falling are preserved separately: full-height falling water is never a source. */
    record Cell(boolean source,boolean falling,int amount,boolean solid,int faces) {
        boolean open(Direction d) { return (faces&(1<<d.ordinal()))!=0; }
    }
    record Data(Map<BlockPos,Cell> cells,boolean renewal) {
        Data { cells=Map.copyOf(cells); }
        Data withRenewal(boolean value) { return new Data(cells,value); }
        Set<BlockPos> sources() {
            var out=new HashSet<BlockPos>(); for(var e:cells.entrySet()) if(e.getValue().source())out.add(e.getKey()); return Set.copyOf(out);
        }
    }
    record Summary(int sources,int flowing,int natural,int unplannedSources,boolean unknownFeed,boolean renewalRisk) {}
    record Effect(int sources,Set<BlockPos> settling,Set<BlockPos> risky,Set<BlockPos> renewed,boolean refill,boolean uncertain) {}
    private record Reach(Map<BlockPos,Integer> strength) { boolean feeds(BlockPos p) { return strength.containsKey(p); } }
    private final Set<BlockPos> pocket,wall;
    private final Map<BlockPos,Cell> cells;
    private final Set<BlockPos> sources,unknown;
    private final boolean renewal;

    Drainage(WaterSurvey.MapView map,Set<BlockPos> pocket,Set<BlockPos> wall,Data data) {
        this.pocket=pocket;this.wall=wall;cells=data.cells;renewal=data.renewal;
        var src=new HashSet<BlockPos>();var edge=new HashSet<BlockPos>();
        for(var p:pocket) {
            var c=cells.get(p);
            if(c==null || c.amount()==0) edge.add(p); // never invent a source for missing metadata
            else if(c.source()) src.add(p);
            for(var side:INCOMING) {
                var n=p.relative(side);
                if(wall.contains(n)||pocket.contains(n)||!open(p,side)) continue;
                var neighbour=map.cell(n);
                if(neighbour==SpongeSearch.Cell.UNKNOWN || neighbour.absorbable() && pass(p,side,n))edge.add(p);
            }
        }
        sources=Set.copyOf(src);unknown=Set.copyOf(edge);
    }
    Set<BlockPos> sources() {return sources;}
    boolean unknownFeed() {return !unknown.isEmpty();}
    int sourcesIn(Set<BlockPos> set) {int n=0;for(var p:set)if(sources.contains(p))n++;return n;}

    private boolean open(BlockPos p,Direction d) {var c=cells.get(p);return c==null||c.open(d);}
    private boolean pass(BlockPos p,Direction d,BlockPos n) {return open(p,d)&&open(n,d.getOpposite());}
    private boolean valid(BlockPos p,Set<BlockPos> blocked) {return pocket.contains(p)&&!blocked.contains(p);}
    /** The initial body can already contain source-free water waiting to decay. */
    Set<BlockPos> settlingBefore(Set<BlockPos> remaining) {
        var live=confirmedSources(remaining);var feed=reach(live,unknown,wall);
        var out=new HashSet<BlockPos>();for(var p:remaining)if(!source(p)&&!feed.feeds(p))out.add(p);return out;
    }
    private boolean source(BlockPos p) {return sources.contains(p);}
    private Set<BlockPos> confirmedSources(Set<BlockPos> remaining) {
        var live=new HashSet<BlockPos>(sources);live.retainAll(remaining);return live;
    }

    Effect after(Set<BlockPos> remaining,Set<BlockPos> removed,Set<BlockPos> used,BlockPos next) {
        var blocked=new HashSet<BlockPos>(wall);blocked.addAll(used);blocked.add(next);
        var live=confirmedSources(remaining);int before=live.size();live.removeAll(removed);int removedSources=before-live.size();
        var possible=new HashSet<BlockPos>(live);
        if(renewal) regenerate(possible,blocked);
        var renewed=new HashSet<>(possible);renewed.removeAll(live);
        Reach known=reach(possible,Set.of(),blocked),unknownReach=unknown.isEmpty()?new Reach(Map.of()):reach(Set.of(),unknown,blocked);
        var settling=new HashSet<BlockPos>();var risky=new HashSet<BlockPos>();boolean uncertain=false;
        for(var p:remaining) {
            if(p.equals(next))continue;
            if(removed.contains(p)) {
                if(known.feeds(p)||unknownReach.feeds(p))risky.add(p);
                if(unknownReach.feeds(p))uncertain=true;
            } else if(!source(p)&&!known.feeds(p)&&!unknownReach.feeds(p)) settling.add(p);
        }
        return new Effect(removedSources,Set.copyOf(settling),Set.copyOf(risky),Set.copyOf(renewed),!risky.isEmpty()||!renewed.isEmpty(),uncertain);
    }

    /** Source conversion is possible with two horizontal sources and a supported floor.
     * Missing or partial terrain is conservative: never promise a permanent dry cell on it.
     * This is a risk check, not a promise to simulate every intervening server fluid tick. */
    private void regenerate(Set<BlockPos> live,Set<BlockPos> blocked) {
        if(live.size()<2)return;
        var queue=new ArrayDeque<BlockPos>();var queued=new HashSet<BlockPos>();
        for(var p:live) for(Direction d:SIDES) offer(p.relative(d),queue,queued,live,blocked);
        while(!queue.isEmpty()) {
            var p=queue.removeFirst();queued.remove(p);
            int neighbours=0;
            for(Direction d:SIDES) {var n=p.relative(d);if(live.contains(n)&&pass(p,d,n))neighbours++;}
            var below=p.below();var floor=cells.get(below);
            if(neighbours<2||!(blocked.contains(below)||live.contains(below)||floor==null||floor.solid())) continue;
            if(live.add(p)) {
                for(Direction d:SIDES)offer(p.relative(d),queue,queued,live,blocked);
                offer(p.above(),queue,queued,live,blocked);
            }
        }
    }
    private void offer(BlockPos p,ArrayDeque<BlockPos> q,Set<BlockPos> queued,Set<BlockPos> live,Set<BlockPos> blocked) {
        if(valid(p,blocked)&&!live.contains(p)&&queued.add(p))q.addLast(p);
    }

    /** Downward flow regains full falling strength; horizontal flow loses a level. The
     * actual slope selection is deliberately over-approximated: if another source could
     * feed a cell, it stays provisional rather than being claimed dry. Never flow uphill. */
    private Reach reach(Set<BlockPos> live,Set<BlockPos> uncertain,Set<BlockPos> blocked) {
        var strength=new HashMap<BlockPos,Integer>(); var queue=new ArrayDeque<BlockPos>();
        for(var s:live) seed(s,8,blocked,strength,queue);
        for(var s:uncertain) seed(s,8,blocked,strength,queue);
        while(!queue.isEmpty()) {
            var p=queue.removeFirst();int amount=strength.get(p);
            for(var d:DOWNSTREAM) {
                var n=p.relative(d);int next=d==Direction.DOWN?8:amount-1;
                if(next>0&&pass(p,d,n))seed(n,next,blocked,strength,queue);
            }
        }
        return new Reach(strength);
    }
    private void seed(BlockPos p,int strength,Set<BlockPos> blocked,Map<BlockPos,Integer> values,ArrayDeque<BlockPos> queue) {
        if(valid(p,blocked)&&strength>values.getOrDefault(p,0)){values.put(p,strength);queue.addLast(p);}
    }
}
