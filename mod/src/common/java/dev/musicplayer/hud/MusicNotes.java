package dev.musicplayer.hud;

import dev.musicplayer.compat.Canvas;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.controller.PlayerController;
import dev.musicplayer.lyrics.LrcParser;
import dev.musicplayer.lyrics.TrackLyrics;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.viz.Spectrum;

/** One spectrum sample per frame shared by the player, HUD and world text. */
public final class MusicNotes {
    private static final float[] spectrum=new float[5], height=new float[5];
    private static long last;
    private static double phase;
    public static boolean visible() {
        var c=PlayerController.I;
        if(!PlayerConfig.get().musicNotes || c.current==null || c.idle)return false;
        long pos=c.engine().positionMs();
        var lines=c.lyrics;
        if(lines.isEmpty())return pos>0 && (!c.lyricsLoading || pos>=2000);
        if(lines.get(0).timeMs()==LyricLine.UNSYNCED)return false;
        int idx=LrcParser.currentIndex(lines,pos);
        long now=pos-TrackLyrics.totalShift();
        long next=idx+1<lines.size()?lines.get(idx+1).timeMs():c.current.durationMs();
        if(next-now<900)return false;
        if(idx<0)return next>4000;
        LyricLine l=lines.get(idx);
        if(l.text().isBlank() || l.text().matches("[♪♫♬ ]+"))return true;
        long end=l.hasWordTimings()?l.words().get(l.words().size()-1).timeMs()+1800:l.timeMs()+6500;
        return next-end>=3000 && now>end;
    }
    public static void update() {
        long now=System.nanoTime();
        if(now-last<8000000L)return;
        float dt=Math.min(.06f,(now-last)*1e-9f);
        last=now;
        if(!PlayerController.I.engine().isPlaying())return;
        phase+=dt*4.2;
        boolean live=Spectrum.bands(spectrum,50,6800,Spectrum.MIX);
        for(int i=0;i<5;i++){
            double beat=Math.abs(Math.sin(phase-i*.59));
            double power=live?Math.min(1,Math.max(0,spectrum[i]*1.3)):0.45;
            float target=(float)(beat*(0.24+0.38*power)+power*0.38);
            height[i]+=(target-height[i])*(1-(float)Math.exp(-dt*(target>height[i]?22:10)));
        }
    }
    static float lift(int i) {return height[i%5];}
    public static void draw(Canvas g,int cx,int cy,int rgb,int range) {
        update();
        for(int i=0;i<5;i++){
            int x=cx+(i-2)*14-3;
            float h=height[i];
            int color=0xFF000000|Draw.lerpRgb(rgb,0xFFFFFF,h*.5f);
            g.pushMatrix();
            g.translate(x,cy+4+(0.5f-h)*range);
            g.fill(0,-2,4,0,color);g.fill(1,-3,5,-1,color);
            g.fill(4,-9,5,-1,color);
            if(i%2==0){g.fill(5,-9,7,-7,color);g.fill(7,-8,8,-5,color);}
            else {g.fill(5,-10,10,-8,color);g.fill(9,-9,10,-2,color);g.fill(6,-3,10,-1,color);g.fill(5,-2,9,0,color);}
            g.popMatrix();
        }
    }
}
