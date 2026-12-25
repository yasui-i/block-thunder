package net.block_thunder.mixin.render;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.client.view.Cockpit;

import net.minecraft.client.Camera;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class CockpitCamera {
    @Shadow protected abstract void setRotation(float yaw,float pitch,float roll);
    @Shadow protected abstract void setPosition(Vec3 position);

    // Anchor before the vanilla zoom collision check, using the same partial
    // tick and position as the local aircraft mesh, independent of rider lag.
    @Inject(method="setup", at=@At(value="INVOKE",target="Lnet/minecraft/client/Camera;setPosition(DDD)V",shift=At.Shift.AFTER))
    private void block_thunder$chase(BlockGetter level, Entity entity, boolean detached, boolean mirrored,
                                float partial, CallbackInfo ci) {
        if (detached && entity instanceof LocalPlayer && entity.getVehicle() instanceof Aircraft plane)
            setPosition(Cockpit.pivot(plane,partial,((Camera)(Object)this).getUpVector()));
    }

    // Vanilla writes the passenger's eye position after ComputeCameraAngles.
    @Inject(method = "setup", at = @At("TAIL"))
    private void block_thunder$seat(BlockGetter level, Entity entity, boolean detached, boolean mirrored,
                               float partial, CallbackInfo ci) {
        if (!(entity instanceof LocalPlayer)) return;
        var replay=net.block_thunder.client.FlightClient.replay(partial);
        if (replay!=null) {
            setRotation(replay.yaw(),replay.pitch(),0);
            setPosition(replay.position());
        } else if (!detached && entity.getVehicle() instanceof Aircraft plane) {
            setPosition(Cockpit.eye(plane, partial));
        }
    }
}
