package net.block_thunder.client.audio;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.network.FlightNetwork;

import java.util.ArrayDeque;
import java.util.HashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

public final class RemoteJetAudio {
    private static final HashMap<Integer,Voice> voices=new HashMap<>();
    private static final EngineHistory history=new EngineHistory();
    private static final JetFlyover passes=new JetFlyover();
    private static FlightNetwork.Engines last;
    private static ResourceLocation dimension;
    private static int age;

    // Same freshness and dimension checks as the engine sound source.
    public static float burner(int id) {
        if(last!=null && age<=15 && last.dimension().equals(dimension))
            for(var engine:last.sources()) if(engine.id()==id)return Aircraft.burnerTarget(engine.throttle());
        return 0;
    }

    static void resetAudio(Minecraft mc) {
        for(var voice:voices.values())voice.stop(mc);
        voices.clear();
        history.clear();
        passes.clear();
    }

    public static void clear(Minecraft mc) {
        resetAudio(mc);
        last=null;
        age=0;
        dimension=null;
    }

    public static void tick(Minecraft mc, Aircraft own) {
        var world=mc.level;
        if(world==null || mc.player==null) {clear(mc);return;}
        var id=world.dimension().location();
        if(!id.equals(dimension)) {clear(mc);dimension=id;}
        var current=FlightNetwork.ClientInbox.engines;
        if(current!=last){last=current;age=0;} else age++;
        var sources=current==null || !id.equals(current.dimension()) || age>15
            ? java.util.List.<FlightNetwork.Engine>of() : current.sources();
        for(var voice:voices.values()) voice.present=false;
        var pilotMotion=own==null ? mc.player.getDeltaMovement() : own.getDeltaMovement();
        var ear=SoundPropagation.listener(mc);
        boolean delayed=AudioMix.propagation();
        if(age==0 && current!=null) {
            passes.prune();
            for(var engine:sources) {
                var front=passes.update(mc,engine,ear,current.tick(),delayed);
                if(delayed)history.emit(engine,front);
            }
        }
        if(delayed) {
            history.advance(mc,ear);
            sources=history.audible;
        }
        // Distant sources should not turn down a close pass. Limit the mix
        // only when several engines are loud at the same time.
        double crowd=0;
        for(var source:sources) {
            if(source.power()>0 && (own==null || source.id()!=own.getId())) crowd+=1/(1+source.pos().distanceToSqr(ear)/(2600*2600));
        }
        float headroom=(float)(1/Math.sqrt(Math.max(1,crowd)));
        for(var source:sources) {
            if(source.power()<=0 || own!=null && own.getId()==source.id()) continue;
            var voice=voices.get(source.id());
            if (voice==null && voices.size()<FlightNetwork.MAX_ENGINES)
                voices.put(source.id(),voice=new Voice());
            if (voice==null) continue;
            voice.present=true;
            var tracked=delayed?null:world.getEntity(source.id());
            int elapsed=delayed?history.age(source.id()):age;
            var position=tracked instanceof Aircraft a ? a.sensorPosition()
                : source.pos().add(source.motion().scale(Math.min(elapsed,6)));
            voice.mix(mc,source,position,ear,pilotMotion,headroom);
        }
        voices.entrySet().removeIf(entry->{
            var voice=entry.getValue();
            if (own!=null && entry.getKey()==own.getId()) {voice.stop(mc);return true;}
            if (voice.present) return false;
            voice.fade(mc);
            return voice.quiet();
        });
    }

    // Do not delay exhaust graphics. Only the mixer consumes the historical
    // samples. Discard older waves overtaken by a faster-than-sound source.
    private static final class EngineHistory {
        private record Sample(FlightNetwork.Engine source,long emitted,JetFlyover.Front front) {}
        private static final int MAX_AGE=850, MAX_SAMPLES=FlightNetwork.MAX_ENGINES*(MAX_AGE/4+2);
        private final ArrayDeque<Sample> traveling=new ArrayDeque<>();
        private final HashMap<Integer,Sample> latest=new HashMap<>();
        private final HashMap<Integer,Long> arrival=new HashMap<>();
        private final java.util.ArrayList<FlightNetwork.Engine> audible=new java.util.ArrayList<>();

        void emit(FlightNetwork.Engine engine,JetFlyover.Front front) {
            if(traveling.size()>=MAX_SAMPLES)traveling.removeFirst();
            traveling.addLast(new Sample(engine,SoundPropagation.time(),front));
        }

        void advance(Minecraft mc,Vec3 ear) {
            long now=SoundPropagation.time();
            for(int i=traveling.size();i>0;i--) {
                Sample sample=traveling.removeFirst();
                long elapsed=now-sample.emitted;
                if(elapsed>MAX_AGE)continue;
                if(sample.front!=null)sample.front.advance(mc,ear,elapsed);
                if(!SoundPropagation.arrived(sample.source.pos(),ear,elapsed)) {
                    traveling.addLast(sample);
                    continue;
                }
                int id=sample.source.id();
                Sample last=latest.get(id);
                if(last==null || last.emitted<sample.emitted) {
                    latest.put(id,sample);
                    arrival.put(id,now);
                }
            }
            audible.clear();
            if(latest.isEmpty())return;
            var it=latest.values().iterator();
            while(it.hasNext()) {
                Sample sample=it.next();
                int id=sample.source.id();
                if(age(id)<=15 && sample.source.power()>0)audible.add(sample.source);
                else if(now-sample.emitted>MAX_AGE){arrival.remove(id);it.remove();}
            }
            if(audible.size()>FlightNetwork.MAX_ENGINES) {
                audible.sort(java.util.Comparator.comparingDouble(s->s.pos().distanceToSqr(ear)));
                audible.subList(FlightNetwork.MAX_ENGINES,audible.size()).clear();
            }
        }

