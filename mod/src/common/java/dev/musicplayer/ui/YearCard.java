package dev.musicplayer.ui;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

record YearCard(int year,String duration,String artistsTitle,String tracksTitle,
                List<Map.Entry<String,Long>> artists,List<Map.Entry<String,Long>> songs,
                String genre,String counts,long[] months){
    private static final Color PAPER=new Color(0xfff5dc),INK=new Color(0x16141d),
            ORANGE=new Color(0xff743e),LILAC=new Color(0xbba0ff);

    Path write(Path folder)throws IOException{
        Files.createDirectories(folder);
        BufferedImage image=new BufferedImage(1080,1920,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=image.createGraphics();
        try{
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(INK);g.fillRect(0,0,1080,1920);
            label(g,"OVERTONE",64,104,54,600,PAPER);
            label(g,"/ "+year,784,104,54,250,ORANGE);
            for(int i=-2;i<76;i++){
                double q=i/72.0,phase=q*8.7;
                int mid=368+(int)(100*Math.cos(phase));
                int amp=26+(int)(115*(.5+.5*Math.sin(phase*2.1)));
                g.setColor(LILAC);
                g.fillRoundRect(i*15,650-mid-amp/2,11,amp+56,10,10);
                g.setColor(ORANGE);
                g.fillRoundRect(i*15,mid-amp,11,amp*2,10,10);
            }
            label(g,duration,58,754,144,958,PAPER);
            label(g,counts,65,826,37,950,LILAC);
            list(g,artistsTitle,artists,928,ORANGE,false);
            list(g,tracksTitle,songs,1230,LILAC,true);
            g.setColor(PAPER);g.fillRect(66,1587,948,3);
            if(!genre.isBlank())label(g,"#"+genre,64,1672,60,948,ORANGE);
            long max=Math.max(1,java.util.Arrays.stream(months).max().orElse(1));
            for(int i=0;i<12;i++){
                int h=5+(int)(97.0*months[i]/max);
                g.setColor(months[i]==max?ORANGE:LILAC);
                g.fillRect(66+80*i,1816-h,67,h);
                label(g,String.format(java.util.Locale.ROOT,"%02d",i+1),78+80*i,1860,28,60,PAPER);
            }
        }finally{g.dispose();}
        Path file=Files.createTempFile(folder,"Overtone-"+year+"-",".png");
        try{
            if(!ImageIO.write(image,"png",file.toFile()))throw new IOException("PNG encoder unavailable");
            return file;
        }catch(IOException ex){Files.deleteIfExists(file);throw ex;}
    }
    private static void list(Graphics2D g,String title,List<Map.Entry<String,Long>> rows,int y,Color accent,boolean tracks){
        label(g,title,65,y,43,940,accent);
        for(int i=0;i<Math.min(3,rows.size());i++){
            int baseline=y+(tracks?75+i*104:88+i*74);
            label(g,"0"+(i+1),65,baseline,36,75,accent);
            String name=rows.get(i).getKey();
            int split=name.indexOf(" · ");
            if(tracks && split>=0){
                label(g,name.substring(0,split),154,baseline+37,29,850,LILAC);
                name=name.substring(split+3);
            }
            label(g,name,153,baseline,tracks?54:i==0?72:53,860,PAPER);
        }
    }
    private static void label(Graphics2D g,String text,int x,int y,int size,int width,Color color){
        g.setColor(color);
        g.setFont(new Font(Font.SANS_SERIF,Font.BOLD,size));
        int length=g.getFontMetrics().stringWidth(text);
        if(length>width){
            // Rounding individual glyph advances can still leave the scaled line too wide.
            float fitted=Math.max(28f,size*(float)width/length);
            g.setFont(g.getFont().deriveFont(fitted));
            while(fitted>28f && g.getFontMetrics().stringWidth(text)>width){
                fitted=Math.max(28f,fitted-1f);
                g.setFont(g.getFont().deriveFont(fitted));
            }
            var metrics=g.getFontMetrics();
            if(metrics.stringWidth(text)>width){
                int end=0,used=metrics.stringWidth("…");
                while(end<text.length()){
                    int cp=text.codePointAt(end);
                    used+=metrics.charWidth(cp);
                    if(used>width)break;
                    end+=Character.charCount(cp);
                }
                text=text.substring(0,end)+"…";
            }
        }
        g.drawString(text,x,y);
    }
}
