package net.block_thunder.client.hud;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.client.FlightClient;
import net.block_thunder.client.audio.FlightEffects;
import net.block_thunder.client.input.FlightBindings;
import net.block_thunder.client.replay.MissileCamera;
import net.block_thunder.client.view.FlightView;
import net.block_thunder.network.FlightNetwork;

import net.block_thunder.network.FlightNetwork.Cue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.RenderStateShard;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.util.Mth;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Locale;

import static net.block_thunder.client.hud.FlightHud.tr;

/** Short-lived local notices, independent of changes in the tracked contact and radar power. */
public final class FlightMessages extends DisplayInk {
    static final float ATLAS_HEIGHT = 784f;
    // The default text pipeline forces nearest sampling even for a blurred texture.
    // Keep linear filtering confined to our recorded HUD, including non-integer scales.
    static final RenderType EURO = instrumentText("euro_text");
    static final RenderType EXTRA = instrumentText("loadout_text");
    static final RenderType TEXT = instrumentText("flight_text");
    private static final RenderType PROMPTS=instrumentText("flight_prompts");

    static RenderType instrumentText(String name) {
        return RenderType.create("block_thunder_"+name,
            DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP, VertexFormat.Mode.QUADS, 16384,
            RenderType.CompositeState.builder()
                .setShaderState(new RenderStateShard.ShaderStateShard(()->FlightHud.instrumentShader))
                .setTextureState(new RenderStateShard.TextureStateShard(texture(name),true,false))
                .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                .setLightmapState(RenderStateShard.LIGHTMAP).createCompositeState(false));
    }
    private static final String NUMERIC = "0123456789./kmh()-AIM%B";
    private static final String WIDE = "左右米霹雳";
    private static final String[] SEEKER_LABEL = {"seeker_on","seeker_search","seeker_off","seeker_track"};
    private static final ArrayDeque<Integer> sounds = new ArrayDeque<>();
    private static int clock, impact = -100;
    private enum Line { WEAPON, SEEKER, GEAR, BRAKE, FLAPS, MODE }
    private enum Notice {
        NEED_RADAR(Line.SEEKER,"radar_required"), GEAR_DOWN(Line.GEAR,"gear_down"), GEAR_UP(Line.GEAR,"gear_up"),
        BRAKE_OPEN(Line.BRAKE,"brake_open"), BRAKE_CLOSED(Line.BRAKE,"brake_closed"),
        FLAPS_TAKEOFF(Line.FLAPS,"flaps_takeoff"), FLAPS_UP(Line.FLAPS,"flaps_up"),
        SELECTED(Line.WEAPON,"selected"), SEEKER(Line.SEEKER,null),
        ON(Line.MODE,"maneuver_on"), OFF(Line.MODE,"maneuver_off");
        final Line line;
        final String key;
        Notice(Line line,String key) { this.line=line; this.key=key; }
    }
    private record Entry(Notice notice,int start) {}
    private static final LinkedHashMap<Line,Entry> notices = new LinkedHashMap<>();
    private static Cue result=Cue.HIT;
    private static int missile, seekerMode;
    private static String designation;
    private final Minecraft mc = Minecraft.getInstance();
    private final Aircraft plane;
    private final float scale, now, partial;
    private final int width, height;

    FlightMessages(GuiGraphics gui, Aircraft plane, float partial) {
        super(gui);
        this.plane = plane;
        width = g.guiWidth();
        height = g.guiHeight();
        scale = Math.min(height / 1440f, width / 1350f);
        this.partial=partial;
        now = clock + partial;
    }

    private static final int FIRST_LINE=189;
    private static final int RESULT_TICKS=40;

    public static void changeSeat() {
        notices.clear();
        if(result!=Cue.DESTROYED) clear();
    }

    public static void clear() {
        clock = 0;
        impact = -100;
        notices.clear();
        result=Cue.HIT;
        sounds.clear();
    }

    public static void tick(Minecraft mc) {
        clock++;
        notices.values().removeIf(entry -> clock-entry.start>=100);
        while (!sounds.isEmpty() && sounds.peekFirst() <= clock) {
            sounds.removeFirst();
            mc.getSoundManager().play(SimpleSoundInstance.forUI(BlockThunder.DESTROYED.get(),1f,.88f));
        }
    }

