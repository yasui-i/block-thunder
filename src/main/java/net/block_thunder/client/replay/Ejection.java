package net.block_thunder.client.replay;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.Attitude;
import net.block_thunder.aircraft.EjectionPath;
import net.block_thunder.client.audio.FlybyAudio;
import net.block_thunder.client.effects.Plumes;
import net.block_thunder.client.render.AircraftRenderer;
import net.block_thunder.client.render.PilotRenderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import static net.block_thunder.client.replay.Wreckage.rotate;

/** Local world-space animation driven by the same snapshot for spectators
 * and pilot. No entities, collision boxes or chunk tickets for the props. */
final class Ejection {
    private final Wreckage body;
    private final Seat front,rear;
    private final Vec3 up,side;
    private final double referenceGround;
    private boolean released;
    private static final RenderType CLOTH=RenderType.entityCutoutNoCull(BlockThunder.id("textures/gui/atmosphere.png"));
    private static final double TAU=2*Math.PI;
    private static final int PANELS=24;

    Ejection(Wreckage body) {
        this.body=body;
        Airframe frame=body.jet.frame();
        up=rotate(body.orientation,new Vec3(0,1,0));
        side=rotate(body.orientation,new Vec3(1,0,0));
        boolean eagle=frame==Airframe.F15EX;
        rear=frame.tandem() || eagle?new Seat(true,5,new Vec3(0,eagle?50.3/16:58.3/16,eagle?-50.8/16:-66.8/16)):null;
        front=new Seat(false,EjectionPath.delay(body.hit),new Vec3(EjectionPath.seat(frame)));
        referenceGround=body.jet.clearance()<0?Double.NaN:
            body.hit.pos().y-(body.jet.clearance()==0?Aircraft.SENSOR_Y:body.jet.clearance());
        sound(BlockThunder.CANOPY_EJECT.get(),body.hit.pos(),.76f);
    }

    int end() { return front.launch+EjectionPath.HANDOFF; }

    private void sound(SoundEvent sound,Vec3 position,float gain) {
        var mc=Minecraft.getInstance();
        if(mc.player==null)return;
        if(mc.player.getId()==body.jet.pilot())FlybyAudio.local(mc,sound,gain,0);
        else if(mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(position)<Math.pow(sound.getRange(gain),2))
            FlybyAudio.blast(mc,position,sound,gain,0);
    }

    void tick(ClientLevel level,int age) {
        front.tick(level,age);
        if(rear!=null)rear.tick(level,age);
    }

    void landed() { released=true; }
    boolean finished() { return front.done && (rear==null || rear.done); }
    boolean replaces(Entity rider) {
        return !front.done && !front.detached && !released && rider.isAlive() && !rider.isPassenger()
            && (body.ticks<end() || !rider.onGround() && !rider.isInWater());
    }

    private static double ease(double x) {
        x=Math.clamp(x,0,1);
        return x*x*(3-2*x);
    }

    private final class Seat {
        final int launch;
        final boolean aft;
        final Vec3 local;
        EjectionPath trajectory;
        boolean done, detached;
        double ground=Double.NaN;
        private AbstractClientPlayer pilot() {
            if(aft || body.jet.clearance()==0)return null;
            var mc=Minecraft.getInstance();
            return mc.level!=null && mc.level.getEntity(body.jet.pilot()) instanceof AbstractClientPlayer p?p:null;
        }

        private boolean attached(double time) {
            return time>=end() && !aft && !detached && !released && body.jet.clearance()!=0;
        }

        void tick(ClientLevel level,int t) {
            if(done)return;
            var player=pilot();
            if(!aft && player!=null && player.isPassenger() && player.getVehicle().getId()!=body.hit.source())
                detached=true;
            if(!aft && player!=null && (!player.isAlive() || player.isSpectator())) { done=true; return; }
            if(t==launch)sound(BlockThunder.SEAT_EJECT.get(),position(t),aft?.52f:.89f);
            if(t==launch+12)sound(BlockThunder.PARACHUTE_OPEN.get(),position(t),aft?.46f:.8f);
            if(t<launch+15)return;
            if(!aft && !detached && released && body.jet.clearance()!=0) { done=true; return; }
            if(!detached && player!=null) {
                // The player may have cleared a ridge above the predicted path.
                // A local terrain estimate must not end their real parachute.
                if(attached(t))done=player.onGround() || player.isInWater() || player.isFallFlying() || player.getAbilities().flying;
                return;
            }
            Vec3 point=path(t);
            if(point.y<=level.getMaxBuildHeight()+2) {
                if(Double.isNaN(ground))ground=Double.isNaN(referenceGround)?level.getMinBuildHeight()-16:referenceGround;
                ground=Wreckage.terrain(level,point,ground);
                done=point.y<=ground+1.6;
            }
        }

