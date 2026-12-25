package net.block_thunder.missile;

import net.minecraft.world.phys.Vec3;

/** PL-8B recording at 1440p. A captured contact briefly tracks outside
 * the acquisition circle. The two limits are independent of camera zoom. */
public final class HeatSearch {
    public static final double SLOPE=660*Math.tan(Math.toRadians(35))/720;
    private static final double TRACK_SLOPE=1.36*SLOPE;

    public static boolean contains(Vec3 nose,Vec3 relative,boolean tracking) {
        double slope=tracking ? TRACK_SLOPE : SLOPE;
        double forward=relative.dot(nose);
        return forward>0 && relative.lengthSqr()<=forward*forward*(1+slope*slope);
    }

    /** The search cue may move with the pilot's aim only as far as the rim. */
    public static Vec3 cue(Vec3 nose,Vec3 aim) {
        if (contains(nose,aim,false)) return aim;
        Vec3 side=aim.subtract(nose.scale(nose.dot(aim))).normalize();
        return nose.add(side.scale(SLOPE)).normalize();
    }

    private HeatSearch() {}
}