    public static void receive(Aircraft plane, FlightNetwork.Feedback feedback) {
        switch (feedback.cue()) {
            case DESTROYED, SEVERE, INTERCEPTED, HIT -> {
                Cue next=feedback.cue();
                if (clock-impact>=RESULT_TICKS || next==Cue.DESTROYED || result!=Cue.DESTROYED && (next!=Cue.HIT || result==Cue.HIT)) {
                    result=next;
                    impact=clock;
                }
                if(next!=Cue.HIT) sounds.addLast(clock + 2);
            }
            case SELECTED -> {
                int slot = feedback.slot();
                Airframe frame = plane.airframe();
                if (slot < 0 || slot >= frame.stores.length) return;
                missile = plane.missileModel(slot);
                designation = plane.storeName(slot);
                notices.remove(Line.SEEKER);
                show(Notice.SELECTED);
            }
            case MANEUVER_ON -> show(Notice.ON);
            case MANEUVER_OFF -> show(Notice.OFF);
            case RADAR_REQUIRED -> show(Notice.NEED_RADAR);
            case GEAR_DOWN -> show(Notice.GEAR_DOWN);
            case GEAR_UP -> show(Notice.GEAR_UP);
            case BRAKE_OPEN -> show(Notice.BRAKE_OPEN);
            case BRAKE_CLOSED -> show(Notice.BRAKE_CLOSED);
            case FLAPS_TAKEOFF -> show(Notice.FLAPS_TAKEOFF);
            case FLAPS_UP -> show(Notice.FLAPS_UP);
            default -> {}
        }
    }

    private static void show(Notice notice) {
        Entry old=notices.get(notice.line);
        notices.put(notice.line,new Entry(notice,old==null ? clock : Math.max(clock-4,old.start)));
    }

    public static void seeker(int mode) {
        Entry old=notices.get(Line.SEEKER);
        if (mode==2 && old!=null && old.notice==Notice.NEED_RADAR) return;
        show(Notice.SEEKER);
        seekerMode=mode;
    }

    boolean chinese() {
        return "zh_cn".equals(mc.getLanguageManager().getSelected());
    }

    private static final Airframe[] FRAMES=Airframe.values();
    int aircraftLabel(int frame) {
        if(frame<0 || frame>=FRAMES.length)return -1;
        return switch(FRAMES[frame]) {
            case F16C -> 0;
            case J10C -> chinese()?1:5;
            case J16 -> chinese()?2:6;
            case J15T -> chinese()?8:9;
            case SU30SM2 -> chinese()?10:11;
            case F15EX -> 12;
            case RAFALE -> 13;
            case TYPHOON -> 14;
        };
    }
    void contactLabel(int id,int y,int color) {
        if(id<0)return;
        if(id>=13)stamp(EURO,320,-64,y,(id-13)*128,176,128,32,color);
        else if(id<8)sprite(-56,y,id*116,514,112,32,color);
        else sprite(-56,y,440+(id-8)*116,464,112,32,color);
    }

    void sprite(int x, int y, int u, int v, int w, int h, int color) {
        stamp(TEXT,ATLAS_HEIGHT,x,y,u,v,w,h,color);
    }

    private void stamp(RenderType type,float height,int x,int y,int u,int v,int w,int h,int color) {
        var out = g.bufferSource().getBuffer(type);
        var p = g.pose().last().pose();
        float left = u/1024f, top = v/height, right = (u+w)/1024f, bottom = (v+h)/height;
        out.addVertex(p,x,y,0).setColor(color).setUv(left,top).setLight(0xf000f0);
        out.addVertex(p,x,y+h,0).setColor(color).setUv(left,bottom).setLight(0xf000f0);
        out.addVertex(p,x+w,y+h,0).setColor(color).setUv(right,bottom).setLight(0xf000f0);
        out.addVertex(p,x+w,y,0).setColor(color).setUv(right,top).setLight(0xf000f0);
    }

    int value(String text, int x, int y, int tint) {
        for (int i=0; i<text.length(); i++) {
            char c = text.charAt(i);
            int small = NUMERIC.indexOf(c), large = WIDE.indexOf(c);
            int advance = switch (c) {
                case 'I' -> 9;
                case 'M', '%' -> 21;
                default -> large >= 0 ? 27 : 15;
            };
            if (small >= 0) sprite(x-4,y-19,192+32*small,374,advance+8,38,tint);
            if (large >= 0) sprite(x-4,y-19,192+40*large,418,advance+8,38,tint);
            x += advance;
        }
        return x;
    }

    private void label(int row, int y) {
        sprite(8,y-15,0,230+row*32,168,30,-1);
    }

