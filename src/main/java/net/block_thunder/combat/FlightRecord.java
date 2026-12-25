package net.block_thunder.combat;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import java.util.UUID;
import static net.block_thunder.network.FlightNetwork.*;

/** Attribution stays with the pilot and aircraft at release, even after a delayed crash. */
public final class FlightRecord {
    public record Credit(UUID id, String name, Airframe plane, String weapon, UUID aircraft) {
        public static Credit atRelease(Aircraft a,ServerPlayer p,String weapon) {
            return new Credit(p.getUUID(),p.getGameProfile().getName(),a.airframe(),weapon,a.getUUID());
        }
        Aircraft live(ServerLevel level, ServerPlayer viewer) {
            if (aircraft==null || !(level.getEntity(aircraft) instanceof Aircraft a)
                || !a.isAlive() || a.airframe()!=plane || a.isInvisibleTo(viewer)
                || !(a.getFirstPassenger() instanceof ServerPlayer p) || !id.equals(p.getUUID())
                || !p.isAlive() || p.isSpectator() || p.isInvisibleTo(viewer) || p==viewer) return null;
            return a;
        }
    }
    public record Result(Credit credit, int distance) {}
    private long boarded;
    int kills;

    public void reset(long now) {
        boarded=now;
        kills=0;
    }

    public static Result capture(Aircraft victim, Credit credit, net.minecraft.world.entity.Entity from) {
        if(credit==null)return null;
        int range=from instanceof Aircraft source && source!=victim && source.getUUID().equals(credit.aircraft())
            ? (int)Math.round(source.distanceTo(victim)) : -1;
        return new Result(credit,range);
    }

    Debrief report(Result result,long now,Airframe victim,int source) {
        int duration=(int)Math.clamp((now-boarded)/20,0,Integer.MAX_VALUE);
        if(result==null)return new Debrief(new UUID(0,0),"",victim,"",duration,kills,-1,-1);
        var c=result.credit;
        return new Debrief(c.id,c.name,c.plane,c.weapon,duration,kills,result.distance,source);
    }
}
