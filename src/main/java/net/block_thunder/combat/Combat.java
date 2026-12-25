package net.block_thunder.combat;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.aircraft.EjectionPath;
import net.block_thunder.aircraft.TrainingPilot;
import net.block_thunder.missile.GameFlightPath;
import net.block_thunder.network.FlightNetwork;
import net.block_thunder.radar.ScanFrame;
import net.block_thunder.world.AircraftScenery;
import net.block_thunder.world.TerrainColumns;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.chunk.LevelChunk;
import java.util.ArrayList;
import java.util.Comparator;
import static net.block_thunder.network.FlightNetwork.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public @EventBusSubscriber(modid = BlockThunder.ID)
final class Combat {
    private static final Map<ServerLevel, Combat> LEVELS = new HashMap<>();
    private static final int MAX_SHOTS = 128;

    private final Set<Aircraft> aircraft = new LinkedHashSet<>();
    private final Set<GroundRadar.Receiver> stations = new LinkedHashSet<>();
    private final Set<Entity> airDefense = new LinkedHashSet<>();
    private final Set<UUID> activeSeekers = new HashSet<>();
    private final Set<Entity> otherMissiles = new LinkedHashSet<>();
    private static final TagKey<EntityType<?>> MISSILES=TagKey.create(Registries.ENTITY_TYPE,BlockThunder.id("radar_missiles"));
    private static final TagKey<EntityType<?>> AIR_LAUNCHED=TagKey.create(Registries.ENTITY_TYPE,BlockThunder.id("air_launched_missiles"));
    static final TagKey<EntityType<?>> SURFACE=TagKey.create(Registries.ENTITY_TYPE,BlockThunder.id("surface_missiles"));
    private final ExternalMissiles external=new ExternalMissiles();
    private final AirDefenseRadar defenseRadar=new AirDefenseRadar();
    private final Set<Shot> shots = new LinkedHashSet<>();
    private Set<ServerPlayer> atmosphereViewers=Set.of();
    private final AircraftScenery scenery=new AircraftScenery();
    private int serial;
    private final Cannon cannon = new Cannon();
    private record Watch(int victim,int source,FlightRecord.Credit credit,long start,boolean streaming) {}
    private final Map<UUID,Watch> watches=new HashMap<>();
    private record Parachute(int source,int seed,Vec3 start) {}
    private final Map<UUID,Parachute> descending=new HashMap<>();

    public static void training(ServerPlayer player,Aircraft host,Training request) {
        var level=player.serverLevel();
        var combat=LEVELS.get(level);
        if(combat==null || !player.isAlive() || player.isSpectator() || host.isTrainingTarget())return;
        if(!player.isCreative() && !player.hasPermissions(2) && !level.getServer().isSingleplayerOwner(player.getGameProfile())) {
            trainingMessage(player,"denied");
            return;
        }
        long now=level.getGameTime();
        if(request.distance()!=0 && (!Airframe.AVAILABLE.contains(request.frame()) || !TARGET_RANGES.contains(request.distance())))return;
        if(request.distance()!=0 && !host.trainingReady(now)){trainingMessage(player,"wait");return;}
        Aircraft old=null;
        int count=0;
        for(Aircraft craft:combat.aircraft)if(craft.isTrainingTarget() && craft.isAlive()){
            count++;
            if(craft.trainedBy(player.getUUID()))old=craft;
        }
        if(request.distance()==0) {
            if(old!=null)old.discard();
            trainingMessage(player,old==null?"empty":"removed");
            return;
        }
        if(old==null && count>=16){trainingMessage(player,"full");return;}
        host.delayTraining(now);
        var target=TrainingPilot.create(player,host,request);
        if(target==null || !level.addFreshEntity(target)){
            if(target!=null)combat.aircraft.remove(target);
            trainingMessage(player,"failed");
            return;
        }
        if(old!=null)old.discard();
        trainingMessage(player,"ready",target.airframe().name,request.distance(),Math.round(target.getY()));
    }

    private static void trainingMessage(ServerPlayer player,String key,Object... args) {
        player.displayClientMessage(net.minecraft.network.chat.Component.translatable("training.block_thunder."+key,args),true);
    }

    // The client can only start or cancel its own pending view. It never
    // supplies the attacker and cannot extend the server's expiration time.
    public static void controlView(ServerPlayer viewer,int victim,boolean start) {
        var combat=LEVELS.get(viewer.serverLevel());
        if(combat==null)return;
        var watch=combat.watches.get(viewer.getUUID());
        if(watch==null || watch.victim!=victim)return;
        if(!start)combat.watches.remove(viewer.getUUID());
        else if(!watch.streaming)combat.watches.put(viewer.getUUID(),
            new Watch(watch.victim,watch.source,watch.credit,watch.start,true));
    }

    private void updateViews(ServerLevel level) {
        long now=level.getGameTime();
        watches.entrySet().removeIf(entry->{
            Watch watch=entry.getValue();
            long age=now-watch.start;
            var viewer=level.getServer().getPlayerList().getPlayer(entry.getKey());
            if(viewer==null || viewer.level()!=level || !viewer.isAlive() || viewer.isPassenger() && viewer.getVehicle().getId()!=watch.victim
                    || age<0 || age>VIEW_END+2)return true;
            var plane=watch.credit.live(level,viewer);
            if(plane==null || plane.getId()!=watch.source) {
                PacketDistributor.sendToPlayer(viewer,new LiveView(watch.victim,watch.source,now,null));
                return true;
            }
            if(watch.streaming)
                PacketDistributor.sendToPlayer(viewer,new LiveView(watch.victim,watch.source,now,Frame.of(plane)));
            return false;
        });
    }

    static void station(ServerLevel level, GroundRadar.Receiver emitter, boolean loaded) {
        if (loaded) LEVELS.computeIfAbsent(level, ignored -> new Combat()).stations.add(emitter);
        else if (LEVELS.get(level) != null) LEVELS.get(level).stations.remove(emitter);
    }

    @SubscribeEvent
    static void loaded(LevelEvent.Load event) {
        if(event.getLevel() instanceof ServerLevel level && !AircraftScenery.parking(level).empty())
            LEVELS.computeIfAbsent(level,ignored->new Combat());
    }

    // An integrated server can remove a guest before their connection closes.
    // PlayerList saves the mounted player after this event, so only mark the
    // pending departure here and leave the actual removal to PlayerList.
    @SubscribeEvent
    static void leaving(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        if(event.getEntity() instanceof ServerPlayer player && player.getVehicle() instanceof Aircraft plane
                && Aircraft.coasting(player))plane.beginLogout();
    }

