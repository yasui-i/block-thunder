package net.block_thunder.client.replay;

import net.block_thunder.aircraft.AbandonedFlight;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.aircraft.Attitude;
import net.block_thunder.aircraft.EjectionPath;
import net.block_thunder.client.effects.Plumes;
import net.block_thunder.client.audio.GroundAudio;
import net.block_thunder.client.render.AircraftRenderer;
import net.block_thunder.client.render.ControlSurfaces;

import com.mojang.blaze3d.vertex.PoseStack;
import net.block_thunder.network.FlightNetwork.*;
import static net.block_thunder.network.FlightNetwork.VIEW_CUT;
import static net.block_thunder.network.FlightNetwork.VIEW_END;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A short-lived local copy of the airframe. No entity, tickets, damage or targeting. */
public final class Wreckage {
    final Burst hit;
    final Ejection ejection;
    private final Vec3 velocity;
    public final Breakup jet;
    final Quaternionf orientation;
    final Vec3 center;
    final double roll;
    private double stopped=Double.POSITIVE_INFINITY;
    private final Vec3[] slide=new Vec3[100];
    private int points;
    private double floor;
    int ticks;
    public double age(float partial) { return ticks+(double)partial; }
    private boolean impacted;
    boolean intactFall() { return ejection!=null || jet.cause()==AirframeDamage.PILOT; }

    void impact(Vec3 point) {
        impacted=true;
        if(ticks<stopped) {
            land(ticks,point.y-Aircraft.SENSOR_Y);
            slide[0]=point.add(0,groundOffset()-Aircraft.SENSOR_Y,0);
        }
    }

    private LiveView previous,current;
    private int received;
    private boolean ended;
    boolean hasPilot() { return !ended && jet.report()!=null && jet.report().source()>=0; }
    int duration() { return ejection!=null?ejection.end():hasPilot()?VIEW_END:VIEW_CUT+4; }
    public boolean showPilot(double t) { return hasPilot() && current!=null && t>=VIEW_CUT; }

    void updateView(LiveView update) {
        if(!hasPilot()) return;
        if(update!=null && update.victim()==hit.source() && update.source()==jet.report().source()
                && update.tick()>=hit.tick() && (current==null || update.tick()>current.tick())) {
            if(update.frame()==null) { ended=true; return; }
            previous=current;
            current=update;
            received=ticks;
            if(previous==null || current.tick()-previous.tick()>4
                    || previous.frame().pos().distanceToSqr(current.frame().pos())>160*160)previous=current;
        }
        if(ticks>=VIEW_CUT && (current==null || ticks-received>8))ended=true;
    }

    public double dark(double t) {
        double out=Math.clamp(1-(duration()-t)/7,0,1);
        return hasPilot()?Math.max(out,Math.clamp(1-Math.abs(t-VIEW_CUT)/6,0,1)):out;
    }

    private record Pose(Vec3 pos,Attitude angles,Aircraft entity,Frame state) {}
    private Pose pilot(double t) {
        float pt=(float)Math.clamp(t-ticks,0,1);
        var level=Minecraft.getInstance().level;
        if(level!=null && level.getEntity(current.source()) instanceof Aircraft a && a.isAlive()
            && a.airframe()==jet.report().plane() && (a.getFirstPassenger()==null ||
                a.getFirstPassenger().getUUID().equals(jet.report().shooter())))
            return new Pose(a.getPosition(pt),a.attitude(pt),a,null);
        // Remote aircraft use the actual server coordinates. Interpolate one
        // tick between samples, with no local anchor or time scaling.
        var a=previous.frame();
        var b=current.frame();
        float f=(float)Math.clamp(t-received,0,1);
        return new Pose(a.pos().lerp(b.pos(),f),a.pose().blend(b.pose(),f),null,b);
    }

    public int distance(double t) {
        return showPilot(t)?(int)Math.round(pilot(t).pos.add(0,Aircraft.SENSOR_Y,0).distanceTo(hit.pos())):jet.report().distance();
    }

