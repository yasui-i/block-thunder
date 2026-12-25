package net.block_thunder.aircraft;

/** A condensation pass is triggered by a rising Mach number. Brief gaps
 * between equal speed snapshots can keep the pass alive for two ticks. */
final class SonicCloud {
    private double previous=Double.NaN;
    private int rising;

    float tick(double mach,boolean grounded) {
        double change=mach-previous;
        previous=grounded?Double.NaN:mach;
        if (grounded || change<-.0001 || mach>1.001 || mach<.981) rising=0;
        else if (change>.0001) rising=3;
        else if (rising>0) rising--;
        return rising==0?0:(float)FlightModel.sonicCloud(mach);
    }
}
