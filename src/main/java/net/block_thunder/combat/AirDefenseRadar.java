package net.block_thunder.combat;

import net.block_thunder.aircraft.Aircraft;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.*;

import static net.block_thunder.network.FlightNetwork.*;

/** Optional Create Fire Control 1.0.5.1 ground emitters. Read once per level tick. */
final class AirDefenseRadar {
    private static final String FC="com.hooya.stabilizedturret.content.";
    private final List<Reader> readers=new ArrayList<>();

    record Site(UUID id, Vec3 origin, Set<UUID> contacts) {
        void detect(Aircraft craft, ServerPlayer pilot) {
            if (contacts.contains(craft.getUUID()) || contacts.contains(pilot.getUUID()))
                craft.radar.warn(craft,id,Source.ADS,origin,false);
        }
    }

    private interface Reader {
        void read(ServerLevel level,List<Site> sites) throws ReflectiveOperationException;
    }

    AirDefenseRadar() {
        if (!ModList.get().isLoaded("create_fire_control")) return;
        for (boolean display:new boolean[]{true,false}) {
            try {
                readers.add(reader(display));
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                LogUtils.getLogger().warn("Block Thunder cannot read Fire Control SAM sites (display={})",display,e);
            }
        }
    }

    List<Site> active(ServerLevel level) {
        if (readers.isEmpty()) return List.of();
        var sites=new ArrayList<Site>();
        for (var it=readers.iterator();it.hasNext();) {
            try {
                it.next().read(level,sites);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                it.remove();
                LogUtils.getLogger().warn("Block Thunder disabled an incompatible SAM radar adapter",e);
            }
        }
        return sites;
    }

    private static Reader reader(boolean display) throws ReflectiveOperationException {
        var device=Class.forName(FC+(display?"display.ConnectedDisplayBlockEntity":"controller.StabilizerControllerBlockEntity"));
        var tracker=display?device:Class.forName(FC+"controller.ControllerTracker");
        Method all=tracker.getMethod(display?"loadedDisplays":"loadedControllers");
        Method active=device.getMethod(display?"isRadarMemoryActive":"isRadarActive");
        Method aircraft=display?null:device.getMethod("hasAircraftRadar");
        Method origin=device.getMethod(display?"getRadarWorldOrigin":"getRadarOrigin");
        Method contacts=device.getMethod(display?"getContacts":"getRadarContacts");
        var hit=Class.forName(device.getName()+(display?"$Contact":"$RadarContact"));
        Method missile=hit.getMethod("missile"),members=hit.getMethod(display?"members":"memberIds");
        Method key=hit.getMethod(display?"key":"subLevelId");
        Method id=display?key.getReturnType().getMethod("id"):null;
        Method tick=display?device.getMethod("getContactSampleTick",key.getReturnType()):null;
        Method launchers=device.getMethod(display?"getDevices":"getAaMissileLaunchers");
        var slot=display?Class.forName(device.getName()+"$Device"):null;
        Method kind=display?slot.getMethod("slot"):null, ref=display?slot.getMethod("ref"):null;
        var binding=Class.forName(FC+"controller.BindingRef");
        Method rounds=Class.forName(FC+"controller.MianbaoAirDefenseCompat").getMethod("getRadarAmmoCount",Level.class,binding);
        Method identity=Class.forName(FC+"controller.RwrThreat").getMethod("sourceId",String.class,Level.class,BlockPos.class);
        return (level,sites)->{
            for (var item:(Collection<?>)all.invoke(null)) {
                if (!(item instanceof BlockEntity be) || be.isRemoved()) continue;
                Level world=be.getLevel();
                if (world==null || world.isClientSide || world.getServer()!=level.getServer()
                        || !world.dimension().equals(level.dimension()) || aircraft!=null && (boolean)aircraft.invoke(item)
                        || !(boolean)active.invoke(item)) continue;
                Set<UUID> ids=new HashSet<>();
                for (var contact:(Collection<?>)contacts.invoke(item)) {
                    if ((boolean)missile.invoke(contact)) continue;
                    var target=key.invoke(contact);
                    if (display) {
                        long sample=(long)tick.invoke(item,target);
                        // Same three-tick freshness window as the display's own RWR.
                        if (sample<level.getGameTime()-3 || sample>level.getGameTime()) continue;
                    }
                    ids.add((UUID)(display?id.invoke(target):target));
                    for (var member:(Collection<?>)members.invoke(contact)) ids.add((UUID)member);
                }
                if (ids.isEmpty()) continue;
                for (var port:(Collection<?>)launchers.invoke(item)) {
                    if (display && !"AA_MISSILE_LAUNCHER".equals(((Enum<?>)kind.invoke(port)).name())) continue;
                    var launcher=display?ref.invoke(port):port;
                    if ((int)rounds.invoke(null,world,launcher)<=0) continue;
                    var source=(UUID)identity.invoke(null,display?"display":"controller",world,be.getBlockPos());
                    sites.add(new Site(source,(Vec3)origin.invoke(item),ids));
                    break;
                }
            }
        };
    }
}
