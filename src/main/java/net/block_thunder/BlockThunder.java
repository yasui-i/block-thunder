package net.block_thunder;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.audio.CockpitVoice;
import net.block_thunder.combat.GroundRadar;
import net.block_thunder.compat.superbwarfare.DeploymentKit;
import net.block_thunder.compat.superbwarfare.SuperbContainers;
import net.block_thunder.config.FlightConfig;
import net.block_thunder.network.FlightNetwork;
import net.block_thunder.radar.RadarSweep;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.nio.file.Files;
import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;
import java.util.List;
import java.util.function.Supplier;

@Mod(BlockThunder.ID)
public final class BlockThunder {
    public static final String ID = "block_thunder";
    private static final DeferredRegister<SoundEvent> AUDIO = DeferredRegister.create(Registries.SOUND_EVENT, ID);
    private static Supplier<SoundEvent> sound(String path) {
        return AUDIO.register(path, () -> SoundEvent.createVariableRangeEvent(id(path)));
    }
    private static Supplier<SoundEvent> positional(String path, float range) {
        return AUDIO.register(path, () -> SoundEvent.createFixedRangeEvent(id(path), range));
    }
    public static final Supplier<SoundEvent> MISSILE_BLAST = positional("missile_explosion",4096),
        MISSILE_MID = positional("missile_mid",4096), MISSILE_GROUND = positional("missile_ground",4096),
        INTERCEPT = positional("air_intercept",4096), INTERCEPT_FAR = positional("intercept_far",4096),
        AIRCRAFT_BLAST = positional("aircraft_explosion",6144), AIRCRAFT_FAR = positional("aircraft_far",6144),
        GROUND_CRASH = positional("ground_crash",6144), WRECK_IMPACT = positional("wreck_impact",1200),
        WATER_CRASH = positional("water_crash",6144), WATER_FAR = positional("water_far",6144),
        PARTS = positional("parts_explosion",1800), PARTS_FAR = positional("parts_far",1800),
        COCKPIT_BLAST = sound("cockpit_explosion"), PARTS_COCKPIT = sound("parts_cockpit"),
        WATER_COCKPIT = sound("water_cockpit");
    public static final Supplier<SoundEvent> TOUCHDOWN = positional("touchdown",240),
        TOUCHDOWN_HARD = positional("touchdown_hard",320), BELLY_CONTACT = positional("belly_contact",320),
        WATER_ENTRY = positional("water_entry",320), WATER_SLIDE = positional("water_slide",180),
        WHEEL_ROLL = positional("wheel_roll",180), WHEEL_COCKPIT = sound("wheel_cockpit"),
        ROLL_GRASS = positional("roll_grass",180), ROLL_SNOW = positional("roll_snow",180),
        BELLY_SCRAPE = positional("belly_scrape",180), SKID_LOOP = positional("skid_loop",180),
        SKID_START = positional("skid_start",180), SKID_END = positional("skid_end",180);
    public static final Supplier<SoundEvent> CANOPY_EJECT = positional("canopy_eject",320),
        SEAT_EJECT = positional("pilot_seat_eject",480), PARACHUTE_OPEN = positional("parachute_open",160);
    public static final Supplier<SoundEvent> FLARE_FAR = positional("flare_far",1024), CHAFF_FAR = positional("chaff_far",1024);
    public static final Supplier<SoundEvent> FLARE_OUTSIDE = sound("flare_outside"), FLARE_INSIDE = sound("flare_inside");
    public static final Supplier<SoundEvent> RWR_LOCK=sound("rwr_lock"), RWR_SPECIAL=sound("rwr_special"),
        AIRBRAKE_START=sound("airbrake_start"), AIRBRAKE_MOVE=sound("airbrake_move"),
        AIRBRAKE_END=sound("airbrake_end");
    private static final Map<CockpitVoice,Supplier<SoundEvent>> VOICES=new EnumMap<>(CockpitVoice.class);
    private static final Map<CockpitVoice,Supplier<SoundEvent>> RITA=new EnumMap<>(CockpitVoice.class);
    private static final Map<CockpitVoice,Supplier<SoundEvent>> BETTY=new EnumMap<>(CockpitVoice.class);
    // Sound lookup is local to the receiving cockpit. The four event types
    // share warning timing, but each receiver has its own recordings.
    public record ReceiverAudio(Supplier<SoundEvent> scan, Supplier<SoundEvent> special,
                                Supplier<SoundEvent> lock, Supplier<SoundEvent> incoming) {}
    private static final Map<Airframe,ReceiverAudio> RECEIVERS=new EnumMap<>(Airframe.class);
    public static ReceiverAudio receiverAudio(Airframe frame) { return RECEIVERS.get(frame); }
    static {
        for (var frame:Airframe.values()) {
            String id=frame.id+"_rwr_";
            RECEIVERS.put(frame,new ReceiverAudio(sound(id+"scan"),sound(id+"special"),sound(id+"lock"),sound(id+"incoming")));
        }
        for (var voice:CockpitVoice.values()) {
            BETTY.put(voice,sound(voice.bettyPath()));
            VOICES.put(voice,sound(voice.path()));
            if(voice.ritaTicks>0) RITA.put(voice,sound(voice.ritaPath()));
        }
    }
    public static SoundEvent cockpitVoice(CockpitVoice voice,CockpitVoice.Language language) {
        return language==CockpitVoice.Language.EN ? BETTY.get(voice).get() : cockpitVoice(voice,language==CockpitVoice.Language.RU);
    }
    public static SoundEvent cockpitVoice(CockpitVoice voice) { return cockpitVoice(voice,false); }
    public static SoundEvent cockpitVoice(CockpitVoice voice,boolean russian) {
        return (russian && voice.ritaTicks>0?RITA:VOICES).get(voice).get();
    }
    public static final Supplier<SoundEvent> CHAFF_OUTSIDE = sound("chaff_outside"), CHAFF_INSIDE = sound("chaff_inside"),
        MIXED_OUTSIDE = sound("mixed_outside");
    public static final Supplier<SoundEvent> SCAN = sound("rwr_scan"), INCOMING = sound("incoming"),
        RELEASE = sound("missile_launch"), INTERIOR = sound("missile_interior"),
        DESTROYED = sound("aircraft_destroyed"),
        SEEK = sound("seeker_search"), TRACK_TONE = sound("seeker_track"), OVERLOAD = sound("overload"),
        PASS = sound("missile_pass"), PASS_FAST = sound("missile_pass_fast"),
        JET_PASS_CLOSE = sound("remote_pass_close"), JET_PASS_MEDIUM = sound("remote_pass_medium"),
        OVERHEAD_CLOSE = sound("remote_overhead_close"), OVERHEAD_FAR = sound("remote_overhead_far"),
        BOOM_CLOSE = sound("remote_boom_close"), BOOM_FAR = sound("remote_boom_far"),
        JET = sound("jet_engine"), START = sound("jet_engine_start"),
        IDLE = sound("j16_engine_idle"), MID = sound("j16_engine_mid"),
        DRY = sound("j16_engine_dry"), BURNER = sound("j16_engine_burner");
    public static final ReceiverAudio COMMON_RECEIVER=new ReceiverAudio(SCAN,RWR_SPECIAL,RWR_LOCK,INCOMING);
    public static final Supplier<SoundEvent> STALL_WARNING=sound("stall_warning"), REMOTE_FAR=sound("remote_jet_far");
    private static final List<Supplier<SoundEvent>> REMOTE_AL=remoteLayers("al"), REMOTE_GE=remoteLayers("f110");
    private static List<Supplier<SoundEvent>> remoteLayers(String engine) {
        return List.of(sound("remote_"+engine+"_idle"),sound("remote_"+engine+"_dry"),sound("remote_"+engine+"_burner"));
    }
    public static SoundEvent remoteEngine(Airframe frame,int layer) {
        return (frame==Airframe.F16C || frame==Airframe.F15EX?REMOTE_GE:REMOTE_AL).get(layer).get();
    }
    private static final Supplier<SoundEvent> IGNITE_AL=sound("jet_engine_ignite_al"),
        IGNITE_CABIN=sound("jet_engine_ignite_cockpit"), IGNITE_GE=sound("jet_engine_ignite_f110"),
        REMOTE_IGNITE_AL=sound("remote_ignite_al"), REMOTE_IGNITE_GE=sound("remote_ignite_f110");
    public static SoundEvent ignition(Airframe frame,boolean remote,boolean cabin) {
        boolean ge=frame==Airframe.F16C || frame==Airframe.F15EX;
        return (remote ? ge ? REMOTE_IGNITE_GE : REMOTE_IGNITE_AL
            : ge ? IGNITE_GE : cabin ? IGNITE_CABIN : IGNITE_AL).get();
    }
    public static final Supplier<SoundEvent> GUN_START=sound("cannon_first_close"), GUN=sound("cannon_close"),
        GUN_END=sound("cannon_last_close"), CABIN_START=sound("cannon_first_interior"),
        CABIN=sound("cannon_interior"), CABIN_END=sound("cannon_last_interior");
    private static final DeferredRegister<EntityType<?>> ENTITIES =
        DeferredRegister.create(Registries.ENTITY_TYPE, ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister<BlockEntityType<?>> STATION_TYPES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);
    private static final Supplier<GroundRadar> STATION = BLOCKS.register("ground_radar",
        () -> new GroundRadar(BlockBehaviour.Properties.of().strength(3)));
    private static final Supplier<? extends Item> STATION_ITEM = ITEMS.registerSimpleBlockItem("ground_radar", STATION);
    public static final Supplier<BlockEntityType<GroundRadar.Receiver>> STATION_TYPE = STATION_TYPES.register("ground_radar",
        () -> BlockEntityType.Builder.of(GroundRadar.Receiver::new, STATION.get()).build(null));
    private static final Map<Airframe, Supplier<EntityType<Aircraft>>> TYPES = new EnumMap<>(Airframe.class);