    void information(FlightNetwork.Status state) {
        push(0,0,scale);
        var frame = plane.airframe();
        int active=plane.nextStore(), same=Integer.bitCount(plane.selectedStores());
        int y = 55;
        label(0,y);
        boolean boost = plane.afterburning();
        int tint = boost ? 0xffff3927 : -1;
        if(plane.braking()) stamp(EXTRA,256,262,y-15,256,86,128,30,0xffff3927);
        else {
            int end = value(plane.throttlePercent()+" %",262,y,tint);
            if (boost) sprite(end+14,y-15,464,262,60,30,tint);
        }
        double altitude = FlightView.sensor(plane).y;
        double speed = plane.speed(partial)*72;
        double mach = plane.mach(partial);
        // Indicated speed is a game approximation using height relative to sea level.

        label(1,y+=30);
        value(Math.round(plane.indicatedSpeed(partial))+" km/h",262,y,-1);
        label(2,y+=30);
        value(Math.round(speed)+" km/h",262,y,-1);
        if (mach >= .8) {
            label(3,y+=30);
            value(hundredths(Math.round(mach*100)),262,y,-1);
        }
        long meters=Math.round(altitude);
        int altitudeInk=meters<60?0xffff3927:-1;
        sprite(8,(y+=30)-15,0,230+4*32,168,30,altitudeInk);
        value(meters+" 米",262,y,altitudeInk);
        int clearance=plane.clearance();
        if (clearance>=0) {
            altitudeInk=clearance<60?0xffff3927:-1;
            sprite(8,(y+=30)-15,0,230+5*32,168,30,altitudeInk);
            value(clearance+" 米",262,y,altitudeInk);
        }
        y+=17;
        if(plane.planned()!=0) {
            y+=30;
            boolean heat = active>=0 && plane.infrared() && state!=null && state.armed();
            boolean lock = heat && state.progress()==100;
            int weaponInk = lock ? 0xffff3927 : -1;
            sprite(8,y-15,0,422,168,30,weaponInk);
            String count = Integer.toString(Integer.bitCount(plane.stores()));
            if (active < 0) value(count,262,y,-1);
            else {
                if (heat && state.tick()-state.armedAt()>=10)
                    sprite(136,y-15,lock?730:636,262,88,30,weaponInk);
                else if (state != null && state.armed() && state.progress() < 100)
                    sprite(136,y-15,534,262,88,30,-1);
                String side = frame.leftIndicator(active) ? "(左)" : "(右)";
                int after = value(count+"/"+same+side,262,y,-1);
                if(plane.missileModel(active)==17)stamp(EXTRA,256,after+34,y-15,256,170,116,30,-1);
                else if(plane.missileModel(active)>=10)stamp(EURO,320,after+34,y-15,(plane.missileModel(active)-10)%4*230,plane.missileModel(active)<14?132:216,228,30,-1);
                else if(frame==Airframe.SU30SM2)
                    stamp(EXTRA,256,after+34,y-15,plane.shortRange(active)?780:660,86,120,30,-1);
                else if(frame==Airframe.F15EX)
                    stamp(EXTRA,256,after+34,y-15,plane.shortRange(active)?424:256,128,plane.shortRange(active)?125:156,30,-1);
                else value(plane.storeName(active).replace("PL","霹雳"),after+34,y,-1);
            }
        }
        for(int row=0;row<2;row++) {
            if((row==0?plane.flareLimit():plane.chaffLimit())==0)continue;
            y+=30;
            int countLeft=row==0?plane.flares():plane.chaff();
            int ink=countLeft==0 ? 0xffff3927 : -1;
            sprite(8,y-15,row*128,588,125,30,ink);
            value(Integer.toString(countLeft),262,y,ink);
        }
        if (plane.hasCannon()) {
            y+=30;
            int ink=plane.rounds()==0 ? 0xffff3927 : -1;
            sprite(8,y-15,0,464,182,30,ink);
            value(Integer.toString(plane.rounds()),262,y,ink);
            if(frame.euroDelta())stamp(EURO,320,396,y-15,frame==Airframe.RAFALE?320:652,176,320,30,-1);
            else if(frame==Airframe.J10C)stamp(EXTRA,256,396,y-15,0,86,240,30,-1);
            else if(frame==Airframe.SU30SM2)stamp(EXTRA,256,396,y-15,400,86,250,30,-1);
            else if(frame==Airframe.F15EX)stamp(EXTRA,256,396,y-15,0,128,240,30,-1);
            else sprite(396,y-15,196,464,240,30,-1);
        }
        pop();
    }

