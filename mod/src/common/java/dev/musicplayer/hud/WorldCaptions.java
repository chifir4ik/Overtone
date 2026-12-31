package dev.musicplayer.hud;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.musicplayer.compat.CameraPos;
import dev.musicplayer.compat.WorldText;
import dev.musicplayer.config.HudConfig;
import dev.musicplayer.config.HudConfig.WorldScene;
import dev.musicplayer.font.LyricFonts;
import dev.musicplayer.model.LyricLine;
import dev.musicplayer.util.T;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A phrase has a world anchor and a single exit clock. Never more than two live phrases. */
final class WorldCaptions {
    private WorldCaptions() {}

    private static final class Frame {
        final LyricLine line;
        final int side;
        final int stamp=LyricFonts.stamp();
        final SceneText text;
        Vec3 anchor;
        double yaw,pitch;
        long age;

        Frame(Font font,WorldScene look,LyricLine line,int side,long gap){
            this.line=line;
            this.side=side;
            text=new SceneText(font,look,line,gap,false);
        }
    }

    private static Frame current,previous,sample;
    private static long lastTime,demoAt;
    private static int lastIndex=-1;
    private static final int TRANSITION=380;

    static void reset(){
        current=previous=null;
        lastIndex=-1;
        lastTime=0;
    }
    static void demo(){
        demoAt=System.nanoTime();
        sample=null;
    }
    static void stopDemo(){
        demoAt=0;
        sample=null;
    }
    private static int side(HudConfig c,int index){
        return switch(c.worldSide){
            case ALTERNATE -> (index&1)==0?1:-1;
            case RIGHT -> 1;
            case LEFT -> -1;
            case CENTER -> 0;
        };
    }
    static boolean preview(PoseStack pose,WorldText out,Font font,Vec3 cam,HudConfig cfg,float dt,long now){
        if(demoAt==0)return false;
        long elapsed=(now-demoAt)/1_000_000L;
        if(elapsed>=4000 || cfg.worldScene==WorldScene.MANUAL){
            stopDemo();
            return false;
        }
        int side=side(cfg,0);
        if(sample==null || sample.text.style!=cfg.worldScene || sample.stamp!=LyricFonts.stamp() || sample.side!=side)
            sample=new Frame(font,cfg.worldScene,new LyricLine(0,T.get("world.example")),side,3500);
        sample.age=elapsed;
        draw(pose,out,sample,cam,cfg,dt,1,Math.max(0,(elapsed-3500)/450f));
        return true;
    }

    static void renderNotes(PoseStack pose,WorldText out,Font font,Vec3 cam,HudConfig c,float dt){
        int side=side(c,Math.max(0,lastIndex));
        if(current==null || current.line!=SceneText.NOTES || current.text.style!=c.worldScene ||
                current.stamp!=LyricFonts.stamp() || current.side!=side){
            previous=null;
            current=new Frame(font,c.worldScene,SceneText.NOTES,side,650);
        }
        current.age=Math.min(5000,current.age+Math.round(dt*1000));
        draw(pose,out,current,cam,c,dt,1,0);
    }

    static void render(PoseStack pose,WorldText out,Font font,Vec3 cam,HudConfig c,float dt,
                       LyricLine line,int index,long time,long gap,float opacity){
        int side=side(c,index);
        if(time+100<lastTime || time-lastTime>500 || current!=null && current.line==SceneText.NOTES)reset();
        if(current==null || current.line!=line || current.text.style!=c.worldScene ||
                current.stamp!=LyricFonts.stamp() || current.side!=side){
            previous=current!=null && current.text.style==c.worldScene && index==lastIndex+1 &&
                    time>=lastTime && time-lastTime<350 ? current:null;
            current=new Frame(font,c.worldScene,line,side,gap);
        }
        lastIndex=index;
        lastTime=time;
        current.age=Math.max(0,time-line.timeMs());
        if(previous!=null){
            float exit=current.age/(float)TRANSITION;
            if(exit>=1)previous=null;
            else draw(pose,out,previous,cam,c,dt,opacity,exit);
        }
        if(!line.text().isBlank())draw(pose,out,current,cam,c,dt,opacity,0);
    }

