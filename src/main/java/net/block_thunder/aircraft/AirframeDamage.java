package net.block_thunder.aircraft;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

/** Game hit volumes in the supplied meshes' local coordinates. X is starboard, Z aft.
 * Flags describe lost parts. A second strike on a missing part cannot damage it again. */
public final class AirframeDamage {
    public static final int LEFT=1, RIGHT=2, MOTOR_L=4, MOTOR_R=8, STAB_L=16, STAB_R=32,
        AILERONS=64, ELEVATOR=128, RUDDER=256, PILOT=512, TAIL=1024, BREAK=2048, CRASH=4096;
    static final int FLYING=511;
    private static final int CONTROLS=AILERONS|ELEVATOR|RUDDER;
    private static final EnumMap<Airframe,List<Zone>> ZONES=new EnumMap<>(Airframe.class);
    public record Zone(int bit,AABB bounds) {}
    public record Hit(int part,double at) {}

    public static double fuselageHeight(Airframe frame) {
        return frame.euroDelta()?1.8:frame==Airframe.J15T?1.93:frame.tandem()?2.2:frame==Airframe.J10C?1.86:2.28;
    }

    static {
        for(var frame:Airframe.values()) {
            var zones=new ArrayList<Zone>();
            if(frame.euroDelta()) {
                boolean ef=frame==Airframe.TYPHOON;
                double z=ef?-4.41:-2.34, eye=ef?2.88:2.64, aft=ef?6.56:8.38;
                zones.add(new Zone(PILOT,new AABB(-.43,eye-.92,z-.55,.43,eye+.2,z+.5)));
                zones.add(new Zone(TAIL,new AABB(-.8,1.3,aft-1.6,.8,2.4,aft-.5)));
                zones.add(new Zone(RUDDER,new AABB(-.15,2.3,aft-2,.15,ef?5.21:4.7,aft+1)));
                zones.add(new Zone(ELEVATOR,new AABB(-1.35,1.4,aft-2.5,1.35,2.08,aft-1.65)));
                for(int s:new int[]{-1,1}) {
                    zones.add(new Zone(s<0?MOTOR_L:MOTOR_R,new AABB(0,1.13,1.5,s*1.14,2.35,aft)));
                    double end=ef?4.93:6.69, y=ef?1.65:1.72;
                    zones.add(new Zone(AILERONS,new AABB(s*1.45,y-.17,end-.92,s*5.2,y+.17,end)));
                    for(int i=0;i<4;i++)zones.add(new Zone(s<0?LEFT:RIGHT,new AABB(
                        s*(1.45+i),y-.24,(ef?-2.0:.7)+i*1.3,s*(2.45+i),y+.24,end-.92)));
                    double c=ef?-5.2:-.65;
                    zones.add(new Zone(s<0?STAB_L:STAB_R,new AABB(s*.55,1.68,c-1.12,s*(ef?2:2.5),2.24,c+.95)));
                }
                zones.add(new Zone(BREAK,new AABB(-1,1,z-2.4,1,2.35,aft-.25)));
                ZONES.put(frame,List.copyOf(zones));
                continue;
            }
            boolean heavy=frame.twinEngine(), carrier=frame==Airframe.J15T, delta=frame==Airframe.J10C;
            boolean eagle=frame==Airframe.F15EX;
            double span=eagle?6.55:carrier?6.58:heavy?8.45:delta?4.05:5.4;
            double aft=eagle?8.6:carrier?8.56:heavy?9:delta?8.7:7.7;
            double height=fuselageHeight(frame);
            double seat=eagle?-75.8/16:carrier?-4.5:heavy?-5.625:delta?-2.1875:-4.125;
            double eye=eagle?49.65/16:carrier?2.921875:heavy?3.4375:delta?2.75:3.1875;
            zones.add(new Zone(PILOT,new AABB(-.54,eye-.9,seat-.74,.54,eye+.25,seat+.74)));
            zones.add(new Zone(TAIL,new AABB(-.82,height-.58,aft-2.75,.82,height+.7,aft-.55)));
            zones.add(new Zone(RUDDER,new AABB(heavy?-2.35:-.4,height+.65,aft-3,heavy?2.35:.4,height+3.7,aft)));
            zones.add(new Zone(ELEVATOR,new AABB(-1.45,height-.53,aft-3.75,1.45,height+.65,aft-2.75)));
            if(!heavy) zones.add(new Zone(MOTOR_L,new AABB(-.94,height-.98,1.1,.94,height+.48,aft)));
            for(int s:new int[]{-1,1}) {
                if(heavy) zones.add(new Zone(s<0?MOTOR_L:MOTOR_R,new AABB(s*.35,.84,1.6,s*2.12,2.66,aft)));
                double root=wingRoot(frame);
                double back=heavy?5.7:delta?6.35:3.5;
                double y=carrier?1.87:delta?1.56:2.25;
                zones.add(new Zone(AILERONS,new AABB(s*root,y-.28,back-.92,s*span,y+.28,back)));
                // Two steps approximate the swept leading edge.
                for(int i=0;i<2;i++) {
                    double half=(span-root)*.5;
                    zones.add(new Zone(s<0?LEFT:RIGHT,new AABB(s*(root+half*i),y-.38,
                        (delta?1.0:-.85)+i*(delta?2.25:1.95),s*(root+half*(i+1)),y+.38,back-.92)));
                }
                double z=delta?-.5:aft-1.7;
                zones.add(new Zone(s<0?STAB_L:STAB_R,new AABB(s*(delta?.55:1.35),height-.58,z-1.6,
                    s*(delta?2.25:4.4),height+.61,z+1.9)));
            }
            // A missile that actually crosses the fuselage can break the structure.
            zones.add(new Zone(BREAK,new AABB(heavy?-1.65:-1.08,height-1.18,seat-3,heavy?1.65:1.08,height+.86,aft-.4)));
            ZONES.put(frame,List.copyOf(zones));
        }
    }

