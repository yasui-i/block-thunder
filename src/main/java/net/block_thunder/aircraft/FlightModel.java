package net.block_thunder.aircraft;

import net.block_thunder.network.FlightNetwork;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Flight tuning for 20 Hz, one block per metre. Values below are in blocks/tick. */
public final class FlightModel {
    public static final double GRAVITY = 9.81 / 400;

    // Bedrock pixels at the lower aft corners. The renderer pitches around
    // the entity origin, forward of the main wheels. Include that offset.
    private record Tail(double side,double height,double aft) {
        double angle(double clearance,double sin,double cos) {
            double y=height*cos-side*sin;
            double r=Math.hypot(aft,y);
            return Math.atan2(y,aft)+Math.asin(Math.clamp(clearance/r,-1,1));
        }
    }
    private static final Tail[] FLANKER={new Tail(35.7,12,90.8),new Tail(29.5,18,125.4),new Tail(20,20,144.4)};
    private static final Tail[] CARRIER={new Tail(29.1,11.1,91.3),new Tail(1.6,27.8,171.5),new Tail(17,22,137.3)};
    private static final Tail[] CANARD={new Tail(19.2,13.7,109.2),new Tail(16,18.3,127.2)};
    private static final Tail[] EAGLE={new Tail(26,21.2,148.2),new Tail(62.2,30,159.1)};
    private static final Tail[] RAFALE={new Tail(18,19,134),new Tail(83,24.7,108),new Tail(16,11.8,106)};
    private static final Tail[] TYPHOON={new Tail(16,21,105),new Tail(86,24,81),new Tail(13,10.9,78)};
    private static final Tail[] FALCON={new Tail(9,15.2,70.5),new Tail(1,27.8,122.6),new Tail(46,30.9,118.9)};

    static float rotationLimit(Airframe frame,double rise,float bank) {
        var tail=switch(frame) {
            case J16, SU30SM2 -> FLANKER;
            case J15T -> CARRIER;
            case J10C -> CANARD;
            case F15EX -> EAGLE;
            case RAFALE -> RAFALE;
            case TYPHOON -> TYPHOON;
            case F16C -> FALCON;
        };
        double clearance=(Math.max(0,rise)-.12)*16/Aircraft.SCALE;
        double roll=Math.toRadians(Math.min(12,Math.abs(bank)));
        double sin=Math.sin(roll),cos=Math.cos(roll),limit=Math.PI/2;
        for(var corner:tail)limit=Math.min(limit,corner.angle(clearance,sin,cos));
        return (float)Math.max(0,Math.toDegrees(limit));
    }
    private float rollRate;
    private int detent;
    private int previousLever;
    private float sustained;
    private double stick = 1;
    void resetPull() { stick = 1; }

    double pull(double demand, double limit, Airframe frame) {
        // Give a brief ramp to full elevator, and release faster when the pointer returns.
        double step = Math.abs(demand) > Math.abs(stick) ? (frame.twinEngine() ? 1.32 : 1.7) : 2.35;
        // Ease into negative G on a short push (including W). Unload a
        // positive pull at its usual speed, and do not slow the return to trim.
        if (demand<0 && demand<stick)
            step = Math.min(step, Math.max(0,stick-1) + (frame.twinEngine() ? .88 : 1.1));
        stick = Mth.clamp(stick + Mth.clamp(demand-stick,-step,step), -4,limit);
        return stick;
    }

    // A small low-speed attitude assist in direct control. Use delivered
    // power (after engine damage) and fade out at normal cruising speed.
    // Translational acceleration is still limited by the existing G budget.
    static double vectorAuthority(Airframe frame,boolean direct,boolean grounded,double speed,float power) {
        if(frame!=Airframe.SU30SM2 || !direct || grounded || power<=0)return 0;
        return Math.toRadians(.34)*Mth.clamp(power/1.1,0,1)*fade((speed-1.8)/1.6)*fade((11-speed)/5);
    }

