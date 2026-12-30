package com.agentkosticka.spongeplanner;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.Shapes;
import java.util.*;
import java.util.concurrent.CancellationException;

/** Read-only vanilla water ticks after a sponge placement. Only the captured survey is visible. */
final class WaterSettlement {
    private static final int SOURCE=8,FALL=9,NO_DROP=100;
    private static final int MAX_TICKS=65536,MAX_WORK=3000000;
    private static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private static final Direction[] NEIGHBOURS={Direction.WEST,Direction.EAST,Direction.DOWN,Direction.UP,Direction.NORTH,Direction.SOUTH};
    private static final Drainage.Cell AIR=new Drainage.Cell(false,false,0,false,63,Drainage.Kind.AIR,null,SpongeSearch.Cell.DRY);
    private static final Drainage.Cell WALL=new Drainage.Cell(false,false,0,true,0,Drainage.Kind.WALL,null,SpongeSearch.Cell.DRY);
    private static final Drainage.Cell UNKNOWN=new Drainage.Cell(false,false,0,false,63,Drainage.Kind.UNKNOWN,null,SpongeSearch.Cell.UNKNOWN);
    private static final Comparator<BlockPos> POSITION=Comparator.<BlockPos>comparingInt(p->p.getY()).reversed().thenComparingInt(p->p.getX()).thenComparingInt(p->p.getZ());
    private static int amount(int code){return Math.min(code,8);}