    private static final DeferredRegister<CreativeModeTab> TABS=DeferredRegister.create(Registries.CREATIVE_MODE_TAB,ID);

    static {
        TABS.register(ID,()->CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.block_thunder"))
            .icon(()->containerStack(Airframe.J16))
            .displayItems((parameters,output)->{
                for (var frame:Airframe.AVAILABLE) output.accept(containerStack(frame));
                output.accept(STATION_ITEM.get());
            }).build());
        for (Airframe airframe : Airframe.values()) {
            TYPES.put(airframe, ENTITIES.register(airframe.id, () -> EntityType.Builder
                .<Aircraft>of((type, level) -> Aircraft.create(type, level, airframe), MobCategory.MISC)
                .sized(3.6f*Aircraft.SCALE,2.3f*Aircraft.SCALE).passengerAttachments(1.3f*Aircraft.SCALE).clientTrackingRange(20).updateInterval(1)
                .build(id(airframe.id).toString())));
            // Old saves may still contain the original deployment items.
            ITEMS.register(airframe.id, () -> new DeploymentKit(airframe));
        }
    }

    // Resolve old saves to the new entries. No second mod, item or entity is registered.
    private static void remap(DeferredRegister<?> registry, String path) {
        registry.addAlias(ResourceLocation.fromNamespaceAndPath("airspace",path), id(path));
    }

