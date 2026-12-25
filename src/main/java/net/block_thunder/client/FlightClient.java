package net.block_thunder.client;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.EjectionPath;
import net.block_thunder.client.audio.AudioMix;
import net.block_thunder.client.audio.FlightEffects;
import net.block_thunder.client.audio.GroundAudio;
import net.block_thunder.client.audio.FlightMusic;
import net.block_thunder.client.audio.JetAudio;
import net.block_thunder.client.audio.RemoteJetAudio;
import net.block_thunder.client.audio.SoundPropagation;
import net.block_thunder.client.audio.VoiceWarnings;
import net.block_thunder.client.effects.PlumePass;
import net.block_thunder.client.effects.Plumes;
import net.block_thunder.client.effects.TrailClouds;
import net.block_thunder.client.hud.FlightHud;
import net.block_thunder.client.hud.RadarMotion;
import net.block_thunder.client.hud.ReceiverContacts;
import net.block_thunder.client.hud.ReceiverDial;
import net.block_thunder.client.input.FlightBindings;
import net.block_thunder.client.render.AircraftRenderer;
import net.block_thunder.client.render.AirframeLighting;
import net.block_thunder.client.render.PilotRenderer;
import net.block_thunder.client.replay.CombatVisuals;
import net.block_thunder.client.replay.MissileCamera;
import net.block_thunder.client.replay.Wreckage;
import net.block_thunder.client.screen.CockpitVoiceScreen;
import net.block_thunder.client.screen.FlightAudioScreen;
import net.block_thunder.client.screen.FlightKeysScreen;
import net.block_thunder.client.screen.LoadoutScreen;
import net.block_thunder.client.screen.TrainingScreen;
import net.block_thunder.client.view.Cockpit;
import net.block_thunder.client.view.FlightView;
import net.block_thunder.client.view.FlightZoom;
import net.block_thunder.client.world.ChunkRecovery;
import net.block_thunder.config.FlightConfig;
import net.block_thunder.config.RadarStyle;
import net.block_thunder.network.FlightNetwork;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;
import net.block_thunder.client.input.FlightBindings.Action;
import net.block_thunder.client.input.FlightBindings.Kind;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.screens.options.controls.ControlsScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.*;

import static net.block_thunder.network.FlightNetwork.*;

@EventBusSubscriber(modid = BlockThunder.ID, value = Dist.CLIENT)
public final class FlightClient {
    private static final Set<Key> pressed=new LinkedHashSet<>();
    private static final EnumSet<Action> held=EnumSet.noneOf(Action.class);
    private static boolean centerTap;
    private static long lastTap=-1;
    private static int pending,pendingCursor;
    private static Aircraft previousAircraft;
    private static int sentPauseSpeed;
    private static int abandonTicks;
    public static int abandonTicks() { return abandonTicks; }
    private static CameraType previousCamera;
    private static long lastTime = -1;
    private static FlightEffects.Tone alarm,lockTone;
    private static final VoiceWarnings voice=new VoiceWarnings();
    private static int mslStart = -1;
    public static final ReceiverContacts receiver=new ReceiverContacts();

    public static boolean newSignal(Warning warning, int now) {
        return receiver.fresh(warning.id(),now);
    }

    // Start bright, then flash twice a second on the local clock even between status packets.
    public static boolean mslVisible(Aircraft craft) {
        return mslStart < 0 || (craft.tickCount - mslStart) % 10 < 5;
    }
    private static boolean preview;
    private static int dispenserMode=FLARE|CHAFF;
    public static boolean preview() { return preview; }
    public static int dispenserMode() { return dispenserMode; }

