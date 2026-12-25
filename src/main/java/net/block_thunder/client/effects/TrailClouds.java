package net.block_thunder.client.effects;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.aircraft.Attitude;
import net.block_thunder.client.render.AircraftRenderer;
import net.block_thunder.client.replay.CombatVisuals;
import net.block_thunder.client.replay.MissileCamera;
import net.block_thunder.client.view.Cockpit;
import net.block_thunder.client.view.FlightView;

import net.block_thunder.network.FlightNetwork.Atmosphere;
import net.block_thunder.network.FlightNetwork.ClientInbox;
import net.block_thunder.network.FlightNetwork.Status;
import net.block_thunder.network.FlightNetwork.Trail;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import static net.block_thunder.network.FlightNetwork.*;

/** Short client-side histories of observed exhaust positions in world space. */
public final class TrailClouds {
    static final int CONTRAIL_TICKS = 15 * 20, SMOKE_TICKS = 280;
    private static final int CLOUD_GAP=10;
    private static final Airframe[] FRAMES=Airframe.values();
    private static final Map<Integer,Long> remoteTicks=new HashMap<>();
    private static final double SMOKE_RANGE = VISUAL_RANGE;
    private static final History contrails = new History(CONTRAIL_TICKS,9_600,8_192,CLOUD_GAP);
    private static final History smoke = new History(SMOKE_TICKS,4_608,4_096,4);
    private static ClientLevel world;
    private static Status latest;
    private static Atmosphere remote;
    private static long receivedAt;
    private static long clock;

    private record Sample(Vec3 worldPos,double time,double distance) {}
    private record Segment(Sample start,Sample end,long seed) {}

    private static final class History {
        final int lifetime, segmentLimit, particleLimit, maxGap;
        final ArrayDeque<Segment> segments = new ArrayDeque<>();
        final Map<Long,Sample> tips = new HashMap<>();

        History(int lifetime,int segmentLimit,int particleLimit,int maxGap) {
            this.maxGap=maxGap;
            this.lifetime=lifetime;
            this.segmentLimit=segmentLimit;
            this.particleLimit=particleLimit;
        }

        void trim(long now) {
            while (!segments.isEmpty() && now-segments.getFirst().end.time>lifetime+1) segments.removeFirst();
            tips.values().removeIf(s->now-s.time>maxGap);
        }

        void clear() { segments.clear(); tips.clear(); }

        void sample(long key,Vec3 point,long now,double maxStep) {
            var last=tips.get(key);
            // Distinct server ticks may arrive in one client tick. Keep the
            // intervening path, even when both endpoints have the same age.
            if(last==null || now<last.time || now-last.time>maxGap || last.worldPos.distanceToSqr(point)>maxStep*maxStep) {
                tips.put(key,new Sample(point,now,0));
                return;
            }
            double length=last.worldPos.distanceTo(point);
            var here=new Sample(point,now,last.distance+length);
            tips.put(key,here);
            if(length<.2) return;
            segments.addLast(new Segment(last,here,key));
            if(segments.size()>segmentLimit) segments.removeFirst();
        }
    }