    /** Immutable snapshots are shared between candidate jobs. External selected-out water is fixed. */
    record State(Map<BlockPos,Drainage.Cell> terrain,Map<BlockPos,Integer> water,Set<BlockPos> fixedExternal,
                 Set<BlockPos> blocked,Set<BlockPos> washed,boolean partial,boolean settled,boolean settledRenewal,Set<BlockPos> pocketWater){
        State {
            terrain=Map.copyOf(terrain);water=Map.copyOf(water);fixedExternal=Set.copyOf(fixedExternal);
            blocked=Set.copyOf(blocked);washed=Set.copyOf(washed);
            var dynamic=new HashSet<>(water.keySet());dynamic.removeAll(fixedExternal);pocketWater=Set.copyOf(dynamic);
        }
        int code(BlockPos p){return water.getOrDefault(p,0);}
        boolean supportExists(BlockPos p){
            if(blocked.contains(p))return true;if(washed.contains(p))return false;
            var c=terrain.getOrDefault(p,UNKNOWN);
            return c.known()&&(c.kind()==Drainage.Kind.WALL||c.kind()==Drainage.Kind.BLUE_ICE||c.kind()==Drainage.Kind.CONTAINER)
                    &&(c.solid()||c.faces()!=63||c.collision()!=null&&!c.collision().isEmpty());
        }
        SpongeSearch.Cell cell(BlockPos p){
            if(blocked.contains(p))return SpongeSearch.Cell.DRY;
            var c=terrain.getOrDefault(p,UNKNOWN);
            if(!c.known())return SpongeSearch.Cell.UNKNOWN;
            int code=code(p);if(code==0)return SpongeSearch.Cell.DRY;
            if(!washed.contains(p)&&c.kind()==Drainage.Kind.CONTAINER)return SpongeSearch.Cell.WATERLOGGED;
            if(!washed.contains(p)&&c.absorbableKind()==SpongeSearch.Cell.PLANT)return SpongeSearch.Cell.PLANT;
            return code==1?SpongeSearch.Cell.THIN_FLOW:SpongeSearch.Cell.OPEN_WATER;
        }
    }
    record Result(State state,Set<BlockPos> touched,boolean partial,boolean limited,int ticks,int work){}
    static State initial(Drainage.Data data,Set<BlockPos> pocket,Set<BlockPos> wall){
        var water=new HashMap<BlockPos,Integer>();var external=new HashSet<BlockPos>();
        boolean partial=false;
        for(var e:data.cells().entrySet())if(e.getValue().known()&&e.getValue().code()>0&&!wall.contains(e.getKey())){
            water.put(e.getKey(),e.getValue().code());if(!pocket.contains(e.getKey()))external.add(e.getKey());
        }
        for(BlockPos p:pocket)if(!data.cells().containsKey(p)||!data.cells().get(p).known())partial=true;
        return new State(data.cells(),water,external,wall,Set.of(),partial,false,data.renewal(),Set.of());
    }
    static Result settle(State state,boolean renewal){return new WaterSettlement(state,renewal).run(null,List.of(),true);}
    static Result afterSponge(State state,BlockPos origin,List<BlockPos> orderedAbsorbed,boolean renewal){
        return new WaterSettlement(state,renewal).run(origin,orderedAbsorbed,false);
    }
    private record Task(BlockPos pos,int due,long sequence){}
    private final State old;
    private final boolean renewal;
    private final Map<BlockPos,Integer> water;
    private final Set<BlockPos> blocked,washed,touched=new LinkedHashSet<>(),directRemoved=new HashSet<>();
    private final PriorityQueue<Task> queue=new PriorityQueue<>(Comparator.comparingInt(Task::due).thenComparingLong(Task::sequence));
    private final Map<BlockPos,Task> queued=new HashMap<>();
    private int now,ticks,work;
    private long sequence;
    private boolean partial,limited;
    private WaterSettlement(State state,boolean renewal){
        this.old=state;this.renewal=renewal;water=new HashMap<>(state.water);blocked=new HashSet<>(state.blocked);washed=new HashSet<>(state.washed);partial=state.partial;
    }
    private Drainage.Cell land(BlockPos p){
        if(blocked.contains(p))return WALL;if(washed.contains(p))return AIR;return old.terrain.getOrDefault(p,UNKNOWN);
    }
    private int code(BlockPos p){return water.getOrDefault(p,0);}
    private boolean fixed(BlockPos p){return old.fixedExternal.contains(p);}
    private boolean open(BlockPos p,Direction d){return land(p).open(d);}
    private boolean pass(BlockPos p,Direction d,BlockPos n){
        var a=land(p);var b=land(n);
        return a.open(d)&&b.open(d.getOpposite())&&(a.collision()==null||b.collision()==null||!Shapes.mergedFaceOccludes(a.collision(),b.collision(),d));
    }
    private boolean admits(Drainage.Cell c){return c.kind()==Drainage.Kind.AIR||c.kind()==Drainage.Kind.WASHABLE;}
    private boolean flowable(BlockPos p,int c){var land=land(p);return admits(land)||land.kind()==Drainage.Kind.CONTAINER&&c==SOURCE&&code(p)==0;}
    private void update(BlockPos p){
        if(code(p)==0){queued.remove(p);return;}
        int due=now+5;Task prev=queued.get(p);if(prev!=null&&prev.due<=due)return;
        Task task=new Task(p,due,sequence++);queued.put(p,task);queue.add(task);
    }
    private void neighbours(BlockPos p){update(p);for(Direction side:NEIGHBOURS)update(p.relative(side));}
    private void remove(BlockPos p,boolean sponge){
        if(fixed(p)){partial=true;return;}
        if(!land(p).known())partial=true;
        if(code(p)>0){water.remove(p);touched.add(p);directRemoved.add(p);}
        if(sponge){blocked.add(p);washed.remove(p);}
        else if(land(p).kind()==Drainage.Kind.WASHABLE)washed.add(p);
        neighbours(p);
    }
    private void set(BlockPos p,int value){
        if(value==code(p))return;
        if(fixed(p)){partial=true;return;}
        var block=land(p);if(!block.known()){partial=true;return;}
        if(value>0&&admits(block))for(Direction d:SIDES){
            var n=land(p.relative(d));
            if(n.kind()==Drainage.Kind.BLUE_ICE){blocked.add(p);value=0;break;}
            if(!n.known()&&block.open(d))partial=true;
        }
        if(value==0)water.remove(p);else{
            water.put(p,value);if(block.kind()==Drainage.Kind.WASHABLE)washed.add(p);
        }
        touched.add(p);neighbours(p);
    }
    private boolean hole(BlockPos p){
        BlockPos below=p.below();var floor=land(below);
        if(!floor.known()){if(open(p,Direction.DOWN))partial=true;return false;}
        return pass(p,Direction.DOWN,below)&&(code(below)>0||flowable(below,FALL));
    }
    private int nextWater(BlockPos p){
        int strongest=0,sources=0;boolean unknown=false;
        for(Direction d:SIDES){
            BlockPos n=p.relative(d);var c=land(n);
            if(!c.known()){if(open(p,d))unknown=true;continue;}
            if(!pass(p,d,n))continue;
            int adjacent=code(n);strongest=Math.max(strongest,amount(adjacent));if(adjacent==SOURCE)sources++;
        }
        if(sources>=2&&renewal){
            BlockPos below=p.below();var c=land(below);
            if(c.solid()||code(below)==SOURCE)return SOURCE;if(!c.known())unknown=true;
        }
        BlockPos above=p.above();var roof=land(above);
        if(!roof.known()){if(open(p,Direction.UP))unknown=true;}
        else if(code(above)>0&&pass(p,Direction.UP,above))return FALL;
        int next=Math.max(0,strongest-1);
        if(unknown){partial=true;int prior=old.code(p);if(amount(prior)>next&&!directRemoved.contains(p))return prior;}
        return next;
    }
    private record Search(BlockPos p,int distance){}
    private int slope(BlockPos origin,BlockPos entry){
        var todo=new ArrayDeque<Search>();var visited=new HashSet<BlockPos>();
        todo.add(new Search(entry,0));visited.add(origin);visited.add(entry);
        while(!todo.isEmpty()){
            if(++work>MAX_WORK){limited=true;return NO_DROP;}
            var cur=todo.removeFirst();var p=cur.p;
            if(hole(p))return cur.distance;if(cur.distance>=4)continue;
            for(Direction d:SIDES){
                var n=p.relative(d);if(visited.contains(n)||!open(p,d))continue;
                var c=land(n);if(!c.known()){partial=true;continue;}
                if(flowable(n,FALL)&&code(n)!=SOURCE&&pass(p,d,n)){visited.add(n);todo.addLast(new Search(n,cur.distance+1));}
            }
        }
        return NO_DROP;
    }
    private void tick(BlockPos p){
        int here=code(p);if(here==0)return;
        if(here!=SOURCE&&!fixed(p)){
            int fresh=nextWater(p);if(fresh!=here)set(p,fresh);here=code(p);if(here==0)return;
        }
        BlockPos below=p.below();var floor=land(below);
        if(!floor.known()&&open(p,Direction.DOWN)){partial=true;return;}
        if(code(below)==0&&pass(p,Direction.DOWN,below)&&(admits(floor)||floor.kind()==Drainage.Kind.CONTAINER)){
            int down=nextWater(below);
            if(down!=0&&flowable(below,down)){
                set(below,down);int sources=0;for(Direction side:SIDES)if(code(p.relative(side))==SOURCE)sources++;
                if(sources<3)return;
            }
        }
        if(here!=SOURCE&&hole(p)||amount(here)<=1)return;
        int best=NO_DROP+1;int[] costs={NO_DROP+1,NO_DROP+1,NO_DROP+1,NO_DROP+1},states=new int[4];
        for(int i=0;i<4;i++){
            Direction d=SIDES[i];BlockPos n=p.relative(d);var target=land(n);int adjacent=code(n);
            if(!target.known()){if(open(p,d))partial=true;continue;}
            if(adjacent==SOURCE||!pass(p,d,n)||!admits(target)&&target.kind()!=Drainage.Kind.CONTAINER)continue;
            int state=nextWater(n);if(!flowable(n,state)||state==0)continue;
            costs[i]=slope(p,n);states[i]=state;best=Math.min(best,costs[i]);
        }
        if(limited)return;
        if(best<=NO_DROP)for(int i=0;i<4;i++)if(costs[i]==best){BlockPos n=p.relative(SIDES[i]);if(code(n)==0)set(n,states[i]);}
    }
    private Result run(BlockPos origin,List<BlockPos> absorbed,boolean allExisting){
        boolean previouslySettled=old.settled&&old.settledRenewal==renewal;
        if(origin==null&&previouslySettled)return new Result(old,Set.of(),old.partial,false,0,0);
        if(origin!=null){remove(origin,true);for(BlockPos p:absorbed)if(!p.equals(origin))remove(p,false);}
        // Initial naturally unsettled flowing water must also receive its ticks.
        // Sources only receive an initial tick for a settle-only baseline, or as
        // a result of a real removal/changed neighbouring cell.
        if(!previouslySettled){
            var starting=new ArrayList<>(water.keySet());starting.sort(POSITION);
            for(BlockPos p:starting)if(!fixed(p)&&(allExisting||code(p)!=SOURCE)){
                update(p);
                if(allExisting)for(Direction side:NEIGHBOURS){BlockPos n=p.relative(side);if(fixed(n))update(n);}
            }
        }
        while(!queue.isEmpty()&&!limited&&ticks<MAX_TICKS){
            if((ticks&127)==0&&Thread.currentThread().isInterrupted())throw new CancellationException();
            Task task=queue.remove();if(queued.get(task.pos)!=task)continue;
            queued.remove(task.pos);now=task.due;tick(task.pos);ticks++;
            if(++work>MAX_WORK)limited=true;
        }
        limited|=!queue.isEmpty();partial|=limited;
        var result=new State(old.terrain,water,old.fixedExternal,blocked,washed,partial,!limited,renewal,Set.of());
        return new Result(result,Set.copyOf(touched),partial,limited,now,work);
    }
}
