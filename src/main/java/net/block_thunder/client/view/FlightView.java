package net.block_thunder.client.view;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.aircraft.Attitude;
import net.block_thunder.client.FlightClient;
import net.block_thunder.client.audio.RemoteJetAudio;
import net.block_thunder.client.effects.Plumes;
import net.block_thunder.client.effects.TrailClouds;
import net.block_thunder.client.render.AircraftRenderer;
import net.block_thunder.client.render.ControlSurfaces;
import net.block_thunder.client.replay.CombatVisuals;
import net.block_thunder.client.replay.MissileCamera;
import net.block_thunder.network.FlightNetwork;

import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;

public final class FlightView {
    private static final Matrix4f clip = new Matrix4f();
    private static final Airframe[] FRAMES = Airframe.values();
    private static final java.util.List<String> MODELS = java.util.List.of("aim120","pl_12","aim9","pl10","pl12a","pl8b","r77_1","r74m2","aim120d","aim9x","mica_em","mica_ir","aim120c5","iris_t","aim120b","aim9m","magic2","r74m");
    private static Vec3 camera = Vec3.ZERO;
    private static int renderedId=-1;
    private static Vec3 ringOrigin=Vec3.ZERO;
    private static double time;
    private static FlightNetwork.Status renderedStatus;
    private static float partialTick;
    private static float tangent=.70020753f;
    public static float tangent() { return tangent; }

