package net.block_thunder.client.audio;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;

import net.block_thunder.network.FlightNetwork.Burst;
import net.block_thunder.network.FlightNetwork.Effect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/** Each aircraft owns at most one sustained cannon voice. Packets update its position. */
public final class CannonAudio {
    private final Map<Integer, Voice> active = new HashMap<>();

    public void clear(Minecraft mc) {
        active.values().forEach(v -> v.cancel(mc));
        active.clear();
    }

    public void tick(Minecraft mc) {
        active.values().removeIf(voice -> {
            if (++voice.silentTicks <= 4) return false;
            // Despawning, death and leaving packet range may all suppress END.
            if (voice.isLooping()) voice.cancel(mc);
            return true;
        });
    }

    public void receive(Minecraft mc, Burst packet) {
        if(mc.player==null)return;
        if(AudioMix.propagation() && !(mc.player.getVehicle() instanceof Aircraft own && own.getId()==packet.source())
                && SoundPropagation.listener(mc).distanceToSqr(packet.pos())<112*112) {
            SoundPropagation.cannon(mc,packet.source(),packet.pos(),()->play(mc,packet));
        } else play(mc,packet);
    }

    private void play(Minecraft mc,Burst packet) {
        int id = packet.source();
        Voice current = active.get(id);
        var player = mc.player;
        boolean own = player != null && player.getVehicle() instanceof Aircraft a && a.getId() == id;
        if (!own && (player == null || SoundPropagation.listener(mc).distanceToSqr(packet.pos()) >= 112 * 112)) {
            if (current != null) active.remove(id).cancel(mc);
            return;
        }
        boolean cabin = own && mc.options.getCameraType().isFirstPerson();
        var manager = mc.getSoundManager();
        if (packet.kind() == Effect.END) {
            active.remove(id);
            // FIRST includes the entire single-shot decay. Only a sustained burst needs a tail.
            if (current != null && current.isLooping()) {
                current.cancel(mc);
                manager.play(new Voice((cabin ? BlockThunder.CABIN_END : BlockThunder.GUN_END).get(),
                    packet.pos(), own, cabin, false));
            }
            return;
        }

        boolean first = packet.kind() == Effect.FIRST;
        if (!first && current != null && current.isLooping() && current.cabin == cabin && current.own == own) {
            current.update(packet.pos());
            return;
        }
        if (current != null) current.cancel(mc);
        SoundEvent event = first
            ? (cabin ? BlockThunder.CABIN_START : BlockThunder.GUN_START).get()
            : (cabin ? BlockThunder.CABIN : BlockThunder.GUN).get();
        Voice next = new Voice(event, packet.pos(), own, cabin, !first);
        active.put(id, next);
        manager.play(next);
    }

    private static final class Voice extends AbstractTickableSoundInstance {
        final boolean own, cabin;
        int silentTicks;

        Voice(SoundEvent event, Vec3 pos, boolean own, boolean cabin, boolean repeat) {
            super(event, SoundSource.PLAYERS, RandomSource.create());
            this.own = own;
            this.cabin = cabin;
            looping = repeat;
            relative = own;
            attenuation = own ? Attenuation.NONE : Attenuation.LINEAR;
            volume = own ? (cabin ? .56f : .78f) : .84f;
            update(pos);
        }

        void update(Vec3 pos) {
            silentTicks = 0;
            if (!own) {
                x = pos.x;
                y = pos.y;
                z = pos.z;
            }
        }

        void cancel(Minecraft mc) {
            stop();
            mc.getSoundManager().stop(this);
        }

        @Override public void tick() {}
    }
}
