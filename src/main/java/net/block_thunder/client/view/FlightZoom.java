package net.block_thunder.client.view;

import net.minecraft.client.CameraType;
import net.minecraft.util.Mth;

/** Smooth optical zoom in focal length space. Never edit the user's FOV option. */
public final class FlightZoom {
    private static final int STEPS=6, COCKPIT_WIDE_STEPS=3;
    private static final double COCKPIT_WIDE_RATIO=.70, MAX_WIDE_FOV=105;
    private static double setting, current, previous;
    private static CameraType view;

    static void reset() {
        setting=current=previous=0;
        view=null;
    }

    private static void select(CameraType selected) {
        if(view!=selected) {
            reset();
            view=selected;
        }
    }

    public static void scroll(CameraType camera,double delta) {
        select(camera);
        if(Double.isFinite(delta))setting=Mth.clamp(setting+delta,camera.isFirstPerson()?-COCKPIT_WIDE_STEPS:0,STEPS);
    }

    public static void tick(CameraType camera) {
        select(camera);
        previous=current;
        current+=Mth.clamp(setting-current,-1.5,1.5);
    }

    public static double fov(CameraType camera,double original,double partial) {
        select(camera);
        double step=Mth.lerp(Mth.clamp(partial,0,1),previous,current);
        if(step==0 || original<=0 || original>=179)return original;
        double ratio=step<0 ? Math.pow(COCKPIT_WIDE_RATIO,-step/COCKPIT_WIDE_STEPS)
            : Math.pow(camera.isFirstPerson()?3.5:2.15,step/STEPS);
        double base=Math.tan(Math.toRadians(original*.5));
        double result=Math.toDegrees(2*Math.atan(Math.max(.101,base/ratio)));
        return step<0 ? Math.min(Math.max(original,MAX_WIDE_FOV),result) : Math.min(original,result);
    }

    private FlightZoom() {}
}