    // The control surfaces turn the velocity vector. Direct control can point
    // the nose ahead of that turn, but that offset is not a second lift force.
    static Attitude path(Attitude body,Vec3 track,double normal,double side,double speed) {
        Vec3 up=Attitude.transport(body.forward(),track,body.up());
        Attitude path=Attitude.of(track,up,body.yaw());
        double bank=Math.toRadians(path.bank()), s=Math.sin(bank), c=Math.cos(bank);
        double step=GRAVITY/speed;
        double separation=Attitude.separation(track,body.forward());
        double flow=1-.46*fade((Math.toDegrees(separation)-16)/28);
        return path.advance((normal*s+side*c)*step*flow,
            ((normal*c-side*s)*flow-path.vertical().y)*step);
    }

    static Attitude direct(Airframe frame,Attitude body,Attitude path,double speed,
                           float power,float pull,float slip,float response) {
        // Chase a finite lead angle relative to the moving flight path. Rate
        // limiting also applies during reversals, unloading and fast rolls.
        double stick=Mth.clamp(pull,-1,1);
        double flow=fade((speed-2.9)/2.55)*(1-fade((speed-8)/8));
        double vector=vectorAuthority(frame,true,false,speed,power);
        double lead=(frame.twinEngine()?34:36)*flow+Math.toDegrees(vector)*32;
        double pitch=Math.toRadians(lead*stick*(stick<0?.38:1));
        double yaw=.45*vector*12*Mth.clamp(slip,-1,1);
        double bank=Math.toRadians(path.bank()),s=Math.sin(bank),c=Math.cos(bank);
        Attitude target=path.advance(pitch*s+yaw*c,pitch*c-yaw*s);
        double error=Attitude.separation(body.forward(),target.forward());
        if(error<1e-7)return target;
        double maxStep=Math.toRadians(.64+.30*flow)*response+vector*response;
        double step=Math.min(error*.085,maxStep);
        return body.blend(target,(float)(step/error));
    }

    public static double soundSpeed(double altitude) {
        return (340.3 - .0041 * Mth.clamp(altitude, 0, 11000)) / 20;
    }

    static double topSpeed(Airframe frame, double altitude) {
        double ratedAltitude=frame==Airframe.F15EX ? 10668 : frame==Airframe.TYPHOON?11000:12000;
        return frame.usesSpool() ? Mth.lerp(Mth.clamp(altitude / ratedAltitude,0,1),
            frame.twinEngine()?1450:1380,frame.maxSpeed*72) / 72 : frame.maxSpeed;
    }

    float power(float current, int buttons, boolean piloted, boolean runway) {
        boolean up = (buttons & FlightNetwork.THROTTLE_UP) != 0;
        boolean down = (buttons & FlightNetwork.THROTTLE_DOWN) != 0;
        int lever = !piloted || up == down ? 0 : up ? 1 : -1;
        if (lever != previousLever || lever == 0) detent = 0;
        previousLever = lever;
        if (!piloted) return Math.max(0,current - .025f);
        if (lever == 0) return current;
        if (detent > 0) {
            detent--;
            return 1;
        }
        if (up && current < 1) return Mth.approach(current,1,runway ? .05f : .035f);
        // Four 20 Hz samples in either direction. A short release holds the
        // intermediate setting. Only pause at military power on the way down.
        if (up || current > 1) {
            float end = up ? 1.1f : 1f;
            float next = Mth.approach(current,end,.1f/4);
            if (Math.abs(next-end) < .00001f) {
                if (down) detent = runway ? 1 : 6;
                return end;
            }
            // Keep half-percentage settings identical when reversing the lever.
            return Math.round(next*10000f)/10000f;
        }
        return Math.max(0,current-.045f);
    }

    // Preserve the absolute mouse target and the large-angle roll command.
    // Soften the first few degrees below the nose, where high speed otherwise
    // saturates the negative-G limit on a tiny correction.
    static double pitchGain(double above) {
        return .126 * (above>=0 ? 1 : .75 + .25*fade((-above-4)/6));
    }

