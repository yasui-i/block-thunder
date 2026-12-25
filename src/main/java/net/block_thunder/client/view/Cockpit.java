package net.block_thunder.client.view;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Attitude;
import net.block_thunder.client.FlightClient;
import net.block_thunder.client.replay.MissileCamera;
import net.block_thunder.network.FlightNetwork;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** The mouse steering target, pilot's head and airframe have separate orientations. */
public final class Cockpit {
    private static boolean looking;
    private static Vec3 priorNose;
    static boolean looking() { return looking; }
    private static float steeringYaw, steeringPitch, headYaw, headPitch, orbitYaw, orbitPitch;
    private static Attitude chase=new Attitude(0,0,0);
    private static double chaseTime;
    private static boolean manualAxes;
    private static Vec3 rate=Vec3.ZERO;
    private static int verticalDrag;
    private record Head(float side,float pitch,float roll) {
        static final Head CENTER=new Head(0,0,0);
        Head approach(Head target,float gain) {
            return new Head(side+(target.side-side)*gain,pitch+(target.pitch-pitch)*gain,roll+(target.roll-roll)*gain);
        }
    }
    private static Head viewOffset=Head.CENTER;
    private static double headTime;
    private static float freeSide,freePitch,priorBank;
    private static boolean insideLast;

    public static void reset(Aircraft craft) {
        looking=false;
        priorNose=null;
        FlightZoom.reset();
        steeringYaw=craft==null ? 0 : craft.getYRot();
        steeringPitch=craft==null ? 0 : craft.getXRot();
        chase=new Attitude(steeringYaw,steeringPitch,0);
        chaseTime=craft==null ? 0 : craft.tickCount;
        manualAxes=false;
        rate=Vec3.ZERO;
        orbitYaw=orbitPitch=0;
        verticalDrag=0;
        viewOffset=Head.CENTER;
        headTime=chaseTime;
        freeSide=freePitch=priorBank=0;
        insideLast=false;
    }

    // Chase view tilts down another 6.35 degrees. On the runway the
    // camera clears the pavement and the aim stays close to the horizon.
    private static float groundPitch(float pitch) { return Mth.clamp(pitch,-16.35f,13.65f); }

    public static boolean drag(Aircraft craft,LocalPlayer player,double dx,double dy) {
        if (MissileCamera.drag(dx,dy)) return true;
        var mc=Minecraft.getInstance();
        if (mc.screen!=null || looking || FlightClient.freeLook()
                || mc.options.getCameraType()==CameraType.THIRD_PERSON_FRONT) return false;
        if ((dx==0 && dy==0) || !Double.isFinite(dx) || !Double.isFinite(dy)) return true;
        if(craft.grounded()) {
            float yaw=player.getYRot()+(float)(dx*.15);
            float pitch=groundPitch(player.getXRot()+(float)(dy*.15));
            player.setYRot(player.yRotO=yaw);
            player.setXRot(player.xRotO=pitch);
            return true;
        }
        if (mc.options.getCameraType()==CameraType.THIRD_PERSON_BACK && Math.abs(dy)>Math.abs(dx)*1.5)
            verticalDrag=3;
        var cam=mc.gameRenderer.getMainCamera();
        Vec3 view=new Vec3(cam.getLookVector()).normalize();
        Vec3 up=new Vec3(cam.getUpVector()).normalize();
        Vec3 right=view.cross(up).normalize();
        Vec3 aim=Attitude.direction(player.getYRot(),player.getXRot());
        // Operate in screen coordinates. The vertical axis continues across the
        // zenith instead of accumulating raw pitch on a clamped player entity.
        double z=aim.dot(view), x=aim.dot(right), y=aim.dot(up);
        var window=mc.getWindow();
        double tangent=FlightView.tangent();
        double margin=FlightView.ringMargin(window.getGuiScaledHeight());
        double xMax=Math.atan(tangent*(window.getGuiScaledWidth()-2*margin)/window.getGuiScaledHeight());
        double yMax=Math.atan(tangent*(1-2*margin/window.getGuiScaledHeight()));
        double ax=Mth.clamp(Math.atan2(x,Math.max(1e-6,z)),-xMax,xMax);
        double ay=Mth.clamp(Math.atan2(y,Math.max(1e-6,z)),-yMax,yMax);
        ax=Mth.clamp(ax+Math.toRadians(dx*.15),-xMax,xMax);
        ay=Mth.clamp(ay-Math.toRadians(dy*.15),-yMax,yMax);
        Vec3 point=view.add(right.scale(Math.tan(ax))).add(up.scale(Math.tan(ay))).normalize();
        Attitude target=Attitude.of(point,up,player.getYRot());
        player.setYRot(player.yRotO=target.yaw());
        player.setXRot(player.xRotO=target.pitch());
        return true;
    }

