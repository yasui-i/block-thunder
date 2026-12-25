package net.block_thunder.client.render;

import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.AirframeDamage;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.List;

/** Outlet centres and radii in the baked (starboard-positive) mesh, in pixels. */
public record Nozzle(float x,float y,float z,float bore,float length,int motor) {
    private static final Nozzle RIGHT=new Nozzle(19.18f,28.59f,144.18f,5.73f,20.27f,AirframeDamage.MOTOR_R);
    private static final Nozzle LEFT=new Nozzle(-19.18f,28.59f,144.18f,5.73f,20.27f,AirframeDamage.MOTOR_L);
    private static final Nozzle NAVAL_R=new Nozzle(16.34f,28.93f,137.16f,5.08f,19.56f,AirframeDamage.MOTOR_R);
    private static final Nozzle NAVAL_L=new Nozzle(-16.44f,28.93f,137.16f,5.08f,19.56f,AirframeDamage.MOTOR_L);
    private static final Nozzle EAGLE_R=new Nozzle(11.07f,31.69f,136.46f,5.04f,15.41f,AirframeDamage.MOTOR_R);
    private static final Nozzle EAGLE_L=new Nozzle(-11.07f,31.69f,136.46f,5.04f,15.41f,AirframeDamage.MOTOR_L);
    private static final Nozzle M88_R=new Nozzle(9.78f,28.2f,134,6.1f,10.5f,AirframeDamage.MOTOR_R);
    private static final Nozzle M88_L=new Nozzle(-9.78f,28.2f,134,6.1f,10.5f,AirframeDamage.MOTOR_L);
    private static final Nozzle EJ_R=new Nozzle(8,30.36f,105,5.55f,14,AirframeDamage.MOTOR_R);
    private static final Nozzle EJ_L=new Nozzle(-8,30.36f,105,5.55f,14,AirframeDamage.MOTOR_L);
    private static final Nozzle DELTA=new Nozzle(0,28.84f,138.98f,4.82f,21.59f,AirframeDamage.MOTOR_L);
    private static final Nozzle F16=new Nozzle(.115f,35.75f,122.48f,5.75f,20.36f,AirframeDamage.MOTOR_L);
    private static final float TRAVEL=5.1f*Mth.DEG_TO_RAD;

    public static Nozzle of(Airframe frame,int jet) {
        return switch(frame) {
            case J15T -> jet==0?NAVAL_R:NAVAL_L;
            case J16, SU30SM2 -> jet==0?RIGHT:LEFT;
            case RAFALE -> jet==0?M88_R:M88_L;
            case TYPHOON -> jet==0?EJ_R:EJ_L;
            case J10C -> DELTA;
            case F16C -> F16;
            case F15EX -> jet==0?EAGLE_R:EAGLE_L;
        };
    }

    // Animation mix in the same axes as the stabilators. The rim, inner
    // disc, and afterburner all rotate about the front edge of the duct.
    public Quaternionf vector(ControlSurfaces.Controls c) {
        float side=motor==AirframeDamage.MOTOR_R?1:-1;
        float tilt=Mth.clamp(-13*c.pitch()-side*7*c.roll(),-15,15);
        float toe=Mth.clamp(8*c.yaw()+side*tilt*.20f,-11,11);
        return new Quaternionf().rotationYXZ(toe*Mth.DEG_TO_RAD,tilt*Mth.DEG_TO_RAD,0);
    }
    void steer(PoseStack stack,ControlSurfaces.Controls controls,int damage) {
        if((damage&motor)!=0)return;
        float px=x/16,py=y/16,pz=(z-length)/16;
        stack.translate(px,py,pz);
        stack.mulPose(vector(controls));
        stack.translate(-px,-py,-pz);
    }

    private static float angle(float burner) {
        float f=Mth.clamp((burner-.09f)/.82f,0,1);
        return TRAVEL*f*f*(3-2*f);
    }

    public double radius(float burner) { return (bore+length*Math.sin(angle(burner)))*net.block_thunder.aircraft.Aircraft.SCALE/16; }

    record Petal(Vector3f pivot,Vector3f axis,int motor) {
        void apply(PoseStack stack,float burner,int damage) {
            if(burner<=0 || (damage&motor)!=0)return;
            stack.translate(pivot.x,pivot.y,pivot.z);
            stack.mulPose(new Quaternionf().rotationAxis(angle(burner),axis));
            stack.translate(-pivot.x,-pivot.y,-pivot.z);
        }
    }

    static Petal petal(String bone,List<BedrockMesh.Face> faces) {
        // The supplied petals have six faces. The north quad is the fixed
        // forward edge. Using the baked normals includes J-10C's tilted duct
        // and J-16's reflection without reversing the travel on either side.
        var front=faces.getFirst();
        var pivot=new Vector3f(front.a().point()).add(front.b().point())
            .add(front.c().point()).add(front.d().point()).mul(.25f);
        var axis=new Vector3f(front.a().normal()).negate().cross(faces.get(4).a().normal()).normalize();
        return new Petal(pivot,axis,bone.equals("petalR") || bone.equals("engineL2") || bone.equals("LeftEngine")?AirframeDamage.MOTOR_R:AirframeDamage.MOTOR_L);
    }
}