    void renderPilot(PoseStack pose, MultiBufferSource buffers, net.minecraft.client.Camera camera, double t) {
        Pose shot=pilot(t);
        float pt=(float)Math.clamp(t-ticks,0,1);
        Vec3 p=shot.pos.subtract(camera.getPosition());
        var f=shot.state;
        Aircraft a=shot.entity;
        pose.pushPose();
        pose.translate(p.x,p.y,p.z);
        if(a!=null) {
            AircraftRenderer.drawAircraft(a,a.airframe(),a.displayStores(),a.damageMask(),a.gear(pt),
                shot.angles.yaw(),shot.angles.pitch(),shot.angles.bank(),
                ControlSurfaces.sample(a,pt),pose,buffers,AircraftRenderer.flightLight(a),false);
        } else {
            AircraftRenderer.drawAircraft(null,jet.report().plane(),f.stores(),f.damage(),f.gear()/(float)Aircraft.GEAR_STEPS,
                shot.angles.yaw(),shot.angles.pitch(),shot.angles.bank(),
                ControlSurfaces.unpack(f.surfaces(),f.brake(),Aircraft.burnerTarget(f.throttle())),pose,buffers,AircraftRenderer.skyLight(Minecraft.getInstance().level),false);
        }
        pose.popPose();
        var atmosphere=new Plumes(camera,pose.last().pose(),128);
        if(a!=null) {
            atmosphere.vapor(a,pt,t);
            atmosphere.exhaust(a,pt,t);
        } else atmosphere.exhaust(jet.report().plane(),shot.pos,shot.angles,Aircraft.burnerTarget(f.throttle()),f.damage(),f.speed(),t,ControlSurfaces.unpack(f.surfaces(),f.brake()));
    }

    Wreckage(Burst hit,Wreckage previous) {
        this.hit=hit;
        jet=hit.breakup();
        // The server has already advanced a fatal wreck to its ejection pose.
        // Clients may have seen different numbers of ticks of the earlier replay.
        velocity=hit.velocity();
        orientation=EjectionPath.attitude(hit);
        center=EjectionPath.center(hit,orientation);
        roll=(hit.seed()&1)==0 ? -1 : 1;
        floor=jet.clearance()<0 ? -1024 : hit.pos().y-jet.clearance();
        if(previous!=null)floor=previous.floor;
        if(previous!=null && jet.clearance()==0 && previous.ticks>=previous.stopped)land(0,previous.floor);
        else if(jet.clearance()==0 || jet.cause()==AirframeDamage.CRASH)land(0,hit.pos().y-Aircraft.SENSOR_Y);
        ejection=hit.kind()==Effect.EJECT?new Ejection(this):null;
    }

    static Vec3 rotate(Quaternionf q,Vec3 v) {
        return new Vec3(q.transform(new Vector3f((float)v.x,(float)v.y,(float)v.z)));
    }
    private Vec3 flight(double t) {
        return AbandonedFlight.position(center,velocity,t);
    }
    private double groundOffset() {
        return hit.kind()==Effect.EJECT && jet.gear()==0 && jet.damage()==0 ? 2*Aircraft.SCALE : 2.10;
    }
    private void land(int time,double ground) {
        stopped=time;
        Vec3 point=flight(time);
        floor=ground;
        slide[0]=new Vec3(point.x,ground+groundOffset(),point.z);
    }
    Vec3 position(double t) {
        if(t<stopped)return flight(t);
        double age=Math.min(points,t-stopped);
        int i=(int)age;
        return slide[i].lerp(slide[Math.min(i+1,points)],age-i);
    }
    static double terrain(ClientLevel level,Vec3 p,double fallback) {
        int x=(int)Math.floor(p.x),z=(int)Math.floor(p.z);
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if(chunk==null)return fallback;
        int y=chunk.getHeight(Heightmap.Types.MOTION_BLOCKING,x&15,z&15)+1;
        return y<=level.getMinBuildHeight()?level.getMinBuildHeight()-16:y;
    }
    boolean tick(ClientLevel level) {
        ticks++;
        if(intactFall()) {
            if(ejection!=null)ejection.tick(level,ticks);
            // If the viewer changed dimensions or missed the impact packet,
            // retire the copy only after its trajectory has left the world.
            if(!impacted && flight(ticks).y<level.getMinBuildHeight()-128)impacted=true;
            return impacted && (ejection==null || ejection.finished()) && ticks>duration();
        }
        boolean airborne=ticks<stopped;
        if(airborne) {
            Vec3 p=flight(ticks);
            double ground=terrain(level,p,floor);
            if(p.y<ground+1.7)land(ticks-1,ground);
        }
        while(ticks+1-stopped>points && points<slide.length-1) {
            Vec3 previous=slide[points];
            double speed=Math.min(2.9,velocity.horizontalDistance()*Math.exp(-stopped/108));
            Vec3 delta=velocity.multiply(1,0,1).normalize().scale(speed*Math.exp(-points/17));
            Vec3 next=previous.add(delta);
            double ground=terrain(level,next,previous.y-groundOffset());
            if(ground<=level.getMinBuildHeight())ground=previous.y-groundOffset();
            slide[++points]=ground>previous.y+2?previous:new Vec3(next.x,Math.max(previous.y-1,ground+groundOffset()),next.z);
        }
        if(ticks>=stopped && ticks-stopped<90) {
            int index=Math.min(points,(int)(ticks-stopped));
            double speed=slide[index].distanceTo(slide[Math.min(points,index+1)]);
            Vec3 pos=slide[index];
            var contact=net.minecraft.core.BlockPos.containing(pos.x,pos.y-groundOffset()-.05,pos.z);
            var chunk=level.getChunkSource().getChunkNow(contact.getX()>>4,contact.getZ()>>4);
            boolean water=chunk!=null && chunk.getFluidState(contact).is(net.minecraft.tags.FluidTags.WATER);
            GroundAudio.wreck(hit.source(),pos,speed,airborne,water);
        }
        return ticks>250;
    }

