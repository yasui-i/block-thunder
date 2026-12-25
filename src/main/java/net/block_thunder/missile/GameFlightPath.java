package net.block_thunder.missile;

import net.block_thunder.network.FlightNetwork;

import net.minecraft.world.phys.Vec3;

/** Each plot drives the actual server path, including movement during link gaps. */
public final class GameFlightPath {
    // Earlier pair of PL-12A screenshots, 350 m/s at 3 and 11 km.
    private static final CalculatorPlot LOW=new CalculatorPlot(0,0,1000,174,3000,793,6000,1853,10000,3000,
        16000,3946,19000,4163,20000,4174,21500,4185,24000,4136,30000,3685,36000,2837,42000,1696,47000,641,50000,0);
    private static final CalculatorPlot HIGH=new CalculatorPlot(0,0,1000,130,3000,652,6000,1652,10000,2696,
        16000,3457,19000,3554,20000,3554,21500,3511,24000,3391,30000,2826,36000,2043,42000,1174,47000,457,50000,0);
    private final double span, strength, blend, farWeight;
    private final GameProfiles plots;
    private static final int FORWARD_TICKS=14;
    private Vec3 previous, departure;
    private double distance, progress, entry, join, joinHeight, joinRise, fast;
    private double referenceY;
    private final double initialY;

    public GameFlightPath(int model,Vec3 start,Vec3 destination,Vec3 velocity) {
        previous=start;
        initialY=start.y;
        plots=GameProfiles.get(model);
        double range=destination.subtract(start).horizontalDistance();
        span=range<6500 || plots==null && FlightNetwork.Trail.heat(model) ? 0 : range;
        blend=clamp((start.y-3000)/8000);
        strength=ease((range-6500)/3500)*Math.min(1.35,range/50000.);
        farWeight=clamp((range-10000)/40000);
        fast=clamp((velocity.length()*20-250)/100);
    }

    public boolean active() { return span>0; }

    public void release(Vec3 velocity) {
        departure=velocity.normalize();
        fast=clamp((velocity.length()*20-250)/100);
    }

    double launchHeight() { return initialY; }
    public double launchSpeedBlend() { return fast; }
    public double expectedRise() { return referenceY; }

    // Keep the initial ejection separate from the aircraft's direction of travel.
    // At ignition, ease out the drop and keep travelling along the release axis.
    public Vec3 leaving(Vec3 ahead,int age) {
        if(age>=FORWARD_TICKS) return null;
        return departure==null ? ahead : ahead.lerp(departure,ease((age+1)/6.)).normalize();
    }

    public double steering(int age) {
        return age<FORWARD_TICKS ? 1 : ease((age-FORWARD_TICKS+1)/14.);
    }

    private static double ease(double x) {
        double t=clamp(x);
        return t*t*(3-2*t);
    }

    // Sample the game profile on the actual horizontal track. Only advance it
    // from the same observations used by the projectile, including during gaps.
    public void update(Vec3 pos,Vec3 estimate,int age) {
        distance+=pos.subtract(previous).horizontalDistance();
        previous=pos;
        progress=Math.max(progress,Math.max(distance,span-estimate.subtract(pos).horizontalDistance()));
        if(age==FORWARD_TICKS) {
            entry=progress;
            join=entry+Math.min(1750,span*.12);
            joinHeight=height(join);
            joinRise=(height(join+1)-height(join-1))*.5*(join-entry);
        }
    }

    // Hermite join with a level entry and the original height and slope at exit.
    // A delayed launch must never pay back the skipped rise in a single step.
    private double profile(double at) {
        if(at<=entry || join==0)return 0;
        if(at>=join)return height(at);
        double t=(at-entry)/(join-entry);
        return t*t*((3-2*t)*joinHeight+(t-1)*joinRise);
    }

    public double offset() { return profile(progress); }

    public Vec3 bend(Vec3 goal,Vec3 nextTarget,double speed) {
        referenceY=0;
        double horizontal=goal.horizontalDistance();
        if(horizontal<1e-6 || progress>=span)return goal;
        double stride=speed*horizontal/goal.length();
        double next=distance+stride;
        Vec3 travel=goal.scale(stride/horizontal);
        next=Math.max(next,span-nextTarget.subtract(previous).subtract(travel).horizontalDistance());
        double rise=profile(Math.max(progress,next))-offset();
        referenceY=rise/Math.max(.001,Math.hypot(stride,rise));
        return goal.add(0,horizontal*rise/Math.max(.001,stride),0);
    }

    double height(double at) {
        if(at<=0 || span<=0)return 0;
        double part=Math.min(1,at/span);
        if(plots==null) {
            // F-16C's unspecified AIM-120 has no calculator plot.
            double arc=Math.sin(Math.PI*part);
            return strength*3900*arc*arc;
        }
        double x=part*50000;
        double near=plots.near().at(part*10000)*5;
        double far=plots.far().at(x);
        if(plots==GameProfiles.PL12A) {
            double low=LOW.at(x);
            far+=(low+(HIGH.at(x)-low)*blend-far)*fast;
        } else if(plots==GameProfiles.AIM120D && x>40000) {
            // The late drop is only visible on the slow 50 km run. Blend it
            // out on shorter/faster launches, without snapping back at the end.
            double drop=ease(1-Math.abs(span-50000)/10000)*(1-fast)*(1-blend);
            double ordinary=(50000-x)*.2658;
            far=ordinary+(far-ordinary)*drop;
        } else if(plots==GameProfiles.R74 || plots==GameProfiles.AIM9X ||
                  plots==GameProfiles.IRIS || plots==GameProfiles.PL10 || plots==GameProfiles.PL8B) {
            // Those 50 km traces stop early. Do not carry their last height
            // across the remaining range or change the heat acquisition gate.
            if(x>19000)far*=1-ease((x-19000)/31000);
        }
        return strength*(near+(far-near)*farWeight);
    }

    private static double clamp(double x) { return Math.clamp(x,0,1); }
}
