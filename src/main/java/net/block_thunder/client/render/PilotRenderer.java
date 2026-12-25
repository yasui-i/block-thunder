package net.block_thunder.client.render;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.client.view.Cockpit;

import com.mojang.blaze3d.vertex.PoseStack;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.world.entity.player.PlayerModelPart;

/** Use the seat transform exactly once, including for model replacement mods. */
public final class PilotRenderer {
    static final boolean YSM=net.neoforged.fml.ModList.get().isLoaded("yes_steve_model");
    private static AbstractClientPlayer seated;
    private static boolean cockpit;
    static boolean headHandled;

    public static boolean cockpitPass() { return cockpit; }
    public static boolean hidePilotHead() { return headHandled=cockpit; }
    public static boolean seatPass(net.minecraft.world.entity.Entity rider) { return seated==rider; }
    private static PlayerModel<AbstractClientPlayer> wide, slim;

    private static final ResourceLocation FOX=ResourceLocation.fromNamespaceAndPath(
        "yes_steve_model","builtin/wine_fox/01_taisho_maid/");
    private static final ResourceLocation SKIN=FOX.withSuffix("textures/skin.png");
    private static BedrockMesh companion;

    static void reload(ResourceManager manager) {
        wide=slim=null;
        companion=null;
        if(YSM) {
            try(var model=manager.openAsReader(FOX.withSuffix("models/main.json"));
                var animations=manager.openAsReader(FOX.withSuffix("animations/main.animation.json"))) {
                if(manager.getResource(SKIN).isEmpty())throw new IOException("Missing companion texture");
                companion=BedrockMesh.seatedFox(JsonParser.parseReader(model).getAsJsonObject(),
                    JsonParser.parseReader(animations).getAsJsonObject());
            } catch(IOException | RuntimeException error) {
                LogUtils.getLogger().warn("Using vanilla rear seat skin because the YSM companion is unavailable",error);
            }
        }
        LogUtils.getLogger().info("Block Thunder rear seat model {}",companion==null?"vanilla":"wine_fox/01_taisho_maid");
    }

    private static PlayerModel<AbstractClientPlayer> model(PlayerSkin.Model kind) {
        var models = Minecraft.getInstance().getEntityModels();
        if (kind == PlayerSkin.Model.SLIM) {
            if (slim == null) slim = new PlayerModel<>(models.bakeLayer(ModelLayers.PLAYER_SLIM),true);
            return slim;
        }
        if (wide == null) wide = new PlayerModel<>(models.bakeLayer(ModelLayers.PLAYER),false);
        return wide;
    }

