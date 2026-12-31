package dev.musicplayer.ui;

import dev.musicplayer.compat.*;
import dev.musicplayer.controller.ListeningStats;
import dev.musicplayer.util.T;
import net.minecraft.network.chat.Component;

final class StatsScreen extends ModScreen {
    private final HudConfigScreen parent;
    private static final int[] PERIODS={1,7,30,0};
    private int period=1,x,y,w,h;
    private boolean artists;
    private long refreshed;
    private ListeningStats.Summary stats;
    StatsScreen(HudConfigScreen parent) {super(Component.literal(T.get("btn.stats")));this.parent=parent;}
    @Override protected void init(){
        GuiFit.fit(this,400,298);
        w=Math.min(410,width-16);h=Math.min(298,height-16);
        x=(width-w)/2;y=(height-h)/2;
        target(x+6,y+3,84,21,this::onClose);
        for(int i=0;i<4;i++){
            int k=i, size=(w-20)/4;
            target(x+10+k*size,y+28,size-3,18,()->{period=k;stats=null;});
        }
        int half=(w-20)/2;
        target(x+10,y+76,half-3,18,()->artists=false);
        target(x+10+half,y+76,half-3,18,()->artists=true);
    }
    private void tab(Canvas g,PlayerTheme th,int row,int i,int count,String label,boolean on,int mx,int my){
        int size=(w-20)/count,l=x+10+i*size;
        boolean hover=mx>=l && mx<l+size-3 && my>=row && my<row+18;
        Shapes.fill(g,l,row,size-3,18,4,on?th.accent:hover?th.hover:th.trackBg);
        g.text(font,label,l+(size-3-font.width(label))/2,row+5,on?PlayerTheme.ON_ACCENT:PlayerTheme.TEXT_MAIN);
    }
    private static String time(long ms){
        long sec=ms/1000;
        return String.format(java.util.Locale.ROOT,"%d:%02d:%02d",sec/3600,sec/60%60,sec%60);
    }
    @Override protected void draw(Canvas g,int mx,int my,float delta){
        if(stats==null || System.nanoTime()-refreshed>2000000000L){
            stats=ListeningStats.summary(PERIODS[period]);refreshed=System.nanoTime();
        }
        var th=PlayerTheme.current();
        g.fill(0,0,width,height,0x99000000);
        Shapes.fill(g,x,y,w,h,7,0xFF000000|th.panelTop);
        g.text(font,"‹ "+T.get("btn.back"),x+12,y+10,th.accentInk);
        String title=T.get("btn.stats");
        g.text(font,title,x+w-12-font.width(title),y+10,PlayerTheme.TEXT_MAIN);
        for(int i=0;i<4;i++)tab(g,th,y+28,i,4,T.get("stats.p"+i),period==i,mx,my);
        g.text(font,T.get("stats.time")+"  "+time(stats.ms()),x+12,y+57,PlayerTheme.TEXT_MAIN);
        String plays=T.get("stats.plays")+"  "+stats.plays();
        g.text(font,plays,x+w-12-font.width(plays),y+57,th.accentInk);
        tab(g,th,y+76,0,2,T.get("stats.tracks"),!artists,mx,my);
        tab(g,th,y+76,1,2,T.get("stats.artists"),artists,mx,my);
        var list=artists?stats.artists():stats.songs();
        if(list.isEmpty())g.text(font,T.get("stats.empty"),x+12,y+115,PlayerTheme.TEXT_MID);
        int step=Math.min(19,(h-106)/10);
        for(int i=0;i<list.size();i++){
            int ty=y+101+i*step;
            var e=list.get(i);
            String dur=time(e.getValue());
            int len=(int)((w-24)*e.getValue()/(double)Math.max(1,list.get(0).getValue()));
            g.fill(x+12,ty+10,x+12+len,ty+12,th.accent);
            g.text(font,font.plainSubstrByWidth((i+1)+".  "+e.getKey(),w-36-font.width(dur)),x+12,ty,PlayerTheme.TEXT_MAIN);
            g.text(font,dur,x+w-12-font.width(dur),ty,PlayerTheme.TEXT_MID);
        }
    }
    private net.minecraft.client.gui.components.Button target(int l,int t,int width,int height,Runnable action) {
        var b=Hit.make(action);
        addWidget(b);
        Hit.place(b,l,t,width,height,true);
        return b;
    }

    @Override public void onClose(){Game.open(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