    // Front-seat CameraPos from each vehicle, in blocks. Rotate around the same origin
    // as the mesh, including roll, before adding the interpolated world position.
    public static Vector3f seat(Aircraft craft) { return seat(craft.airframe()); }

    public static Vector3f seat(net.block_thunder.aircraft.Airframe frame) {
        return net.block_thunder.aircraft.EjectionPath.seat(frame);
    }

    public static Vec3 eye(Aircraft craft, float partial) {
        Vector3f seat=seat(craft).mul(Aircraft.SCALE);
        return craft.getPosition(partial).add(new Vec3(attitude(craft,partial).transform(seat)));
    }

    public static float yaw(Aircraft craft, float partial) {
        return craft.attitude(partial).yaw();
    }

    public static float pitch(Aircraft craft, float partial) {
        return craft.attitude(partial).pitch();
    }

    private static Quaternionf attitude(Aircraft craft, float partial) {
        return new Quaternionf().rotationYXZ(Mth.PI - yaw(craft,partial)*Mth.DEG_TO_RAD,
            -pitch(craft,partial)*Mth.DEG_TO_RAD, -craft.bank(partial)*Mth.DEG_TO_RAD);
    }

    private static Vector3f head(Aircraft craft, float partial) {
        Head offset=viewOffset;
        return attitude(craft,partial).rotateYXZ(-offset.side*Mth.DEG_TO_RAD,-offset.pitch*Mth.DEG_TO_RAD,-offset.roll*Mth.DEG_TO_RAD)
            .getEulerAnglesYXZ(new Vector3f()).mul(Mth.RAD_TO_DEG);
    }

    private static Head aimOffset(Aircraft craft,Attitude body,Vec3 aim,boolean manual) {
        Vec3 up=body.up(), nose=body.forward();
        double z=Math.max(.01,nose.dot(aim));
        double x=aim.dot(nose.cross(up)), y=aim.dot(up);
        double gain=craft.grounded()?1:manual?.22:.56;
        float side=(float)Mth.clamp(Math.toDegrees(Math.atan2(x,z))*gain,-34,34);
        float pitch=(float)Mth.clamp(-Math.toDegrees(Math.atan2(y,Math.hypot(x,z)))*gain,-32,19);
        float lean=(float)Mth.clamp(Math.sin(Math.toRadians(body.bank()))*(-11),-11,11);
        return new Head(side,pitch,lean);
    }

    // Express the pilot's gaze relative to the cabin. The steering target
    // remains in world space even when the pilot looks through a side window.
    private static void updateHead(Aircraft craft,LocalPlayer player,boolean inside,boolean manual,boolean lookChanged,float partial) {
        double now=craft.tickCount+(double)partial;
        double dt=Mth.clamp(now-headTime,0,1);
        headTime=now;
        if(!inside) {
            insideLast=false;
            viewOffset=Head.CENTER;
            return;
        }
        Attitude body=craft.attitude(partial);
        if(!insideLast)priorBank=body.bank();
        Head target;
        double response;
        if(looking) {
            if(lookChanged || !insideLast) {
                freeSide=viewOffset.side;
                freePitch=viewOffset.pitch;
            }
            float dx=Mth.wrapDegrees(player.getYRot()-headYaw);
            float dy=player.getXRot()-headPitch;
            target=new Head(Mth.clamp(freeSide+dx,-155,155),Mth.clamp(freePitch+dy,-85,70),0);
            response=.63;
        } else {
            Vec3 aim=FlightClient.freeLook() ? Attitude.direction(steeringYaw,steeringPitch) : sight(player,true);
            target=aimOffset(craft,body,aim,manual);
            response=lookChanged?.5:manual?.20:.34;
        }
        // Express the old per-tick response as exponential decay. Evaluating
        // twice at the same time (e.g. an extra render pass) adds no motion.
        float roll=(float)Mth.lerp(1-Math.pow(1-response*.28,dt),viewOffset.roll,target.roll);
        roll-=Mth.wrapDegrees(body.bank()-priorBank)*.78f;
        priorBank=body.bank();
        Head next=viewOffset.approach(target,(float)(1-Math.pow(1-response,dt)));
        viewOffset=new Head(next.side,next.pitch,Mth.clamp(roll,-25,25));
        insideLast=true;
    }

    public static void angles(ViewportEvent.ComputeCameraAngles event, Aircraft craft, LocalPlayer player) {
        float partial = (float)event.getPartialTick();
        if (insideLast) {
            var mc=Minecraft.getInstance();
            if(mc.screen==null && !mc.isPaused())updateHead(craft,player,true,manualAxes,false,partial);
            Vector3f view = head(craft,partial);
            event.setYaw(Mth.wrapDegrees(180-view.y));
            event.setPitch(-view.x);
            event.setRoll(-view.z);
        } else {
            event.setYaw(yaw(craft,partial));
            event.setPitch(pitch(craft,partial));
            event.setRoll(craft.bank(partial));
        }
    }