    float steerBank(float bank, double across, double above, double gravity, double degree, double lift) {
        double angle=Math.hypot(across,above);
        // Project the requested lift onto the plane perpendicular to the nose.
        // Straight down has two equally short roll directions. Keep the one
        // already in progress, even when small input noise crosses zero.
        double up=above+gravity*degree/pitchGain(above);
        if (up<0 && Math.abs(across)<.35)
            across=Math.copySign(.0001,Math.abs(bank)>.1 ? bank : rollRate<0 ? -1 : 1);
        double alignment=Math.toDegrees(Math.atan2(across,up));
        double blend=fade((angle-5)/18);
        if (Math.abs(bank)>100 && angle>5 && up<0) blend=Math.max(blend,fade((angle-5)/8));
        return (float)(alignment*blend*lift);
    }

    float bank(float current, float demand, double lift, boolean heavy, int manual, float response) {
        // Limit both roll rate and acceleration. Start arresting the roll before
        // the bank target, so reversing the pointer doesn't instantly flip lift.
        float rate = response*(float)(3 + (heavy ? 3 : 4)*lift);
        float error = Mth.wrapDegrees(demand-current);
        float target = manual != 0 ? manual*rate*(float)lift : Mth.clamp(error*.24f*response,-rate,rate);
        rollRate = Mth.clamp(Mth.approach(rollRate,target,response*(heavy ? .95f : 1.35f)),-rate,rate);
        if (manual == 0 && Math.abs(error)<.16 && Math.abs(rollRate)<.35) {
            rollRate = 0;
            return demand;
        }
        return Mth.wrapDegrees(current + rollRate);
    }

    double availableG(Airframe frame, double speed, double altitude, float lastLoad) {
        double q = speed*speed*Math.exp(-Math.max(0,altitude)/9500);
        if (frame == Airframe.F16C) return Math.min(1+q*.083,11-.8*fade((speed-15)/6));
        // The reference shows a brief 11 G peak and about 10 G sustained.
        // Retain the low-speed dynamic pressure limit and the high-speed taper.
        double indicated = 72*Math.sqrt(q);
        double transonic = fade((speed/soundSpeed(altitude)-.89)/.23);
        sustained = Mth.approach(sustained,Mth.clamp((lastLoad-6.5f)/2.6f,0,1),lastLoad>7 ? .027f : .065f);
        double authority = 11.20 - .0000032*Math.pow(indicated-890,2)
            - sustained*(.72+.25*transonic);
        return Math.min(1+q*.081,Mth.clamp(authority,7.6,11));
    }

    private double spooled;

    double thrust(Airframe frame, double speed, double altitude, float power, double load) {
        double dry = Math.min(power,1), burner = Math.max(0,power-1)*10;
        double ratio = speed / topSpeed(frame, altitude);
        if (frame == Airframe.F16C) {
            // Preserve the F-16C military power curve.
            return .09*dry + .042*burner - .006 - .126*ratio*ratio - .0004*Math.max(0,load*load-1);
        }
        // Match the recorded low-altitude climb and acceleration, then taper
        // thrust through the transonic region. Pulling G increases induced drag.
        double wave = Mth.clamp((speed / soundSpeed(altitude) - .82) / .22,0,1);
        double drag = .003 + (.011 + .013*wave)*ratio*ratio*ratio;
        double induced = .00022*Math.max(0,load*load-1)*Mth.clamp(289/Math.max(1,speed*speed),.5,3.1);
        spooled = .68*dry + .32*burner;
        if(frame==Airframe.J10C) {
            // True-speed slope from the 110% J-10C run, corrected for the
            // climb energy already deducted by Aircraft. Above the recorded
            // interval blend into the existing altitude-dependent speed cap.
            double kmh=speed*72;
            double full=39-2.8*fade((kmh-260)/320)+2*fade((kmh-660)/170)
                -3.6*fade((kmh-850)/200)-1.7*fade((kmh-1080)/130);
            full*=1-fade((ratio-.845)/.155);
            double loss=4.8+34*ratio*ratio*ratio;
            return ((full+loss)*spooled-loss)/1440-induced;
        }
        // Blend the rotating aircraft into the clean curve as speed builds.
        double rotation = 1-fade((speed*72-355)/185);
        return .014*dry + .013*burner - drag - induced - rotation*(.002*dry+.004*burner);
    }