    public static void tick(Minecraft mc,Aircraft craft,Status state) {
        if(world!=mc.level) {
            world=mc.level;
            clock=0;
            latest=null;
            remote=null;
            var inbox=ClientInbox.atmosphere;
            if(world==null || inbox!=null && !world.dimension().location().equals(inbox.dimension()))
                ClientInbox.atmosphere=null;
            remoteTicks.clear();
            contrails.clear();
            smoke.clear();
        }
        if(world==null || mc.player==null || mc.isPaused())return;
        long now=++clock;
        contrails.trim(now);
        smoke.trim(now);
        if(craft!=null && world.dimensionType().hasSkyLight()) aircraft(craft,now);
        var snapshot=ClientInbox.atmosphere;
        if(snapshot!=null && snapshot!=remote && snapshot.dimension().equals(world.dimension().location())
                && (remote==null || snapshot.tick()>remote.tick())) {
            remote=snapshot;
            receivedAt=now;
            remoteTicks.values().removeIf(t->snapshot.tick()-t>CLOUD_GAP);
            for(var v:snapshot.vapor()) {
                if(craft!=null && v.id()==craft.getId() || CombatVisuals.destroyed(v.id())) continue;
                double step=remoteStep(v.id(),snapshot.tick());
                if(step==0) continue;
                if(!v.contrail()) {
                    stopAircraft(v.id());
                    continue;
                }
                // Keep world-space history on server positions even when vanilla starts/stops tracking the aircraft.
                for(int jet=0;jet<(v.frame().twinEngine()?2:1);jet++) {
                    long key=((long)v.id()<<1)|jet;
                    if((v.engines()&(1<<jet))!=0)
                        contrails.sample(key,Plumes.nozzle(v.frame(),v.pos(),v.pose(),jet),now,step);
                    else contrails.tips.remove(key);
                }
            }
            for(var s:snapshot.smoke()) {
                var tail=s.pos().subtract(s.motion().normalize().scale(FlightView.tailOffset(s.model())));
                smoke.sample(s.id(),tail,now,320);
            }
        }
        if(state==null || state==latest)return;
        latest=state;
        if(craft==null) return;
        // The optical feed is also a server measurement. It can arrive while
        // an atmosphere packet is missing or that list has reached its cap.
        // Never paint from radar memory, a guessed course or a stale snapshot.
        // FlightClient.status has already checked freshness. Clock skew on
        // join is independent of the gap between consecutive server samples.
        if(world.dimensionType().hasSkyLight()) {
            remoteTicks.values().removeIf(t->state.tick()-t>CLOUD_GAP);
            for(var b:state.contacts()) {
                if(!b.visible() || b.memory() || b.missile() || b.entity()==craft.getId()
                    || b.frame()<0 || b.frame()>=FRAMES.length || CombatVisuals.destroyed(b.entity()))continue;
                double step=remoteStep(b.entity(),state.tick());
                if(step>0) emitAircraft(b.entity(),FRAMES[b.frame()],b.pos().add(0,-Aircraft.SENSOR_Y,0),
                    new Attitude(b.yaw(),b.pitch(),b.roll()),b.velocity().length(),b.damage(),now,step);
            }
        }
        var correction=FlightView.correction(craft,state,1,0);
        for(var t:state.trails()) {
            if(!t.own()) continue;
            if(!Trail.burning(t.model(),t.life())) {
                smoke.tips.remove((long)t.id());
                continue;
            }
            var direction=t.velocity().normalize();
            var tail=FlightView.predictStore(t,correction,0).subtract(direction.scale(FlightView.tailOffset(t.model())));
            smoke.sample(t.id(),tail,now,320);
        }
    }

    // Both feeds can report the same aircraft on the same tick. Advance
    // each nozzle just once. Only bridge short gaps at plausible game speeds.
    private static double remoteStep(int id,long tick) {
        Long previous=remoteTicks.get(id);
        if(previous!=null && previous>=tick) return 0;
        remoteTicks.put(id,tick);
        if(previous==null || tick-previous>CLOUD_GAP) {
            stopAircraft(id);
            return 160;
        }
        return 40*(tick-previous)+12;
    }

    private static boolean fresh() {
        return remote!=null && clock-receivedAt<=5 && world==Minecraft.getInstance().level;
    }

    public static boolean hasSonic(int id) {
        return fresh() && remote.vapor().stream().anyMatch(v->v.id()==id && v.sonic()>0);
    }

    public static void drawRemote(Plumes plume,Vec3 camera,float partial,Aircraft local) {
        if(!fresh())return;
        double dt=Math.clamp(world.getGameTime()+partial-remote.tick(),0,3);
        double time=world.getGameTime()+partial;
        for(var v:remote.vapor()) {
            if(local!=null && v.id()==local.getId() || CombatVisuals.destroyed(v.id())) continue;
            Vec3 pos=v.pos().add(v.motion().scale(Math.clamp(time-remote.tick(),0,8)));
            Attitude attitude=v.pose();
            double strength=v.sonic()/100.0;
            if(world.getEntity(v.id()) instanceof Aircraft a && a.shouldRender(camera.x,camera.y,camera.z)) {
                pos=AircraftRenderer.renderPosition(a,partial);
                attitude=new Attitude(Cockpit.yaw(a,partial),Cockpit.pitch(a,partial),a.bank(partial));
                if(a.cloud(partial)>0) strength=a.cloud(partial);
            }
            if(v.contrail() && pos.distanceToSqr(camera)>600*600) {
                // Bridge the last network sample to the current rendered nozzle.
                // Keep extrapolation transient and out of the retained history.
                for(int engine=0;engine<2;engine++) if((v.engines()&(1<<engine))!=0) {
                    long key=((long)v.id()<<1)|engine;
                    var tip=contrails.tips.get(key);
                    if(tip==null || !Long.valueOf(remote.tick()).equals(remoteTicks.get(v.id()))) continue;
                    Vec3 end=Plumes.nozzle(v.frame(),pos,attitude,engine);
                    double gap=tip.worldPos.distanceTo(end);
                    if(gap<.2 || gap>130)continue;
                    var segment=new Segment(tip,new Sample(end,clock+partial,tip.distance+gap),key);
                    renderSegment(plume,camera,segment,clock+partial,CONTRAIL_RANGE,CONTRAIL_TICKS,false,160);
                }
            }
            if(v.sonic()>0 && camera.distanceToSqr(pos)<(double)CONTRAIL_RANGE*CONTRAIL_RANGE)
                plume.vapor(v.frame(),pos,attitude,strength,0,0,time);
        }
        for(var s:remote.smoke())
            plume.store(s.id(),s.model(),s.pos().add(s.motion().scale(dt)),s.motion(),time+s.id());
    }

