package net.block_thunder.combat;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.FlightModel;
import net.block_thunder.missile.GameFlightPath;
import net.block_thunder.missile.HeatSearch;
import net.block_thunder.missile.MissileCard;
import net.block_thunder.missile.MotorCurve;
import net.block_thunder.network.FlightNetwork;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import static net.block_thunder.network.FlightNetwork.Phase;

/** Server-side game projectile. All samples are in blocks and game ticks.
 * The only target information available between observations is the last echo.
 */
final class MissileFlight {
    static final int ACTIVE_RANGE = FlightNetwork.Guidance.ACTIVE_RANGE;
    static int range(int model) { return MissileCard.limits(model).distance(); }

    final boolean heat;
    final int duration;
    final double radius;
    private Vec3 sample, drift;
    private long sampled;
    private double traveled;
    private boolean autonomous,defeated;
    private boolean linked, remoteHeat;
    private int crossingTicks,cleanTicks;
    private final int model;
    Phase phase;

    MissileFlight(int model, Aircraft target, Vec3 start, long tick) {
        this(model,target.sensorPosition(),target.getDeltaMovement(),start,tick);
    }

    MissileFlight(int model, Vec3 position, Vec3 movement, Vec3 start, long tick) {
        this.model=model;
        heat = FlightNetwork.Trail.heat(model);
        duration = MissileCard.limits(model).guidanceSeconds()*20;
        radius = MissileCard.limits(model).proximity();
        observe(position,movement,tick);
        autonomous = heat || start.distanceToSqr(sample) <= (double)ACTIVE_RANGE*ACTIVE_RANGE;
        phase = heat ? Phase.HEAT : autonomous ? Phase.ACTIVE : Phase.LINK;
    }

    private void observe(Vec3 point, Vec3 direction, long now) {
        sample = point;
        drift = direction;
        sampled = now;
    }

    Vec3 estimate(long now) { return sample.add(drift.scale(now-sampled)); }

    FlightNetwork.Guidance display(long now) {
        return heat && !remoteHeat?null:new FlightNetwork.Guidance(estimate(now),drift,linked,radiating());
    }

    void remoteRelease() {
        if(!FlightNetwork.Trail.linkedHeat(model))throw new IllegalStateException("No infrared data link");
        remoteHeat=true;
        autonomous=false;
        phase=Phase.LINK;
    }

    void atRelease(boolean hasLink) { linked=(!heat || remoteHeat) && hasLink; }

    // Before handover the last sample is the entire game track. The projectile
    // still expires at its configured lifetime, path budget or a collision.
    private boolean continuing(long now,int life) {
        if(life>duration)return false;
        // Turning on the radar does not invalidate a coasted track. Only a
        // defeated seeker or a heat-only missile has the short loss timer.
        if(!heat)return !defeated || now-sampled<=40;
        return !autonomous || (!defeated && MissileCard.limits(model).guidance()!=MissileCard.Guidance.IR)
            || now-sampled<=16;
    }

    boolean followAmmo(net.minecraft.server.level.ServerLevel level,Aircraft source,Combat.Ammo target,
                       Vec3 pos,Vec3 motion,int life) {
        long now=level.getGameTime();
        phase=Phase.COAST;
        linked=source!=null && source.isVehicle() && source.radar.linksAmmo(target);
        if(linked) {
            observe(target.pos(),target.motion(),now);
            phase=Phase.LINK;
        }
        if(estimate(now).distanceToSqr(pos)<=(double)ACTIVE_RANGE*ACTIVE_RANGE) autonomous=true;
        Vec3 line=target.pos().subtract(pos);
        if(autonomous && line.lengthSqr()<=(double)ACTIVE_RANGE*ACTIVE_RANGE && (life<6 || inField(line,motion))
                && Combat.clearTerrain(level,pos,target.pos())) {
            observe(target.pos(),target.motion(),now);
            phase=Phase.ACTIVE;
        }
        return continuing(now,life);
    }

