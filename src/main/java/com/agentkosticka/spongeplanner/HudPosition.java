package com.agentkosticka.spongeplanner;

/** A position relative to the space left after the panel and screen margins. */
record HudPosition(double x,double y) {
    static final HudPosition DEFAULT=new HudPosition(0,0);
    static final int MARGIN_X=5,MARGIN_Y=6;

    HudPosition { x=finiteFraction(x); y=finiteFraction(y); }
    private static double finiteFraction(double v) { return Double.isFinite(v)?Math.clamp(v,0,1):0; }
    record Bounds(int x,int y,int width,int height) {
        boolean contains(double px,double py) { return px>=x && px<x+width && py>=y && py<y+height; }
    }
    private static int margin(int screen,int panel,int desired) { return Math.min(desired,Math.max(0,(screen-panel)/2)); }
    private static int travel(int screen,int panel,int margin) { return Math.max(0,screen-panel-2*margin); }
    Bounds bounds(int screenW,int screenH,int panelW,int panelH) {
        int w=Math.clamp(panelW,0,Math.max(0,screenW)),h=Math.clamp(panelH,0,Math.max(0,screenH));
        int mx=margin(screenW,w,MARGIN_X),my=margin(screenH,h,MARGIN_Y);
        return new Bounds(mx+(int)Math.round(x*travel(screenW,w,mx)),my+(int)Math.round(y*travel(screenH,h,my)),w,h);
    }
    HudPosition movedTo(double left,double top,int screenW,int screenH,int panelW,int panelH) {
        var b=bounds(screenW,screenH,panelW,panelH);
        int mx=margin(screenW,b.width,MARGIN_X),my=margin(screenH,b.height,MARGIN_Y);
        int dx=travel(screenW,b.width,mx),dy=travel(screenH,b.height,my);
        return new HudPosition(dx>0?(left-mx)/dx:x,dy>0?(top-my)/dy:y);
    }
}
