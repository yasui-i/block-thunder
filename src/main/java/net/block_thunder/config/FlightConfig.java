package net.block_thunder.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/** One client spec shared by NeoForge and Create's config browser. */
public final class FlightConfig {
    private FlightConfig() {}
    public static final int DEFAULT_PAUSE_KMH=400, MIN_PAUSE_KMH=100, MAX_PAUSE_KMH=800;
    public static final ModConfigSpec CONFIG;
    static final ModConfigSpec.EnumValue<RadarStyle> STYLE;
    static final ModConfigSpec.BooleanValue VOICE;
    public static final ModConfigSpec.IntValue CHUNK_PAUSE_SPEED;
    static {
        var builder=new ModConfigSpec.Builder();
        CHUNK_PAUSE_SPEED=builder.comment("离地 1000 至 1500 米的暂停速度。地面为 800 千米/时，中间线性过渡。超过 1500 米始终暂停。",
                "Cutoff at 1000–1500 m AGL, interpolated from 800 km/h at ground level. Always paused above 1500 m AGL.")
            .defineInRange("chunkPauseSpeedKmh",DEFAULT_PAUSE_KMH,MIN_PAUSE_KMH,MAX_PAUSE_KMH);
        STYLE=builder.comment("Radar, receiver and target symbology. Toggle while piloting with K.")
            .defineEnum("radarStyle",RadarStyle.GREEN);
        VOICE=builder.comment("Cockpit voice warnings. Electronic RWR tones remain independent.")
            .define("chineseVoiceWarnings",true);
        CONFIG=builder.build();
    }
}
