package net.block_thunder.client.audio;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.client.replay.MissileCamera;
import net.block_thunder.network.FlightNetwork.Burst;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/** Landing transients arrive once from the server. Rolling and skid layers
 * follow already tracked aircraft and the existing local wreck trajectories. */
public final class GroundAudio {
    private static final int RANGE=180, MAX_VOICES=8;
    private static final Map<Integer,Voice> voices=new HashMap<>();

    private static boolean own(Minecraft mc,int id) {
        return mc.player.getVehicle() instanceof Aircraft plane && plane.getId()==id && !MissileCamera.active();
    }

    public static void touchdown(Minecraft mc,Burst b) {
        if(mc.player==null)return;
        boolean local=own(mc,b.source());
        double sink=Math.max(0,-b.velocity().y);
        SoundEvent event=((b.soundFlags()&Burst.WATER)!=0?BlockThunder.WATER_ENTRY:
            (b.soundFlags()&Burst.BELLY)!=0?BlockThunder.BELLY_CONTACT:
            sink>=.38?BlockThunder.TOUCHDOWN_HARD:BlockThunder.TOUCHDOWN).get();
        float gain=(float)Math.clamp(.27+sink*.65+b.velocity().horizontalDistance()*.062,.25,.96);
        play(mc,local,b.pos(),event,gain);
    }

    public static void crash(Minecraft mc,Burst b) {
        if(mc.player==null)return;
        var event=((b.soundFlags()&Burst.WATER)!=0?BlockThunder.WATER_CRASH:BlockThunder.GROUND_CRASH).get();
        play(mc,false,b.pos(),event,.82f);
    }

    private static void play(Minecraft mc,boolean local,Vec3 pos,SoundEvent event,float gain) {
        if(local)FlybyAudio.local(mc,event,gain,0);
        else if(pos.distanceToSqr(SoundPropagation.listener(mc))<=Mth.square(event.getRange(gain)))
            FlybyAudio.blast(mc,pos,event,gain,0);
    }

    private static SoundEvent runway(Minecraft mc,Aircraft plane,boolean cabin) {
        BlockPos pos=BlockPos.containing(plane.position().add(0,-.06,0));
        var chunk=mc.level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if(chunk!=null) {
            var state=chunk.getBlockState(pos);
            if(state.is(BlockTags.SNOW) || state.is(Blocks.POWDER_SNOW))return BlockThunder.ROLL_SNOW.get();
            if(state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(Blocks.GRAVEL)
                    || state.is(Blocks.DIRT_PATH))return BlockThunder.ROLL_GRASS.get();
        }
        return (cabin?BlockThunder.WHEEL_COCKPIT:BlockThunder.WHEEL_ROLL).get();
    }

    private record Sample(long tick,Vec3 pos,SoundEvent event,float speed,float slip,boolean braking,boolean local) {}

    // Called before tick(). The initial crash is already covered by the
    // server. Only a later impact of airborne debris needs another transient.
    public static void wreck(int id,Vec3 pos,double speed,boolean landed,boolean water) {
        Minecraft mc=Minecraft.getInstance();
        if(mc.player==null)return;
        if(landed)play(mc,false,pos,(water?BlockThunder.WATER_ENTRY:BlockThunder.WRECK_IMPACT).get(),.55f);
        if(speed>.06 && pos.distanceToSqr(SoundPropagation.listener(mc))<RANGE*RANGE)
            submit(id,new Sample(SoundPropagation.time(),pos,
                (water?BlockThunder.WATER_SLIDE:BlockThunder.BELLY_SCRAPE).get(),(float)speed,0,false,false));
    }

    public static void clear(Minecraft mc) {
        for(Voice voice:voices.values())voice.stop(mc);
        voices.clear();
    }

    private static void submit(int id,Sample data) {
        if(voices.size()>=MAX_VOICES && !data.local && !voices.containsKey(id))return;
        voices.computeIfAbsent(id,k->new Voice()).add(data);
    }

    public static void tick(Minecraft mc,Iterable<Aircraft> tracked) {
        if(mc.player==null || mc.level==null || !FlightEffects.canPlayLoops(mc)) {clear(mc);return;}
        Vec3 ear=SoundPropagation.listener(mc);
        for(var a:tracked) {
            if(!a.isAlive() || a.isRemoved() || a.level()!=mc.level || a.speed()<.05f
                    || !a.grounded() && !a.isInWater())continue;
            boolean local=own(mc,a.getId());
            if(!local && a.distanceToSqr(ear)>=RANGE*RANGE)continue;
            boolean cabin=local && mc.options.getCameraType().isFirstPerson();
            boolean wheels=!a.isInWater() && Math.abs(a.gearStep())<6;
            var event=a.isInWater()?BlockThunder.WATER_SLIDE.get():
                wheels?runway(mc,a,cabin):BlockThunder.BELLY_SCRAPE.get();
            float slip=0;
            boolean pavement=wheels && event!=BlockThunder.ROLL_GRASS.get() && event!=BlockThunder.ROLL_SNOW.get();
            if(pavement) {
                // Cross-track movement on the interpolated client path, in blocks/tick.
                double yaw=Math.toRadians(a.getYRot());
                double side=Math.abs((a.getX()-a.xo)*Math.cos(yaw)+(a.getZ()-a.zo)*Math.sin(yaw));
                slip=(float)Math.clamp((side-.07)*3*Math.min(1,a.speed()/.9),0,1);
            }
            submit(a.getId(),new Sample(SoundPropagation.time(),a.position(),event,a.speed(),slip,pavement && a.braking(),local));
        }
        voices.values().removeIf(v->v.update(mc,ear));
    }