        Seat(boolean aft,int launch,Vec3 eye) {
            this.aft=aft;
            this.launch=launch;
            local=eye.add(0,-2,0).scale(Aircraft.SCALE);
        }
        Vec3 aboard(double t) {
            return body.position(t).add(rotate(body.rotation(t),local));
        }
        Vec3 position(double t) {
            if(aft || detached || released || t<=launch)return path(t);
            var p=pilot();
            if(p==null || p.isPassenger())return path(t);
            var live=p.getPosition((float)Math.clamp(t-body.ticks,0,1)).add(0,EjectionPath.EYE_HEIGHT,0);
            if(attached(t))return live;
            var predicted=path(t);
            double blend=ease((t-(end()-12))/12);
            // Allow extra lift over high terrain without cutting the forward glide short.
            double rise=Math.max(0,live.y-predicted.y-1);
            if(rise>0)predicted=predicted.add(0,rise*ease((t-launch)/12),0);
            // Never blend to an out-of-date player still at the abandonment point.
            if(blend==0 || live.subtract(predicted).horizontalDistanceSqr()>16*16)return predicted;
            return predicted.lerp(live,blend);
        }
        Vec3 path(double t) {
            double age=t-launch;
            if(age<=0)return aboard(t);
            if(trajectory==null) {
                trajectory=!aft && body.jet.clearance()!=0 ? EjectionPath.front(body.hit) :
                    new EjectionPath(aboard(launch),body.position(launch).subtract(body.position(launch-1)),
                        rotate(body.rotation(launch),new Vec3(aft?-.23:.23,1,0)));
            }
            return trajectory.point(age);
        }
        private Quaternionf seatRotation(double t) {
            double age=t-launch;
            var turn=new Quaternionf().rotationY((float)Math.toRadians(180-body.jet.yaw()))
                .rotateZ((float)(.1*Math.sin(age*.23)));
            return body.rotation(Math.min(launch,t)).slerp(turn,(float)ease(age/14));
        }
        void draw(PoseStack pose,MultiBufferSource buffers,Vec3 camera,double limit,double t) {
            if(done)return;
            double age=t-launch;
            Vec3 rel=position(t).subtract(camera);
            if(rel.lengthSqr()>900*900)return;
            push(pose,rel,limit);
            pose.mulPose(seatRotation(t));
            float spread=(float)ease((age-12)/9);
            if(rel.lengthSqr()>.55 || aft)
                PilotRenderer.escaped(body.jet.pilot(),pose,buffers,aft,spread);
            var out=buffers.getBuffer(CLOTH);
            if(age>=0 && age<34) {
                pose.pushPose();
                double drop=Math.max(0,age-11);
                pose.translate((aft?-1:1)*drop*.085,-.04*drop*drop,.14*drop);
                pose.mulPose(new Quaternionf().rotateX((float)(drop*.2)));
                box(out,pose.last(),0,-.48,.34,.83,1.66,.27,0xff383f45);
                box(out,pose.last(),0,-1.04,-.04,.84,.2,.83,0xff282d31);
                box(out,pose.last(),0,.11,.29,.64,.34,.37,0xff63634b);
                for(int s=-1;s<=1;s+=2) {
                    box(out,pose.last(),s*.37,-.37,.44,.08,1.48,.14,0xff7e8381);
                    box(out,pose.last(),s*.4,-.85,-.22,.08,.1,.41,0xffdfab36);
                }
                pose.popPose();
            }
            if(spread>0 && rel.lengthSqr()<500*500)parachute(out,pose.last(),spread);
            pose.popPose();
        }
        void smoke(Plumes p,Vec3 camera,double t) {
            double age=t-launch;
            if(done || age<=0 || age>=11)return;
            // Use the same interpolated seat pose as draw(). At separation the
            // motor is already off, so the falling seat never trails fire.
            Vec3 rel=position(t).subtract(camera);
            if(rel.lengthSqr()>900*900)return;
            var q=seatRotation(t);
            var mouth=rel.add(rotate(q,new Vec3(0,-1.14,-.04)));
            var down=rotate(q,new Vec3(0,-1,0));
            double thrust=ease(age/.85)*ease((11-age)/3);
            p.seatExhaust(mouth,down,thrust,age);
        }
    }

