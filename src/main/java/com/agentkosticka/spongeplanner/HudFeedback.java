package com.agentkosticka.spongeplanner;

import net.minecraft.network.chat.Component;
import java.util.List;
import static com.agentkosticka.spongeplanner.HudPanel.Row;

final class HudFeedback {
    private HudFeedback() {}

    private static Row row(int color,String key,Object... values) {
        return new Row(Component.translatable("sponge-planner."+key,values),color);
    }

    static List<Row> areaRows(DrainRoute.Result route,boolean provisional,boolean projected) {
        if(route==null)return List.of();
        String water=route.modeled()!=null?"area.hypothetical":route.open()?"area.water_min":projected?"area.projected":"area.header";
        var layout=route.suggestion();
        if(layout!=null && layout.automatic()){
            var guide=AreaPlanner.construction();
            int filled=guide==null?0:layout.blocks().size()-guide.unfinished().size()-guide.unseen();
            return List.of(row(0xe9ece3,"area.sponges_after_wall",layout.route().size()),
                    row(0x7ad8d2,water,route.pocket().size()-filled));
        }
        Row count=route.steps().isEmpty() && route.unplanned()>0
                ?row(0xe9ece3,"area.no_count")
                :row(0xe9ece3,RouteDisplay.countKey(route,provisional||projected),route.steps().size());
        return List.of(
                count,
                row(0x7ad8d2,water,route.pocket().size()));
    }
}
