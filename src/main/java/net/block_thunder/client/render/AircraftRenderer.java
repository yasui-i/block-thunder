package net.block_thunder.client.render;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.client.effects.PlumePass;
import net.block_thunder.client.effects.Plumes;
import net.block_thunder.client.effects.TrailClouds;
import net.block_thunder.client.replay.CombatVisuals;
import net.block_thunder.client.view.Cockpit;
import net.block_thunder.client.view.FlightView;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

public final class AircraftRenderer extends EntityRenderer<Aircraft> {
    // Only skip the fallback when the entity was actually drawn this frame.
    // Vanilla can skip an uncompiled section even if shouldRender returns true.
    private static final java.util.Set<java.util.UUID> drawn=new java.util.HashSet<>();
    private static final it.unimi.dsi.fastutil.ints.IntSet drawnIds=new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    private static boolean worldPass;

    public static void beginFrame() {
        drawn.clear();
        drawnIds.clear();
        worldPass=true;
    }
    public static void endFrame(){worldPass=false;}

    public static boolean drawn(Aircraft craft){
        return drawnIds.contains(craft.getId()) || drawn.contains(craft.getUUID());
    }
    // Unloaded hangar entries have no runtime ID. Optical contacts may have no UUID.
    public static boolean claim(int id, java.util.UUID uuid) {
        if(id!=0 && drawnIds.contains(id) || uuid!=null && drawn.contains(uuid))return false;
        if(id!=0)drawnIds.add(id);
        if(uuid!=null)drawn.add(uuid);
        return true;
    }

    // LevelRenderer interpolates from xOld. The simulation origin xo may
    // differ for one tick when a remote aircraft enters entity tracking.
    public static Vec3 renderPosition(Aircraft craft,float partial) {
        return new Vec3(craft.xOld,craft.yOld,craft.zOld).lerp(craft.position(),partial);
    }

    private static boolean proxy(Aircraft craft) {
        return worldPass && (craft.isRemoved() || craft.level().getEntity(craft.getId())!=craft);
    }

    private static Map<String, BedrockMesh> meshes = Map.of();

