package dev.musicplayer.hud;

import dev.musicplayer.config.HudConfig.*;

/** Local text-space coordinates, in font pixels. Reused by the inline sample and the world renderer. */
public final class LyricMotion {
    public float x,y,z,roll,yaw,size;
    public static boolean flowing(WorldAnim anim) {
        return switch(anim){
            case WEAVE, COMET, FOLD, LEAF, SPRING, LENS -> true;
            default -> false;
        };
    }
    public static float shine(float progress,WorldFinish finish){
        if(finish!=WorldFinish.SILK && finish!=WorldFinish.NEON)return 0;
        float highlight=Math.max(0,1-Math.abs(progress-.72f)*3.6f);
        return highlight*highlight*(finish==WorldFinish.SILK?.52f:.33f);
    }
    public static boolean inline(WorldExit mode) {
        return switch(mode) {
            case FADE, MIST, ORBIT, ZIP, LEAVES -> true;
            default -> false;
        };
    }

    public void place(WorldLayout layout,float pos,float half,double time){
        x=pos;
        y=z=roll=yaw=0;
        size=1;
        float r=Math.max(28,half);
        float u=pos/r;
        switch(layout){
            case ARCH -> {
                y=.20f*r*(u*u-.45f);
                roll=(float)Math.atan(.40f*u);
            }
            case RIBBON -> {
                double a=3.7*u-time*1.55;
                float amplitude=Math.min(6,.088f*r);
                y=amplitude*(float)Math.sin(a);
                roll=(float)Math.atan(3.7*amplitude/r*Math.cos(a));
                z=amplitude*(float)Math.cos(a);
            }
            case PANORAMA -> {
                double angle=u*.77;
                x=(float)(r*Math.sin(angle)/.77);
                z=(float)(r*(1-Math.cos(angle))/.77);
                yaw=-(float)angle;
            }
            case SLOPE -> { y=-pos*.19f;roll=-.188f; }
            case VALLEY -> {
                y=.16f*r*(.55f-u*u);
                roll=(float)Math.atan(-.32*u);
            }
            default -> {}
        }
    }

    public void animate(WorldAnim in,WorldExit out,float progress,float exit,int index,float half,double time){
        float left=1-progress,tail=left*left;
        float sign=(index&1)==0?1:-1;
        double phase=index*2.39996;
        if(left>0)switch(in){
            case WEAVE -> {
                y+=sign*17*tail;
                x+=sign*9*left*(float)Math.sin(progress*Math.PI);
                roll+=sign*.54f*tail;
            }
            case COMET -> {
                x-=34*tail;
                y-=left*(float)(19*Math.sin(progress*3.6));
                roll+=.9f*left*(float)Math.cos(progress*3.6);
                size*=1-.55f*tail;
            }
            case FOLD -> {
                yaw+=sign*1.5f*tail;
                z-=22*tail;
                x*=1-.28f*tail;
            }
            case LEAF -> {
                y-=24*tail;
                x+=left*10*(float)Math.sin(phase+progress*5);
                roll+=left*.8f*(float)Math.cos(phase+progress*5);
            }
            case SPRING -> {
                float spring=tail*(float)Math.cos(progress*10);
                y+=spring*15;
                size*=1-.42f*spring;
            }
            case LENS -> {
                size*=1+1.15f*tail;
                z+=24*tail;
                x*=1+.28f*tail;
            }
            default -> {}
        }
        if(exit<=0)return;
        float q=exit*exit;
        switch(out){
            case MIST -> {
                y-=q*(19+7*(float)Math.sin(phase));
                x+=q*12*(float)Math.cos(phase+time);
                size*=1-.65f*q;
            }
            case ORBIT -> {
                double a=3.6*q;
                float radius=x*(1-q);
                x=radius*(float)Math.cos(a);
                y=y*(1-q)+radius*.45f*(float)Math.sin(a);
                roll+=a;size*=1-q;
            }
            case ZIP -> {
                float side=Math.min(1,Math.abs(x)/Math.max(1,half));
                float f=Math.min(1,exit*(1+side*.65f));
                x*=1-f*f;
                y+=sign*6*f*(1-f);
                size*=1-f*f;
            }
            case LEAVES -> {
                y+=q*(17+8*(float)Math.cos(phase));
                roll+=sign*2*q;
                x+=q*15*(float)Math.sin(phase+exit*3);
            }
            default -> {}
        }
    }
}
