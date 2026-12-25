package net.block_thunder.radar;

import net.block_thunder.aircraft.Airframe;
import net.block_thunder.missile.MotorCurve;

import net.neoforged.neoforge.common.ModConfigSpec;
import java.util.EnumMap;

/** Sweep geometry in degrees. Each full azimuth pass steps down one bar.
 * Config is synchronized by NeoForge, independent of the pilot's palette. */
public record RadarSweep(double azimuth, double elevation, int row) {
    // Recorded 90 x 30 TWS pattern: 0.48733 s per leg, 12 legs per raster.
    private static final double TYPHOON_RATE = 184.68;
    public static final ModConfigSpec CONFIG;
    private static final EnumMap<Airframe,ModConfigSpec.DoubleValue> RATES = new EnumMap<>(Airframe.class);
    private static final ModConfigSpec.DoubleValue BAR_SPACING;
    static {
        var builder=new ModConfigSpec.Builder();
        builder.push("radar");
        for (var frame:Airframe.values()) {
            if(frame==Airframe.J15T) continue;
            double speed=switch(frame) {
                case RAFALE -> 490/3.9619138;
                case TYPHOON -> TYPHOON_RATE;
                case SU30SM2 -> 300.0/1.531038;
                case J16 -> 146.0;
                default -> 145.0;
            };
            RATES.put(frame,builder.comment(frame.name+" horizontal scan speed in degrees per second.")
                .defineInRange(frame.id+"DegreesPerSecond",speed,1.0,1440.0));
        }
        RATES.put(Airframe.J15T,RATES.get(Airframe.J16));
        BAR_SPACING=builder.comment("Maximum vertical spacing between scan bars, in degrees.")
            .defineInRange("barSpacing",2.5,0.5,30.0);
        builder.pop();
        MotorCurve.register(builder);
        CONFIG=builder.build();
    }

    public static double rate(Airframe frame) {
        double speed=RATES.get(frame).get();
        // Existing worlds can still have either of the two old defaults.
        if(frame==Airframe.TYPHOON && (speed==280.0 || Math.abs(speed-120/1.7)<1e-6))return TYPHOON_RATE;
        return speed;
    }

    public static RadarSweep sample(Airframe frame, int width, int height, double ticks) {
        return animated(frame,width,height,ticks*rate(frame)/(20.0*width));
    }

    public static RadarSweep at(int width,int height,double ticks,double degreesPerSecond,double spacing) {
        return fromPasses(width,height,ticks*degreesPerSecond/(20.0*width),spacing);
    }

    public static RadarSweep animated(Airframe frame,int width,int height,double passes) {
        int rows=switch(frame) {
            case SU30SM2 -> 5;
            case RAFALE -> height==32?14:7;
            case TYPHOON -> height==30?12:Math.max(1,height/4);
            default -> 0;
        };
        return fromPasses(width,height,passes,rows>0?height/(double)rows:BAR_SPACING.get());
    }

    private static RadarSweep fromPasses(int width,int height,double passes,double spacing) {
        int rows=Math.max(1,(int)Math.ceil(height/spacing));
        long leg=(long)Math.floor(passes);
        int row=Math.floorMod(leg,rows);
        double fraction=passes-leg;
        double az=width*((leg&1)==0 ? fraction-.5 : .5-fraction);
        double el=height*(.5-(row+.5)/rows);
        return new RadarSweep(az,el,row);
    }
}