    double taxi(Airframe frame, float power, double speed) {
        if (frame.usesSpool()) {
            // J-16 runway clip. Engine spool is independent of lever travel.
            // Engine response lags, then peaks at ~31 km/h per second.
            double command=.68*Math.min(power,1)+3.2*Math.max(0,power-1);
            if(frame==Airframe.J10C) {
                double rise=spooled<.52?.0125:spooled<.74?.005:.0087;
                spooled=Mth.clamp(command,spooled-.038,spooled+rise);
                return (44*spooled-5)/1440;
            }
            double rise=spooled<.51 ? .012 : spooled<.70 ? .0057 : .0074;
            spooled=Mth.clamp(command,spooled-.038,spooled+rise);
            double rolling=4.4+2.9*fade((speed*72-150)/190);
            // EX: use the 750 m reference as the dry-power baseline. The
            // higher burner command shortens the roll without changing rotation.
            double thrust=switch(frame) {
                case RAFALE -> 29.6;
                case TYPHOON -> 32.4;
                case F15EX -> 30.5;
                case SU30SM2 -> 20.9;
                default -> 34;
            };
            return (thrust*spooled-rolling)/(72*20);
        }
        return .082*power - .018 - .084*Math.pow(speed / frame.maxSpeed,2);
    }

    private double noseWheel;
    double steerWheel(double input, double speed) {
        double desired=Mth.clamp(input,-1,1)*Math.toRadians(32)/(1+.36*speed*speed);
        noseWheel=Mth.clamp(desired,noseWheel-.045,noseWheel+.045);
        return noseWheel;
    }
    static double taxiYaw(Airframe frame,double speed,double wheel) {
        double axle=(frame==Airframe.RAFALE?79.5:frame==Airframe.TYPHOON?74.53:frame.twinEngine()?92.36:frame==Airframe.J10C?58.97:74.34)*Aircraft.SCALE/16;
        double grip=.65*GRAVITY/Math.max(.01,speed);
        return Math.toDegrees(Mth.clamp(speed*Math.tan(wheel)/axle,-grip,grip));
    }
    static double brakeDrag(double speed,double altitude,float fraction) {
        return fraction*Math.min(.022,.000116*speed*speed*Math.exp(-Math.max(0,altitude)/9500));
    }
    static boolean crashLanding(double sink, float bank, float pitch, int gear, int wings, double speed) {
        // Wheels accept a firm arrival. Allow a gentle gear-up slide but not a nose strike.
        double tolerance=Math.abs(gear)<6 ? 1.03 : .46;
        if(wings!=0)tolerance*=.74;
        double tilt=Math.max(0,Math.abs(bank)-12)+Math.max(0,pitch-7)+Math.max(0,-pitch-19);
        return sink>tolerance*Mth.clamp(1-tilt/35,.24,1) || speed>1.8 && tilt>32;
    }

    private static double fade(double f) {
        f = Mth.clamp(f,0,1);
        return f*f*(3-2*f);
    }

    // Indicated speeds measured in the supplied high-altitude, clean J-16 pass.
    public static boolean criticalSpeed(Airframe frame,double indicated,boolean previously) {
        double limit=frame.usesSpool() ? 160 : frame.takeoffSpeed*72*.88;
        return indicated<limit+(previously ? (frame.usesSpool() ? 11 : 4) : 0);
    }

    static double stallAmount(Airframe frame,double indicated,boolean onGround,boolean rotating) {
        return frame.usesSpool() && !onGround && !rotating ? fade((148-indicated)/40) : 0;
    }

    public static double wingCloud(double altitude, double load, double speed) {
        return altitude >= 3000 ? 0 : fade((3000-altitude)/140) * fade((load-4.3)/4.5) * fade((speed-4)/4);
    }

    public static double sonicCloud(double mach) {
        // Clip 22.44.07.32, frames 106..164. The HUD rounds to two decimals.
        return fade((mach-.981)/.003) * (mach<=1 ? 1 : fade((1.001-mach)/.001));
    }
}
