package net.block_thunder.aircraft;

import net.block_thunder.network.FlightNetwork.Burst;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Shared ejection kinematics. All coordinates refer to the pilot's eye. */
public record EjectionPath(Vec3 origin, Vec3 momentum, Vec3 normal) {
    public static final int HANDOFF=45;
    public static final double EYE_HEIGHT=1.6, DESCENT=.21;

    public static Vector3f seat(Airframe frame) {
        return switch (frame) {
            // The forward corners of the hat must clear the sloping glass
            // around Y=45. Keep the camera and the rendered pilot together.
            case RAFALE -> new Vector3f(0,40.45f/16,-35.8f/16);
            case TYPHOON -> new Vector3f(0,46.1f/16,-70.5f/16);
            case F15EX -> new Vector3f(0,49.65f/16,-75.8f/16);
            case F16C -> new Vector3f(0, 3.1875f, -4.125f);
            case J10C -> new Vector3f(0, 2.75f, -2.1875f);
            case J15T -> new Vector3f(0, 2.921875f, -4.5f);
            case J16, SU30SM2 -> new Vector3f(0, 3.4375f, -5.625f);
        };
    }

    public static Vec3 rotate(Quaternionf q, Vec3 v) {
        return new Vec3(q.transform(v.toVector3f()));
    }

    public static Quaternionf attitude(Burst event) {
        var jet=event.breakup();
        return new Quaternionf().rotationYXZ((float)Math.toRadians(180-jet.yaw()),
            (float)Math.toRadians(-jet.pitch()),(float)Math.toRadians(-jet.bank()));
    }

    public static Quaternionf rotation(Quaternionf initial, double roll, double age) {
        return new Quaternionf(initial).rotateZ((float)(roll*.00018*age*age)).rotateX((float)(-.003*age));
    }

    public static Vec3 center(Burst event, Quaternionf initial) {
        return event.pos().add(0,-Aircraft.SENSOR_Y,0).add(rotate(initial,new Vec3(0,2*Aircraft.SCALE,0)));
    }

    public static int delay(Burst event) {
        var jet=event.breakup();
        return AbandonedFlight.escapeDelay(jet.frame(),AirframeDamage.fatal(jet.damage()));
    }

    public static EjectionPath front(Burst event) {
        var initial=attitude(event);
        Vec3 center=center(event,initial);
        int launch=delay(event);
        var q=rotation(initial,(event.seed()&1)==0?-1:1,launch);
        Vec3 local=new Vec3(seat(event.breakup().frame())).add(0,-2,0).scale(Aircraft.SCALE);
        Vec3 at=AbandonedFlight.position(center,event.velocity(),launch);
        Vec3 velocity=at.subtract(AbandonedFlight.position(center,event.velocity(),launch-1));
        return new EjectionPath(at.add(rotate(q,local)),velocity,rotate(q,new Vec3(.23,1,0)));
    }

    public Vec3 point(double age) {
        double lift=-14*Math.expm1(-age/10);
        double glide=Math.min(12,age)-5*Math.expm1(-Math.max(0,age-12)/5);
        return origin.add(momentum.scale(glide)).add(normal.scale(lift))
            .add(0,Math.max(0,1-normal.y)*lift-DESCENT*Math.max(0,age-15),0);
    }
}
