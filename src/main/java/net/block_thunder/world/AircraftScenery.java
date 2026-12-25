package net.block_thunder.world;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.Attitude;
import net.block_thunder.combat.Combat;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.block_thunder.network.FlightNetwork.*;

/** Optical data only. Unloaded aircraft never enter the entity, collision or radar lists. */
public final class AircraftScenery {
    private final Set<UUID> movingViewers=new HashSet<>();
    private record Sent(long tick,List<DistantJet> planes) {}
    private final Map<UUID,Sent> stationary=new HashMap<>();
    private boolean changed;

    public static boolean visible(Aircraft a,ServerPlayer viewer) {
        var pilot=a.getFirstPassenger();
        return a.isAlive() && !a.isInvisibleTo(viewer)
            && (pilot==null || !pilot.isSpectator() && !pilot.isInvisibleTo(viewer));
    }

    public static Parking parking(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(Parking.FACTORY,"block_thunder_parking");
    }

    public void join(ServerLevel level,Aircraft a) {
        // The actual entity is authoritative as soon as it is loaded.
        parking(level).forget(a.getUUID());
        changed=true;
    }

    public void leave(ServerLevel level,Aircraft a) {
        var saved=parking(level);
        if(a.getRemovalReason()==Entity.RemovalReason.UNLOADED_TO_CHUNK && canPark(a))
            saved.remember(a);
        else saved.forget(a.getUUID());
        changed=true;
    }

    private static boolean canPark(Aircraft a) {
        return !a.isTrainingTarget() && !a.isVehicle() && a.parked() && a.onGround() && !a.isInvisible();
    }

    public void update(ServerLevel level,List<Aircraft> candidates) {
        long now=level.getGameTime();
        Parking saved=parking(level);
        if(candidates.isEmpty() && saved.empty() && stationary.isEmpty() && movingViewers.isEmpty())return;
        // Keep parked entries in the world save even if saving precedes chunk unload.
        for(var a:candidates) {
            if(a.isAlive() && canPark(a)) {
                if(changed || now%20==0 || !saved.entries.containsKey(a.getUUID()))
                    changed|=saved.remember(a);
            } else changed|=saved.forget(a.getUUID());
        }
        if(level.players().isEmpty()) {
            movingViewers.clear();
            stationary.clear();
            return;
        }
        boolean refresh=changed || now%10==0;
        changed=false;
        if(refresh) {
            stationary.keySet().removeIf(id->level.getPlayerByUUID(id)==null);
            movingViewers.removeIf(id->level.getPlayerByUUID(id)==null);
        }
        var liveJets=new ArrayList<DistantJet>();
        for(var a:candidates)if(!saved.entries.containsKey(a.getUUID()) && a.isAlive())
            liveJets.add(new DistantJet(a.getUUID(),a.getId(),a.airframe(),Frame.of(a),a.getDeltaMovement()));
        var moving=new ArrayList<DistantJet>();
        var parked=new ArrayList<DistantJet>();
        for(var viewer:level.players()) {
            var own=viewer.getVehicle() instanceof Aircraft a?a:null;
            boolean pilot=own!=null && own.getFirstPassenger()==viewer;
            Vec3 eye=own!=null?own.sensorPosition():viewer.getEyePosition();
            var id=viewer.getUUID();
            // Pilots already have live optical contacts. Bystanders do not
            // receive any radar, names or targeting information.
            moving.clear();
            if(!pilot)for(var jet:liveJets) {
                Vec3 pos=jet.frame().pos();
                double range=pos.y+Aircraft.SENSOR_Y>=CONTRAIL_ALTITUDE?CONTRAIL_RANGE:VISUAL_RANGE;
                if(pos.distanceToSqr(eye)<=range*range && level.getEntity(jet.id()) instanceof Aircraft a
                    && a!=own && visible(a,viewer))moving.add(jet);
            }
            var live=nearest(level,eye,moving);
            if(!live.isEmpty() || movingViewers.remove(id)) {
                PacketDistributor.sendToPlayer(viewer,new Scenery(level.dimension().location(),now,false,live));
                if(!live.isEmpty())movingViewers.add(id);
            }
            if(!refresh)continue;
            parked.clear();
            for(var p:saved.entries.values()) {
                if(p.frame().pos().distanceToSqr(eye)>(double)VISUAL_RANGE*VISUAL_RANGE)continue;
                if(level.getEntity(p.uuid()) instanceof Aircraft a) {
                    if(pilot || a==own || !visible(a,viewer))continue;
                    parked.add(new DistantJet(p.uuid(),a.getId(),p.type(),p.frame(),Vec3.ZERO));
                } else parked.add(p);
            }
            var planes=nearest(level,eye,parked);
            var previous=stationary.get(id);
            if(planes.isEmpty() && previous==null)continue;
            if(previous!=null && now-previous.tick<60 && previous.planes.equals(planes))continue;
            PacketDistributor.sendToPlayer(viewer,new Scenery(level.dimension().location(),now,true,planes));
            if(planes.isEmpty())stationary.remove(id);
            else stationary.put(id,new Sent(now,planes));
        }
    }

