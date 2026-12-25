package net.block_thunder.client.audio;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.FlightModel;
import net.block_thunder.client.hud.FlightMessages;
import net.block_thunder.network.FlightNetwork;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;

public final class FlightEffects {
    private static Tone seeker, buffet, airbrakeMotor;
    private static int airbrakeEnd=-1, motorReady;
    private static int airborne, lastSeeker = 2;
    private static boolean criticalSpeed;

    public static void clear(Minecraft mc) {
        if (seeker != null) seeker.cancel(mc);
        if (buffet != null) buffet.cancel(mc);
        seeker = buffet = null;
        stopAirbrakeMotor(mc);
        airbrakeEnd=-1;
        motorReady=0;
        airborne = 0;
        criticalSpeed=false;
        lastSeeker = 2;
        FlightNetwork.ClientInbox.events.removeIf(event->event.cue()!=FlightNetwork.Cue.DESTROYED);
        FlightMessages.changeSeat();
    }

    public static void local(Minecraft mc, SoundEvent sound,float volume) {
        mc.getSoundManager().play(new SimpleSoundInstance(sound.getLocation(),SoundSource.PLAYERS,volume,
            1,RandomSource.create(),false,0,SoundInstance.Attenuation.NONE,0,0,0,true));
    }

    public static void tickFeedback(Minecraft mc, Aircraft craft, VoiceWarnings voice) {
        FlightMessages.tick(mc);
        while (!FlightNetwork.ClientInbox.events.isEmpty()) {
            var event = FlightNetwork.ClientInbox.events.removeFirst();
            // Kill credit belongs to the player, even across a seat change in this tick.
            if (event.cue()==FlightNetwork.Cue.DESTROYED) {
                FlightMessages.receive(craft,event);
                continue;
            }
            if (craft==null || craft.wrecked() || event.aircraftId()!=craft.getId()) continue;
            switch (event.cue()) {
                case RADAR_SEEKER_ON -> voice.seekerOn(mc);
                case BRAKE_OPEN, BRAKE_CLOSED -> {
                    boolean opening=event.cue()==FlightNetwork.Cue.BRAKE_OPEN;
                    stopAirbrakeMotor(mc);
                    local(mc,BlockThunder.AIRBRAKE_START.get(),.48f);
                    airbrakeEnd=opening?Aircraft.BRAKE_STEPS:0;
                    // The initial actuator transient lasts 14 ticks.
                    motorReady=craft.tickCount+14;
                    voice.airbrake(opening,craft.tickCount);
                }
                default -> {}
            }
            if (event.cue() == FlightNetwork.Cue.DISPENSE) {
                boolean cabin=mc.options.getCameraType().isFirstPerson();
                var sound=switch (event.slot()) {
                    case FlightNetwork.CHAFF -> cabin ? BlockThunder.CHAFF_INSIDE : BlockThunder.CHAFF_OUTSIDE;
                    case FlightNetwork.FLARE | FlightNetwork.CHAFF -> cabin ? BlockThunder.FLARE_INSIDE : BlockThunder.MIXED_OUTSIDE;
                    default -> cabin ? BlockThunder.FLARE_INSIDE : BlockThunder.FLARE_OUTSIDE;
                };
                local(mc,sound.get(),cabin?.52f:.64f);
                continue;
            }
            if (event.cue() != FlightNetwork.Cue.IGNITION) {
                FlightMessages.receive(craft,event);
                continue;
            }
            boolean inside = mc.options.getCameraType() == CameraType.FIRST_PERSON;
            var sound = inside ? BlockThunder.INTERIOR.get() : BlockThunder.RELEASE.get();
            // The pilot moves many blocks per tick. A stationary emitter would cut off the launch tail.
            local(mc,sound,inside ? .75f : .95f);
        }
    }

