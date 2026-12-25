package net.block_thunder.missile;

import net.block_thunder.aircraft.FlightModel;

import net.neoforged.neoforge.common.ModConfigSpec;

import static net.block_thunder.network.FlightNetwork.Trail;

/** Gameplay curves in blocks per tick. Card limits and configurable
 * assumptions are separate. Burn time is not guidance life. */
public final class MotorCurve {
    private record Tuning(ModConfigSpec.IntValue ticks,ModConfigSpec.DoubleValue gain,
                          ModConfigSpec.DoubleValue loss) {}
    private static Tuning pl12a,pl8b;
    private static ModConfigSpec.DoubleValue turnLoss;
    private static ModConfigSpec.BooleanValue keepLegacy;
    static ModConfigSpec.BooleanValue pl10DataLink;
    private record Defaults(int ticks,double gain,double loss) {}
    private static final Defaults RADAR=new Defaults(192,.235,.00170), IR=new Defaults(73,.47,.00560);
    private static final Defaults PREVIOUS_RADAR=new Defaults(180,.235,.00170);
    private static final Defaults OLD_RADAR=new Defaults(82,.7,.00062), OLD_IR=new Defaults(50,1.03,.00175);

    public static void register(ModConfigSpec.Builder builder) {
        builder.translation("block_thunder.configuration.gameMissiles").push("gameMissiles");
        pl10DataLink=builder.comment("允许 PL-10 通过数据链远射。默认关闭，仅提供红外和惯导。仅影响后续发射。",
                "Allow PL-10 launches on a live data link before infrared capture. Does not change missiles in flight.")
            .translation("block_thunder.configuration.pl10DataLink").define("pl10DataLink",false);
        turnLoss=builder.comment("Game speed spent per tick at full steering. Zero disables turn drag.")
            .defineInRange("turnLoss",.24,0.0,1.0);
        keepLegacy=builder.comment("Keep legacy PL motor defaults. Individually tuned values always apply.")
            .define("keepLegacyDefaults",false);
        pl12a=register(builder,"pl12a",RADAR);
        pl8b=register(builder,"pl8b",IR);
        builder.pop();
    }

