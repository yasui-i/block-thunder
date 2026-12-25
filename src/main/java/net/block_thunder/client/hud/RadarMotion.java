package net.block_thunder.client.hud;

import net.block_thunder.aircraft.Airframe;
import net.block_thunder.radar.RadarSweep;

import net.minecraft.util.Mth;

import static net.block_thunder.network.FlightNetwork.*;
import static net.block_thunder.client.input.FlightBindings.Action.*;
import static net.block_thunder.client.FlightClient.radarAxis;

/** Local presentation only. The server still owns search, selection and locks. */
public final class RadarMotion {
    private static final RadarMotion panel=new RadarMotion();
    private Status last;
    private Airframe model;
    private double clock,received,passes;
    private double displayedAz,displayedEl,displayedCursor,displayedDistance;
    private final Axis horizontal=new Axis(),vertical=new Axis(),distance=new Axis(),center=new Axis();

    private static final class Axis {
        double value,coastUntil;

        // Integrate held input in render time. Allow a short round trip for the
        // release before correcting the last fraction of a server step.
        void update(double actual,double rate,double dt,double now,boolean reset) {
            if(reset) {
                value=actual;
                coastUntil=now;
            } else if(rate!=0) {
                // Never reverse in response to a delayed packet or a target
                // briefly crossing the cursor. Ease off when packets lag.
                double lead=(value-actual)/rate;
                // A status arrives every two ticks. Follow observed travel
                // instead of banking several unsent steps during a slow tick.
                double pace=Mth.clamp(.68-.50*lead,.08,1.1);
                value+=rate*Math.min(dt*pace,Math.max(0,1.5-lead));
                coastUntil=now+1.6;
            } else if(now>=coastUntil) {
                double gain=1-Math.exp(-dt*1.25);
                value=Mth.lerp(gain,value,actual);
                if(Math.abs(value-actual)<.001)value=actual;
            }
        }

        void bound(double min,double max) {
            value=Mth.clamp(value,min,max);
        }
    }

    public static void reset() { panel.last=null; }
    static RadarMotion sample(Airframe aircraft,Status state,double now,boolean following) {
        panel.advance(aircraft,state,now,following);
        return panel;
    }

    private void advance(Airframe aircraft,Status s,double now,boolean following) {
        model=aircraft;
        double dt=now-clock;
        boolean restart=last==null || s.aircraftId()!=last.aircraftId() || s.mode()!=last.mode()
            || ((s.sensors()^last.sensors())&~IR_CUE)!=0 || s.tick()<last.tick() || dt<0 || dt>4;
        boolean newScale=restart || s.range()!=last.range();
        double speedPerTick=RadarSweep.rate(aircraft)/20;
        // Continue from the same scan phase when the new pattern arrives.
        passes=restart ? now*speedPerTick/s.width() : passes+dt*speedPerTick/last.width();
        if(restart || last!=s) received=now;
        clock=now;
        last=s;
        boolean manual=s.mode()==SEARCH && now-received<5;
        int x=manual?radarAxis(HORIZONTAL_RIGHT,HORIZONTAL_LEFT):0;
        int y=manual?radarAxis(HIGHER,LOWER):0;
        int z=manual?radarAxis(MORE,LESS):0;
        double speed=slewStep(x,y);
        int limit=aircraft.radarLimit();
        double maxX=limit-s.width()*.5,maxY=aircraft.elevationLimit()-s.height()*.5;
        horizontal.update(s.cursorAz(),x*speed,dt,now,restart || following && x==0);
        horizontal.bound(-limit,limit);
        int coverage=aircraft.radarCoverage(s.range());
        int idle=aircraft.radarCursorStart(s.range());
        distance.update(s.cursor()<0?idle:s.cursor(),z*(s.range()/RANGE_STEPS),dt,now,newScale || (following || s.cursor()<0) && z==0);
        distance.bound(0,coverage);
        vertical.update(s.el(),y*speed,dt,now,restart);
        vertical.bound(-maxY,maxY);
        // At the mechanical limit the cursor continues travelling beyond the scan sector.
        if(x!=0) {
            center.value=horizontal.value;
            center.coastUntil=horizontal.coastUntil;
        } else center.update(s.az(),0,dt,now,restart);
        center.bound(-maxX,maxX);
        // One short, time-based response for both the brackets and their
        // scale. Reverse from the displayed position, without resetting it
        // on target capture, a new packet, key repeat or a direction change.
        double gain=restart ? 1 : 1-Math.exp(-dt/.60);
        displayedAz=Mth.clamp(Mth.lerp(gain,displayedAz,center.value),-maxX,maxX);
        displayedEl=Mth.clamp(Mth.lerp(gain,displayedEl,vertical.value),-maxY,maxY);
        displayedCursor=Mth.lerp(gain,displayedCursor,horizontal.value);
        displayedDistance=Mth.clamp(Mth.lerp(newScale?1:gain,displayedDistance,distance.value),0,coverage);
    }

    RadarSweep sweep() { return RadarSweep.animated(model,last.width(),last.height(),passes); }
    double width() { return last.width(); }
    double height() { return last.height(); }
    double range() { return last.range(); }
    double az() { return displayedAz; }
    double el() { return displayedEl; }
    double cursorAz() { return displayedCursor; }
    double cursor() { return displayedDistance; }
}
