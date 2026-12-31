package dev.musicplayer.hud;

import dev.musicplayer.config.HudConfig.WorldScene;
import dev.musicplayer.config.PlayerConfig;
import dev.musicplayer.font.LyricFonts;
import dev.musicplayer.model.LyricLine;
import net.minecraft.client.gui.Font;
import net.minecraft.util.FormattedCharSequence;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** One immutable arrangement per phrase. Reveal changes the ink, never the line breaks. */
public final class SceneText {
    @FunctionalInterface public interface Draw {
        /** Depth is a fraction of the distance from the viewer to the final text plane. */
        void put(FormattedCharSequence text,float x,float y,int argb,boolean front,float depth);
    }
    private static final Pattern CLUSTER=Pattern.compile("\\X");
    static final LyricLine NOTES=new LyricLine(0,"♪ ♫ ♪ ♫ ♪");
    private static final int LIMIT=512;
    final boolean customFont;
    private final boolean notes;
    private static final float[] DX={1,.707f,0,-.707f,-1,-.707f,0,.707f};
    private static final float[] DY={0,.707f,1,.707f,0,-.707f,-1,-.707f};
    public final WorldScene style;
    private final int face,light;
    public final float width,height;
    private final List<Run> runs=new ArrayList<>();
    private final int count;
    private final float span,phraseMs;
    private final int leading;

    private final class Run {
        final String text;
        final int[] ends;
        final int offset,w,space,color;
        final boolean back,hasCue;
        final long cue,duration;
        final FormattedCharSequence full;
        // Only the centre reveal needs individual clusters. The other styles submit whole words.
        final FormattedCharSequence[] letters;
        final int[] pen;
        FormattedCharSequence prefix;
        int last;
        float x,y;
        Run(Font font,String str,int at,int gap,int rgb,boolean bg,boolean hasCue,long start,long length){
            text=str;
            offset=at;
            space=gap;
            color=rgb;
            back=bg;
            this.hasCue=hasCue;
            cue=start;
            duration=length;
            ends=CLUSTER.matcher(str).results().mapToInt(m->m.end()).toArray();
            full=sequence(str);
            w=Math.max(1,font.width(full));
            if(style==WorldScene.FROST && ends.length>1){
                letters=new FormattedCharSequence[ends.length];
                pen=new int[ends.length+1];
                for(int i=0;i<ends.length;i++){
                    int startIndex=i==0?0:ends[i-1];
                    letters[i]=sequence(str.substring(startIndex,ends[i]));
                    pen[i+1]=i+1==ends.length?w:font.width(sequence(str.substring(0,ends[i])));
                }
            }else{
                letters=null;
                pen=null;
            }
        }
        FormattedCharSequence shown(int n){
            if(n>=ends.length)return full;
            if(last!=n){
                prefix=sequence(text.substring(0,ends[n-1]));
                last=n;
            }
            return prefix;
        }
    }

    public SceneText(Font font,WorldScene style,LyricLine line,long gap,boolean label){
        this.style=style;
        customFont=LyricFonts.active();
        notes=line==NOTES;
        phraseMs=Math.max(100,Math.min(6000,gap));
        face=switch(style){
            case EMBER->0xffebcb;
            case FROST->0xd8fff0;
            case INK->0xf3dcff;
            case FILM->0xfff8e9;
            case DEPTH->0xe8f7ff;
            default->0xf1ebff;
        };
        light=switch(style){
            case EMBER->0xff6630;
            case FROST->0x76eec4;
            case INK->0xc28bff;
            case DEPTH->0x71c5ff;
            default->0xb8a4ff;
        };
        float fontScale=customFont?Math.max(1,PlayerConfig.get().lyricFontSize/10f):1;
        leading=Math.round(12*fontScale);
        int space=Math.max(2,font.width(sequence(" ")));
        int at=addLine(font,line,line.timeMs(),0,space,false);
        int main=runs.size();
        if(!label && line.hasBg())at=addLine(font,line.bg(),line.timeMs(),at,space,true);
        count=Math.max(1,at);
        int max=label || notes?2048:Math.round(104*fontScale);
        int rows=arrange(0,main,max,0);
        rows+=arrange(main,runs.size(),max,rows);
        height=Math.max(1,rows)*leading;
        float extent=0;
        for(Run run:runs){
            run.y-=height*.5f-1;
            extent=Math.max(extent,run.x+run.w);
        }
        width=Math.max(1,extent*2);
        span=Math.max(90,Math.min(gap*.58f,Math.min(1280,count*43f)));
    }

