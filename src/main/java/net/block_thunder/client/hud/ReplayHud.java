package net.block_thunder.client.hud;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.client.render.AircraftRenderer;
import net.block_thunder.client.render.ControlSurfaces;
import net.block_thunder.client.replay.Wreckage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.resources.DefaultPlayerSkin;

import static net.block_thunder.client.hud.FlightHud.tr;

/** 2560 x 1440 capture, scaled independently of the selected Minecraft GUI scale. */
final class ReplayHud {
    private static final net.minecraft.resources.ResourceLocation ART=BlockThunder.id("textures/gui/replay.png");
    private static void label(GuiGraphics g,String text,int x,int y,float scale,int color,boolean centered) {
        var font=Minecraft.getInstance().font;
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().scale(scale,scale,1);
        g.drawString(font,text,centered?-font.width(text)/2:0,0,color,false);
        g.pose().popPose();
    }
    static void draw(GuiGraphics g,Wreckage w,double time) {
        var mc=Minecraft.getInstance();
        var r=w.jet.report();
        if(r==null)return;
        var pose=g.pose();
        float scale=Math.min(g.guiHeight()/1440f,g.guiWidth()/1200f);
        int height=Math.round(g.guiHeight()/scale);
        pose.pushPose();
        pose.translate(g.guiWidth()*.5,0,0);
        pose.scale(scale,scale,1);
        int cause=w.jet.cause();
        String reason=tr("replay_"+((cause&AirframeDamage.CRASH)!=0?"crashed":(cause&AirframeDamage.PILOT)!=0?
            "pilot":(cause&AirframeDamage.TAIL)!=0?"tail":"destroyed"));
        if(!r.name().isBlank()) {
            pose.pushPose();
            pose.translate(-320,43,0);
            g.fill(0,0,640,356,0xd3122024);
            g.renderOutline(0,0,640,356,0x708c979a);
            g.blit(ART,0,0,0,0,640,184,640,184);
            label(g,tr("replay_killer"),51,11,2.5f,-1,false);
            var info=mc.getConnection()==null?null:mc.getConnection().getPlayerInfo(r.shooter());
            var skin=info==null?DefaultPlayerSkin.get(r.shooter()):info.getSkin();
            PlayerFaceRenderer.draw(g,skin,6,49,128);
            g.fillGradient(138,44,356,183,0x38202928,0x80202928);
            label(g,r.name(),151,86,Math.min(3.35f,460f/mc.font.width(r.name())),-1,false);
            label(g,r.plane().name,151,127,2.2f,0xfff3e9df,false);
            label(g,r.plane().name,377,200,2.7f,-1,false);
            label(g,tr("replay_fighter"),377,232,2.75f,0xffffae68,false);
            if(r.distance()>=0)label(g,String.format(java.util.Locale.ROOT,"%.2f km",r.distance()/1000.),377,266,2.55f,0xffbdc8c9,false);
            g.fill(377,296,613,298,0x40d0d9dc);
            if(!r.weapon().isBlank()) {
                String text=tr("replay_ammo")+"   "+r.weapon();
                label(g,text,377,316,Math.min(2.45f,252f/mc.font.width(text)),-1,false);
            }
            g.flush();
            pose.pushPose();
            pose.translate(173,293,100);
            float size=r.plane().twinEngine()?11.6f:14.2f;
            pose.scale(size,-size,size);
            AircraftRenderer.drawAircraft(null,r.plane(),0,0,1,-62,0,10,
                ControlSurfaces.unpack(0,(byte)0),pose,g.bufferSource(),0xf000f0,false);
            pose.popPose();
            g.flush();
            pose.popPose();
        }
        label(g,reason,0,r.name().isBlank()?132:470,4,-1,true);
        if(w.showPilot(time)) {
            label(g,r.name(),0,573,2.45f,0xffff392b,true);
            label(g,r.plane().name,0,602,2.45f,0xffff392b,true);
            label(g,String.format(java.util.Locale.ROOT,"%.2f km",w.distance(time)/1000.),0,1137,2.3f,0xffff392b,true);
        }
        g.fillGradient(-260,height-247,260,height-71,0xab132126,0x70132126);
        String duration=String.format(java.util.Locale.ROOT,"%s  ( %s )   %d:%02d",tr("replay_duration"),w.jet.frame().name,r.seconds()/60,r.seconds()%60);
        label(g,duration,0,height-224,2.55f,-1,true);
        g.fillGradient(-96,height-184,96,height-114,0xe4b85b40,0xe4753828);
        label(g,Integer.toString(r.kills()),0,height-164,3.6f,-1,true);
        label(g,tr("replay_kills"),0,height-101,2.35f,0xffc6d1d2,true);
        pose.popPose();
        int opacity=(int)(255*w.dark(time));
        if(opacity>0) {
            g.flush();
            pose.pushPose();
            pose.translate(0,0,400);
            g.fill(0,0,g.guiWidth(),g.guiHeight(),opacity<<24);
            pose.popPose();
        }
    }
}