    private void warning(boolean cn,int load,boolean extreme,int y) {
        int color=0xffff3122;
        if(!cn) {
            centered(tr(extreme?"extreme":"overload",load),y,color);
            return;
        }
        boolean negative=load<0;
        int shift=extreme?38:0;
        if(extreme) sprite(-118,y-31,290,306,156,62,color);
        else sprite(negative || load>=10 ? -80 : -70,y-31,196,306,80,62,color);
        if(negative) sprite(8,y-31,load==-3 ? 850 : 916,234,60,62,color);
        else if(load>=11) sprite(2+shift,y-31,542,306,70,62,color);
        else sprite((load==10 ? 2 : 13)+shift,y-31,290+66*load,306,load==10?74:60,62,color);
    }

    private static final String KEY_GLYPHS="ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789+lt ";
    private static int keyAdvance(char ch) {
        return switch (ch) {
            case ' ' -> 8;
            case 'I','l' -> 9;
            case 't','J','1' -> 14;
            case 'M','W' -> 28;
            default -> 21;
        };
    }

    private void gearWarning(boolean cn,int y) {
        var binding=FlightBindings.get(FlightBindings.Action.LANDING_GEAR);
        String key=binding.display().getString();
        if(!cn) {
            centered(tr("gear_overspeed",key),y,0xffff3927);
            return;
        }
        int labelWidth=0;
        boolean smooth=true;
        for(int i=0;i<key.length();i++) {
            char ch=key.charAt(i);
            if(KEY_GLYPHS.indexOf(ch)<0) {
                smooth=false;
                labelWidth=3*mc.font.width(key);
                break;
            }
            labelWidth+=keyAdvance(ch);
        }
        int extra=Math.max(0,labelWidth-36);
        int x=-226-extra/2;
        // Three slices retain the rounded corners for a multi-key binding.
        stamp(PROMPTS,128,x,y-25,384,0,32,64,-1);
        if(extra>0) {
            push(x+32,y-25,1);
            g.pose().scale(extra,1,1);
            stamp(PROMPTS,128,0,0,416,0,1,64,-1);
            pop();
        }
        stamp(PROMPTS,128,x+32+extra,y-25,416,0,32,64,-1);
        if(smooth) {
            int left=x+32+extra/2-labelWidth/2;
            for(int i=0;i<key.length();i++) {
                char ch=key.charAt(i);
                int cell=KEY_GLYPHS.indexOf(ch),advance=keyAdvance(ch);
                if(ch!=' ') stamp(PROMPTS,128,left+advance/2-16,y-14,480+cell%17*32,cell/17*40,32,40,-1);
                left+=advance;
            }
        } else {
            push(x+32+extra*.5,y+6,3);
            g.drawString(mc.font,key,-mc.font.width(key)/2,-4,0xffbec2c3,false);
            pop();
        }
        stamp(PROMPTS,128,x+66+extra,y-31,0,0,384,64,-1);
    }

    void countdown(double progress,int seconds) {
        push(width*.5,height*.76,scale);
        circle(121,0,41,9,0x55ffffff);
        double x=121,y=-36;
        for(int i=1;i<=80;i++) {
            double a=Math.PI*2*Math.min(i/80.,progress);
            double nx=121+36*Math.sin(a),ny=-36*Math.cos(a);
            line(x,y,nx,ny,9,-1);
            if(i>=progress*80)break;
            x=nx; y=ny;
        }
        if(chinese())stamp(PROMPTS,128,-177,-28,0,66,256,56,-1);
        else {
            push(-56,0,3);
            g.drawCenteredString(mc.font,tr("abandon"),0,-4,-1);
            pop();
        }
        stamp(PROMPTS,128,103,-25,256+36*seconds,66,36,50,-1);
        pop();
    }

    static void drawOutsideAircraft(GuiGraphics gui,float partial) {
        if(result!=Cue.DESTROYED || clock-impact>=RESULT_TICKS)return;
        var text=new FlightMessages(gui,null,partial);
        text.push(text.width*.5,0,text.scale);
        text.drawResult(text.chinese(),FIRST_LINE);
        text.pop();
    }

    private void drawResult(boolean cn,int y) {
        float age = (now-impact)/(float)RESULT_TICKS;
        if (age < 1) {
            int opacity = Math.round(255*(1-age*age));
            int color = (opacity<<24) | 0xffffff;
            if (cn) {
                switch(result) {
                    case SEVERE -> sprite(-86,y-31,550,0,172,62,color);
                    case INTERCEPTED -> sprite(-103,y-31,736,0,206,62,color);
                    case DESTROYED -> sprite(-140,y-31,0,0,280,62,color);
                    default -> sprite(-48,y-31,288,0,96,62,color);
                }
            } else centered(tr(result.name().toLowerCase(Locale.ROOT)),y,result==Cue.DESTROYED ? (opacity<<24)|0xff6034 : color);
        }
    }