    private static final class Voice {
        private final ArrayDeque<Sample> waves=new ArrayDeque<>();
        private final Layer rolling=new Layer(), skid=new Layer();
        private int skidding;
        private long lastBrake=-7;
        private Sample last;
        private boolean local;

        void add(Sample s) {
            if(s.local!=local) {
                waves.clear();
                last=null;
                local=s.local;
                skidding=0;
            }
            if(!waves.isEmpty() && waves.getLast().tick==s.tick)waves.removeLast();
            waves.add(s);
        }

        boolean update(Minecraft mc,Vec3 ear) {
            Sample next=null;
            long now=SoundPropagation.time();
            while(!waves.isEmpty()) {
                Sample s=waves.getFirst();
                long age=now-s.tick;
                if(age>14){waves.removeFirst();continue;}
                if(!s.local && AudioMix.propagation() && !SoundPropagation.arrived(s.pos,ear,Math.max(1,age)))break;
                next=waves.removeFirst();
            }
            // As a source recedes, propagation can leave one tick between
            // arrivals. Hold its previous state only while more waves are due.
            if(next==null && !waves.isEmpty() && last!=null && now-last.tick<=14)next=last;
            last=next;
            if(next==null) {
                rolling.fade(mc);
                skid.fade(mc);
                skidding=0;
                return waves.isEmpty() && rolling.tone==null && skid.tone==null;
            }
            float attenuation=local?1:(float)Math.max(0,1-next.pos.distanceTo(ear)/RANGE);
            float speed=Math.min(1,next.speed/4.4f);
            boolean scrape=next.event==BlockThunder.BELLY_SCRAPE.get();
            float gain=(scrape?.68f:.39f)*(float)Math.sqrt(speed)*attenuation;
            rolling.mix(mc,next,next.event,gain,.72f+.47f*speed);
            // The skid edges belong to this already propagated sample.
            // Do not enqueue a second delay in SoundPropagation.
            // A brake press can chirp once. Only actual lateral slip can
            // sustain the tyre loop. Debounce short gaps in the control stream.
            boolean released=next.tick-lastBrake>6;
            boolean chirp=next.braking && released && next.speed>.39f && skidding==0;
            if(next.braking)lastBrake=next.tick;
            boolean sliding=next.slip>(skidding>0?.16:.32);
            if(chirp || sliding && skidding==0 && released)
                play(mc,local,next.pos,BlockThunder.SKID_START.get(),
                    .45f*Math.max(next.slip,chirp?.74f*Math.min(1,next.speed/.9f):0));
            if(sliding) {
                skidding++;
                if(skidding>9)skid.mix(mc,next,BlockThunder.SKID_LOOP.get(),.47f*next.slip*attenuation,.90f+.22f*speed);
            } else {
                if(skidding>5 && !scrape)play(mc,local,next.pos,BlockThunder.SKID_END.get(),.27f);
                skidding=0;
                skid.fade(mc);
            }
            return false;
        }

        void stop(Minecraft mc) {rolling.stop(mc);skid.stop(mc);}
    }

    private static final class Layer {
        private FlightEffects.Tone tone;
        private boolean local;
        private float gain, pitch;

        void mix(Minecraft mc,Sample s,SoundEvent event,float target,float rate) {
            var manager=mc.getSoundManager();
            if(tone!=null && (tone.sound!=event || local!=s.local || !manager.isActive(tone)))stop(mc);
            if(target<.002f){fade(mc);return;}
            gain=Mth.approach(gain,target,.065f);
            boolean start=tone==null;
            if(start) {
                tone=new FlightEffects.Tone(event,gain);
                pitch=rate;
                local=s.local;
            }
            if(!local)tone.move(s.pos);
            pitch=Mth.approach(pitch,rate,.04f);
            tone.mix(gain,pitch);
            if(start)manager.play(tone);
        }

        void fade(Minecraft mc) {
            if(tone==null)return;
            gain=Math.max(0,gain-.12f);
            if(gain==0)stop(mc);
            else tone.mix(gain,pitch);
        }

        void stop(Minecraft mc) {
            if(tone!=null)tone.cancel(mc);
            tone=null;
            gain=0;
        }
    }
    private GroundAudio() {}
}
