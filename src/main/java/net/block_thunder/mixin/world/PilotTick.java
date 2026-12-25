package net.block_thunder.mixin.world;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.world.FlightTerrainAccess;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class PilotTick {
    // PlayerList has saved the mounted pair before calling stopRiding on logout.
    // Detach normally, but don't place the disconnected pilot back into the
    // world. NeoForge's setPosRaw would request FULL terrain at the last seat.
    @Inject(method="stopRiding",at=@At("HEAD"),cancellable=true)
    private void block_thunder$leaveFlight(CallbackInfo ci) {
        ServerPlayer player=(ServerPlayer)(Object)this;
        if(player.getVehicle() instanceof Aircraft plane && plane.pilotLoggingOut()) {
            player.removeVehicle();
            ci.cancel();
        }
    }

    @WrapMethod(method={"tick","doTick"})
    private void block_thunder$passengerTick(Operation<Void> tick) {
        ServerPlayer player = (ServerPlayer)(Object)this;
        if (player.getVehicle() instanceof Aircraft craft && Aircraft.coasting(player)) {
            var terrain = (FlightTerrainAccess)player.level();
            Aircraft old = terrain.block_thunder$swapReader(craft);
            try { tick.call(); }
            finally { terrain.block_thunder$swapReader(old); }
        } else tick.call();
    }
}