    Quaternionf rotation(double t) {
        if(intactFall()) {
            double f=Math.min(t,stopped);
            return EjectionPath.rotation(orientation,roll,f);
        }
        if(t>=stopped) {
            double age=t-stopped;
            float twist=(float)(-.58*roll*(1-Math.exp(-age/28)));
            var flat=new Quaternionf().rotationYXZ((float)Math.toRadians(180-jet.yaw())+twist,
                (float)(.06*Math.sin(age*.52)*Math.exp(-age/18)),(float)(roll*.13));
            return (stopped==0?new Quaternionf(orientation):rotation(stopped-.001)).slerp(flat,(float)Math.min(1,age/10));
        }
        double r=t-7*(1-Math.exp(-t/7));
        return new Quaternionf(orientation).rotateZ((float)(roll*r*.129))
            .rotateX((float)(.31*Math.sin(r*.092)-r*.008))
            .rotateY((float)(roll*.37*Math.sin(r*.066)));
    }

    private boolean separate() { return !intactFall(); }
    void render(PoseStack pose,MultiBufferSource buffers,Vec3 camera,double limit,double t) {
        if(intactFall()) {
            if(ejection!=null)ejection.draw(pose,buffers,camera,limit,t);
            if(impacted)return;
        } else if(t>=215 || t>stopped+110)return;
        double age=t;
        double fade=intactFall()?1:Math.clamp(Math.min(215-t,stopped+110-t)/20,0,1);
        Vec3 rel=position(age).subtract(camera);
        if(rel.lengthSqr()<3 || rel.lengthSqr()>18000.0*18000)return;
        double k=Math.min(1,limit/rel.length());
        pose.pushPose();
        pose.translate(rel.x*k,rel.y*k,rel.z*k);
        float scale=(float)k*Aircraft.SCALE;
        pose.scale(scale,scale,scale);
        pose.mulPose(rotation(age));
        pose.translate(0,-2,0);
        int rgb=separate()?0xaaa49e:0xfafafa;
        AircraftRenderer.wreck(jet,separate()?0:2,((int)(255*fade)<<24)|rgb,pose,buffers,ejection==null);
        pose.popPose();
        if(!separate() || age>84)return;
        for(int side:new int[]{-1,1}) {
            if((jet.damage()&AirframeDamage.wing(side))!=0)continue;
            if(age>stopped+15)continue;
            double d=Math.max(0,age-(side*roll>0?.35:1.7));
            double travel=-31*Math.expm1(-d/31);
            double x=side*(jet.frame().twinEngine()?5.7:3.1);
            Vec3 local=new Vec3(x*Aircraft.SCALE,0,3.1*Aircraft.SCALE);
            Vec3 offset=local.add(side*travel*(1.15+side*.23),travel*(.32+side*.69),travel*.48);
            Vec3 delta=center.add(hit.velocity().scale(-49*Math.expm1(-age/49)))
                .add(rotate(orientation,offset)).add(0,-.0122625*age*age,0).subtract(camera);
            k=Math.min(1,limit/Math.max(.1,delta.length()));
            pose.pushPose();
            pose.translate(delta.x*k,delta.y*k,delta.z*k);
            scale=(float)k*Aircraft.SCALE;
            pose.scale(scale,scale,scale);
            pose.mulPose(new Quaternionf(orientation).rotateZ((float)(side*d*.23)).rotateX((float)(d*.107)));
            pose.translate(-x,-2,-3.1);
            int a=(int)(255*fade*Math.min(1,Math.min((84-age)/12,(stopped+15-age)/7)));
            AircraftRenderer.wreck(jet,side,(a<<24)|0xb4aba8,pose,buffers,true);
            pose.popPose();
        }
    }

