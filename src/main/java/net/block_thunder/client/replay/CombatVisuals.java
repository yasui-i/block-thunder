package net.block_thunder.client.replay;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.client.FlightClient;
import net.block_thunder.client.audio.CannonAudio;
import net.block_thunder.client.audio.FlybyAudio;
import net.block_thunder.client.audio.GroundAudio;
import net.block_thunder.client.effects.FlareRibbon;
import net.block_thunder.client.effects.Plumes;
import net.block_thunder.client.effects.MissileBlast;
import net.block_thunder.client.view.Cockpit;

import net.block_thunder.network.FlightNetwork.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.ArrayDeque;
import java.util.Random;

/** Transient effects in world space. A single destruction packet also reaches distant observers. */
public final class CombatVisuals {
    private record Fragment(Vec3 velocity, double phase, int duration) {}
    private record Wreck(Burst hit, Fragment[] fragments, Wreckage body) {}
    private static final ArrayDeque<Wreck> wrecks=new ArrayDeque<>();
    private static final ArrayDeque<MissileBlast> detonations=new ArrayDeque<>();
    private static final ArrayDeque<Burst> impacts=new ArrayDeque<>();
    private static final ArrayDeque<Burst> decoys=new ArrayDeque<>();
    private static final ArrayDeque<Burst> flashes=new ArrayDeque<>();
    private static net.minecraft.client.multiplayer.ClientLevel world;
    private static final CannonAudio audio = new CannonAudio();

    private static Wreckage follow;
    public static Wreckage follow() { return follow; }
    public static void skip() {
        if(follow!=null && follow.hasPilot() && Minecraft.getInstance().getConnection()!=null
            && world==Minecraft.getInstance().level)
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(new ViewControl(follow.hit.source(),false));
        follow=null;
        ClientInbox.view=null;
    }
    public static boolean parachuting(net.minecraft.world.entity.Entity rider) {
        for(var w:wrecks)if(w.body.ejection!=null && w.body.jet.pilot()==rider.getId()
            && w.body.ejection.replaces(rider))return true;
        return false;
    }

    public static boolean destroyed(int id) {
        for (Wreck w:wrecks) if(w.hit.source()==id)return true;
        return false;
    }

