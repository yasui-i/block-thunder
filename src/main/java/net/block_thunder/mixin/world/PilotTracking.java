package net.block_thunder.mixin.world;

import net.block_thunder.aircraft.Aircraft;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets="net.minecraft.server.level.ChunkMap$TrackedEntity")
abstract class PilotTracking {
    @Shadow @Final Entity entity;

    // Empty terrain views must not unpair the vehicle. The rider may also
    // be waiting for the first chunk after slowing down or switching seats.
    @ModifyExpressionValue(method="updatePlayer", at=@At(value="INVOKE",
        target="Lnet/minecraft/server/level/ChunkMap;isChunkTracked(Lnet/minecraft/server/level/ServerPlayer;II)Z"))
    private boolean block_thunder$keepVehicle(boolean watched, ServerPlayer player) {
        return watched || entity instanceof Aircraft && player.getVehicle() == entity;
    }
}
