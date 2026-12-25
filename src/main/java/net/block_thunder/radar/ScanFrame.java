package net.block_thunder.radar;

import net.block_thunder.aircraft.Aircraft;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Horizon-stabilized search, with a separate banked frame for the sight and RWR. */
public record ScanFrame(Vec3 forward, Vec3 right, Vec3 up) {
    public static ScanFrame of(Vec3 direction, Vec3 vertical) {
        Vec3 f = direction.normalize();
        Vec3 r = f.cross(vertical).normalize();
        if (r.lengthSqr() < .5) r = f.cross(Math.abs(f.y) > .9 ? new Vec3(0,0,1) : new Vec3(0,1,0)).normalize();
        return new ScanFrame(f, r, r.cross(f));
    }

    public static ScanFrame aircraft(Aircraft craft, boolean banked) {
        Vec3 up = new Vec3(0,1,0);
        if (banked) up = up.zRot(-craft.bank() * Mth.DEG_TO_RAD).xRot(-craft.getXRot() * Mth.DEG_TO_RAD)
            .yRot(-craft.getYRot() * Mth.DEG_TO_RAD);
        return of(craft.getLookAngle(), up);
    }

    public record Angles(float az, float el) {
        boolean mechanical() { return Math.abs(az) <= 120 && Math.abs(el) <= 120; }
        public boolean inside(float x, float y, int width, int height) {
            return Math.abs(az-x) <= width * .5 && Math.abs(el-y) <= height * .5;
        }
    }

    public float bearing(Vec3 delta) {
        return (float)Math.toDegrees(Math.atan2(delta.dot(right), delta.dot(forward)));
    }

    public Angles angles(Vec3 delta, float centerX, float centerY, int width, int height) {
        double side = delta.dot(right), depth = delta.dot(forward);
        double flat = Math.hypot(side, depth);
        float elevation = (float)Math.toDegrees(Math.atan2(delta.dot(up), flat));
        float az = flat < 1e-6 ? centerX : (float)Math.toDegrees(Math.atan2(side,depth));
        Angles normal = new Angles(az, elevation);
        if (normal.inside(centerX, centerY, width, height)) return normal;
        Angles other = new Angles(Mth.wrapDegrees(az + 180), Math.copySign(180 - Math.abs(elevation), elevation));
        return other.inside(centerX, centerY, width, height) || !normal.mechanical() ? other : normal;
    }

    public boolean captures(Vec3 delta, int size) {
        double edge = delta.dot(forward) * Math.tan(Math.toRadians(size / 2.0));
        return edge > 0 && Math.max(Math.abs(delta.dot(right)), Math.abs(delta.dot(up))) <= edge;
    }
}