    void fire(Plumes p,Vec3 camera,double t) {
        if(t>=215 || t>stopped+104 || camera.distanceToSqr(center)>18000.0*18000)return;
        double fade=Math.min(1,Math.min(215-t,stopped+104-t)/20);
        double spacing=position(t).distanceTo(position(Math.max(0,t-1)));
        double length=Math.min(t,Math.max(2,(t>=stopped?14:30)/Math.max(.74,spacing)));
        int engines=jet.frame().twinEngine()?2:1;
        int steps=camera.distanceToSqr(position(t))<400*400 ? 54 : 20;
        for(int engine=0;engine<engines;engine++) {
            double lateral=engines==1?0:(engine==0?-1.55:1.55);
            for(int i=steps;i>=0;i--) {
                double f=i/(double)steps, s=t-length*f;
                double wave=hit.seed()%103+engine*7+t*1.7-i*.97;
                Vec3 local=new Vec3(lateral,0,3.4+f*4).scale(Aircraft.SCALE);
                Vec3 flame=position(s).subtract(camera).add(rotate(rotation(s),local));
                double r=(.74+f*(t>=stopped?1.1:1.9))*(.9+.17*Math.sin(wave));
                flame=flame.add(Math.cos(wave)*r*.61,f*f*3+.44*Math.sin(wave*1.39)*r,Math.sin(wave)*r*.6);
                double a=fade*Math.clamp((flame.length()-r*1.7)/4,0,1)*Math.min(1,(1-f)*3);
                if(a<=.01)continue;
                p.mist(flame,r*1.69,((int)(190*a)<<24)|0xff9647,wave);
                p.sprite(flame,1.38*r,((int)(148*a)<<24)|0xff6415);
                p.sprite(flame,r*.91,((int)(225*a)<<24)|0xffb042);
                p.sprite(flame,r*.55,((int)(235*a)<<24)|0xfff2b8);
            }
            for(double s=Math.max(0,t-48);s<t-1;s+=.7) {
                double age=t-s;
                Vec3 smoke=position(s).subtract(camera).add(rotate(rotation(s),new Vec3(lateral*1.4,0,5)))
                    .add(Math.cos(s*7),age*.14,Math.sin(s*7));
                double alpha=Math.clamp((48-age)/24,0,1)*Math.clamp((smoke.length()-12)/15,0,1);
                double size=(1.85+.165*age)*(1+.15*Math.sin(s*3));
                p.mist(smoke,size*1.55,((int)(49*fade*alpha)<<24)|0x372f2d,s*1.8);
                p.sprite(smoke,size,((int)(17*fade*alpha)<<24)|0x251f20);
                if(s>=stopped && age<47) {
                    Vec3 ember=position(s).subtract(camera).add(rotate(rotation(s),new Vec3(lateral*1.55,-.53,4)));
                    double hot=(1-age/47)*fade;
                    p.mist(ember.add(0,age*.026,0),2.6+.65*Math.sin(s*7),((int)(218*hot)<<24)|0xff630c,s*3);
                    p.sprite(ember,1.24,((int)(215*hot)<<24)|0xffd082);
                }
            }
        }
    }

    public Attitude view(double t) {
        if(ejection!=null)return ejection.view(t);
        if(showPilot(t)) {
            Attitude a=pilot(t).angles;
            return new Attitude(a.yaw(),(float)Math.clamp(47+a.pitch()*.33,20,67),0);
        }
        if(t>=stopped) {
            double blend=1-Math.exp(-(t-stopped)/15);
            return new Attitude(jet.yaw()+(float)(roll*(10+25*blend)),(float)(29+28*blend),0);
        }
        float yaw=jet.yaw()+(float)(roll*(9+26*Math.sin(t*.039)));
        float pitch=(float)Math.clamp(jet.pitch()*.42+25+12*Math.sin(t*.049),-42,62);
        return new Attitude(yaw,pitch,0);
    }

    public Vec3 camera(double t) {
        if(ejection!=null)return ejection.camera(t);
        var view=view(t);
        if(showPilot(t)) {
            double distance=jet.report().plane().twinEngine()?38:31;
            return pilot(t).pos.add(0,2.55,0).subtract(view.forward().scale(distance)).add(view.up().scale(3.0));
        }
        double range=(jet.frame().twinEngine()?22:18.5)*Aircraft.SCALE;
        return position(t).subtract(view.forward().scale(range)).add(view.up().scale(1.55));
    }
}
