package net.block_thunder.combat;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.AirframeDamage;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import static net.block_thunder.network.FlightNetwork.*;

/** Tick-based arcade rounds. No entities or chunk tickets for flying tracers. */
final class Cannon {
    private final Map<UUID,Integer> sequences = new HashMap<>();
    private final ArrayDeque<Round> rounds = new ArrayDeque<>();
    private record Round(UUID source,FlightRecord.Credit pilot,Vec3 position,Vec3 movement,int age) {}

    void tick(ServerLevel level,List<Aircraft> planes,List<Combat.Ammo> ammo) {
        long now=level.getGameTime();
        for (int i=rounds.size();i>0;i--) {
            Round r=rounds.removeFirst();
            Vec3 end=r.position.add(r.movement);
            Aircraft hit=null;
            Combat.Ammo intercepted=null;
            int part=0;
            double first=1;
            for (Aircraft a:planes) {
                if (!a.isAlive() || a.getUUID().equals(r.source)) continue;
                Vec3 start=r.position.subtract(a.position().subtract(a.getDeltaMovement()));
                Vec3 delta=r.movement.subtract(a.getDeltaMovement());
                double f=Math.clamp(-start.dot(delta)/Math.max(.001,delta.lengthSqr()),0,first);
                if(start.add(delta.scale(f)).lengthSqr()>16*16)continue;
                var contact=AirframeDamage.trace(a,start,start.add(delta),false);
                if(contact!=null && contact.at()<=first) { first=contact.at(); hit=a; part=contact.part(); }
            }
            var pilot=level.getServer().getPlayerList().getPlayer(r.pilot.id());
            if (pilot!=null) for (var m:ammo) {
                if (!m.active() || m.friendly(pilot,r.source)) continue;
                double at=Combat.ammoContact(m,r.position,end);
                if (at<=first) {first=at; intercepted=m;}
            }
            if (!Combat.clearTerrain(level,r.position,r.position.lerp(end,first))) continue;
            if (intercepted!=null) {
                Combat.intercept(level,intercepted,r.pilot.id(),r.position.lerp(end,first));
            } else if (hit!=null) {
                hit.weaponHit(part,level.getEntity(r.source),r.pilot.id(),r.pilot);
            } else if (r.age<39) {
                rounds.addLast(new Round(r.source,r.pilot,end,r.movement.add(0,-.0245,0),r.age+1));
            }
        }
        sequences.keySet().removeIf(id -> !(level.getEntity(id) instanceof Aircraft));
        for (Aircraft a:planes) {
            if (!a.hasCannon()) continue;
            UUID id=a.getUUID();
            int n=sequences.getOrDefault(id,0);
            boolean firing = a.consumeFire(now);
            if (!firing && n==0) continue;
            Vec3 muzzle=a.position().add(a.muzzleOffset(a.getYRot(),a.getXRot(),a.bank()));
            if (!firing) {
                sequences.remove(id);
                Combat.broadcast(level,new Burst(Effect.END,a.getId(),muzzle,Vec3.ZERO,now,0));
                continue;
            }
            // The supplied capture loses 22 rounds over 0.7 s. Alternate 1 and 2 per tick.
            int count=Math.min(a.rounds(),switch(a.airframe()) {
                case RAFALE -> 2+n%12/11;
                case TYPHOON -> 1+((n+1)*5/12-n*5/12);
                case J10C -> 2;
                default -> 1+n%2;
            });
            Vec3 tracer=Vec3.ZERO;
            for (int j=0;j<count;j++) {
                Vec3 direction=a.getLookAngle().add((level.random.nextFloat()-.5)*.008,
                    (level.random.nextFloat()-.5)*.008,(level.random.nextFloat()-.5)*.008).normalize();
                tracer=a.getDeltaMovement().add(direction.scale(40));
                if (rounds.size()>=2048) rounds.removeFirst();
                rounds.addLast(new Round(id,FlightRecord.Credit.atRelease(a,(net.minecraft.server.level.ServerPlayer)a.getFirstPassenger(),a.airframe().gun()),muzzle,tracer,0));
            }
            a.spendRounds(count);
            sequences.put(id,n+1);
            Combat.broadcast(level,new Burst(n==0?Effect.FIRST:Effect.FIRE,a.getId(),muzzle,tracer,now,n));
        }
    }
}
