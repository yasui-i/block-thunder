package net.block_thunder.mixin.compat;

import net.block_thunder.aircraft.Aircraft;
import net.minecraft.client.Minecraft;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** LOD Server Support can request new terrain independently of vanilla tracking.
 * Its own backpressure path withdraws outstanding requests once, keeps draining
 * replies and resumes the scanner at the current position. Cached LODs stay visible. */
@Pseudo
@Mixin(targets="dev.vox.lss.networking.client.LodRequestManager",remap=false)
abstract class PilotLodRequests {
    @ModifyReturnValue(method="haltedByBackpressure(IJI)Z",at=@At("RETURN"),require=0)
    private boolean block_thunder$pauseLodRequests(boolean halted) {
        var player=Minecraft.getInstance().player;
        return halted || player!=null && player.getVehicle() instanceof Aircraft plane
            && plane.getFirstPassenger()==player && plane.streamingPaused();
    }
}