    @SubscribeEvent
    static void joined(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Entity entity=event.getEntity();
        if (entity instanceof Aircraft craft) {
            var combat=LEVELS.computeIfAbsent(level, ignored -> new Combat());
            combat.aircraft.add(craft);
            combat.scenery.join(level,craft);
        } else {
            var type=BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            if (isAirDefense(type)) LEVELS.computeIfAbsent(level, ignored -> new Combat()).airDefense.add(entity);
            else if (entity.getType().is(MISSILES)) LEVELS.computeIfAbsent(level, ignored -> new Combat()).otherMissiles.add(entity);
        }
    }

    @SubscribeEvent
    static void left(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            Combat combat = LEVELS.get(level);
            if (combat == null) return;
            if (event.getEntity() instanceof Aircraft craft) {
                combat.aircraft.remove(craft);
                if(craft.isTrainingTarget())for(var observer:combat.aircraft)
                    observer.radar.destroyed(craft.getUUID(),level.getGameTime());
                combat.scenery.leave(level,craft);
            }
            else {
                combat.airDefense.remove(event.getEntity());
                combat.otherMissiles.remove(event.getEntity());
            }
        }
    }

    // Read only the three launcher projectile IDs and saved seeker state used by
    // Create Fire Control 1.0.5.1. No class dependency or level-wide entity scan.
    static boolean isAirDefense(net.minecraft.resources.ResourceLocation type) {
        return type!=null && type.getNamespace().equals("mianbaos_modernwarfare") && switch(type.getPath()) {
            case "antiairmissiletanshe","portableantiairmissiletanshe","portableantiairmissiletanshe_2" -> true;
            default -> false;
        };
    }

    // Game tracks are indexed on the server and do not depend on vanilla client tracking.
    record Ammo(Shot shot, Entity entity, boolean surface,ExternalMissiles.Track virtual) {
        Ammo(Entity entity,boolean surface) {
            this(null,entity,surface || entity.getPersistentData().getBoolean("CreateFireControlAaGuided")
                || entity.getPersistentData().getBoolean("CreateFireControlDisplayGuided"),null);
        }
        UUID id() { return virtual!=null?virtual.id:shot!=null?shot.id:entity.getUUID(); }
        int displayId() { return virtual!=null?virtual.serial:shot!=null?-shot.serial:entity.getId(); }
        Vec3 pos() { return virtual!=null?virtual.pos:shot!=null?shot.pos:entity.position(); }
        Vec3 motion() { return virtual!=null?virtual.motion:shot!=null?shot.motion:entity.getDeltaMovement(); }
        Vec3 previous() { return virtual!=null?virtual.previous:shot!=null?shot.previous:new Vec3(entity.xo,entity.yo,entity.zo); }
        boolean active() {
            if(virtual!=null) return virtual.alive;
            return shot!=null?!shot.ended:entity.isAlive() && motion().lengthSqr()>1e-6;
        }
        boolean airLaunched() {
            if(surface) return false;
            if(shot!=null) return true;
            if(entity==null) return false;
            if(entity.getPersistentData().getBoolean("CreateFireControlAircraftGuided")) return true;
            if(entity instanceof Projectile p && p.getOwner()!=null) {
                var owner=p.getOwner();
                if(owner instanceof Aircraft || owner.getVehicle() instanceof Aircraft) return true;
            }
            return entity.getType().is(AIR_LAUNCHED);
        }
        boolean friendly(ServerPlayer pilot,UUID plane) {
            if (shot!=null) return shot.friendly(pilot,plane);
            Entity owner=entity instanceof Projectile p?p.getOwner():null;
            if(owner!=null && owner.getFirstPassenger() instanceof ServerPlayer rider) owner=rider;
            return owner!=null && (owner==pilot || owner.getUUID().equals(plane) || pilot.isAlliedTo(owner));
        }
    }

    private List<Ammo> ammo(ServerLevel level) {
        var list=new ArrayList<Ammo>(shots.size()+airDefense.size()+otherMissiles.size());
        for (var s:shots) list.add(new Ammo(s,null,false,null));
        for (var e:airDefense) list.add(new Ammo(e,true));
        for (var e:otherMissiles) list.add(new Ammo(e,e.getType().is(SURFACE)));
        external.append(level,list);
        return list;
    }

    private void reportAirDefense(Aircraft receiver,Entity missile,long now) {
        if (!missile.isAlive() || missile.level()!=receiver.level()) return;
        var data=missile.getPersistentData();
        boolean display=data.getBoolean("CreateFireControlDisplayGuided");
        if (!display && !data.getBoolean("CreateFireControlAaGuided")
                || data.getBoolean("CreateFireControlAircraftGuided")
                || data.getBoolean("CreateFireControlOrdinaryAaGuided")
                || data.getBoolean("CreateFireControlIntercepted")
                || data.getBoolean("CreateFireControlCountermeasureDecoyed")) return;
        var contact=data.getCompound("CreateFireControlDisplayContact");
        if (display && contact.getBoolean("Missile")) return; // fired at other ordnance
        var seeker=data.getCompound("CreateFireControlActiveRadarSeeker");
        boolean locked=seeker.getBoolean("Locked");
        if (locked) {
            // Never reinterpret an expired lock as a new launch.
            if (!seeker.hasUUID("Target") || !seeker.contains("Tick")) return;
            activeSeekers.add(missile.getUUID());
            long age=now-seeker.getLong("Tick");
            if (age<0 || age>2 || !targeted(receiver,seeker.getUUID("Target"))) return;
        } else {
            // Fire Control seeds memory with the launch cue before the first
            // return. Its timestamp alone cannot distinguish a launch from a
            // lost lock. Never fall back to the launch cue after handoff.
            if (activeSeekers.contains(missile.getUUID())) return;
            var cue=display?contact:data;
            String key=display?"Id":"CreateFireControlAaTarget";
            if (!cue.hasUUID(key) || !targeted(receiver,cue.getUUID(key))) return;
            if (seeker.hasUUID("Target") && !targeted(receiver,seeker.getUUID("Target"))) return;
        }
        receiver.radar.warn(receiver,missile.getUUID(),locked?Source.SAM:Source.ADS,missile.position(),true);
    }

    private static boolean targeted(Aircraft receiver,UUID id) {
        return id.equals(receiver.getUUID()) || receiver.getFirstPassenger()!=null
            && id.equals(receiver.getFirstPassenger().getUUID());
    }

    @SubscribeEvent
    static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) LEVELS.remove(level);
    }

    @SubscribeEvent
    static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Combat combat = LEVELS.get(level);
        if (combat == null) return;
        if (!combat.watches.isEmpty()) combat.updateViews(level);
        if (!combat.descending.isEmpty()) combat.descending.entrySet().removeIf(entry->{
            var chute=entry.getValue();
            var entity=level.getEntity(entry.getKey());
            if(!(entity instanceof ServerPlayer p) || !p.isAlive() || p.isPassenger()
                    || p.onGround() || p.isInWater() || p.isFallFlying() || p.getAbilities().flying) {
                finish(level,chute.start,new Burst(Effect.PILOT_LANDED,chute.source,
                    entity==null?chute.start:entity.position(),Vec3.ZERO,level.getGameTime(),chute.seed));
                return true;
            }
            // Keep only this descent safe. Keep other sources of slow falling intact.
            p.resetFallDistance();
            var effect=net.minecraft.world.effect.MobEffects.SLOW_FALLING;
            var active=p.getEffect(effect);
            if(active==null || !active.isInfiniteDuration() && active.getDuration()<=4 && active.getAmplifier()==0 && !active.isVisible())
                p.addEffect(new net.minecraft.world.effect.MobEffectInstance(effect,20,0,false,false,false));
            return false;
        });
        var candidates = List.copyOf(combat.aircraft);
        if ((level.getGameTime() & 1)==0) combat.scenery.update(level,candidates);
        if ((level.getGameTime() & 3)==0) combat.updateEngines(level,candidates,level.getGameTime());
        if (combat.aircraft.isEmpty() && combat.shots.isEmpty()) {
            combat.activeSeekers.clear();
            if(!combat.atmosphereViewers.isEmpty()) combat.updateAtmosphere(level,List.of(),level.getGameTime(),null);
            return;
        }
        var ammo=combat.ammo(level);
        if (!combat.activeSeekers.isEmpty()) {
            Set<UUID> live=new HashSet<>();
            for (var m:ammo) if (m.surface && m.entity!=null && m.entity.isAlive()) live.add(m.id());
            combat.activeSeekers.retainAll(live);
        }
        var sites=combat.defenseRadar.active(level);
        for (Aircraft craft : candidates) {
            craft.countermeasures.tick(level,craft);
            craft.radar.beginTick();
        }
        for (Aircraft craft : candidates) {
            if (craft.getFirstPassenger() instanceof ServerPlayer pilot) craft.radar.tick(level, craft, candidates, combat, ammo, pilot);
            else if(craft.isTrainingTarget())craft.radar.trainingSweep(level,craft,candidates);
        }
        for (Aircraft receiver : candidates) {
            if (!(receiver.getFirstPassenger() instanceof ServerPlayer pilot)) continue;
            for (Aircraft source : candidates) {
                if (source==receiver) continue;
                Source threat=source.radar.threatTo(source,receiver.getUUID());
                if (threat!=null) {
                    var emitter=source.getFirstPassenger();
                    boolean friendly=emitter!=null && pilot.isAlliedTo(emitter);
                    receiver.radar.warn(receiver,source.getUUID(),threat,source.sensorPosition(),false,friendly,source.airframe());
                }
            }
            for (var emitter : combat.stations) emitter.detect(level, receiver);
            for (var site:sites) site.detect(receiver,pilot);
            for (var m:ammo) {
                if (m.surface && m.entity!=null && !m.friendly(pilot,receiver.getUUID()))
                    combat.reportAirDefense(receiver,m.entity,level.getGameTime());
            }
        }
        var launchUpdates = new HashSet<UUID>();
        for (Iterator<Shot> it = combat.shots.iterator(); it.hasNext();) {
            var shot = it.next();
            if (shot.ended || !shot.advance(level, candidates)) {
                launchUpdates.add(shot.owner);
                shot.ended=true;
                it.remove();
            }
            // Send the rail position and actual ignition even between regular status updates.
            else if (shot.life==0 || shot.life==Trail.ignition(shot.model))
                launchUpdates.add(shot.owner);
        }
        combat.cannon.tick(level,candidates,ammo);
        combat.shots.removeIf(s->s.ended);
        long time = level.getGameTime();
        // Send short transonic bursts even if they fall between the regular samples.
        boolean effects=(time&1)==0 || candidates.stream().anyMatch(a->a.sonicDensity()>0);
        // Both feeds below use the exact same pilot -> projectile ray, after
        // all weapons and hits have resolved. Never reuse it on another tick,
        // for a reverse ray, or in simulation and collision code.
        var smokeChecks=effects && !combat.shots.isEmpty()?new java.util.IdentityHashMap<ServerPlayer,SmokeChecks>():null;
        if(effects)combat.updateAtmosphere(level,candidates,time,smokeChecks);
        var nearby=new ArrayList<Shot>(combat.shots.size());
        for (Aircraft craft : candidates) {
            if (((time + craft.getId()) % 2 == 0 || launchUpdates.contains(craft.getUUID()))
                    && craft.getFirstPassenger() instanceof ServerPlayer pilot) {
                var trails = new ArrayList<Trail>();
                Vec3 eye=craft.sensorPosition();
                var checks=smokeChecks==null?null:smokeChecks.get(pilot);
                nearby.clear();
                for(Shot s:combat.shots) {
                    double d=s.pos.distanceToSqr(eye);
                    if(craft.getUUID().equals(s.owner) || d<=180*180 ||
                            d<(double)VISUAL_RANGE*VISUAL_RANGE && Trail.burning(s.model,s.life))nearby.add(s);
                }
                nearby.sort(Comparator.comparingDouble(s ->
                    craft.getUUID().equals(s.owner) ? -1 : s.pos.distanceToSqr(craft.position())));
                for (Shot shot : nearby) {
                    boolean own = craft.getUUID().equals(shot.owner) && shot.firedBy.equals(pilot.getUUID());
                    double distance=shot.pos.distanceToSqr(eye);
                    boolean visible=!own && distance<(double)VISUAL_RANGE*VISUAL_RANGE
                        && Trail.burning(shot.model,shot.life)
                        && (checks==null || !checks.eye.equals(eye)?clearTerrain(level,eye,shot.pos):checks.visible(level,shot));
                    if (!own && !visible && distance > 180*180) continue;
                    trails.add(new Trail(shot.pos, shot.motion, shot.model, own, own ? shot.targetId : 0,
                        shot.serial, shot.life, shot.phase(),visible,shot.friendly(pilot,craft.getUUID()),
                        own?shot.flight.display(time):null));
                    if (trails.size() == FlightNetwork.MAX_SHOTS) break;
                }
                PacketDistributor.sendToPlayer(pilot, craft.radar.status(craft,time,List.copyOf(trails),candidates,pilot,
                    combat.external.visible(level,craft,pilot,ammo)));
            }
        }
    }

    private final Set<UUID> engineListeners=new HashSet<>();

    // Closest point on a missile's relative path this tick.
    static Vec3 crossing(Vec3 start,Vec3 path,int radius) {
        double d=path.lengthSqr(), along=-start.dot(path);
        if(d<16 || along<=0 || along>d)return null;
        Vec3 offset=start.add(path.scale(along/d));
        return offset.lengthSqr()<(double)radius*radius ? offset : null;
    }

    private void updateEngines(ServerLevel level,List<Aircraft> aircraft,long tick) {
        var running=aircraft.stream().filter(a->a.isAlive() && (
            a.enginePower()>0 && (a.getFirstPassenger()!=null || a.throttle()>.001f)
            || !a.grounded() && a.getDeltaMovement().lengthSqr()>=16)).map(a->
                new Engine(a.getId(),a.airframe(),a.sensorPosition(),a.getDeltaMovement(),a.attitude(1).forward(),
                    a.throttlePercent(),a.getFirstPassenger()==null && a.throttle()<=.001f?0:Math.round(a.enginePower()*100),a.grounded())).toList();
        if(running.isEmpty() && engineListeners.isEmpty()) return;
        var listeners=new HashSet<UUID>();
        for(var player:level.players()) {
            var own=player.getVehicle() instanceof Aircraft a?a:null;
            var ear=own==null?player.getEyePosition():own.sensorPosition();
            var heard=running.stream().filter(e->own==null || e.id()!=own.getId())
                .filter(e->e.pos().distanceToSqr(ear)<(double)ENGINE_RANGE*ENGINE_RANGE)
                .sorted(Comparator.comparingDouble(e->e.pos().distanceToSqr(ear)))
                .filter(e->e.pos().distanceToSqr(ear)<=2200*2200 || clearTerrain(level,ear,e.pos()))
                .limit(MAX_ENGINES).toList();
            if(!heard.isEmpty() || engineListeners.contains(player.getUUID()))
                PacketDistributor.sendToPlayer(player,new Engines(level.dimension().location(),tick,heard));
            if(!heard.isEmpty()) listeners.add(player.getUUID());
        }
        engineListeners.clear();
        engineListeners.addAll(listeners);
    }

    private static final class SmokeChecks {
        final Vec3 eye;
        private final it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap values=
            new it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap(FlightNetwork.MAX_SHOTS);
        SmokeChecks(Vec3 eye) {this.eye=eye;}
        boolean visible(ServerLevel level,Shot shot) {
            byte value=values.get(shot.serial);
            if(value==0) {
                value=(byte)(clearTerrain(level,eye,shot.pos)?1:-1);
                values.put(shot.serial,value);
            }
            return value>0;
        }
    }

    private void updateAtmosphere(ServerLevel level,List<Aircraft> candidates,long tick,
                                  Map<ServerPlayer,SmokeChecks> smokeChecks) {
        var vapor=new ArrayList<Vapor>();
        for(var a:candidates) {
            if(!a.isAlive() || a.grounded()) continue;
            int engines=0;
            if(level.dimensionType().hasSkyLight() && a.sensorPosition().y>=CONTRAIL_ALTITUDE && a.speed()>=3) {
                if(a.airframe().twinEngine()) {
                    if((a.damageMask()&AirframeDamage.MOTOR_R)==0) engines|=1;
                    if((a.damageMask()&AirframeDamage.MOTOR_L)==0) engines|=2;
                } else if((a.damageMask()&AirframeDamage.MOTOR_L)==0) engines=1;
            }
            int sonic=a.sonicDensity();
            if(engines!=0 || sonic>0)
                vapor.add(new Vapor(a.getId(),a.airframe(),a.position(),a.getDeltaMovement(),a.attitude(1),engines,sonic));
        }
        var burning=new ArrayList<Shot>(shots.size());
        for(Shot shot:shots)if(Trail.burning(shot.model,shot.life))burning.add(shot);
        if(vapor.isEmpty() && burning.isEmpty() && atmosphereViewers.isEmpty()) return;

        var viewers=new HashSet<ServerPlayer>();
        var dimension=level.dimension().location();
        var nearby=new ArrayList<Shot>(burning.size());
        for(var viewer:level.players()) {
            var craft=viewer.getVehicle() instanceof Aircraft a?a:null;
            Vec3 eye=craft==null?viewer.getEyePosition():craft.sensorPosition();
            var clouds=vapor.isEmpty()?List.<Vapor>of():vapor.stream()
                .filter(v->craft==null || v.id()!=craft.getId())
                .filter(v->v.pos().distanceToSqr(eye)<(double)CONTRAIL_RANGE*CONTRAIL_RANGE)
                .filter(v->level.getEntity(v.id()) instanceof Aircraft a && AircraftScenery.visible(a,viewer))
                .sorted(Comparator.comparingDouble(v->v.pos().distanceToSqr(eye)))
                .filter(v->clearTerrain(level,eye,v.pos().add(0,Aircraft.SENSOR_Y,0)))
                .limit(MAX_VAPOR).toList();
            boolean pilot=craft!=null && craft.getFirstPassenger()==viewer;
            nearby.clear();
            for(var s:burning) {
                if(pilot && craft.getUUID().equals(s.owner))continue;
                if(s.pos.distanceToSqr(eye)<(double)VISUAL_RANGE*VISUAL_RANGE)nearby.add(s);
            }
            nearby.sort(Comparator.comparingDouble(s->s.pos.distanceToSqr(eye)));
            var smoke=new ArrayList<Smoke>(Math.min(nearby.size(),FlightNetwork.MAX_SHOTS));
            SmokeChecks checks=null;
            if(pilot && !nearby.isEmpty() && smokeChecks!=null && (tick+craft.getId())%2==0) {
                checks=new SmokeChecks(eye);
                smokeChecks.put(viewer,checks);
            }
            for(var s:nearby) {
                if(checks==null?!clearTerrain(level,eye,s.pos):!checks.visible(level,s))continue;
                smoke.add(new Smoke(s.serial,s.model,s.pos,s.motion));
                if(smoke.size()==FlightNetwork.MAX_SHOTS)break;
            }
            boolean active=!clouds.isEmpty() || !smoke.isEmpty();
            // One empty snapshot stops the moving effects while the client retains the old trail history.
            if(active || atmosphereViewers.contains(viewer))
                PacketDistributor.sendToPlayer(viewer,new Atmosphere(dimension,tick,clouds,List.copyOf(smoke)));
            if(active)viewers.add(viewer);
        }
        atmosphereViewers=viewers;
    }

    boolean launch(Aircraft source, Aircraft target) {
        return launch(source,target,null);
    }

    boolean launchAtAmmo(Aircraft source,Ammo target) {
        if (!target.active() || source.infrared() || !(source.getFirstPassenger() instanceof ServerPlayer pilot)
            || target.friendly(pilot,source.getUUID())) return false;
        return launch(source,null,target);
    }

    private boolean launch(Aircraft source,Aircraft target,Ammo ammoTarget) {
        if (shots.size() >= MAX_SHOTS || !(source.getFirstPassenger() instanceof ServerPlayer pilot)) return false;
        int slot = source.releaseStore();
        if (slot < 0) return false;
        Vec3 forward = Vec3.directionFromRotation(source.getXRot(), source.getYRot());
        Vec3 start = source.worldMount(slot);
        int model=source.missileModel(slot);
        Vec3 separation = ScanFrame.aircraft(source,true).up().scale(Trail.heat(model)?-.08:-.49);
        Vec3 velocity=source.getDeltaMovement();
        Vec3 departure=!Trail.heat(model) && velocity.lengthSqr()>=1.8*1.8
            ? velocity : forward.scale(Math.max(1.8,source.speed()));
        Shot shot=ammoTarget==null ? new Shot(++serial,source.getUUID(),pilot.getUUID(),target,model,start,departure.add(separation))
            : new Shot(++serial,source.getUUID(),pilot.getUUID(),ammoTarget,model,start,departure.add(separation),source.level().getGameTime());
        if(ammoTarget==null && source.radar.remoteHeat(shot.target))shot.flight.remoteRelease();
        shot.flight.atRelease(ammoTarget==null?source.radar.link(shot.target)!=null:source.radar.linksAmmo(ammoTarget));
        if (shot.route!=null) shot.route.release(departure);
        shot.credit=FlightRecord.Credit.atRelease(source,pilot,source.storeName(slot));
        shots.add(shot);
        return true;
    }

    static void broadcast(ServerLevel level, Burst effect) {
        broadcast(level,effect,null);
    }

    private static void broadcast(ServerLevel level,Burst effect,UUID observer) {
        boolean breakup=effect.kind()==Effect.BREAKUP || effect.kind()==Effect.EJECT;
        boolean decoy=effect.kind()==Effect.FLARE || effect.kind()==Effect.CHAFF;
        boolean impact=effect.kind()==Effect.MISSILE_IMPACT;
        double radius=breakup || decoy || impact?VISUAL_RANGE:1800;
        for (ServerPlayer viewer:level.players()) {
            if (breakup && viewer.getId()==effect.breakup().pilot())continue;
            if (viewer.getUUID().equals(observer) && viewer.getVehicle() instanceof Aircraft jet && jet.getFirstPassenger()==viewer) {
                PacketDistributor.sendToPlayer(viewer,effect);
                continue;
            }
            if (viewer.distanceToSqr(effect.pos())>radius*radius) continue;
            if ((decoy && (viewer.getVehicle()==null || viewer.getVehicle().getId()!=effect.source())
                || breakup || impact && (effect.soundFlags()&Burst.GROUND)==0)
                && !clearTerrain(level,viewer.getEyePosition(),effect.pos())) continue;
            PacketDistributor.sendToPlayer(viewer,effect);
        }
    }

    public static void retire(ServerLevel level,Aircraft craft) {
        var combat=LEVELS.get(level);
        if(combat!=null) {
            combat.aircraft.remove(craft);
            combat.scenery.leave(level,craft);
        }
    }

    private static void finish(ServerLevel level,Vec3 start,Burst end) {
        for(var viewer:level.players()) {
            if(viewer.distanceToSqr(start)<=(double)VISUAL_RANGE*VISUAL_RANGE
                    || viewer.distanceToSqr(end.pos())<=(double)VISUAL_RANGE*VISUAL_RANGE)
                PacketDistributor.sendToPlayer(viewer,end);
        }
    }

    public static void impact(ServerLevel level,Aircraft craft,Vec3 start,Vec3 pos,int seed) {
        var point=BlockPos.containing(craft.position().add(0,-.05,0));
        var chunk=level.getChunkSource().getChunkNow(point.getX()>>4,point.getZ()>>4);
        boolean water=chunk!=null && chunk.getFluidState(point).is(net.minecraft.tags.FluidTags.WATER);
        finish(level,start,new Burst(Effect.GROUND_IMPACT,craft.getId(),pos,Vec3.ZERO,level.getGameTime(),seed,
            null,water?Burst.WATER:Burst.GROUND));
    }

    public static int eject(ServerLevel level,Aircraft craft,ServerPlayer pilot) {
        long now=level.getGameTime();
        var state=new Breakup(craft.airframe(),craft.getYRot(),craft.getXRot(),craft.bank(),craft.surfaces(),
            craft.gearStep(),craft.brakeStep(),craft.displayStores(),craft.grounded()?0:craft.clearance(),
            pilot.getId(),"",craft.damageMask(),0,null);
        var event=new Burst(Effect.EJECT,craft.getId(),craft.sensorPosition(),craft.getDeltaMovement(),
            now,level.getRandom().nextInt(),state);
        PacketDistributor.sendToPlayer(pilot,event);
        broadcast(level,event);
        var combat=LEVELS.computeIfAbsent(level,ignored->new Combat());
        combat.watches.remove(pilot.getUUID());
        pilot.stopRiding();
        pilot.resetFallDistance();
        if(!craft.grounded()) {
            deployPilot(level,pilot,event);
            combat.descending.put(pilot.getUUID(),new Parachute(craft.getId(),event.seed(),event.pos()));
        }
        if(!craft.wrecked())for(var other:combat.aircraft)other.radar.destroyed(craft.getUUID(),now);
        return event.seed();
    }

    // Hand the player to vanilla at the forward end of the seat's glide. This
    // is a single relocation, never a stream of teleports along the flight path.
    private static void deployPilot(ServerLevel level,ServerPlayer pilot,Burst event) {
        Vec3 eye=EjectionPath.front(event).point(EjectionPath.HANDOFF);
        var border=level.getWorldBorder();
        double margin=Math.min(.4,border.getSize()*.5);
        double x=Math.clamp(eye.x,border.getMinX()+margin,border.getMaxX()-margin);
        double z=Math.clamp(eye.z,border.getMinZ()+margin,border.getMaxZ()-margin);
        int elapsed=EjectionPath.delay(event)+EjectionPath.HANDOFF;
        double y=eye.y-EjectionPath.EYE_HEIGHT+elapsed*EjectionPath.DESCENT;
        // Query only the destination footprint before giving control back. A
        // ridge, tree or building can be higher than the departure runway.
        if(y<=level.getMaxBuildHeight()+2) {
            for(int i=-1;i<=1;i+=2)for(int j=-1;j<=1;j+=2) {
                int bx=(int)Math.floor(x+i*.31),bz=(int)Math.floor(z+j*.31);
                // Level.getHeight returns a fallback for an unloaded column.
                // Resolve just the landing footprint, which the pilot will load anyway.
                var destination=level.getChunk(bx>>4,bz>>4);
                int floor=destination.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,bx&15,bz&15)+1;
                y=Math.max(y,floor+2+elapsed*EjectionPath.DESCENT);
            }
        }
        pilot.teleportTo(x,y,z);
        pilot.setOnGround(false);
        pilot.setDeltaMovement(0,-EjectionPath.DESCENT,0);
        pilot.hurtMarked=true;
    }

    public static int breakup(ServerLevel level,Aircraft craft,net.minecraft.world.entity.Entity attacker,int cause,FlightRecord.Result result,
                        ServerPlayer impactListener) {
        ServerPlayer victim=craft.getFirstPassenger() instanceof ServerPlayer passenger?passenger:null;
        boolean knockout=cause==AirframeDamage.PILOT;
        int surface=craft.isInWater()?Burst.WATER:(cause&AirframeDamage.CRASH)!=0?Burst.GROUND:0;
        if(!knockout)sound(level,craft.sensorPosition(),(surface==Burst.WATER?BlockThunder.WATER_CRASH:
            surface==Burst.GROUND?BlockThunder.GROUND_CRASH:BlockThunder.AIRCRAFT_BLAST).get(),.82f,victim);
        if(victim!=null && impactListener==null)
            PacketDistributor.sendToPlayer(victim,new Burst(knockout?Effect.LOCAL_HIT:Effect.LOCAL_CRASH,craft.getId(),craft.position(),
                Vec3.ZERO,level.getGameTime(),0,null,surface));
        var combat=LEVELS.get(level);
        if(combat!=null) for(Aircraft plane:combat.aircraft) plane.radar.destroyed(craft.getUUID(),level.getGameTime());
        String name=result!=null ? result.credit().name() : attacker instanceof Aircraft a ? a.airframe().name :
                    attacker instanceof ServerPlayer p ? p.getGameProfile().getName() : "";
        var state=new Breakup(craft.airframe(),craft.getYRot(),craft.getXRot(),craft.bank(),craft.surfaces(),
            craft.gearStep(),craft.brakeStep(),craft.displayStores(),craft.grounded()?0:craft.clearance(),
            craft.getFirstPassenger() instanceof ServerPlayer p?p.getId():-1,name,craft.damageMask(),cause,null);
        long now=level.getGameTime();
        int seed=level.getRandom().nextInt();
        if(craft.getFirstPassenger() instanceof ServerPlayer pilot) {
            var source=combat==null || result==null?null:result.credit().live(level,pilot);
            if(combat!=null) {
                combat.watches.remove(pilot.getUUID());
                if(source!=null)combat.watches.put(pilot.getUUID(),new Watch(craft.getId(),source.getId(),result.credit(),now,false));
            }
            var personal=state.privateCopy(craft.record.report(result,now,craft.airframe(),source==null?-1:source.getId()));
            PacketDistributor.sendToPlayer(pilot,new Burst(Effect.BREAKUP,craft.getId(),craft.sensorPosition(),
                craft.getDeltaMovement(),now,seed,personal));
        }
        broadcast(level,new Burst(Effect.BREAKUP,craft.getId(),craft.sensorPosition(),craft.getDeltaMovement(),now,seed,state),
            result==null?null:result.credit().id());
        return seed;
    }

    private static void sound(ServerLevel level,Vec3 pos,net.minecraft.sounds.SoundEvent sound,float volume,ServerPlayer except) {
        level.playSound(except,pos.x,pos.y,pos.z,sound,SoundSource.PLAYERS,volume,1f);
    }

    // Vanilla broadcasts against the pilot's position, even with a remote camera.
    // Only supplement the sounds outside that broadcast, independently for each event.
    static int cameraSounds(Vec3 pilot,Vec3 blast,Vec3 wreck) {
        double missile=BlockThunder.MISSILE_BLAST.get().getRange(.73f);
        double aircraft=BlockThunder.AIRCRAFT_BLAST.get().getRange(.82f);
        return (pilot.distanceToSqr(blast)>=missile*missile?Burst.MISSILE_SOUND:0)
            | (pilot.distanceToSqr(wreck)>=aircraft*aircraft?Burst.AIRCRAFT_SOUND:0);
    }

    public static void feedback(ServerLevel level, UUID shooter, Cue cue,boolean countKill) {
        var player=level.getServer().getPlayerList().getPlayer(shooter);
        if (player==null) return;
        if (player.getVehicle() instanceof Aircraft source && source.getFirstPassenger()==player) {
            if(countKill && cue==Cue.DESTROYED)source.record.kills++;
            PacketDistributor.sendToPlayer(player,new Feedback(source.getId(),cue,-1));
        } else if (cue==Cue.INTERCEPTED) {
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable("hud.block_thunder.intercepted"),true);
            player.playNotifySound(BlockThunder.DESTROYED.get(),SoundSource.PLAYERS,.88f,1);
        } else if (cue==Cue.DESTROYED) {
            // A ground shooter or a pilot who dismounted before impact still owns the kill.
            PacketDistributor.sendToPlayer(player,new Feedback(-1,cue,-1));
        } else if (cue==Cue.SEVERE) {
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable("hud.block_thunder.severe"),true);
            player.playNotifySound(BlockThunder.DESTROYED.get(),SoundSource.PLAYERS,.88f,1);
        }
    }

    static double ammoContact(Ammo ammo,Vec3 start,Vec3 end) {
        // Swept game hitbox in the target's frame, shared by both virtual weapons.
        Vec3 previous=ammo.previous(), pos=ammo.pos();
        Vec3 before=start.subtract(previous), after=end.subtract(pos);
        Vec3 step=after.subtract(before);
        double at=Math.clamp(-before.dot(step)/Math.max(1e-9,step.lengthSqr()),0,1);
        return before.add(step.scale(at)).lengthSqr()<=1.5*1.5?at:Double.POSITIVE_INFINITY;
    }

    static boolean intercept(ServerLevel level,Ammo ammo,UUID pilot,Vec3 point) {
        return intercept(level,ammo,pilot,point,null);
    }

    private static boolean intercept(ServerLevel level,Ammo ammo,UUID pilot,Vec3 point,Shot projectile) {
        if (!ammo.active()) return false;
        boolean awarded=ammo.airLaunched();
        if (ammo.virtual!=null) {
            if(!ammo.virtual.remove()) return false;
        } else if (ammo.shot!=null) ammo.shot.ended=true;
        else ammo.entity.discard();
        var combat=LEVELS.get(level);
        if (combat!=null) for(var receiver:combat.aircraft) {
            receiver.radar.clearWarning(ammo.id());
            receiver.radar.destroyed(ammo.id(),level.getGameTime());
        }
        sound(level,point,BlockThunder.INTERCEPT.get(),.73f,null);
        // One flash per collision, even when both projectiles are missiles.
        int id=projectile==null?0:projectile.serial;
        broadcast(level,new Burst(Effect.MISSILE_IMPACT,ammo.displayId(),point,
            projectile==null?ammo.motion():projectile.motion,level.getGameTime(),id),pilot);
        if (awarded) feedback(level,pilot,Cue.INTERCEPTED,false);
        return true;
    }

    public static boolean clearTerrain(ServerLevel level, Vec3 from, Vec3 to) {
        return terrainHit(level,from,to)==null;
    }

    private static Vec3 terrainHit(ServerLevel level,Vec3 from,Vec3 to) {
        // Traverse in section space first. No synchronous terrain generation between pilots.
        if (Math.min(from.y,to.y)>=level.getMaxBuildHeight()
            || Math.max(from.y,to.y)<level.getMinBuildHeight()) return null;
        var index=TerrainColumns.get(level);
        if(index!=null && !index.mayCross(from,to))return null;
        var ray = new TerrainRay(level,from,to,index==null?null:new TerrainColumns.Cursor(index));
        return BlockGetter.traverseBlocks(from.scale(.0625), to.scale(.0625), ray, TerrainRay::section, r -> null);
    }

    private record TerrainRay(ServerLevel level, Vec3 from, Vec3 to, TerrainColumns.Cursor columns) {
        Vec3 section(BlockPos key) {
            if(columns!=null && !columns.possible(key.getX(),key.getZ()))return null;
            int y = key.getY() * 16;
            if (level.isOutsideBuildHeight(y)) return null;
            LevelChunk chunk = level.getChunkSource().getChunkNow(key.getX(), key.getZ());
            if (chunk == null || chunk.isSectionEmpty(key.getY())) return null;
            int x = key.getX() * 16, z = key.getZ() * 16;
            AABB bounds = new AABB(x, y, z, x+16, y+16, z+16).inflate(.0001);
            Vec3 start = bounds.contains(from) ? from : bounds.clip(from, to).orElse(null);
            Vec3 end = bounds.contains(to) ? to : bounds.clip(to, from).orElse(null);
            if (start == null || end == null) return null;
            return BlockGetter.traverseBlocks(start, end, chunk, (view, block) -> {
                if ((block.getX() >> 4) != key.getX() || (block.getZ() >> 4) != key.getZ()
                    || (block.getY() >> 4) != key.getY()) return null;
                var state = view.getBlockState(block);
                if (state.isAir()) return null;
                var shape = state.getCollisionShape(view, block);
                var hit=shape.clip(from,to,block);
                return hit==null?null:hit.getLocation();
            }, view -> null);
        }
    }

    private static final class Shot {
        private final UUID id = UUID.randomUUID();
        private final int serial;
        private final UUID owner;
        private final UUID firedBy;
        private final int model;
        private final UUID target;
        private final int targetId;
        private final Ammo ammoTarget;
        private Vec3 pos;
        private Vec3 previous;
        private Vec3 motion;
        private final GameFlightPath route;
        private final MissileFlight flight;
        private Vec3 lastTarget;
        private int life = -1;
        private FlightRecord.Credit credit;
        private boolean ended;
        private final Set<UUID> heard=new java.util.HashSet<>();

        private void flyby(ServerLevel level,List<Aircraft> candidates,Vec3 next,Vec3 before) {
            if(life<Trail.ignition(model) || motion.lengthSqr()<16)return;
            for(Aircraft listener:candidates) {
                if(!(listener.getFirstPassenger() instanceof ServerPlayer pilot) || !listener.isAlive()
                    || listener.getUUID().equals(owner) || heard.contains(listener.getUUID()))continue;
                Vec3 end=next.subtract(listener.sensorPosition());
                Vec3 start=listener.getUUID().equals(target)?before:
                    pos.subtract(listener.sensorPosition()).add(listener.getDeltaMovement());
                Vec3 offset=crossing(start,end.subtract(start),MISSILE_PASS_RANGE);
                if(offset==null || !clearTerrain(level,listener.sensorPosition(),listener.sensorPosition().add(offset)))continue;
                heard.add(listener.getUUID());
                PacketDistributor.sendToPlayer(pilot,new Burst(Effect.FLYBY,listener.getId(),offset,motion,
                    level.getGameTime(),serial));
            }
        }

        Shot(int serial, UUID owner, UUID firedBy, Aircraft victim, int model, Vec3 pos, Vec3 motion) {
            this.serial = serial;
            this.model = model;
            this.owner = owner;
            this.firedBy = firedBy;
            this.target = victim.getUUID();
            this.targetId = victim.getId();
            this.ammoTarget=null;
            this.lastTarget = victim.sensorPosition();
            this.flight = new MissileFlight(model,victim,pos,victim.level().getGameTime());
            this.previous=this.pos=pos;
            this.motion = motion;
            this.route = new GameFlightPath(model,pos,lastTarget,motion);
        }

        Shot(int serial,UUID owner,UUID firedBy,Ammo target,int model,Vec3 pos,Vec3 motion,long tick) {
            this.serial=serial; this.owner=owner; this.firedBy=firedBy; this.model=model;
            this.ammoTarget=target; this.target=target.id(); this.targetId=target.displayId();
            this.previous=this.pos=pos; this.motion=motion;
            this.flight=new MissileFlight(model,target.pos(),target.motion(),pos,tick);
            this.route=new GameFlightPath(model,pos,target.pos(),motion);
        }

        boolean friendly(ServerPlayer pilot,UUID plane) {
            if (owner.equals(plane) || firedBy.equals(pilot.getUUID())) return true;
            var shooter=pilot.getServer().getPlayerList().getPlayer(firedBy);
            return shooter!=null && pilot.isAlliedTo(shooter);
        }

        Phase phase() { return flight.phase; }

        private boolean approaching(Aircraft receiver) {
            Vec3 relative = motion.subtract(receiver.getDeltaMovement());
            if (relative.dot(receiver.sensorPosition().subtract(pos)) <= 0) return false;
            AABB zone = receiver.getBoundingBox().inflate(16);
            return zone.contains(pos) || zone.clip(pos, pos.add(relative.scale(200))).isPresent();
        }

        boolean advance(ServerLevel level, List<Aircraft> candidates) {
            previous=pos;
            if (ammoTarget!=null) return advanceAmmo(level);
            if (++life > flight.duration) return false;
            // Aircraft have already moved this tick. Start at the actual rail, without an extra tick of travel.
            if (life == 0) return true;
            if (!(level.getEntity(target) instanceof Aircraft craft) || !craft.isAlive()) return false;
            Aircraft aircraft = level.getEntity(owner) instanceof Aircraft a ? a : null;
            if (!flight.follow(level,aircraft,craft,pos,motion,life)) return false;
            if (life == Trail.ignition(model)) {
                ignite(level,aircraft);
            }
            // One velocity for movement, collision, the rail camera and the exhaust.
            if (life>=Trail.ignition(model))
                motion=flight.step(pos,motion,level.getGameTime(),life,route);
            Vec3 next=pos.add(motion);
            Vec3 before=pos.subtract(lastTarget), after=next.subtract(craft.sensorPosition());
            var direct=AirframeDamage.trace(craft,before.add(0,Aircraft.SENSOR_Y,0),after.add(0,Aircraft.SENSOR_Y,0),true);
            double fraction=direct!=null?direct.at():flight.proximity()?flight.contact(before,after):-1;
            lastTarget = craft.sensorPosition();
            Vec3 end = fraction<0 ? next : pos.lerp(next, fraction);
            if (!flight.withinRange(pos.distanceTo(end))) return false;
            Vec3 ground=terrainHit(level,pos,end);
            if (ground!=null || fraction>=0) {
                Vec3 blast=ground!=null?ground:end;
                // Hold only the victim's blasts for its local mix. A direct hit can
                // remove the aircraft and dismount its pilot before the next client tick.
                ServerPlayer listener=ground==null && craft.getFirstPassenger() instanceof ServerPlayer p
                    && !owner.equals(craft.getUUID()) && heard.add(craft.getUUID()) ? p : null;
                // Use the mod card only to select an audio layer. Damage and flight stay unchanged.
                boolean mid=net.block_thunder.missile.MissileCard.limits(model).equivalent()>=8;
                sound(level,blast,(ground!=null?BlockThunder.MISSILE_GROUND:
                    mid?BlockThunder.MISSILE_MID:BlockThunder.MISSILE_BLAST).get(),.73f,listener);
                broadcast(level,new Burst(Effect.MISSILE_IMPACT,ground!=null?0:craft.getId(),blast,motion,
                    level.getGameTime(),serial,null,(mid?Burst.MID_BLAST:0) | (ground!=null?Burst.GROUND:0)),firedBy);
                if (ground!=null) return false;
                int parts=direct!=null?direct.part():AirframeDamage.near(craft,before.lerp(after,fraction).add(0,Aircraft.SENSOR_Y,0),flight.radius*.74);
                boolean damaged=craft.weaponHit(parts,aircraft!=null?aircraft:level.getEntity(firedBy),firedBy,credit,listener);
                int flags=(mid?Burst.MID_BLAST:0) | (craft.isInWater()?Burst.WATER:0) | (damaged?0:Burst.NO_DAMAGE);
                if (!craft.isAlive() && level.getEntity(firedBy) instanceof ServerPlayer viewer
                        && viewer.getVehicle()==aircraft && aircraft!=null && aircraft.getFirstPassenger()==viewer) {
                    PacketDistributor.sendToPlayer(viewer,new Burst(Effect.WEAPON_KILL,craft.getId(),blast,motion,
                        level.getGameTime(),serial,null,flags | (cameraSounds(viewer.position(),blast,lastTarget)
                            & (parts==AirframeDamage.PILOT?Burst.MISSILE_SOUND:~0))));
                }
                if(listener!=null) PacketDistributor.sendToPlayer(listener,new Burst(
                    craft.isAlive() || parts==AirframeDamage.PILOT?Effect.IMPACT_PASS:Effect.FATAL_PASS,craft.getId(),blast,motion,
                    level.getGameTime(),serial,null,flags));
                return false;
            }
            flyby(level,candidates,next,before);
            // A missed shot has no second attack. Drop its warning on the same tick.
            if (life > 5 && flight.phase!=Phase.COAST && craft.sensorPosition().subtract(next).dot(motion) <= 0) return false;
            // Track quality belongs to the missile. The receiver sees illumination,
            // including during a masked return, right up to the beam boundary.
            if (flight.radiating()) {
                for (var receiver : candidates) {
                    if (!(receiver.getFirstPassenger() instanceof ServerPlayer) || receiver.getUUID().equals(owner)) continue;
                    if (flight.illuminates(level,next,motion,receiver))
                        receiver.radar.warn(receiver, id, Source.MSL, next, receiver==craft || approaching(receiver));
                }
            }
            pos = next;
            return true;
        }

        private void ignite(ServerLevel level,Aircraft aircraft) {
            ServerPlayer pilot=aircraft!=null && aircraft.getFirstPassenger() instanceof ServerPlayer p?p:null;
            level.playSound(pilot,pos.x,pos.y,pos.z,BlockThunder.RELEASE.get(),SoundSource.PLAYERS,1f,1f);
            if (pilot!=null) PacketDistributor.sendToPlayer(pilot,new Feedback(aircraft.getId(),Cue.IGNITION,-1));
        }

        private boolean advanceAmmo(ServerLevel level) {
            if (++life>flight.duration || !ammoTarget.active()) return false;
            if (life==0) return true;
            Aircraft craft=level.getEntity(owner) instanceof Aircraft a?a:null;
            if (!flight.followAmmo(level,craft,ammoTarget,pos,motion,life)) return false;
            if (life==Trail.ignition(model)) ignite(level,craft);
            if (life>=Trail.ignition(model)) {
                motion=flight.step(pos,motion,level.getGameTime(),life,route);
            }
            Vec3 end=pos.add(motion);
            double at=life>=Trail.ignition(model)?ammoContact(ammoTarget,pos,end):Double.POSITIVE_INFINITY;
            if (at>1 && flight.proximity() && life>=Trail.ignition(model)) {
                double near=flight.contact(pos.subtract(ammoTarget.previous()),end.subtract(ammoTarget.pos()));
                if(near>=0) at=near;
            }
            Vec3 point=at<=1?pos.lerp(end,at):end;
            if (!flight.withinRange(pos.distanceTo(point))) return false;
            Vec3 ground=terrainHit(level,pos,point);
            if(ground!=null) {
                sound(level,ground,BlockThunder.MISSILE_GROUND.get(),.73f,null);
                broadcast(level,new Burst(Effect.MISSILE_IMPACT,0,ground,motion,
                    level.getGameTime(),serial,null,Burst.GROUND),firedBy);
                return false;
            }
            if (at<=1) {
                intercept(level,ammoTarget,firedBy,point,this);
                return false;
            }
            pos=end;
            return true;
        }
    }
}