    private static Tuning register(ModConfigSpec.Builder builder,String name,Defaults defaults) {
        builder.push(name);
        var knobs=new Tuning(
            builder.comment("Provisional powered game ticks after ignition. 20 ticks per second.")
                .defineInRange("burnTicks",defaults.ticks,1,name.equals("pl8b")?399:2396),
            builder.comment("Average speed gain per powered tick, subject to the card Mach limit.")
                .defineInRange("boostPerTick",defaults.gain,.001,5.0),
            builder.comment("Fraction of speed lost per glide tick at the reference game altitude.")
                .defineInRange("glideLoss",defaults.loss,0.0,.05));
        builder.pop();
        return knobs;
    }
    private static Tuning tuning(int model) { return model==4?pl12a:model==5?pl8b:null; }
    // NeoForge preserves existing TOML values. Do not overwrite the file
    // or replace an individually tuned parameter when loading an older world.
    private static Defaults curve(int model) {
        var tune=tuning(model);
        if(tune==null)return switch(model) {
            case 3 -> PL10;
            case 6 -> R77;
            case 7 -> R74;
            case 17 -> R74M;
            case 8 -> AIM120D;
            case 9 -> AIM9X;
            case 10,11,12,13,14,15,16 -> EURO[model-10];
            default -> Trail.heat(model)?GENERIC_IR:GENERIC_RADAR;
        };
        var current=new Defaults(tune.ticks.get(),tune.gain.get(),tune.loss.get());
        if(!keepLegacy.get() && (current.equals(model==4?OLD_RADAR:OLD_IR)
                || model==4 && current.equals(PREVIOUS_RADAR)))
            return model==4?RADAR:IR;
        return current;
    }
    private static final Defaults GENERIC_IR=new Defaults(96,.45,IR.loss);
    private static final Defaults GENERIC_RADAR=new Defaults(180,.30,RADAR.loss);
    // Average segments for the existing look-ahead estimate. Actual game
    // speed is sampled below, with no replenishment after manoeuvring.
    private static final Defaults PL10=new Defaults(GameProfiles.PL10.powered(),.521,.0054),
        R77=new Defaults(GameProfiles.R77.powered(),.295,.0021),
        R74M=reference(17,.0052),
        R74=new Defaults(GameProfiles.R74.powered(),.295,.0042),
        AIM120D=new Defaults(GameProfiles.AIM120D.powered(),.160,.00165),
        AIM9X=new Defaults(GameProfiles.AIM9X.powered(),.306,.0038);
    private static final Defaults[] EURO={
        reference(10,.003),reference(11,.004),reference(12,.00165),reference(13,.0054),
        reference(14,.0021),reference(15,.0048),reference(16,.0056)};
    private static Defaults reference(int model,double drag) {
        var p=GameProfiles.get(model);
        return new Defaults(p.powered(),(p.speed().at(p.powered()/20.)-250)/(20*p.powered()),drag);
    }
    public static int burnTicks(int model) { return curve(model).ticks; }
    // Two straight segments approximate the supplied in-game speed plots.
    // Keep the configured mean gain over the whole burn, even for a short custom burn.
    public static int transition(int model) {
        int count=burnTicks(model);
        return Trail.ignition(model)+(model==4?count/3:model==5?count*20/73:0);
    }
    public static double boost(int model,int tick) {
        var tune=curve(model);
        if(model!=4 && model!=5)return tune.gain;
        int start=Trail.ignition(model), total=tune.ticks;
        int split=model==4?total/3:total*20/73;
        double ratio=model==4?1.5:1.4;
        return tune.gain*(tick-start<split?ratio:(total-ratio*split)/(total-split));
    }
    public static double retention(int model,double altitude) {
        double loss=curve(model).loss;
        return 1-loss*Math.exp(-Math.clamp(altitude,0,16000)/11500);
    }
    public static double speed(int model,double speed,double altitude,int tick) {
        if(tick<Trail.ignition(model))return speed;
        double top=MissileCard.limits(model).ceiling(altitude);
        return Math.min(top,Trail.burning(model,tick)?
            speed+boost(model,tick):speed*retention(model,altitude));
    }

    public static boolean usePlot(int model) {
        return switch(model) {
            case 4 -> !keepLegacy.get() && curve(4).equals(RADAR);
            case 5 -> !keepLegacy.get() && curve(5).equals(IR);
            default -> GameProfiles.get(model)!=null;
        };
    }

    // The screenshots already include the speed cost of their nominal arc.
    // Apply changes to the current speed, never set it to an absolute sample.
    public static double sampled(int model,double speed,double altitude,int life,GameFlightPath path) {
        var profile=GameProfiles.get(model);
        int elapsed=life-Trail.ignition(model);
        double t=elapsed/20.;
        double a=profile.speed().at(t),b=profile.speed().at(t+.05);
        double gain;
        if(elapsed<profile.powered()) gain=speed+(b-a)/20;
        else {
            double factor=Math.exp(-Math.clamp(path.launchHeight()-3000,-3000,13000)/11500);
            double loss=Math.max(0,(a-b)/a);
            if(model==8 && t>=165)loss=.00065;
            gain=speed*(1-loss*factor);
        }
        if(model==4 || model==5) {
            double blend=path.launchSpeedBlend();
            gain+=(speed(model,speed,altitude,life)-gain)*blend;
        }
        return Math.min(gain,MissileCard.limits(model).ceiling(altitude));
    }

    // Charge only the actual change in direction. Lock state, target attitude
    // and input keys never enter the energy budget. Descent can recover height,
    // but cannot undo drag. dy = finalSpeed * verticalDirection for this tick.
    public static double maneuver(double speed,double directionChangeSq,double vertical,double limit,double top) {
        double effortSq=Math.min(1,speed*speed*directionChangeSq/(limit*limit));
        double remaining=Math.max(0,speed-turnLoss.get()*effortSq);
        double climb=FlightModel.GRAVITY*vertical;
        return Math.min(top,Math.sqrt(remaining*remaining+climb*climb)-climb);
    }
    private MotorCurve() {}
}
