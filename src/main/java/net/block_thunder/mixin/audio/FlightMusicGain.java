package net.block_thunder.mixin.audio;

import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.MusicManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(MusicManager.class)
abstract class FlightMusicGain {
    @Redirect(method="startPlaying",at=@At(value="INVOKE",
        target="Lnet/minecraft/client/resources/sounds/SimpleSoundInstance;forMusic(Lnet/minecraft/sounds/SoundEvent;)Lnet/minecraft/client/resources/sounds/SimpleSoundInstance;"))
    private SimpleSoundInstance block_thunder$music(SoundEvent event) {
        return new SimpleSoundInstance(event.getLocation(),SoundSource.MUSIC,1,1,SoundInstance.createUnseededRandom(),
            false,0,SoundInstance.Attenuation.NONE,0,0,0,true) {
            @Override public boolean canStartSilent() { return true; }
        };
    }
}
