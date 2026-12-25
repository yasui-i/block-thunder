package net.block_thunder.mixin.world;

import net.block_thunder.aircraft.Aircraft;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Entity.class)
abstract class FlightPosition {
    // NeoForge adds a synchronous destination getChunk at the very end of
    // setPosRaw, even for an unchanged passenger position above build height.
    @ModifyExpressionValue(method="setPosRaw", at=@At(value="INVOKE",
        target="Lnet/minecraft/world/entity/Entity;isAddedToLevel()Z"))
    private boolean block_thunder$skipDestinationLoad(boolean added) {
        Entity entity=(Entity)(Object)this;
        return added && !Aircraft.coasting(entity)
            && !(entity instanceof Aircraft plane && plane.aboveStreamingCeiling());
    }
}
