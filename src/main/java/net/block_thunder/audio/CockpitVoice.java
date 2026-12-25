package net.block_thunder.audio;

import net.block_thunder.aircraft.Airframe;

/** Voice durations in ticks, rounded up so bearings never cut off a warning. */
public enum CockpitVoice {
    AHEAD(24,11,18),
    AIRBRAKE(26,49,22),
    ALTITUDE(12,18,15),
    ATTACK_AIR(29,32,12),
    ATTACK_GEPARD(29,24,22),
    ATTACK_SAM(28,26,16),
    ATTACK_STINGER(33,25,23),
    BEHIND(20,13,18),
    BINGO(19,27,17),
    CHECK_FUEL(21,37,16),
    CHECK_GEAR(26,26,22),
    CRITICAL_ALTITUDE(19,30,25),
    CRITICAL_ANGLE(20,37,15),
    CRITICAL_SPEED(20,30,20),
    DANGEROUS_CLOSE(20,34,27),
    DANGEROUS_VIBRATION(21,46,35),
    EJECT(13,24,14),
    ENGINE_FAILURE(24,29,28),
    ENGINE_FIRE(25,28,23),
    ENGINE_FIRE_LEFT(21,36,29),
    ENGINE_FIRE_RIGHT(21,37,31),
    ENGINE_OVERHEAT(24,33,27),
    FIRE(21,37,11),
    FUEL_LOW(18,38,23),
    GEAR_DOWN(25,29,20),
    GENERATOR_FAILURE(24,30,28),
    HIGH(7,13,9),
    JAMMER(11,27,15),
    LEFT(20,12,20),
    LEFT_ENGINE_FAILURE(21,36,35),
    LEFT_ENGINE_OVERHEAT(20,38,37),
    LOCK(14,25,13),
    LOCK_COCKPIT(20,26,21),
    LOW(8,13,12),
    MISSILE_LAUNCH(20,23,23),
    OVER_G(17,31,15),
    PULL_UP(14,30,15),
    RIGHT(21,13,14),
    RIGHT_ENGINE_FAILURE(20,36,34),
    RIGHT_ENGINE_OVERHEAT(20,41,38),
    WARNING(13,0,14);

    public final int ticks, ritaTicks, bettyTicks;
    public enum Language {
        CN, RU, EN;
        public static Language of(Airframe frame) {
            return frame==Airframe.SU30SM2?RU:frame==Airframe.F15EX || frame==Airframe.F16C || frame==Airframe.TYPHOON || frame==Airframe.RAFALE?EN:CN;
        }
    }
    public int duration(Language language) {
        return switch(language) {case RU -> ritaTicks; case EN -> bettyTicks; case CN -> ticks;};
    }
    public String bettyPath() { return "vws_betty_"+name().toLowerCase(java.util.Locale.ROOT); }

    CockpitVoice(int ticks,int ritaTicks,int bettyTicks) {
        this.bettyTicks=bettyTicks;
        this.ritaTicks=ritaTicks;
        this.ticks=ticks;
    }

    public String ritaPath() { return "vws_rita_"+name().toLowerCase(java.util.Locale.ROOT); }

    public String path() {
        return "vws_"+name().toLowerCase(java.util.Locale.ROOT);
    }
}
