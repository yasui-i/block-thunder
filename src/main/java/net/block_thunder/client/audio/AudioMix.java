package net.block_thunder.client.audio;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Airframe;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Locale;
import java.util.Properties;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.LoggerFactory;

/** Client-only Block Thunder gains, multiplied by the corresponding Minecraft channels. */
public final class AudioMix {
    public enum Channel {
        MASTER(100), WORLD_MUSIC(70), MENU_MUSIC(70), EFFECTS(100), OTHER_ENGINES(100), OWN_ENGINE(60),
        GUNS(100), RADIO(50,false), VIDEO_VOICE(50,false), VOICE_WARNING(100), RADAR_WARNING(100);

        public final int initial;
        public final boolean available;
        int value;
        Channel(int initial) { this(initial,true); }
        Channel(int initial, boolean available) { this.initial=value=initial; this.available=available; }
        public String key() { return name().toLowerCase(Locale.ROOT); }
    }

    private static boolean loaded, dirty, refresh;
    private static boolean aircraftTones, propagation=true;
    private static java.nio.file.Path file() {return FMLPaths.CONFIGDIR.get().resolve(BlockThunder.ID+"-audio.properties");}

    private static void load() {
        if (loaded) return;
        loaded=true;
        var file=file();
        if (!Files.isRegularFile(file)) return;
        var settings=new Properties();
        try (var input=Files.newInputStream(file)) {
            settings.load(input);
            propagation=Boolean.parseBoolean(settings.getProperty("sound_propagation","true"));
            aircraftTones=Boolean.parseBoolean(settings.getProperty("aircraft_rwr_tones","false"));
            for (var channel:Channel.values()) {
                if (channel==Channel.MASTER || !channel.available) continue;
                try { channel.value=Mth.clamp(Integer.parseInt(settings.getProperty(channel.key(),"")),0,100); }
                catch (NumberFormatException ignored) {}
            }
        } catch (IOException | IllegalArgumentException e) {
            LoggerFactory.getLogger(AudioMix.class).warn("Could not read Block Thunder audio options",e);
        }
    }

    public static boolean propagation() {
        load();
        return propagation;
    }

    public static void setPropagation(boolean enabled) {
        if(propagation()==enabled)return;
        propagation=enabled;
        dirty=true;
        SoundPropagation.clear();
        GroundAudio.clear(Minecraft.getInstance());
        RemoteJetAudio.resetAudio(Minecraft.getInstance());
    }

    public static boolean aircraftTones() {
        load();
        return aircraftTones;
    }

    public static void setAircraftTones(boolean enabled) {
        if (aircraftTones()==enabled) return;
        aircraftTones=enabled;
        dirty=true;
    }

    public static BlockThunder.ReceiverAudio receiver(Airframe frame) {
        return aircraftTones() && frame!=null ? BlockThunder.receiverAudio(frame) : BlockThunder.COMMON_RECEIVER;
    }

    public static int get(Channel channel) {
        load();
        return channel==Channel.MASTER
            ? (int)Math.round(Minecraft.getInstance().options.getSoundSourceVolume(SoundSource.MASTER)*100)
            : channel.value;
    }

    public static void set(Channel channel,int level) {
        if (!channel.available || get(channel)==level) return;
        if (channel==Channel.MASTER)
            Minecraft.getInstance().options.getSoundSourceOptionInstance(SoundSource.MASTER).set(level/100.0);
        else { channel.value=level; dirty=true; refresh=true; }
    }

    public static void save() {
        var mc=Minecraft.getInstance();
        mc.options.save();
        if (!dirty) return;
        var settings=new Properties();
        settings.setProperty("sound_propagation",Boolean.toString(propagation));
        settings.setProperty("aircraft_rwr_tones",Boolean.toString(aircraftTones));
        for (var channel:Channel.values())
            if (channel!=Channel.MASTER && channel.available) settings.setProperty(channel.key(),Integer.toString(channel.value));
        var file=file();
        try {
            Files.createDirectories(file.getParent());
            try (var output=Files.newOutputStream(file)) { settings.store(output,"Block Thunder sound mixer"); }
            dirty=false;
        } catch (IOException e) { LoggerFactory.getLogger(AudioMix.class).warn("Could not save Block Thunder audio options",e); }
    }

    public static boolean refresh() {
        boolean changed=refresh;
        refresh=false;
        return changed;
    }

    public static boolean applies(ResourceLocation id, SoundSource source) {
        return source==SoundSource.MUSIC || id.getNamespace().equals(BlockThunder.ID);
    }

    public static float gain(ResourceLocation id, SoundSource source) {
        var path=id.getPath();
        Channel channel;
        if (source==SoundSource.MUSIC)
            channel=Minecraft.getInstance().level==null?Channel.MENU_MUSIC:Channel.WORLD_MUSIC;
        else if (!id.getNamespace().equals(BlockThunder.ID)) return 1;
        else if (path.startsWith("remote_")) channel=Channel.OTHER_ENGINES;
        else if (path.startsWith("j16_engine_") || path.startsWith("jet_engine")) channel=Channel.OWN_ENGINE;
        else if (path.startsWith("cannon_")) channel=Channel.GUNS;
        else if (path.startsWith("vws_")) channel=Channel.VOICE_WARNING;
        else if (path.startsWith("rwr_") || path.contains("_rwr_") || path.equals("incoming")) channel=Channel.RADAR_WARNING;
        else channel=Channel.EFFECTS;
        return get(channel)/100f;
    }

    private AudioMix() {}
}