    @SubscribeEvent static void soundOptions(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof net.minecraft.client.gui.screens.options.SoundOptionsScreen parent)) return;
        for (var child:event.getListenersList()) if (child instanceof OptionsList list) {
            list.addSmall(Button.builder(Component.translatable("block_thunder.audio.title"),
                b->Minecraft.getInstance().setScreen(new FlightAudioScreen(parent))).width(310).build(),null);
            return;
        }
    }

    @SubscribeEvent static void controls(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof ControlsScreen parent)) return;
        for (var child:event.getListenersList()) if (child instanceof OptionsList list) {
            list.addSmall(Button.builder(Component.translatable("block_thunder.keys.title"),
                b->Minecraft.getInstance().setScreen(new FlightKeysScreen(parent))).width(310).build(),null);
            list.addSmall(Button.builder(Component.translatable("block_thunder.voice.title"),
                b->Minecraft.getInstance().setScreen(new CockpitVoiceScreen(parent))).width(310).build(),null);
            return;
        }
    }

    @EventBusSubscriber(modid = BlockThunder.ID, value = Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent static void setup(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent event) {
            var container=ModList.get().getModContainerById(BlockThunder.ID).orElseThrow();
            container.registerExtensionPoint(IConfigScreenFactory.class, (mod,parent)->{
                if(ModList.get().isLoaded("create")) {
                    try {
                        return Class.forName("net.createmod.catnip.config.ui.BaseConfigScreen")
                            .asSubclass(Screen.class).getConstructor(Screen.class,String.class)
                            .newInstance(parent,BlockThunder.ID);
                    } catch(ReflectiveOperationException | LinkageError ex) {
                        com.mojang.logging.LogUtils.getLogger().warn("Unable to open Create config, using NeoForge",ex);
                    }
                }
                return new ConfigurationScreen(mod,parent);
            });
        }
        @SubscribeEvent static void atmosphere(RegisterShadersEvent event) throws java.io.IOException {
            Plumes.register(event);
            AirframeLighting.register(event);
            FlightHud.register(event);
        }
        @SubscribeEvent static void keys(RegisterKeyMappingsEvent event) {
            // Read the previous options before vanilla drops obsolete mappings on save.
            FlightBindings.load();
        }
        @SubscribeEvent static void renderers(EntityRenderersEvent.RegisterRenderers event) {
            for (Airframe frame : Airframe.values()) event.registerEntityRenderer(BlockThunder.type(frame), AircraftRenderer::new);
        }
        @SubscribeEvent static void reload(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener)AircraftRenderer::reload);
        }
        @SubscribeEvent static void hud(RegisterGuiLayersEvent event) {
            event.registerAboveAll(BlockThunder.id("instruments"), FlightHud::draw);
        }
    }

    public static boolean recording(Minecraft mc) {
        return mc.screen instanceof FlightKeysScreen screen && screen.recording();
    }

    public static boolean piloting(Minecraft mc) {
        return mc.screen == null && mc.player != null && mc.player.getVehicle() instanceof Aircraft;
    }

    // Never dispatch a flight key through the shared map. In particular Q, E
    // and Shift must not queue a drop, open the inventory or dismount.
    private static void cancelAbandon(Minecraft mc) {
        if(abandonTicks>0 && mc.player!=null && mc.player.getVehicle()==previousAircraft
                && previousAircraft!=null && mc.getConnection()!=null)
            PacketDistributor.sendToServer(new FlightNetwork.Input(0,0,0,CANCEL_ABANDON));
        abandonTicks=0;
    }

    private static void resetInputs() {
        MissileCamera.release();
        pressed.clear();
        held.clear();
        abandonTicks=0;
        centerTap=false;
        lastTap=-1;
        pending=pendingCursor=0;
    }

    public static int radarAxis(Action positive,Action negative) {
        return (held.contains(positive)?1:0)-(held.contains(negative)?1:0);
    }

    public static boolean freeLook() { return held.contains(Action.FREE_LOOK); }

    // Resolve once on key down. Releasing a prefix cannot suddenly re-enable
    // the underlying flight axis or dispatch a second action.
    private static boolean input(Minecraft mc,Key physical,boolean down) {
        Key k=FlightBindings.canonical(physical);
        if (!down) {
            pressed.remove(physical);
            if (isHeld(k)) return true;
            held.removeIf(a->{
                var b=FlightBindings.get(a);
                return k.equals(b.prefix()) || k.equals(b.main());
            });
            if(!held.contains(Action.BAIL_OUT))cancelAbandon(mc);
            if(!held.contains(Action.MISSILE_VIEW)) MissileCamera.release();
            var center=FlightBindings.get(Action.RECENTER);
            if (centerTap && k.equals(center.main())) {
                centerTap=false;
                long now=net.minecraft.Util.getMillis();
                if (lastTap>=0 && now-lastTap<=300) {
                    pending|=CENTER;
                    lastTap=-1;
                } else lastTap=now;
            }
            return true;
        }
        if (pressed.contains(physical)) return true;
        boolean duplicate=isHeld(k);
        pressed.add(physical);
        if (duplicate) return true;
        Action match=null;
        boolean prefix=false;
        for (Action a:Action.values()) {
            var b=FlightBindings.get(a);
            if (k.equals(b.prefix())) prefix=true;
            if (!k.equals(b.main())) continue;
            if (b.prefix()==null) match=a;
            else if (isHeld(b.prefix())) { match=a; break; }
        }
        if (match==null) return prefix;
        if (match==Action.GUN && !(mc.player.getVehicle() instanceof Aircraft jet && jet.hasCannon()))
            return true;
        if (match!=Action.RECENTER) {
            centerTap=false;
            lastTap=-1;
        }
        switch (match.kind) {
            case DOUBLE -> centerTap=true;
            case PRESS -> pending|=match.mask;
            case AUX_PRESS -> pendingCursor|=match.mask;
            case DISPENSE -> {
                dispenserMode=match.mask;
                if (dispenserMode==FLARE && mc.player.getVehicle() instanceof Aircraft a && a.flares()==0)
                    dispenserMode=CHAFF;
                pendingCursor|=dispenserMode;
            }
            case HOLD, SLEW, DISTANCE -> {
                held.add(match);
                if(match==Action.MISSILE_VIEW && mc.player.getVehicle() instanceof Aircraft plane)
                    MissileCamera.update(plane,status(plane));
                if (match==Action.GUN) pending|=CANNON_TAP;
                if (match.kind==Kind.SLEW) pending|=match.mask;
                if (match.kind==Kind.DISTANCE) pendingCursor|=match.mask;
            }
            case LOCAL -> {
                if(match==Action.TRAINING && mc.player.getVehicle() instanceof Aircraft craft) {
                    if(mc.getConnection()!=null && mc.getConnection().hasChannel(Training.TYPE)) {
                        // Releases while a screen is open go to the screen, not the pilot.
                        resetInputs();
                        mc.setScreen(new TrainingScreen(craft));
                    }
                    else mc.gui.setOverlayMessage(Component.translatable("training.block_thunder.unavailable"),false);
                }
                if (match==Action.CONFIGURE && mc.player.getVehicle() instanceof Aircraft craft) {
                    if (craft.parked()) mc.setScreen(new LoadoutScreen(craft));
                    else mc.gui.setOverlayMessage(Component.translatable("hud.block_thunder.park_first"),false);
                }
                if (match==Action.STYLE) RadarStyle.toggle();
                if (match==Action.TOGGLE_GUI) mc.options.hideGui=!mc.options.hideGui;
                if (match==Action.PREVIEW) preview=!preview;
            }
        }
        return true;
    }

    private static boolean isHeld(Key key) {
        for (Key k:pressed) if (key.equals(FlightBindings.canonical(k))) return true;
        return false;
    }

    public static void keyboard(Minecraft mc, int code, int scan, int action) {
        if (action==GLFW.GLFW_REPEAT) return;
        if (input(mc,InputConstants.getKey(code,scan),action==GLFW.GLFW_PRESS)) return;
        // If the pilot rebound the alternate radar shortcut, free F1 works as on foot.
        if(code==GLFW.GLFW_KEY_F1) {
            mc.options.hideGui=!mc.options.hideGui;
            return;
        }
        if (!MissileCamera.active() && mc.options.keyTogglePerspective.matches(code,scan)) {
            CameraType prior = mc.options.getCameraType();
            mc.options.setCameraType(prior.cycle());
            if (prior.isFirstPerson() != mc.options.getCameraType().isFirstPerson())
                mc.gameRenderer.checkEntityPostEffect(mc.options.getCameraType().isFirstPerson() ? mc.getCameraEntity() : null);
            mc.levelRenderer.needsUpdate();
        }
    }

    @SubscribeEvent static void scroll(InputEvent.MouseScrollingEvent event) {
        var mc=Minecraft.getInstance();
        if(!piloting(mc))return;
        event.setCanceled(true);
        if(MissileCamera.active()) { MissileCamera.scroll(event.getScrollDeltaY()); return; }
        FlightZoom.scroll(mc.options.getCameraType(),event.getScrollDeltaY());
    }

    @SubscribeEvent static void fov(ViewportEvent.ComputeFov event) {
        var mc=Minecraft.getInstance();
        if(event.usedConfiguredFov() && mc.player!=null && mc.player.getVehicle() instanceof Aircraft
                && mc.getCameraEntity()==mc.player && CombatVisuals.follow()==null && !MissileCamera.active())
            event.setFOV(FlightZoom.fov(mc.options.getCameraType(),event.getFOV(),event.getPartialTick()));
    }

    @SubscribeEvent static void mouse(InputEvent.MouseButton.Pre event) {
        Minecraft mc=Minecraft.getInstance();
        if(!piloting(mc)) return;
        Key key=FlightBindings.mouse(event.getButton());
        boolean bound=false;
        for (Action a:Action.values()) {
            var b=FlightBindings.get(a);
            if (key.equals(b.main()) || key.equals(b.prefix())) { bound=true; break; }
        }
        if (!bound) return;
        event.setCanceled(true);
        input(mc,key,event.getAction()==GLFW.GLFW_PRESS);
    }

    private static final Map<UUID,Aircraft> aircraftById=new HashMap<>();
    public static Aircraft tracked(UUID id) {
        var a=aircraftById.get(id);
        var level=Minecraft.getInstance().level;
        return a!=null && !a.isRemoved() && level!=null && level.getEntity(a.getId())==a ? a:null;
    }
    @SubscribeEvent static void joined(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if(event.getLevel().isClientSide() && event.getEntity() instanceof Aircraft a)
            aircraftById.put(a.getUUID(),a);
    }
    @SubscribeEvent static void left(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        if(event.getLevel().isClientSide() && event.getEntity() instanceof Aircraft a)
            aircraftById.remove(a.getUUID(),a);
    }
    @SubscribeEvent static void unload(net.neoforged.neoforge.event.level.LevelEvent.Unload event) {
        if(!event.getLevel().isClientSide())return;
        aircraftById.clear();
        AircraftRenderer.endFrame();
        FlightNetwork.ClientInbox.engines=null;
        FlightNetwork.ClientInbox.events.clear();
        net.block_thunder.client.hud.FlightMessages.clear();
        SoundPropagation.clear();
        GroundAudio.clear(Minecraft.getInstance());
        RemoteJetAudio.clear(Minecraft.getInstance());
        FlightNetwork.ClientInbox.moving=FlightNetwork.ClientInbox.parked=null;
        ChunkRecovery.reset();
    }

    @SubscribeEvent static void logout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        aircraftById.clear();
        ChunkRecovery.reset();
        ReceiverDial.release();
        resetInputs();
        FlightNetwork.ClientInbox.atmosphere=null;
        FlightNetwork.ClientInbox.moving=FlightNetwork.ClientInbox.parked=null;
        FlightNetwork.ClientInbox.engines=null;
        FlightNetwork.ClientInbox.events.clear();
        net.block_thunder.client.hud.FlightMessages.clear();
        SoundPropagation.clear();
        GroundAudio.clear(Minecraft.getInstance());
        RemoteJetAudio.clear(Minecraft.getInstance());
    }

    @SubscribeEvent static void selectMusic(SelectMusicEvent event) {
        FlightMusic.select(Minecraft.getInstance(),event);
    }

    @SubscribeEvent static void movement(MovementInputUpdateEvent event) {
        if (!(event.getEntity().getVehicle() instanceof Aircraft)) return;
        var input = event.getInput();
        input.shiftKeyDown = input.jumping = input.up = input.down = input.left = input.right = false;
        input.leftImpulse = input.forwardImpulse = 0;
    }

    @SubscribeEvent static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        Aircraft craft = player != null && player.getVehicle() instanceof Aircraft plane ? plane : null;
        ChunkRecovery.tick(mc,craft);
        int buttons=pending, cursor=pendingCursor;
        pending=pendingCursor=0;
        if (craft != previousAircraft) {
            KeyMapping.releaseAll();
            resetInputs();
            buttons=cursor=0;
            FlightNetwork.ClientInbox.latest = null;
            Cockpit.reset(craft);
            RadarMotion.reset();
            FlightEffects.clear(mc);
            resetReceiver(mc);
            voice.clear(mc);
            receiver.clear();
            JetAudio.INSTANCE.clear(mc);
            preview = false;
            dispenserMode=FLARE|CHAFF;
            if (craft != null) {
                if (previousAircraft == null) previousCamera = mc.options.getCameraType();
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                mc.gui.setOverlayMessage(net.minecraft.network.chat.Component.translatable("mount.onboard", FlightBindings.get(Action.LEAVE).display()),false);
                player.setYRot(craft.getYRot());
                player.setXRot(craft.getXRot());
            } else if (previousCamera != null) {
                mc.options.setCameraType(previousCamera);
                previousCamera = null;
            }
            previousAircraft = craft;
            sentPauseSpeed=0;
        }
        if(craft!=null && craft.getFirstPassenger()==player) {
            int kmh=FlightConfig.CHUNK_PAUSE_SPEED.get();
            if(kmh!=sentPauseSpeed) {
                PacketDistributor.sendToServer(new StreamPreference(craft.getId(),kmh));
                sentPauseSpeed=kmh;
            }
        }
        if (craft!=null && (mc.screen!=null || !mc.isWindowActive())) {
            cancelAbandon(mc);
            resetInputs();
            buttons=cursor=0;
        }
        SoundPropagation.tick(mc);
        if (!mc.isPaused()) RemoteJetAudio.tick(mc,craft);
        CombatVisuals.tick(mc);
        if(!mc.isPaused()) GroundAudio.tick(mc,aircraftById.values());
        if(player!=null && !mc.isPaused() && !player.isPassenger() && !player.onGround()
                && !player.isInWater() && !player.isFallFlying() && !player.getAbilities().flying
                && player.getDeltaMovement().y < -EjectionPath.DESCENT
                && CombatVisuals.parachuting(player)) {
            // Vanilla slow falling still accelerates. Keep an open canopy at
            // its terminal descent rate and preserve horizontal steering.
            var delta=player.getDeltaMovement();
            player.setDeltaMovement(delta.x,-EjectionPath.DESCENT,delta.z);
        }
        var state = craft==null ? null : status(craft);
        if (craft!=null && player.isAlive() && craft.isAlive() && held.contains(Action.MISSILE_VIEW)
            && mc.getCameraEntity()==player && CombatVisuals.follow()==null) MissileCamera.update(craft,state);
        else MissileCamera.release();
        TrailClouds.tick(mc,craft,state);
        if (player!=null && !mc.isPaused()) FlightEffects.tickFeedback(mc,craft,voice);
        if (craft == null || mc.isPaused()) {
            if (lastTime != -1) {
                resetReceiver(mc);
                voice.silence(mc);
            }
            return;
        }
        if(held.contains(Action.BAIL_OUT)) {
            cursor|=ABANDON;
            abandonTicks=Math.min(craft.abandonDuration(),abandonTicks+1);
        } else abandonTicks=0;
        if(craft.wrecked()) {
            voice.silence(mc);
            resetReceiver(mc);
            JetAudio.INSTANCE.clear(mc);
            PacketDistributor.sendToServer(new FlightNetwork.Input(0,0,buttons&EXIT,cursor&ABANDON));
            return;
        }
        FlightZoom.tick(mc.options.getCameraType());
        JetAudio.INSTANCE.update(mc,craft);
        if (mc.screen == null) {
            for (Action a:held) {
                if (a.kind==Kind.DISTANCE || a==Action.BAIL_OUT) cursor|=a.mask;
                else buttons|=a.mask;
            }
            if ((buttons&CANNON)!=0) buttons&=~CANNON_TAP;
            PacketDistributor.sendToServer(Cockpit.input(craft,player,mc.options.getCameraType(),buttons,cursor));
        } else {
            // Clear held axes immediately on dedicated servers, where opening a
            // menu does not pause the simulation or wait for input to expire.
            PacketDistributor.sendToServer(new FlightNetwork.Input(craft.getYRot(),craft.getXRot(),0));
        }
        FlightEffects.tick(mc,craft,state);
        if (state == null) {
            RadarMotion.reset();
            resetReceiver(mc);
            voice.silence(mc);
            return;
        }
        if(state.mode()==OFF) RadarMotion.reset();
        voice.tick(mc,state.warnings(),FlightEffects.seatLoad(craft),craft,state);
        // Client world time is periodically corrected. A backwards correction
        // must not restart the alarm for the same incoming missile.
        var audio=AudioMix.receiver(craft.airframe());
        if(lockTone!=null && lockTone.sound!=audio.lock().get())stopLock(mc);
        if(alarm!=null && alarm.sound!=audio.incoming().get())stopAlarm(mc);
        long time = state.tick();
        if (time > lastTime) {
            lastTime = time;
            var pulse=receiver.update(state.warnings(),time,craft.tickCount);
            if (pulse!=ReceiverContacts.Pulse.NONE) {
                FlightEffects.local(mc,(pulse==ReceiverContacts.Pulse.SPECIAL?audio.special():audio.scan()).get(),.36f);
            }
        }
        // Urgent warnings use the live report, even between ordinary search samples.
        boolean incoming = false, locked=false;
        for (var threat : state.warnings()) {
            if (threat.launchAlarm()) incoming=true;
            else if (threat.type()==Source.LOCK) locked=true;
        }
        if (!locked || incoming || lockTone!=null && !mc.getSoundManager().isActive(lockTone)) stopLock(mc);
        if (locked && !incoming && lockTone==null && FlightEffects.canPlayLoops(mc)) {
            lockTone=new FlightEffects.Tone(audio.lock().get(),.46f);
            mc.getSoundManager().play(lockTone);
        }
        if (!incoming) stopAlarm(mc);
        else {
            if (mslStart<0) mslStart=craft.tickCount;
            if (alarm!=null && !mc.getSoundManager().isActive(alarm)) {alarm.cancel(mc);alarm=null;}
            if (alarm!=null || !FlightEffects.canPlayLoops(mc)) return;
            alarm = new FlightEffects.Tone(audio.incoming().get(),.48f);
            mc.getSoundManager().play(alarm);
        }
    }

    private static void stopLock(Minecraft mc) {
        if (lockTone!=null) lockTone.cancel(mc);
        lockTone=null;
    }
    private static void stopAlarm(Minecraft mc) {
        if (alarm != null) alarm.cancel(mc);
        alarm = null;
        mslStart = -1;
    }

    private static void resetReceiver(Minecraft mc) {
        stopAlarm(mc);
        stopLock(mc);
        lastTime = -1;
    }

    public record Replay(net.minecraft.world.phys.Vec3 position, float yaw, float pitch) {}
    public static Replay replay(float pt) {
        Wreckage body=CombatVisuals.follow();
        if(body==null)return MissileCamera.view(pt);
        double age=body.age(pt);
        var angles=body.view(age);
        return new Replay(body.camera(age),angles.yaw(),angles.pitch());
    }
    public static boolean skipReplay(int key) {
        if(CombatVisuals.follow()==null || key!=GLFW.GLFW_KEY_RIGHT_CONTROL && key!=GLFW.GLFW_KEY_SPACE)return false;
        if(Minecraft.getInstance().player.getVehicle() instanceof Aircraft a && a.wrecked())
            PacketDistributor.sendToServer(new FlightNetwork.Input(0,0,EXIT));
        CombatVisuals.skip();
        return true;
    }

    @SubscribeEvent static void layer(RenderGuiLayerEvent.Pre event) {
        var player = Minecraft.getInstance().player;
        if (player == null || CombatVisuals.follow()==null && !(player.getVehicle() instanceof Aircraft)) return;
        var name = event.getName();
        if (name.equals(VanillaGuiLayers.CROSSHAIR) || name.equals(VanillaGuiLayers.HOTBAR)
            || name.equals(VanillaGuiLayers.SELECTED_ITEM_NAME) || name.equals(VanillaGuiLayers.EXPERIENCE_BAR)
            || name.equals(VanillaGuiLayers.EXPERIENCE_LEVEL)) event.setCanceled(true);
    }

    public static boolean cockpitPass() {
        return PilotRenderer.cockpitPass();
    }
    public static boolean hidePilotHead() {
        return PilotRenderer.hidePilotHead();
    }
    public static boolean ejectionView(net.minecraft.world.entity.Entity rider) {
        return CombatVisuals.parachuting(rider);
    }
    public static boolean seatPass(net.minecraft.world.entity.Entity rider) {
        return PilotRenderer.seatPass(rider);
    }
    @SubscribeEvent static void pilotName(RenderNameTagEvent event) {
        if(seatPass(event.getEntity()) || event.getEntity().getVehicle() instanceof Aircraft)
            event.setCanRender(net.neoforged.neoforge.common.util.TriState.FALSE);
    }

    @SubscribeEvent static void hand(RenderHandEvent event) {
        var player = Minecraft.getInstance().player;
        if (CombatVisuals.follow()!=null || player != null && player.getVehicle() instanceof Aircraft) event.setCanceled(true);
    }

    @SubscribeEvent static void camera(CalculateDetachedCameraDistanceEvent event) {
        if (event.getCamera().getEntity() instanceof net.minecraft.world.entity.player.Player player
            && player.getVehicle() instanceof Aircraft craft) event.setDistance(Cockpit.distance(craft));
    }

    @SubscribeEvent static void angles(ViewportEvent.ComputeCameraAngles event) {
        if (!(event.getCamera().getEntity() instanceof net.minecraft.client.player.LocalPlayer player)
            || !(player.getVehicle() instanceof Aircraft craft)) return;
        if (MissileCamera.active() || CombatVisuals.follow()!=null) return;
        if (!event.getCamera().isDetached()) {
            Cockpit.angles(event,craft,player);
        } else if (Minecraft.getInstance().options.getCameraType() == CameraType.THIRD_PERSON_BACK) {
            Cockpit.chase(event,craft);
        }
    }

    @SubscribeEvent static void frame(RenderFrameEvent.Pre event) {
        AircraftRenderer.beginFrame();
    }

    @SubscribeEvent static void finishFrame(RenderFrameEvent.Post event) {
        AircraftRenderer.endFrame();
    }

    @SubscribeEvent static void world(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES && !PlumePass.shadow())
            FlightView.render(event);
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) PlumePass.draw(event);
    }

    @SubscribeEvent(priority=net.neoforged.bus.api.EventPriority.LOWEST)
    static void afterWorld(RenderLevelStageEvent event) {
        if(event.getStage()==RenderLevelStageEvent.Stage.AFTER_LEVEL && !PlumePass.shadow())
            AircraftRenderer.endFrame();
    }

    public static Status status(Aircraft craft) {
        var latest = FlightNetwork.ClientInbox.latest;
        return latest != null && latest.aircraftId() == craft.getId()
            && Math.abs(craft.level().getGameTime() - latest.tick()) < 30 ? latest : null;
    }
}