    // Apply only the turn of the nose. A roll about an unchanged nose, a
    // change of camera yaw, or passing through vertical must not tug the ring.
    private static void carryRing(Vec3 nose,Vec3 aim) {
        double d=1+priorNose.dot(nose);
        if(d<1e-8 || d>=2-1e-14) return;
        Vec3 axis=priorNose.cross(nose);
        Vec3 tangent=axis.cross(aim);
        Vec3 moved=aim.add(tangent).add(axis.cross(tangent).scale(1/d));
        var target=Attitude.of(moved,Vec3.ZERO,steeringYaw);
        steeringYaw=target.yaw();
        steeringPitch=target.pitch();
    }

    public static FlightNetwork.Input input(Aircraft craft, LocalPlayer player, CameraType camera, int buttons,int cursor) {
        boolean held = (buttons & FlightNetwork.LOOK) != 0;
        boolean flying = (buttons & FlightNetwork.AXES) != 0;
        if (held && !looking) {
            headYaw=steeringYaw;
            headPitch=steeringPitch;
            orbitYaw=camera==CameraType.THIRD_PERSON_BACK ? Mth.wrapDegrees(chase.yaw()-headYaw) : 0;
            orbitPitch=camera==CameraType.THIRD_PERSON_BACK ? chase.pitch()-headPitch : 0;
        }
        if (!MissileCamera.active() && looking && manualAxes && priorNose!=null) {
            Vec3 aim=Attitude.direction(steeringYaw,steeringPitch);
            if (FlightView.ringOutside(craft,aim)) carryRing(craft.attitude(1).forward(),aim);
        }
        priorNose=held?craft.attitude(1).forward():null;
        if (!held && looking) {
            player.setYRot(player.yRotO=steeringYaw);
            player.setXRot(player.xRotO=steeringPitch);
        }
        if (!held) {
            steeringYaw=player.getYRot();
            steeringPitch=player.getXRot();
        }
        if(craft.grounded()) {
            steeringPitch=groundPitch(steeringPitch);
            if(!held)player.setXRot(player.xRotO=steeringPitch);
        }
        boolean change=looking!=held;
        looking=held;
        updateHead(craft,player,camera.isFirstPerson(),flying,change,0);
        manualAxes=flying;
        if(verticalDrag>0) verticalDrag--;
        updateChase(craft,player,camera,0);
        if (camera.isFirstPerson() && held) {
            Vector3f view = head(craft,1);
            return new FlightNetwork.Input(180-view.y,-view.x,buttons,cursor,steeringYaw,steeringPitch);
        }
        if (held && camera==CameraType.THIRD_PERSON_BACK)
            return new FlightNetwork.Input(chase.yaw(),chase.pitch(),buttons,cursor,steeringYaw,steeringPitch);
        return new FlightNetwork.Input(steeringYaw,steeringPitch,buttons,cursor);
    }

    public static float distance(Aircraft plane) {
        return Aircraft.SCALE * switch (plane.airframe()) {
            case J16, SU30SM2, J15T, F15EX -> 19.8f;
            case F16C -> 16.5f;
            case J10C, RAFALE, TYPHOON -> 16f;
        };
    }

    public static Vec3 pivot(Aircraft plane, float pt, Vector3f cameraUp) {
        float center = switch (plane.airframe()) {
            case J16, SU30SM2 -> 2.2f;
            case J15T -> 1.93f;
            case J10C, TYPHOON -> 1.86f;
            case RAFALE -> 1.80f;
            case F16C, F15EX -> 2.28f;
        };
        // Orbit the fuselage, keeping space above the jet for the line of sight.
        Vec3 body = new Vec3(attitude(plane,pt).transform(new Vector3f(0,center,0)));
        return plane.getPosition(pt).add(body.scale(Aircraft.SCALE)).add(new Vec3(cameraUp).scale(distance(plane)*.103));
    }

    // Vec3.normalize() discards lengths below 1e-4. At high frame rates
    // even a continuous camera turn can be smaller than that on each frame.
    private static Vec3 withLength(Vec3 vector,double magnitude) {
        double length=vector.length();
        return length<1e-12 ? Vec3.ZERO : vector.scale(magnitude/length);
    }

