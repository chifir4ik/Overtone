package dev.musicplayer.ui;

import dev.musicplayer.compat.*;
import dev.musicplayer.controller.ListeningStats;
import dev.musicplayer.util.T;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;


final class YearScreen extends ModScreen {
    private final Screen parent;
    private final List<Integer> years;
    private int index,x,y,w,page,dir=1;
    private long start=System.nanoTime(),scroll;
    private CompletableFuture<Boolean> export;
    private static final int LAST=5,WHITE=0xfffff8ea,INK=0xff15141c;
    private static final int[] COLORS={0xffff8855,0xffc3a3ff,0xffaef584,0xffff93b5,0xff83daff,0xffffb358};
    private ListeningStats.Year data;

    YearScreen(Screen parent,int year){
        super(Component.literal(T.get("year.title",year)));
        this.parent=parent;
        years=RecapSeason.available(year,ListeningStats.years());
        data=ListeningStats.annual(year);
    }
    @Override public Component getTitle(){
        return years==null?super.getTitle():T.component("year.title",years.get(index));
    }
    @Override public Component getNarrationMessage(){return getTitle();}
    private void hit(int l,int t,int size,Runnable action){
        var button=Hit.make(action);
        addWidget(button);
        Hit.place(button,x+l,y+t,size,18,true);
    }
    private void change(int step){
        int next=index+step;
        if(next<0 || next>=years.size())return;
        index=next;page=0;dir=1;export=null;start=System.nanoTime();
        data=ListeningStats.annual(years.get(index));
        rebuildWidgets();
    }
    @Override protected void init(){
        GuiFit.fit(this,426,324);
        w=Math.min(410,width-16);
        x=(width-w)/2;
        y=(height-308)/2;
        hit(8,6,74,this::onClose);
        if(data.days()>0){
            if(page>0)hit(12,276,42,()->go(-1));
            hit(w-54,276,42,()->go(1));
            if(page==LAST)hit(w/2-79,276,158,this::save);
        }
        if(index+1<years.size())hit(w-62,6,24,()->change(1));
        if(index>0)hit(w-34,6,24,()->change(-1));
    }
    private String duration(long ms){
        long minutes=ms/60000;
        return minutes<60?(minutes==0?"< 1":Long.toString(minutes))+" "+T.get("year.min"):T.get("year.hm",minutes/60,minutes%60);
    }
    private static String date(LocalDate d){
        return d==null?"—":String.format(java.util.Locale.ROOT,"%02d.%02d",d.getDayOfMonth(),d.getMonthValue());
    }
    @Override protected void draw(Canvas g,int mx,int my,float delta){
        g.fill(0,0,width,height,0x99000000);
        story(g,mx,my,years.get(index));
    }
    private void go(int d){
        if(data.days()==0 || (page==0 && d<0))return;
        dir=d;
        page=(page+d)%(LAST+1);
        start=System.nanoTime();
        rebuildWidgets();
    }
    @Override protected boolean onKey(KeyInput event){
        if(data.days()>0){
            if(event.key()==Keys.LEFT){go(-1);return true;}
            if(event.key()==Keys.RIGHT || event.key()==Keys.ENTER){go(1);return true;}
        }
        return super.onKey(event);
    }
    @Override public boolean mouseScrolled(double mx,double my,double sx,double sy){
        long now=System.nanoTime();
        if(sy!=0 && now-scroll>230000000L){go(sy<0?1:-1);scroll=now;}
        return true;
    }
    private int exportState(){
        if(export==null)return 0;
        if(!export.isDone())return 1;
        return Boolean.TRUE.equals(export.getNow(false))?2:3;
    }
    private void save(){
        int state=exportState();
        if(state==1 || page!=LAST || data.days()==0)return;
        var folder=dev.musicplayer.Env.gameDir().resolve("screenshots/Overtone");
        if(state==2){
            if(!dev.musicplayer.util.Browser.openFolder(folder))
                export=CompletableFuture.completedFuture(false);
            return;
        }
        int year=years.get(index);
        var totals=data.totals();
        var card=new YearCard(year,duration(totals.ms()),T.get("stats.artists"),T.get("stats.tracks"),
                totals.artists(),totals.songs(),data.genres().isEmpty()?"":data.genres().get(0).getKey(),
                T.get("year.count",data.tracks(),data.artists(),data.days()),data.months());
        // Switching years drops this future. A late completion cannot update another card.
        export=CompletableFuture.supplyAsync(()->{
            try{card.write(folder);return true;}
            catch(java.io.IOException e){throw new CompletionException(e);}
        }).exceptionally(e->{
            dev.musicplayer.MusicPlayerMod.LOGGER.warn("Could not save year card",e);
            return false;
        });
    }
    private void type(Canvas g,String text,int top,float size,int color){
        float scale=Math.min(size,(w-42f)/Math.max(1,font.width(text)));
        if(scale<.8f){scale=.8f;text=font.plainSubstrByWidth(text,(int)((w-42)/scale)-font.width("…"))+"…";}
        g.pushMatrix();
        g.translate(x+(w-font.width(text)*scale)/2f,y+top);
        g.scale(scale,scale);
        g.text(font,text,0,0,color,false);
        g.popMatrix();
    }
    private void button(Canvas g,int l,int size,String text,int bg,int fg,int mx,int my){
        boolean over=mx>=x+l && mx<x+l+size && my>=y+276 && my<y+294;
        Shapes.fill(g,x+l,y+276,size,18,4,over?WHITE:bg);
        g.text(font,text,x+l+(size-font.width(text))/2,y+281,over?INK:fg,false);
    }
    private void story(Canvas g,int mx,int my,int year){
        int accent=COLORS[page];
        int state=exportState();
        double t=(System.nanoTime()-start)/1e9;
        float ease=1-(float)Math.pow(Math.max(0,1-t/.48),3);
        var a=data.totals();
        Shapes.fill(g,x,y,w,308,8,INK);
        g.text(font,"‹ "+T.get("btn.back"),x+12,y+11,WHITE,false);
        type(g,"OVERTONE  /  "+year,11,1,accent);
        if(index+1<years.size())g.text(font,"‹",x+w-52,y+11,accent);
        if(index>0)g.text(font,"›",x+w-24,y+11,accent);
        for(int i=0;i<=LAST;i++){
            int left=x+12+(w-24)*i/6,right=x+12+(w-24)*(i+1)/6-3;
            g.fill(left,y+28,right,y+30,0xff383641);
            if(i<=page)g.rect(left,y+28,(int)((right-left)*(i==page?ease:1)),2,accent);
        }
        // A moving ribbon of pixel columns, with the phase and amplitude changing per chapter.
        for(int i=0;i<60;i++){
            double q=i/59.0,phase=q*Math.PI*(3+page*.6)+t*1.7;
            int cx=x+15+(int)((w-32)*q),cy=y+78+(int)(12*Math.sin(phase));
            int amp=2+(int)(ease*22*Math.pow(Math.sin(q*Math.PI),.55)*(.55+.45*Math.cos(phase*2-t)));
            g.rect(cx,cy-amp,3,amp*2,Shapes.lerpArgb(accent,WHITE,(float)(.3+.3*Math.sin(phase))));
        }
        if(data.days()==0){
            type(g,T.get("year.title",year),142,2,accent);
            type(g,T.get("year.empty",year),185,1,WHITE);
            if(!dev.musicplayer.config.PlayerConfig.get().localStats)
                type(g,T.get("year.disabled"),206,1,WHITE);
            return;
        }
        g.pushMatrix();
        g.translate(dir*(1-ease)*14,8*(1-ease));
        switch(page){
            case 0 -> {
                type(g,T.get("year.listening"),124,1.3f,WHITE);
                long minutes=a.ms()/60000;
                type(g,minutes==0?"< 1":Long.toString(Math.round(minutes*(double)ease)),145,4.4f,accent);
                type(g,T.get("year.min")+(minutes>=60?"   /   "+duration(a.ms()):""),192,1.5f,WHITE);
                type(g,T.get("stats.plays")+"  "+a.plays(),223,1,accent);
                type(g,T.get("year.since",date(data.first())+"."+year),246,1,WHITE);
            }
            case 1,2 -> {
                var rows=page==1?a.artists():a.songs();
                type(g,T.get(page==1?"stats.artists":"stats.tracks"),123,1.35f,WHITE);
                if(rows.isEmpty())type(g,T.get(page==1?"year.no_artist":"stats.empty"),161,1,accent);
                for(int i=0;i<Math.min(3,rows.size());i++){
                    var r=rows.get(i);
                    int offset=(int)(10*Math.max(0,1-(t-i*.09)*3));
                    if(i==0){
                        String name=r.getKey();
                        int split=name.indexOf(" · ");
                        if(page==2 && split>=0){
                            type(g,name.substring(0,split),175+offset,1,WHITE);
                            name=name.substring(split+3);
                        }
                        type(g,name,145+offset,2.8f,accent);
                        type(g,duration(r.getValue()),192+offset,1.2f,WHITE);
                    }else{
                        int ty=y+194+24*i+offset;
                        String time=duration(r.getValue());
                        g.text(font,"0"+(i+1),x+23,ty,accent,false);
                        g.text(font,font.plainSubstrByWidth(r.getKey(),w-80-font.width(time)),x+47,ty,WHITE,false);
                        g.text(font,time,x+w-23-font.width(time),ty,accent,false);
                    }
                }
            }
            case 3 -> {
                type(g,T.get("year.genres"),123,1.35f,WHITE);
                if(data.genres().isEmpty()){
                    type(g,T.get("year.unknown"),162,2,accent);
                    type(g,T.get("year.missing"),207,1,WHITE);
                }else{
                    for(int i=0;i<Math.min(3,data.genres().size());i++){
                        var entry=data.genres().get(i);
                        type(g,entry.getKey(),145+i*33,3-i*.75f,i==0?accent:WHITE);
                    }
                    type(g,T.get("year.coverage",Math.round(100.0*data.tagged()/a.ms())),246,1,accent);
                }
            }
            case 4 -> {
                type(g,T.get("year.days",data.days()),122,2,accent);
                long max=Math.max(1,java.util.Arrays.stream(data.months()).max().orElse(1));
                int step=(w-44)/12;
                String hover="";
                for(int i=0;i<12;i++){
                    int l=x+(w-step*12)/2+i*step;
                    long ms=data.months()[i];
                    int bar=(int)(52.0*ms/max*Math.min(1,Math.max(0,(t-i*.03)*3)));
                    boolean over=mx>=l && mx<l+step && my>=y+148 && my<=y+221;
                    if(over)hover=(i+1)+" / "+year+"   ·   "+(ms==0?"0 "+T.get("year.min"):duration(ms));
                    g.rect(l+3,y+201-bar,step-6,bar+2,over?WHITE:ms==0?0xff383641:accent);
                    String month=""+(i+1);
                    g.text(font,month,l+(step-font.width(month))/2,y+210,WHITE,false);
                }
                type(g,hover,227,1,accent);
                type(g,T.get("year.peak",date(data.peak()),duration(data.peakMs()),data.streak()),247,1,WHITE);
            }
            case LAST -> {
                type(g,duration(a.ms()),120,2.7f,accent);
                type(g,T.get("year.count",data.tracks(),data.artists(),data.days()),153,1,WHITE);
                if(!a.artists().isEmpty())type(g,a.artists().get(0).getKey(),176,1.8f,accent);
                if(!a.songs().isEmpty())type(g,a.songs().get(0).getKey(),201,1.35f,WHITE);
                if(!data.genres().isEmpty())type(g,data.genres().get(0).getKey(),223,1.2f,accent);
                type(g,state==3?T.get("year.error"):"screenshots / Overtone   ·   1080 × 1920",251,1,WHITE);
            }
        }
        g.popMatrix();
        if(page>0)button(g,12,42,"‹",0xff383641,WHITE,mx,my);
        if(page==LAST)button(g,w/2-79,158,T.get(state==2?"year.folder":state==1?"year.saving":"year.save"),accent,INK,mx,my);
        else type(g,"0"+(page+1)+"  /  06",281,1,WHITE);
        button(g,w-54,42,page==LAST?"|‹":"›",accent,INK,mx,my);
    }
    @Override public void onClose(){Game.open(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
