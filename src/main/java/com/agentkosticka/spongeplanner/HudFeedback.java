package com.agentkosticka.spongeplanner;

import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

import static com.agentkosticka.spongeplanner.HudPanel.Row;

/** Stable, factual HUD labels; target markers already show where each sponge goes. */
final class HudFeedback {
    private static final int GOLD=0xffda63,SEA=0x7ad8d2,AMBER=0xf19150,CHALK=0xe9ece3,MINT=0xb9cfc5;
    private HudFeedback() {}

    static Row row(int color,String key,Object... values) {
        return new Row(Component.translatable("sponge-planner."+key,values),color);
    }

    static List<Row> spotRows(SpongeSearch.Plan plan,boolean alternative,Component key,boolean keyReady) {
        var rows=new ArrayList<Row>();
        if(plan!=null&&!plan.absorbed().isEmpty()) {
            if(alternative) rows.add(row(GOLD,"spot.better"));
            rows.add(row(CHALK,"counts",plan.absorbed().size(),plan.edges().size()));
            if(plan.partial()) rows.add(row(AMBER,"area.unknown_blocks"));
        }
        rows.add(keyReady?row(MINT,"area.prompt",key):row(MINT,"area.bind"));
        return rows;
    }

    static List<Row> areaRows(DrainRoute.Result r,boolean remembered,boolean refreshing,boolean settling,
                              boolean projected,boolean unavailable,boolean showDivider,Component key,Component shift,boolean keyReady){
        var rows=new ArrayList<Row>();
        if(r==null||unavailable) {
            rows.add(row(SEA,unavailable?"area.unavailable":"area.scanning"));
        } else {
            boolean trial=r.modeled()!=null;
            if(projected) rows.add(row(trial?AMBER:SEA,trial?"area.projected_wall":"area.projected",r.pocket().size()));
            else if(!trial&&r.pockets()>1) rows.add(row(SEA,"area.pockets",r.pockets(),r.pocket().size()));
            else rows.add(row(trial?AMBER:SEA,trial?"area.hypothetical":"area.header",r.pocket().size()));
            if(r.steps().isEmpty()&&r.partitionRequired())rows.add(row(AMBER,"area.partition_required"));
            else rows.add(row(CHALK,RouteDisplay.countKey(r,remembered||refreshing||projected),r.steps().size()));
            if(r.drainage()!=null) rows.add(row(CHALK,"area.sources_flows",r.drainage().sources(),r.drainage().flowing()));
            if(trial) rows.add(row(AMBER,r.modeled().blocks().size()==1?"area.wall_one":"area.wall",r.modeled().blocks().size()));
            if(r.steps().isEmpty()&&settling) rows.add(row(CHALK,"area.water_settling"));
            else if(r.pocket().isEmpty()) rows.add(row(CHALK,projected?"area.projected_dry":r.partial()?"area.lost":"area.dry"));
            else if(r.steps().isEmpty()&&!r.partitionRequired()) {
                if(r.drainage()!=null&&r.drainage().sources()==0)
                    rows.add(row(r.unplanned()==0?CHALK:AMBER,r.unplanned()==0?"area.natural_only":"area.source_unknown"));
                else if(r.drainage()!=null&&r.drainage().natural()>0) rows.add(row(AMBER,"area.wait_flow"));
                else rows.add(row(AMBER,"area.reposition"));
            } else if(!r.steps().isEmpty()) {
                var next=r.steps().getFirst();
                rows.add(row(GOLD,"area.next_drain",next.totalDry(),next.sources()));
                if(settling)rows.add(row(CHALK,"area.water_settling"));
                if(!next.settling().isEmpty()) rows.add(row(CHALK,"area.settling",next.settling().size()));
            }
            if(r.unplanned()>0&&!r.partitionRequired()) rows.add(row(AMBER,"area.uncovered",r.unplanned()));
            if(r.partitionRequired()&&!r.steps().isEmpty())rows.add(row(AMBER,"area.partition_remaining",r.unplanned()));
            if(r.open()) rows.add(row(AMBER,"area.open",r.survey().water().size()));
            if(remembered) rows.add(row(AMBER,"area.remembered"));
            else if(!r.open()&&r.partial()) rows.add(row(AMBER,"area.unknown_blocks"));
            if(r.refill()&&!r.partitionRequired()) rows.add(row(AMBER,r.drainage()!=null&&r.drainage().renewalRisk()?"area.renewal_risk":"area.refill_notice"));
            if(refreshing&&!settling) rows.add(row(MINT,"area.updating"));
            if(keyReady&&(r.modeled()!=null||showDivider&&r.suggestion()!=null)) {
                var combination=shift.copy().append("+").append(key);
                rows.add(r.modeled()!=null?row(MINT,"area.live",combination):row(MINT,"area.try_divider",combination,r.suggestion().blocks().size()));
            }
        }
        rows.add(clearRow(key,keyReady));
        return rows;
    }

    static Row clearRow(Component key,boolean keyReady) {
        return keyReady?row(MINT,"area.clear",key):row(MINT,"area.bind");
    }
}