    public static void render(RenderLevelStageEvent event) {
        var mc = Minecraft.getInstance();
        if (mc.player==null) return;
        CombatVisuals.draw(event,mc);
        double limit = Math.max(24, mc.options.getEffectiveRenderDistance() * 10);
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var atmosphere = new Plumes(event.getCamera(),event.getPoseStack().last().pose(),limit);
        TrailClouds.draw(atmosphere,event.getCamera().getPosition(),new Vec3(event.getCamera().getLookVector()),partial);
        TrailClouds.drawRemote(atmosphere,event.getCamera().getPosition(),partial,
            mc.player.getVehicle() instanceof Aircraft local?local:null);
        if (CombatVisuals.follow()!=null) return;
        tangent=Math.abs(1f/event.getProjectionMatrix().m11());
        camera = event.getCamera().getPosition();
        clip.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        partialTick=partial;
        var ridden=mc.player.getVehicle() instanceof Aircraft a?a:null;
        boolean pilot=ridden!=null && ridden.getFirstPassenger()==mc.player;
        var moving=pilot?null:current(mc,FlightNetwork.ClientInbox.moving);
        var parked=current(mc,FlightNetwork.ClientInbox.parked);
        drawScenery(event,mc,atmosphere,limit,moving,parked,ridden);
        drawScenery(event,mc,atmosphere,limit,parked,moving,ridden);
        if (!(mc.player.getVehicle() instanceof Aircraft craft) || craft.wrecked()) return;
        renderedId=craft.getId();
        ringOrigin=event.getCamera().isDetached()?sensor(craft):camera;
        time = craft.level().getGameTime() + (double)partial;
        var pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        // Draw the local jet here even when its terrain section hasn't finished compiling.
        // The regular entity renderer handles other players' jets.
        boolean exterior=event.getCamera().getEntity()!=mc.player || event.getCamera().isDetached() || MissileCamera.active();
        boolean local=!MissileCamera.active() || craft.position().distanceToSqr(camera)<400*400;
        if (local && AircraftRenderer.claim(craft.getId(),craft.getUUID())) {
            Vec3 offset = craft.getPosition(partial).subtract(camera);
            pose.pushPose();
            pose.translate(offset.x,offset.y,offset.z);
            AircraftRenderer.drawAircraft(craft,craft.airframe(),craft.displayStores(),craft.damageMask(),craft.gear(partial),
                Cockpit.yaw(craft,partial),Cockpit.pitch(craft,partial),craft.bank(partial),
                ControlSurfaces.sample(craft,partial),pose,buffers,
                AircraftRenderer.flightLight(craft),
                !exterior);
            pose.popPose();
            if(exterior) {
                atmosphere.vapor(craft,partial,time);
                atmosphere.exhaust(craft,partial,time);
            }
            buffers.endLastBatch();
        }
        var status = renderedStatus = FlightClient.status(craft);
        if (status == null) return;
        double dt = age(status);
        for (var contact : status.contacts()) {
            if (CombatVisuals.destroyed(contact.entity()) || contact.memory() || contact.frame() >= FRAMES.length) continue;
            var real = craft.level().getEntity(contact.entity());
            if (real instanceof Aircraft other && AircraftRenderer.drawn(other)) continue;
            Vec3 rel = contact(craft,contact,dt).add(0,-Aircraft.SENSOR_Y,0).subtract(camera);
            double depth = rel.length();
            if (depth > 148000 || depth < 2 || !visible(rel)) continue;
            if (!AircraftRenderer.claim(contact.entity(),real instanceof Aircraft other?other.getUUID():null)) continue;
            // Render a camera-relative proxy at the same angular size within the local fog range.
            float scale = (float)Math.min(1, limit / depth);
            pose.pushPose();
            pose.translate(rel.x * scale, rel.y * scale, rel.z * scale);
            pose.scale(scale, scale, scale);
            float burner=real instanceof Aircraft tracked ? tracked.burner(partial) : RemoteJetAudio.burner(contact.entity());
            AircraftRenderer.drawAircraft(real instanceof Aircraft aircraft ? aircraft : null,FRAMES[contact.frame()], contact.stores(),contact.damage(), contact.gear()/(float)Aircraft.GEAR_STEPS, contact.yaw(), contact.pitch(),
                contact.roll(), ControlSurfaces.unpack(contact.surfaces(),contact.brake(),burner), pose, buffers, AircraftRenderer.skyLight(craft.level()), false);
            pose.popPose();
            if(burner>0 && depth<1400)
                atmosphere.exhaust(FRAMES[contact.frame()],camera.add(rel),new Attitude(contact.yaw(),contact.pitch(),contact.roll()),
                    burner,contact.damage(),(float)contact.velocity().length(),time,ControlSurfaces.unpack(contact.surfaces(),contact.brake(),burner));
        }
        Vec3 correction = correction(craft,status,partial,dt);
        for (var trail : status.trails()) {
            Vec3 rel = storePosition(trail,correction,dt).subtract(camera);
            if (trail.model() >= MODELS.size() || rel.length() > 200 || !visible(rel)) continue;
            Vec3 v = trail.velocity();
            pose.pushPose();
            pose.translate(rel.x, rel.y, rel.z);
            pose.mulPose(Axis.YP.rotation((float)Math.atan2(-v.x, -v.z)));
            pose.mulPose(Axis.XP.rotation((float)Math.atan2(v.y, v.horizontalDistance())));
            pose.translate(0, 0, tailOffset(trail.model()));
            pose.scale(Aircraft.SCALE,Aircraft.SCALE,Aircraft.SCALE);
            AircraftRenderer.drawStore(storeModel(trail.model()), pose, buffers, 0xf000e0);
            pose.popPose();
        }
        atmosphere.stores(status,dt,correction);
        buffers.endLastBatch();
    }

    private static FlightNetwork.Scenery current(Minecraft mc,FlightNetwork.Scenery scene) {
        if(scene==null || scene.aircraft().isEmpty() || !scene.dimension().equals(mc.level.dimension().location()))return null;
        double age=mc.level.getGameTime()+(double)partialTick-scene.tick();
        return age < -20 || age>(scene.parked()?100:12)?null:scene;
    }

