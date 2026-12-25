package net.block_thunder.client.effects;

import net.block_thunder.network.FlightNetwork.Burst;
import net.minecraft.world.phys.Vec3;

/** The flash starts when the event arrives, independently of simulated sound travel. */
public record MissileBlast(Burst hit,long start) {
    private static final int LIFE=48;
    public boolean expired(long tick) { return tick-start>=LIFE || tick<start; }

    public void draw(Plumes p,Vec3 camera,double now) {
        double t=Math.max(0,now-start);
        if(t>=LIFE)return;
        Vec3 at=hit.pos().subtract(camera);
        double distance=at.length();
        boolean ground=(hit.soundFlags()&Burst.GROUND)!=0;
        double scale=((hit.soundFlags()&Burst.MID_BLAST)!=0?1.18:1)
            *Math.clamp(distance/32,.38,1)*Math.clamp(distance/1500,1,6);
        double alpha=Math.clamp(distance/6,.18,1);
        double seed=(hit.seed()*2.39996+hit.tick()*.107)%(2*Math.PI);
        // Retain the contact point. Only the sparks carry the incoming momentum.
        Vec3 core=at.add(0,(ground?.6:0)+t*.052,0);
        if(t<6) {
            double light=alpha*(1-t/6);
            p.sprite(core,(13+t)*scale,((int)(210*light)<<24)|0xff8621);
            p.sprite(core,(6+t)*scale,((int)(255*light)<<24)|0xfff9cd);
        }
        if(t<19) {
            double travel=(1-Math.exp(-t*.14))*scale;
            Vec3 carry=hit.velocity().normalize().scale(3*travel);
            for(int i=0;i<21;i++) {
                double a=seed+i*2.4, rise=Math.sin(a*3.63);
                double r=(5.8+2.8*Math.cos(i*3.11))*travel;
                Vec3 v=core.add(carry).add(Math.sin(a)*r,(ground?Math.abs(rise):rise)*r-.009*t*t,Math.cos(a)*r);
                double fade=alpha*Math.min(1,(19-t)/10);
                p.sprite(v,.56*scale,((int)(240*fade)<<24)|0xff932c);
                p.sprite(v,.25*scale,((int)(250*fade)<<24)|0xfff8bc);
            }
        }
        double smoke=alpha*Math.min(1,t/7)*Math.min(1,(LIFE-t)/27);
        for(int i=0;i<12;i++) {
            double angle=seed+i*2.4, rise=Math.sin(angle*2.87);
            double r=(.55+Math.sqrt(t)*.67)*scale;
            Vec3 v=core.add(Math.cos(angle)*r,(ground?Math.abs(rise):rise)*r,Math.sin(angle)*r);
            if(t>=2)p.mist(v,(2.6+.15*t)*scale,((int)(144*smoke)<<24)
                |(ground?0x5c493b:i%3==0?0x524947:0x292a30),angle+.022*t);
            double hot=alpha*Math.clamp(1-t/(9+3*Math.sin(i*5.3)),0,1);
            if(hot>0) {
                p.mist(v,(3+t*.31)*scale,((int)(245*hot)<<24)|(i%3==0?0xffad32:0xff5718),angle+t*.08);
                p.sprite(v,(1.4+1.5*hot)*scale,((int)(245*hot)<<24)|0xffedac);
            }
        }
    }
}