    boolean follow(net.minecraft.server.level.ServerLevel level, Aircraft source, Aircraft target,
                   Vec3 pos, Vec3 motion, int life) {
        long now = level.getGameTime();
        phase = Phase.COAST;
        // Only the original target's current return can support a missile.
        Radar.Echo echo=(!heat || remoteHeat && !autonomous) && source!=null && source.isVehicle() ? source.radar.link(target.getUUID()) : null;
        linked=echo!=null && now-echo.tick()<=2;
        if (linked) {
            observe(echo.pos(),echo.velocity(),echo.tick());
            phase=Phase.LINK;
        }
        Vec3 estimate=estimate(now);
        if (!autonomous && !heat && estimate.distanceToSqr(pos)<=(double)ACTIVE_RANGE*ACTIVE_RANGE) autonomous=true;
        if(remoteHeat && !autonomous) {
            Vec3 line=target.sensorPosition().subtract(pos);
            double gate=MissileCard.limits(model).heatRange(line,target);
            if (line.lengthSqr()>gate*gate || !HeatSearch.contains(motion.normalize(),line,false)
                    || !Combat.clearTerrain(level,pos,target.sensorPosition())
                    || target.countermeasures.hot(target,pos,now))return continuing(now,life);
            autonomous=true;
            linked=false;
        }
        if (autonomous && (!defeated || linked)) {
            Vec3 line=target.sensorPosition().subtract(pos);
            double limit=heat?MissileCard.limits(model).heatRange(line,target):ACTIVE_RANGE;
            boolean visible=line.lengthSqr()<=limit*limit && (life<6 || inField(line,motion))
                && Combat.clearTerrain(level,pos,target.sensorPosition());
            // A flare takes a passive seeker off the aircraft. It cannot use
            // the launch platform's radar to recover the old target.
            if(heat && visible && target.countermeasures.hot(target,pos,now)) {
                defeated=true;
                drift=Vec3.ZERO;
                sample=Countermeasures.position(target.countermeasures.lastFlare(),now-target.countermeasures.lastFlare().tick());
                sampled=now;
            } else if (heat && visible) {
                observe(target.sensorPosition(),target.getDeltaMovement(),now);
                phase=Phase.HEAT;
            } else if (!heat) {
                double clutter=Countermeasures.clutter(pos,target);
                crossingTicks=visible && Countermeasures.crossing(pos,target)?crossingTicks+1:0;
                boolean masked=visible && (target.countermeasures.foil(target,pos,now)
                    || crossingTicks>=10-(int)(clutter*5));
                if (masked) defeated=true;
                if (!visible || masked || defeated && !linked) cleanTicks=0;
                else if (!defeated || ++cleanTicks>=6) {
                    cleanTicks=0;
                    defeated=false;
                    // A low return is biased below the aircraft, fading out
                    // smoothly above the game terrain band. Never load terrain.
                    double offset=clutter*(13+4*Math.sin(life*.11));
                    observe(target.sensorPosition().add(0,-offset,0),target.getDeltaMovement(),now);
                    phase=Phase.ACTIVE;
                }
            }
        } else cleanTicks=0;
        return continuing(now,life);
    }

    // Emission survives loss of the return. This read-only check cannot
    // restore guidance, update the last echo or arm the proximity fuse.
    boolean radiating() { return autonomous && !heat; }

    boolean illuminates(net.minecraft.server.level.ServerLevel level, Vec3 pos, Vec3 motion, Aircraft receiver) {
        if (!radiating()) return false;
        Vec3 line=receiver.sensorPosition().subtract(pos);
        return line.lengthSqr()<=(double)ACTIVE_RANGE*ACTIVE_RANGE && inField(line,motion)
            && Combat.clearTerrain(level,pos,receiver.sensorPosition());
    }

    private static boolean inField(Vec3 line,Vec3 motion) {
        return line.normalize().dot(motion.normalize())>.35;
    }

    boolean proximity() { return phase==Phase.HEAT || phase==Phase.ACTIVE; }

    Vec3 step(Vec3 pos, Vec3 motion, long now, int life) {
        return step(pos,motion,now,life,null);
    }