    public static void tick(Minecraft mc, Aircraft craft, FlightNetwork.Status state) {
        var manager = mc.getSoundManager();
        tickAirbrake(mc,craft);
        int mode = state==null || !state.armed() ? 2 : state.tick()-state.armedAt()<10 ? 0
            : state.progress()==100 ? 3 : 1;
        if (mode != lastSeeker) {
            FlightMessages.seeker(mode);
            lastSeeker = mode;
        }
        boolean enabled = craft.infrared() && (mode == 1 || mode == 3) && !craft.grounded();
        boolean track = enabled && state.progress() >= 100 &&
            state.contacts().stream().anyMatch(b -> b.selected() && (b.flags() & FlightNetwork.Blip.IR) != 0);
        SoundEvent wanted = !enabled ? null : track ? BlockThunder.TRACK_TONE.get() : BlockThunder.SEEK.get();
        if (seeker != null && (seeker.sound != wanted || !manager.isActive(seeker))) {
            seeker.cancel(mc);
            seeker = null;
        }
        if (seeker == null && wanted != null && canPlayLoops(mc)) {
            // Both recordings retain the measured search-to-lock gain ratio.
            seeker = new Tone(wanted, .125f);
            manager.play(seeker);
        }

        airborne = craft.grounded() ? 0 : Math.min(10,airborne+1);
        float load = seatLoad(craft);
        criticalSpeed=airborne>=6 && !craft.grounded()
            && FlightModel.criticalSpeed(craft.airframe(),craft.indicatedSpeed(),criticalSpeed);
        float buffetG=Math.max(load,-load*1.45f);
        float intensity = Mth.clamp((buffetG-3.2f)/2,0,1);
        if (buffet!=null && !manager.isActive(buffet)) {buffet.cancel(mc);buffet=null;}
        if (intensity > 0 && buffet == null && canPlayLoops(mc)) {
            buffet = new Tone(BlockThunder.OVERLOAD.get(),.02f);
            manager.play(buffet);
        }
        if (buffet != null) {
            buffet.level(intensity * .14f);
            if (intensity == 0 && buffet.quiet()) {
                buffet.cancel(mc);
                buffet = null;
            }
        }
    }

    private static void stopAirbrakeMotor(Minecraft mc) {
        if(airbrakeMotor!=null) airbrakeMotor.cancel(mc);
        airbrakeMotor=null;
    }

    private static void tickAirbrake(Minecraft mc,Aircraft craft) {
        if(airbrakeEnd<0) return;
        if(craft.brakeStep()==airbrakeEnd && craft.tickCount>=motorReady-9) {
            stopAirbrakeMotor(mc);
            local(mc,BlockThunder.AIRBRAKE_END.get(),.43f);
            airbrakeEnd=-1;
        } else if((airbrakeMotor==null || !mc.getSoundManager().isActive(airbrakeMotor))
                && craft.tickCount>=motorReady && canPlayLoops(mc)) {
            stopAirbrakeMotor(mc);
            airbrakeMotor=new Tone(BlockThunder.AIRBRAKE_MOVE.get(),.35f);
            mc.getSoundManager().play(airbrakeMotor);
        }
    }

    public static boolean canPlayLoops(Minecraft mc) {
        return mc.options.getSoundSourceVolume(SoundSource.MASTER)>0 && mc.options.getSoundSourceVolume(SoundSource.PLAYERS)>0;
    }

    public static boolean criticalSpeed() {return criticalSpeed;}
    public static float seatLoad(Aircraft craft) { return airborne < 6 ? 1f : craft.seatLoad(); }

    public static final class Tone extends AbstractTickableSoundInstance {
        public final SoundEvent sound;
        public Tone(SoundEvent sound, float gain) {
            super(sound,SoundSource.PLAYERS,RandomSource.create());
            this.sound = sound;
            volume = gain;
            looping = true;
            relative = true;
            attenuation = Attenuation.NONE;
        }
        void move(net.minecraft.world.phys.Vec3 pos) {
            relative=false;
            x=pos.x;y=pos.y;z=pos.z;
        }
        @Override public boolean canStartSilent() {return true;}
        public void cancel(Minecraft mc) {
            stop();
            mc.getSoundManager().stop(this);
        }
        void level(float gain) { volume = Mth.approach(volume,gain,.02f); }
        void mix(float gain,float rate) { volume=gain; pitch=rate; }
        boolean quiet() { return volume == 0; }
        @Override public void tick() {}
    }
    private FlightEffects() {}
}