    public static void tick(Minecraft mc) {
        if (mc.level!=world) {
            audio.clear(mc);
            skip();
            world=mc.level;
            wrecks.clear();
            impacts.clear();
            detonations.clear();
            flashes.clear();
            decoys.clear();
            ClientInbox.bursts.clear();
        }
        if(mc.player==null || !mc.player.isAlive() || mc.screen!=null || (follow!=null &&
            mc.player.getVehicle()!=null && mc.player.getVehicle().getId()!=follow.hit.source())) skip();
        if(world==null || mc.isPaused()) return;
        audio.tick(mc);
        long now=world.getGameTime();
        wrecks.removeIf(w -> w.body.tick(world));
        if(follow!=null) {
            boolean following=follow.showPilot(follow.ticks);
            follow.updateView(ClientInbox.view);
            // Start from the viewer's clock. The server can be far behind
            // after terrain streaming resumes on ejection.
            if(follow.hasPilot() && follow.ticks==net.block_thunder.network.FlightNetwork.VIEW_CUT-14)
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(new ViewControl(follow.hit.source(),true));
            if(follow.ticks>=follow.duration() || following && !follow.hasPilot())skip();
        }
        ClientInbox.view=null;
        detonations.removeIf(b->b.expired(now));
        impacts.removeIf(b->now-b.tick()>132);
        decoys.removeIf(b->now-b.tick()>(b.kind()==Effect.FLARE?74:42));
        flashes.removeIf(f -> now-f.tick()>20);
        while(!ClientInbox.bursts.isEmpty()) {
            Burst b=ClientInbox.bursts.removeFirst();
            if(b.kind()==Effect.MISSILE_IMPACT) {
                if(detonations.size()>=48)detonations.removeFirst();
                detonations.addLast(new MissileBlast(b,now));
                MissileCamera.impact(b,now);
                continue;
            }
            if(b.kind()==Effect.GROUND_IMPACT || b.kind()==Effect.PILOT_LANDED) {
                boolean ground=b.kind()==Effect.GROUND_IMPACT;
                for(var w:wrecks)if(w.hit.source()==b.source() && w.hit.seed()==b.seed() && w.body.intactFall()) {
                    if(ground)w.body.impact(b.pos());
                    else if(w.body.ejection!=null)w.body.ejection.landed();
                    break;
                }
                if(ground) {
                    if(impacts.size()>=64)impacts.removeFirst();
                    impacts.addLast(b);
                    GroundAudio.crash(mc,b);
                }
                continue;
            }
            if(b.kind()==Effect.LOCAL_CRASH || b.kind()==Effect.LOCAL_HIT) {
                if(mc.player!=null)FlybyAudio.damage(mc,b);
                continue;
            }
            if(b.kind()==Effect.TOUCHDOWN) {
                GroundAudio.touchdown(mc,b);
                continue;
            }
            if (b.kind()==Effect.WEAPON_KILL) {
                for (Wreck w:wrecks) if(w.hit.source()==b.source() && w.hit.tick()==b.tick())
                    MissileCamera.hit(mc,b,w.body);
                continue;
            }
            if (b.kind()==Effect.IMPACT_PASS || b.kind()==Effect.FATAL_PASS) {
                if(mc.player!=null) FlybyAudio.impact(mc,b);
                continue;
            }
            if (b.kind()==Effect.FLYBY) {
                if(mc.player!=null && mc.player.getVehicle() instanceof Aircraft a && a.getId()==b.source())
                    FlybyAudio.pass(mc,b,a.getY());
                continue;
            }
            if (b.kind()==Effect.FLARE || b.kind()==Effect.CHAFF) {
                if(decoys.size()>=128)decoys.removeFirst();
                decoys.addLast(b);
                continue;
            }
            if (b.kind()==Effect.BREAKUP || b.kind()==Effect.EJECT) {
                Wreckage previous=null;
                if(b.kind()==Effect.EJECT) {
                    var it=wrecks.iterator();
                    while(it.hasNext()) {
                        Wreck w=it.next();
                        if(w.hit.source()!=b.source())continue;
                        previous=w.body;
                        if(follow==previous)skip();
                        it.remove();
                        break;
                    }
                }
                if(wrecks.size()>=10) {
                    var it=wrecks.iterator();
                    while(it.hasNext()) {
                        var old=it.next().body;
                        if(old!=follow && !old.intactFall()) { it.remove(); break; }
                    }
                }
                Random random=new Random(b.seed());
                Fragment[] fragments=new Fragment[b.kind()==Effect.EJECT || b.breakup().cause()==net.block_thunder.aircraft.AirframeDamage.PILOT?0:4];
                for(int j=0;j<fragments.length;j++) {
                    double angle=2*Math.PI*j/fragments.length+random.nextDouble()*1.25;
                    double spread=.95+random.nextDouble()*1.85;
                    Vec3 velocity=b.velocity().scale(.58+.115*j).add(Math.cos(angle)*spread,
                        .62-j*.58+random.nextDouble()*.58,Math.sin(angle)*spread);
                    fragments[j]=new Fragment(velocity,angle,212-j*16);
                }
                var body=new Wreckage(b,previous);
                wrecks.addLast(new Wreck(b,fragments,body));
                if(mc.player!=null && mc.player.isAlive() && mc.screen==null && mc.player.getId()==body.jet.pilot()
                    && (!mc.player.isPassenger() || mc.player.getVehicle().getId()==b.source())) follow=body;
                continue;
            }
            if(b.kind()!=Effect.END) {
                if(flashes.size()>=96) flashes.removeFirst();
                flashes.addLast(b);
            }
            audio.receive(mc,b);
        }
    }

