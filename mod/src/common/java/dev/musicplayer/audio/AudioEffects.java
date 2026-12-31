package dev.musicplayer.audio;

import dev.musicplayer.config.PlayerConfig;

/** Per-decoder 16-bit little-endian DSP. State is never shared between tracks or channels. */
final class AudioEffects {
    private static final double[] HZ={31.25,62.5,125,250,500,1000,2000,4000,8000,16000};
    private int[] previous;
    private double rate, gain=1, power;
    private int channels;
    private Band[] bands={};
    private static final class Band {
        final double b0,b1,b2,a2;
        final double[] z1,z2;
        Band(double hz,int db,double rate,int channels) {
            double a=Math.pow(10,db/40.0), w=2*Math.PI*hz/rate;
            double alpha=Math.sin(w)/(2*Math.sqrt(2)), d=1+alpha/a;
            b0=(1+alpha*a)/d; b1=-2*Math.cos(w)/d; b2=(1-alpha*a)/d; a2=(1-alpha/a)/d;
            z1=new double[channels]; z2=new double[channels];
        }
        double process(double x,int channel) {
            double y=b0*x+z1[channel];
            z1[channel]=b1*(x-y)+z2[channel];
            z2[channel]=b2*x-a2*y;
            return y;
        }
    }

    void process(byte[] buf,int length,int ch,double hz) {
        PlayerConfig cfg=PlayerConfig.get();
        int[] levels=cfg.equalizer?cfg.eqDb:null;
        if(levels!=previous || ch!=channels || hz!=rate) {
            previous=levels; channels=ch; rate=hz;
            var filters=new java.util.ArrayList<Band>();
            if(levels!=null) for(int i=0;i<HZ.length;i++)
                if(levels[i]!=0 && HZ[i]<hz*0.49) filters.add(new Band(HZ[i],levels[i],hz,ch));
            bands=filters.toArray(Band[]::new);
        }
        boolean norm=cfg.normalize;
        if(!norm) { gain=1; power=0; }
        if((!norm && bands.length==0) || ch<1 || hz<=0 || length<2) return;
        int n=length/2;
        double dt=n/(hz*ch), target=1;
        if(norm) {
            double sum=0;
            for(int i=0;i<n;i++) {
                double x=sample(buf,i*2);
                sum+=x*x;
            }
            double rms2=sum/n;
            if(rms2>0.00001) {
                power=power==0?rms2:power+(rms2-power)*(1-Math.exp(-dt/(rms2>power?0.18:4)));
            }
            // Linked stereo gain. Do not amplify silence, cap boosts at 6 dB.
            if(power>0) target=Math.max(0.20,Math.min(2,0.15/Math.sqrt(power)));
        }
        double next=gain+(target-gain)*(1-Math.exp(-dt/(target<gain?0.08:1.6)));
        for(int i=0;i<n;i++) {
            double x=sample(buf,2*i);
            for(Band b:bands) x=b.process(x,i%ch);
            x*=gain+(next-gain)*(i/ch+1)/(double)Math.max(1,n/ch);
            if(Math.abs(x)>0.88) x=Math.copySign(0.88+0.12*Math.tanh((Math.abs(x)-0.88)/0.12),x);
            int pcm=(int)Math.round(x*32767);
            buf[2*i]=(byte)pcm; buf[2*i+1]=(byte)(pcm>>8);
        }
        gain=next;
    }
    private static double sample(byte[] b,int i) {return ((b[i]&255)|(b[i+1]<<8))/32768.0;}
}