    public AircraftRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 1.6f*Aircraft.SCALE;
    }

    public static void reload(ResourceManager manager) {
        var next = new HashMap<String, BedrockMesh>();
        var models = new java.util.ArrayList<>(FlightView.storeModels());
        for (var frame : Airframe.values()) models.add(frame.id);
        for (String id : models) {
            try {
                next.put(id, BedrockMesh.load(manager, id));
            } catch (IOException | RuntimeException error) {
                LogUtils.getLogger().error("Unable to load Block Thunder model {}", id, error);
            }
        }
        meshes = Map.copyOf(next);
        PilotRenderer.reload(manager);
    }

    @Override
    public ResourceLocation getTextureLocation(Aircraft aircraft) {
        return texture(paint(aircraft.airframe().id));
    }

    static String paint(String id) {
        return switch(id) {
            case "j10c","j15t","j16" -> id+"_paint";
            default -> id;
        };
    }

    private static ResourceLocation texture(String id) {
        return BlockThunder.id("textures/jet/" + id + ".png");
    }

    // Above the build ceiling the sky is unobstructed. In loaded columns
    // Minecraft's packed light lookup wraps at Y=2048. Use sky level 15,
    // block level 0 so the time-of-day lightmap and shaders still apply.
    public static int flightLight(Aircraft craft) {
        var level=craft.level();
        if (craft.getY()>=level.getMaxBuildHeight()
            || level.getChunkSource().getChunkNow(craft.getBlockX()>>4,craft.getBlockZ()>>4)==null)
            return skyLight(level);
        return net.minecraft.client.renderer.LevelRenderer.getLightColor(level,craft.blockPosition());
    }

    public static int skyLight(net.minecraft.world.level.Level level) {
        return net.minecraft.client.renderer.LightTexture.pack(0,level.dimensionType().hasSkyLight()?15:0);
    }

    @Override
    public boolean shouldRender(Aircraft craft, Frustum frustum, double x, double y, double z) {
        return !proxy(craft) && craft.shouldRender(x, y, z) && frustum.isVisible(craft.getBoundingBox().inflate(12*Aircraft.SCALE));
    }

    @Override
    public void render(Aircraft craft, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        Minecraft mc = Minecraft.getInstance();
        // A range extender may submit a detached copy with a fresh UUID. Our
        // scenery feed already covers that aircraft outside entity tracking.
        if (craft.wrecked() || proxy(craft)) return;
        if (mc.player != null && mc.player.getVehicle() == craft && mc.getCameraEntity() == mc.player) return;
        var view=CombatVisuals.follow();
        if (view!=null && view.showPilot(view.age(partial)) && view.jet.report().source()==craft.getId()
                && !PlumePass.shadow()) return;

        if (craft.level().dimensionType().hasSkyLight() && craft.getY()>=craft.level().getMaxBuildHeight())
            light=flightLight(craft);
        var camera = mc.gameRenderer.getMainCamera();
        boolean shadow=PlumePass.shadow();
        if(worldPass && !shadow && !claim(craft.getId(),craft.getUUID()))return;
        Vec3 relative=renderPosition(craft,partial).subtract(camera.getPosition());
        double limit=Math.max(24,mc.options.getEffectiveRenderDistance()*10);
        boolean distant=!shadow && relative.lengthSqr()>limit*limit;
        if(distant) {
            float scale=(float)(limit/relative.length());
            pose.pushPose();
            pose.translate(relative.x*(scale-1),relative.y*(scale-1),relative.z*(scale-1));
            pose.scale(scale,scale,scale);
        }
        drawAircraft(craft,craft.airframe(), craft.displayStores(),craft.damageMask(), craft.gear(partial), Cockpit.yaw(craft,partial),
            Cockpit.pitch(craft,partial), craft.bank(partial), ControlSurfaces.sample(craft, partial),
            pose, buffers, light, false);
        if(distant)pose.popPose();
        if (relative.lengthSqr() < 1400*1400 && !shadow) {
            Vec3 offset = relative;
            var matrix = new org.joml.Matrix4f(pose.last().pose()).translate((float)-offset.x,(float)-offset.y,(float)-offset.z);
            var atmosphere = new Plumes(camera,matrix,limit);
            double time = craft.level().getGameTime()+(double)partial;
            if(offset.lengthSqr()<192*192)atmosphere.vapor(craft,partial,time,!TrailClouds.hasSonic(craft.getId()));
            atmosphere.exhaust(craft,partial,time);
        }
    }

    public static void drawAircraft(Aircraft craft, Airframe frame, long stores, int damage,float gear, float yaw, float pitch, float bank,
                             ControlSurfaces.Controls controls, PoseStack pose, MultiBufferSource buffers, int light, boolean inside) {
        BedrockMesh mesh = meshes.get(frame.id);
        if (mesh == null) return;
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(-yaw));
        pose.mulPose(Axis.XP.rotationDegrees(pitch));
        pose.mulPose(Axis.ZP.rotationDegrees(bank));
        pose.mulPose(Axis.YP.rotationDegrees(180));
        pose.scale(Aircraft.SCALE,Aircraft.SCALE,Aircraft.SCALE);
        PilotRenderer.draw(craft,pose,buffers,light,inside);
        airframe(mesh,frame,stores,gear,controls,pose,buffers,light,inside,2,-1,damage,true);
        pose.popPose();
    }

    public static void canopy(Airframe frame,PoseStack pose,MultiBufferSource buffers) {
        var mesh=meshes.get(frame.id);
        if(mesh==null)return;
        var frameSkin=RenderType.entityCutoutNoCull(texture(paint(frame.id)+"_inside"));
        mesh.drawCanopyFrame(pose.last(),buffers.getBuffer(frameSkin),0xf000f0,-1);
        mesh.drawGlazing(pose.last(),buffers.getBuffer(RenderType.entityTranslucent(texture("canopy"))),0xf000f0,-1);
    }

    public static void wreck(net.block_thunder.network.FlightNetwork.Breakup snapshot,int side,int color,PoseStack pose,MultiBufferSource buffers,boolean canopy) {
        var mesh=meshes.get(snapshot.frame().id);
        if(mesh==null)return;
        airframe(mesh,snapshot.frame(),snapshot.stores(),snapshot.gear()/(float)Aircraft.GEAR_STEPS,
            ControlSurfaces.unpack(snapshot.surfaces(),snapshot.brake()),pose,buffers,0xe000e0,false,side,color,snapshot.damage(),canopy);
    }

    private static void airframe(BedrockMesh mesh, Airframe frame,long stores,float gear,ControlSurfaces.Controls controls,
                                 PoseStack pose,MultiBufferSource buffers,int light,boolean inside,int piece,int color,int damage,boolean canopy) {
        ResourceLocation skin = texture(paint(frame.id)+"_inside");
        // Solid skins keep their depth even under blended effects. Transparent
        // texels still cut the wing outline. Wrecks retain their fade-out pass.
        boolean soften=color==-1 && AirframeLighting.enabled(frame);
        var surface=soften?AirframeLighting.layer(skin,false)
            :color==-1?RenderType.entityCutoutNoCull(skin):RenderType.entityTranslucent(skin);
        boolean eagle=frame==Airframe.F15EX;
        boolean external=frame!=Airframe.F16C;
        int swaps=((int)stores>>>frame.typeShift())&frame.infraredRails();
        int options=(int)stores>>>Aircraft.OPTION_SHIFT;
        int variants=(int)(stores>>>32);
        int replacements=swaps | variants;
        int tanks=options<<8;
        mesh.draw(pose, buffers.getBuffer(surface), light, controls, gear, labels -> {
            for (String bone : frame.hidden) if (labels.contains(bone)) return true;
            if(frame==Airframe.TYPHOON && (stores&0xc000000)!=0) {
                if(labels.contains("tipRailL"))return (stores&1<<26)!=0;
                if(labels.contains("tipRailR"))return (stores&1<<27)!=0;
            }
            if(frame.separateTanks()) {
                if(labels.contains("baoxingfuel"))return (options&8)==0;
                if(labels.contains("tankL"))return (options&1)==0;
                if(labels.contains("tankC"))return (options&2)==0;
                if(labels.contains("tankR"))return (options&4)==0;
                if(labels.contains("lowerL"))return (options&1)!=0;
                if(labels.contains("lowerR"))return (options&4)!=0;
                if(inside && labels.contains("eagleCoaming"))return true;
            }
            if((frame.tandem() || frame.separateTanks()) && (labels.contains("turbineL") || labels.contains("turbineR"))) {
                int motor=labels.contains("turbineL")?AirframeDamage.MOTOR_L:AirframeDamage.MOTOR_R;
                boolean hot=labels.contains("lit") || labels.contains("discR1") || labels.contains("discL1");
                return hot!=(controls.burner()>.09f && (damage&motor)==0);
            }
            if(frame==Airframe.J10C) {
                if(labels.contains("Fuel")) return (tanks&1<<Airframe.RIGHT_TANK)==0;
                if(labels.contains("Fuel2")) return (tanks&1<<Airframe.LEFT_TANK)==0;
                if(labels.contains("FuelCentre")) return (tanks&1<<Airframe.CENTRE_TANK)==0;
            }
            if (!external) {
                for (int i = 0; i < frame.stores.length; i++) {
                    if (labels.contains(frame.stores[i]) && ((stores & 1<<i)==0 || (replacements & 1<<i)!=0)) return true;
                }
            }
            return false;
        },piece,color,damage,soften);
        if(canopy && (piece==2 || piece==0) && !(inside && eagle))
            mesh.drawCanopyFrame(pose.last(),buffers.getBuffer(surface),light,soften?AirframeLighting.PAINT:color);
        if(frame==Airframe.J10C && (piece==0 || piece==2))serial(pose,buffers,light,color,soften);
        if (external || replacements!=0) {
            for (int i = 0; i < frame.stores.length; i++) {
                if ((stores & 1 << i) == 0 || !external && (replacements & 1<<i)==0) continue;
                var mount = Aircraft.mount(frame, i);
                int rail=net.block_thunder.aircraft.AirframeDamage.station(frame,i)==0 ? 0 : mount.x<0?-1:1;
                if(piece!=2 && piece!=rail) continue;
                pose.pushPose();
                boolean shortRange = frame.shortRange(i) ^ ((swaps & 1<<i)!=0);
                int model=frame.missileModel(shortRange,Airframe.variantAt(variants,i));
                pose.translate(mount.x,mount.y,mount.z+FlightView.halfLength(model));
                drawStore(FlightView.storeModel(model),pose,buffers,light,color);
                pose.popPose();
            }
        }
        if((piece==2 || piece==0) && !PlumePass.shadow()) {
            var glass=HudCombiner.of(frame);
            var m=pose.last().pose();
            boolean close=inside || m.m30()*m.m30()+m.m31()*m.m31()+m.m32()*m.m32()<32*32;
            if(close && glass.hasFrame()) {
                var casing=color==-1?RenderType.entityCutoutNoCull(HUD_FRAME):RenderType.entityTranslucent(HUD_FRAME);
                glass.drawFrame(pose.last(),buffers.getBuffer(casing),light,color);
            }
            // Cabin transmission must not change with the normal of each polygon.
            // Use one depth-tested, color-only pass in vanilla and deferred packs.
            if(inside) {
                mesh.drawWindscreen(pose.last(),PlumePass.glass(Plumes.WINDSCREEN));
                glass.drawInside(pose.last(),PlumePass.glass(Plumes.COMBINER));
            } else {
                if(close)
                    glass.drawOutside(pose.last(),buffers.getBuffer(HUD_GLASS),light,color);
                if(canopy)mesh.drawGlazing(pose.last(),buffers.getBuffer(RenderType.entityTranslucent(texture("canopy"))),light,color);
            }
        }
    }

    private static final ResourceLocation HUD_FRAME=texture("hud_frame");
    // Two overlapping reflectors cannot depth-sort by quad centre at oblique angles.
    // Both obey the solid cockpit depth buffer, but neither occludes the other.
    private static final RenderType HUD_GLASS=RenderType.create("block_thunder_hud_glass",
        DefaultVertexFormat.NEW_ENTITY,VertexFormat.Mode.QUADS,16384,false,true,
        RenderType.CompositeState.builder()
            .setShaderState(RenderStateShard.RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
            .setTextureState(new RenderStateShard.TextureStateShard(texture("hud_combiner"),true,false))
            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
            .setCullState(RenderStateShard.NO_CULL)
            .setLightmapState(RenderStateShard.LIGHTMAP)
            .setOverlayState(RenderStateShard.OVERLAY)
            .setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));

    // Paint the two fin sides independently so the number reads from either side.
    private static final ResourceLocation J10_SERIAL=texture("j10c_serial");
    private static void serial(PoseStack stack,MultiBufferSource buffers,int light,int color,boolean soften) {
        var pose=stack.last();
        var out=buffers.getBuffer(soften?AirframeLighting.layer(J10_SERIAL,true):RenderType.entityTranslucent(J10_SERIAL));
        if(soften)color=AirframeLighting.PAINT;
        for(int side=-1;side<=1;side+=2)for(int i=0;i<4;i++){
            float u=i<2?0:1,v=i==0 || i==3?0:1;
            float z=107.6f+side*(.5f-u)*13.5f;
            out.addVertex(pose,side*.80f/16,(55.8f-v*3.66f)/16,z/16).setColor(color).setUv(u,v)
                .setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(pose,side,0,0);
        }
    }

    public static void drawStore(String id, PoseStack pose, MultiBufferSource buffers, int light) {
        drawStore(id,pose,buffers,light,-1);
    }

    private static void drawStore(String id, PoseStack pose, MultiBufferSource buffers, int light,int color) {
        BedrockMesh mesh = meshes.get(id);
        if (mesh != null) {
            var type=color==-1 ? RenderType.entityCutoutNoCull(texture(id)) : RenderType.entityTranslucent(texture(id));
            mesh.draw(pose,buffers.getBuffer(type),light,null,0,labels -> labels.contains("flare"),2,color,0,false);
        }
    }
}