    public static void draw(RenderLevelStageEvent e,Minecraft mc) {
        if(world==null || detonations.isEmpty() && impacts.isEmpty() && flashes.isEmpty() && wrecks.isEmpty() && decoys.isEmpty()) return;
        float pt=e.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 camera=e.getCamera().getPosition();
        double time=world.getGameTime()+(double)pt;
        var buffers=mc.renderBuffers().bufferSource();
        double limit=Math.max(28,mc.options.getEffectiveRenderDistance()*10);
        if(follow!=null && follow.showPilot(follow.ticks+pt)) {
            follow.renderPilot(e.getPoseStack(),buffers,e.getCamera(),follow.ticks+pt);
            buffers.endLastBatch();
            return;
        }
        for (Wreck w:wrecks) w.body.render(e.getPoseStack(),buffers,camera,limit,w.body.ticks+pt);
        buffers.endLastBatch();
        var p=new Plumes(e.getCamera(),e.getPoseStack().last().pose(),limit);
        for(var blast:detonations)blast.draw(p,camera,time);
        for(var impact:impacts)debris(p,impact,NO_FRAGMENTS,camera,Math.max(0,time-impact.tick()));
        for (Burst b:decoys) {
            double age=time-b.tick();
            // Use the launch aircraft's interpolated clock. At flight speed, a
            // few ticks of network smoothing would put a flare ahead of the nose.
            if (mc.player!=null && mc.player.getVehicle() instanceof Aircraft jet && jet.getId()==b.source()) {
                Status state=FlightClient.status(jet);
                if (state!=null && state.velocity().lengthSqr()>.1) {
                    double delta=jet.getPosition(pt).subtract(state.origin()).dot(state.velocity())/state.velocity().lengthSqr();
                    age+=Math.clamp(state.tick()-time+delta,-6,2);
                }
            }
            if(age>0) countermeasure(p,b,camera,age);
        }
        for (Burst shot:flashes) {
            double age=Math.max(0,time-shot.tick());
            Vec3 origin=shot.pos().subtract(camera);
            if (age<2.5) {
                Vec3 flash=origin;
                if(world.getEntity(shot.source()) instanceof Aircraft a)
                    flash=a.getPosition(pt).subtract(camera).add(a.muzzleOffset(Cockpit.yaw(a,pt),Cockpit.pitch(a,pt),a.bank(pt)));
                double r=.66+.20*Math.sin(shot.seed()*4+age*3);
                Vec3 front=shot.velocity().normalize();
                p.sprite(flash,r*1.4,0x51ff8824);
                for (int i=0;i<6;i++) {
                    Vec3 flare=flash.add(front.scale(i*.14));
                    p.sprite(flare,r*(1-.11*i),0x88ffab42);
                    p.sprite(flare,r*(.54-.06*i),0xcefff3b5);
                }
                p.sprite(flash.add(0,.08*age,0),r*1.9,0x309a8275);
            }
            if(shot.seed()%3==0 && age<19) {
                Vec3 tip=origin.add(shot.velocity().scale(age)).add(0,-.01225*age*(age-1),0);
                Vec3 ray=shot.velocity().normalize();
                double r=Math.clamp(tip.length()*.0021,.15,1.1);
                for(int i=0;i<64;i++) p.sprite(tip.subtract(ray.scale(i*.25)),r*(1-i*.009),
                    ((255-i*3)<<24)|(i<24?0xfff9ca:0xff9c36));
            }
        }
        for (Wreck w:wrecks) {
            double t=w.body.ticks+pt;
            if(w.body.ejection!=null) {
                w.body.ejection.smoke(p,camera,t);
                continue;
            }
            if(w.body.intactFall())continue;
            debris(p,w.hit,w.fragments,camera,t);
            w.body.fire(p,camera,t);
        }
        buffers.endLastBatch();
    }

    private static void countermeasure(Plumes p,Burst b,Vec3 camera,double t) {
        Vec3 tip=net.block_thunder.combat.Countermeasures.position(b,t).subtract(camera);
        if (b.kind()==Effect.CHAFF) {
            if(t>36 || tip.lengthSqr()>2500*2500)return;
            Random scatter=new Random(b.seed());
            // Keep the glints centred on the shared aft track as they disperse.
            Vec3 spread=Vec3.ZERO;
            for(int k=0;k<36;k++) {
                double glint=Math.sin(k*11.3+t*.94);
                spread=(k&1)==0 ? new Vec3(scatter.nextGaussian(),scatter.nextGaussian(),scatter.nextGaussian()) : spread.scale(-1);
                int alpha=(int)((100+85*glint)*(1-t/36));
                p.shard(tip.add(spread.scale(.18+t*.085)),new Vec3(.14,glint*.11,.1),
                    new Vec3(-.065,.15,.06),alpha<<24|0xe0ebf5);
            }
            return;
        }
        FlareRibbon.draw(p,b,camera,t);
    }

    private static Vec3 path(Fragment f, double t) {
        double drag=60*(1-Math.exp(-t/60));
        return f.velocity.scale(drag).add(Math.sin(f.phase+t*.09)*t*.035,-.01225*t*t,Math.cos(f.phase+t*.08)*t*.035);
    }

