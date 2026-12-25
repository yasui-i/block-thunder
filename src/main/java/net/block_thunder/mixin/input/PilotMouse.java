package net.block_thunder.mixin.input;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.client.view.Cockpit;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class PilotMouse {
    // MouseHandler has already applied sensitivity, smoothing and invert-Y.
    @Inject(method="turn", at=@At("HEAD"), cancellable=true)
    private void block_thunder$pointer(double dx, double dy, CallbackInfo ci) {
        if ((Object)this instanceof LocalPlayer player && player.getVehicle() instanceof Aircraft plane
                && Minecraft.getInstance().player==player && Cockpit.drag(plane,player,dx,dy)) ci.cancel();
    }
}