    void render() {
        boolean cn = chinese();
        int load = Math.round(FlightEffects.seatLoad(plane));
        boolean overload = !MissileCamera.active() && (load>=5 || load<=-3);
        boolean critical=!MissileCamera.active() && FlightEffects.criticalSpeed();
        boolean impaired=!MissileCamera.active() && plane.impairedTicks()>0;
        boolean extreme=load>=10 && plane.strain(partial)>.96f;
        push(width*.5,0,scale);
        int next=FIRST_LINE;
        if(!MissileCamera.active() && plane.gearRisk(760)) {
            gearWarning(cn,next);
            next+=60;
        }
        if(critical) {
            if(cn) sprite(-256,next-31,0,720,512,62,0xffff3122);
            else centered(tr("stall"),next,0xffff3122);
            next+=45;
        }
        // On onset the second line opens under the limit warning. Once the
        // pull eases, keep the loss notice on top until control returns.
        boolean lossFirst=impaired && !extreme;
        if(overload && !critical) {
            warning(cn,load,extreme,next+(lossFirst?45:0));
            if(!lossFirst) next+=45;
        }
        if(impaired) {
            if(cn) sprite(-46,next-31,452,306,82,62,0xffff3122);
            else centered(tr("impaired"),next,0xffff3122);
            next+=45;
            if(lossFirst && overload && !critical) next+=45;
        }
        drawResult(cn,next);
        pop();
        double left = Math.max(2,width*.5-570*scale);
        int bottom = FlightClient.preview() || plane.parked() ? 230 : 178;
        push(left,height-bottom*scale,scale);
        float offset=0;
        for (Entry entry : notices.sequencedValues().reversed()) {
            float amount=open(entry.start);
            if (amount>0) lineNotice(cn,entry.notice,offset,amount);
            offset-=38*amount;
        }
        pop();
    }

    // Lower lines expand vertically and collapse in about 0.2 s around the 5 s hold.
    private float open(int start) {
        float age = now-start;
        return Mth.clamp(Math.min(age,100-age)/4,0,1);
    }

    private void lineNotice(boolean cn, Notice notice, float y, float amount) {
        push(0,y-17*(1-amount),1);
        g.pose().scale(1,amount,1);
        if (cn) {
            if (notice.line==Line.MODE) stamp(EXTRA,256,0,-20,0,notice==Notice.ON?0:42,540,40,-1);
            else if(notice==Notice.SELECTED && missile==17)
                stamp(EXTRA,256,13,-20,570,212,422,40,-1);
            else if(notice==Notice.SELECTED && missile>=10)
                stamp(EURO,320,13,-20,(missile-10)%2*512,missile==16?260:(missile-10)/2*44,500,40,-1);
            else if (notice==Notice.SELECTED && plane.airframe()==Airframe.SU30SM2)
                stamp(EXTRA,256,13,-20,570,missile==6?0:42,422,40,-1);
            else if (notice==Notice.SELECTED && plane.airframe()==Airframe.F15EX)
                stamp(EXTRA,256,13,-20,570,missile==8?128:170,442,40,-1);
            else if (notice==Notice.SELECTED && missile>=4) sprite(0,-20,620,144+40*(missile-4),400,40,-1);
            else if (notice==Notice.SELECTED) sprite(0,-20,0,64+40*missile,400,40,-1);
            else if (notice==Notice.SEEKER) sprite(0,-20,420,seekerMode==3?588:64+40*seekerMode,seekerMode==2?185:262,40,-1);
            else sprite(0,-20,256*(notice.ordinal()%4),640+40*(notice.ordinal()/4),224,40,-1);
        } else {
            push(14,0,2.6f);
            String text = switch (notice) {
                case SELECTED -> tr("selected",designation);
                case SEEKER -> tr(SEEKER_LABEL[seekerMode]);
                default -> tr(notice.key);
            };
            g.drawString(mc.font,text,0,-4,-1,false);
            pop();
        }
        pop();
    }

    private void centered(String text, int y, int color) {
        push(0,y,4);
        g.drawCenteredString(mc.font,text,0,-4,color);
        pop();
    }
}
