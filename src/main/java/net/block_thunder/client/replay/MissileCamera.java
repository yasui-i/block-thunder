package net.block_thunder.client.replay;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.client.FlightClient;
import net.block_thunder.client.audio.FlybyAudio;
import net.block_thunder.client.view.FlightView;

import net.block_thunder.network.FlightNetwork.Burst;
import net.block_thunder.network.FlightNetwork.Status;
import net.block_thunder.network.FlightNetwork.Trail;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** A camera only. The player, steering vector and chunk subscriptions stay on the aircraft. */
public final class MissileCamera {
    private static Aircraft aircraft;
    private static Trail shot;
    private static Status sample;
    private static Wreckage wreck;
    private static long impactUntil;
    private static boolean finished, orbit;
    private static float yaw, pitch;
    private static double distance, lastFrame;
    private static Vec3 focus, residual;

    public static boolean active() { return shot!=null || wreck!=null; }
    public static boolean tracking(long id) { return shot!=null && shot.id()==id; }
    public static Vec3 focus() { return focus; }

    public static void release() {
        aircraft=null;
        sample=null;
        shot=null;
        wreck=null;
        impactUntil=0;
        finished=orbit=false;
        lastFrame=Double.NaN;
        residual=Vec3.ZERO;
        focus=null;
    }

    private static void finish() {
        release();
        // Never transfer the camera to another missile until a new key press.
        finished=true;
    }

    public static void update(Aircraft plane,Status state) {
        if (finished) return;
        if (aircraft!=null && plane!=aircraft) { finish(); return; }
        if (wreck!=null) {
            if(wreck.ticks>=40 || !CombatVisuals.destroyed(wreck.hit.source())) finish();
            return;
        }
        if (impactUntil!=0) {
            if(plane.level().getGameTime()>=impactUntil) finish();
            return;
        }
        if (state==null) { if(shot!=null) finish(); return; }
        if (state==sample) return;
        Trail next=null;
        for (var t:state.trails()) {
            if (!t.own() || shot!=null && !tracking(t.id())) continue;
            if (next==null || t.life()<=next.life()) next=t;
        }
        if(next==null) { if(shot!=null) finish(); return; }
        aircraft=plane;
        if (shot==null) {
            distance=19;
            residual=Vec3.ZERO;
            face(next.velocity(),1);
            lastFrame=Double.NaN;
        } else {
            // Carry forward only the small prediction error at a packet boundary.
            // Both model and camera consume the same corrected point for the frame.
            long elapsed=state.tick()-sample.tick();
            Vec3 error=shot.pos().add(shot.velocity().scale(elapsed)).subtract(next.pos());
            residual=elapsed>0 && elapsed<=4 && error.lengthSqr()<225
                ? error.add(residual.scale(Math.exp(-elapsed))) : Vec3.ZERO;
        }
        shot=next;
        sample=state;
        focus=next.pos();
    }

    static void impact(Burst event,long now) {
        if (!tracking(event.seed())) return;
        focus=event.pos();
        impactUntil=now+16;
        if(!orbit && (event.soundFlags()&Burst.GROUND)!=0) pitch=Mth.clamp(pitch,14,72);
        // Keep the shot identity until WEAPON_KILL can transfer to the wreck.
    }

    static void hit(Minecraft mc,Burst event,Wreckage body) {
        if (!tracking(event.seed()) || body.hit.source()!=shot.target()) return;
        impactUntil=0;
        wreck=body;
        shot=null;
        sample=null;
        if (!orbit) pitch=Mth.clamp(pitch,12,52);
        // Consume the tracked shot first. Repeated events and other kills cannot
        // play twice. Positional sources fall away naturally on releasing U.
        if((event.soundFlags() & Burst.MISSILE_SOUND)!=0)
            FlybyAudio.blast(mc,event.pos(),FlybyAudio.missileBlast(event),.73f,0);
        if((event.soundFlags() & Burst.AIRCRAFT_SOUND)!=0)
            FlybyAudio.blast(mc,body.hit.pos(),((event.soundFlags()&Burst.WATER)!=0
                ?BlockThunder.WATER_CRASH:BlockThunder.AIRCRAFT_BLAST).get(),.82f,0);
    }

    public static boolean drag(double dx,double dy) {
        if(!active()) return false;
        if((dx!=0 || dy!=0) && Double.isFinite(dx) && Double.isFinite(dy)) {
            orbit=true;
            yaw=Mth.wrapDegrees(yaw+(float)(dx*.15));
            pitch=Mth.clamp(pitch+(float)(dy*.15),-89.9f,89.9f);
        }
        return true;
    }

    public static void scroll(double steps) {
        if (Double.isFinite(steps)) distance=Math.clamp(distance*Math.pow(.89,steps),9,50);
    }

    private static void face(Vec3 v,float amount) {
        float heading=(float)Math.toDegrees(Math.atan2(-v.x,v.z));
        float elevation=(float)Math.toDegrees(Math.atan2(-v.y,v.horizontalDistance()));
        yaw=Mth.rotLerp(amount,yaw,heading+4);
        pitch=Mth.lerp(amount,pitch,Mth.clamp(elevation+10,-89,89));
    }

    public static FlightClient.Replay view(float partial) {
        if(!active()) return null;
        var mc=Minecraft.getInstance();
        if(mc.screen!=null || !mc.isWindowActive() || mc.player==null || !mc.player.isAlive()
            || mc.player.getVehicle()!=aircraft || mc.level!=aircraft.level()) {
            finish();
            return null;
        }
        double back=distance;
        if(wreck!=null) {
            double age=wreck.ticks+partial;
            focus=wreck.position(age);
            back=Math.max(26,distance)+age*1.75;
        } else if(impactUntil!=0) {
            back=Math.max(22,distance)+.7*(16+aircraft.level().getGameTime()+partial-impactUntil);
        } else {
            double now=aircraft.level().getGameTime()+(double)partial;
            double dt=Math.clamp(now-sample.tick(),0,3);
            Vec3 correction=FlightView.correction(aircraft,sample,partial,dt);
            focus=FlightView.predictStore(shot,correction,dt).add(residual.scale(Math.exp(-dt)));
            double elapsed=Double.isNaN(lastFrame)?0:Math.clamp(now-lastFrame,0,3);
            if (!orbit) face(shot.velocity(),(float)-Math.expm1(-elapsed*.55));
            lastFrame=now;
        }
        Vec3 eye=focus.subtract(Vec3.directionFromRotation(pitch,yaw).scale(back));
        return new FlightClient.Replay(eye,yaw,pitch);
    }

    private MissileCamera() {}
}
