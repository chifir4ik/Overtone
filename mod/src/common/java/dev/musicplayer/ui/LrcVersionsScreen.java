package dev.musicplayer.ui;

import dev.musicplayer.compat.*;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.controller.PlayerController;
import dev.musicplayer.lyrics.LrcLibClient;
import dev.musicplayer.lyrics.LrcLibClient.Version;
import dev.musicplayer.lyrics.TrackLyrics;
import dev.musicplayer.model.Track;
import dev.musicplayer.util.T;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import java.util.List;

final class LrcVersionsScreen extends ModScreen {
    private final PlayerScreen parent;
    private final Track track;
    private List<Version> results=List.of();
    private EditBox field;
    private int x,y,w,h,top,rows,offset;
    private String status="";
    private boolean loading;
    private net.minecraft.client.gui.components.Button previous,next,find;
    private net.minecraft.client.gui.components.Button[] choices;
    private final PlayerController ctl=PlayerController.I;

    LrcVersionsScreen(PlayerScreen parent,Track track) {
        super(Component.literal("LRCLIB"));
        this.parent=parent;
        this.track=track;
    }

    @Override protected void init() {
        GuiFit.fit(this,430,270);
        w=Math.min(440,width-16);h=Math.min(314,height-16);
        x=(width-w)/2;y=(height-h)/2;top=y+60;rows=Math.max(1,(h-94)/36);
        String old=field==null?null:field.getValue();
        field=PlayerTheme.field(new EditBox(font,x+16,y+38,w-102,10,Component.empty()));
        field.setBordered(false);
        field.setHint(Component.literal(T.get("lrc.query")));
        field.setMaxLength(200);
        addRenderableWidget(field);
        find=target(x+w-78,y+33,68,18,this::search);
        int bottom=y+h-26;
        target(x+10,bottom,75,18,this::onClose);
        target(x+w-95,bottom,85,18,()->choose(null));
        previous=target(x+w/2-26,bottom,24,18,()->scroll(-rows));
        next=target(x+w/2+2,bottom,24,18,()->scroll(rows));
        choices=new net.minecraft.client.gui.components.Button[rows];
        for(int i=0;i<rows;i++){
            int row=i;
            choices[i]=target(x+10,top+36*i,w-20,33,()->{
                int k=offset+row;
                if(k<results.size())choose(results.get(k));
            });
        }
        scroll(0);
        if(old!=null) field.setValue(old);
        else if(PlayerConfig.get().onlineLyrics) search();
        else status=T.get("lrc.off");
    }

    private void search() {
        if(loading) return;
        loading=true;
        offset=0;
        results=List.of();
        status=T.get("status.loading");
        LrcLibClient.versions(track,field.getValue()).whenComplete((list,error) ->
            Minecraft.getInstance().execute(() -> {
                loading=false;
                if(error!=null) {status=T.get("lrc.failed");return;}
                results=list;
                status=list.isEmpty()?T.get("status.nothing_found"):"";
            }));
    }

    private void choose(Version v) {
        if(ctl.current!=track) {onClose();return;}
        if(TrackLyrics.hasCustom(track)){status=T.get("lrc.custom");return;}
        try {ctl.chooseLyrics(track,v);onClose();}
        catch(java.io.IOException e){status=T.get("lrc.write");}
    }

    private void scroll(int by) {offset=Math.max(0,Math.min(Math.max(0,results.size()-rows),offset+by));}
    @Override public boolean mouseScrolled(double a,double b,double sx,double sy) {scroll(sy<0?1:-1);return true;}
    @Override protected boolean onKey(KeyInput k) {
        if(k.key()==Keys.ENTER || k.key()==Keys.KP_ENTER){search();return true;}
        return super.onKey(k);
    }
    private net.minecraft.client.gui.components.Button target(int l,int t,int width,int height,Runnable action) {
        var b=Hit.make(action);
        addWidget(b);
        Hit.place(b,l,t,width,height,true);
        return b;
    }

    private String fit(String s,int n){return font.width(s)<=n?s:font.plainSubstrByWidth(s,Math.max(0,n-8))+"…";}
    private void button(Canvas g,int l,int t,int width,String label,int mx,int my,PlayerTheme th) {
        boolean hover=mx>=l && mx<l+width && my>=t && my<t+18;
        Shapes.fill(g,l,t,width,18,4,hover?th.accent:th.trackBg);
        String text=fit(label,width-6);
        g.text(font,text,l+(width-font.width(text))/2,t+5,hover?PlayerTheme.ON_ACCENT:PlayerTheme.TEXT_MAIN);
    }
    @Override protected void draw(Canvas g,int mx,int my,float delta) {
        PlayerTheme th=PlayerTheme.current();
        g.fill(0,0,width,height,0x98000000);
        Shapes.fill(g,x,y,w,h,7,0xFF000000|th.panelTop);
        g.text(font,fit("LRCLIB  ·  "+track.artist()+" — "+track.title()+"  "+time(track.durationMs()/1000),w-24),x+12,y+8,PlayerTheme.TEXT_MAIN);
        String info=status.isEmpty()?T.get("lrc.select")+"  "+(offset+1)+"–"+Math.min(results.size(),offset+rows)+" / "+results.size():status;
        g.text(font,fit(info,w-24),x+12,y+20,PlayerTheme.TEXT_MID);
        Shapes.fill(g,x+10,y+33,w-94,18,4,th.fieldBg);
        find.active=!loading;
        for(int i=0;i<rows;i++)choices[i].active=i+offset<results.size();
        button(g,x+w-78,y+33,68,loading?"…":T.get("player.find"),mx,my,th);
        drawWidgets(g,mx,my,delta);
        for(int i=0;i<rows && i+offset<results.size();i++) {
            Version v=results.get(i+offset);
            int t=top+i*36;
            boolean hover=mx>=x+10 && mx<x+w-10 && my>=t && my<t+33;
            Shapes.fill(g,x+10,t,w-20,33,4,hover?th.hover:th.trackBg);
            String badge=T.get(v.synced()?"lrc.sync":"lrc.plain")+"  "+time(v.seconds());
            int bw=font.width(badge);
            g.text(font,badge,x+w-16-bw,t+3,v.synced()?th.accentInk:PlayerTheme.TEXT_MID);
            g.text(font,fit(v.artist()+" — "+v.title(),w-42-bw),x+16,t+3,v.match()?PlayerTheme.TEXT_MAIN:PlayerTheme.WARN);
            g.text(font,fit("#"+v.id()+"  "+v.album(),w-32),x+16,t+13,PlayerTheme.TEXT_MID);
            String preview=v.lines().stream().map(l -> l.text()).filter(a -> !a.isBlank()).findFirst().orElse("");
            g.text(font,fit(preview,w-32),x+16,t+23,PlayerTheme.TEXT_MID);
        }
        int bottom=y+h-26;
        button(g,x+10,bottom,75,T.get("btn.back"),mx,my,th);
        button(g,x+w-95,bottom,85,T.get("lrc.auto"),mx,my,th);
        previous.active=offset>0;
        next.active=offset+rows<results.size();
        if(previous.active)button(g,x+w/2-26,bottom,24,"‹",mx,my,th);
        if(next.active)button(g,x+w/2+2,bottom,24,"›",mx,my,th);
    }
    private static String time(long sec){return sec<=0?"—":sec/60+":"+(sec%60<10?"0":"")+sec%60;}
    @Override public void onClose(){Game.open(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
