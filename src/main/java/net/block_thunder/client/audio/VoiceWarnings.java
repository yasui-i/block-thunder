package net.block_thunder.client.audio;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.audio.CockpitVoice;
import net.block_thunder.config.RadarStyle;

import net.block_thunder.network.FlightNetwork.Source;
import net.block_thunder.network.FlightNetwork.Status;
import net.block_thunder.network.FlightNetwork.Warning;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static net.block_thunder.audio.CockpitVoice.*;

/** Safety warnings share one channel. Seeker confirmation plays independently. */
public final class VoiceWarnings {
    private static final int SAM_GAP_TICKS=20;
    private static final float LEVEL_ELEVATION=5;
    private SoundInstance playing, seekerConfirmation;
    private int busy, priority, loadTicks, loadRecovery, airbrakeUntil=-1;
    private int clock, samLastSeen=-SAM_GAP_TICKS;
    private boolean samAnnounced;
    private Language language=Language.CN;
    // A missed sweep, a mode switch or a paused client is not a new emitter.
    private final HashSet<UUID> knownAircraft=new HashSet<>();
    private final ArrayDeque<CockpitVoice> followUp=new ArrayDeque<>(2);
    private boolean loadAnnounced, pullUpAnnounced, gearAnnounced, stallAnnounced;
    private int damageAnnounced;

    public void clear(Minecraft mc) {
        silence(mc);
        knownAircraft.clear();
        loadTicks=loadRecovery=damageAnnounced=0;
        clock=0;
        samLastSeen=-SAM_GAP_TICKS;
        samAnnounced=false;
        loadAnnounced=pullUpAnnounced=gearAnnounced=stallAnnounced=false;
    }

    public void silence(Minecraft mc) {
        if (playing!=null) mc.getSoundManager().stop(playing);
        if (seekerConfirmation!=null) mc.getSoundManager().stop(seekerConfirmation);
        playing=seekerConfirmation=null;
        busy=priority=0;
        followUp.clear();
        airbrakeUntil=-1;
    }

    void airbrake(boolean opening,int tick) {
        airbrakeUntil=opening?tick+30:-1;
    }

    private Warning newScan(List<Warning> threats) {
        Warning nearest=null;
        for (Warning w:threats) {
            if (w.friendly() || w.type()!=Source.RFL && w.type()!=Source.LOCK) continue;
            // Consume the whole group at first contact. Never queue a series
            // of stale bearings or announce a hard lock as it returns to search.
            if (knownAircraft.add(w.id()) && w.type()==Source.RFL
                    && (nearest==null || w.distance()<nearest.distance())) nearest=w;
        }
        return nearest;
    }

