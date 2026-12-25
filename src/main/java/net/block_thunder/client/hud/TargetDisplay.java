package net.block_thunder.client.hud;

import net.block_thunder.client.view.FlightView;
import net.block_thunder.config.RadarStyle;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import net.block_thunder.network.FlightNetwork.Blip;
import net.block_thunder.network.FlightNetwork.Status;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import static net.block_thunder.network.FlightNetwork.TRACK;

final class TargetDisplay extends DisplayInk {
    private static final ResourceLocation FONT=texture("target_lock/numerals");
    private static final ResourceLocation[] FRAME={texture("target_lock/aircraft_radar"),texture("target_lock/ground_radar")};
    private static final ResourceLocation[] CIRCLE={texture("target_lock/heading_black"),texture("target_lock/heading_green")};
    private static final ResourceLocation[] CAP={texture("target_lock/cap_black"),texture("target_lock/cap_green")};
    private final RadarStyle style=RadarStyle.current();
    private final int variant=style==RadarStyle.GREEN?1:0;
    TargetDisplay(GuiGraphics gui) { super(gui); }

    private void segment(int x,int y,int width,int height,int u,int v,int sw,int sh) {
        g.blit(FRAME[variant],x-38,y-38,width,height,(float)u,(float)v,sw,sh,76,76);
    }

    private void missileFrame(boolean corners) {
        int length=corners?11:31;
        for(int x:new int[]{0,76-length}) for(int y:new int[]{0,76-length})
            segment(x,y,length,length,x,y,length,length);
    }

    private void frame(boolean tracking) {
        if(!tracking) {
            segment(0,0,76,76,0,0,76,76);
            return;
        }
        for(int x=0;x<=46;x+=46) for(int y=0;y<=46;y+=46) segment(x,y,30,30,x,y,30,30);
        for(int edge=0;edge<=68;edge+=68) {
            segment(30,edge,16,8,29,edge,1,8);
            segment(edge,30,8,16,edge,29,8,1);
        }
    }

    private void number(String text,double x,int y,int ink) {
        atlas(FONT,"0123456789.-kms/",text,x-4,y-6,24,40,1-variant,ink);
    }
    private static String km(int metres) {
        return (metres<0?"-":"")+tenths((Math.abs((long)metres)+50)/100)+" km";
    }

    void render(net.block_thunder.aircraft.Aircraft craft,Status state,Blip hit,double time,FlightMessages messages) {
        Vec3 point=FlightView.marker(craft,FlightView.opticalFix(state,hit),FlightView.age(state));
        var p=FlightView.project(point,g.guiWidth(),g.guiHeight());
        if(p==null) return;
        int opacity=alpha(hit.memory(),time);
        int ink=opacity<<24|0xffffff;
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        push(p.x(),p.y(),g.guiHeight()/1440f);
        RenderSystem.setShaderColor(1,1,1,opacity/255f);
        if(hit.missile() && state.mode()!=TRACK)
            missileFrame(state.armed() && !craft.infrared() || FlightView.interceptCircle(state,hit));
        else frame(state.mode()==TRACK && (hit.flags()&Blip.IR)==0);
        RenderSystem.setShaderColor(1,1,1,1);
        if (hit.missile()) {
            push(0,-55,1.24f);
            messages.sprite(-56,-16,(messages.chinese()?7:4)*116,514,112,32,style.marker(opacity));
            pop();
        } else {
            messages.contactLabel(messages.aircraftLabel(hit.frame()),-72,style.marker(opacity));
        }
        double closing=hit.closure();
        int distance=hit.missile()?(int)point.distanceTo(FlightView.sensor(craft)):hit.distance();
        number(km(distance),43,-34,ink);
        number(Math.round(closing)+" m/s",43,13,ink);
        String height=km((int)Math.round(hit.pos().y-state.origin().y-net.block_thunder.aircraft.Aircraft.SENSOR_Y));
        number(height,2-height.length()*7.5,41,ink);
        g.flush();
        Vec3 delta=point.subtract(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition());
        Vec3 horizontal=new Vec3(delta.x,0,delta.z).normalize();
        double dx=hit.velocity().dot(new Vec3(horizontal.z,0,-horizontal.x)), dy=-hit.velocity().dot(horizontal);
        if(Math.hypot(dx,dy)<1e-6) dy=-Math.signum(hit.velocity().y);
        if(hit.velocity().lengthSqr()>1e-10) {
            push(0,84,1);
            g.pose().mulPose(Axis.ZP.rotation((float)Math.atan2(dy,dx)));
            int tip=(int)Math.round(hit.missile()?Math.clamp(12+hit.velocity().length(),12,74):22+hit.velocity().length()*1.6);
            g.fill(10,-2,tip,3,style.marker(opacity));
            RenderSystem.setShaderColor(1,1,1,opacity/255f);
            g.blit(CAP[variant],6,-4,0,0,8,8,8,8);
            g.blit(CAP[variant],tip-4,-4,0,0,8,8,8,8);
            pop();
        }
        RenderSystem.setShaderColor(1,1,1,opacity/255f);
        push(-14.5,69.5,1);
        g.blit(CIRCLE[variant],0,0,0,0,29,29,29,29);
        pop();
        RenderSystem.setShaderColor(1,1,1,1);
        pop();
    }
}
