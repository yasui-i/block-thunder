package net.block_thunder.aircraft;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Minecraft angles are a wire format. Do turns and interpolation in 3D,
 * including the instant when a heading change of 180 degrees is no rotation. */
public record Attitude(float yaw, float pitch, float bank) {
    public static Vec3 direction(float yaw, float pitch) {
        double y=Math.toRadians(yaw), p=Math.toRadians(pitch);
        return new Vec3(-Math.sin(y)*Math.cos(p),-Math.sin(p),Math.cos(y)*Math.cos(p));
    }

    public Vec3 forward() { return direction(yaw,pitch); }

    public Vec3 right() {
        double y=Math.toRadians(yaw);
        return new Vec3(-Math.cos(y),0,-Math.sin(y));
    }

    public Vec3 vertical() { return right().cross(forward()); }

    public Vec3 up() {
        double b=Math.toRadians(bank);
        return vertical().scale(Math.cos(b)).add(right().scale(Math.sin(b)));
    }

    public static Attitude of(Vec3 forward,Vec3 up,float priorYaw) {
        double flat=forward.horizontalDistance();
        float yaw=flat<1e-8 ? priorYaw : (float)Math.toDegrees(Math.atan2(-forward.x,forward.z));
        float pitch=(float)Math.toDegrees(Math.atan2(-forward.y,flat));
        Attitude level=new Attitude(yaw,pitch,0);
        return new Attitude(yaw,pitch,(float)Math.toDegrees(Math.atan2(up.dot(level.right()),up.dot(level.vertical()))));
    }

    // Carry the wing plane through the same shortest arc as the nose.
    public static Vec3 transport(Vec3 from, Vec3 to, Vec3 up) {
        double d=1+from.dot(to);
        return d<1e-8 ? up : up.subtract(from.add(to).scale(up.dot(to)/d)).normalize();
    }

    public Attitude advance(double horizontal, double climb) {
        double turn=Math.hypot(horizontal,climb);
        if(turn<1e-10) return this;
        Vec3 from=forward();
        Vec3 tangent=right().scale(horizontal).add(vertical().scale(climb));
        Vec3 to=from.scale(Math.cos(turn)).add(tangent.scale(Math.sin(turn)/turn));
        return of(to,transport(from,to,up()),yaw);
    }

    public Attitude blend(Attitude to,float t) {
        if(t<=0) return this;
        if(t>=1) return to;
        // Normalized interpolation of the two axes avoids interpolating across
        // the yaw / roll discontinuity at either pole.
        Vec3 f=forward().lerp(to.forward(),t), u=up().lerp(to.up(),t);
        if(f.lengthSqr()<1e-6 || f.cross(u).lengthSqr()<1e-6) return to;
        return of(f.normalize(),u,yaw);
    }

    public static double separation(Vec3 a,Vec3 b) {
        return Math.acos(Mth.clamp(a.dot(b),-1,1));
    }
}