    private static void drawScenery(RenderLevelStageEvent event,Minecraft mc,Plumes plume,double limit,
                                    FlightNetwork.Scenery scene,FlightNetwork.Scenery other,Aircraft ridden) {
        if(scene==null)return;
        double now=mc.level.getGameTime()+(double)partialTick;
        double age=now-scene.tick();
        var pose=event.getPoseStack();
        var buffers=mc.renderBuffers().bufferSource();
        boolean any=false;
        var state=ridden==null?null:FlightClient.status(ridden);
        for(var jet:scene.aircraft()) {
            if(ridden!=null && ridden.getUUID().equals(jet.uuid()))continue;
            // An unloaded parked snapshot has no entity ID. Prefer the newer
            // feed even when that position is outside this camera's frustum.
            if(other!=null && (other.tick()>scene.tick() || other.tick()==scene.tick() && scene.parked())
                    && other.contains(jet.uuid()))continue;
            if(jet.id()!=0 && CombatVisuals.destroyed(jet.id()))continue;
            var real=jet.id()==0?null:mc.level.getEntity(jet.id());
            if(real!=null && (!real.getUUID().equals(jet.uuid()) || real.isInvisibleTo(mc.player)))continue;
            var tracked=real instanceof Aircraft a?a:FlightClient.tracked(jet.uuid());
            if(tracked!=null && (!tracked.isAlive() || tracked.isInvisibleTo(mc.player) || AircraftRenderer.drawn(tracked)))continue;
            if(scene.parked() && duplicate(tracked==null?jet.id():tracked.getId(),state))continue;
            var frame=jet.frame();
            // Extrapolate through short gaps in the two-tick optical stream.
            // Stop before the twelve-tick expiry if the feed actually disappears.
            Vec3 pos=tracked!=null?AircraftRenderer.renderPosition(tracked,partialTick)
                :frame.pos().add(jet.motion().scale(Math.clamp(age,0,8)));
            Vec3 rel=pos.subtract(camera);
            double depth=rel.length();
            if(depth<2 || !visible(rel) || !AircraftRenderer.claim(tracked!=null?tracked.getId():jet.id(),jet.uuid()))continue;
            float scale=(float)Math.min(1,limit/depth);
            var attitude=tracked!=null?tracked.attitude(partialTick):frame.pose();
            float power=tracked!=null?tracked.burner(partialTick):Aircraft.burnerTarget(frame.throttle());
            var controls=tracked!=null?ControlSurfaces.sample(tracked,partialTick)
                :ControlSurfaces.unpack(frame.surfaces(),frame.brake(),power);
            int damage=tracked!=null?tracked.damageMask():frame.damage();
            float gear=tracked!=null?tracked.gear(partialTick):frame.gear()/(float)Aircraft.GEAR_STEPS;
            pose.pushPose();
            pose.translate(rel.x*scale,rel.y*scale,rel.z*scale);
            pose.scale(scale,scale,scale);
            AircraftRenderer.drawAircraft(tracked,jet.type(),tracked!=null?tracked.displayStores():frame.stores(),damage,gear,
                attitude.yaw(),attitude.pitch(),attitude.bank(),controls,pose,buffers,
                tracked!=null?AircraftRenderer.flightLight(tracked):AircraftRenderer.skyLight(mc.level),false);
            pose.popPose();
            any=true;
            if(power>0 && depth<1400)plume.exhaust(jet.type(),pos,attitude,power,damage,tracked!=null?tracked.speed():frame.speed(),now,controls);
        }
        if(any)buffers.endLastBatch();
    }

    private static boolean duplicate(int id,FlightNetwork.Status state) {
        if(state!=null)for(var b:state.contacts())
            if(b.entity()==id && !b.memory())return true;
        return false;
    }

    // The HUD and the world pass must use the same packet, even if a new
    // one arrives between them. Do not carry a previous ride into the HUD.
    public static FlightNetwork.Status rendered(Aircraft craft) {
        return renderedId==craft.getId() && Math.abs(craft.level().getGameTime()-time)<2 ? renderedStatus : null;
    }

    public static double age(FlightNetwork.Status state) { return Mth.clamp(time - state.tick(), 0, 3); }

