package net.block_thunder.combat;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.network.FlightNetwork;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.*;

/** Optional server APIs. Track identities survive successive snapshots, but never a level unload. */
final class ExternalMissiles {
    @FunctionalInterface private interface Removal { void run() throws ReflectiveOperationException; }

    static final class Track {
        final UUID id;
        final int serial;
        Vec3 pos, previous, motion;
        boolean alive,powered;
        private Removal removal;
        Track(UUID id,int serial) { this.id=id; this.serial=serial; }
        boolean remove() {
            if (!alive) return false;
            try {
                removal.run();
                alive=false;
                return true;
            } catch(ReflectiveOperationException | RuntimeException | LinkageError e) {
                LogUtils.getLogger().warn("Block Thunder could not remove projectile {}",id,e);
                return false;
            }
        }
    }

    private final Map<UUID,Track> tracks=new HashMap<>();
    private int serial=Integer.MIN_VALUE;
    private Method adopted,supported,emitting;
    // These two SBW families have an explicit ignition tick in their entity logic.
    private Class<?> agm,aa;
    private final List<Provider> providers=new ArrayList<>();

    ExternalMissiles() {
        String fire="com.hooya.stabilizedturret.content.";
        try {
            agm=Class.forName("com.atsuishio.superbwarfare.entity.projectile.Agm65Entity");
            aa=Class.forName("com.atsuishio.superbwarfare.entity.projectile.Ru9m336MissileEntity");
        } catch(ReflectiveOperationException | LinkageError e) {
            LogUtils.getLogger().warn("Block Thunder cannot read SBW exhaust families",e);
        }
        if(ModList.get().isLoaded("create_fire_control")) {
            try {
                var settings=Class.forName("com.hooya.stabilizedturret.config.MissileSettings");
                adopted=settings.getMethod("adopted",Entity.class);
                supported=settings.getMethod("supported",Entity.class);
                emitting=settings.getMethod("emitting",Entity.class);
            } catch(ReflectiveOperationException | LinkageError e) {
                LogUtils.getLogger().warn("Block Thunder cannot read Fire Control exhaust state",e);
            }
            connect(fire+"controller.MathematicalMissileManager",this::entities);
            connect(fire+"missile.MissileManager",this::virtual);
        }
        if(ModList.get().isLoaded("aviation_warfare"))
            connect("com.verr1.shaolib.api.projectile.ShaolibProjectiles",this::aviation);
    }

    private boolean powered(Entity entity) {
        if(emitting!=null) {
            try {
                if((boolean)adopted.invoke(null,entity) && (boolean)supported.invoke(null,entity))
                    return (boolean)emitting.invoke(null,entity);
            } catch(ReflectiveOperationException | RuntimeException | LinkageError e) {
                emitting=null;
                LogUtils.getLogger().warn("Block Thunder disabled optional Fire Control exhaust lookup",e);
            }
        }
        return agm!=null && agm.isInstance(entity) && entity.tickCount>8
            || aa!=null && aa.isInstance(entity) && entity.tickCount>1;
    }

    List<Combat.Ammo> visible(ServerLevel level,Aircraft craft,ServerPlayer pilot,List<Combat.Ammo> all) {
        var seen=new ArrayList<Combat.Ammo>();
        var origin=craft.sensorPosition();
        for(var m:all) {
            if(m.shot()!=null || !m.active() || origin.distanceToSqr(m.pos())>=FlightNetwork.VISUAL_RANGE*FlightNetwork.VISUAL_RANGE
                    || m.friendly(pilot,craft.getUUID())) continue;
            if(m.virtual()!=null ? !m.virtual().powered : !powered(m.entity()) || m.entity().isInvisibleTo(pilot)) continue;
            if(Combat.clearTerrain(level,origin,m.pos())) seen.add(m);
        }
        return seen;
    }

    @FunctionalInterface private interface Provider {
        void append(ServerLevel level,List<Combat.Ammo> list,Set<UUID> seen) throws ReflectiveOperationException;
    }
    @FunctionalInterface private interface Factory { Provider create(Class<?> api) throws ReflectiveOperationException; }
    private void connect(String name,Factory factory) {
        try {
            providers.add(factory.create(Class.forName(name)));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LogUtils.getLogger().warn("Block Thunder cannot read optional missile API {}",name,e);
        }
    }

    void append(ServerLevel level,List<Combat.Ammo> list) {
        if (providers.isEmpty() && tracks.isEmpty()) return;
        Set<UUID> seen=new HashSet<>();
        for(var item:list) seen.add(item.id());
        for(var t:tracks.values()) t.alive=false;
        for(var it=providers.iterator();it.hasNext();) {
            try {
                it.next().append(level,list,seen);
            } catch(ReflectiveOperationException | RuntimeException | LinkageError e) {
                it.remove();
                LogUtils.getLogger().warn("Block Thunder disabled an incompatible projectile provider",e);
            }
        }
        tracks.values().removeIf(t->!t.alive);
    }

    private Provider entities(Class<?> api) throws ReflectiveOperationException {
        Method all=api.getMethod("missiles",ServerLevel.class);
        return (level,list,seen)->{
            for(var item:(Collection<?>)all.invoke(null,level)) {
                if(item instanceof Entity e && e.level()==level && e.isAlive() && seen.add(e.getUUID()))
                    list.add(new Combat.Ammo(e,e.getType().is(Combat.SURFACE)));
            }
        };
    }