    private static final Fragment[] NO_FRAGMENTS=new Fragment[0];
    private static void debris(Plumes p,Burst hit,Fragment[] fragments,Vec3 camera,double t) {
        Vec3 center=hit.pos().subtract(camera);
        if (center.lengthSqr()>18000.0*18000) return;
        double distance=center.length();
        double size=Math.clamp(distance/120,.36,1)*Math.clamp(distance/3500,1,3);
        Vec3 plume=center.add(hit.velocity().scale(1.75*(1-Math.exp(-t*.32))));
        if (t<12) {
            double hot=1-t/12;
            for(int j=0;j<23;j++) {
                double theta=j*2.4+hit.seed(),radius=(6+t*1.6)*size;
                Vec3 flame=plume.add(Math.sin(theta)*radius,Math.cos(theta*2.6)*radius,Math.cos(theta)*radius);
                p.mist(flame,(16+t*1.4)*size,((int)(248*hot)<<24)|(j%3==0?0xfff1d7:0xff8e24),theta+t*.06);
            }
            p.sprite(plume,(22+1.6*t)*size,((int)(205*hot)<<24)|0xff9129);
            for(int i=0;i<10;i++) {
                double a=hit.seed()+i*2.4;
                Vec3 v=plume.add(Math.cos(a)*t*1.2,Math.sin(a)*t,Math.sin(a*3)*t*1.2);
                p.sprite(v,(9+t)*size,((int)(226*hot)<<24)|0xff621b);
                p.sprite(v,(6+4*hot)*size,((int)(252*hot)<<24)|0xffedb4);
            }
        }
        // Small, rapidly cooling splinters separate from the primary fireball.
        if(t<39) for(int i=0;i<19;i++) {
            double a=hit.seed()+i*2.4, drift=15*(1-Math.exp(-t/15));
            Vec3 v=plume.add(hit.velocity().scale(.43*drift)).add(
                Math.cos(a)*drift*3.8, Math.sin(5*a)*drift*2-.01225*t*t,Math.sin(a)*drift*3.8);
            double fade=Math.min(1,(39-t)/14)*Math.clamp((v.length()-4)/26,0,1);
            p.sprite(v,(1.1+.37*Math.cos(a))*size,((int)(238*fade)<<24)|(t<13?0xffb545:0x282126));
        }
        if (t>=4 && t<132) {
            double fade=Math.min(1,(t-4)/10)*Math.min(1,(132-t)/72);
            fade*=Math.clamp((plume.length()-24)/48,0,1);
            for (int i=0;i<24;i++) {
                double a=hit.seed()+i*2.4;
                double r=3+Math.sqrt(t)*1.25;
                Vec3 v=plume.add(Math.cos(a)*r,Math.sin(a*1.7)*r+t*.12,Math.sin(a)*r);
                p.sprite(v,(.72+.36*Math.cos(a*3))*r*1.38,((int)(145*fade)<<24)|(t<17 && i%3==0?0x894128:0x171922));
            }
        }
        for (Fragment f:fragments) {
            double start=Math.max(0,Math.ceil((t-80)*2)*.5);
            for(double s=start;s<Math.min(t,f.duration);s+=.5) {
                double age=t-s;
                Vec3 smoke=center.add(path(f,s));
                if (smoke.y+camera.y<world.getMinBuildHeight()) continue;
                double opacity=Math.min(1,(80-age)/38)*Math.min(1,s/6);
                double radius=(2.5+.145*age)*(1+.24*Math.sin(s*2.3+f.phase)+.10*Math.cos(s*4));
                smoke=smoke.add(Math.cos(s+f.phase)*age*.037,age*(.09+.029*Math.sin(s*.97)),Math.sin(s+f.phase)*age*.024);
                opacity*=Math.clamp((smoke.length()-radius*size*2)/32,0,1);
                if(opacity>.01) p.sprite(smoke,radius*size,
                    ((int)(114*opacity)<<24)|(age<3?0xb44518:Math.sin(s*2)>0?0x1c1c24:0x10121a));
            }
            if(t>=f.duration) continue;
            Vec3 tip=center.add(path(f,t));
            if(tip.y+camera.y<world.getMinBuildHeight()) continue;
            double fade=Math.min(1,(f.duration-t)/15)*Math.clamp((tip.length()-4)/16,0,1);
            if(fade<=.01) continue;
            double pulse=1+.18*Math.cos(t*1.68+f.phase);
            Vec3 spin=new Vec3(1,0,0).zRot((float)(t*.19+f.phase)).yRot((float)(t*.12));
            Vec3 edge=new Vec3(0,0,1).yRot((float)(t*.12));
            Vec3 tail=tip.subtract(path(f,t).subtract(path(f,t-1)).normalize().scale(1.1));
            p.shard(tip,spin.scale(2.7),edge.scale(1.12),((int)(255*fade)<<24)|0x1a1721);
            p.shard(tip,spin.scale(2.2),edge.cross(spin).scale(.65),((int)(255*fade)<<24)|0x393236);
            p.sprite(tail,5.6*size*pulse,((int)(192*fade)<<24)|0xff4806);
            p.sprite(tail,2.6*size*pulse,((int)(255*fade)<<24)|0xff9b24);
            p.sprite(tail,1.5*size*pulse,((int)(255*fade)<<24)|0xffffedbf);
        }
    }

    private CombatVisuals() {}
}
