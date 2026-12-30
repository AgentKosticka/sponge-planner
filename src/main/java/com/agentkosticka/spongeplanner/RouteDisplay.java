package com.agentkosticka.spongeplanner;

import java.util.List;

/** The counter and rendered sites refer to one immutable area forecast. */
final class RouteDisplay {
    private RouteDisplay() {}

    static String countKey(DrainRoute.Result route,boolean lastSeen) {
        return !route.open() && !route.partial() && !lastSeen && !route.partitionRequired() && (!route.refill() || !route.waterCodes().isEmpty()) && route.unplanned()==0
                ? "area.sponges_needed" : "area.sponges_planned";
    }

    static List<DrainRoute.Step> marked(DrainRoute.Result route,boolean later) {
        return route.steps().subList(0,later?route.steps().size():Math.min(1,route.steps().size()));
    }

    // Seven-segment digits: top, upper right, lower right, bottom, lower left,
    // upper left, middle. One or two decimal digits fit within each planned cube.
    private static final int[] DIGITS={0x3f,0x06,0x5b,0x4f,0x66,0x6d,0x7d,0x07,0x7f,0x6f};
    static boolean segment(int digit,int segment) { return (DIGITS[digit] & (1<<segment))!=0; }
    static int digits(int order) { return order<10?1:2; }
    static int digit(int order,int index) { return order>=10 && index==0?order/10:order%10; }
}
