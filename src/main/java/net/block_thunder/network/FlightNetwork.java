package net.block_thunder.network;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.Attitude;
import net.block_thunder.combat.Combat;
import net.block_thunder.missile.MissileCard;
import net.block_thunder.missile.MotorCurve;
import net.block_thunder.world.PilotStream;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;

public final class FlightNetwork {
    public static final int THROTTLE_UP = 1, THROTTLE_DOWN = 2, BRAKE = 4;
    public static final int RADAR = 8, CYCLE = 16, UNLOCK = 32, FIRE = 64, LOCK = 128;
    public static final int MODE = 256, ARC = 512, RANGE = 1024, LEFT = 2048, RIGHT = 4096;
    public static final int UP = 8192, DOWN = 16384, CENTER = 32768, WEAPON = 65536, LOOK = 131072;
    public static final int PITCH_DOWN = 1<<18, PITCH_UP = 1<<19, BANK_LEFT = 1<<20, BANK_RIGHT = 1<<21;
    public static final int YAW_LEFT = 1<<22, YAW_RIGHT = 1<<23, EXIT = 1<<24, CANNON = 1<<25, CANNON_TAP = 1<<26;
    public static final int GEAR = 1<<27, CLOSE_MODE=1<<28, SENSOR=1<<29, GROUP=1<<30, IFF=1<<31;
    public static final int FARTHER=1, NEARER=2, FLARE=4, CHAFF=8, AIRBRAKE_TOGGLE=16, MANEUVER_TOGGLE=32, ABANDON=64, CANCEL_ABANDON=128;
    public static final int CURSOR_X=20, CURSOR_Y=11, RANGE_STEPS=50;
    public static float slewStep(int x,int y) { return (float)(3/Math.max(1,Math.hypot(x,y))); }
    public static final int IRST=1, ESM=2, SHOW_FRIENDS=4, PD=8, IR_CUE=16, ESA=32;
    public static final int AXES = PITCH_DOWN | PITCH_UP | BANK_LEFT | BANK_RIGHT | YAW_LEFT | YAW_RIGHT;
    public static final int CONTINUOUS = THROTTLE_UP | THROTTLE_DOWN | BRAKE | AXES | CANNON;
    public static final int VISUAL_RANGE = 16000;
    public static final int CONTRAIL_RANGE=24_000, CONTRAIL_ALTITUDE=9_000;
    public static final int MAX_VAPOR=32;
    public static final int MAX_VISUAL = 20;
    public static final int MAX_CONTACTS = 20, MAX_WARNINGS = 64, MAX_SHOTS = 32;
    public static final int OFF = 0, SEARCH = 1, DOGFIGHT = 2, HELMET = 3, TRACK = 4;
    public enum Pattern { AWAY, APPROACH, WEAVE, CIRCLE }
    public static final java.util.List<Integer> TARGET_RANGES=java.util.List.of(500,2000,5000,10000,20000,40000);
    public static final int RWR_RANGE = 70_000;
    public static final double RWR_RANGE_SQR = (double) RWR_RANGE * RWR_RANGE;

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("38");
        registrar.optional().playToServer(Training.TYPE,Training.CODEC,(packet,ctx)->{
            if(ctx.player() instanceof ServerPlayer pilot && pilot.getVehicle() instanceof Aircraft craft
                    && craft.getFirstPassenger()==pilot && craft.getId()==packet.id && craft.isAlive())
                Combat.training(pilot,craft,packet);
        });
        registrar.optional().playToServer(ResumeChunks.TYPE,ResumeChunks.CODEC,(packet,ctx)->{
            if(ctx.player() instanceof ServerPlayer player)
                ((PilotStream)player.serverLevel().getChunkSource().chunkMap).block_thunder$recover(player,packet.missing);
        });
        registrar.playToServer(StreamPreference.TYPE,StreamPreference.CODEC,(packet,ctx)->{
            if(ctx.player() instanceof ServerPlayer pilot && pilot.getVehicle() instanceof Aircraft craft
                    && craft.getFirstPassenger()==pilot && craft.getId()==packet.id)
                craft.setStreamLimit(packet.kmh);
        });
        registrar.playToServer(Configure.TYPE,Configure.CODEC,(packet,ctx)->{
            if(ctx.player() instanceof ServerPlayer pilot && pilot.getVehicle() instanceof Aircraft craft
                    && craft.getFirstPassenger()==pilot && craft.getId()==packet.id) {
                boolean ok=craft.configure(packet);
                pilot.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    ok ? "hud.block_thunder.configured" : "hud.block_thunder.park_first"),true);
            }
        });
        registrar.playToServer(Input.TYPE, Input.CODEC, (packet, ctx) -> {
            if (ctx.player() instanceof ServerPlayer pilot && pilot.getVehicle() instanceof Aircraft craft
                && craft.getFirstPassenger() == pilot && Float.isFinite(packet.yaw) && Float.isFinite(packet.pitch)
                && Float.isFinite(packet.aimYaw) && Float.isFinite(packet.aimPitch)) {
                if ((packet.buttons & EXIT) != 0) {
                    pilot.stopRiding();
                    return;
                }
                if((packet.cursor & CANCEL_ABANDON)!=0) {
                    craft.abandonInput(false);
                    return;
                }
                craft.abandonInput((packet.cursor & ABANDON)!=0);
                if(craft.wrecked())return;
                craft.acceptControls(packet.yaw, packet.pitch, packet.buttons);
                if ((packet.buttons & LOOK) != 0) craft.steer(packet.aimYaw,packet.aimPitch);
                if ((packet.cursor & AIRBRAKE_TOGGLE) != 0) craft.toggleAirbrake();
                if ((packet.cursor & MANEUVER_TOGGLE)!=0) craft.toggleManeuver();
                craft.radar.request(packet.buttons);
                craft.radar.cursor(packet.cursor);
                craft.countermeasures.request(packet.cursor);
            }
        });
        registrar.playToClient(Burst.TYPE, Burst.CODEC, (packet, ctx) -> {
            if (ClientInbox.bursts.size()>=128) ClientInbox.bursts.removeFirst();
            ClientInbox.bursts.addLast(packet);
        });
        registrar.playToClient(LiveView.TYPE,LiveView.CODEC,(packet,ctx)->ClientInbox.view=packet);
        registrar.playToServer(ViewControl.TYPE,ViewControl.CODEC,(packet,ctx)->{
            if(ctx.player() instanceof ServerPlayer pilot) Combat.controlView(pilot,packet.victim,packet.start);
        });
        registrar.playToClient(Status.TYPE, Status.CODEC, (packet, ctx) -> ClientInbox.latest = packet);
        registrar.playToClient(Scenery.TYPE,Scenery.CODEC,(packet,ctx)->{
            if(packet.parked)ClientInbox.parked=packet;
            else ClientInbox.moving=packet;
        });
        registrar.playToClient(Atmosphere.TYPE, Atmosphere.CODEC, (packet, ctx) -> ClientInbox.atmosphere = packet);
        registrar.playToClient(Engines.TYPE, Engines.CODEC, (packet, ctx) -> ClientInbox.engines = packet);
        registrar.playToClient(Feedback.TYPE, Feedback.CODEC, (packet, ctx) -> ClientInbox.events.addLast(packet));
    }

    // Transient events go to the pilot once, independently of periodic radar snapshots.
    public enum Cue {
        IGNITION, HIT, DESTROYED, SELECTED, SEVERE, RADAR_REQUIRED,
        GEAR_DOWN, GEAR_UP, BRAKE_OPEN, BRAKE_CLOSED, FLAPS_TAKEOFF, FLAPS_UP, DISPENSE, RADAR_SEEKER_ON, INTERCEPTED, MANEUVER_ON, MANEUVER_OFF
    }
    public record Feedback(int aircraftId, Cue cue, int slot) implements CustomPacketPayload {
        static final Type<Feedback> TYPE = new Type<>(BlockThunder.id("feedback"));
        static final StreamCodec<RegistryFriendlyByteBuf, Feedback> CODEC = StreamCodec.of(
            (b, s) -> { b.writeVarInt(s.aircraftId); b.writeEnum(s.cue); b.writeByte(s.slot); },
            b -> new Feedback(b.readVarInt(), b.readEnum(Cue.class), b.readByte()));
        @Override public Type<Feedback> type() { return TYPE; }
    }

    public enum Effect { FIRST, FIRE, END, BREAKUP, FLARE, CHAFF, FLYBY, IMPACT_PASS, FATAL_PASS, WEAPON_KILL, JET_PASS, LOCAL_CRASH, LOCAL_HIT, EJECT, GROUND_IMPACT, PILOT_LANDED, TOUCHDOWN, MISSILE_IMPACT;
        private boolean hasSoundFlags() {
            return this==WEAPON_KILL || this==IMPACT_PASS || this==FATAL_PASS || this==LOCAL_CRASH
                || this==GROUND_IMPACT || this==TOUCHDOWN || this==MISSILE_IMPACT;
        }
    }
    public static final int VIEW_CUT=84, VIEW_END=154;

    public record Debrief(UUID shooter, String name, Airframe plane, String weapon, int seconds, int kills,
                          int distance, int source) {
        void write(RegistryFriendlyByteBuf b) {
            b.writeUUID(shooter); b.writeUtf(name,64); b.writeEnum(plane); b.writeUtf(weapon,32);
            b.writeVarInt(seconds); b.writeVarInt(kills); b.writeVarInt(distance); b.writeVarInt(source);
        }
        static Debrief read(RegistryFriendlyByteBuf b) {
            return new Debrief(b.readUUID(),b.readUtf(64),b.readEnum(Airframe.class),b.readUtf(32),
                b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt());
        }
    }

    // This short unicast stream keeps the camera on the same aircraft even
    // outside vanilla tracking range. A null frame ends the shot immediately.
    public record Frame(Vec3 pos, Attitude pose, int surfaces, byte gear, byte brake, long stores, int damage,
                        int throttle,float speed) {
        public static Frame of(Aircraft a) {
            return new Frame(a.position(),a.attitude(1),a.surfaces(),a.gearStep(),a.brakeStep(),
                a.displayStores(),a.damageMask(),a.throttlePercent(),a.speed());
        }
        void write(RegistryFriendlyByteBuf b) {
            b.writeVec3(pos); b.writeFloat(pose.yaw()); b.writeFloat(pose.pitch()); b.writeFloat(pose.bank());
            b.writeInt(surfaces); b.writeByte(gear); b.writeByte(brake);
            b.writeVarLong(stores); b.writeVarInt(damage); b.writeByte(throttle); b.writeFloat(speed);
        }
        static Frame read(RegistryFriendlyByteBuf b) {
            return new Frame(b.readVec3(),new Attitude(b.readFloat(),b.readFloat(),b.readFloat()),
                b.readInt(),b.readByte(),b.readByte(),b.readVarLong(),b.readVarInt(),b.readUnsignedByte(),b.readFloat());
        }
    }
    public record LiveView(int victim,int source,long tick,Frame frame) implements CustomPacketPayload {
        static final Type<LiveView> TYPE=new Type<>(BlockThunder.id("live_view"));
        static final StreamCodec<RegistryFriendlyByteBuf,LiveView> CODEC=StreamCodec.of(
            (b,v)->{
                b.writeVarInt(v.victim); b.writeVarInt(v.source); b.writeVarLong(v.tick);
                b.writeBoolean(v.frame!=null);
                if(v.frame!=null)v.frame.write(b);
            }, b->new LiveView(b.readVarInt(),b.readVarInt(),b.readVarLong(),b.readBoolean()?Frame.read(b):null));
        @Override public Type<LiveView> type(){return TYPE;}
    }
    public record ViewControl(int victim,boolean start) implements CustomPacketPayload {
        static final Type<ViewControl> TYPE=new Type<>(BlockThunder.id("view_control"));
        static final StreamCodec<RegistryFriendlyByteBuf,ViewControl> CODEC=StreamCodec.of(
            (b,v)->{b.writeVarInt(v.victim);b.writeBoolean(v.start);},b->new ViewControl(b.readVarInt(),b.readBoolean()));
        @Override public Type<ViewControl> type(){return TYPE;}
    }

    // The original entity may never have been tracked by a distant client.
    public record Breakup(Airframe frame, float yaw, float pitch, float bank, int surfaces, byte gear, byte brake,
                          long stores, int clearance, int pilot, String attacker, int damage,int cause,Debrief report) {
        public Breakup privateCopy(Debrief info) {
            return new Breakup(frame,yaw,pitch,bank,surfaces,gear,brake,stores,clearance,pilot,attacker,damage,cause,info);
        }
        void write(RegistryFriendlyByteBuf b) {
            b.writeEnum(frame);
            b.writeFloat(yaw); b.writeFloat(pitch); b.writeFloat(bank);
            b.writeInt(surfaces); b.writeByte(gear); b.writeByte(brake); b.writeVarLong(stores);
            b.writeVarInt(clearance); b.writeVarInt(pilot); b.writeUtf(attacker,64); b.writeVarInt(damage); b.writeVarInt(cause);
            b.writeBoolean(report!=null);
            if(report!=null)report.write(b);
        }
        static Breakup read(RegistryFriendlyByteBuf b) {
            return new Breakup(b.readEnum(Airframe.class),b.readFloat(),b.readFloat(),b.readFloat(),
                b.readInt(),b.readByte(),b.readByte(),b.readVarLong(),b.readVarInt(),b.readVarInt(),b.readUtf(64),b.readVarInt(),b.readVarInt(),b.readBoolean()?Debrief.read(b):null);
        }
    }

    public record Burst(Effect kind, int source, Vec3 pos, Vec3 velocity, long tick, int seed, Breakup breakup,
                        int soundFlags, Vec3 carrierMotion) implements CustomPacketPayload {
        public Burst(Effect kind,int source,Vec3 pos,Vec3 velocity,long tick,int seed,Breakup breakup,int soundFlags) {
            this(kind,source,pos,velocity,tick,seed,breakup,soundFlags,Vec3.ZERO);
        }
        public static final int MISSILE_SOUND=1, AIRCRAFT_SOUND=2, MID_BLAST=4, GROUND=8, WATER=16, BELLY=32, NO_DAMAGE=64;
        public Burst(Effect kind,int source,Vec3 pos,Vec3 velocity,long tick,int seed,Breakup breakup) {
            this(kind,source,pos,velocity,tick,seed,breakup,0);
        }
        public Burst(Effect kind,int source,Vec3 pos,Vec3 velocity,long tick,int seed) {
            this(kind,source,pos,velocity,tick,seed,null);
        }
        static final Type<Burst> TYPE = new Type<>(BlockThunder.id("burst"));
        static final StreamCodec<RegistryFriendlyByteBuf,Burst> CODEC = StreamCodec.of(
            (b,v) -> { b.writeEnum(v.kind); b.writeVarInt(v.source); b.writeVec3(v.pos); writeMotion(b,v.velocity);
                b.writeVarLong(v.tick); b.writeInt(v.seed);
                if(v.kind==Effect.FLARE) writeMotion(b,v.carrierMotion);
                if(v.kind==Effect.BREAKUP || v.kind==Effect.EJECT) v.breakup.write(b);
                if(v.kind.hasSoundFlags()) b.writeByte(v.soundFlags);
            }, b -> {
                var kind=b.readEnum(Effect.class);
                return new Burst(kind,b.readVarInt(),b.readVec3(),readMotion(b),b.readVarLong(),b.readInt(),
                    kind==Effect.BREAKUP || kind==Effect.EJECT ? Breakup.read(b) : null,kind.hasSoundFlags()?b.readUnsignedByte():0,
                    kind==Effect.FLARE?readMotion(b):Vec3.ZERO);
            });
        @Override public Type<Burst> type() { return TYPE; }
    }

    public record ResumeChunks(int missing) implements CustomPacketPayload {
        public static final Type<ResumeChunks> TYPE=new Type<>(BlockThunder.id("resume_chunks"));
        static final StreamCodec<RegistryFriendlyByteBuf,ResumeChunks> CODEC=StreamCodec.of(
            (b,v)->b.writeVarInt(v.missing), b->new ResumeChunks(b.readVarInt()));
        @Override public Type<ResumeChunks> type() { return TYPE; }
    }

    public record Training(int id,Airframe frame,Pattern pattern,int distance) implements CustomPacketPayload {
        public static final Type<Training> TYPE=new Type<>(BlockThunder.id("training"));
        static final StreamCodec<RegistryFriendlyByteBuf,Training> CODEC=StreamCodec.of(
            (b,v)->{ b.writeVarInt(v.id); b.writeEnum(v.frame); b.writeEnum(v.pattern); b.writeVarInt(v.distance); },
            b->new Training(b.readVarInt(),b.readEnum(Airframe.class),b.readEnum(Pattern.class),b.readVarInt()));
        @Override public Type<Training> type(){ return TYPE; }
    }

    public record StreamPreference(int id,int kmh) implements CustomPacketPayload {
        static final Type<StreamPreference> TYPE=new Type<>(BlockThunder.id("stream_preference"));
        static final StreamCodec<RegistryFriendlyByteBuf,StreamPreference> CODEC=StreamCodec.of(
            (b,v)->{ b.writeVarInt(v.id); b.writeVarInt(v.kmh); },
            b->new StreamPreference(b.readVarInt(),b.readVarInt()));
        @Override public Type<StreamPreference> type(){ return TYPE; }
    }

    public record Configure(int id,int stations,int infrared,int flares,int chaff,int tanks,int variants) implements CustomPacketPayload {
        public Configure(int id,int stations,int infrared,int flares,int chaff,int tanks){this(id,stations,infrared,flares,chaff,tanks,0);}
        public Configure(int id,int stations,int infrared,int flares,int chaff){this(id,stations,infrared,flares,chaff,0);}
        static final Type<Configure> TYPE=new Type<>(BlockThunder.id("configure"));
        static final StreamCodec<RegistryFriendlyByteBuf,Configure> CODEC=StreamCodec.of(
            (b,v)->{ b.writeVarInt(v.id); b.writeShort(v.stations); b.writeShort(v.infrared);
                b.writeShort(v.flares); b.writeShort(v.chaff); b.writeInt(v.tanks); b.writeInt(v.variants); },
            b->new Configure(b.readVarInt(),b.readUnsignedShort(),b.readUnsignedShort(),b.readUnsignedShort(),b.readUnsignedShort(),b.readInt(),b.readInt()));
        @Override public Type<Configure> type(){ return TYPE; }
    }

    // While looking around, helmet sight and steering can move independently.
    public record Input(float yaw, float pitch, int buttons, int cursor, float aimYaw, float aimPitch) implements CustomPacketPayload {
        public Input(float yaw,float pitch,int buttons,int cursor) { this(yaw,pitch,buttons,cursor,yaw,pitch); }
        public Input(float yaw,float pitch,int buttons) { this(yaw,pitch,buttons,0); }
        static final Type<Input> TYPE = new Type<>(BlockThunder.id("controls"));
        static final StreamCodec<RegistryFriendlyByteBuf, Input> CODEC = StreamCodec.of(
            (b,v) -> {
                b.writeFloat(v.yaw); b.writeFloat(v.pitch); b.writeVarInt(v.buttons); b.writeByte(v.cursor);
                if ((v.buttons & LOOK)!=0) { b.writeFloat(v.aimYaw); b.writeFloat(v.aimPitch); }
            }, b -> {
                float yaw=b.readFloat(), pitch=b.readFloat();
                int buttons=b.readVarInt(), cursor=b.readUnsignedByte();
                return (buttons & LOOK)!=0 ? new Input(yaw,pitch,buttons,cursor,b.readFloat(),b.readFloat())
                    : new Input(yaw,pitch,buttons,cursor);
            });
        @Override public Type<Input> type() { return TYPE; }
    }

    public record Blip(int entity, Vec3 pos, Vec3 velocity, float azimuth, float elevation, int distance,
                       int flags, int frame, float yaw, float pitch, float roll, long stores, int agl, int surfaces, byte gear, byte brake, float closure, int damage,String pilot) {
        public static final int SELECTED = 1, MEMORY = 2, IR = 4, RADAR = 8, VISIBLE = 16, FRIEND = 32, MISSILE = 64;
        public boolean missile() { return (flags & MISSILE)!=0; }
        public boolean visible() { return (flags & VISIBLE)!=0; }
        public boolean friendly() { return (flags & FRIEND)!=0; }
        public boolean selected() { return (flags & (SELECTED | IR)) != 0; }
        public boolean radarSelected() { return (flags & SELECTED) != 0; }
        public boolean radarContact() { return (flags & RADAR) != 0; }
        public boolean memory() { return (flags & MEMORY) != 0; }
    }

    public enum Source {
        RFL, AAA, MSL, LOCK, SAM, ADS;
        // ADS is a confirmed armed ground emitter or its pre-seeker launch.
        // SAM is its active missile. A plain MSL is never evidence of a SAM.
        public boolean airDefense() { return this==ADS || this==SAM; }
        public boolean missile() { return this==MSL || this==SAM; }
        // Keep the distinct lock cadence and symbol, with a shared emitter label.
        public String label() { return this == LOCK ? RFL.name() : missile() ? MSL.name() : name(); }
    }
    public record Warning(UUID id, Source type, float bearing, float elevation, int distance,
                          boolean incoming, boolean friendly, Airframe emitter) {
        private static final Airframe[] EMITTERS=Airframe.values();
        public Warning(UUID id,Source type,float bearing,float elevation,int distance,boolean incoming,boolean friendly) {
            this(id,type,bearing,elevation,distance,incoming,friendly,null);
        }
        // Bits 0..2 stay compatible with older receivers. Zero in bits 3..7
        // means an unidentified emitter, including reports from older servers.
        private int flags() {
            return (incoming?1:0) | (friendly?2:0) | (type==Source.ADS?4:0)
                | (emitter==null?0:(emitter.ordinal()+1)<<3);
        }
        private static Airframe identify(int flags) {
            int index=(flags>>>3)-1;
            return index>=0 && index<EMITTERS.length ? EMITTERS[index] : null;
        }
        public boolean launchAlarm() {
            return !friendly && incoming && (type.missile() || type==Source.ADS);
        }
    }
    // Optical-only returns carry no radar target or guidance capability. Keep
    // the two flags in the existing byte so the last list stays self-delimiting.
    public record MissileEcho(Vec3 pos, Vec3 motion, int id, boolean selected, boolean friendly,
                              boolean visible, boolean opticalOnly) {}
    public enum Phase { LINK, COAST, ACTIVE, HEAT }
    // Only the launch pilot receives the missile's own estimate. The two flags
    // are independent: a transmitting seeker may have lost its return.
    public record Guidance(Vec3 estimate,Vec3 drift,boolean linked,boolean radiating) {
        public static final int ACTIVE_RANGE=MissileCard.PL12A.capture();
        public double dashedFraction(double distance) {
            return radiating || !(distance>0) ? 0 : Math.max(0,1-ACTIVE_RANGE/distance);
        }
    }
    public record Trail(Vec3 pos, Vec3 velocity, int model, boolean own, int target, int id, int life, Phase phase,
                        boolean visible, boolean friendly, Guidance guidance) {
        public Trail(Vec3 pos, Vec3 velocity, int model, boolean own, int target, int id, int life, Phase phase,
                     boolean visible, boolean friendly) {
            this(pos,velocity,model,own,target,id,life,phase,visible,friendly,null);
        }
        public static boolean linkedHeat(int model) { return MissileCard.limits(model).linkedHeat(); }
        public static boolean heat(int model) { return MissileCard.limits(model).heat(); }
        public static int ignition(int model) { return heat(model)?1:4; }
        public static int burnout(int model) { return ignition(model)+MotorCurve.burnTicks(model); }
        public static boolean burning(int model, double life) {
            return life>=ignition(model) && life<burnout(model);
        }
    }

    // Cosmetic samples are sent to observers independently of entity tracking or radar.
    public record DistantJet(UUID uuid, int id, Airframe type, Frame frame, Vec3 motion) {}
    public record Scenery(ResourceLocation dimension,long tick,boolean parked,List<DistantJet> aircraft)
            implements CustomPacketPayload {
        static final Type<Scenery> TYPE=new Type<>(BlockThunder.id("scenery"));
        static final StreamCodec<RegistryFriendlyByteBuf,Scenery> CODEC=StreamCodec.of(
            (b,s)->{
                b.writeResourceLocation(s.dimension); b.writeVarLong(s.tick); b.writeBoolean(s.parked);
                b.writeVarInt(s.aircraft.size());
                for(var jet:s.aircraft) {
                    b.writeUUID(jet.uuid); b.writeVarInt(jet.id); b.writeEnum(jet.type);
                    jet.frame.write(b);
                    if(!s.parked)writeMotion(b,jet.motion);
                }
            },b->{
                var dimension=b.readResourceLocation();
                long tick=b.readVarLong();
                boolean parked=b.readBoolean();
                int size=count(b,MAX_VISUAL);
                var aircraft=new ArrayList<DistantJet>(size);
                for(int i=0;i<size;i++)aircraft.add(new DistantJet(b.readUUID(),b.readVarInt(),b.readEnum(Airframe.class),
                    Frame.read(b),parked?Vec3.ZERO:readMotion(b)));
                return new Scenery(dimension,tick,parked,List.copyOf(aircraft));
            });
        @Override public Type<Scenery> type(){return TYPE;}
        public boolean contains(UUID uuid) {
            for(var jet:aircraft)if(jet.uuid.equals(uuid))return true;
            return false;
        }
    }

    public record Vapor(int id, Airframe frame, Vec3 pos, Vec3 motion, Attitude pose, int engines, int sonic) {
        public boolean contrail() { return engines!=0; }
    }
    public record Smoke(int id, int model, Vec3 pos, Vec3 motion) {}
    public record Atmosphere(ResourceLocation dimension, long tick, List<Vapor> vapor, List<Smoke> smoke)
            implements CustomPacketPayload {
        static final Type<Atmosphere> TYPE=new Type<>(BlockThunder.id("atmosphere"));
        static final StreamCodec<RegistryFriendlyByteBuf,Atmosphere> CODEC=StreamCodec.of(
            (b,s)->{
                b.writeResourceLocation(s.dimension); b.writeVarLong(s.tick);
                b.writeVarInt(s.vapor.size());
                for(var v:s.vapor) {
                    b.writeVarInt(v.id); b.writeEnum(v.frame); b.writeVec3(v.pos); writeMotion(b,v.motion);
                    b.writeFloat(v.pose.yaw()); b.writeFloat(v.pose.pitch()); b.writeFloat(v.pose.bank());
                    b.writeByte(v.engines); b.writeByte(v.sonic);
                }
                b.writeVarInt(s.smoke.size());
                for(var s0:s.smoke) {
                    b.writeVarInt(s0.id); b.writeByte(s0.model); b.writeVec3(s0.pos); writeMotion(b,s0.motion);
                }
            }, b->{
                var dimension=b.readResourceLocation();
                long tick=b.readVarLong();
                List<Vapor> vapor=new ArrayList<>();
                for(int i=count(b,MAX_VAPOR);i>0;i--)
                    vapor.add(new Vapor(b.readVarInt(),b.readEnum(Airframe.class),b.readVec3(),readMotion(b),
                        new Attitude(b.readFloat(),b.readFloat(),b.readFloat()),b.readUnsignedByte(),b.readUnsignedByte()));
                List<Smoke> smoke=new ArrayList<>();
                for(int i=count(b,MAX_SHOTS);i>0;i--)
                    smoke.add(new Smoke(b.readVarInt(),b.readUnsignedByte(),b.readVec3(),readMotion(b)));
                return new Atmosphere(dimension,tick,List.copyOf(vapor),List.copyOf(smoke));
            });
        @Override public Type<Atmosphere> type() { return TYPE; }
    }

    public static final int MISSILE_PASS_RANGE=600, JET_PASS_RANGE=900;
    public static final int ENGINE_RANGE=12_000, MAX_ENGINES=6;
    public record Engine(int id, Airframe frame, Vec3 pos, Vec3 motion, Vec3 nose, int throttle, int power, boolean grounded) {}
    public record Engines(ResourceLocation dimension,long tick,List<Engine> sources) implements CustomPacketPayload {
        static final Type<Engines> TYPE=new Type<>(BlockThunder.id("engines"));
        static final StreamCodec<RegistryFriendlyByteBuf,Engines> CODEC=StreamCodec.of((b,p)->{
            b.writeResourceLocation(p.dimension); b.writeVarLong(p.tick);
            b.writeVarInt(p.sources.size());
            for (var e:p.sources) {
                b.writeVarInt(e.id); b.writeEnum(e.frame); b.writeVec3(e.pos); writeMotion(b,e.motion);
                b.writeFloat((float)e.nose.x); b.writeFloat((float)e.nose.y); b.writeFloat((float)e.nose.z);
                b.writeByte(e.throttle); b.writeByte(e.power | (e.grounded?128:0));
            }
        },b->{
            var dimension=b.readResourceLocation();
            long tick=b.readVarLong();
            var sources=new ArrayList<Engine>();
            for(int i=count(b,MAX_ENGINES);i>0;i--) {
                int id=b.readVarInt();
                Airframe frame=b.readEnum(Airframe.class);
                Vec3 pos=b.readVec3(), motion=readMotion(b), nose=new Vec3(b.readFloat(),b.readFloat(),b.readFloat());
                int throttle=b.readUnsignedByte(), power=b.readUnsignedByte();
                sources.add(new Engine(id,frame,pos,motion,nose,throttle,power & 127,(power & 128)!=0));
            }
            return new Engines(dimension,tick,List.copyOf(sources));
        });
        @Override public Type<Engines> type() {return TYPE;}
    }

    public record Status(int aircraftId, long tick, Vec3 origin, Vec3 velocity, int mode, int range, int width, int height,
                         float az, float el, int sweep, boolean armed, int progress, int message, long armedAt, long lostAt, Vec3 lostPoint, List<Blip> contacts,
                         List<Warning> warnings, List<Trail> trails, int sensors, int cursor, float cursorAz,
                         List<MissileEcho> missiles) implements CustomPacketPayload {
        static final Type<Status> TYPE = new Type<>(BlockThunder.id("radar"));
        public boolean irCue() { return armed && (sensors&IR_CUE)!=0; }
        public boolean hasGuidance() {
            for(var t:trails)if(t.own && t.guidance!=null)return true;
            return false;
        }
        // In-mod projectiles can be both optical trails and radar returns.
        // A reference is valid only inside this packet and for identical samples.
        // Never depend on an earlier snapshot, entity tracking or packet order.
        private int trailIndex(MissileEcho echo,int used) {
            if(echo.id>=0)return -1;
            for(int i=0;i<trails.size();i++) {
                Trail t=trails.get(i);
                if(-t.id==echo.id && (used & (1<<i))==0 && t.pos.equals(echo.pos) && t.velocity.equals(echo.motion))return i;
            }
            return -1;
        }
        static final StreamCodec<RegistryFriendlyByteBuf, Status> CODEC = StreamCodec.of(
            (b, s) -> {
                b.writeVarInt(s.aircraftId);
                b.writeVarLong(s.tick);
                b.writeVec3(s.origin);
                writeMotion(b,s.velocity);
                b.writeByte(s.mode); b.writeByte(s.sensors); b.writeVarInt(s.cursor); b.writeFloat(s.cursorAz);
                b.writeVarInt(s.range);
                b.writeByte(s.width);
                b.writeByte(s.height);
                b.writeFloat(s.az);
                b.writeFloat(s.el);
                b.writeByte(s.sweep);
                b.writeBoolean(s.armed);
                b.writeByte(s.progress);
                b.writeByte(s.message);
                b.writeVarLong(s.armedAt);
                b.writeBoolean(s.lostPoint!=null);
                if (s.lostPoint!=null) { b.writeVarLong(s.lostAt); b.writeVec3(s.lostPoint); }
                b.writeVarInt(s.contacts.size());
                for (var c : s.contacts) {
                    b.writeVarInt(c.entity);
                    b.writeVec3(c.pos);
                    writeMotion(b, c.velocity);
                    b.writeFloat(c.azimuth);
                    b.writeFloat(c.elevation);
                    b.writeVarInt(c.distance);
                    b.writeByte(c.flags);
                    b.writeByte(c.frame);
                    b.writeFloat(c.yaw);
                    b.writeFloat(c.pitch);
                    b.writeFloat(c.roll);
                    b.writeVarLong(c.stores);
                    b.writeVarInt(c.agl);
                    b.writeInt(c.surfaces); b.writeByte(c.gear); b.writeByte(c.brake);
                    b.writeFloat(c.closure); b.writeVarInt(c.damage);
                    if (c.visible()) b.writeUtf(c.pilot, 32);
                }
                b.writeVarInt(s.warnings.size());
                for (var w : s.warnings) {
                    b.writeUUID(w.id);
                    // Encode ADS as the base threat kind plus the identification bit.
                    b.writeEnum(w.type==Source.ADS ? (w.incoming ? Source.SAM : Source.AAA) : w.type);
                    b.writeFloat(w.bearing);
                    b.writeFloat(w.elevation);
                    b.writeVarInt(w.distance);
                    b.writeByte(w.flags());
                }
                b.writeVarInt(s.trails.size());
                for (var t : s.trails) {
                    b.writeVec3(t.pos);
                    writeMotion(b, t.velocity);
                    b.writeByte(t.model);
                    b.writeBoolean(t.own);
                    b.writeVarInt(t.target);
                    b.writeVarInt(t.id);
                    b.writeVarInt(t.life);
                    b.writeEnum(t.phase);
                    // Guidance belongs to this shot. A config reload cannot revoke
                    // a PL-10 link that was granted at release.
                    Guidance g=t.own && MissileCard.limits(t.model).canTransmitGuidance()?t.guidance:null;
                    b.writeByte((t.visible?1:0) | (t.friendly?2:0) |
                        (g==null?0:4 | (g.linked?8:0) | (g.radiating?16:0)));
                    if(g!=null) {
                        writeMotion(b,g.estimate.subtract(t.pos));
                        writeMotion(b,g.drift);
                    }
                }
                b.writeVarInt(s.missiles.size());
                int used=0;
                for (var m:s.missiles) {
                    int index=s.trailIndex(m,used);
                    b.writeByte((m.selected?1:0) | (m.friendly?2:0) | (m.visible?4:0) | (m.opticalOnly?8:0)
                        | (index<0?0:16));
                    if(index>=0) {
                        used|=1<<index;
                        b.writeByte(index);
                    }
                    else { b.writeVec3(m.pos); writeMotion(b,m.motion); b.writeVarInt(m.id); }
                }
            }, b -> {
                int plane = b.readVarInt();
                long tick = b.readVarLong();
                Vec3 origin=b.readVec3(), velocity=readMotion(b);
                int mode = b.readUnsignedByte(), sensors=b.readUnsignedByte(), cursor=b.readVarInt();
                float cursorAz=b.readFloat();
                int range = b.readVarInt(), width = b.readUnsignedByte(), height = b.readUnsignedByte();
                float az = b.readFloat(), el = b.readFloat();
                int sweep = b.readUnsignedByte();
                boolean armed = b.readBoolean();
                int progress = b.readUnsignedByte(), msg = b.readUnsignedByte();
                long armedAt=b.readVarLong();
                long lostAt=b.readBoolean()?b.readVarLong():-1;
                Vec3 lost=lostAt<0?null:b.readVec3();
                List<Blip> hits = new ArrayList<>();
                for (int i = count(b, MAX_CONTACTS+MAX_VISUAL); i > 0; i--) {
                    int id=b.readVarInt();
                    Vec3 pos=b.readVec3(), motion=readMotion(b);
                    float bearing=b.readFloat(), elevation=b.readFloat();
                    int distance=b.readVarInt(), flags=b.readUnsignedByte();
                    hits.add(new Blip(id,pos,motion,bearing,elevation,distance,flags,b.readUnsignedByte(),b.readFloat(),b.readFloat(),
                        b.readFloat(), b.readVarLong(), b.readVarInt(), b.readInt(), b.readByte(), b.readByte(), b.readFloat(), b.readVarInt(),
                        (flags & Blip.VISIBLE)==0 ? "" : b.readUtf(32)));
                }
                List<Warning> warnings = new ArrayList<>();
                for (int i = count(b, MAX_WARNINGS); i > 0; i--) {
                    UUID id=b.readUUID();
                    Source type=b.readEnum(Source.class);
                    float bearing=b.readFloat(), elevation=b.readFloat();
                    int distance=b.readVarInt(), flags=b.readUnsignedByte();
                    if ((flags&4)!=0 && (type==Source.AAA || type==Source.SAM)) type=Source.ADS;
                    warnings.add(new Warning(id,type,bearing,elevation,distance,(flags&1)!=0,(flags&2)!=0,Warning.identify(flags)));
                }
                List<Trail> trails = new ArrayList<>();
                for (int i = count(b, MAX_SHOTS); i > 0; i--) {
                    Vec3 pos=b.readVec3(), motion=readMotion(b);
                    int model=b.readUnsignedByte();
                    boolean own=b.readBoolean();
                    int target=b.readVarInt(), id=b.readVarInt(), age=b.readVarInt();
                    Phase phase=b.readEnum(Phase.class);
                    int flags=b.readUnsignedByte();
                    Guidance g=(flags&4)==0?null:new Guidance(pos.add(readMotion(b)),readMotion(b),(flags&8)!=0,(flags&16)!=0);
                    trails.add(new Trail(pos,motion,model,own,target,id,age,phase,(flags&1)!=0,(flags&2)!=0,g));
                }
                List<MissileEcho> missiles=new ArrayList<>();
                // Two bytes for a reference, at least 38 for a standalone echo.
                int remaining=b.readableBytes();
                int refs=Math.min(trails.size(),remaining/2);
                int used=0;
                for(int i=count(b,refs+(remaining-refs*2)/38);i>0;i--) {
                    int flags=b.readUnsignedByte(),id;
                    Vec3 pos,motion;
                    if((flags&16)!=0) {
                        int index=b.readUnsignedByte();
                        if(index>=trails.size() || (used & (1<<index))!=0)
                            throw new IllegalArgumentException("Invalid Block Thunder trail reference");
                        used|=1<<index;
                        var t=trails.get(index);
                        pos=t.pos; motion=t.velocity; id=-t.id;
                    } else {
                        pos=b.readVec3(); motion=readMotion(b); id=b.readVarInt();
                    }
                    missiles.add(new MissileEcho(pos,motion,id,(flags&1)!=0,(flags&2)!=0,(flags&4)!=0,(flags&8)!=0));
                }
                return new Status(plane, tick, origin, velocity, mode, range, width, height, az, el, sweep, armed, progress, msg, armedAt, lostAt, lost,
                    List.copyOf(hits), List.copyOf(warnings), List.copyOf(trails),sensors,cursor,cursorAz,List.copyOf(missiles));
            });
        @Override public Type<Status> type() { return TYPE; }
    }

    private static int count(RegistryFriendlyByteBuf buf, int max) {
        int size = buf.readVarInt();
        if (size < 0 || size > max) throw new IllegalArgumentException("Invalid Block Thunder list size");
        return size;
    }

    private static void writeMotion(RegistryFriendlyByteBuf buf, Vec3 v) {
        buf.writeFloat((float)v.x);
        buf.writeFloat((float)v.y);
        buf.writeFloat((float)v.z);
    }

    private static Vec3 readMotion(RegistryFriendlyByteBuf buf) {
        return new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat());
    }

    public static final class ClientInbox {
        public static Status latest;
        public static Atmosphere atmosphere;
        public static Scenery parked, moving;
        public static Engines engines;
        public static LiveView view;
        public static final ArrayDeque<Burst> bursts = new ArrayDeque<>();
        public static final ArrayDeque<Feedback> events = new ArrayDeque<>();
        private ClientInbox() {}
    }

    private FlightNetwork() {}
}
