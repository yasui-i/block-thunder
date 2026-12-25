package net.block_thunder.missile;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.FlightModel;
import net.block_thunder.radar.RadarSweep;

/** Values from the fifteen supplied game cards, in kg, blocks and seconds.
 * Fill and equivalent mass are descriptive. They are not a health damage scale. */
public record MissileCard(double kilograms, int capture, int rearCapture, int distance,
                          double mach, int load, int guidanceSeconds, int proximity,
                          String fill, double charge, double equivalent, Guidance guidance) {
    public enum Guidance { RADAR_INS, RADAR_SAT, IR, IR_INS, IR_LINK, IR_SAT_LINK }

    public static final MissileCard PL12A = new MissileCard(214,16000,16000,120000,4,38,120,10,"DHL-1",9.2,14.17,Guidance.RADAR_SAT);
    public static final MissileCard PL8B = new MissileCard(121,3400,11000,18000,3.5,40,20,7,"HBX",5,8,Guidance.IR);
    private static final MissileCard PL10 = new MissileCard(105,6770,12000,20000,3,60,30,6,"DHL-1",3.2,4.93,Guidance.IR_INS);
    private static final MissileCard R77 = new MissileCard(190,16000,16000,120000,4,50,120,10,"TGAF-5",9.73,15.56,Guidance.RADAR_INS);
    private static final MissileCard R74M = new MissileCard(106,3400,11000,40000,2.5,60,30,6,"OKFOL",3.75,6.08,Guidance.IR);
    private static final MissileCard R74 = new MissileCard(117,6770,12000,50000,2.5,60,38,6,"OKFOL",3.75,6.08,Guidance.IR_LINK);
    private static final MissileCard AIM120D = new MissileCard(162.39,16000,16000,185000,4.4,35,180,12,"PBXN-110",7.17,9.17,Guidance.RADAR_SAT);
    private static final MissileCard AIM9X = new MissileCard(85.28,6770,12000,40000,2.5,50,40,6,"PBXN-3",3.58,4.62,Guidance.IR_SAT_LINK);
    private static final MissileCard C5=new MissileCard(161.48,16000,16000,120000,4.4,35,120,12,"PBXN-110",7.17,9.17,Guidance.RADAR_INS);
    private static final MissileCard B=new MissileCard(156.49,16000,16000,80000,4,35,80,12,"PBX(AF)-108",6.67,8.2,Guidance.RADAR_INS);
    private static final MissileCard IRIS=new MissileCard(87.4,6770,12000,25000,3,50,40,6,"PBXN-3",3.99,5.15,Guidance.IR_INS);
    private static final MissileCard NINE_M=new MissileCard(84.46,3000,11000,18000,2.5,30,60,5,"PBXN-3",3.58,4.62,Guidance.IR);
    private static final MissileCard EM=new MissileCard(112,16000,16000,80000,4.5,50,70,12,"PBXN-110",3.7,4.74,Guidance.RADAR_INS);
    private static final MissileCard IR=new MissileCard(112,6770,12000,60000,4.5,50,50,12,"PBXN-110",3.7,4.74,Guidance.IR_LINK);
    private static final MissileCard MAGIC=new MissileCard(89,3400,11000,10000,3,35,25,8,"HBX",6,9.6,Guidance.IR);

    // A shot may outlive the server setting that allowed it to be fired.
    public boolean canTransmitGuidance() {
        return !heat() || this==PL10 || guidance==Guidance.IR_LINK || guidance==Guidance.IR_SAT_LINK;
    }
    public boolean linkedHeat() {
        return guidance==Guidance.IR_LINK || guidance==Guidance.IR_SAT_LINK
            || this==PL10 && RadarSweep.CONFIG.isLoaded() && MotorCurve.pl10DataLink.get();
    }
    public boolean heat() { return guidance!=Guidance.RADAR_INS && guidance!=Guidance.RADAR_SAT; }
    public static MissileCard limits(int model) {
        return switch(model) {
            case 3 -> PL10;
            case 5,2 -> PL8B;
            case 6 -> R77;
            case 7 -> R74;
            case 8 -> AIM120D;
            case 9 -> AIM9X;
            case 10 -> EM;
            case 11 -> IR;
            case 12 -> C5;
            case 13 -> IRIS;
            case 14 -> B;
            case 15 -> NINE_M;
            case 16 -> MAGIC;
            case 17 -> R74M;
            default -> PL12A;
        };
    }
    public int heatRange(net.minecraft.world.phys.Vec3 offset,Aircraft target) {
        return offset.normalize().dot(target.getLookAngle())>=.707 ? rearCapture : capture;
    }
    public double ceiling(double altitude) { return FlightModel.soundSpeed(altitude) * mach; }
}
