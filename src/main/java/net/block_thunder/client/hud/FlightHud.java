package net.block_thunder.client.hud;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.client.FlightClient;
import net.block_thunder.client.input.FlightBindings;
import net.block_thunder.client.replay.CombatVisuals;
import net.block_thunder.client.replay.MissileCamera;
import net.block_thunder.client.view.Cockpit;
import net.block_thunder.client.view.FlightView;
import net.block_thunder.config.RadarStyle;
import net.block_thunder.radar.ScanFrame;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import static net.block_thunder.network.FlightNetwork.*;

public final class FlightHud extends DisplayInk {
    private static ShaderInstance visionShader;
    static ShaderInstance instrumentShader;
    private static final RenderType VISION=RenderType.create("block_thunder_vision",
        DefaultVertexFormat.POSITION_TEX_COLOR,VertexFormat.Mode.QUADS,256,
        RenderType.CompositeState.builder()
            .setShaderState(new RenderStateShard.ShaderStateShard(()->visionShader))
            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
            .setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));

    public static void register(RegisterShadersEvent event) throws java.io.IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),BlockThunder.id("vision"),
            DefaultVertexFormat.POSITION_TEX_COLOR),shader->visionShader=shader);
        event.registerShader(new ShaderInstance(event.getResourceProvider(),BlockThunder.id("instrument"),
            DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP),shader->instrumentShader=shader);
    }

    private static final int TEXT=0xeedde5e8;
    private final Minecraft mc=Minecraft.getInstance();
    private final Aircraft craft;
    private final Status state;
    private final double time;
    private final float partial;
    private final int w,h;

    private FlightHud(GuiGraphics gui,Aircraft aircraft,float partial) {
        super(gui);
        craft=aircraft;
        state=FlightView.rendered(craft);
        this.partial=partial;
        time=craft.level().getGameTime()+(double)partial;
        w=g.guiWidth();
        h=g.guiHeight();
    }

    public static void draw(GuiGraphics gui, DeltaTracker delta) {
        Minecraft mc=Minecraft.getInstance();
        if(mc.screen!=null || mc.player==null) return;
        var wreck=CombatVisuals.follow();
        float partial=delta.getGameTimeDeltaPartialTick(false);
        Aircraft craft=mc.player.getVehicle() instanceof Aircraft a?a:null;
        // The combiner is a cockpit instrument even when screen overlays are hidden.
        if(mc.options.hideGui) {
            if(wreck==null && craft!=null && !craft.wrecked() && inCockpit(mc)) {
                CockpitHud.draw(gui,craft,FlightView.rendered(craft),partial);
                gui.flush();
            }
            return;
        }
        if(wreck==null && craft!=null && !craft.wrecked())new FlightHud(gui,craft,partial).render();
        else {
            if(wreck!=null) ReplayHud.draw(gui,wreck,wreck.age(partial));
            FlightMessages.drawOutsideAircraft(gui,partial);
        }
        if(craft!=null && FlightClient.abandonTicks()>0)countdown(gui,craft,partial);
    }

    private static boolean inCockpit(Minecraft mc) {
        return !MissileCamera.active() && mc.options.getCameraType().isFirstPerson()
            && mc.getCameraEntity()==mc.player && !mc.gameRenderer.getMainCamera().isDetached();
    }

    private static void countdown(GuiGraphics gui,Aircraft craft,float partial) {
        int total=craft.abandonDuration();
        double progress=Mth.clamp((FlightClient.abandonTicks()-1+partial)/total,0,1);
        new FlightMessages(gui,craft,partial).countdown(progress,(int)Math.ceil(total*(1-progress)/20));
    }

    private void render() {
        boolean following=MissileCamera.active();
        float strain=following?0:craft.strain(partial);
        if(Math.abs(strain)>.002f) {
            g.flush();
            int tint=strain<0 ? Math.round(-strain*220)<<24 | 0x840f0a : Math.round(strain*255)<<24;
            var p=g.pose().last().pose();
            var out=g.bufferSource().getBuffer(VISION);
            out.addVertex(p,0,0,0).setUv(0,0).setColor(tint);
            out.addVertex(p,0,h,0).setUv(0,1).setColor(tint);
            out.addVertex(p,w,h,0).setUv(1,1).setColor(tint);
            out.addVertex(p,w,0,0).setUv(1,0).setColor(tint);
            g.flush();
        }
        var messages = new FlightMessages(g,craft,partial);
        Blip target=state==null?null:FlightView.radarTarget(state);
        var optics = new OpticalDisplay(g,messages,target);
        if(inCockpit(mc))
            CockpitHud.draw(g,craft,state,partial);
        if(state!=null) optics.contacts(craft,state);
        if(!following) sights(optics);
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if(state!=null && (state.mode()!=OFF || state.hasGuidance())) new RadarDisplay(g,craft,state,time,target).render();
        if(state!=null && !state.warnings().isEmpty()) receiver();
        if(!following) {
            if(messages.chinese()) messages.information(state);
            else information();
        }
        if(state!=null) {
            if(target!=null) new TargetDisplay(g).render(craft,state,target,time,messages);
            String notice=switch(state.message()) {
                case 1 -> "need_lock";
                case 2 -> "no_stores";
                case 4 -> "range";
                default -> null;
            };
            if(notice!=null) g.drawCenteredString(mc.font,tr(notice),w/2,h*3/4,-1);
        }
        if(!following && FlightClient.preview()) new StoresPreview(g).draw(craft,messages);
        else if(!following && craft.parked()) {
            var hint=Component.empty().append(tr("parked",FlightBindings.get(FlightBindings.Action.CONFIGURE).display()));
            if((mc.player.isCreative() || mc.player.hasPermissions(2) || mc.isSingleplayer())
                    && mc.getConnection()!=null && mc.getConnection().hasChannel(Training.TYPE))
                hint.append("    ").append(tr("training",FlightBindings.get(FlightBindings.Action.TRAINING).display()));
            g.drawCenteredString(mc.font,hint,w/2,h-32,-1);
        }
        messages.render();
    }

    private void information() {
        int active=craft.nextStore(), amount=Integer.bitCount(craft.selectedStores());
        long altitude=Math.round(FlightView.sensor(craft).y);
        int clearance=craft.clearance();
        String[] rows={
            tr("speed",Math.round(craft.speed(partial)*72)),
            tr("mach",hundredths(Math.round(craft.mach(partial)*100.0))),
            tr("altitude",altitude),
            clearance<0?null:tr("radar_height",clearance),
            craft.braking()?tr("braking"):tr("throttle",craft.throttlePercent())+(craft.afterburning()?" "+tr("burner"):"")
        };
        int next=8;
        for(int i=0;i<rows.length;i++)if(rows[i]!=null) {
            boolean red=i==2 && altitude<60 || i==3 && clearance<60 || i==4 && (craft.afterburning() || craft.braking());
            g.drawString(mc.font,rows[i],8,next,red?0xffff3927:TEXT,false);
            next+=11;
        }
        String location="";
        if(active>=0) location="("+tr(craft.airframe().leftIndicator(active) ? "left" : "right")+")";
        next+=3;
        if(craft.planned()!=0) g.drawString(mc.font,"> "+tr("air_to_air")+"   "+Integer.bitCount(craft.stores())+"/"+amount+location+"   "+craft.storeName(active),8,next,TEXT,false);
        if(craft.planned()!=0)next+=11;
        if(craft.flareLimit()>0)g.drawString(mc.font,"- Flares   "+craft.flares(),8,next,craft.flares()==0?0xffff3927:TEXT,false);
        if(craft.flareLimit()>0)next+=11;
        if(craft.chaffLimit()>0)g.drawString(mc.font,"- Chaff    "+craft.chaff(),8,next,craft.chaff()==0?0xffff3927:TEXT,false);
        if(craft.chaffLimit()>0)next+=11;
        if(craft.hasCannon()) g.drawString(mc.font,"> Cannon   AUTO   "+craft.rounds()+"   "+craft.airframe().gun(),8,next,
            craft.rounds()==0 ? 0xffff3927 : TEXT,false);
    }

    static String tr(String key,Object... args) {
        return Component.translatable("hud.block_thunder."+key,args).getString();
    }

    // Spread the full receive range evenly across the marker area inside the
    // inner ring. Leave space for the center cross and for new-contact circles.
    static double warningRadius(int meters) {
        return 44+80*Mth.clamp((double)meters/RWR_RANGE,0,1);
    }

    // At the 1440p reference size the cap height is 19 px, both inside
    // and outside the 26 px circle. No style, lock or font pack can rescale it.
    private static final net.minecraft.client.renderer.RenderType RECEIVER_LABELS =
        FlightMessages.instrumentText("receiver_labels");

    private static int receiverRow(Warning warning) {
        // Rows 4..11 follow the emitter's Airframe order in tools/import-assets.py.
        return switch(warning.type()) {
            case RFL, LOCK -> warning.emitter()!=null ? 4+warning.emitter().ordinal() : 0;
            case AAA -> 1;
            case MSL, SAM -> 2;
            case ADS -> 3;
        };
    }

    private static void receiverLabel(VertexConsumer out,Matrix4f pose,Warning warning,boolean shadow,double x,double y,int tint) {
        int row=receiverRow(warning);
        if(shadow) labelQuad(out,pose,row,x,y+1.25,((tint>>>24)/3)<<24|0x00151e29);
        labelQuad(out,pose,row,x,y,tint);
    }

    private static void labelQuad(VertexConsumer out,Matrix4f pose,int row,double x,double y,int tint) {
        float left=(float)x-24, top=(float)y-12, v=row/12f, bottom=(row+1)/12f;
        out.addVertex(pose,left,top,0).setColor(tint).setUv(0,v).setLight(0xf000f0);
        out.addVertex(pose,left,top+24,0).setColor(tint).setUv(0,bottom).setLight(0xf000f0);
        out.addVertex(pose,left+48,top+24,0).setColor(tint).setUv(1,bottom).setLight(0xf000f0);
        out.addVertex(pose,left+48,top,0).setColor(tint).setUv(1,v).setLight(0xf000f0);
    }

    private static final int SIGNAL_STEPS=78;
    private static final double[] SIGNAL_X=new double[SIGNAL_STEPS+1], SIGNAL_Y=new double[SIGNAL_STEPS+1];
    static {
        double c=Math.cos(2*Math.PI/SIGNAL_STEPS),s=Math.sin(2*Math.PI/SIGNAL_STEPS);
        SIGNAL_X[0]=1;
        for(int i=1;i<=SIGNAL_STEPS;i++) {
            SIGNAL_X[i]=SIGNAL_X[i-1]*c-SIGNAL_Y[i-1]*s;
            SIGNAL_Y[i]=SIGNAL_Y[i-1]*c+SIGNAL_X[i-1]*s;
        }
    }

    private static void signalCircle(VertexConsumer out,Matrix4f pose,double x,double y,double pixel,int tint) {
        double inner=Math.max(0,26-Math.max(1.35,pixel));
        double ax=x+26,ay=y,bx=x+inner,by=y;
        for(int i=1;i<=SIGNAL_STEPS;i++) {
            solid(out,pose,ax,ay,tint);
            solid(out,pose,bx,by,tint);
            bx=x+SIGNAL_X[i]*inner;
            by=y+SIGNAL_Y[i]*inner;
            ax=x+SIGNAL_X[i]*26;
            ay=y+SIGNAL_Y[i]*26;
            solid(out,pose,bx,by,tint);
            solid(out,pose,ax,ay,tint);
        }
    }

    private void receiver() {
        float scale=Math.min(w/2560f,h/1440f);
        push(265*scale,h*.529,scale);
        var style=RadarStyle.current();
        int labelColor=style==RadarStyle.GREEN?0xff36ff48:0xffffffff;
        double pixel=1/(mc.getWindow().getGuiScale()*scale);
        boolean single=craft.airframe().singleRingReceiver();
        ReceiverDial.draw(g,style,pixel,single);
        var out=g.bufferSource().getBuffer(RECEIVER_LABELS);
        var pose=g.pose().last().pose();
        // The server sends urgent threats first. Paint them last, at their
        // measured polar coordinates even when two labels cover each other.
        var warnings=state.warnings();
        for(int index=warnings.size()-1;index>=0;index--) {
            var live=warnings.get(index);
            var warning=FlightClient.receiver.display(live);
            int ink=FlightClient.receiver.tint(warning,labelColor,craft.tickCount,partial);
            if(warning.type().missile() && warning.incoming() && !FlightClient.mslVisible(craft)) continue;
            double distance=warningRadius(warning.distance());
            double angle=Math.toRadians(warning.bearing());
            double sx=Math.sin(angle),sy=-Math.cos(angle);
            double dx=sx*distance,dy=sy*distance;
            // The circle marks a new emitter. A lock is a separate indication.
            boolean fresh=FlightClient.newSignal(warning,craft.tickCount);
            boolean launch=warning.type().missile() && warning.incoming();
            if(warning.type()==Source.LOCK || launch) {
                // In the recording the missile dashes start at the central ring.
                // A new-contact circle can meet that ring and leave no room for a dash.
                double padding=fresh ? 26 : Math.min(23/Math.abs(sx),12/Math.abs(sy));
                double end=distance-padding, period=launch ? 11 : 8;
                double half=Math.max(1.5,pixel)*.5, ax=sy*half,ay=-sx*half;
                for(double i=23;i<end;i+=period) {
                    double stop=Math.min(i+period*.7,end);
                    if(stop-i<.001)break;
                    solid(out,pose,sx*i+ax,sy*i+ay,ink);
                    solid(out,pose,sx*i-ax,sy*i-ay,ink);
                    solid(out,pose,sx*stop-ax,sy*stop-ay,ink);
                    solid(out,pose,sx*stop+ax,sy*stop+ay,ink);
                }
            }
            if(fresh) signalCircle(out,pose,dx,dy,pixel,ink);
            receiverLabel(out,pose,warning,single,dx,dy,ink);
        }
        pop();
    }

    private void pointers(Vec3 origin, Vec3 nose, Vec3 aim, boolean inside) {
        // The nose ring and pointer coincide in trimmed flight. The small
        // ticks point back at the nose when the commanded direction moves away.
        var small = FlightView.project(origin.add(nose.scale(2400)),w,h);
        var ring = FlightView.pointer(origin.add(aim.scale(2400)),w,h);
        float scale = Math.max(.1f,h/1440f);
        int shadow = 0x99404246, white = 0xddebefef;
        if (ring != null) {
            push(ring.x(),ring.y(),scale);
            if (inside) {
                circle(0,0,30,4,0xb9313438);
                circle(0,0,30.3,1.15,white);
                circle(0,0,27.5,1.1,white);
            } else {
                circle(0,0,30,4,shadow);
                circle(0,0,29,1.8,white);
            }
            if (small != null) {
                double dx = (small.x()-ring.x())/scale, dy = (small.y()-ring.y())/scale;
                double dist = Math.hypot(dx,dy);
                if (dist>60) {
                    double x = dx/dist, y = dy/dist;
                    for(int i=0;i<3;i++) {
                        double d = 35+i*Math.min(18,(dist-52)/4);
                        line(x*d-y*5,y*d+x*5,x*d+y*5,y*d-x*5,4,shadow);
                        line(x*d-y*5,y*d+x*5,x*d+y*5,y*d-x*5,1.7,white);
                    }
                }
            }
            pop();
        }

        if (!inside && small!=null) {
            push(small.x(),small.y(),scale);
            if(craft.hasCannon()) {
                for(int i=0;i<4;i++) {
                    g.pose().mulPose(com.mojang.math.Axis.ZP.rotationDegrees(90));
                    line(6,0,18,0,3,0xdb17171a);
                    rect(10,-2.5,17,2.5,0xf4171719);
                    rect(11,-1,16,1,white);
                }
                circle(0,0,3.5,3.5,0xcf121218);
                circle(0,0,2.1,2.1,-1);
            } else {
                circle(0,0,14,4,shadow);
                circle(0,0,13,1.8,white);
            }
            pop();
        }
    }

    private void sights(OpticalDisplay optics) {
        boolean inside=mc.options.getCameraType().isFirstPerson();
        Vec3 from=inside ? mc.gameRenderer.getMainCamera().getPosition() : craft.getPosition(partial).add(0,Aircraft.SENSOR_Y,0);
        Vec3 look=Cockpit.sight(mc.player,inside);
        Vec3 nose=craft.attitude(partial).forward();
        pointers(from,nose,look,inside);
        if (state!=null) optics.seeker(craft,state,time,nose,look);
        if(state==null || (state.mode()!=DOGFIGHT && state.mode()!=HELMET)) return;
        boolean helmet=state.mode()==HELMET;
        if(!helmet && time%8>=4) return;
        ScanFrame frame=ScanFrame.of(helmet?Cockpit.helmet(mc.player,inside):nose,craft.attitude(partial).up());
        double span=Math.tan(Math.toRadians(state.width()*.5))*480;
        Vec3 mid=from.add(frame.forward().scale(480));
        for(int i=-1;i<=1;i+=2) for(int j=-1;j<=1;j+=2) {
            Vec3 a=frame.right().scale(i*span),b=frame.up().scale(j*span);
            var c=FlightView.project(mid.add(a).add(b),w,h);
            if(c==null) continue;
            double x=c.x(),y=c.y();
            int color=RadarStyle.current().marker(255);
            if(helmet && state.sweep()==0) {
                double r=h/420.0;
                quad(x,y-r,x+r,y,x,y+r,x-r,y,color);
            } else {
                var u=FlightView.project(mid.add(a.scale(.66)).add(b),w,h);
                var v=FlightView.project(mid.add(a).add(b.scale(.66)),w,h);
                if(u!=null) line(x,y,u.x(),u.y(),h/300.0,color);
                if(v!=null) line(x,y,v.x(),v.y(),h/300.0,color);
            }
        }
    }
}
