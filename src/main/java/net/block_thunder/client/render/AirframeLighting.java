package net.block_thunder.client.render;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.client.effects.PlumePass;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Soften the two vanilla directional lights on painted panels. Keep the sky
 * and block lightmap, the original DDS colours and the shader-pack path intact. */
public final class AirframeLighting {
    // The opaque model pass has no vertex fade. Use one alpha step as a material
    // flag, restored in the vertex shader before the texture alpha is sampled.
    static final int PAINT=0xfeffffff;
    private static ShaderInstance shader;
    private static final Map<ResourceLocation,RenderType> layers=new HashMap<>();

    public static void register(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),BlockThunder.id("airframe"),
            DefaultVertexFormat.NEW_ENTITY),value->shader=value);
    }

    static boolean enabled(Airframe frame) {
        return (frame.euroDelta() || frame==Airframe.J10C || frame.tandem() || frame==Airframe.J15T) && shader!=null && !PlumePass.shaderPackActive();
    }

    // Classify once at mesh load. Gear, nozzle petals, turbine, cabin, glass,
    // stores and pilots do not inherit the brighter paint response.
    static boolean painted(String asset,String bone) {
        return switch(asset) {
            case "typhoon" -> switch(bone) {
                case "Fuselage","Fuselage2","Air_Brake","Air_Brake4","wingLR","wingRR","fin","finRudder","inFlapL","inFlapR","gearWells","noseDoorL","noseDoorR","mainCoverL","mainCoverR","mainDoorL","mainDoorR","legShieldL","legShieldR","leftTwin","rightTwin","codeL","codeR","elevonR","elevonL",
                    "skinR","skinL","tankL","tankR","tankC" -> true;
                default -> false;
            };
            case "rafale" -> switch(bone) {
                case "shell0","shell1","shell2","shell3","shell4","wingLR","wingRR",
                    "bone3","bone4","front","bone8","bone9","bone12","inletL","inletR","bone","bone5","bone2","bone6",
                    "wingLB","wingRB","verticalTail","weiyiR","tankL","tankR","tankC" -> true;
                default -> false;
            };
            case "j15t" -> switch(bone) {
                case "mainbody","LeftWing","RightWing","wingLR","wingRR","wingLB","wingRB","FlapL","FlapR",
                     "LeftTailPlane2","RightTailPlane2","LeftVerticalTail","RightVerticalTail",
                     "leftinlet","rightinlet","LeftEngine","RightEngine","bone8","bone9","bone10","bone11",
                     "ForwardHatch","LeftTyreHatch","RightTyreHatch","bone6","bone7","hanger" -> true;
                default -> false;
            };
            case "j16","su30sm2" -> switch(bone) {
                case "body","wingL","wingL2","wingflapL","wingflapL2","flapL2","flapL3",
                     "VFL","VFL2","VFflapL","VFflapL2","inletL","inletL2","CanardRoots","CanardR","CanardL",
                     "qjljcg","group10","group4","group5","group8","group9","hanger","doubleBelly" -> true;
                default -> false;
            };
            case "j10c" -> switch(bone) {
                case "bb_main","weiyiR","wingLB","wingRB","wingLR","wingRR","all2","all3","all4",
                     "all5","all6","all13","pw","pw2","l","r","bone11","bone10","bone9","bone8",
                     "bone3","bone6","all7","1","2","5","8","bone2","bone4","WP","bone13",
                     "Fuel","Fuel2","FuelCentre" -> true;
                default -> false;
            };
            default -> false;
        };
    }

    // The only blended atlas is the separate J-10C fin number.
    static RenderType layer(ResourceLocation skin,boolean serial) {
        return layers.computeIfAbsent(skin,id->RenderType.create("block_thunder_airframe",
            DefaultVertexFormat.NEW_ENTITY,VertexFormat.Mode.QUADS,65536,true,serial,
            RenderType.CompositeState.builder()
                .setShaderState(new RenderStateShard.ShaderStateShard(()->shader))
                .setTextureState(new RenderStateShard.TextureStateShard(id,false,false))
                .setTransparencyState(serial?RenderStateShard.TRANSLUCENT_TRANSPARENCY:RenderStateShard.NO_TRANSPARENCY)
                .setCullState(RenderStateShard.NO_CULL)
                .setLightmapState(RenderStateShard.LIGHTMAP)
                .setOverlayState(RenderStateShard.OVERLAY).createCompositeState(true)));
    }
    private AirframeLighting() {}
}
