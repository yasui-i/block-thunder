package net.block_thunder.mixin.audio;

import net.block_thunder.client.audio.AudioMix;
import net.block_thunder.client.audio.SoundPropagation;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractSoundInstance.class)
abstract class FlightSoundGain {
    @ModifyArg(method="resolve",at=@At(value="INVOKE",
        target="Lnet/minecraft/client/sounds/SoundManager;getSoundEvent(Lnet/minecraft/resources/ResourceLocation;)Lnet/minecraft/client/sounds/WeighedSoundEvents;"),index=0)
    private ResourceLocation block_thunder$recording(ResourceLocation id) {
        return SoundPropagation.recording((SoundInstance)(Object)this,id);
    }

    @Inject(method="getVolume",at=@At("RETURN"),cancellable=true)
    private void block_thunder$gain(CallbackInfoReturnable<Float> cir) {
        SoundInstance sound=(SoundInstance)(Object)this;
        cir.setReturnValue(cir.getReturnValueF()*AudioMix.gain(sound.getLocation(),sound.getSource()));
    }
}