    private FormattedCharSequence sequence(String str){
        return LyricFonts.component(str).copy().withStyle(s->s
                .withBold(!customFont && style!=WorldScene.INK && style!=WorldScene.FILM)
                .withItalic(style==WorldScene.INK)).getVisualOrderText();
    }

    private int addLine(Font font,LyricLine line,long base,int at,int space,boolean back){
        List<LyricLine.Word> words=line.hasWordTimings()?line.words():
                List.of(new LyricLine.Word(line.timeMs(),line.text()));
        BreakIterator breaks=BreakIterator.getLineInstance(Locale.ROOT);
        for(int i=0;i<words.size() && at<LIMIT;i++){
            var word=words.get(i);
            String str=word.text();
            if(str==null || str.isBlank())continue;
            if(str.length()>LIMIT*2)str=str.substring(0,LIMIT*2);
            long start=Math.max(0,word.timeMs()-base);
            long length=i+1<words.size()?Math.clamp(words.get(i+1).timeMs()-word.timeMs(),100L,2000L):700;
            breaks.setText(str);
            int left=breaks.first();
            for(int right=breaks.next();right!=BreakIterator.DONE && at<LIMIT;left=right,right=breaks.next()){
                String part=str.substring(left,right).strip();
                if(part.isEmpty())continue;
                int gap=left==0 || Character.isWhitespace(str.charAt(left-1))?space:0;
                // A long unbroken token must not push the whole line out of view.
                var matcher=CLUSTER.matcher(part);
                int from=0,n=0;
                while(matcher.find() && at<LIMIT){
                    if(++n<16 && matcher.end()<part.length())continue;
                    Run run=new Run(font,part.substring(from,matcher.end()),at,gap,word.color(),back,line.hasWordTimings(),start,length);
                    runs.add(run);
                    at+=run.ends.length;
                    gap=0;
                    from=matcher.end();
                    n=0;
                }
            }
        }
        return at;
    }

    // Minimise unused space squared on every row, including the last one.
    private int arrange(int lo,int hi,int limit,int base){
        if(hi<=lo)return 0;
        long[] cost=new long[hi+1];
        int[] next=new int[hi];
        for(int i=hi-1;i>=lo;i--){
            cost[i]=Long.MAX_VALUE;
            int pixels=0;
            for(int j=i;j<hi;j++){
                Run r=runs.get(j);
                pixels+=r.w+(j==i?0:r.space);
                if(pixels>limit && j>i)break;
                int slack=Math.max(0,limit-pixels);
                long score=cost[j+1]+(long)slack*slack;
                if(score<cost[i]){cost[i]=score;next[i]=j+1;}
            }
        }
        int row=0;
        for(int i=lo;i<hi;i=next[i]){
            float rowWidth=0;
            for(int j=i;j<next[i];j++){
                Run r=runs.get(j);
                if(j!=i)rowWidth+=r.space;
                r.x=rowWidth;
                r.y=(base+row)*leading;
                rowWidth+=r.w;
            }
            for(int j=i;j<next[i];j++)runs.get(j).x-=rowWidth*.5f;
            row++;
        }
        return row;
    }

