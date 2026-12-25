package net.block_thunder.client.audio;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.FlightModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;

/** Propagate world effects on the unpaused client clock. Relative effects
 * already carry the distance at closest approach, not a world coordinate. */
public final class SoundPropagation {
    private record Wave(Vec3 origin, long emitted, long due, Runnable play) {}
    private static final ArrayDeque<Wave> pending=new ArrayDeque<>();
    private static final HashMap<Integer,Long> guns=new HashMap<>();
    private static ClientLevel level;
    private static SoundInstance playing;
    private static long clock;
    private static final int MAX_EVENTS=1024, MAX_AGE=900;

    public static void clear() {
        pending.clear();
        guns.clear();
        level=null;
        clock=0;
    }

    static long time() { return clock; }

    static Vec3 listener(Minecraft mc) {
        var camera=mc.gameRenderer.getMainCamera();
        return camera.isInitialized()?camera.getPosition():mc.player.getEyePosition();
    }

    static boolean arrived(Vec3 origin, Vec3 ear, long age) {
        double radius=age*FlightModel.soundSpeed((origin.y+ear.y)*.5);
        return origin.distanceToSqr(ear)<=radius*radius;
    }

    // Resolve after propagation, against the current camera (including missile view).
    // Keep the instance's raw gain, pitch, attenuation and random source intact.
    public static net.minecraft.resources.ResourceLocation recording(SoundInstance sound,
            net.minecraft.resources.ResourceLocation id) {
        if(sound.isRelative() || !id.getNamespace().equals(BlockThunder.ID))return id;
        int distance=switch(id.getPath()) {
            case "aircraft_explosion","ground_crash","water_crash" -> 850;
            case "air_intercept" -> 500;
            case "parts_explosion" -> 350;
            default -> 0;
        };
        if(distance==0)return id;
        Minecraft mc=Minecraft.getInstance();
        if(!mc.isSameThread() || mc.player==null || mc.level==null ||
            listener(mc).distanceToSqr(sound.getX(),sound.getY(),sound.getZ())<distance*distance)return id;
        return switch(id.getPath()) {
            case "air_intercept" -> BlockThunder.INTERCEPT_FAR.get().getLocation();
            case "parts_explosion" -> BlockThunder.PARTS_FAR.get().getLocation();
            case "water_crash" -> BlockThunder.WATER_FAR.get().getLocation();
            default -> BlockThunder.AIRCRAFT_FAR.get().getLocation();
        };
    }

    public static boolean defer(SoundInstance sound) {
        if(sound==playing || sound.isRelative() || sound.isLooping()
            || sound.getAttenuation()!=SoundInstance.Attenuation.LINEAR
            || !sound.getLocation().getNamespace().equals(BlockThunder.ID))return false;
        switch(sound.getLocation().getPath()) {
            case "missile_explosion","missile_mid","missile_ground","air_intercept","aircraft_explosion",
                 "ground_crash","water_crash","wreck_impact","parts_explosion","touchdown","touchdown_hard",
                 "belly_contact","water_entry","missile_launch","flare_far","chaff_far",
                 "canopy_eject","pilot_seat_eject","parachute_open" -> {}
            default -> {return false;}
        }
        Minecraft mc=Minecraft.getInstance();
        if(!mc.isSameThread() || mc.level==null || mc.player==null || !AudioMix.propagation())return false;
        bind(mc.level);
        var pos=new Vec3(sound.getX(),sound.getY(),sound.getZ());
        if(arrived(pos,listener(mc),1))return false;
        enqueue(new Wave(pos,clock,0,()->{
            playing=sound;
            try {mc.getSoundManager().play(sound);}
            finally {playing=null;}
        }));
        return true;
    }

    static void pass(Minecraft mc,Vec3 offset,double altitude,Runnable play) {
        if(!AudioMix.propagation()){play.run();return;}
        bind(mc.level);
        long delay=(long)Math.ceil(offset.length()/FlightModel.soundSpeed(altitude+offset.y*.5));
        if(delay<=1)play.run();
        else enqueue(new Wave(null,clock,clock+delay,play));
    }

    // The closest point can fall between two four-tick engine updates.
    static void flyover(Minecraft mc,Vec3 point,int elapsed,Runnable play) {
        bind(mc.level);
        if(!AudioMix.propagation() || arrived(point,listener(mc),elapsed))play.run();
        else enqueue(new Wave(point,clock-elapsed,0,play));
    }

    static void cannon(Minecraft mc,int source,Vec3 position,Runnable play) {
        bind(mc.level);
        Vec3 ear=listener(mc);
        double speed=FlightModel.soundSpeed((ear.y+position.y)*.5);
        long delay=(long)Math.ceil(position.distanceTo(ear)/speed);
        // Preserve the order of FIRST, FIRE and END even on a supersonic pass.
        long due=Math.max(clock+(delay<=1?0:delay),guns.getOrDefault(source,clock));
        if(due<=clock){play.run();return;}
        guns.put(source,due);
        enqueue(new Wave(null,clock,due,play));
    }

    private static void enqueue(Wave wave) {
        if(pending.size()>=MAX_EVENTS)pending.removeFirst();
        pending.addLast(wave);
    }

    private static void bind(ClientLevel next) {
        if(level!=next){clear();level=next;}
    }

    public static void tick(Minecraft mc) {
        bind(mc.level);
        if(level==null || mc.player==null || mc.isPaused())return;
        clock++;
        if(!guns.isEmpty())guns.values().removeIf(due->due<=clock);
        if(pending.isEmpty())return;
        var ear=listener(mc);
        for(int i=pending.size();i>0 && !pending.isEmpty();i--) {
            Wave wave=pending.removeFirst();
            long age=clock-wave.emitted;
            if(age>MAX_AGE)continue;
            if(wave.origin==null?clock>=wave.due:arrived(wave.origin,ear,age))wave.play.run();
            else pending.addLast(wave);
        }
    }

    private SoundPropagation() {}
}