    private static void updateChase(Aircraft craft,LocalPlayer player,CameraType camera,float partial) {
        double now=craft.tickCount+(double)partial;
        double dt=Mth.clamp(now-chaseTime,0,1);
        if(dt<=0)return;
        chaseTime=now;
        boolean manual=manualAxes;
        if (looking && camera==CameraType.THIRD_PERSON_BACK) {
            float pitch=Mth.clamp(player.getXRot()+orbitPitch,-90,90);
            if(craft.grounded()) {
                pitch=groundPitch(pitch);
                player.setXRot(player.xRotO=pitch-orbitPitch);
            }
            chase=new Attitude(player.getYRot()+orbitYaw,pitch,levelBank(chase.bank(),Math.cos(Math.toRadians(pitch)),dt));
            rate=Vec3.ZERO;
            return;
        }
        Vec3 nose=craft.attitude(partial).forward();
        Vec3 aim=looking || FlightClient.freeLook() ? Attitude.direction(steeringYaw,steeringPitch) : sight(player,false);
        Vec3 from=chase.forward(), up=chase.up();
        double angle=Attitude.separation(nose,aim);
        Vec3 target=aim;
        if (!craft.grounded() && angle>1e-6) {
            double lead=Math.min(angle*(manual?.42:.62),Math.toRadians(manual ? 32 : 47));
            Vec3 tangent=aim.subtract(nose.scale(nose.dot(aim)));
            if (tangent.lengthSqr()<1e-8 && nose.dot(aim)<0) tangent=up.subtract(nose.scale(nose.dot(up)));
            target=nose.scale(Math.cos(lead)).add(withLength(tangent,Math.sin(lead)));
        }
        Vec3 error=target.subtract(from.scale(target.dot(from)));
        if (error.lengthSqr()<1e-8 && target.dot(from)<0) error=up;
        double step=manual?.09:.155, damping=manual?.48:.36;
        // Integrate angular velocity in fractional ticks. Render and input use
        // the same clock, including on frames where no new packet arrived.
        double decay=Math.pow(damping,dt);
        Vec3 desired=withLength(error,Attitude.separation(from,target)*step/(1-damping));
        double limit=Math.toRadians(manual ? 3.6 : 10);
        rate=rate.subtract(from.scale(rate.dot(from)));
        Vec3 travel=desired.scale(dt).add(rate.subtract(desired).scale((decay-1)/Math.log(damping)));
        rate=desired.lerp(rate,decay);
        if(rate.lengthSqr()>limit*limit) rate=rate.normalize().scale(limit);
        double turn=Math.min(travel.length(),limit*dt);
        Vec3 to=from.scale(Math.cos(turn)).add(withLength(travel,Math.sin(turn))).normalize();
        Attitude next=Attitude.of(to,Attitude.transport(from,to,up),chase.yaw());
        // Horizon belongs to the camera. Large steering offsets must not
        // freeze inherited roll in a banked turn. Preserve continuity at the poles.
        // While dragging straight through the zenith, preserve the mouse's
        // vertical plane. Rolling it here would steer a pure pull sideways.
        boolean pulling=verticalDrag>0 && Math.abs(next.bank())>100 && angle>Math.toRadians(12);
        if(craft.grounded()) {
            chase=new Attitude(next.yaw(),groundPitch(next.pitch()),0);
            return;
        }
        chase=pulling ? next : new Attitude(next.yaw(),next.pitch(),levelBank(next.bank(),to.horizontalDistance(),dt));
    }

    private static float levelBank(float bank,double flat,double dt) {
        double strength=Mth.clamp((flat-.18)/.56,0,1);
        return Mth.approachDegrees(bank,0,(float)(strength*dt*Math.min(2.45,.26+Math.abs(bank)*.28)));
    }

    public static void chase(ViewportEvent.ComputeCameraAngles event, Aircraft craft) {
        var mc=Minecraft.getInstance();
        if(mc.player!=null && mc.screen==null && !mc.isPaused())
            updateChase(craft,mc.player,CameraType.THIRD_PERSON_BACK,(float)event.getPartialTick());
        Attitude pose=chase;
        // Rotate down in the camera frame, even while inverted.
        Vec3 up=pose.up(), f=pose.forward();
        double offset=Math.toRadians(6.35);
        Attitude view=Attitude.of(f.scale(Math.cos(offset)).subtract(up.scale(Math.sin(offset))),up,pose.yaw());
        event.setYaw(view.yaw());
        event.setPitch(view.pitch());
        event.setRoll(view.bank());
    }

    public static Vec3 sight(LocalPlayer player, boolean inside) {
        return looking ? Attitude.direction(steeringYaw,steeringPitch)
                       : Attitude.direction(player.getYRot(),player.getXRot());
    }

    public static Vec3 helmet(LocalPlayer player, boolean inside) {
        if (looking && inside) return new Vec3(Minecraft.getInstance().gameRenderer.getMainCamera().getLookVector());
        if (looking) return chase.forward();
        return sight(player,inside);
    }

    private Cockpit() {}
}
