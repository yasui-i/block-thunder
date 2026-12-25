package net.block_thunder.config;

/** A local display preference. Switching it never sends flight controls. */
public enum RadarStyle {
    MONO(0xffffff,0x010101,0x99000000,0x85000000),
    GREEN(0x00ff00,0x00ff00,0x99004000,0xff47ff58);

    public final int rgb, external, panel, ring;

    RadarStyle(int rgb,int external,int panel,int ring) {
        this.rgb=rgb;
        this.external=external;
        this.panel=panel;
        this.ring=ring;
    }

    public int ink(int alpha) { return alpha<<24 | rgb; }
    public int marker(int alpha) { return alpha<<24 | external; }

    public static RadarStyle current() { return FlightConfig.STYLE.get(); }
    public static boolean voiceWarnings() { return FlightConfig.VOICE.get(); }

    public static void toggle() {
        FlightConfig.STYLE.set(current()==MONO ? GREEN : MONO);
        FlightConfig.STYLE.save();
    }
}
