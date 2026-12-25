package net.block_thunder.client.audio;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.FlightModel;

import net.block_thunder.network.FlightNetwork.Burst;
import net.block_thunder.network.FlightNetwork.Effect;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import static net.block_thunder.network.FlightNetwork.JET_PASS_RANGE;
import static net.block_thunder.network.FlightNetwork.MISSILE_PASS_RANGE;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/** Listener-relative mono. World sources fall behind a fast jet before the onset finishes. */
public final class FlybyAudio extends AbstractTickableSoundInstance {
    private final Vec3 offset, motion;
    private int age;

    public static SoundEvent missileBlast(Burst packet) {
        return ((packet.soundFlags()&Burst.MID_BLAST)!=0?BlockThunder.MISSILE_MID:BlockThunder.MISSILE_BLAST).get();
    }

    private static SoundEvent ownDamage(Minecraft mc,boolean fatal,int flags) {
        boolean cockpit=!mc.gameRenderer.getMainCamera().isDetached();
        if(!fatal)return (cockpit?BlockThunder.PARTS_COCKPIT:BlockThunder.PARTS).get();
        if((flags&Burst.WATER)!=0)return (cockpit?BlockThunder.WATER_COCKPIT:BlockThunder.WATER_CRASH).get();
        if((flags&Burst.GROUND)!=0)return BlockThunder.GROUND_CRASH.get();
        return (cockpit?BlockThunder.COCKPIT_BLAST:BlockThunder.AIRCRAFT_BLAST).get();
    }

    public static void damage(Minecraft mc,Burst packet) {
        boolean fatal=packet.kind()==Effect.LOCAL_CRASH;
        local(mc,ownDamage(mc,fatal,packet.soundFlags()),fatal?1f:.7f,0);
    }

    public static void impact(Minecraft mc,Burst packet) {
        // The server unicasts the impact to the pilot at contact. Unlike a miss,
        // pos is the world detonation point and the incoming velocity gives the bearing.
        boolean fast=missile(mc,packet,packet.pos().y,packet.velocity().scale(-1));
        int delay=fast?2:4; // The subsonic recording has a slower attack.
        local(mc,missileBlast(packet),.88f,delay);
        if((packet.soundFlags()&Burst.NO_DAMAGE)!=0)return;
        boolean fatal=packet.kind()==Effect.FATAL_PASS;
        local(mc,ownDamage(mc,fatal,packet.soundFlags()),fatal?1f:.55f,delay+2);
    }

    public static void local(Minecraft mc,SoundEvent event,float gain,int delay){
        var sound=new SimpleSoundInstance(event.getLocation(),SoundSource.PLAYERS,gain,1,RandomSource.create(),
            false,0,Attenuation.NONE,0,0,0,true);
        if(delay==0)mc.getSoundManager().play(sound);
        else mc.getSoundManager().playDelayed(sound,delay);
    }

    public static void blast(Minecraft mc,Vec3 point,SoundEvent event,float gain,int delay) {
        var sound=new SimpleSoundInstance(event,SoundSource.PLAYERS,gain,1,RandomSource.create(),point.x,point.y,point.z);
        if(delay==0)mc.getSoundManager().play(sound);
        else mc.getSoundManager().playDelayed(sound,delay);
    }

    // A miss carries a relative closest-approach offset. Impacts use the full mix.
    private static boolean missile(Minecraft mc,Burst packet,double altitude,Vec3 bearing) {
        boolean fast=packet.velocity().length()>FlightModel.soundSpeed(altitude);
        var event=(fast?BlockThunder.PASS_FAST:BlockThunder.PASS).get();
        double gain=packet.kind()==Effect.FLYBY?Math.clamp(1-bearing.length()/MISSILE_PASS_RANGE,0,1):1;
        mc.getSoundManager().play(new FlybyAudio(mc,event,bearing,Vec3.ZERO,gain));
        return fast;
    }

    public static void pass(Minecraft mc,Burst packet,double altitude) {
        SoundPropagation.pass(mc,packet.pos(),altitude,()->missile(mc,packet,altitude,packet.pos()));
    }

    static void jet(Minecraft mc,Vec3 bearing,Vec3 motion,double distance,boolean boom) {
        var vehicle=mc.player.getVehicle();
        boolean ground=vehicle instanceof net.block_thunder.aircraft.Aircraft plane ? plane.grounded()
            : mc.player.onGround() || mc.player.isInWater();
        boolean cabin=vehicle instanceof net.block_thunder.aircraft.Aircraft && !mc.gameRenderer.getMainCamera().isDetached();
        double level=cabin?.48:ground?1:.84;
        SoundEvent event;
        double gain;
        if(boom) {
            event=(distance<650?BlockThunder.BOOM_CLOSE:BlockThunder.BOOM_FAR).get();
            gain=(1-distance/JetFlyover.BOOM_RANGE)/(1+distance/1500);
            if(!ground)level*=.89;
        } else {
            event=(ground ? (distance<350?BlockThunder.OVERHEAD_CLOSE:BlockThunder.OVERHEAD_FAR)
                          : (distance<300?BlockThunder.JET_PASS_CLOSE:BlockThunder.JET_PASS_MEDIUM)).get();
            gain=(1-distance/JET_PASS_RANGE)*Math.clamp(motion.length()/16,.35,1);
        }
        if(gain>0)mc.getSoundManager().play(new FlybyAudio(mc,event,bearing,motion,gain,level));
    }

    private FlybyAudio(Minecraft mc,SoundEvent event,Vec3 offset,Vec3 motion,double gain) {
        this(mc,event,offset,motion,gain,mc.gameRenderer.getMainCamera().isDetached()?.84:.46);
    }

    private FlybyAudio(Minecraft mc,SoundEvent event,Vec3 offset,Vec3 motion,double gain,double level) {
        super(event,SoundSource.PLAYERS,RandomSource.create());
        attenuation=Attenuation.NONE;
        relative=true;
        this.offset=offset;
        this.motion=motion;
        volume=(float)(level*gain);
        pan(mc,offset);
    }

    @Override public void tick() {
        if(motion.lengthSqr()>0) pan(Minecraft.getInstance(),offset.add(motion.scale(++age)));
    }

    private void pan(Minecraft mc,Vec3 position) {
        Vec3 direction=position.normalize();
        var camera=mc.gameRenderer.getMainCamera();
        x=-direction.dot(new Vec3(camera.getLeftVector()));
        y=direction.dot(new Vec3(camera.getUpVector()));
        z=-direction.dot(new Vec3(camera.getLookVector()));
    }
}