    private static void aircraft(Aircraft jet,long now) {
        if(jet.grounded() || !jet.isAlive() || CombatVisuals.destroyed(jet.getId())) {
            stopAircraft(jet.getId());
            return;
        }
        emitAircraft(jet.getId(),jet.airframe(),jet.position(),jet.attitude(1),jet.speed(1),jet.damageMask(),now,160);
    }

    private static void stopAircraft(int id) {
        contrails.tips.remove((long)id<<1);
        contrails.tips.remove(((long)id<<1)|1);
    }

    private static void emitAircraft(int id,Airframe frame,Vec3 position,Attitude attitude,double speed,int damage,long now,double step) {
        if(position.y+Aircraft.SENSOR_Y<CONTRAIL_ALTITUDE || speed<3 || CombatVisuals.destroyed(id)) {
            stopAircraft(id);
            return;
        }
        for(int i=0;i<(frame.twinEngine()?2:1);i++) {
            long key=((long)id<<1)|i;
            int motor=frame.twinEngine() && i==0?AirframeDamage.MOTOR_R:AirframeDamage.MOTOR_L;
            if((damage & motor)==0) contrails.sample(key,Plumes.nozzle(frame,position,attitude,i),now,step);
            else contrails.tips.remove(key);
        }
    }

    public static void draw(Plumes plume,Vec3 camera,Vec3 look,double partial) {
        if(world==null || world!=Minecraft.getInstance().level)return;
        drawHistory(plume,camera,look,clock+partial,contrails,CONTRAIL_RANGE,false);
        drawHistory(plume,camera,look,clock+partial,smoke,SMOKE_RANGE,true);
    }

    static void liveSmoke(Plumes plume,Vec3 camera,int id,Vec3 tail) {
        var previous=smoke.tips.get((long)id);
        if(previous==null || clock-previous.time>3) return;
        double length=previous.worldPos.distanceTo(tail);
        if(length<.2 || length>260) return;
        var tip=new Sample(tail,clock,previous.distance+length);
        renderSegment(plume,camera,new Segment(previous,tip,id),clock,SMOKE_RANGE,SMOKE_TICKS,true,512);
    }

    private static void drawHistory(Plumes plume,Vec3 camera,Vec3 look,double now,History history,double limit,boolean missile) {
        int remaining=history.particleLimit;
        int own=!missile && Minecraft.getInstance().player.getVehicle() instanceof Aircraft plane ? plane.getId() : -1;
        for(var segments=history.segments.descendingIterator(); segments.hasNext() && remaining>0;) {
            var segment=segments.next();
            var a=segment.start.worldPos;
            var b=segment.end.worldPos;
            if(a.distanceToSqr(camera)>limit*limit && b.distanceToSqr(camera)>limit*limit)continue;
            if(behind(a,camera,look) && behind(b,camera,look))continue;
            boolean local=!missile && (segment.seed>>1)==own;
            remaining-=renderSegment(plume,camera,segment,local?now-1:now,limit,history.lifetime,missile,remaining);
        }
    }

    private static boolean behind(Vec3 p,Vec3 camera,Vec3 look) {
        return (p.x-camera.x)*look.x+(p.y-camera.y)*look.y+(p.z-camera.z)*look.z < -24;
    }

