package net.block_thunder.client.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;
import com.mojang.logging.LogUtils;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static net.block_thunder.network.FlightNetwork.*;
import static net.block_thunder.client.input.FlightBindings.Group.*;
import static net.block_thunder.client.input.FlightBindings.Kind.*;
import static org.lwjgl.glfw.GLFW.*;

/** Client-only controls. A chord is ordered: hold the prefix, then press the main key. */
public final class FlightBindings {
    public enum Group { COMBAT, FLIGHT, RADAR_PANEL, CURSOR }
    public enum Kind { PRESS, AUX_PRESS, HOLD, SLEW, DISTANCE, DISPENSE, DOUBLE, LOCAL }

    static Key key(int code) { return InputConstants.Type.KEYSYM.getOrCreate(code); }
    public static Key mouse(int button) { return InputConstants.Type.MOUSE.getOrCreate(button); }
    public static Key canonical(Key k) { return key(GLFW_KEY_RIGHT_ALT).equals(k) ? key(GLFW_KEY_LEFT_ALT) : k; }
    public static Component label(Key k) {
        if (k.equals(key(GLFW_KEY_LEFT_ALT))) return Component.literal("Alt");
        if (k.equals(key(GLFW_KEY_GRAVE_ACCENT))) return Component.literal("\u0060");
        return k.getDisplayName();
    }
    public record Binding(Key prefix, Key main) {
        public Binding {
            prefix=canonical(prefix);
            main=canonical(main);
            if (invalid(main) || prefix!=null && (invalid(prefix) || prefix.equals(main)))
                throw new IllegalArgumentException("Invalid flight binding");
        }
        private static boolean invalid(Key k) {
            return k==null || k.equals(InputConstants.UNKNOWN) || k.equals(key(GLFW_KEY_ESCAPE));
        }
        public Component display() {
            return prefix==null ? label(main) : label(prefix).copy().append(" + ").append(label(main));
        }
        String encode() { return (prefix==null ? "" : prefix.getName()+"+") + main.getName(); }
        static Binding parse(String value) {
            String[] keys=value.split("\\+",2);
            return new Binding(keys.length==2 ? InputConstants.getKey(keys[0]) : null,
                InputConstants.getKey(keys[keys.length-1]));
        }
    }
    private static Binding single(int code) { return new Binding(null,key(code)); }
    private static Binding button(int code) { return new Binding(null,mouse(code)); }
    private static Binding alt(int code) { return new Binding(key(GLFW_KEY_LEFT_ALT),key(code)); }
    private static Binding radar(int code) { return new Binding(mouse(GLFW_MOUSE_BUTTON_5),key(code)); }

    public enum Action {
        SELECT(COMBAT,"cycle",PRESS,CYCLE,radar(GLFW_KEY_GRAVE_ACCENT)),
        ACQUIRE(COMBAT,"acquire",PRESS,LOCK,button(GLFW_MOUSE_BUTTON_4)),
        FOIL(COMBAT,"chaff",DISPENSE,CHAFF,button(GLFW_MOUSE_BUTTON_MIDDLE)),
        HEAT(COMBAT,"flare",DISPENSE,FLARE,alt(GLFW_KEY_Q)),
        MIXED(COMBAT,"mixed",DISPENSE,FLARE|CHAFF,alt(GLFW_KEY_E)),
        CANCEL(COMBAT,"unlock",PRESS,UNLOCK,single(GLFW_KEY_Z)),
        CHANGE(COMBAT,"weapon",PRESS,WEAPON,single(GLFW_KEY_Y)),
        LAUNCH(COMBAT,"seeker_fire",PRESS,FIRE,single(GLFW_KEY_SPACE)),
        MISSILE_VIEW(COMBAT,"missile_view",HOLD,0,single(GLFW_KEY_U)),
        GUN(COMBAT,"cannon",HOLD,CANNON,button(GLFW_MOUSE_BUTTON_LEFT)),
        PREVIEW(COMBAT,"preview",LOCAL,0,single(GLFW_KEY_CAPS_LOCK)),