    private static void draw(PoseStack pose,WorldText out,Frame frame,Vec3 cam,HudConfig c,
                             float dt,float alpha,float exit){
        if(exit>=1 || alpha<.035f)return;
        Minecraft mc=Minecraft.getInstance();
        Quaternionf rotation=CameraPos.rotation();
        Vector3f forward=new Vector3f(0,0,-1);
        if(rotation!=null)forward.rotate(rotation);
        double yaw=rotation==null?Math.toRadians(mc.player.getYRot()):Math.atan2(-forward.x,forward.z);
        double pitch=rotation==null?0:Math.asin(Math.clamp(-forward.y,-1f,1f));
        if(frame.anchor==null){frame.yaw=yaw;frame.pitch=pitch;}
        if(c.worldFollowStyle==HudConfig.FollowStyle.WORLD){
            yaw=frame.yaw;
            pitch=frame.pitch;
        }
        var window=mc.getWindow();
        double aspect=window.getWidth()/(double)Math.max(1,window.getHeight());
        double extent=Math.tan(Math.toRadians(mc.options.fov().get())*.5);
        double distance=c.worldDistance;
        double halfHeight=extent*distance,halfWidth=aspect*halfHeight;
        double offset=frame.side*Math.min(.58,.35*c.worldSpread/57);
        double lift=.15*halfHeight+c.worldHeight;
        double right=halfWidth*offset;
        double along=distance*Math.cos(pitch)+lift*Math.sin(pitch);
        double vertical=lift*Math.cos(pitch)-distance*Math.sin(pitch);
        double sin=Math.sin(yaw),cos=Math.cos(yaw);
        Vec3 target=cam.add(-sin*along-cos*right,vertical,cos*along-sin*right);
        if(frame.anchor==null)frame.anchor=target;
        else if(c.worldMode==HudConfig.WorldMode.FOLLOW && exit==0)
            frame.anchor=frame.anchor.lerp(target,1-Math.exp(-dt*8));
        Vec3 relative=frame.anchor.subtract(cam);
        if(relative.lengthSqr()<.04)return;
        float t=exit*exit*(3-2*exit);
        float scale=(float)Math.min(.048*c.worldScale,Math.min(
                halfWidth*Math.min(1.45,1.7-2*Math.abs(offset))/frame.text.width,
                halfHeight*.85/frame.text.height));
        float entry=Math.min(1,frame.age*c.sceneTempo/24000f);
        boolean type=frame.text.style==WorldScene.MOON;
        float k=type ? scale*(1-.82f*t)*(1-.025f*(1-entry)*(1-entry)) : scale;
        float rise=switch(frame.text.style){
            case MOON -> -2*(1-entry)-t*7;
            case EMBER, FROST -> 5*t;
            default -> 0;
        };
        float opacity=alpha*(1-t);
        if(opacity<.035f)return;
        pose.pushPose();
        try {
            pose.translate((float)relative.x,(float)relative.y+scale*rise,(float)relative.z);
            out.rotateY(pose,(float)Math.atan2(-relative.x,-relative.z));
            out.rotateX(pose,(float)Math.asin(Math.clamp(relative.y/relative.length(),-1,1)));
            pose.scale(k,-k,k);
            boolean through=c.worldSeeThrough;
            boolean custom=frame.text.customFont;
            float behind=custom?WorldText.behind(pose):0;
            // The billboard's normal points at the camera. Moving away along it also works
            // for side positions, a tilted camera and a fixed world anchor.
            float range=frame.text.style==WorldScene.DEPTH?(float)relative.length()/k:0;
            frame.text.paint((seq,x,y,argb,front,depth)->{
                // Minecraft 26.3 does not blend grayscale SEE_THROUGH glyphs.
                // Send the translucent decoration behind the face on the blended layer.
                boolean decoration=custom && !front;
                float z=(decoration?behind:0)-depth*range;
                if(z!=0){
                    pose.pushPose();
                    pose.translate(0,0,z);
                }
                try {
                    if(front && through)out.text(pose,x,y,seq,false,false,argb);
                    out.text(pose,x,y,seq,false,through && !decoration,argb);
                } finally {
                    if(z!=0)pose.popPose();
                }
            },frame.age,c.sceneTempo*.01f,opacity,c.sceneLight*.01f,c.sceneRadius*.01f,
                    c.worldShadow,c.lyricsWordKaraoke);
        } finally {pose.popPose();}
    }
}
