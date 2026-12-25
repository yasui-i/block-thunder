package net.block_thunder.combat;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.radar.ScanFrame;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import static net.block_thunder.network.FlightNetwork.*;

/** Per-aircraft game effects. Each release has a finite world-space track.
 * No projectile entities, terrain requests or client-authoritative hits. */
public final class Countermeasures {
    private int pending;
    private long next;
    private Burst flare,previousFlare,chaff;
    private int side=1, foilSide=-1;

    public void request(int mask) { pending|=mask&(FLARE|CHAFF); }
    public void resetInput() { pending=0; }

    void tick(ServerLevel level, Aircraft plane) {
        int request=pending;
        pending=0;
        long now=level.getGameTime();
        if (request==0 || now<next || plane.grounded() || !(plane.getFirstPassenger() instanceof net.minecraft.server.level.ServerPlayer pilot))return;
        boolean hot=(request&FLARE)!=0 && plane.flares()>0;
        boolean foil=(request&CHAFF)!=0 && plane.chaff()>0;
        if (!hot && !foil)return;
        next=now+3;
        plane.supply(plane.flares()-(hot?1:0),plane.chaff()-(foil?1:0));
        int outlet=side;
        if(hot) {
            previousFlare=flare;
            flare=release(level,plane,Effect.FLARE,outlet);
        }
        if(foil) {
            boolean split=plane.airframe()==Airframe.J10C;
            chaff=release(level,plane,Effect.CHAFF,split?foilSide:outlet);
            if(split) foilSide=-foilSide;
        }
        if(hot && (!plane.airframe().twinEngine() || plane.airframe().euroDelta()))
            side=-side;
        // One sound per successful release, even if both kinds were requested.
        int released = (hot ? FLARE : 0) | (foil ? CHAFF : 0);
        plane.notifyPilot(Cue.DISPENSE,released);
        var pos=(foil ? chaff : flare).pos();
        level.playSound(pilot,pos.x,pos.y,pos.z,(foil ? BlockThunder.CHAFF_FAR : BlockThunder.FLARE_FAR).get(),
            net.minecraft.sounds.SoundSource.PLAYERS,.58f,1f);
    }

    private static Burst release(ServerLevel level,Aircraft plane,Effect kind,int side) {
        var body=ScanFrame.aircraft(plane,true);
        var aft=body.forward().scale(-1);
        Vec3 pos=plane.sensorPosition().add(aft.scale(5.2));
        Vec3 velocity=plane.getDeltaMovement().add(aft.scale(1.3));
        var out=body.right().scale(side);
        if(plane.airframe().euroDelta()) {
            double unit=Aircraft.SCALE/16.0;
            boolean ef=plane.airframe()==Airframe.TYPHOON;
            pos=plane.position().add(aft.scale((ef?68:104)*unit)).add(out.scale((ef?15:20)*unit))
                .add(body.up().scale((ef?19:24)*unit));
            if(kind==Effect.FLARE)velocity=plane.getDeltaMovement().add(body.up().scale(-1.7));
        } else if(plane.airframe().twinEngine()) {
            // Centreline outlets in model pixels. Flare ejection follows the
            // banked airframe, with no aft or lateral kick. Chaff stays aft.
            boolean eagle=plane.airframe()==Airframe.F15EX;
            boolean naval=plane.airframe()==Airframe.J15T;
            double unit=Aircraft.SCALE/16.0;
            pos=plane.position().add(aft.scale((eagle?99:naval?147:150)*unit))
                .add(body.up().scale((eagle?22.5:naval?34.5:39.5)*unit));
            if(kind==Effect.FLARE)
                velocity=plane.getDeltaMovement().add(body.up().scale(eagle?-1.7:3.4));
        } else if (plane.airframe()==Airframe.J10C) {
            pos=plane.position().add(aft.scale(6.9)).add(out.scale(.98)).add(body.up().scale(1.65));
            // Alternating dispensers in aircraft space. Keep chaff mostly aft.
            velocity=kind==Effect.FLARE ? velocity.add(out.scale(1.2)).add(body.up().scale(1.7))
                : velocity.add(out.scale(.32));
        } else if (kind==Effect.FLARE) {
            pos=pos.add(out.scale(2.2)).add(body.up().scale(1.2));
            velocity=velocity.add(out.scale(1.85)).add(body.up().scale(1.35));
        }
        var b=new Burst(kind,plane.getId(),pos,velocity,level.getGameTime(),level.random.nextInt(),
            null,0,kind==Effect.FLARE?plane.getDeltaMovement():Vec3.ZERO);
        Combat.broadcast(level,b);
        return b;
    }

    public static double flareTravel(double age) {
        return -12*Math.expm1(-age/12);
    }

    public static Vec3 position(Burst b,double age) {
        double distance=b.kind()==Effect.FLARE?flareTravel(age):-5*Math.expm1(-age/5);
        return b.pos().add(b.velocity().scale(distance)).add(0,-.009*age*age,0);
    }

    private static boolean competes(Burst b,Aircraft plane,Vec3 observer,long now,int lifetime) {
        if(b==null)return false;
        long age=now-b.tick();
        if(age<0 || age>=lifetime)return false;
        Vec3 decoy=position(b,age).subtract(observer);
        Vec3 body=plane.sensorPosition().subtract(observer);
        return decoy.dot(body)>0 && decoy.distanceToSqr(body)<Math.pow(Math.min(280,22+body.length()*.09),2);
    }

    Burst lastFlare() { return flare; }

    boolean hot(Aircraft plane,Vec3 observer,long now) {
        // The game's IR counter-countermeasure flag buys resistance while in afterburner.
        return competes(flare,plane,observer,now,30)
            && (!plane.afterburning() || competes(previousFlare,plane,observer,now,30));
    }

    boolean foil(Aircraft plane,Vec3 observer,long now) {
        return competes(chaff,plane,observer,now,22);
    }

    static boolean crossing(Vec3 observer,Aircraft plane) {
        Vec3 motion=plane.getDeltaMovement(), los=plane.sensorPosition().subtract(observer);
        return motion.horizontalDistance()>2 && Math.abs(motion.normalize().dot(los.normalize()))<.11;
    }

    static double clutter(Vec3 observer,Aircraft plane) {
        int agl=plane.clearance();
        if (agl<0 || agl>=60 || observer.y<plane.sensorPosition().y)return 0;
        return (60-agl)/60.0;
    }
}