    private static void importSettings() {
        var dir=net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get();
        for (String suffix:List.of("-keys.properties","-audio.properties","-client.toml","-server.toml")) {
            var old=dir.resolve("airspace"+suffix);
            var current=dir.resolve(ID+suffix);
            if (Files.isRegularFile(old) && Files.notExists(current)) {
                try { Files.copy(old,current); }
                catch (IOException e) {
                    com.mojang.logging.LogUtils.getLogger().warn("Could not import settings from {}",old,e);
                }
            }
        }
    }

    public BlockThunder(IEventBus bus, net.neoforged.fml.ModContainer container) {
        for (Airframe frame:Airframe.values()) {
            remap(ENTITIES,frame.id);
            remap(ITEMS,frame.id);
        }
        remap(ITEMS,"ground_radar");
        remap(BLOCKS,"ground_radar");
        remap(STATION_TYPES,"ground_radar");
        importSettings();
        container.registerConfig(net.neoforged.fml.config.ModConfig.Type.CLIENT, FlightConfig.CONFIG);
        container.registerConfig(net.neoforged.fml.config.ModConfig.Type.SERVER, RadarSweep.CONFIG);
        AUDIO.register(bus);
        BLOCKS.register(bus);
        STATION_TYPES.register(bus);
        ENTITIES.register(bus);
        ITEMS.register(bus);
        SuperbContainers.register(bus);
        bus.addListener(FlightNetwork::register);
        TABS.register(bus);
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ID, path);
    }

    public static EntityType<Aircraft> type(Airframe airframe) {
        return TYPES.get(airframe).get();
    }

    private static ItemStack containerStack(Airframe frame) {
        return SuperbContainers.stack(frame);
    }
}