    public void tick(Minecraft mc,List<Warning> threats,float load,Aircraft craft,Status status) {
        if (!RadarStyle.voiceWarnings()) {
            silence(mc);
            return;
        }
        var next=Language.of(craft==null?null:craft.airframe());
        if(language!=next) {
            if(playing!=null || seekerConfirmation!=null) silence(mc);
            language=next;
        }
        if (busy>0 && --busy==0) {
            playing=null;
            if (followUp.isEmpty()) priority=0;
        }
        clock++;
        Warning scan=newScan(threats);
        Warning sam=null;
        for (Warning w:threats) {
            if (w.friendly() || !w.type().airDefense()) continue;
            // Prefer the site for the spoken bearing. The launch tone is independent.
            if (sam==null || sam.incoming() && !w.incoming()
                    || sam.incoming()==w.incoming() && w.distance()<sam.distance()) sam=w;
        }
        if (clock-samLastSeen>SAM_GAP_TICKS) samAnnounced=false;
        if (sam!=null) samLastSeen=clock;
        if (load>=8) loadTicks=Math.min(40,loadTicks+1);
        else if (load<7.5f) loadTicks=0;
        loadRecovery=load<7.5f?Math.min(20,loadRecovery+1):0;
        if (loadRecovery==20) loadAnnounced=false;

        int height=craft==null?-1:craft.clearance();
        double descent=status==null?0:-status.velocity().y;
        boolean terrain=craft!=null && !craft.grounded() && height>=0 && height<70
            && descent>.7 && height<descent*35 && craft.speed()>craft.airframe().takeoffSpeed;
        boolean gearOverspeed=craft!=null && craft.gearRisk(gearAnnounced?720:760);
        boolean stall=craft!=null && FlightEffects.criticalSpeed();
        if (!terrain) pullUpAnnounced=false;
        if (!gearOverspeed) gearAnnounced=false;
        if (!stall) stallAnnounced=false;

        if (sam!=null && !samAnnounced && priority<6) {
            samAnnounced=true;
            threat(mc,sam,ATTACK_SAM,6);
        } else if (scan!=null && priority<5) {
            threat(mc,scan,ATTACK_AIR,5);
        } else if (terrain && !pullUpAnnounced && priority<4) {
            pullUpAnnounced=true;
            say(mc,PULL_UP,4);
        } else if (craft!=null && priority<3 && speakEngine(mc,craft)) {
            // A new engine failure has priority over handling reminders.
        } else if (busy==0) {
            if (!followUp.isEmpty()) {
                say(mc,followUp.removeFirst(),priority);
            } else if (load>=8 && loadTicks==40 && !loadAnnounced) {
                loadAnnounced=true;
                say(mc,OVER_G,1);
            } else if (gearOverspeed && !gearAnnounced) {
                gearAnnounced=true;
                say(mc,CHECK_GEAR,1);
            } else if (stall && !stallAnnounced) {
                stallAnnounced=true;
                say(mc,CRITICAL_SPEED,1);
            } else if (craft!=null && craft.tickCount<=airbrakeUntil) {
                airbrakeUntil=-1;
                say(mc,AIRBRAKE,1);
            }
        }
    }

    private boolean speakEngine(Minecraft mc,Aircraft craft) {
        int failed=craft.damageMask()&(AirframeDamage.MOTOR_L|AirframeDamage.MOTOR_R);
        int newlyFailed=failed&~damageAnnounced;
        damageAnnounced&=failed;
        if (newlyFailed==0) return false;
        damageAnnounced|=failed;
        var line=!craft.airframe().twinEngine() || craft.enginePower()==0 ? ENGINE_FAILURE
            : newlyFailed==AirframeDamage.MOTOR_L ? LEFT_ENGINE_FAILURE : RIGHT_ENGINE_FAILURE;
        say(mc,line,3);
        return true;
    }

    private void threat(Minecraft mc,Warning warning,CockpitVoice line,int rank) {
        followUp.clear();
        followUp.addLast(switch (Math.floorMod(Math.round(warning.bearing()/90),4)) {
            case 1 -> RIGHT;
            case 2 -> BEHIND;
            case 3 -> LEFT;
            default -> AHEAD;
        });
        if (line==ATTACK_AIR) {
            if (warning.elevation()>=LEVEL_ELEVATION) followUp.addLast(HIGH);
            if (warning.elevation()<=-LEVEL_ELEVATION) followUp.addLast(LOW);
        }
        say(mc,line,rank);
    }

    // Acknowledgement of the pilot's own command. Never cancel a safety warning.
    void seekerOn(Minecraft mc) {
        if (!RadarStyle.voiceWarnings()) return;
        if (seekerConfirmation!=null) mc.getSoundManager().stop(seekerConfirmation);
        seekerConfirmation=recording(LOCK,Language.of(mc.player!=null && mc.player.getVehicle() instanceof Aircraft jet ? jet.airframe():null));
        mc.getSoundManager().play(seekerConfirmation);
    }

    private static SoundInstance recording(CockpitVoice voice,Language language) {
        var sound=BlockThunder.cockpitVoice(voice,language);
        return new SimpleSoundInstance(sound.getLocation(),SoundSource.PLAYERS,.85f,1f,
            RandomSource.create(),false,0,SoundInstance.Attenuation.NONE,0,0,0,true);
    }

    private void say(Minecraft mc,CockpitVoice voice,int rank) {
        if (playing!=null) mc.getSoundManager().stop(playing);
        playing=recording(voice,language);
        busy=voice.duration(language);
        priority=rank;
        mc.getSoundManager().play(playing);
    }
}