    Vec3 step(Vec3 pos, Vec3 motion, long now, int life,GameFlightPath route) {
        double height=pos.y;
        boolean shaped=route!=null && route.active();
        int age=life-FlightNetwork.Trail.ignition(model);
        double top = MissileCard.limits(model).ceiling(height);
        boolean sampled=route!=null && MotorCurve.usePlot(model);
        double speed=sampled ? MotorCurve.sampled(model,motion.length(),height,life,route)
            : MotorCurve.speed(model,motion.length(),height,life);
        if(speed<1e-6)return Vec3.ZERO;
        int end=FlightNetwork.Trail.burnout(model);
        int split=Math.max(life+1,MotorCurve.transition(model));
        double first=split>life+1?MotorCurve.boost(model,life+1):0;
        double last=end>split?MotorCurve.boost(model,split):0;
        double coast=MotorCurve.retention(model,height);
        // Estimate arrival over the remaining powered segments and unpowered
        // glide. Recompute from actual speed every tick, including after relock.
        // Aircraft already moved this tick. Align the prediction with the
        // projectile's start of tick, the same interval as contact().
        Vec3 estimate=estimate(now-1);
        Vec3 delta=estimate.subtract(pos);
        if(shaped) {
            route.update(pos,estimate,age);
            delta=delta.add(0,route.offset(),0);
        }
        Vec3 goal = delta;
        for (int i=0;i<5;i++) {
            double blocks = goal.length();
            double eta=0, v=speed;
            for(int stage=0;stage<2 && blocks>0;stage++) {
                int ticks=stage==0?split-life-1:Math.max(0,end-split);
                if(ticks==0)continue;
                double gain=stage==0?first:last;
                double ramp=Math.min(ticks,Math.max(0,(top-v)/gain));
                double peak=v+ramp*gain;
                double boosted=ramp*(v+peak)*.5;
                if(blocks<=boosted) {
                    eta+=(Math.sqrt(v*v+2*gain*blocks)-v)/gain;
                    blocks=0;
                } else {
                    double flat=Math.min(ticks-ramp,(blocks-boosted)/peak);
                    eta+=ramp+flat;
                    blocks=Math.max(0,blocks-boosted-flat*peak);
                    v=peak;
                }
            }
            if(blocks>0)eta+=coast==1?blocks/v:
                Math.log(Math.max(1e-8,1-blocks*(1-coast)/v))/Math.log(coast);
            goal = delta.add(drift.scale(Math.min(duration-life,eta)));
        }
        Vec3 ahead = motion.normalize();
        if(shaped) {
            Vec3 leaving=route.leaving(ahead,age);
            goal=leaving!=null ? leaving : route.bend(goal,estimate.add(drift),speed);
        }
        double limit=MissileCard.limits(model).load()*FlightModel.GRAVITY;
        // Low speed also reduces steering authority. No minimum cruise speed.
        double step=limit*Math.min(1,speed*speed/(18*18))/speed;
        if(shaped) step*=route.steering(age);
        // Turn the complete path tangent within one budget, including the climb.
        // Limit the angle itself even when the new track is almost perpendicular.
        Vec3 direction=goal.normalize();
        if(direction.distanceToSqr(ahead)>step*step) {
            Vec3 sideways=direction.subtract(ahead.scale(direction.dot(ahead))).normalize();
            direction=ahead.scale(Math.cos(step)).add(sideways.scale(Math.sin(step))).normalize();
        }
        double vertical=direction.y;
        if(sampled && shaped) {
            double mix=model==4 || model==5 ? 1-route.launchSpeedBlend() : 1;
            vertical-=route.expectedRise()*mix;
        }
        double actual=MotorCurve.maneuver(speed,direction.distanceToSqr(ahead),vertical,limit,top);
        return direction.scale(actual);
    }

    boolean withinRange(double distance) {
        traveled += distance;
        return traveled<=range(model);
    }

    // Test the whole tick in the moving target's local frame. A fast projectile
    // can otherwise pass completely through the hit zone between snapshots.
    double contact(Vec3 before, Vec3 after) {
        Vec3 travel = after.subtract(before);
        double fraction = Mth.clamp(-before.dot(travel)/Math.max(1.e-9,travel.lengthSqr()),0,1);
        return before.add(travel.scale(fraction)).lengthSqr()<=radius*radius ? fraction : -1;
    }
}
