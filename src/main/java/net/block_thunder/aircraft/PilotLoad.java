package net.block_thunder.aircraft;

import net.minecraft.util.Mth;

/** Server-side pilot response. Positive and negative exposure never add together.
 * One step per flight tick, after measuring acceleration along the seat axis. */
final class PilotLoad {
    static final int DURATION=5*20;
    static final float REDUCED=.15f;
    private float positive, negative, tint;
    private int remaining;
    private boolean red;

    void reset() {
        positive=negative=tint=0;
        remaining=0;
        red=false;
    }

    float authority() { return remaining>0 ? REDUCED : 1; }
    int remaining() { return remaining; }
    float strain() { return tint; }

    void tick(float g) {
        float wanted;
        if(remaining>0) {
            --remaining;
            // The pilot recovers sight during the last part of the impaired
            // interval. Do not accumulate another episode while recovering.
            wanted=(red?-1:1)*smooth(remaining/30f);
        } else {
            positive=Math.max(0,positive+(g>5.5f ? (g-5.5f)*.00125f : -.027f));
            negative=Math.max(0,negative+(g<-2.35f ? (-g-2.35f)*.009f : -.022f));
            float dark=smooth((positive-.42f)/.38f);
            float flush=smooth((negative-.75f)/.89f);
            wanted=g>5.5f ? dark : g< -2.35f ? -flush : tint>=0 ? dark : -flush;
            // About eight seconds at a steady +10 G. The negative reference
            // alternates between -3 G and -4 G before losing authority.
            if(positive>=.90f || negative>=2.30f) {
                remaining=DURATION;
                red=negative>=2.30f;
                positive=negative=0;
            }
        }
        if(tint*wanted<0) wanted=0;
        tint=Mth.approach(tint,wanted,Math.abs(wanted)<Math.abs(tint)?.052f:.024f);
    }

    private static float smooth(float f) {
        f=Mth.clamp(f,0,1);
        return f*f*(3-2*f);
    }
}
