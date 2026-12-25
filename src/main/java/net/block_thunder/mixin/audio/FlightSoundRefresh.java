package net.block_thunder.mixin.audio;

import net.block_thunder.client.audio.AudioMix;
import net.block_thunder.client.audio.SoundPropagation;

import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SoundEngine.class)
abstract class FlightSoundRefresh {
    @Shadow @Final private Map<SoundInstance,ChannelAccess.ChannelHandle> instanceToChannel;
    @Shadow protected abstract float calculateVolume(SoundInstance instance);
    @Unique private boolean block_thunder$worldMusic;

    @Inject(method="play",at=@At("HEAD"),cancellable=true)
    private void block_thunder$propagate(SoundInstance sound,CallbackInfo ci) {
        if(SoundPropagation.defer(sound))ci.cancel();
    }

    // This also runs while an integrated server is paused in the options screen.
    @Inject(method="tick",at=@At("HEAD"))
    private void block_thunder$refresh(boolean paused,CallbackInfo ci) {
        boolean world=Minecraft.getInstance().level!=null;
        boolean changed=AudioMix.refresh();
        if (!changed && world==block_thunder$worldMusic) return;
        block_thunder$worldMusic=world;
        instanceToChannel.forEach((instance,handle)->{
            if (!AudioMix.applies(instance.getLocation(),instance.getSource())) return;
            float volume=calculateVolume(instance);
            handle.execute(channel->channel.setVolume(volume));
        });
    }
}