    static void draw(Aircraft craft, PoseStack pose, MultiBufferSource buffers, int light, boolean inside) {
        if (craft == null || !(craft.getFirstPassenger() instanceof AbstractClientPlayer player)
            || player.isInvisible() || player.isSpectator()) return;
        pose.pushPose();
        float scale=1/Aircraft.SCALE;
        boolean eagle=craft.airframe()==net.block_thunder.aircraft.Airframe.F15EX;
        if(craft.airframe().tandem() || eagle) {
            pose.pushPose();
            // SeatsPos2 is an eye reference at y=61. Allow for the sloped glass
            // (y=65.2 on centre, 62.3 near the side) and the fox's tall ears.
            if(eagle)pose.translate(0,(companion!=null?48.6f:50.3f)/16,-50.8f/16);
            else pose.translate(0,(companion!=null?56.3f:58.3f)/16,-66.8f/16);
            pose.scale(scale,scale,scale);
            if(companion!=null) {
                pose.scale(.70f,.70f,.70f);
                pose.translate(0,-33.7f/16,0);
                companion.draw(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(SKIN)),light,null,0,ignored->false);
            } else {
                pose.translate(0,-1.6,0);
                vanilla(player,pose,buffers,light,false,true);
            }
            pose.popPose();
        }
        // Keep the eye at the canopy reference while only the aircraft grows.
        var eye=Cockpit.seat(craft);
        pose.translate(eye.x,eye.y,eye.z);
        pose.scale(scale,scale,scale);
        pose.translate(0,-1.6,0);
        if(!dispatch(player,pose,buffers,light,inside))vanilla(player,pose,buffers,light,inside,false);
        pose.popPose();
    }

    private static boolean dispatch(AbstractClientPlayer player,PoseStack pose,MultiBufferSource buffers,
                                    int light,boolean inside) {
        if(YSM && seated==null) {
            pose.pushPose();
            var mc=Minecraft.getInstance();
            float pt=mc.gameRenderer.getMainCamera().getPartialTickTime();
            float yaw=net.minecraft.util.Mth.rotLerp(pt,player.yBodyRotO,player.yBodyRot);
            pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(yaw-180));
            seated=player;
            cockpit=inside;
            headHandled=false;
            try {
                MultiBufferSource rider=inside?new CockpitBody(buffers,pose.last().pose()):buffers;
                mc.getEntityRenderDispatcher().render(player,0,0,0,yaw,pt,pose,rider,light);
            } finally {
                cockpit=headHandled=false;
                seated=null;
                pose.popPose();
            }
            return true;
        }
        return false;
    }

    private static void vanilla(AbstractClientPlayer player,PoseStack pose,MultiBufferSource buffers,
                                int light,boolean inside,boolean rear) {
        vanilla(player,pose,buffers,light,inside,rear,0);
    }

    public static void escaped(int id,PoseStack pose,MultiBufferSource buffers,boolean rear,float spread) {
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null)return;
        var pilot=mc.level.getEntity(id) instanceof AbstractClientPlayer a?a:null;
        pose.pushPose();
        if(rear && companion!=null) {
            pose.scale(.70f,.70f,.70f);
            pose.translate(0,-33.7f/16,0);
            companion.draw(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(SKIN)),0xf000f0,null,0,ignored->false);
        } else {
            pose.translate(0,-1.6,0);
            if(rear || pilot==null || !dispatch(pilot,pose,buffers,0xf000f0,false))
                vanilla(pilot==null?mc.player:pilot,pose,buffers,0xf000f0,false,rear || pilot==null,spread);
        }
        pose.popPose();
    }

    private static void vanilla(AbstractClientPlayer player,PoseStack pose,MultiBufferSource buffers,
                                int light,boolean inside,boolean rear,float spread) {
        var skin = player.getSkin();
        var body = model(rear?PlayerSkin.Model.WIDE:skin.model());
        body.young = false;
        body.riding = spread<.5f;
        body.setupAnim(player,0,0,0,0,0);
        body.head.visible = !inside;
        body.hat.visible = !inside && (rear || player.isModelPartShown(PlayerModelPart.HAT));
        body.leftSleeve.visible = rear || player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE);
        body.rightSleeve.visible = rear || player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE);
        body.leftPants.visible = rear || player.isModelPartShown(PlayerModelPart.LEFT_PANTS_LEG);
        body.rightPants.visible = rear || player.isModelPartShown(PlayerModelPart.RIGHT_PANTS_LEG);
        body.jacket.visible = rear || player.isModelPartShown(PlayerModelPart.JACKET);
        body.leftArm.setRotation(-1.05f-1.6f*spread,.30f,spread*.34f);
        body.rightArm.setRotation(-1.05f-1.6f*spread,-.30f,-spread*.34f);
        body.leftSleeve.copyFrom(body.leftArm);
        body.rightSleeve.copyFrom(body.rightArm);
        pose.scale(-.9375f,-.9375f,.9375f);
        pose.translate(0,-1.501,0);
        body.renderToBuffer(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(rear?DefaultPlayerSkin.getDefaultTexture():skin.texture())),
            light,OverlayTexture.NO_OVERLAY,-1);
    }

    private PilotRenderer() {}
}
