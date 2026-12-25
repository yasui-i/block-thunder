package net.block_thunder.mixin.input;

import net.block_thunder.client.FlightClient;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyMapping.class)
abstract class PilotKeys {
    // Grabbing the mouse on return from a screen would otherwise reactivate
    // every matching vanilla and mod key still held on the physical keyboard.
    @Inject(method="setAll", at=@At("HEAD"), cancellable=true)
    private static void block_thunder$resume(CallbackInfo ci) {
        if (FlightClient.piloting(Minecraft.getInstance())) {
            KeyMapping.releaseAll();
            ci.cancel();
        }
    }
}
