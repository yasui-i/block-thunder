package net.block_thunder.client.audio;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.Mth;

/** Local pilot mix. Loops follow the listener even above the chunk streaming limit. */
public final class JetAudio {
    private final FlightEffects.Tone[] loops = new FlightEffects.Tone[4];
    private float spool = -1, burner, cabin = 1;
    private SimpleSoundInstance startup;
    private Aircraft previous;
    private final Ignition ignition = new Ignition();

    // Observe the raw lever, not the smoothed loop gain. A newly received
    // aircraft already at full power did not just light its burner.
    static final class Ignition {
        private boolean ready;
        void reset() { ready=false; }
        boolean enter(int percent) {
            boolean play=ready && percent>100;
            ready=percent<=100;
            return play;
        }
    }

    public void update(Minecraft mc, Aircraft plane) {
        var manager = mc.getSoundManager();
        if (plane.enginePower()==0) {clear(mc);return;}
        if (plane!=previous) {
            clear(mc);
            previous=plane;
        }
        if (ignition.enter(plane.throttlePercent())) {
            boolean inside=mc.options.getCameraType().isFirstPerson();
            FlightEffects.local(mc,BlockThunder.ignition(plane.airframe(),false,inside),
                (inside?.78f:1f)*plane.enginePower());
        }
        if (plane.airframe()==Airframe.F16C) {
            if (plane.parked()) clear(mc);
            else if (loops[0]!=null || plane.throttle()>0) {
                if (loops[0]==null && FlightEffects.canPlayLoops(mc)) {
                    startup=SimpleSoundInstance.forUI(BlockThunder.START.get(),1,.8f);
                    manager.play(startup);
                }
                layer(mc,0,BlockThunder.JET.get(),.8f*(.25f+.75f*plane.throttle()),1);
            }
            return;
        }
        // The J-16 layers start at running idle. Don't play the old
        // A-10 startup over it. Dry thrust spools more slowly than ignition.
        float power = Math.min(1,plane.throttle());
        if (spool<0) spool=power;
        spool=Mth.approach(spool,power,spool<power?.017f:.025f);
        float boost=Mth.clamp((plane.throttlePercent()-100)/10f,0,1);
        burner=Mth.approach(burner,boost,.16f);
        cabin=Mth.approach(cabin,mc.options.getCameraType().isFirstPerson()?.48f:1,.06f);
        float axis = spool<.52f ? spool/.52f : 1+(spool-.52f)/.48f;
        float engine=cabin*(plane.airframe()==Airframe.J10C?.82f:1);
        float dry=engine*Mth.sqrt(1-burner)*plane.enginePower();
        if(plane.airframe()==Airframe.F15EX){
            // Use the same three F110 samples as an outside listener, mixed
            // relative to the pilot and attenuated inside the cockpit.
            var frame=plane.airframe();
            layer(mc,0,BlockThunder.remoteEngine(frame,0),Mth.sqrt(1-spool)*dry,.93f+.23f*spool);
            layer(mc,1,BlockThunder.remoteEngine(frame,1),Mth.sqrt(spool)*dry,.8f+.2f*spool);
            layer(mc,2,BlockThunder.remoteEngine(frame,2),Mth.sqrt(burner)*engine*plane.enginePower(),1);
            return;
        }
        layer(mc,0,BlockThunder.IDLE.get(),weight(axis,0)*dry,1+.13f*spool);
        layer(mc,1,BlockThunder.MID.get(),weight(axis,1)*dry,.83f+.32f*spool);
        layer(mc,2,BlockThunder.DRY.get(),weight(axis,2)*dry,.87f+.13f*spool);
        layer(mc,3,BlockThunder.BURNER.get(),Mth.sqrt(burner)*engine*plane.enginePower(),1);
    }

    private static float weight(float axis, int index) {
        return Mth.sqrt(Math.max(0,1-Math.abs(axis-index)));
    }

    private void layer(Minecraft mc,int i,SoundEvent sound,float gain,float pitch) {
        if (loops[i]!=null && !mc.getSoundManager().isActive(loops[i])) {
            loops[i].cancel(mc);
            loops[i]=null;
        }
        if (gain<.001f || !FlightEffects.canPlayLoops(mc)) {
            if (loops[i]!=null) loops[i].cancel(mc);
            loops[i]=null;
        } else if (loops[i]==null) {
            loops[i]=new FlightEffects.Tone(sound,gain);
            loops[i].mix(gain,pitch);
            mc.getSoundManager().play(loops[i]);
        } else loops[i].mix(gain,pitch);
    }

    public void clear(Minecraft mc) {
        previous=null;
        ignition.reset();
        if (startup!=null) mc.getSoundManager().stop(startup);
        startup=null;
        for (int i=0;i<loops.length;i++) {
            if (loops[i]!=null) loops[i].cancel(mc);
            loops[i]=null;
        }
        spool=-1;
        burner=0;
        cabin=1;
    }
    private JetAudio() {}
    public static final JetAudio INSTANCE = new JetAudio();
}
