package net.block_thunder.client.audio;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.FlightModel;
import net.block_thunder.network.FlightNetwork.Engine;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;

import static net.block_thunder.network.FlightNetwork.JET_PASS_RANGE;

/** One track per remote jet. Velocity is measured in blocks per game tick. */
final class JetFlyover {
    static final int BOOM_RANGE=5000;
    private static final class Pass {
        boolean heard, boomed;
    }
    private record Track(Engine source,Vec3 ear,long tick,long received,Pass pass) {}
    private final HashMap<Integer,Track> tracks=new HashMap<>();

    void clear() {tracks.clear();}
    void prune() {tracks.values().removeIf(t->SoundPropagation.time()-t.received>16);}

    private static boolean aboard(Minecraft mc,int id) {
        return mc.player.getVehicle() instanceof Aircraft a && a.getId()==id;
    }

    // The shock is the first arrival of a continuous stretch of supersonic flight.
    // Minimize emission time + distance/c on the segment. Only its interior
    // minimum belongs to the Mach cone. An engine sample reaching the ear by
    // itself (e.g. when joining behind a receding jet) cannot cause a boom.
    record Front(Pass pass,Vec3 start,Vec3 direction,double length,double speed,
                 double slope,int ticks,int id) {
        void advance(Minecraft mc,Vec3 ear,long age) {
            if(pass.boomed)return;
            double x=ear.x-start.x,y=ear.y-start.y,z=ear.z-start.z;
            double along=x*direction.x+y*direction.y+z*direction.z;
            if(along<0)return;
            double side2=Math.max(0,x*x+y*y+z*z-along*along);
            if(side2>=BOOM_RANGE*BOOM_RANGE)return;
            double side=Math.sqrt(side2);
            double u=along-side/slope;
            if(u<0 || u>=length)return;
            double travel=age+ticks-u/speed;
            if(travel<0)return;
            Vec3 point=start.add(direction.scale(u));
            double radius=travel*FlightModel.soundSpeed((point.y+ear.y)*.5);
            if(point.distanceToSqr(ear)>radius*radius)return;
            pass.boomed=true;
            if(!aboard(mc,id))FlybyAudio.jet(mc,point.subtract(ear),Vec3.ZERO,side,true);
        }
    }

    Front update(Minecraft mc,Engine source,Vec3 ear,long tick,boolean delayed) {
        int id=source.id();
        if(source.grounded() || aboard(mc,id)) {tracks.remove(id);return null;}
        Track old=tracks.get(id);
        if(old!=null && tick<=old.tick)return null;
        long now=SoundPropagation.time();
        if(old==null || tick-old.tick>16 || now-old.received>16 || old.source.frame()!=source.frame()) {
            tracks.put(id,new Track(source,ear,tick,now,new Pass()));
            return null;
        }
        int dt=(int)(tick-old.tick);
        Vec3 step=source.pos().subtract(old.source.pos());
        Vec3 expected=source.motion().add(old.source.motion()).scale(dt*.5);
        // Never turn a teleport, a camera cut or a gap in tracking into a pass.
        if(step.distanceToSqr(expected)>Math.pow(24+expected.length()*.35,2)
                || old.ear.distanceToSqr(ear)>Math.pow(70*dt+40,2)) {
            tracks.put(id,new Track(source,ear,tick,now,new Pass()));
            return null;
        }
        Vec3 start=old.source.pos().subtract(old.ear);
        Vec3 end=source.pos().subtract(ear);
        Vec3 path=end.subtract(start);
        Pass pass=old.pass;
        if((pass.heard || pass.boomed) && start.lengthSqr()>1200*1200 && start.dot(path)<0)
            pass=new Pass();
        tracks.put(id,new Track(source,ear,tick,now,pass));
        double speed=step.length()/dt;
        if(speed<4)return null;
        double c=FlightModel.soundSpeed((source.pos().y+old.source.pos().y)*.5);
        boolean sonic=speed>c && source.motion().lengthSqr()>c*c && old.source.motion().lengthSqr()>c*c;
        double path2=path.lengthSqr(), along=-start.dot(path);
        if(path2>=16.0*dt*dt && along>0 && along<=path2) {
            double t=along/path2;
            Vec3 bearing=start.lerp(end,t);
            double distance=bearing.length();
            if(!delayed && sonic && !pass.boomed && distance<BOOM_RANGE) {
                pass.boomed=true;
                FlybyAudio.jet(mc,bearing,Vec3.ZERO,distance,true);
            }
            if(!pass.heard && distance<JET_PASS_RANGE) {
                pass.heard=true;
                Vec3 origin=old.source.pos().lerp(source.pos(),t);
                Vec3 motion=path.scale(1.0/dt);
                SoundPropagation.flyover(mc,origin,(int)Math.round((1-t)*dt),()->{
                    if(!aboard(mc,id))FlybyAudio.jet(mc,bearing,motion,distance,false);
                });
            }
        }
        return delayed && sonic && !pass.boomed
            ? new Front(pass,old.source.pos(),step.normalize(),speed*dt,speed,Math.sqrt(speed*speed/(c*c)-1),dt,id)
            : null;
    }
}