        NOSE_DOWN(FLIGHT,"pitch_down",HOLD,PITCH_DOWN,single(GLFW_KEY_W)),
        NOSE_UP(FLIGHT,"pitch_up",HOLD,PITCH_UP,single(GLFW_KEY_S)),
        ROLL_LEFT(FLIGHT,"bank_left",HOLD,BANK_LEFT,single(GLFW_KEY_A)),
        ROLL_RIGHT(FLIGHT,"bank_right",HOLD,BANK_RIGHT,single(GLFW_KEY_D)),
        RUDDER_LEFT(FLIGHT,"yaw_left",HOLD,YAW_LEFT,single(GLFW_KEY_Q)),
        RUDDER_RIGHT(FLIGHT,"yaw_right",HOLD,YAW_RIGHT,single(GLFW_KEY_E)),
        FASTER(FLIGHT,"power_up",HOLD,THROTTLE_UP,single(GLFW_KEY_LEFT_SHIFT)),
        SLOWER(FLIGHT,"power_down",HOLD,THROTTLE_DOWN,single(GLFW_KEY_LEFT_CONTROL)),
        WHEEL_BRAKE(FLIGHT,"wheel_brake",HOLD,BRAKE,single(GLFW_KEY_B)),
        MANEUVER(FLIGHT,"maneuver",AUX_PRESS,MANEUVER_TOGGLE,single(GLFW_KEY_GRAVE_ACCENT)),
        CONFIGURE(COMBAT,"configure",LOCAL,0,single(GLFW_KEY_L)),
        TRAINING(COMBAT,"training",LOCAL,0,alt(GLFW_KEY_T)),
        AIRBRAKE(FLIGHT,"speed_brake",AUX_PRESS,AIRBRAKE_TOGGLE,single(GLFW_KEY_H)),
        LANDING_GEAR(FLIGHT,"gear",PRESS,GEAR,single(GLFW_KEY_G)),
        FREE_LOOK(FLIGHT,"look",HOLD,LOOK,single(GLFW_KEY_C)),
        TOGGLE_GUI(FLIGHT,"toggle_gui",LOCAL,0,alt(GLFW_KEY_F1)),
        BAIL_OUT(FLIGHT,"abandon",HOLD,ABANDON,single(GLFW_KEY_J)),
        LEAVE(FLIGHT,"exit",PRESS,EXIT,single(GLFW_KEY_RIGHT_CONTROL)),

        SEARCH_TOGGLE(RADAR_PANEL,"toggle_search",PRESS,RADAR,alt(GLFW_KEY_R)),
        CLOSE(RADAR_PANEL,"combat_range",PRESS,CLOSE_MODE,single(GLFW_KEY_4)),
        LONG_RANGE(RADAR_PANEL,"sensor_mode",PRESS,MODE,single(GLFW_KEY_5)),
        TYPE(RADAR_PANEL,"sensor_type",PRESS,SENSOR,single(GLFW_KEY_6)),
        PATTERN(RADAR_PANEL,"search_pattern",PRESS,ARC,single(GLFW_KEY_7)),
        PATTERN_ALT(RADAR_PANEL,"search_pattern_alt",PRESS,ARC,single(GLFW_KEY_F1)),
        SCALE(RADAR_PANEL,"display_scale",PRESS,RANGE,single(GLFW_KEY_8)),
        FRIENDS(RADAR_PANEL,"iff",PRESS,IFF,single(GLFW_KEY_DELETE)),
        STYLE(RADAR_PANEL,"radar_style",LOCAL,0,single(GLFW_KEY_K)),

        HORIZONTAL_LEFT(CURSOR,"cursor_left",SLEW,LEFT,radar(GLFW_KEY_A)),
        HORIZONTAL_RIGHT(CURSOR,"cursor_right",SLEW,RIGHT,radar(GLFW_KEY_D)),
        MORE(CURSOR,"cursor_far",DISTANCE,FARTHER,radar(GLFW_KEY_W)),
        LESS(CURSOR,"cursor_near",DISTANCE,NEARER,radar(GLFW_KEY_S)),
        HIGHER(CURSOR,"cursor_up",SLEW,UP,radar(GLFW_KEY_TAB)),
        LOWER(CURSOR,"cursor_down",SLEW,DOWN,radar(GLFW_KEY_CAPS_LOCK)),
        CHANNEL(CURSOR,"sensor_group",PRESS,GROUP,radar(GLFW_KEY_LEFT_CONTROL)),
        RECENTER(CURSOR,"radar_modifier",DOUBLE,CENTER,button(GLFW_MOUSE_BUTTON_5));

