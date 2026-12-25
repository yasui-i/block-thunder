package net.block_thunder.aircraft;

import net.block_thunder.BlockThunder;
import net.block_thunder.combat.Combat;
import net.block_thunder.combat.Countermeasures;
import net.block_thunder.combat.FlightRecord;
import net.block_thunder.combat.Radar;
import net.block_thunder.compat.superbwarfare.SuperbAircraft;
import net.block_thunder.config.FlightConfig;
import net.block_thunder.network.FlightNetwork;
import net.block_thunder.radar.ScanFrame;
import net.block_thunder.world.FlightTerrainAccess;
import net.block_thunder.world.TerrainProfile;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import org.joml.Vector3f;

import java.util.UUID;

import static net.block_thunder.network.FlightNetwork.*;

public class Aircraft extends Entity {
    public static final float SCALE=1.25f;
    public static final double SENSOR_Y=1.35*SCALE;
    private static final EntityDataAccessor<Long> RACKS=SynchedEntityData.defineId(Aircraft.class,EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Integer> LIMITS=SynchedEntityData.defineId(Aircraft.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<Byte> MODE=SynchedEntityData.defineId(Aircraft.class,EntityDataSerializers.BYTE);
    // Uninstalled units remain available only to a parked aircraft. Editing a
    // preset never resets expenditure, and refilling cannot grow either pool.
    private int spareMissiles, spareDecoys;
    // The Eagle needs 16 loaded bits. Its four CFT rails are always radar,
    // so only the twelve wing type bits 4..15 need storage at 16..27.
    private int typeShift() { return airframe.typeShift(); }
    private int tankShift() { return airframe.separateTanks()?16:8; }
    // Other aircraft use 14 station bits + 14 type bits.
    // The next nibble holds tanks and display flags. Variants use the high word.
    public static final int TYPE_SHIFT=14, OPTION_SHIFT=28;
    private int rackBits() { return entityData.get(RACKS).intValue(); }
    public int planned() { return rackBits()&airframe.stations(); }
    public int heatMask() { return (rackBits()>>>typeShift())&airframe.infraredRails(); }
    public int tanks() { return ((rackBits()>>>OPTION_SHIFT)<<tankShift())&airframe.tankSlots(); }
    public int variants() { return (int)(entityData.get(RACKS)>>>32); }
    public int pl10Mask() { return airframe==Airframe.J15T?variants():0; }
    private void tanks(int bits) {
        if (airframe.tankSlots()==0) return;
        int allowed=AirframeDamage.allowed(airframe,damageMask());
        int mounted=bits&airframe.availableTanks(allowed,planned());
        entityData.set(RACKS,(entityData.get(RACKS)&~(7L<<OPTION_SHIFT)) | (long)(mounted>>>tankShift())<<OPTION_SHIFT);
    }
    public boolean shortRange(int i) { return (heatMask() & (1<<i))!=0; }
    private int storeType(int i) {
        return switch(Airframe.variantAt(variants(),i)) {
            case 1 -> shortRange(i)?2:3;
            case 2 -> 4;
            default -> shortRange(i)?1:0;
        };
    }
    public String storeName(int i) {
        if(i<0 || i>=airframe.stores.length) return "—";
        return airframe.weapon(shortRange(i),Airframe.variantAt(variants(),i));
    }
    public int missileModel(int i) {
        return airframe.missileModel(shortRange(i),Airframe.variantAt(variants(),i));
    }
    public long displayStores() {
        int loaded=stores();
        int options=tanks()>>>tankShift();
        // Bit 31 belongs to the Eagle display only. Firing the last side
        // missile must not re-fit conformal tanks in flight.
        if(airframe==Airframe.F15EX && (planned()&15)==0) options|=8;
        // EF bits 26/27 hide only deliberately uninstalled outer launchers.
        // Keep the hardware in place when the pilot fires the last missile.
        int bare=airframe==Airframe.TYPHOON ? (~planned()&0x300)<<18 : 0;
        return bare | loaded | (long)(variants()&Airframe.variantMask(loaded))<<32
            | ((heatMask()^airframe.defaultInfrared())&loaded)<<typeShift() | (long)options<<OPTION_SHIFT;
    }
    public int flareLimit() { return entityData.get(LIMITS)&65535; }
    public int chaffLimit() { return entityData.get(LIMITS)>>>16; }
    private void plan(int stations,int heat,int hot,int foil,int variant) {
        entityData.set(RACKS,stations | (heat&stations)<<typeShift() | (long)(variant&Airframe.variantMask(stations))<<32);
        entityData.set(LIMITS,hot | foil<<16);
    }
    public boolean configure(Configure packet) {
        int racks=packet.stations(), heat=packet.infrared(), hot=packet.flares(), foil=packet.chaff();
        int allowed=AirframeDamage.allowed(airframe,damageMask());
        if((packet.tanks()&~airframe.availableTanks(allowed,racks))!=0)return false;
        if(level().isClientSide || !isAlive() || packet.id()!=getId() || !parked() || !onGround()
            || getDeltaMovement().lengthSqr()>.0025 || (racks&~allowed)!=0 || !airframe.validWeapons(racks,heat,packet.variants())
            || hot<0 || foil<0 || hot>airframe.countermeasureCapacity() || foil>airframe.countermeasureCapacity()-hot) return false;
        int stock=Integer.bitCount(stores())+spareMissiles;
        int loaded=stores()&racks;
        int available=stock-Integer.bitCount(loaded);
        for(int empty=racks&~loaded;empty!=0 && available>0;empty&=empty-1) {
            loaded|=Integer.lowestOneBit(empty);
            available--;
        }
        spareMissiles=available;
        int units=spareDecoys+flares()+chaff();
        int foilLoaded=Math.min(foil,chaff());
        int hotLoaded=Math.min(hot,units-foilLoaded);
        foilLoaded=Math.min(foil,units-hotLoaded);
        spareDecoys=units-hotLoaded-foilLoaded;
        plan(racks,heat,hot,foil,packet.variants());
        tanks(packet.tanks());
        entityData.set(STORES,loaded);
        supply(hotLoaded,foilLoaded);
        entityData.set(SELECTED_STORE,(byte)0);
        return true;
    }
    public boolean maneuver() { return (entityData.get(MODE)&1)!=0; }
    public boolean braking() { return (entityData.get(MODE)&2)!=0; }
    private boolean unloading;
    public void toggleManeuver() {
        entityData.set(MODE,(byte)(entityData.get(MODE)^1));
        unloading=!maneuver();
        notifyPilot(maneuver()?Cue.MANEUVER_ON:Cue.MANEUVER_OFF);
    }
    private static final EntityDataAccessor<Integer> DISPENSER=SynchedEntityData.defineId(Aircraft.class,EntityDataSerializers.INT);
    public final Countermeasures countermeasures=new Countermeasures();
    public int flares() { return entityData.get(DISPENSER)&65535; }
    public int chaff() { return entityData.get(DISPENSER)>>>16; }
    public void supply(int flare,int foil) {
        entityData.set(DISPENSER,Mth.clamp(flare,0,flareLimit()) | Mth.clamp(foil,0,chaffLimit())<<16);
    }
    private static final EntityDataAccessor<Integer> ROUNDS = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> STORES = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Byte> SELECTED_STORE = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.BYTE);
    // Vanilla movement packets round yaw and pitch to 1/256 turn. Send all
    // three axes in one snapshot so a slow turn never waits on a byte boundary.
    private static final EntityDataAccessor<Vector3f> ORIENTATION = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.VECTOR3);
    private static final float UNINITIALIZED_BANK = 360f;
    private static final EntityDataAccessor<Float> THROTTLE = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.FLOAT);
    // Signed progress keeps the original clip when reversing part-way through.
    // Zero is extended. Both +62 and -62 are the same closed position.
    public static final int GEAR_STEPS=62;
    private static final EntityDataAccessor<Byte> GEAR_PHASE = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.BYTE);
    private boolean retract, gearInitialized, airbrakeOpen, flapsOut, flapsInitialized;
    private float priorCloud, cloud, priorBurner, burner;
    // A client-side actuator driven by the already replicated lever. The first
    // samples light the core, then the petals open and the long jet develops.
    public static float burnerTarget(int percent) {
        return percent<=100?0:.36f+.064f*Math.min(10,percent-100);
    }
    public float burner(float partial) { return Mth.lerp(partial,priorBurner,burner); }
    private int priorGear, renderedGear;
    private float priorSpeed, renderedSpeed;
    private static final EntityDataAccessor<Boolean> GROUND = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Float> SPEED = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> SURFACES = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Byte> AIRBRAKE = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.BYTE);
    private byte priorBrake, renderedBrake;
    public static final int BRAKE_STEPS=40;
    private static final EntityDataAccessor<Byte> SONIC_CLOUD = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.BYTE);
    private final SonicCloud sonicCloud=new SonicCloud();
    private static final EntityDataAccessor<Byte> LOAD = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.BYTE);
    private final float[] controls = new float[4];
    private final float[] previousControls = new float[4];

    private static final EntityDataAccessor<Integer> SURFACE = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.INT);
    private final FlightModel flight = new FlightModel();
    private TrainingPilot training;
    private boolean loggingOut;
    public void beginLogout() { loggingOut=true; }
    public boolean pilotLoggingOut() { return loggingOut; }
    private long nextTraining;
    public boolean trainingReady(long now) { return now>=nextTraining; }
    public void delayTraining(long now) { nextTraining=now+10; }
    public boolean isTrainingTarget() { return training!=null || (entityData.get(MODE)&4)!=0; }
    public boolean trainedBy(UUID id) { return training!=null && training.owner().equals(id); }
    @Override public boolean saveAsPassenger(CompoundTag tag) {
        return !wrecked() && super.saveAsPassenger(tag);
    }
    @Override public boolean shouldBeSaved() { return training==null && !wrecked() && super.shouldBeSaved(); }

    void startTraining(TrainingPilot controller) {
        training=controller;
        entityData.set(MODE,(byte)4);
        plan(0,0,0,0,0);
        supply(0,0);
        entityData.set(ROUNDS,0);
        entityData.set(STORES,0);
        entityData.set(GROUND,false);
        entityData.set(THROTTLE,.48f);
        entityData.set(SPEED,(float)getDeltaMovement().length());
        entityData.set(ORIENTATION,new Vector3f(getYRot(),getXRot(),0));
        advanceGear();
        radar.start();
    }
    private final TerrainProfile terrain = new TerrainProfile();
    // A pilot preference, never saved as part of the airframe.
    private int highCutoff = FlightConfig.DEFAULT_PAUSE_KMH;
    private int lastGround = TerrainProfile.UNKNOWN;
    private int belowLimitTicks;

    private static final int STREAM_CEILING_AGL=1500;

    static float streamLimit(double agl,int highKmh) {
        // Compare the sensor reading before rounding for the HUD. Zero also
        // blocks a stationary pilot, regardless of the client's speed setting.
        if(agl>STREAM_CEILING_AGL)return 0;
        return Mth.lerp(Mth.clamp((float)(agl/1000),0,1), (float)FlightConfig.MAX_PAUSE_KMH, (float)highKmh)/72f;
    }

    private float streamLimitAt(Vec3 pos) {
        double altitude=pos.y+SENSOR_Y;
        if(altitude>level().getMaxBuildHeight()+STREAM_CEILING_AGL)return 0;
        // Check the destination column before movement, including a drop in
        // terrain under level flight. surface() never requests a chunk.
        if(altitude>level().getMinBuildHeight()+STREAM_CEILING_AGL) {
            int ground=terrain.surface((ServerLevel)level(),Mth.floor(pos.x),Mth.floor(pos.z));
            // A previous ridge cannot prove the new column is below the limit.
            // Wait for its saved heightmap or a descent below the possible ceiling.
            return ground==TerrainProfile.UNKNOWN ? 0 : streamLimit(altitude-ground,highCutoff);
        }
        if(onGround())return streamLimit(0,highCutoff);
        int ground=lastGround==TerrainProfile.UNKNOWN ? level().getMaxBuildHeight() : lastGround;
        return streamLimit(altitude-ground,highCutoff);
    }

    public boolean streamingPaused() { return (entityData.get(MODE)&16)!=0; }

    // Set the shared bit before move() can request a destination chunk. Only the
    // final position of a server flight tick can count towards resuming.
    private void pauseStreaming() {
        belowLimitTicks=0;
        if(!streamingPaused())entityData.set(MODE,(byte)(entityData.get(MODE)|16));
    }

    private boolean keepStreamingPaused() {
        float margin=streamLimitAt(position())-speed();
        if(margin<=0) {
            belowLimitTicks=0;
            return true;
        }
        if(!streamingPaused() || onGround())return false;
        // A brief ridge or a single slow tick must not repopulate the whole view.
        // Stay responsive on real descents, even with a low user cutoff.
        return ++belowLimitTicks < (margin>=20/72f ? 3 : 8);
    }

    public void setStreamLimit(int kmh) {
        if (kmh>=FlightConfig.MIN_PAUSE_KMH && kmh<=FlightConfig.MAX_PAUSE_KMH)
            highCutoff=kmh;
    }
    private final Airframe airframe;
    public final Radar radar;
    private static final EntityDataAccessor<Integer> DAMAGE = SynchedEntityData.defineId(Aircraft.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Byte> IMPAIRED=SynchedEntityData.defineId(Aircraft.class,EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Float> VISION=SynchedEntityData.defineId(Aircraft.class,EntityDataSerializers.FLOAT);
    private final PilotLoad pilotLoad=new PilotLoad();
    private float priorVision, currentVision;
    public int damageMask() { return entityData.get(DAMAGE); }
    public final FlightRecord record=new FlightRecord();
    private FlightRecord.Result severeResult;
    private UUID severeShooter;
    private int wreckTicks, abandonTicks;
    private Vec3 wreckVelocity=Vec3.ZERO;
    private AbandonedFlight falling;
    public boolean abandoned() { return falling!=null || (entityData.get(MODE)&32)!=0; }
    private long lastAbandonInput=-1;
    public boolean wrecked() { return AirframeDamage.fatal(damageMask()); }
    public int abandonDuration() { return wrecked() || severe() ? 20 : 60; }

    // The auxiliary input is sent once per client tick. Repeated packets cannot
    // shorten the hold and an old press alone cannot complete an abandonment.
    public void abandonInput(boolean held) {
        long now=level().getGameTime();
        if(!held || now-lastAbandonInput>4)abandonTicks=0;
        lastAbandonInput=held?now:-1;
    }
    private boolean tickAbandon(ServerPlayer pilot,long now) {
        if(pilot==null || !pilot.isAlive() || pilot.hasDisconnected() || lastAbandonInput<0 || now-lastAbandonInput>4) {
            abandonInput(false);
            return false;
        }
        if(++abandonTicks<abandonDuration() || now-lastAbandonInput>1)return false;
        // A lethal hit has already been scored. Only an unscored airframe can
        // transfer a pending severe hit to its attacker on abandonment.
        ServerLevel server=(ServerLevel)level();
        boolean fatal=wrecked();
        Vec3 before=position();
        if(fatal && !grounded()) {
            // The fatal camera uses a stationary seat. Continue the moving wreck.
            Vec3 point=AbandonedFlight.position(before,wreckVelocity,wreckTicks);
            int y=terrain.surface(server,Mth.floor(point.x),Mth.floor(point.z));
            if(y==TerrainProfile.UNKNOWN)y=lastGround;
            if(y!=TerrainProfile.UNKNOWN && point.y<=y) {
                point=new Vec3(point.x,y,point.z);
                entityData.set(GROUND,true);
            }
            setDeltaMovement(point.subtract(AbandonedFlight.position(before,wreckVelocity,Math.max(0,wreckTicks-1))));
            entityData.set(SURFACE,y);
            setPos(point);
        }
        int seed=Combat.eject(server,this,pilot);
        if(!fatal && severeShooter!=null)Combat.feedback(server,severeShooter,Cue.DESTROYED,true);
        severeShooter=null;
        severeResult=null;
        leaveUncontrolled(server,seed,AirframeDamage.BREAK);
        return true;
    }
    // Scoring is complete. Keep the airframe out of combat until the terrain contact.
    private void leaveUncontrolled(ServerLevel server,int seed,int cause) {
        Combat.retire(server,this);
        falling=new AbandonedFlight(this,terrain,lastGround,seed);
        entityData.set(MODE,(byte)32);
        entityData.set(DAMAGE,damageMask()|cause);
        entityData.set(THROTTLE,0f);
        entityData.set(SONIC_CLOUD,(byte)0);
        setInvisible(true);
    }
    @Override public boolean isAlive() { return super.isAlive() && !wrecked(); }
    public boolean severe() { return AirframeDamage.severe(airframe,damageMask()); }
    public float enginePower() { return AirframeDamage.power(airframe,damageMask()); }
    private long lastInputTick = Long.MIN_VALUE;
    private int flightButtons;
    private boolean cannonTap;
    private int climbAssist, nextHitSound, nextContactSound;
    private boolean waterContact;
    private double runwayY;
    private int rotationGuard;
    private float aimYaw;
    private float aimPitch;
    private Vec3 sight;
    private int interpolation;
    private Vec3 lerpPosition = Vec3.ZERO;
    private float lerpYaw;
    private float lerpPitch;
    private float previousBank;
    private double wheelDistance,previousDistance;
    public double wheelDistance(float partial) { return Mth.lerp(partial,previousDistance,wheelDistance); }

    public static Aircraft create(EntityType<?> type, Level level, Airframe frame) {
        return SuperbAircraft.spawn(type,level,frame);
    }

    protected Aircraft(EntityType<?> type, Level level, Airframe airframe) {
        super(type, level);
        this.airframe = airframe;
        radar = new Radar(airframe);
        plan(airframe.stations(),airframe.defaultInfrared(),airframe.defaultFlares(),
            airframe.countermeasureCapacity()-airframe.defaultFlares(),0);
        supply(flareLimit(),chaffLimit());
        entityData.set(STORES,airframe.stations());
        if (hasCannon()) entityData.set(ROUNDS, airframe.cannonCapacity());
        setNoGravity(true);
        blocksBuilding = true;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DAMAGE,0);
        builder.define(IMPAIRED,(byte)0);
        builder.define(VISION,0f);
        builder.define(RACKS,0L);
        builder.define(LIMITS,0);
        builder.define(MODE,(byte)0);
        builder.define(DISPENSER,0);
        builder.define(ROUNDS, 0);
        builder.define(STORES, 0);
        builder.define(SELECTED_STORE,(byte)0);
        builder.define(ORIENTATION, new Vector3f(0,0,UNINITIALIZED_BANK));
        builder.define(THROTTLE, 0f);
        builder.define(GEAR_PHASE, (byte)0);
        builder.define(GROUND, true);
        builder.define(SPEED, 0f);
        builder.define(SURFACES, 0);
        builder.define(AIRBRAKE, (byte)0);
        builder.define(SONIC_CLOUD, (byte)0);
        builder.define(LOAD, (byte)10);
        builder.define(SURFACE, TerrainProfile.UNKNOWN);
    }

    @Override public void onAddedToLevel() {
        if(!isAddedToLevel())((FlightTerrainAccess)level()).block_thunder$aircraftAdded(1);
        super.onAddedToLevel();
    }
    @Override public void onRemovedFromLevel() {
        if(isAddedToLevel())((FlightTerrainAccess)level()).block_thunder$aircraftAdded(-1);
        super.onRemovedFromLevel();
    }

    // Keep a stable tracking status across section changes. ServerLevel still
    // requires a normal simulation ticket for unoccupied, non-training aircraft.
    @Override public boolean isAlwaysTicking() { return true; }

    public static boolean coasting(Entity entity) {
        Aircraft plane = entity instanceof Aircraft a ? a
            : entity instanceof ServerPlayer && entity.getVehicle() instanceof Aircraft a ? a : null;
        return plane != null && !plane.level().isClientSide && (plane.training!=null || plane.falling!=null || entity==plane && plane.wrecked() ||
            plane.getFirstPassenger() instanceof ServerPlayer && plane.streamingPaused());
    }

    // setPosRaw also runs for teleports outside the normal flight tick.
    public boolean aboveStreamingCeiling() {
        return !level().isClientSide && getFirstPassenger() instanceof ServerPlayer
            && getY()+SENSOR_Y>level().getMinBuildHeight()+STREAM_CEILING_AGL
            && streamLimitAt(position())==0;
    }

    @Override
    protected void positionRider(Entity rider, Entity.MoveFunction move) {
        super.positionRider(rider,move);
        if (rider instanceof ServerPlayer player && player.isAddedToLevel()) {
            if (coasting(player) != (player.getChunkTrackingView()==net.minecraft.server.level.ChunkTrackingView.EMPTY)) {
                player.serverLevel().getChunkSource().move(player);
            }
        }
    }

    @Override
    protected void addPassenger(Entity rider) {
        super.addPassenger(rider);
        if (rider instanceof ServerPlayer) {
            loggingOut=false;
            if(getDeltaMovement().length()>=streamLimitAt(position()))pauseStreaming();
            aimYaw = getYRot();
            aimPitch = getXRot();
            sight = null;
            record.reset(level().getGameTime());
            resetPilot();
            radar.start();
        }
    }

    @Override
    protected void removePassenger(Entity rider) {
        super.removePassenger(rider);
        if (rider instanceof ServerPlayer) {
            setStreamLimit(FlightConfig.DEFAULT_PAUSE_KMH);
            belowLimitTicks=0;
            radar.reset();
            resetPilot();
        }
        entityData.set(MODE,(byte)0);
        unloading=false;
        countermeasures.resetInput();
        flightButtons = 0;
        cannonTap = false;
        lastInputTick = Long.MIN_VALUE;
        abandonInput(false);
        if (rider instanceof ServerPlayer player && player.isAddedToLevel() && !player.isRemoved()
                && !loggingOut && !player.hasDisconnected()) {
            player.serverLevel().getChunkSource().move(player);
        }
        loggingOut=false;
    }

    @Override
    public void tick() {
        if(falling!=null) {
            falling.tick(this,(ServerLevel)level());
            return;
        }
        if(training!=null && !training.control(this)) {
            discard();
            return;
        }
        boolean piloted=getFirstPassenger() instanceof ServerPlayer;
        if(piloted && (float)getDeltaMovement().length()>=streamLimitAt(position()))pauseStreaming();
        if (piloted || coasting(this)) {
            var access = (FlightTerrainAccess)level();
            Aircraft previous = access.block_thunder$swapReader(this);
            try { fly(); }
            finally { access.block_thunder$swapReader(previous); }
        } else fly();
    }

    private static int axis(int buttons, int positive, int negative) {
        return ((buttons & positive) != 0 ? 1 : 0) - ((buttons & negative) != 0 ? 1 : 0);
    }

    private void fly() {
        super.tick();
        if (level().isClientSide) {
            priorVision=currentVision;
            currentVision=entityData.get(VISION);
            priorBurner=burner;
            float targetBurner=burnerTarget(throttlePercent());
            burner=Mth.approach(burner,targetBurner,targetBurner>burner?.028f:.049f);
            if(tickCount<=1)priorBurner=burner=targetBurner;
            priorCloud=cloud;
            float density=entityData.get(SONIC_CLOUD)/100f;
            cloud=Mth.approach(cloud,density,density>cloud?.34f:1f);
            // Packets normally arrive before fly(). Keep two different client
            // samples even when all the new entity data has already been applied.
            priorGear = renderedGear;
            priorBrake = renderedBrake;
            priorSpeed = renderedSpeed;
            renderedGear = gearStep();
            renderedBrake = brakeStep();
            renderedSpeed = speed();
            if(tickCount<=1) {
                priorGear=renderedGear;
                priorBrake=renderedBrake;
                priorSpeed=renderedSpeed;
            }
            previousBank = renderedBank;
            Attitude pose = new Attitude(getYRot(),getXRot(),renderedBank);
            Vector3f axes = entityData.get(ORIENTATION);
            Attitude destination = axes.z == UNINITIALIZED_BANK
                ? new Attitude(lerpTargetYRot(),lerpTargetXRot(),0)
                : new Attitude(axes.x,axes.y,axes.z);
            // Match the ordinary three-tick position lerp even when position
            // packets arrive irregularly. The spawn pose can still use vanilla.
            // A container placement or teleport can reverse the heading in a
            // single packet. Opposite axes cannot converge by a 1/3 linear
            // blend and can leave the rendered roll permanently inverted.
            boolean resetPose=pose.forward().dot(destination.forward())<-.9
                || pose.up().dot(destination.up())<-.9;
            Attitude now = resetPose ? destination : pose.blend(destination,1f/3);
            if(resetPose) {
                yRotO=now.yaw();
                xRotO=now.pitch();
                previousBank=now.bank();
            }
            setYRot(now.yaw());
            setXRot(now.pitch());
            renderedBank = now.bank();
            for (int i = 0; i < controls.length; i++) {
                float target = (byte)(entityData.get(SURFACES) >>> (8 * i)) / 100f;
                previousControls[i] = controls[i];
                controls[i] = Mth.approach(controls[i], target, i == 3 ? .06f : .18f);
            }
            previousDistance=wheelDistance;
            if (interpolation > 0) {
                Vec3 step=interpolatedPosition(interpolation--).subtract(position());
                if(grounded() && gearStep()==0 && step.horizontalDistance()<35)
                    wheelDistance+=step.dot(Attitude.direction(getYRot(),0));
                setPos(position().add(step));
            }
            return;
        }
        var pilot = getFirstPassenger() instanceof ServerPlayer player ? player : null;
        long now = level().getGameTime();
        if((lastAbandonInput>=0 || abandonTicks>0) && tickAbandon(pilot,now))return;
        if(wrecked()) {
            if(pilot==null || ++wreckTicks>=VIEW_CUT)discard();
            return;
        }
        boolean controlled=pilot!=null || training!=null;
        boolean hasInput = controlled && lastInputTick != Long.MIN_VALUE && now - lastInputTick <= 12;
        int buttons = hasInput ? flightButtons : 0;
        float throttle = flight.power(throttle(),buttons,controlled,onGround() && airframe.usesSpool());
        entityData.set(THROTTLE, throttle);
        int damage=damageMask();
        throttle*=enginePower();
        boolean noRoll=(damage&AirframeDamage.AILERONS)!=0;
        boolean noYaw=(damage&AirframeDamage.RUDDER)!=0;
        int wings=damage&(AirframeDamage.LEFT|AirframeDamage.RIGHT);
        int stabilizers=Integer.bitCount(damage&(AirframeDamage.STAB_L|AirframeDamage.STAB_R));
        double pitchAuthority=(damage&AirframeDamage.ELEVATOR)!=0?0:1-stabilizers*.5;
        boolean grounded = onGround();
        boolean wheelBrake = grounded && (buttons & (BRAKE | THROTTLE_DOWN)) != 0;
        int mode=(maneuver()?1:0)|(wheelBrake?2:0)|(training!=null?4:0);
        Vec3 velocity = getDeltaMovement();
        double speed = velocity.length(), altitude = getY()+SENSOR_Y;
        float response=grounded ? 1 : pilotLoad.authority();
        int elevator = axis(buttons, PITCH_UP, PITCH_DOWN);
        int rudder = axis(buttons, YAW_RIGHT, YAW_LEFT);
        int aileron = axis(buttons, BANK_RIGHT, BANK_LEFT);
        boolean manual = (buttons & AXES) != 0;
        float targetYaw = hasInput ? aimYaw : getYRot();
        float targetPitch = hasInput ? aimPitch : (pilot == null && !grounded ? 18 : getXRot());
        float stickPitch=targetPitch;
        if (grounded) climbAssist = pilot != null && !wheelBrake && elevator>=0 && throttle > .4f
            && speed >= airframe.takeoffSpeed * .92 ? 36 : 0;
        else if (pilot == null || throttle < .35f || targetPitch > 5 || elevator < 0) climbAssist = 0;
        else if (climbAssist > 0) climbAssist--;
        if (grounded) {
            runwayY=getY();
            rotationGuard=climbAssist>0 ? 60 : 0;
        } else if (rotationGuard>0) {
            if (getY()-runwayY>5 || getY()<runwayY-.25 || pilot==null) rotationGuard=0;
            else rotationGuard--;
        }
        // J-16 rotates gently while accelerating through minimum flying speed.
        boolean rotation = airframe.usesSpool() && climbAssist>0;
        if (climbAssist > 0) targetPitch = Math.min(targetPitch, rotation ? -3f : -8f);
        else if (grounded) targetPitch = 0;

        float yawError = Mth.wrapDegrees(targetYaw - getYRot());
        float pitchError = getXRot() - targetPitch;
        double lift = grounded ? 0 : Mth.clamp((speed / airframe.takeoffSpeed - .72) / .68, 0, 1);
        double stall=FlightModel.stallAmount(airframe,indicatedSpeed(speed,altitude),grounded,climbAssist>0);
        lift*=1-.82*stall;
        Attitude level = new Attitude(getYRot(),getXRot(),0);
        Vec3 aim = Attitude.direction(targetYaw,targetPitch);
        double offsetX = aim.dot(level.right()), offsetY = aim.dot(level.vertical());
        double tangent = Math.hypot(offsetX,offsetY);
        double angle = Math.toDegrees(Math.atan2(tangent,aim.dot(level.forward())));
        double across = tangent<1e-7 ? 0 : angle*offsetX/tangent;
        double above = tangent<1e-7 ? angle : angle*offsetY/tangent;
        double degree = Math.toDegrees(FlightModel.GRAVITY / Math.max(1,speed));
        double gravity = level.vertical().y;
        float desiredBank = grounded ? 0 : manual ? (elevator!=0 ? bank() : 0)
            : flight.steerBank(bank(),across,above,gravity,degree,lift);
        float rollError = aileron != 0 ? aileron*22 : Mth.wrapDegrees(desiredBank - bank());
        float roll = flight.bank(bank(), desiredBank, lift, airframe.twinEngine(), grounded ? 0 : aileron,response);
        rollError*=response;
        if (!grounded && damage!=0) {
            int bias=wings==AirframeDamage.LEFT?-1:wings==AirframeDamage.RIGHT?1:0;
            float authority=noRoll?0:wings!=0?.3f:1;
            roll=Mth.wrapDegrees(bank()+authority*Mth.wrapDegrees(roll-bank())+(float)(bias*lift*3.6));
            rollError*=authority;
            if(wings!=0) lift*=bias==0?.13:.51;
        }
        double lateral = Math.sin(roll * Mth.DEG_TO_RAD), vertical = Math.cos(roll * Mth.DEG_TO_RAD);
        double limit = flight.availableG(airframe,speed,altitude,seatLoad());
        Attitude next, directPath=null;
        float pull, slip;
        if (grounded) {
            unloading=false;
            flight.resetPull();
            double rolling = velocity.horizontalDistance();
            double wheel=flight.steerWheel(rudder!=0?rudder:yawError/24,rolling);
            double yawDemand=FlightModel.taxiYaw(airframe,rolling,wheel);
            next = new Attitude(Mth.wrapDegrees(getYRot()+(float)yawDemand),
                getXRot()+Mth.clamp(-pitchError,-2,2),roll);
            pull = pitchError/8;
            slip=(float)(wheel/Math.toRadians(32));
        } else {
            // Resolve stick forces in the aircraft's own axes. In a 90 degree
            // bank pulling back changes heading, while gravity still acts down.
            double normal, side;
            if (manual) {
                normal = elevator == 0 ? Math.max(0,vertical)*gravity : elevator > 0 ? limit : -Math.min(4,limit);
                side = rudder*Math.min(2.4,limit);
            } else {
                double horizontal = across*.105/degree;
                double climb = gravity + above*FlightModel.pitchGain(above)/degree;
                // Keep the requested vector's direction when limited by G. As
                // the jet rolls over, unload instead of pushing away at -4 G.
                double gain = limit/Math.max(limit,Math.hypot(horizontal,climb));
                double push = Math.min(4,limit)*Mth.clamp((23-angle)/12,0,1);
                normal = Mth.clamp((climb*vertical + horizontal*lateral)*gain,-push,limit);
                double trim = Mth.clamp((18-angle)/10,0,1);
                side = Mth.clamp(horizontal*vertical - climb*lateral,-2.1,2.1)*trim;
            }
            // Attenuate the requested manoeuvre after limiting it, so a long
            // mouse drag cannot bypass the reduction. Preserve neutral trim.
            normal = Mth.lerp(response,Math.max(0,vertical)*gravity,normal);
            side *= response;
            normal = flight.pull(normal,limit,airframe)*pitchAuthority;
            if(noYaw) side=0;
            double scale = lift*limit/Math.max(limit, Math.hypot(normal,side));
            double radians = Math.toRadians(degree);
            next = new Attitude(getYRot(),getXRot(),roll).advance(
                (normal*lateral + side*vertical)*scale*radians,
                ((normal*vertical - side*lateral)*scale-gravity)*radians);
            if (stall>0 && next.pitch()<55) next=next.advance(0,-Math.toRadians(1.5)*stall);
            pull = (float)((normal - vertical*gravity)/Math.max(1,limit-1));
            slip = (float)(side/2.4);
            if((maneuver() || unloading) && stall<.8 && speed>2.5) {
                directPath=FlightModel.path(new Attitude(getYRot(),getXRot(),roll),velocity.scale(1/speed),
                    normal*scale,side*scale,speed);
                next=FlightModel.direct(airframe,next,directPath,speed,throttle,unloading?0:pull,unloading?0:slip,response);
                if(unloading && next.forward().dot(directPath.forward())>.99999)unloading=false;
            }
        }
        if(!grounded && speed>.25 && stall<.8 && directPath==null) {
            Vec3 track=velocity.scale(1/speed);
            double alpha=Attitude.separation(track,next.forward());
            if(alpha>Math.toRadians(24)){
                Attitude path=Attitude.of(track,Attitude.transport(next.forward(),track,next.up()),next.yaw());
                next=next.blend(path,(float)Math.min(.16,(alpha-Math.toRadians(24))/alpha));
            }
        }
        // Apply after both mouse and direct control, before movement and sync.
        // Height over the departure surface progressively releases the stop.
        if ((grounded || rotationGuard>0) && next.pitch()<0) {
            float safe=FlightModel.rotationLimit(airframe,getY()-runwayY,next.bank());
            if (next.pitch()<-safe) next=new Attitude(next.yaw(),-safe,next.bank());
        }
        setYRot(next.yaw());
        setXRot(next.pitch());
        entityData.set(ORIENTATION,new Vector3f(next.yaw(),next.pitch(),next.bank()));
        float flap = (float)Mth.clamp(1.8 - speed / airframe.takeoffSpeed, 0, 1);
        entityData.set(AIRBRAKE,(byte)Mth.clamp(brakeStep()+(airbrakeOpen?1:-1),0,BRAKE_STEPS));
        // Report the existing automatic flap schedule only at its end stops.
        // A spawn, or small speed changes within the transition, are silent.
        if (!flapsInitialized) {
            flapsInitialized=true;
            flapsOut=flap>0;
        }
        else if (flapsOut ? flap == 0 : flap == 1) {
            flapsOut = !flapsOut;
            notifyPilot(flapsOut ? Cue.FLAPS_TAKEOFF : Cue.FLAPS_UP);
        }
        // The pilot can move the surfaces before dynamic pressure will turn
        // the airframe. Blend in the automatic rotation command on the roll.
        float surfaceRoll=rollError/22f;
        if(grounded && hasInput) {
            float rotationPull=wheelBrake || throttle<=.4f ? 0 :
                (float)Mth.smoothstep(Mth.clamp((speed/airframe.takeoffSpeed-.70)/.27,0,1));
            pull=elevator!=0?elevator:Mth.lerp(rotationPull,Mth.clamp(-stickPitch/15f,-1,1),1);
            if(aileron==0)surfaceRoll=Mth.clamp(yawError/36f,-1,1);
            if(noRoll)surfaceRoll=0;
            pull*=pitchAuthority;
            if(airframe.tandem() || airframe==Airframe.J15T)flap-=1.8f*Math.max(0,pull);
        }
        entityData.set(SURFACES, pack(pull) | pack(surfaceRoll) << 8 | pack(slip) << 16 | pack(flap) << 24);

        Vec3 forward = next.forward();
        Vec3 nextVelocity;
        if (grounded && (climbAssist == 0 || speed < airframe.takeoffSpeed || forward.y < (rotation?.035:.08))) {
            Vec3 heading = Vec3.directionFromRotation(0, getYRot());
            double rolling=velocity.horizontalDistance();
            double rollingSpeed = Math.max(0,rolling+flight.taxi(airframe,throttle,rolling)
                -(wheelBrake?.0082:0)-FlightModel.brakeDrag(rolling,altitude,brakeFraction(brakeStep())));
            Vec3 track=rolling<.01 ? heading : velocity.multiply(1,0,1).scale(1/rolling);
            double grip=.72*FlightModel.GRAVITY/Math.max(.01,rolling);
            Vec3 change=heading.subtract(track);
            if(change.length()>grip)heading=track.add(change.normalize().scale(grip)).normalize();
            nextVelocity = heading.scale(rollingSpeed).add(0,-.06,0);
        } else {
            double acceleration = flight.thrust(airframe,speed,altitude,throttle,seatLoad());
            if(wings!=0) acceleration-=.028;
            double alignment=speed>.25?Mth.clamp(forward.dot(velocity)/speed,-1,1):1;
            double induced=Math.min(.115,(1-alignment)*.16);
            double desiredSpeed = Mth.clamp(speed + acceleration - FlightModel.GRAVITY*(speed>.25?velocity.y/speed:forward.y)
                - induced - FlightModel.brakeDrag(speed,altitude,brakeFraction(brakeStep())),0,FlightModel.topSpeed(airframe,altitude));
            double sink = .24 * Math.pow(Math.max(0, 1 - speed / airframe.takeoffSpeed), 1.3);
            Vec3 desired = (directPath==null?forward:directPath.forward()).scale(desiredSpeed).add(0, -sink, 0);
            // At very low airspeed the flight path falls before the nose aligns.
            if (stall>0) desired=desired.lerp(velocity.add(0,-FlightModel.GRAVITY,0),.84*stall);
            Vec3 correction = desired.subtract(velocity);
            double accelerationLimit = Math.hypot((limit+1)*FlightModel.GRAVITY,desiredSpeed-speed);
            nextVelocity = correction.length() > accelerationLimit
                ? velocity.add(correction.normalize().scale(accelerationLimit)) : desired;
            if(alignment<.995 && speed>airframe.takeoffSpeed && nextVelocity.lengthSqr()>1e-5)
                nextVelocity=nextVelocity.normalize().scale(desiredSpeed);
            if (grounded && speed >= airframe.takeoffSpeed)
                nextVelocity = new Vec3(nextVelocity.x, Math.max(.085, nextVelocity.y), nextVelocity.z);
        }
        var server = (ServerLevel)level();
        Vec3 before = position();
        float nextSpeed=(float)nextVelocity.length();
        if(pilot!=null && nextSpeed>=streamLimitAt(before.add(nextVelocity)))pauseStreaming();
        if (training!=null && before.y+nextVelocity.y<server.getMaxBuildHeight()
                || pilot != null && streamingPaused()) {
            entityData.set(SPEED,nextSpeed);
            terrain.ahead(server,before,nextVelocity);
            if (terrain.crosses(server,before,nextVelocity)) {
                hurt(damageSources().flyIntoWall(),100);
                return;
            }
        }
        move(MoverType.SELF, nextVelocity);
        Vec3 actual = position().subtract(before);
        // Project the change in velocity onto the seat axis. Straight acceleration is not a pull-up.
        double load = 1;
        if (!grounded && !onGround() && !horizontalCollision && speed > airframe.takeoffSpeed) {
            Vec3 up = ScanFrame.aircraft(this,true).up();
            load = up.y + nextVelocity.subtract(velocity).dot(up) * (400 / 9.81);
        }
        entityData.set(LOAD, (byte)Math.round(Mth.clamp(load, -4, limit) * 10));
        if(pilot==null || grounded || onGround()) resetPilot();
        else {
            pilotLoad.tick(seatLoad());
            entityData.set(IMPAIRED,(byte)pilotLoad.remaining());
            entityData.set(VISION,pilotLoad.strain());
        }
        setDeltaMovement(onGround() ? new Vec3(actual.x, 0, actual.z) : actual);
        entityData.set(SPEED, (float)actual.length());
        entityData.set(GROUND, onGround());
        entityData.set(SONIC_CLOUD,(byte)Math.round(100*sonicCloud.tick(mach(),onGround())));
        int landingGear=gearStep();
        advanceGear();
        if(!grounded() && !retract && Math.abs(gearStep())<=12) mode|=8;
        int surface=terrain.surface(server,getBlockX(),getBlockZ());
        entityData.set(SURFACE,surface);
        if(surface!=TerrainProfile.UNKNOWN)lastGround=surface;
        entityData.set(MODE,(byte)(mode | (pilot!=null && keepStreamingPaused()?16:0)));
        if (horizontalCollision && speed>1.7 && actual.horizontalDistance()<nextVelocity.horizontalDistance()*.82
                || onGround() && !grounded && FlightModel.crashLanding(-nextVelocity.y,roll,next.pitch(),landingGear,wings,speed)) {
            hurt(damageSources().flyIntoWall(), 24f);
        } else if(isAlive()) {
            boolean water=isInWater();
            // Use the pre-compression sink and gear pose, before automatic extension.
            if((water && !waterContact || !water && onGround() && !grounded)
                    && tickCount>2 && tickCount>=nextContactSound && (speed>.22 || nextVelocity.y<-.16)) {
                int contact=water?Burst.WATER:Math.abs(landingGear)>=6?Burst.BELLY:0;
                var packet=new Burst(Effect.TOUCHDOWN,getId(),position(),nextVelocity,now,0,null,contact);
                for(var viewer:server.players())if(viewer==pilot || viewer.distanceToSqr(position())<320*320)
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(viewer,packet);
                nextContactSound=tickCount+9;
            }
            waterContact=water;
        }
        if (getY() < level().getMinBuildHeight() - 32 && !isRemoved()) damagePart(AirframeDamage.CRASH,null);
    }

    private Vec3 interpolatedPosition(int steps) {
        Vec3 remaining=lerpPosition.subtract(position());
        double fraction=1.0/steps;
        // A fast jet can get zero or two absolute positions in a client tick.
        // Ease the resulting speed correction without passing the last received
        // point. Keep vanilla arrival timing on the runway and on teleports.
        if (!grounded() && renderedSpeed>1 && steps>1) {
            double distance=remaining.length();
            double nominal=renderedSpeed*steps;
            if (distance>nominal*.45 && distance<nominal*1.85) {
                double advance=Mth.lerp(.12,renderedSpeed,distance/steps);
                fraction=Math.min(1,advance/distance);
            }
        }
        return position().add(remaining.scale(fraction));
    }

    @Override
    public boolean isControlledByLocalInstance() {
        return false;
    }

    @Override
    public void lerpTo(double x, double y, double z, float yaw, float pitch, int steps) {
        lerpPosition = new Vec3(x, y, z);
        lerpYaw = yaw;
        lerpPitch = pitch;
        interpolation = Math.max(1, steps);
    }

    @Override
    public double lerpTargetX() { return interpolation > 0 ? lerpPosition.x : getX(); }

    @Override
    public double lerpTargetY() { return interpolation > 0 ? lerpPosition.y : getY(); }

    @Override
    public double lerpTargetZ() { return interpolation > 0 ? lerpPosition.z : getZ(); }

    @Override
    public float lerpTargetYRot() { return interpolation > 0 ? lerpYaw : getYRot(); }

    @Override
    public float lerpTargetXRot() { return interpolation > 0 ? lerpPitch : getXRot(); }

    private float renderedBank;

    private static int pack(float value) {
        return Math.round(Mth.clamp(value, -1, 1) * 100) & 255;
    }

    public float control(int index, float partial) {
        return Mth.lerp(partial, previousControls[index], controls[index]);
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if(wrecked())return InteractionResult.PASS;
        if (isTrainingTarget()) return InteractionResult.FAIL;
        if (getFirstPassenger() == player) return InteractionResult.PASS;
        var held = player.getItemInHand(hand);
        if (parked() && !isVehicle() && (held.is(Items.BLAZE_POWDER) && flares()<flareLimit()
                || held.is(Items.IRON_NUGGET) && chaff()<chaffLimit())) {
            if (!level().isClientSide) {
                if (held.is(Items.BLAZE_POWDER)) supply(flares()+4,chaff());
                else supply(flares(),chaff()+8);
                held.shrink(1);
                player.displayClientMessage(Component.translatable("hud.block_thunder.refill"),true);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (held.is(Items.COPPER_INGOT) && parked() && hasCannon() && rounds()<airframe.cannonCapacity()
            && getFirstPassenger()==null) {
            if (!level().isClientSide) {
                entityData.set(ROUNDS, Math.min(airframe.cannonCapacity(),rounds()+30));
                held.shrink(1);
                player.displayClientMessage(Component.translatable("hud.block_thunder.refill"), true);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (held.is(Items.IRON_INGOT) && parked() && (planned() & ~stores() & AirframeDamage.allowed(airframe,damageMask()))!=0
            && (getFirstPassenger() == null || getFirstPassenger().isAlliedTo(player))) {
            if (!level().isClientSide) {
                int next = Integer.numberOfTrailingZeros(planned() & ~stores() & AirframeDamage.allowed(airframe,damageMask()));
                entityData.set(STORES, stores() | 1 << next);
                held.shrink(1);
                player.displayClientMessage(Component.translatable("hud.block_thunder.refill"), true);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (getFirstPassenger() == null) {
            if (!level().isClientSide) player.startRiding(this);
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        return InteractionResult.PASS;
    }

    @Override
    protected boolean canAddPassenger(Entity passenger) {
        return isAlive() && !isTrainingTarget() && passenger instanceof Player && getPassengers().isEmpty();
    }

    private WalkingHull walking;
    private WalkingHull walkingHull() {
        var pose=attitude(1);
        if(walking==null || !walking.matches(this,pose))walking=new WalkingHull(this,pose);
        return walking;
    }

    public void addWalkingShapes(net.minecraft.world.phys.AABB area,java.util.List<net.minecraft.world.phys.shapes.VoxelShape> out) {
        walkingHull().add(area,out);
    }

    public java.util.List<net.minecraft.world.phys.shapes.VoxelShape> walkingShapes() {
        return walkingHull().shapes();
    }

    @Override
    public boolean canBeCollidedWith() { return isAlive(); }

    @Override public Vec3 getDismountLocationForPassenger(net.minecraft.world.entity.LivingEntity rider) {
        if(grounded()) for(int side:new int[]{-1,1}) {
            Vec3 exit=position().add(Attitude.direction(getYRot(),0).scale(3.7))
                .add(new Attitude(getYRot(),0,0).right().scale(side*3.45));
            var box=rider.getDimensions(rider.getPose()).makeBoundingBox(exit);
            if(level().noCollision(rider,box) && !walkingHull().intersects(box))return exit;
        }
        return super.getDismountLocationForPassenger(rider);
    }

    @Override
    public boolean isPickable() {
        return isAlive();
    }

    @Override
    public boolean skipAttackInteraction(Entity attacker) {
        return attacker instanceof Player || super.skipAttackInteraction(attacker);
    }

    @Override
    public boolean hurt(DamageSource damage, float amount) {
        // Also reject direct attack packets, sweep attacks and melee damage from mods.
        if (damage.is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)
                || damage.getDirectEntity() instanceof Player && !damage.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION))
            return false;
        if (level().isClientSide || isInvulnerableTo(damage) || isRemoved() || !Float.isFinite(amount) || amount<=0) return false;
        if(damage.is(net.minecraft.world.damagesource.DamageTypes.FLY_INTO_WALL) ||
           damage.is(net.minecraft.world.damagesource.DamageTypes.FELL_OUT_OF_WORLD))
            return damagePart(AirframeDamage.CRASH,null);
        var origin=damage.getSourcePosition();
        if(origin==null)return false;
        if(damage.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)) {
            Vec3 offset=origin.subtract(position());
            return damagePart(offset.lengthSqr()<4?AirframeDamage.BREAK:AirframeDamage.near(this,offset,5),damage.getEntity());
        }
        var direct=damage.getDirectEntity();
        if (direct==null) return false;
        // SBW calls hurt before moving a fast projectile to the impact point.
        Vec3 start=direct.position().subtract(position()), delta=direct.getDeltaMovement();
        var part=AirframeDamage.trace(this,start,start.add(delta),false);
        return part!=null && damagePart(part.part(),damage.getEntity());
    }

    boolean damagePart(int parts,Entity attacker) {
        UUID shooter=attacker instanceof ServerPlayer p ? p.getUUID() :
            attacker instanceof Aircraft a && a.getFirstPassenger() instanceof ServerPlayer pilot ? pilot.getUUID() : null;
        var credit=attacker instanceof Aircraft a && a.getFirstPassenger() instanceof ServerPlayer pilot
            ? FlightRecord.Credit.atRelease(a,pilot,"") : null;
        return weaponHit(parts,attacker,shooter,credit);
    }

    // Keep the pilot at release, even if a different player takes over the firing aircraft.
    public boolean weaponHit(int parts,Entity attacker,UUID shooter,FlightRecord.Credit credit) {
        return weaponHit(parts,attacker,shooter,credit,null);
    }

    public boolean weaponHit(int parts,Entity attacker,UUID shooter,FlightRecord.Credit credit,ServerPlayer impactListener) {
        if(level().isClientSide || !isAlive() || isInvulnerable() || (parts&~damageMask())==0)return false;
        markHurt();
        var level=(ServerLevel)level();
        if(AirframeDamage.fatal(parts)) {
            if ((parts & AirframeDamage.CRASH)!=0) {
                shooter=severeShooter;
                if (shooter!=null) attacker=level.getServer().getPlayerList().getPlayer(shooter);
            }
            var result=(parts&AirframeDamage.CRASH)!=0 ? severeResult : FlightRecord.capture(this,credit,attacker);
            severeShooter=null;
            severeResult=null;
            int seed=Combat.breakup(level,this,attacker,parts,result,impactListener);
            if(parts==AirframeDamage.PILOT) {
                // No ejection from an unconscious pilot, no structural damage.
                ejectPassengers();
                radar.reset();
                leaveUncontrolled(level,seed,parts);
            } else if((parts&AirframeDamage.CRASH)==0 && getFirstPassenger() instanceof ServerPlayer) {
                // Keep only a non-interactive seat during the burning-wreck shot.
                // Wreckage drives the camera. No second blast, lock or kill.
                entityData.set(DAMAGE,damageMask()|parts);
                radar.reset();
                wreckVelocity=getDeltaMovement();
                setDeltaMovement(Vec3.ZERO);
                setInvisible(true);
                Combat.retire(level,this);
            } else discard();
            if (shooter!=null) Combat.feedback(level,shooter,Cue.DESTROYED,!isTrainingTarget());
        } else {
            if(tickCount>=nextHitSound) {
                nextHitSound=tickCount+8;
                ServerPlayer victim=getFirstPassenger() instanceof ServerPlayer p?p:null;
                level.playSound(victim,getX(),getY()+SENSOR_Y,getZ(),BlockThunder.PARTS.get(),
                    net.minecraft.sounds.SoundSource.PLAYERS,.55f,1f);
                if(victim!=null && impactListener==null)
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(victim,
                        new Burst(Effect.LOCAL_HIT,getId(),position(),Vec3.ZERO,level.getGameTime(),0));
            }
            boolean wasSevere=severe();
            entityData.set(DAMAGE,damageMask()|parts);
            tanks(tanks());
            entityData.set(STORES,stores() & planned() & AirframeDamage.allowed(airframe,damageMask()));
            boolean critical=!wasSevere && severe();
            if (critical) {
                severeShooter=shooter;
                severeResult=FlightRecord.capture(this,credit,attacker);
            }
            if (shooter!=null) Combat.feedback(level,shooter,critical?Cue.SEVERE:Cue.HIT,false);
        }
        return true;
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        int capacity=airframe.countermeasureCapacity();
        int hot=tag.contains("Flares")?tag.getInt("Flares"):airframe.defaultFlares();
        int foil=tag.contains("Chaff")?tag.getInt("Chaff"):capacity-airframe.defaultFlares();
        int racks=tag.contains("Racks")?tag.getInt("Racks")&airframe.stations():airframe.stations();
        int heat=tag.contains("HeatMask")?tag.getInt("HeatMask"):airframe.defaultInfrared();
        // Old J-10s shared the J-16 dispenser. Retain their mix up to the new cap.
        int maxHot=Mth.clamp(tag.contains("FlareLimit")?tag.getInt("FlareLimit"):
            airframe==Airframe.J10C && foil>0?Math.max(20,hot):airframe.defaultFlares(),0,capacity);
        int maxFoil=Mth.clamp(tag.contains("ChaffLimit")?tag.getInt("ChaffLimit"):capacity-maxHot,0,capacity-maxHot);
        heat&=racks;
        int variants=tag.getInt(tag.contains("VariantMask")?"VariantMask":"PL10Mask");
        if(airframe==Airframe.SU30SM2 && tag.getByte("StoreLayout")<3 && heat==0xf00)
            heat=airframe.defaultInfrared()&racks;
        int loaded=tag.contains("Stores")?tag.getInt("Stores")&racks:racks;
        if(airframe==Airframe.J16 && !tag.contains("StoreLayout") && tag.contains("Stores")) {
            loaded=((loaded&3)<<6)|((loaded&12)<<2)|((loaded&48)>>2);
            loaded=((loaded&0x55)<<1)|((loaded&0xaa)>>1);
        }
        // Migrate only the invalid column, preserving spent rounds. A lone
        // store on a double-only point keeps one vacant rail for resupply.
        if(!airframe.validWeapons(racks,heat,variants)) {
            variants&=Airframe.variantMask(racks);
            for(int col=0;col<airframe.columns();col++){
                var pylon=airframe.pylon(col);
                int group=pylon.rails(), used=racks&group;
                int mask=Airframe.variantMask(group);
                if(used==0 || airframe.validWeapons(used,heat&group,variants&mask))continue;
                int first=1<<pylon.first();
                int fit=pylon.single()==0 || used==group?group:first;
                int preferred=Integer.numberOfTrailingZeros(used);
                int alt=Airframe.variantAt(variants,preferred);
                boolean ir=(heat&1<<preferred)!=0;
                int choice=alt==1?fit:alt==2?fit<<16:0;
                if(!airframe.validWeapons(fit,ir?fit:0,choice)){
                    ir=airframe.shortRange(pylon.first());
                    choice=0;
                }
                if(used!=group && (loaded&used)!=0)loaded=(loaded&~group)|first;
                racks=(racks&~group)|fit;
                heat=(heat&~group)|(ir?fit:0);
                variants=(variants&~mask)|choice;
            }
        }
        plan(racks,heat,maxHot,maxFoil,variants);
        supply(hot,foil);
        spareDecoys=Mth.clamp(tag.getInt("SpareDecoys"),0,capacity-maxHot-maxFoil);
        spareMissiles=Mth.clamp(tag.getInt("SpareMissiles"),0,airframe.stores.length-Integer.bitCount(loaded));
        airbrakeOpen=tag.getBoolean("AirbrakeOpen");
        entityData.set(AIRBRAKE,(byte)Mth.clamp(tag.getByte("AirbrakeStep"),0,BRAKE_STEPS));
        if (tag.contains("GearPhase")) {
            gearInitialized=true;
            entityData.set(GEAR_PHASE,(byte)Mth.clamp((int)tag.getByte("GearPhase"),-GEAR_STEPS,GEAR_STEPS));
            retract=tag.getBoolean("GearUp");
        }
        entityData.set(STORES,loaded & racks);
        if (hasCannon() && tag.contains("CannonRounds"))
            entityData.set(ROUNDS,Mth.clamp(tag.getInt("CannonRounds"),0,airframe.cannonCapacity()));
        entityData.set(DAMAGE,tag.getInt("DamagedParts") & AirframeDamage.FLYING);
        tanks(tag.getInt("Tanks"));
        severeResult=null;
        severeShooter=severe() && tag.hasUUID("SevereShooter")?tag.getUUID("SevereShooter"):null;
        if(severeShooter!=null && tag.contains("SevereCredit")) {
            var saved=tag.getCompound("SevereCredit");
            String name=saved.getString("Name"),weapon=saved.getString("Weapon");
            if(!name.isBlank() && name.length()<=64 && weapon.length()<=32) {
                for(var frame:Airframe.values()) if(frame.id.equals(saved.getString("Plane"))) {
                    var credit=new FlightRecord.Credit(severeShooter,name,frame,weapon,
                        saved.hasUUID("Aircraft")?saved.getUUID("Aircraft"):null);
                    severeResult=new FlightRecord.Result(credit,saved.getInt("Distance"));
                    break;
                }
            }
        }
        entityData.set(STORES,stores() & planned() & AirframeDamage.allowed(airframe,damageMask()));
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        if (gearInitialized) {
            tag.putByte("GearPhase",gearStep());
            tag.putBoolean("GearUp",retract);
        }
        tag.putBoolean("AirbrakeOpen",airbrakeOpen);
        tag.putByte("AirbrakeStep",brakeStep());
        tag.putInt("Racks",planned());
        tag.putInt("Tanks",tanks());
        tag.putInt("HeatMask",heatMask());
        if(airframe==Airframe.J15T) tag.putInt("PL10Mask",pl10Mask());
        tag.putInt("VariantMask",variants());
        tag.putInt("FlareLimit",flareLimit());
        tag.putInt("ChaffLimit",chaffLimit());
        tag.putInt("SpareDecoys",spareDecoys);
        tag.putInt("SpareMissiles",spareMissiles);
        tag.putInt("Flares",flares());
        tag.putInt("Chaff",chaff());
        tag.putInt("Stores", stores());
        tag.putByte("StoreLayout", (byte)4);
        tag.putInt("DamagedParts",damageMask());
        if (severeShooter!=null) tag.putUUID("SevereShooter",severeShooter);
        if(severeResult!=null) {
            var credit=severeResult.credit();
            var saved=new CompoundTag();
            if(credit.aircraft()!=null)saved.putUUID("Aircraft",credit.aircraft());
            saved.putString("Name",credit.name());
            saved.putString("Plane",credit.plane().id);
            saved.putString("Weapon",credit.weapon());
            saved.putInt("Distance",severeResult.distance());
            tag.put("SevereCredit",saved);
        }
        if (hasCannon()) tag.putInt("CannonRounds", rounds());
    }

    public void steer(float yaw,float pitch) {
        aimYaw = Mth.wrapDegrees(yaw);
        aimPitch = Mth.clamp(pitch, -90, 90);
    }

    public void acceptControls(float yaw, float pitch, int buttons) {
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) return;
        sight = Vec3.directionFromRotation(Mth.clamp(pitch, -90, 90), Mth.wrapDegrees(yaw));
        if ((buttons & FlightNetwork.LOOK) == 0) steer(yaw,pitch);
        // Keep a press and release between ticks even if the next input arrives in the same batch.
        if ((buttons & GEAR)!=0 && (!grounded() || retract)) setRetracted(!retract);
        cannonTap |= (buttons & CANNON_TAP) != 0;
        flightButtons = buttons & FlightNetwork.CONTINUOUS;
        lastInputTick = level().getGameTime();
    }

    public Vec3 sight() { return sight == null ? getLookAngle() : sight; }

    private int loadedOfType(int type) {
        int heat=heatMask(), first=variants()&0xffff, second=variants()>>>16;
        return stores() & switch(type) {
            case 0 -> ~heat & ~(first|second);
            case 1 -> heat & ~first;
            case 2 -> heat & first;
            case 3 -> ~heat & first;
            default -> second;
        };
    }
    public int nextStore() {
        int preferred=entityData.get(SELECTED_STORE);
        for(int i=0;i<5;i++) {
            int group=loadedOfType((preferred+i)%5);
            if(group!=0) return Integer.numberOfTrailingZeros(group);
        }
        return -1;
    }
    public int selectedStores() {
        int slot=nextStore();
        return slot<0 ? 0 : loadedOfType(storeType(slot));
    }
    public boolean infrared() {
        int slot = nextStore();
        return slot >= 0 && shortRange(slot);
    }
    public boolean changeStore() {
        int slot=nextStore();
        if(slot<0)return false;
        int current=storeType(slot);
        for(int i=1;i<5;i++){
            int next=(current+i)%5;
            if(loadedOfType(next)==0)continue;
            entityData.set(SELECTED_STORE,(byte)next);
            return true;
        }
        return false;
    }

    public int releaseStore() {
        int slot = nextStore();
        if (slot < 0) return -1;
        entityData.set(STORES, stores() & ~(1 << slot));
        return slot;
    }

    public boolean hasCannon() { return airframe.cannonCapacity()>0; }
    public int rounds() { return entityData.get(ROUNDS); }
    public boolean consumeFire(long now) {
        boolean requested = cannonTap || (flightButtons & CANNON) != 0;
        cannonTap = false;
        return requested && hasCannon() && rounds()>0 && lastInputTick!=Long.MIN_VALUE && now-lastInputTick<=3
            && getFirstPassenger() instanceof ServerPlayer && isAlive();
    }
    public void spendRounds(int amount) { entityData.set(ROUNDS,Math.max(0,rounds()-amount)); }

    // Centre of the front face of the J-16 barrel (body cube 155), in
    // starboard-positive model space, after the cube's 46 degree rotation.
    private static final Vec3 J16_MUZZLE=new Vec3(16.6075,41.1799,-47.24718).scale(1.0/16);

    static Vec3 modelOffset(Vec3 point,float yaw,float pitch,float roll) {
        return point.scale(SCALE).multiply(-1,1,-1).zRot(-roll*Mth.DEG_TO_RAD)
            .xRot(-pitch*Mth.DEG_TO_RAD).yRot(-yaw*Mth.DEG_TO_RAD);
    }

    private static final Vec3 J10_MUZZLE=new Vec3(-.625,1.625,0);
    private static final Vec3 J15_MUZZLE=new Vec3(15.9425,34.28945,-42.79623).scale(1.0/16);
    public Vec3 muzzleOffset(float yaw,float pitch,float roll) {
        if(airframe==Airframe.RAFALE)return modelOffset(new Vec3(-19.7,25.8,-10.6).scale(1./16),yaw,pitch,roll);
        if(airframe==Airframe.TYPHOON)return modelOffset(new Vec3(18,30,-30).scale(1./16),yaw,pitch,roll);
        if(airframe==Airframe.F15EX)return modelOffset(new Vec3(-26.3381,37.123,-42.2578).scale(1./16),yaw,pitch,roll);
        return modelOffset(airframe==Airframe.J10C?J10_MUZZLE:airframe==Airframe.J15T?J15_MUZZLE:J16_MUZZLE,yaw,pitch,roll);
    }

    public Airframe airframe() { return airframe; }
    public int surfaces() { return entityData.get(SURFACES); }
    public int stores() { return entityData.get(STORES); }
    public float throttle() { return entityData.get(THROTTLE); }
    public int throttlePercent() { return Math.round(throttle()*100); }
    public boolean afterburning() { return throttlePercent() > 100; }
    public double indicatedSpeed() { return indicatedSpeed(speed(),sensorPosition().y); }
    private double indicatedSpeed(double speed,double altitude) {
        return speed*72*Math.exp(-Math.max(0,altitude-level().getSeaLevel())/19000);
    }
    public float speed(float partial) {
        return level().isClientSide && tickCount>0 ? Mth.lerp(partial,priorSpeed,renderedSpeed) : speed();
    }
    public double indicatedSpeed(float partial) {
        return indicatedSpeed(speed(partial),getPosition(partial).y+SENSOR_Y);
    }
    public double mach(float partial) {
        return speed(partial)/FlightModel.soundSpeed(getPosition(partial).y+SENSOR_Y);
    }
    public double mach() { return speed()/FlightModel.soundSpeed(getY()+SENSOR_Y); }
    public float cloud(float partial) { return Mth.lerp(partial,priorCloud,cloud); }
    public int sonicDensity() { return entityData.get(SONIC_CLOUD); }
    public int clearance() {
        int surface = entityData.get(SURFACE);
        return surface == TerrainProfile.UNKNOWN ? -1 : Math.max(0,(int)Math.round(getY()+SENSOR_Y-surface));
    }
    public float speed() { return entityData.get(SPEED); }
    private void resetPilot() {
        pilotLoad.reset();
        entityData.set(IMPAIRED,(byte)0);
        entityData.set(VISION,0f);
    }
    public int impairedTicks() { return entityData.get(IMPAIRED); }
    public float strain(float partial) { return Mth.lerp(partial,priorVision,currentVision); }
    public float seatLoad() { return entityData.get(LOAD) / 10f; }
    public float bank() {
        float value=entityData.get(ORIENTATION).z;
        return value==UNINITIALIZED_BANK ? 0 : value;
    }
    public Attitude attitude(float partial) {
        if (!level().isClientSide) return new Attitude(getYRot(),getXRot(),bank());
        return new Attitude(yRotO,xRotO,previousBank)
            .blend(new Attitude(getYRot(),getXRot(),renderedBank),partial);
    }
    public float bank(float partial) { return attitude(partial).bank(); }
    public void notifyPilot(Cue cue) { notifyPilot(cue,-1); }
    public void notifyPilot(Cue cue,int slot) {
        if (getFirstPassenger() instanceof ServerPlayer pilot)
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(pilot, new Feedback(getId(),cue,slot));
    }

    private void setRetracted(boolean up) {
        if (up == retract) return;
        retract = up;
        notifyPilot(up ? Cue.GEAR_UP : Cue.GEAR_DOWN);
    }

    private void advanceGear() {
        if (!gearInitialized) {
            gearInitialized=true;
            retract=!grounded() && speed()>airframe.takeoffSpeed;
            entityData.set(GEAR_PHASE,(byte)(retract?GEAR_STEPS:0));
        }
        if (grounded()) setRetracted(false);
        int old=gearStep(), pos=Math.abs(old);
        if (retract && pos==GEAR_STEPS || !retract && pos==0) return;
        boolean downClip=pos==GEAR_STEPS || old<0;
        int end=airframe==Airframe.J15T ? 59 : airframe.tandem() || airframe==Airframe.F15EX || downClip && airframe==Airframe.J10C ? 60 : GEAR_STEPS;
        int frame=Math.round(pos*end/(float)GEAR_STEPS)+(retract?1:-1);
        int next=Math.round(frame*GEAR_STEPS/(float)end);
        entityData.set(GEAR_PHASE,(byte)(downClip?-next:next));
    }

    public boolean gearRisk(double threshold) {
        return (entityData.get(MODE)&8)!=0 && !grounded() && indicatedSpeed()>=threshold;
    }
    public byte gearStep() { return entityData.get(GEAR_PHASE); }
    public void toggleAirbrake() {
        airbrakeOpen=!airbrakeOpen;
        notifyPilot(airbrakeOpen?Cue.BRAKE_OPEN:Cue.BRAKE_CLOSED);
    }

    public byte brakeStep() { return entityData.get(AIRBRAKE); }
    public static float brakeFraction(byte step) { return Mth.clamp(step/(float)BRAKE_STEPS,0,1); }
    public float airbrake(float partial) {
        if(!level().isClientSide || tickCount==0) return brakeFraction(brakeStep());
        return Mth.lerp(partial,brakeFraction(priorBrake),brakeFraction(renderedBrake));
    }
    public float gear(float partial) {
        if(!level().isClientSide || tickCount==0) return gearStep()/(float)GEAR_STEPS;
        int now=renderedGear;
        if(Math.abs(Math.abs(priorGear)-Math.abs(now))>5) return now/(float)GEAR_STEPS;
        float t=Mth.lerp(partial,Math.abs(priorGear),Math.abs(now))/GEAR_STEPS;
        return now<0 || now==0 && priorGear<0 ? -t : t;
    }

    public boolean grounded() { return entityData.get(GROUND); }
    public boolean parked() { return grounded() && speed() < .05 && throttle() < .05; }
    public Vec3 sensorPosition() { return position().add(0,SENSOR_Y,0); }

    // Model coordinates in blocks. X is starboard and Z points aft.
    public static Vec3 mount(Airframe airframe, int slot) {
        int pair = slot / 2;
        if(airframe==Airframe.SU30SM2 && (pair==0 || pair==6)) {
            // Both centreline adapters are staggered the same way, front and rear.
            int side=pair==0?-1:1;
            return new Vec3(side*5.28,21.44,(slot%2==0?4.816:66.112)+side*3.456).scale(1./16);
        }
        Vec3 point = switch (airframe) {
            case RAFALE -> switch(pair) {
                case 0 -> new Vec3(-16,13.4,81);
                case 1 -> new Vec3(-49,19.5,62);
                case 2 -> new Vec3(-68,19.5,77);
                default -> new Vec3(-85,23.6,78);
            };
            case TYPHOON -> switch(pair) {
                // Seat both tandem pairs in the intake contour, outside the wheel wells.
                // The two outboard stores straddle the same short adapter.
                case 0 -> new Vec3(-12.85,16.24,-20);
                case 1 -> new Vec3(-12.85,16.24,52);
                case 2 -> new Vec3(-53.25,17.02,32);
                case 3 -> new Vec3(-61.75,17.02,32);
                default -> new Vec3(-76,19.5,50);
            };
            case F15EX -> switch(pair) {
                // The intake lip tapers inboard aft. Seat both bodies directly
                // against the lower skin, clear of the main gear doors.
                case 0 -> new Vec3(-22.46,17.91,4);
                case 1 -> new Vec3(-20.20,17.87,65);
                case 2 -> new Vec3(-54.5,26,17);
                case 3 -> new Vec3(-39.5,26,17);
                case 4 -> new Vec3(-52.2,17,20);
                case 5 -> new Vec3(-41.8,17,20);
                case 6 -> new Vec3(-79.2,26,44);
                default -> new Vec3(-68.8,26,44);
            };
            case F16C -> pair == 0 ? new Vec3(4.50,1.73,1.49) : new Vec3(5.34,2.22,1.80);
            case J10C -> switch (pair) {
                case 0 -> new Vec3(3.05,.90,3.38);
                case 1 -> new Vec3(2.37,.90,3.38);
                case 2 -> slot == 4 ? new Vec3(.2495,.658,2.665) : new Vec3(.2185,.658,2.233);
                case 3 -> new Vec3(3.80,1.18,4.65);
                default -> new Vec3(1.63,1.00,3.64);
            };
            // Measured carrier pylons. The outer medium-range pylon has
            // two rails sharing one crossbeam on each side.
            case J15T -> switch(pair) {
                case 0 -> new Vec3(-.25,21.38,slot==0?18:78);
                case 1 -> new Vec3(-15.63,10.26,36);
                case 2 -> new Vec3(-43.89,18.52,32.34);
                case 3 -> new Vec3(-57.69,17.05,47.34);
                case 4 -> new Vec3(-68.09,17.05,47.34);
                case 5 -> new Vec3(-82.15,20.83,56.35);
                default -> new Vec3(-103.404,23.14,59.05);
            };
            case J16, SU30SM2 -> switch (pair) {
                case 0 -> new Vec3(-.004,1.61,slot == 0 ? .301 : 4.132);
                case 1 -> new Vec3(-3.552,1.73,2.24);
                case 2 -> new Vec3(-4.696,1.73,3.10);
                case 3 -> new Vec3(-1.246,.61,1.907);
                case 4 -> new Vec3(-6.196,1.75,4.407);
                // Centre beneath the sloped tip rail at the two attachment
                // shoes. Rendering and release both use this same anchor.
                default -> new Vec3(-115.69/16,30.94/16,4.39);
            };
        };
        if(airframe.separateTanks()) return point.multiply(slot%2==0?1:-1,1,1).scale(1.0/16);
        if(airframe==Airframe.J15T) point=point.scale(1.0/16);
        return slot % 2 == 0 || airframe.twinEngine() && pair == 0 ? point : point.multiply(-1,1,1);
    }

    public Vec3 worldMount(int slot) {
        return position().add(modelOffset(mount(airframe,slot),getYRot(),getXRot(),bank()));
    }
}