    private static float unit(float n){return Math.max(0,Math.min(1,n));}
    private static float smooth(float n){float t=unit(n);return t*t*(3-2*t);}
    private static int mix(int a,int b,float f){
        float inv=1-f;
        return ((int)((a>>16&255)*inv+(b>>16&255)*f)<<16)
                |((int)((a>>8&255)*inv+(b>>8&255)*f)<<8)
                |(int)((a&255)*inv+(b&255)*f);
    }
    public void paint(Draw draw,float elapsed,float tempo,float opacity,float strength,float radius,
                      boolean shadow,boolean karaoke){
        if(opacity<.035f || elapsed<0)return;
        // Keep even a slow entrance inside a short line. The next lyric owns its timestamp.
        float stagger=Math.min(380,span*.5f);
        float finish=switch(style){
            case MOON -> span+80;
            case FROST -> span*.68f+215;
            case INK -> span*.65f+255;
            case DEPTH -> stagger+495;
            case FILM -> 260;
            default -> 0;
        };
        float clock=elapsed*Math.max(tempo,finish/(phraseMs*.88f));
        for(Run r:runs){
            float pos=(float)r.offset/count;
            float time=clock-span*pos;
            int n=r.ends.length;
            float xx=r.x,yy=r.y,depth=0;
            if(notes)yy+=(.38f-MusicNotes.lift(r.offset))*leading*.88f;
            float a;
            switch(style){
                case MOON -> {
                    n=Math.min(n,1+(int)Math.floor(time*count/span));
                    if(n<=0)continue;
                    a=smooth(time/80);
                }
                case EMBER -> {
                    // Speed changes the entrance, never the singer's timestamp.
                    float cue=r.hasCue?r.cue:pos*phraseMs*.79f;
                    float duration=Math.min(225/tempo,phraseMs*.22f);
                    a=smooth((elapsed-cue+(cue>0?duration*.74f:0))/duration);
                    yy+=2.2f*(1-a);
                }
                case FROST -> a=1;
                case INK -> {
                    a=smooth((clock-span*pos*.65f)/255);
                    xx-=5*(1-a)*(1-a);
                }
                case DEPTH -> {
                    float t=unit((clock-stagger*pos)/495);
                    a=smooth(t*1.55f);
                    float remaining=1-t;
                    depth=.92f*remaining*remaining*(1+.45f*t);
                    // Each word approaches on its own sight line. Keep its projected centre
                    // fixed horizontally so a following word cannot cover the one before it.
                    xx+=depth*(r.x+r.w*.5f);
                    yy+=depth*(yy+leading*.5f+6);
                }
                default -> a=smooth(clock/260);
            }
            a*=opacity*(r.back?.72f:1);
            if(a<.035f)continue;
            int rgb=r.color>=0?r.color:face;
            if(depth>0 && r.color<0)rgb=mix(rgb,light,depth*.7f);
            if(r.hasCue && karaoke){
                float sung=smooth((elapsed-r.cue+55)/115);
                rgb=mix(mix(rgb,0x292538,.43f),rgb,sung);
                if(r.color<0 && elapsed>=r.cue && elapsed<r.cue+r.duration)
                    rgb=mix(rgb,0xffffff,.6f);
            }
            int hue=r.color>=0?r.color:light;
            if(style==WorldScene.FROST && clock<finish){
                // Both edges advance in screen space. Keep the final positions and font advances.
                float step=span*.68f*2/width;
                if(clock<Math.max(0,Math.abs(xx+r.w*.5f)-r.w*.5f)*step)continue;
                if(clock<(Math.abs(xx+r.w*.5f)+r.w*.5f)*step+215){
                    for(int i=0;i<n;i++){
                        float x=xx+(r.pen==null?0:r.pen[i]);
                        float mid=r.pen==null?xx+r.w*.5f:xx+(r.pen[i]+r.pen[i+1])*.5f;
                        float dt=clock-Math.abs(mid)*step;
                        if(dt<=0)continue;
                        float glint=1-smooth((dt-55)/160);
                        float alpha=a*smooth(dt/90);
                        if(alpha>=.035f)ink(draw,r.letters==null?r.full:r.letters[i],x,yy,
                                mix(rgb,0xffffff,glint*.93f),hue,alpha,strength*(1+glint*.72f),radius,shadow,0);
                    }
                    continue;
                }
            }
            float power=strength*switch(style){
                case EMBER -> 1.25f;
                case DEPTH -> 1-.65f*depth;
                case FILM -> 0;
                default -> 1;
            };
            ink(draw,r.shown(n),xx,yy,rgb,hue,a,power,radius,shadow,depth);
        }
    }

    private void ink(Draw draw,FormattedCharSequence text,float x,float y,int rgb,int hue,
                     float alpha,float power,float radius,boolean shadow,float depth){
        if(power>0){
            if(!customFont)halo(draw,text,x,y,hue,alpha*power*20,radius*1.95f,depth);
            halo(draw,text,x,y,hue,alpha*power*48,radius*(customFont?.66f:.84f),depth);
        }
        if(shadow)draw.put(text,x+.48f,y+.48f,(int)(alpha*106)<<24|0x151322,false,depth);
        draw.put(text,x,y,(int)(alpha*255)<<24|rgb,true,depth);
    }

    private static void halo(Draw draw,FormattedCharSequence text,float x,float y,int rgb,float alpha,float radius,float depth){
        if(alpha<4)return;
        int color=Math.min(255,(int)alpha)<<24|rgb;
        for(int j=0;j<8;j++)draw.put(text,x+DX[j]*radius,y+DY[j]*radius,color,false,depth);
    }
}