    Attitude view(double t) {
        double close=ease((t-front.launch-8)/26);
        return new Attitude(body.jet.yaw()+(float)(12+94*ease(t/end())+33*close),
            (float)(49-22*close+6*Math.sin(t*.074)),0);
    }
    Vec3 camera(double t) {
        double age=t-front.launch;
        Vec3 aim=body.position(t).lerp(front.position(t),.37+.63*ease((age+2)/10));
        if(rear!=null && age<0) {
            double a=t-rear.launch;
            aim=aim.lerp(rear.position(t),.65*ease(a/8)*(1-ease((a-9)/10)));
        }
        return aim.add(0,2.55*ease((age-9)/12),0)
            .subtract(view(t).forward().scale(26-16.8*ease((age-6)/26)));
    }
    private static void push(PoseStack pose,Vec3 rel,double limit) {
        float k=(float)Math.min(1,limit/Math.max(.01,rel.length()));
        pose.pushPose();
        pose.translate(rel.x*k,rel.y*k,rel.z*k);
        pose.scale(k,k,k);
    }
    void draw(PoseStack pose,MultiBufferSource buffers,Vec3 camera,double limit,double t) {
        if(t<29) {
            Vec3 local=front.local;
            var rel=front.aboard(0).subtract(camera).add(body.position(t).subtract(body.position(0)).scale(1-.016*t))
                .add(up.scale(1.65*t-.055*t*t)).add(side.scale(-.41*t));
            push(pose,rel,limit);
            pose.mulPose(new Quaternionf(body.orientation).rotateX((float)(-.19*t)).rotateZ((float)(.11*t)));
            pose.translate(-local.x,-local.y,-local.z);
            pose.scale(Aircraft.SCALE,Aircraft.SCALE,Aircraft.SCALE);
            // Match the wreck's model origin at t=0 before the cover rotates away.
            pose.translate(0,-2,0);
            AircraftRenderer.canopy(body.jet.frame(),pose,buffers);
            pose.popPose();
        }
        if(rear!=null)rear.draw(pose,buffers,camera,limit,t);
        front.draw(pose,buffers,camera,limit,t);
    }
    void smoke(Plumes p,Vec3 camera,double t) {
        if(t>front.launch+11)return;
        if(rear!=null)rear.smoke(p,camera,t);
        front.smoke(p,camera,t);
        if(t<12 && camera.distanceToSqr(body.position(t))<1200*1200)for(int i=0;i<8;i++) {
            var rel=front.aboard(t*.74).subtract(camera).add(side.scale(Math.sin(i*5.7)*t*.25));
            p.mist(rel.add(0,t*.12,Math.cos(i)*2),1+t*.24,((int)(96*(1-t/12))<<24)|0xb7b5af,i*.95);
        }
    }

    private static Vec3 fabric(int i,int j,double spread) {
        double a=TAU*i/(PANELS*2),theta=(j+.16)*Math.PI/10.32;
        double billow=(i&1)*.075;
        double radius=(3.15+billow)*Math.sin(theta)*spread;
        return new Vec3(Math.cos(a)*radius,(4.1+(2.24+billow)*Math.cos(theta)+billow)*(.2+.8*spread),Math.sin(a)*radius);
    }
    private static void parachute(VertexConsumer out,PoseStack.Pose p,double spread) {
        for(int i=0;i<PANELS*2;i++) {
            Vec3 a=fabric(i,0,spread),b=fabric(i+1,0,spread);
            for(int j=1;j<=5;j++) {
                Vec3 c=fabric(i+1,j,spread),d=fabric(i,j,spread);
                int paint=j==3 || j==5 ? ((i&1)==0?0xffee8a24:0xffffa738)
                    : ((i&1)==0?0xffe5e2d7:0xfffffaf2);
                quad(out,p,a,b,c,d,paint);
                a=d;b=c;
            }
            if((i&1)==0) {
                var lower=new Vec3(Math.copySign(.28,a.x),-.15,0);
                Vec3 edge=new Vec3(.013,0,.013);
                quad(out,p,lower.subtract(edge),a.subtract(edge),a.add(edge),lower.add(edge),0xffcec9bd);
                edge=new Vec3(.013,0,-.013);
                quad(out,p,lower.subtract(edge),a.subtract(edge),a.add(edge),lower.add(edge),0xffece9df);
            }
        }
    }
    private static void box(VertexConsumer out,PoseStack.Pose p,double x,double y,double z,double w,double h,double d,int color) {
        var axes=new Vec3[]{new Vec3(w/2,0,0),new Vec3(0,h/2,0),new Vec3(0,0,d/2)};
        for(int i=0;i<3;i++)for(int s=-1;s<=1;s+=2) {
            var base=new Vec3(x,y,z).add(axes[i].scale(s));
            var a=axes[(i+1)%3];var b=axes[(i+2)%3];
            quad(out,p,base.add(a).add(b),base.subtract(a).add(b),base.subtract(a).subtract(b),base.add(a).subtract(b),color);
        }
    }
    private static void quad(VertexConsumer out,PoseStack.Pose p,Vec3 a,Vec3 b,Vec3 c,Vec3 d,int color) {
        vertex(out,p,a,color);vertex(out,p,b,color);vertex(out,p,c,color);vertex(out,p,d,color);
    }
    private static void vertex(VertexConsumer out,PoseStack.Pose p,Vec3 v,int color) {
        out.addVertex(p.pose(),(float)v.x,(float)v.y,(float)v.z).setColor(color).setUv(.25f,.5f)
            .setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xf000f0).setNormal(p,0,1,0);
    }
}