        int age(int id){return (int)(SoundPropagation.time()-arrival.get(id));}

        void clear() {
            traveling.clear();
            latest.clear();
            arrival.clear();
            audible.clear();
        }
    }

    private static final class Voice {
        final FlightEffects.Tone[] loops=new FlightEffects.Tone[4];
        final float[] gains=new float[4];
        boolean present;
        Vec3 position;
        float spool=-1, boost, doppler=1;
        final JetAudio.Ignition ignition=new JetAudio.Ignition();

        void mix(Minecraft mc, FlightNetwork.Engine source,Vec3 target,Vec3 listener,Vec3 listenerMotion,float headroom) {
            position=position==null || position.distanceToSqr(target)>320*320 ? target : position.lerp(target,.56);
            Vec3 delta=position.subtract(listener), direction=delta.normalize();
            double distance=delta.length();
            float away=(float)Mth.clamp(direction.dot(source.nose()),0,1);
            double radial=source.motion().subtract(listenerMotion).dot(direction)*20;
            doppler=Mth.lerp(.26f,doppler,(float)(340/(340+Mth.clamp(radial,-86,148))));
            float dry=Math.min(1,source.throttle()/100f), wet=Mth.clamp((source.throttle()-100)/10f,0,1);
            if(spool<0) {spool=dry;boost=wet;}
            spool=Mth.approach(spool,dry,.027f);
            boost=Mth.approach(boost,wet,.12f);
            // Tone is positional with vanilla attenuation disabled. Crossfade
            // to the distant recording on its own curve, not the near curve.
            float blend=(float)Mth.smoothstep(Mth.clamp((distance-350)/2050,0,1));
            float edge=(float)Mth.smoothstep(Mth.clamp((FlightNetwork.ENGINE_RANGE-distance)/3000,0,1));
            float power=source.power()/100f * headroom * edge * (source.frame()==Airframe.J10C?.76f:1);
            float near=(float)(1/(1+Math.pow(distance/1200,1.16)));
            float far=(float)(.87/(1+distance/2700));
            float body=near*Mth.sqrt(1-blend)*power*(.80f+.20f*away);
            if(ignition.enter(source.throttle()) && body>.01f) {
                var event=BlockThunder.ignition(source.frame(),true,false);
                mc.getSoundManager().play(new net.minecraft.client.resources.sounds.SimpleSoundInstance(
                    event.getLocation(),SoundSource.PLAYERS,body,doppler,mc.level.random,false,0,
                    net.minecraft.client.resources.sounds.SoundInstance.Attenuation.NONE,
                    position.x,position.y,position.z,false));
            }
            float dryGain=body*Mth.sqrt(1-boost);
            layer(mc,0,BlockThunder.remoteEngine(source.frame(),0),dryGain*Mth.sqrt(1-spool)*.72f,(.93f+.23f*spool)*doppler);
            layer(mc,1,BlockThunder.remoteEngine(source.frame(),1),dryGain*Mth.sqrt(spool),(.8f+.2f*spool)*doppler);
            layer(mc,2,BlockThunder.remoteEngine(source.frame(),2),body*Mth.sqrt(boost)*(1+.22f*away),doppler);
            float moving=(float)Mth.clamp(source.motion().length()/4,0,1);
            float distant=far*Mth.sqrt(blend)*power*(.53f*Math.max(moving,spool)+.44f*spool+.31f*boost);
            layer(mc,3,BlockThunder.REMOTE_FAR.get(),distant,doppler);
        }

        void layer(Minecraft mc,int i,SoundEvent event,float gain,float pitch) {
            gains[i]=Mth.lerp(.32f,gains[i],gain);
            var tone=loops[i];
            if (gains[i]<.002f || mc.options.getSoundSourceVolume(SoundSource.PLAYERS)==0) {
                if (tone!=null) tone.cancel(mc);
                loops[i]=null;
                return;
            }
            if(tone!=null && !mc.getSoundManager().isActive(tone)) {
                tone.cancel(mc);
                loops[i]=tone=null;
            }
            if(tone==null) {
                if(event==null || mc.options.getSoundSourceVolume(SoundSource.MASTER)==0) return;
                loops[i]=tone=new FlightEffects.Tone(event,gains[i]);
                tone.move(position);
                tone.mix(gains[i],pitch);
                mc.getSoundManager().play(tone);
            } else {
                tone.move(position);
                tone.mix(gains[i],pitch);
            }
        }

        void fade(Minecraft mc) {
            ignition.reset();
            for(int i=0;i<loops.length;i++) if(loops[i]!=null) layer(mc,i,loops[i].sound,0,doppler);
        }

        boolean quiet() {
            for(var loop:loops) if(loop!=null) return false;
            return true;
        }

        void stop(Minecraft mc) {for(var loop:loops) if(loop!=null) loop.cancel(mc);}
    }

    private RemoteJetAudio() {}
}
