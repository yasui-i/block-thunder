package net.block_thunder.mixin.render;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.client.FlightClient;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderDispatcher.class)
abstract class PilotDispatcher {
    // The vanilla debug pass already translates to the interpolated entity
    // origin. Draw the same surviving regions used by SBW's OBB adapter.
    @Inject(method="renderHitbox",at=@At("TAIL"))
    private static void block_thunder$parts(PoseStack pose,VertexConsumer lines,Entity entity,float partial,
                                       float red,float green,float blue,CallbackInfo ci) {
        if(!(entity instanceof Aircraft plane))return;
        var view=plane.attitude(partial);
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(-view.yaw()));
        pose.mulPose(Axis.XP.rotationDegrees(view.pitch()));
        pose.mulPose(Axis.ZP.rotationDegrees(view.bank()));
        pose.mulPose(Axis.YP.rotationDegrees(180));
        pose.scale(Aircraft.SCALE,Aircraft.SCALE,Aircraft.SCALE);
        for(var zone:AirframeDamage.zones(plane)) if(AirframeDamage.present(plane,zone))
            LevelRenderer.renderLineBox(pose,lines,zone.bounds(),0,1,0,1);
        pose.popPose();
    }

    // YSM can replace EntityRenderer.render before RenderPlayerEvent.Pre fires.
    // Suppress the vanilla passenger anchor upstream, but allow the real seat pass.
    @Inject(method="render",at=@At("HEAD"),cancellable=true)
    private void block_thunder$passenger(Entity entity,double x,double y,double z,float yaw,float pt,
                                    PoseStack pose,MultiBufferSource buffers,int light,CallbackInfo ci) {
        if(entity instanceof Player && !FlightClient.seatPass(entity)
                && (FlightClient.ejectionView(entity) || entity.getVehicle() instanceof Aircraft))
            ci.cancel();
    }
}