    private static int renderSegment(Plumes plume,Vec3 camera,Segment segment,double now,double limit,
                                     int lifetime,boolean missile,int remaining) {
        var a=segment.start;
        var b=segment.end;
        if(now<a.time || now-b.time>=lifetime) return 0;
        double duration=b.time-a.time;
        double length=b.distance-a.distance;
        double end=duration>0?Math.min(1,(now-a.time)/duration):1;
        Vec3 start=a.worldPos.subtract(camera);
        Vec3 path=b.worldPos.subtract(a.worldPos);
        double nearest=start.add(path.scale(Math.clamp(-start.dot(path)/(length*length),0,end))).length();
        if(nearest>=limit) return 0;

        double spacing=missile?.95:1.08;
        double angularSpacing=.00145;
        double detail=nearest*angularSpacing/spacing;
        long stride=Long.highestOneBit(Math.max(1,(long)detail));
        long first=((long)(a.distance/spacing)/stride)*stride;
        double endDistance=a.distance+end*length;
        Vec3 right=new Vec3(path.z,0,-path.x).normalize();
        if(right.lengthSqr()<.5) right=new Vec3(1,0,0);
        Vec3 up=path.scale(1/length).cross(right);
        boolean following=missile && MissileCamera.tracking(segment.seed);
        Vec3 focus=following?MissileCamera.focus().subtract(camera):null;
        int drawn=0;
        for(long index=first; index*spacing<endDistance && drawn<remaining; index+=stride) {
            // Space particles along the continuous distance traveled, with fixed
            // jitter inside each interval. New samples cannot relocate old puffs.
            long seed=segment.seed*0x9e3779b97f4a7c15L+index*0xd1b54a32d192ed03L;
            long bits=particleBits(seed);
            double along=(index+.18+.64*unit(bits,0))*spacing;
            if(along<a.distance || along>=endDistance) continue;
            double fraction=(along-a.distance)/length;
            double age=Math.max(0,now-a.time-duration*fraction);
            if(age>=lifetime) continue;

            Vec3 center=start.add(path.scale(fraction));
            double distance=center.length();
            double lod=index==0?1:1-smooth(distance*angularSpacing/(spacing*Long.lowestOneBit(index))-1);
            double opacity=lod*smooth((limit-distance)/(limit*.24))*smooth((distance-1.5)/4);
            double aft=following?center.distanceTo(focus):0;
            if(following) {
                // Keep fresh smoke behind the flame. It must not cover the fins
                // or fill the camera when looking straight through the exhaust.
                opacity*=smooth((distance-5)/14)*(.12+.88*smooth((aft-4)/10));
            }
            opacity*=smooth((lifetime-age)/(missile?112:CONTRAIL_TICKS*(400.0/900)));
            double strength=missile?185-62*smooth(age/190):164-57*smooth(age/420);
            int alpha=(int)(strength*opacity*(.76+.48*unit(bits,12)));
            if(alpha<2) continue;

            double spread=Math.sqrt(age);
            double width=missile?1.27+.29*spread:1.12+.19*spread;
            if(following) width*=.44+.56*smooth(aft/20);
            double angle=2*Math.PI*unit(bits,24);
            double scatter=width*(.18+.51*unit(bits,36));
            center=center.add(right.scale(scatter*Math.cos(angle))).add(up.scale(scatter*Math.sin(angle)))
                .add(age*.009,age*(missile?.022:.009),age*.005);
            // At long range a two-engine contrail used to resolve to one
            // faint pixel. Increase its minimum angular width gradually.
            double minRadius=1.34;
            if(!missile) minRadius+=1.10*smooth((distance-800)/4100)*(.68+.64*unit(bits,48));
            double radius=Math.max(width*(.79+.49*unit(bits,48)),distance*angularSpacing*minRadius);
            int shade=238+(int)(unit(bits,6)*16);
            plume.mist(center,radius,(alpha<<24)|(shade<<16)|(shade<<8)|(shade+2),angle+.027*spread);
            drawn++;
        }
        return drawn;
    }

    private static long particleBits(long seed) {
        seed=(seed^(seed>>>30))*0xbf58476d1ce4e5b9L;
        seed=(seed^(seed>>>27))*0x94d049bb133111ebL;
        return seed^(seed>>>31);
    }

    private static double unit(long bits,int offset) {
        return ((bits>>>offset)&0xfff)/4096.0;
    }

    private static double smooth(double x) {
        x=Math.clamp(x,0,1);
        return x*x*(3-2*x);
    }

    private TrailClouds() {}
}
