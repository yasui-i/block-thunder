package net.block_thunder.client.effects;

import net.block_thunder.combat.Countermeasures;

import net.block_thunder.network.FlightNetwork.Burst;
import net.minecraft.world.phys.Vec3;

/** A single swept mesh per flare, evaluated at render time from the server track. */
public final class FlareRibbon {
    private static final double[] WIDTH={-1,-.55,-.26,-.10,0,.10,.26,.55,1};
    private static final int[] HOT={0x00ff8636,0x41ffb979,0xd9ffdaa8,0xfffff1d6,0xffffffe9};
    private static final int[] COLD={0x00f1f1ee,0x42eeedeb,0x84f4f3ef,0x9df5f4f0,0xa8faf8f2};
    private static final int N=WIDTH.length;

    // The luminous tip follows the server decoy. Fresh smoke retains part of
    // its forward motion, then detaches. Never look up the current aircraft:
    // the observer may be beyond entity tracking range or the jet may turn.
    static Vec3 sample(Burst flare,double at,double time) {
        double inherited=Countermeasures.flareTravel(time)-Countermeasures.flareTravel(at);
        // A common drift across the short, still-burning streak keeps its
        // profile almost straight from the side as the aircraft pulls away.
        return Countermeasures.position(flare,at)
            .add(flare.carrierMotion().scale(inherited*.22*Math.exp(-(time-at)/75)));
    }

    public static void draw(Plumes p,Burst flare,Vec3 camera,double time) {
        double head=Math.min(44,time), tail=Math.max(0,time-24);
        if(head<=tail)return;
        Vec3[] prev=new Vec3[N], row=new Vec3[N];
        int[] oldInk=new int[N], ink=new int[N];
        Vec3 lastNormal=null;
        double seed=flare.seed()*.000013;
        // Sample the curve itself. Segment spacing only affects curvature,
        // never the continuity or brightness of the trail.
        double distanceToRelease=flare.pos().distanceToSqr(camera);
        double density=distanceToRelease<450*450?3.5:distanceToRelease<1800*1800?1.5:.6;
        int count=Math.max(8,(int)Math.ceil((head-tail)*density));
        Vec3 previous=sample(flare,tail,time);
        for(int i=0;i<=count+2;i++) {
            double inset=Math.min(.075,(head-tail)*.15);
            double at=i==0?tail:i==count+2?head:tail+inset+(head-tail-2*inset)*(i-1)/count;
            double age=time-at;
            Vec3 point=sample(flare,at,time);
            Vec3 center=point.subtract(camera);
            double distance=center.length();
            Vec3 tangent=i==0 ? sample(flare,at+inset,time).subtract(point) : point.subtract(previous);
            previous=point;
            Vec3 axis=tangent.cross(center).normalize();
            if(axis.lengthSqr()<.5)axis=lastNormal==null?new Vec3(1,0,0):lastNormal;
            if(lastNormal!=null && axis.dot(lastNormal)<0)axis=axis.scale(-1);
            lastNormal=axis;
            double cold=smooth((age-.75)/3.2);
            double ripple=Math.sin(seed+at*1.29)+.5*Math.sin(at*3.64-seed);
            center=center.add(axis.scale(cold*age*.017*ripple)).add(0,age*.023,0);
            double edge=Math.sin(at*8.12+seed)*.5+Math.sin(at*3.55-seed)*.5;
            double width=(.41+.067*age)*(1+.12*cold*ripple+.09*edge);
            width=Math.max(width,Math.min(6,distance*.00185));
            if(i==0 || i==count+2) width*=.08;
            double opacity=smooth((24-age)/16)*smooth((44-at)/6)*smooth((distance-1.8)/5);
            for(int k=0;k<N;k++) {
                double noise=edge*WIDTH[k]+.65*Math.sin(seed+at*6.72+k*2.18);
                row[k]=p.project(center.add(axis.scale(width*WIDTH[k]*(1+.14*noise))));
                int layer=Math.min(k,N-1-k);
                int rgb=net.minecraft.util.FastColor.ARGB32.lerp((float)cold,HOT[layer],COLD[layer]);
                double gain=1+(.085+.085*cold)*noise;
                ink[k]=Math.min(255,(int)((rgb>>>24)*opacity*gain))<<24 | (rgb&0xffffff);
                if(i>0 && k>0) p.ribbon(prev[k-1],row[k-1],row[k],prev[k],
                    oldInk[k-1],ink[k-1],ink[k],oldInk[k]);
            }
            Vec3[] swap=prev;prev=row;row=swap;
            int[] tmp=oldInk;oldInk=ink;ink=tmp;
        }
        if(time<44) {
            Vec3 tip=previous.subtract(camera);
            double d=tip.length(), fade=smooth((44-time)/6)*smooth((d-1.8)/5);
            double r=Math.clamp(d*.00195,.32,5)*(.97+.055*Math.sin(seed+time*5));
            p.sprite(tip,r*2.85,(int)(56*fade)<<24|0xff8f3c);
            p.sprite(tip,r*1.25,(int)(232*fade)<<24|0xffcc8c);
            p.sprite(tip,r*.72,(int)(255*fade)<<24|0xfffced);
        }
    }

    private static double smooth(double x) {
        x=Math.clamp(x,0,1);
        return x*x*(3-2*x);
    }

    private FlareRibbon() {}
}
