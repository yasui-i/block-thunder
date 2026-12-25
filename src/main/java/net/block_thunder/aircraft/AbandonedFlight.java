package net.block_thunder.aircraft;

import net.block_thunder.combat.Combat;
import net.block_thunder.world.TerrainProfile;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** The empty airframe still ticks, but never requests terrain or scores another kill. */
public final class AbandonedFlight {
    private final Vec3 origin, velocity;
    private final TerrainProfile terrain;
    private final int seed;
    private final boolean parked;
    private int age, lastGround;

    AbandonedFlight(Aircraft plane,TerrainProfile terrain,int ground,int seed) {
        this.terrain=terrain;
        this.seed=seed;
        origin=plane.position();
        velocity=plane.getDeltaMovement();
        parked=plane.grounded();
        lastGround=ground;
    }

    public static Vec3 position(Vec3 start, Vec3 motion, double ticks) {
        return start.add(motion.scale(-108*Math.expm1(-ticks/108))).add(0,-.5*FlightModel.GRAVITY*ticks*ticks,0);
    }

    void tick(Aircraft plane,ServerLevel level) {
        Vec3 start=plane.position();
        Vec3 next=position(origin,velocity,++age);
        Vec3 delta=next.subtract(start);
        if(parked) {
            next=start;
            // Leave time to get out of a stationary aircraft.
            if(age<escapeDelay(plane.airframe(),false)+1)return;
        } else if(Math.min(start.y,next.y)<level.getMaxBuildHeight()+5) {
            if((age&3)==1)terrain.ahead(level,start,delta);
            // Sweep the full step so a fast jet cannot cross a one-block ridge.
            int steps=Math.max(1,Mth.ceil(delta.horizontalDistance()*2));
            for(int i=1;i<=steps;i++) {
                Vec3 p=start.lerp(next,i/(double)steps);
                int x=Mth.floor(p.x),z=Mth.floor(p.z);
                int height=terrain.surface(level,x,z);
                if(height!=TerrainProfile.UNKNOWN)lastGround=height;
                else if(level.getChunkSource().getChunkNow(x>>4,z>>4)==null)height=lastGround;
                if(height!=TerrainProfile.UNKNOWN && p.y<=height) {
                    impact(plane,level,new Vec3(p.x,height,p.z));
                    return;
                }
            }
        }
        if(parked || next.y<level.getMinBuildHeight()-16) {
            impact(plane,level,next);
            return;
        }
        plane.setPos(next);
        plane.setDeltaMovement(delta);
    }

    private void impact(Aircraft plane,ServerLevel level,Vec3 point) {
        plane.setPos(point);
        Combat.impact(level,plane,origin,point.add(0,Aircraft.SENSOR_Y,0),seed);
        plane.discard();
    }

    public static int escapeDelay(Airframe frame,boolean fatal) {
        return frame.tandem() || frame==Airframe.F15EX ? (fatal?24:37) : 6;
    }
}