    // Only the selected weapon needs aircraft-style HUD readouts. Keep all
    // projectile returns out of the aircraft model and optical contact lists.
    public static FlightNetwork.Blip radarTarget(FlightNetwork.Status state) {
        for(var b:state.contacts())
            if(b.radarSelected() && !CombatVisuals.destroyed(b.entity())) return b;
        for(var m:state.missiles()) if(m.selected() && !m.friendly() && !m.opticalOnly()) {
            Vec3 d=m.pos().subtract(state.origin().add(0,Aircraft.SENSOR_Y,0));
            int flags=FlightNetwork.Blip.RADAR | FlightNetwork.Blip.SELECTED | FlightNetwork.Blip.MISSILE;
            float closure=(float)(state.velocity().subtract(m.motion()).dot(d.normalize())*20);
            return new FlightNetwork.Blip(m.id(),m.pos(),m.motion(),0,0,(int)d.length(),flags,
                -1,0,0,0,0,-1,0,(byte)0,(byte)0,closure,0,"");
        }
        return null;
    }

    // The recorded TWS return is circled briefly as our interceptor leaves
    // the rail. This timer is local to its actual target and uses game ticks.
    public static boolean interceptCircle(FlightNetwork.Status state,FlightNetwork.Blip target) {
        if(!target.missile() || state.mode()!=FlightNetwork.SEARCH) return false;
        for(var t:state.trails()) if(t.own() && t.target()==target.entity() && !FlightNetwork.Trail.heat(t.model())
                && t.phase()!=FlightNetwork.Phase.COAST && t.life()+age(state)<22) return true;
        return false;
    }

    private static FlightNetwork.Status lastMotion;
    private static Vec3 previousVelocity;
    private static double motionStart;

    public static Vec3 velocity(Aircraft craft,FlightNetwork.Status state,float partial) {
        double now=craft.tickCount+(double)partial;
        if(state==null) {
            lastMotion=null;
            return craft.getDeltaMovement();
        }
        if(state!=lastMotion) {
            boolean reset=lastMotion==null || lastMotion.aircraftId()!=craft.getId() || now<motionStart
                || now-motionStart>5 || state.tick()<=lastMotion.tick();
            previousVelocity=reset ? state.velocity() : sampleVelocity(now);
            motionStart=now;
            lastMotion=state;
        }
        return sampleVelocity(now);
    }

    private static Vec3 sampleVelocity(double now) {
        return previousVelocity.lerp(lastMotion.velocity(),Mth.clamp((now-motionStart)/2,0,1));
    }

    // All overlays use the same position as the aircraft drawn in the world.
    // Never substitute a live entity for an old radar echo.
    public static Vec3 contact(Aircraft craft, FlightNetwork.Blip b, double dt) {
        if(!b.missile() && !b.memory() && craft.level().getEntity(b.entity()) instanceof Aircraft other
                && other.shouldRender(camera.x,camera.y,camera.z))
            return AircraftRenderer.renderPosition(other,partialTick).add(0,Aircraft.SENSOR_Y,0);
        return b.pos().add(b.velocity().scale(dt));
    }

    // A memory echo may coexist with a visual observation of the same
    // entity. Resolve it only for the world overlay, never for radar or guidance.
    public static FlightNetwork.Blip opticalFix(FlightNetwork.Status state, FlightNetwork.Blip track) {
        if(track.memory()) for(var b:state.contacts())
            if(b.entity()==track.entity() && b.visible() && !b.memory())return b;
        return track;
    }

    // The model rotates around its base. A fixed world-Y sensor offset is
    // visibly wrong for a close aircraft in a bank or inverted flight.
    public static Vec3 marker(Aircraft craft,FlightNetwork.Blip b,double dt) {
        Vec3 center=contact(craft,b,dt);
        if(b.memory() || b.frame()<0 || b.frame()>=FRAMES.length)return center;
        Attitude pose=craft.level().getEntity(b.entity()) instanceof Aircraft a
                && a.shouldRender(camera.x,camera.y,camera.z) ? a.attitude(partialTick) :
                new Attitude(b.yaw(),b.pitch(),b.roll());
        return center.add(0,-Aircraft.SENSOR_Y,0).add(pose.up().scale(
            Aircraft.SCALE*AirframeDamage.fuselageHeight(FRAMES[b.frame()])));
    }

    public static Vec3 sensor(Aircraft craft) {
        return craft.getPosition(partialTick).add(0,Aircraft.SENSOR_Y,0);
    }

