package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.BiPredicate;

/** A journal of changes to the cells actually seen during a survey, not a rescan of the world. */
final class SurveyChanges<S> {
    private final Map<BlockPos,S> observed = new HashMap<>();
    private final LinkedHashSet<BlockPos> changed = new LinkedHashSet<>();
    private final Set<BlockPos> unverified=new HashSet<>();

    void observe(BlockPos p,S state) { observed.put(p.immutable(),state); unverified.remove(p); }
    void frontier(BlockPos p) { if(!observed.containsKey(p)) observed.put(p.immutable(),null); }
    void note(BlockPos p) { if (observed.containsKey(p)) changed.add(p.immutable()); }
    void chunk(int x,int z) {
        for (var p:observed.keySet()) if ((p.getX()>>4)==x && (p.getZ()>>4)==z) changed.add(p);
    }
    void retain(Predicate<BlockPos> relevant) {
        observed.keySet().removeIf(p->!relevant.test(p)); changed.retainAll(observed.keySet()); unverified.retainAll(observed.keySet());
    }
    void prioritize(BlockPos p) {
        if(!changed.remove(p))return;
        var rest=new LinkedHashSet<>(changed);changed.clear();changed.add(p);changed.addAll(rest);
    }
    boolean pending() { return !changed.isEmpty(); }
    boolean hasUnverified() { return !unverified.isEmpty(); }

    /** Changed hidden or unloaded cells remain queued until visible; neither leaks into a plan. */
    boolean advance(int budget,Function<BlockPos,S> read,Predicate<BlockPos> visible) {
        return advance(budget,Long.MAX_VALUE,read,visible,(p,state)->true);
    }
    boolean advance(int budget,long deadline,Function<BlockPos,S> read,Predicate<BlockPos> visible,
                    BiPredicate<BlockPos,S> materialChange) {
        boolean dirty=false;
        int n=Math.min(budget,changed.size());
        var retry=new ArrayList<BlockPos>();
        for(int i=0;i<n && (i==0 || System.nanoTime()<deadline);i++) {
            var it=changed.iterator(); var p=it.next(); it.remove();
            S before=observed.get(p), after=read.apply(p);
            if(after==null) { if(before!=null)unverified.add(p); retry.add(p); continue; }
            if(Objects.equals(before,after)) { unverified.remove(p); continue; }
            if(!visible.test(p)) { if(before!=null)unverified.add(p); retry.add(p); continue; }
            unverified.remove(p); observed.put(p,after); dirty |= materialChange.test(p,after);
        }
        changed.addAll(retry); return dirty;
    }
}
