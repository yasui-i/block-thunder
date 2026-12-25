package net.block_thunder.client.render;

import net.block_thunder.aircraft.Aircraft;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Set;

/** Hinge coordinates belong to the supplied meshes (model pixels). The blend is visual. */
public final class ControlSurfaces {
    public record Controls(float pitch, float roll, float yaw, float flap, float brake, double travel, boolean grounded, float burner) {}

    public static Controls unpack(int value,byte brake) { return unpack(value,brake,0); }

    public static Controls unpack(int value,byte brake,float burner) {
        return new Controls((byte)value / 100f, (byte)(value >>> 8) / 100f,
            (byte)(value >>> 16) / 100f, (byte)(value >>> 24) / 100f,Aircraft.brakeFraction(brake),0,false,burner);
    }

    public static Controls sample(Aircraft craft, float partial) {
        return new Controls(craft.control(0, partial), craft.control(1, partial),
            craft.control(2, partial), craft.control(3, partial),craft.airbrake(partial),craft.wheelDistance(partial),craft.grounded(),craft.burner(partial));
    }

    record Hinge(Vector3f pivot, Vector3f axis, float pitch, float roll, float yaw, float flap, float brake) {
        void apply(PoseStack stack, Controls controls) {
            float angle = pitch * controls.pitch + roll * controls.roll + yaw * controls.yaw + flap * controls.flap;
            stack.translate(pivot.x, pivot.y, pivot.z);
            stack.mulPose(new Quaternionf().rotationAxis((Mth.clamp(angle, -26, 26)+brake*controls.brake) * Mth.DEG_TO_RAD, axis));
            stack.translate(-pivot.x, -pivot.y, -pivot.z);
        }
    }

    private static Hinge horizontal(float x, float y, float z, float sweep, float pitch, float roll, float flap) {
        return new Hinge(new Vector3f(x,y,z).div(16), new Vector3f(1,0,sweep).normalize(), pitch, roll, 0, flap,0);
    }

    private static Hinge rudder(float x, float y, float z, float rake) {
        return new Hinge(new Vector3f(x,y,z).div(16), new Vector3f(0,1,rake).normalize(), 0,0,20,0,0);
    }

    static Hinge hinge(String id, Set<String> bones) {
        // In the mesh, +X points to the pilot's right, -Z to the nose.
        switch (id) {
            case "typhoon" -> {
                if(bones.contains("Air_Brake"))return new Hinge(new Vector3f(0,47.67f,-44.69f).div(16),new Vector3f(1,0,0),0,0,0,0,-57);
                if(bones.contains("finRudder"))return rudder(0,42,86,.64f);
                if(bones.contains("wingLR") || bones.contains("wingRR"))return horizontal(0,33,-83,0,19,0,3);
                if(bones.contains("elevonL"))return horizontal(0,26.5f,63,0,-13,16,7);
                if(bones.contains("elevonR"))return horizontal(0,26.5f,63,0,-13,-16,7);
                if(bones.contains("inFlapL") || bones.contains("inFlapR"))return horizontal(0,26.5f,63,0,-13,0,17);
            }
            case "rafale" -> {
                if(bones.contains("wingLR") || bones.contains("wingRR"))return new Hinge(
                    new Vector3f(0,32.35f,-6.56f).div(16),new Vector3f(1,0,0),18,0,0,2,10);
                if(bones.contains("weiyiR"))return rudder(0,55,116,.52f);
                if(bones.contains("wingLB") || bones.contains("wingRB"))return new Hinge(
                    new Vector3f(0,29.8f,94.6f).div(16),new Vector3f(1,bones.contains("wingLB")?-.044f:.044f,0).normalize(),
                    -12,bones.contains("wingLB")?-16:16,0,10,-13);
            }
            case "f15ex" -> {
                if(bones.contains("group17"))return horizontal(48,37,75,0,0,0,18);
                if(bones.contains("group"))return horizontal(-48,37,75,0,0,0,18);
                if(bones.contains("group18"))return horizontal(76,37,81,.29f,0,-18,4);
                if(bones.contains("group16"))return horizontal(-76,37,81,-.29f,0,18,4);
                if(bones.contains("flapL"))return horizontal(31.4f,31.1f,119.5f,0,-19,-7,0);
                if(bones.contains("flapR"))return horizontal(-31.4f,31.1f,119.5f,0,-19,7,0);
                if(bones.contains("group20"))return rudder(27.87f,52.64f,125.74f,.16f);
                if(bones.contains("group19"))return rudder(-27.87f,52.64f,125.74f,.16f);
            }
            case "f16c" -> {
                if (bones.contains("flapL")) return horizontal(41,36,40,.18f, 0,-16,12);
                if (bones.contains("flapR")) return horizontal(-41,36,40,-.18f, 0,16,12);
                if (bones.contains("tailwingL")) return horizontal(22,35,96,0, -19,-8,0);
                if (bones.contains("tailwingR")) return horizontal(-22,35,96,0, -19,8,0);
                if (bones.contains("bone3") && bones.contains("bone2")) return rudder(0,57,96,.49f);
            }
            case "j10c" -> {
                if (bones.contains("wingLR")) return horizontal(9.5f,36,-5.5f,0, 18,0,2);
                if (bones.contains("wingRR")) return horizontal(-9.5f,36,-5.5f,0, 18,0,2);
                if (bones.contains("wingLB")) return horizontal(32,25,88,-.087f, -9,-15,7);
                if (bones.contains("wingRB")) return horizontal(-32,25,88,.087f, -9,15,7);
                if (bones.contains("weiyiR")) return rudder(0,48,122,.57f);
            }
            case "j16" -> {
                if (bones.contains("CanardR")) return horizontal(30.5f,36.16f,-35,0,17,-3,2);
                if (bones.contains("CanardL")) return horizontal(-30.5f,36.16f,-35,0,17,3,2);
                if (bones.contains("wingflapL2")) return horizontal(66,37,72,.29f, 0,-16,12);
                if (bones.contains("wingflapL")) return horizontal(-66,37,72,-.29f, 0,16,12);
                if (bones.contains("flapL3")) return horizontal(36,28,112,0, -18,-6,0);
                if (bones.contains("flapL2")) return horizontal(-36,28,112,0, -18,6,0);
                if (bones.contains("VFflapL2")) return rudder(34,39,102,.16f);
                if (bones.contains("VFflapL")) return rudder(-34,39,102,.16f);
            }
            case "j15t" -> {
                if (bones.contains("FlapL")) return horizontal(24.4f,30.3f,-19.1f,0, 17,-3,2);
                if (bones.contains("FlapR")) return horizontal(-24.4f,30.3f,-19.1f,0, 17,3,2);
                if (bones.contains("wingLR")) return horizontal(54.29f,30.3f,75.75f,.287f, 0,-16,12);
                if (bones.contains("wingRR")) return horizontal(-54.29f,30.3f,75.75f,-.287f, 0,16,12);
                if (bones.contains("wingLB")) return horizontal(27.48f,25.67f,110,0,-18,-6,0);
                if (bones.contains("wingRB")) return horizontal(-27.48f,25.67f,110,0,-18,6,0);
                if (bones.contains("LeftVerticalTail")) return rudder(28.9f,54.86f,104.83f,.315f);
                if (bones.contains("RightVerticalTail")) return rudder(-28.9f,54.86f,104.83f,.315f);
            }
        }
        return null;
    }

    private ControlSurfaces() {}
}