    public static double halfLength(int model) {
        return switch(model) {
            case 2 -> 1.40;
            case 4 -> 59./32;
            case 10,11 -> 50./32;
            case 13,15 -> 47./32;
            case 16 -> 44./32;
            case 6,8,12,14 -> 58./32;
            case 5,7,17 -> 47./32;
            case 3,9 -> 48./32;
            default -> 1.85;
        };
    }
    public static java.util.List<String> storeModels() {return MODELS;}
    public static String storeModel(int model) {return MODELS.get(model);}
    public static double tailOffset(int model) {return Aircraft.SCALE*halfLength(model);}

    // Vanilla aircraft are interpolated behind the server. Keep the initial departure in
    // the same frame as the rendered mount and smoothly rejoin the world-space track.
    public static Vec3 correction(Aircraft plane,FlightNetwork.Status state,float partial,double dt) {
        return plane.getPosition(partial).subtract(state.origin()).subtract(state.velocity().scale(dt));
    }

    public static Vec3 storePosition(FlightNetwork.Trail trail,Vec3 correction,double dt) {
        if (trail.own() && MissileCamera.tracking(trail.id())) return MissileCamera.focus();
        return predictStore(trail,correction,dt);
    }

    public static Vec3 predictStore(FlightNetwork.Trail trail,Vec3 correction,double dt) {
        Vec3 predicted=trail.pos().add(trail.velocity().scale(dt));
        if(!trail.own()) return predicted;
        double f=Mth.clamp((trail.life()+dt-9)/17,0,1);
        return predicted.add(correction.scale(1-f*f*(3-2*f)));
    }

    private static boolean visible(Vec3 relative) {
        Vector4f p = transform(relative);
        return p.w > 0 && Math.max(Math.abs(p.x), Math.abs(p.y)) < p.w * 1.35;
    }

    public static Vector4f direction(Vec3 v) {
        return clip.transform(new Vector4f((float)v.x,(float)v.y,(float)v.z,0));
    }

    private static Vector4f transform(Vec3 v) {
        return clip.transform(new Vector4f((float)v.x, (float)v.y, (float)v.z, 1));
    }

    public record Point(double x, double y) {}

    static int ringMargin(int height) {
        return (int)Math.ceil(33*Math.max(.1,height/1440.0))+1;
    }

    // Use the last drawn camera, including actual zoom, GUI scale and roll.
    // Wait until the entire circle has left the frame before carrying it.
    static boolean ringOutside(Aircraft craft,Vec3 aim) {
        var window=Minecraft.getInstance().getWindow();
        return renderedId==craft.getId() && pointer(ringOrigin.add(aim.scale(2400)),
            window.getGuiScaledWidth(),window.getGuiScaledHeight())==null;
    }

    // Free look lets the steering circle cross the edge naturally. The normal
    // pilot view retains its inset even during keyboard turns and zoom changes.
    public static Point pointer(Vec3 target,int width,int height) {
        Vector4f p=transform(target.subtract(camera));
        int pad=ringMargin(height);
        double x=p.x*width*.5, y=-p.y*height*.5;
        if(Cockpit.looking()) {
            if(p.w<.05 || Math.abs(x)>(width*.5+pad)*p.w || Math.abs(y)>(height*.5+pad)*p.w) return null;
            return new Point(width*.5+x/p.w,height*.5+y/p.w);
        }
        double limitX=Math.max(1,width*.5-pad),limitY=Math.max(1,height*.5-pad);
        if(p.w<=0 && Math.hypot(x,y)<.01) y=1;
        double divisor=Math.max(1e-8,Math.max(p.w,Math.max(Math.abs(x)/limitX,Math.abs(y)/limitY)));
        return new Point(width*.5+x/divisor,height*.5+y/divisor);
    }

    public static Point project(Vec3 target, int width, int height) {
        Vector4f p = transform(target.subtract(camera));
        if (p.w < .05 || Math.abs(p.x) > p.w || Math.abs(p.y) > p.w) return null;
        return new Point(width * .5 * (1 + p.x / p.w), height * .5 * (1 - p.y / p.w));
    }
}
