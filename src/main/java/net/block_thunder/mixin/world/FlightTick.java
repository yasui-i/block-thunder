package net.block_thunder.mixin.world;

import net.block_thunder.aircraft.Aircraft;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerLevel.class)
abstract class FlightTick {
    // Leave the usual entity tick event, passenger tick and /tick freeze in place.
    @ModifyExpressionValue(method="lambda$tick$2", at=@At(value="INVOKE",
        target="Lnet/minecraft/server/level/DistanceManager;inEntityTickingRange(J)Z"))
    private boolean block_thunder$keepFlying(boolean ticking, TickRateManager manager, ProfilerFiller profiler, Entity entity) {
        return ticking || entity instanceof Aircraft craft && (craft.isVehicle() || craft.isTrainingTarget() || craft.abandoned());
    }
}