    private static List<DistantJet> nearest(ServerLevel level,Vec3 eye,List<DistantJet> jets) {
        if(jets.isEmpty())return List.of();
        jets.sort(Comparator.comparingDouble(j->eye.distanceToSqr(j.frame().pos())));
        var result=new ArrayList<DistantJet>();
        for(var jet:jets) {
            if(Combat.clearTerrain(level,eye,jet.frame().pos().add(0,Aircraft.SENSOR_Y,0)))result.add(jet);
            if(result.size()==MAX_VISUAL)break;
        }
        return List.copyOf(result);
    }

    public static final class Parking extends SavedData {
        static final Factory<Parking> FACTORY=new Factory<>(Parking::new,Parking::load);
        private final Map<UUID,DistantJet> entries=new HashMap<>();
        public boolean empty(){return entries.isEmpty();}

        boolean remember(Aircraft a) {
            var p=new DistantJet(a.getUUID(),0,a.airframe(),Frame.of(a),Vec3.ZERO);
            if(p.equals(entries.put(p.uuid(),p)))return false;
            setDirty();
            return true;
        }

        boolean forget(UUID id) {
            if(entries.remove(id)==null)return false;
            setDirty();
            return true;
        }

        private static long legacyStores(Airframe frame,int packed) {
            int variants=switch(frame) {
                case TYPHOON,RAFALE -> (packed>>>10)&frame.stations();
                case J15T -> (packed>>>28)<<10;
                default -> 0;
            };
            return Integer.toUnsignedLong(packed) | (long)variants<<32;
        }
        static Parking load(CompoundTag root,HolderLookup.Provider registries) {
            var saved=new Parking();
            for(var tag:root.getList("Aircraft",Tag.TAG_COMPOUND)) {
                var n=(CompoundTag)tag;
                if(!n.hasUUID("UUID"))continue;
                Airframe type;
                try { type=Airframe.valueOf(n.getString("Airframe")); }
                catch(IllegalArgumentException obsolete){ continue; }
                Vec3 pos=new Vec3(n.getDouble("X"),n.getDouble("Y"),n.getDouble("Z"));
                var pose=new Attitude(n.getFloat("Yaw"),n.getFloat("Pitch"),n.getFloat("Roll"));
                Frame frame=new Frame(pos,pose,n.getInt("Surfaces"),n.getByte("Gear"),n.getByte("Brake"),
                    n.contains("Stores",Tag.TAG_INT)?legacyStores(type,n.getInt("Stores")):n.getLong("Stores"),n.getInt("Damage"),0,0);
                UUID uuid=n.getUUID("UUID");
                saved.entries.put(uuid,new DistantJet(uuid,0,type,frame,Vec3.ZERO));
            }
            return saved;
        }
        @Override public CompoundTag save(CompoundTag root,HolderLookup.Provider registries) {
            var list=new ListTag();
            for(var p:entries.values()) {
                var n=new CompoundTag();
                var f=p.frame();
                n.putUUID("UUID",p.uuid()); n.putString("Airframe",p.type().name());
                n.putDouble("X",f.pos().x); n.putDouble("Y",f.pos().y); n.putDouble("Z",f.pos().z);
                n.putFloat("Yaw",f.pose().yaw()); n.putFloat("Pitch",f.pose().pitch()); n.putFloat("Roll",f.pose().bank());
                n.putInt("Surfaces",f.surfaces()); n.putByte("Gear",f.gear()); n.putByte("Brake",f.brake());
                n.putLong("Stores",f.stores()); n.putInt("Damage",f.damage());
                list.add(n);
            }
            root.put("Aircraft",list);
            return root;
        }
    }
}