    public static List<Zone> zones(Aircraft plane) { return ZONES.get(plane.airframe()); }

    public static boolean present(Aircraft a,Zone z) {
        int mask=a.damageMask();
        if (z.bit==PILOT) return a.isTrainingTarget() || a.getFirstPassenger() instanceof net.minecraft.world.entity.player.Player;
        if (z.bit==AILERONS && (mask&wing(z.bounds.getCenter().x))!=0) return false;
        return (mask&z.bit)==0;
    }

    static Vec3 local(Aircraft a,Vec3 offset) {
        return offset.scale(1/Aircraft.SCALE).yRot((float)Math.toRadians(a.getYRot())).xRot((float)Math.toRadians(a.getXRot()))
            .zRot((float)Math.toRadians(a.bank())).multiply(-1,1,-1);
    }

    public static Hit trace(Aircraft a,Vec3 from,Vec3 to,boolean missile) {
        var start=local(a,from);
        var end=local(a,to);
        double len=start.distanceTo(end);
        Hit first=null,skin=null;
        for(var z:ZONES.get(a.airframe())) {
            if(!present(a,z))continue;
            var point=z.bounds.contains(start)?start:z.bounds.clip(start,end).orElse(null);
            if(point==null)continue;
            double f=point.distanceTo(start)/Math.max(1e-8,len);
            int part=z.bit;
            if(part==BREAK) {
                // The coarse fuselage overlaps the seat. Only a direct path to
                // an occupied seat can override its skin, never a near burst.
                if(missile)skin=new Hit(part,f);
                continue;
            }
            if(first==null || f<first.at) first=new Hit(part,f);
        }
        if(skin!=null && (first==null || first.part!=PILOT && skin.at<first.at))return skin;
        return first;
    }

    public static int near(Aircraft a,Vec3 offset,double radius) {
        var point=local(a,offset);
        radius/=Aircraft.SCALE;
        int mask=0;
        // A glancing burst should not remove the opposite wing as well.
        radius=Math.min(radius,3.2);
        for(var z:ZONES.get(a.airframe())) {
            // A proximity burst damages nearby exposed parts, not a direct structural hit.
            if(!present(a,z) || z.bit==BREAK || z.bit==TAIL || z.bit==PILOT)continue;
            if(z.bounds.distanceToSqr(point)<radius*radius) mask|=z.bit;
        }
        return mask;
    }

    static boolean fatal(int mask) { return (mask&(PILOT|TAIL|BREAK|CRASH))!=0; }
    public static float power(Airframe frame,int mask) {
        if(!frame.twinEngine())return (mask&MOTOR_L)==0?1:0;
        return 1-.5f*Integer.bitCount(mask&(MOTOR_L|MOTOR_R));
    }
    public static boolean severe(Airframe frame,int mask) {
        return power(frame,mask)==0 || (mask&CONTROLS)==CONTROLS || (mask&(LEFT|RIGHT))!=0 ||
            (mask&(STAB_L|STAB_R))==(STAB_L|STAB_R);
    }
    public static int wing(double x) { return x<0?LEFT:RIGHT; }
    static double wingRoot(Airframe frame){return frame==Airframe.F15EX?2.12:frame==Airframe.J15T?2.2:frame.tandem()?2.9:1.45;}
    public static int station(Airframe frame,int slot) {
        double x=Aircraft.mount(frame,slot).x;
        return Math.abs(x)<wingRoot(frame)?0:wing(x);
    }
    public static int allowed(Airframe frame,int mask) {
        int available=0;
        for(int i=0;i<frame.stores.length;i++) if((mask&station(frame,i))==0) available|=1<<i;
        return available;
    }
    private AirframeDamage() {}
}