    private record Sample(Method position,Method previous,Method motion) {
        Sample(Class<?> type) throws NoSuchMethodException {
            this(type.getMethod("position"),type.getMethod("previousPosition"),type.getMethod("velocity"));
        }
        void update(Track t,Object p,Removal remove) throws ReflectiveOperationException {
            t.pos=(Vec3)position.invoke(p);
            t.previous=(Vec3)previous.invoke(p);
            t.motion=(Vec3)motion.invoke(p);
            t.removal=remove;
            t.alive=t.pos!=null && t.previous!=null && t.motion!=null && t.motion.lengthSqr()>1e-6;
        }
    }

    private Provider virtual(Class<?> api) throws ReflectiveOperationException {
        var type=Class.forName(api.getPackageName()+".VirtualMissile");
        var sample=new Sample(type);
        Method all=api.getMethod("missiles",ServerLevel.class), id=type.getMethod("id");
        Method cancel=api.getMethod("cancel",ServerLevel.class,UUID.class);
        Method phase=type.getMethod("phase");
        return (level,list,seen)->{
            for(var p:(Collection<?>)all.invoke(null,level)) {
                UUID key=(UUID)id.invoke(p);
                if(!seen.add(key)) continue;
                Track t=tracks.computeIfAbsent(key,k->new Track(k,serial++));
                sample.update(t,p,()->cancel.invoke(null,level,key));
                var stage=((Enum<?>)phase.invoke(p)).name();
                if ("IMPACT".equals(stage) || "DEAD".equals(stage)) { t.alive=false; continue; }
                t.powered="BOOST".equals(stage);
                // VirtualMissile has no verified air-defense origin. It can
                // be detected and intercepted without generating a SAM alarm.
                if(t.alive) list.add(new Combat.Ammo(null,null,false,t));
            }
        };
    }

    @FunctionalInterface private interface Exhaust { boolean test(Object p) throws ReflectiveOperationException; }

    // Match Aviation Warfare's configured powered() predicate, including custom
    // flight specs, without depending on its client-only rendering classes.
    @SuppressWarnings("unchecked")
    private Map<Object,Exhaust> aviationExhaust(Class<?> instance) {
        Map<Object,Exhaust> tests=new IdentityHashMap<>();
        try {
            String pkg="dev.rew1nd.aviation_warfare.content.missile.";
            var types=Class.forName(pkg+"MissileTypes");
            var type=Class.forName(pkg+"MissileType");
            Method projectile=type.getMethod("projectile"),flight=type.getMethod("flight");
            Method properties=flight.getReturnType().getMethod("properties"),powered=flight.getReturnType().getMethod("powered");
            var api=Class.forName("com.verr1.shaolib.munitions.config.properties.MunitionPropertyResolver");
            Method configured=api.getMethod("configured",properties.getReturnType()),resolve=api.getMethod("resolve",instance);
            for(var equipment:(Collection<?>)types.getMethod("values").invoke(null)) {
                var spec=flight.invoke(equipment);
                var resolver=configured.invoke(null,properties.invoke(spec));
                var motor=(java.util.function.BiPredicate<Object,Object>)powered.invoke(spec);
                tests.put(projectile.invoke(equipment),p->motor.test(p,resolve.invoke(resolver,p)));
            }
        } catch(ReflectiveOperationException | RuntimeException | LinkageError e) {
            LogUtils.getLogger().warn("Block Thunder cannot read optional Aviation exhaust state",e);
        }
        return tests;
    }

    private Provider aviation(Class<?> api) throws ReflectiveOperationException {
        var type=Class.forName(api.getPackageName()+".ProjectileInstance");
        var sample=new Sample(type);
        Method all=api.getMethod("activeProjectiles"), id=type.getMethod("id"), alive=type.getMethod("isAlive");
        Method dimension=type.getMethod("dimensionId"), projectile=type.getMethod("type"), discard=type.getMethod("discard");
        Method behavior=projectile.getReturnType().getMethod("behavior"),embedded=type.getMethod("isEmbedded");
        var exhaust=aviationExhaust(type);
        return (level,list,seen)->{
            String world=level.dimension().location().toString();
            for(var p:(Collection<?>)all.invoke(null)) {
                if(!world.equals(dimension.invoke(p)) || !(boolean)alive.invoke(p)) continue;
                if((boolean)embedded.invoke(p)) continue;
                Object definition=projectile.invoke(p),action=behavior.invoke(definition);
                if(action==null || !action.getClass().getName().equals("dev.rew1nd.aviation_warfare.content.missile.MissileBehavior")) continue;
                UUID key=new UUID(0x4169727370616365L,(long)id.invoke(p));
                if(!seen.add(key)) continue;
                Track t=tracks.computeIfAbsent(key,k->new Track(k,serial++));
                sample.update(t,p,()->discard.invoke(p));
                var motor=exhaust.get(definition);
                t.powered=false;
                if(motor!=null) try {
                    t.powered=motor.test(p);
                } catch(ReflectiveOperationException | RuntimeException | LinkageError e) {
                    exhaust.remove(definition);
                    LogUtils.getLogger().warn("Block Thunder disabled an incompatible Aviation exhaust lookup",e);
                }
                if(t.alive) list.add(new Combat.Ammo(null,null,false,t));
            }
        };
    }
}
