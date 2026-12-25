package net.block_thunder.client.audio;

import net.block_thunder.aircraft.Aircraft;

import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.Music;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.neoforge.client.event.SelectMusicEvent;

/** Uses vanilla's music channel for the flight soundtrack. */
public final class FlightMusic {
    private static final ResourceLocation FLIGHT_ID = ResourceLocation.fromNamespaceAndPath("block_thunder_soundtrack", "flight");
    private static final Music FLIGHT = new Music(Holder.direct(SoundEvent.createVariableRangeEvent(FLIGHT_ID)),0,0,true);

    public static void select(Minecraft mc, SelectMusicEvent event) {
        var songs=mc.getSoundManager().getSoundEvent(FLIGHT_ID);
        if(mc.player!=null && mc.player.getVehicle() instanceof Aircraft && songs!=null && songs.getWeight()>0
                && mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MUSIC)>0) {
            event.setMusic(FLIGHT);
        } else {
            mc.getMusicManager().stopPlaying(FLIGHT);
        }
    }

    private FlightMusic() {}
}