        public final Group group;
        final String id;
        public final Kind kind;
        public final int mask;
        public final Binding original;

        Action(Group group,String id,Kind kind,int mask,Binding original) {
            this.group=group;
            this.id=id;
            this.kind=kind;
            this.mask=mask;
            this.original=original;
        }
        public Component title() { return Component.translatable("key.block_thunder."+id); }
    }

    private static final Path FILE=FMLPaths.CONFIGDIR.get().resolve(net.block_thunder.BlockThunder.ID+"-keys.properties");
    private static EnumMap<Action,Binding> bindings;
    public static Binding get(Action a) { return bindings.get(a); }
    public static EnumMap<Action,Binding> copy() { return new EnumMap<>(bindings); }

    // Never fire a single action just because the pilot has pressed a chord prefix.
    public static Action conflict(Map<Action,Binding> map,Action a) {
        Binding b=map.get(a);
        for (var item:map.entrySet()) {
            if (item.getKey()==a) continue;
            Binding other=item.getValue();
            if (b.equals(other) ||
                    b.prefix==null && a.kind!=DOUBLE && b.main.equals(other.prefix) ||
                    other.prefix==null && item.getKey().kind!=DOUBLE && other.main.equals(b.prefix))
                return item.getKey();
        }
        return null;
    }

    public static void load() {
        bindings=new EnumMap<>(Action.class);
        for (Action a:Action.values()) bindings.put(a,a.original);
        try {
            if (!Files.isRegularFile(FILE)) {
                importLegacy();
                if (!save(bindings)) LogUtils.getLogger().warn("Could not initialize {}",FILE);
                return;
            }
            Properties saved=new Properties();
            try (var reader=Files.newBufferedReader(FILE)) { saved.load(reader); }
            for (Action a:Action.values()) {
                String value=saved.getProperty(a.id);
                if (a==Action.WHEEL_BRAKE && value==null) value=saved.getProperty("airbrake");
                if (value==null) continue;
                try { bindings.put(a, Binding.parse(value)); }
                catch (RuntimeException ex) { LogUtils.getLogger().warn("Invalid flight binding for {}",a.id); }
            }
        } catch (IOException | IllegalArgumentException ex) {
            LogUtils.getLogger().warn("Could not read flight controls",ex);
        }
    }

    private static void importLegacy() throws IOException {
        Path old=FMLPaths.GAMEDIR.get().resolve("options.txt");
        if (!Files.isRegularFile(old)) return;
        var prior=new HashMap<String,Key>();
        for (String line:Files.readAllLines(old)) if (line.startsWith("key_key.airspace.")) {
            String[] fields=line.split(":",3);
            if (fields.length<2) continue;
            try {
                Key k=InputConstants.getKey(fields[1]);
                if (!Binding.invalid(k)) prior.put(fields[0].substring("key_key.airspace.".length()),k);
            } catch (RuntimeException ignored) { /* Obsolete key name. */ }
        }
        for (Action a:Action.values()) {
            // The old Alt+E/Q/X defaults are superseded by the new dispenser layout.
            if (a.kind==DISPENSE) continue;
            Key prefix=a.original.prefix;
            if (mouse(GLFW_MOUSE_BUTTON_5).equals(prefix)) prefix=prior.getOrDefault("radar_modifier",prefix);
            Key main=prior.getOrDefault(a==Action.WHEEL_BRAKE?"airbrake":a.id,a.original.main);
            if (!canonical(main).equals(canonical(prefix))) bindings.put(a,new Binding(prefix,main));
        }
    }

    public static boolean save(Map<Action,Binding> edits) {
        var data=new Properties();
        edits.forEach((a,b)->data.setProperty(a.id,b.encode()));
        try {
            Path tmp=FILE.resolveSibling(FILE.getFileName()+".tmp");
            try (var out=Files.newBufferedWriter(tmp)) { data.store(out,"Block Thunder flight controls"); }
            try { Files.move(tmp,FILE,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException ex) { Files.move(tmp,FILE,StandardCopyOption.REPLACE_EXISTING); }
            bindings.putAll(edits);
            return true;
        } catch (IOException ex) {
            LogUtils.getLogger().warn("Could not save flight controls to {}",FILE,ex);
            return false;
        }
    }
}
