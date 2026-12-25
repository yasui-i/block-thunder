package net.block_thunder.client.hud;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.client.replay.CombatVisuals;
import net.block_thunder.client.replay.MissileCamera;
import net.block_thunder.client.view.FlightView;
import net.block_thunder.missile.HeatSearch;
import net.block_thunder.network.FlightNetwork;

import net.block_thunder.network.FlightNetwork.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;

/** Flight-control reticle and optical ID. Optical observations never select radar tracks. */
final class OpticalDisplay extends DisplayInk {
    private final int w,h;
    // In 1440p coordinates. Reserve the radar readouts before positioning optical labels.
    private record Area(double x, double y, double right, double bottom) {
        boolean overlaps(double x0,double y0,double x1,double y1) {
            return x1>x && x0<right && y1>y && y0<bottom;
        }
    }
    private final ArrayList<Area> occupied=new ArrayList<>();
    private final float scale;
    private final FlightMessages type;
    private final Blip designated;
    private final boolean chinese;
    private static final int STEPS=384;
    private static final double[] COS=new double[STEPS+1],SIN=new double[STEPS+1];
    static {
        for(int i=0;i<=STEPS;i++) {
            double angle=2*Math.PI*i/STEPS;
            COS[i]=Math.cos(angle);
            SIN[i]=Math.sin(angle);
        }
    }
    private final Minecraft mc=Minecraft.getInstance();

    OpticalDisplay(GuiGraphics g,FlightMessages text,Blip target) {
        super(g);
        type=text;
        designated=target;
        chinese=text.chinese();
        w=g.guiWidth();
        h=g.guiHeight();
        scale=h/1440f;
    }

    @Override void quad(double ax,double ay,double bx,double by,double cx,double cy,double dx,double dy,int ink) {
        var out=g.bufferSource().getBuffer(FlightMessages.TEXT);
        var pose=g.pose().last().pose();
        solid(out,pose,ax,ay,ink);
        solid(out,pose,dx,dy,ink);
        solid(out,pose,cx,cy,ink);
        solid(out,pose,bx,by,ink);
    }

    void contacts(Aircraft craft, Status state) {
        double dt=FlightView.age(state);
        Vec3 viewer=FlightView.sensor(craft);
        if(MissileCamera.active()) {
            double x=w*.5/scale,y=h*.5/scale;
            occupied.add(new Area(x-146,y-62,x+146,y+62));
        }
        var radarFix=designated==null?null:FlightView.opticalFix(state,designated);
        if(radarFix!=null) {
            var anchor=FlightView.project(FlightView.marker(craft,radarFix,dt),w,h);
            if(anchor!=null) {
                double x=anchor.x()/scale, y=anchor.y()/scale;
                occupied.add(new Area(x-58,y-(radarFix.pilot().isEmpty()?74:112),x+190,y+108));
            }
        }
        var drawn=new it.unimi.dsi.fastutil.ints.IntOpenHashSet(state.contacts().size());
        for (Blip entry:state.contacts()) {
            Blip b=entry;
            if (radarFix!=null && b.entity()==radarFix.entity() && radarFix.visible()) b=radarFix;
            if (!b.visible() || !drawn.add(b.entity()) || b.entity()==craft.getId() || CombatVisuals.destroyed(b.entity())) continue;
            Vec3 point=FlightView.marker(craft,b,dt);
            int label=type.aircraftLabel(b.frame());
            if(label<0)continue;
            draw(point,viewer,label,b.pilot(),b.friendly(),b.selected() || (craft.infrared() && state.armed()),false,designated!=null && b.entity()==designated.entity());
        }
        // Other mods own their projectile models. Draw only a sighting, never
        // a second proxy, and keep powered sightings independent of radar power.
        for(var m:state.missiles()) if(m.visible() && !m.friendly())
            draw(m.pos().add(m.motion().scale(dt)),viewer,chinese?3:4,"",false,false,true,m.selected());
        for (Trail t:state.trails()) {
            if (!t.visible() || t.own() || !Trail.burning(t.model(),t.life()+dt)) continue;
            boolean marked=designated!=null && designated.missile() && designated.entity()==-t.id();
            draw(FlightView.storePosition(t,Vec3.ZERO,dt),viewer,chinese?3:4,"",t.friendly(),false,true,marked);
        }
    }

    private void draw(Vec3 world, Vec3 viewer, int label, String name, boolean friend, boolean selected, boolean missile, boolean radar) {
        var pt=FlightView.project(world,w,h);
        if (pt==null) return;
        double distance=world.distanceTo(viewer);
        if (distance>=FlightNetwork.VISUAL_RANGE) return;
        int alpha=(int)(240*Math.clamp((FlightNetwork.VISUAL_RANGE-distance)/6000,.0,1));
        if (alpha<8) return;
        int ink=alpha<<24|(friend?0x397cf2:0xe32b16);
        push(pt.x(),pt.y(),scale);
        boolean incoming=missile && !friend;
        if(incoming) {
            // A closed, shaded diamond. All three layers use the same anchor as the radar box.
            type.sprite(-16,-16,350,550,32,32,alpha<<24|0xffffff);
            type.sprite(-16,-16,384,550,32,32,ink);
        } else if (missile || selected || distance<5200) {
            for(int sx=-1;sx<=1;sx+=2) for(int sy=-1;sy<=1;sy+=2) {
                line(sx*5,sy*14,sx*14,sy*5,4.4,alpha<<24|0x1a1a22);
                line(sx*5,sy*14,sx*14,sy*5,2.1,missile?ink:alpha<<24|0xbcc0c6);
            }
        }
        if (!missile) {
            quad(-6,-16,6,-16,0,-9,0,-9,alpha<<24|0x292933);
            quad(-5,-15,5,-15,0,-10,0,-10,ink);
        }
        int pad=selected?24:0;
        if (!missile && Math.abs(pt.x()-w*.5)<54*scale && Math.abs(pt.y()-h*.42)<49*scale)
            pad=Math.max(20,pad);
        double px=pt.x()/scale, py=pt.y()/scale;
        int half=Math.max(56,name.isEmpty()?0:(int)Math.ceil(mc.font.width(name)*1.275));
        // A visual ID and a radar designation are separate. For their shared
        // target retain the close optical label and distance, as in the reference.
        int extra=name.isEmpty()?0:29;
        // Missile IDs and ranges stay on their own diamonds, even in a salvo.
        int top=missile || radar ? (incoming?-51:-48-extra) : row(px,py,half,32+extra,19+pad,true);
        int bottom=missile || radar ? (incoming?17:20) : row(px,py,half,32,(incoming?17:12)+pad,false);
        if(top!=Integer.MIN_VALUE) {
            int nameY=top+extra;
            if (!name.isEmpty()) {
                push(0,nameY-14,2.55f);
                g.drawCenteredString(mc.font,name,0,-4,ink);
                pop();
            }
            if(incoming) {
                push(0,nameY+16,1.08f);
                type.sprite(-56,-16,label*116,514,112,32,ink);
                pop();
            } else type.contactLabel(label,nameY,ink);
        }
        if(bottom==Integer.MIN_VALUE){pop();return;}
        int distanceY=bottom;
        String km=visualDistance(distance);
        int x=-((km.length()-4)*13+6+7+13+20)/2;
        for (int i=0;i<km.length();i++) {
            char c=km.charAt(i);
            int idx="0123456789.km".indexOf(c);
            int advance=c==' '?6:c=='.'?7:c=='m'?20:13;
            if (idx>=0) type.sprite(x+advance/2-12,distanceY,idx*26,550,24,32,ink);
            x+=advance;
        }
        pop();
    }

    // Preserve the target's X coordinate. Stack crowded rows vertically,
    // dropping a row if neither side has space close to the marker.
    private int row(double x,double y,int half,int height,int gap,boolean above) {
        for(int step=0;step<5;step++) {
            for(int side=0;side<2;side++) {
                boolean up=above==(side==0);
                int offset=up ? -gap-height-32*step : gap+32*step;
                double top=y+offset,bottom=top+height;
                if(top<0 || bottom>h/scale)continue;
                boolean clear=true;
                for(Area area:occupied)
                    if(area.overlaps(x-half,top,x+half,bottom)){clear=false;break;}
                if(clear) {
                    occupied.add(new Area(x-half,top,x+half,bottom));
                    return offset;
                }
            }
        }
        return Integer.MIN_VALUE;
    }

    void seeker(Aircraft craft, Status state, double time, Vec3 nose, Vec3 aim) {
        if(!state.armed()) return;
        if(!craft.infrared()) {
            radarSeeker(craft,state,nose);
            return;
        }
        boolean lost=state.lostPoint()!=null;
        double age=time-(lost?state.lostAt():state.armedAt());
        Blip lock=null;
        for (Blip b:state.contacts()) if((b.flags()&Blip.IR)!=0) { lock=b; break; }
        // The recording pulses while searching. Both red rings stay visible
        // throughout tracking. Only loss flashes the last known position.
        if (lock==null && (age<0 || (int)(age/5)%2!=0 || lost && age>=40)) return;
        boolean red=lost || lock!=null;
        int color=red ? 0xeac3291b : 0xe8eeeeee;
        var camera=mc.gameRenderer.getMainCamera();
        Vec3 origin=craft.getPosition(camera.getPartialTickTime()).add(0,Aircraft.SENSOR_Y,0);
        cone(nose,color,red);
        Vec3 cue=state.tick()-state.armedAt()<10 ? nose : HeatSearch.cue(nose,aim);
        Vec3 target=lost ? state.lostPoint() : lock==null ? origin.add(cue.scale(2400))
            : FlightView.marker(craft,lock,FlightView.age(state));
        var point=FlightView.project(target,w,h);
        if (point!=null) {
            push(point.x(),point.y(),scale);
            stroke(0,0,red?39:34,96,color,false,red?4:2);
            pop();
        }
    }

    // Project the server's cone into the current camera. Sample the same
    // antialiased cross-section as the small ring along the projected normal.
    private void cone(Vec3 nose,int color,boolean red) {
        var camera=mc.gameRenderer.getMainCamera();
        double f=720/FlightView.tangent();
        double x=-nose.dot(new Vec3(camera.getLeftVector())),y=-nose.dot(new Vec3(camera.getUpVector()));
        double z=nose.dot(new Vec3(camera.getLookVector()));
        double lateral=Math.hypot(x,y);
        double u=lateral>1e-7 ? x/lateral : 1, v=lateral>1e-7 ? y/lateral : 0;
        double slope=HeatSearch.SLOPE, half=red?4:2;
        if (z+slope*lateral<=.05) return;
        push(w*.5,h*.5,scale);
        var out=g.bufferSource().getBuffer(FlightMessages.TEXT);
        var pose=g.pose().last().pose();
        double lastX=0,lastY=0,lastNX=0,lastNY=0;
        boolean connected=false;
        for (int i=0;i<=STEPS;i++) {
            double a=COS[i], b=SIN[i];
            double depth=z-slope*lateral*a;
            if (depth<=.05) {connected=false;continue;}
            double p=f*(lateral+slope*z*a)/depth, q=f*slope*b/depth;
            double px=u*p-v*q, py=v*p+u*q;
            double r=z*a-slope*lateral, len=Math.sqrt(r*r+b*b);
            double nx=half*(u*r-v*b)/len, ny=half*(v*r+u*b)/len;
            if (connected) {
                edge(out,pose,lastX-lastNX,lastY-lastNY,color,false);
                edge(out,pose,px-nx,py-ny,color,false);
                edge(out,pose,px+nx,py+ny,color,true);
                edge(out,pose,lastX+lastNX,lastY+lastNY,color,true);
            }
            lastX=px; lastY=py; lastNX=nx; lastNY=ny;
            connected=true;
        }
        pop();
    }

    private static void edge(com.mojang.blaze3d.vertex.VertexConsumer out,org.joml.Matrix4f pose,
                             double x,double y,int color,boolean outer) {
        out.addVertex(pose,(float)x,(float)y,0).setColor(color)
            .setUv((outer?400.5f:527.5f)/1024,18f/FlightMessages.ATLAS_HEIGHT).setLight(0xf000f0);
    }

    // Match the apparent radius of the supplied PL-12A clip at 70 degrees FOV.
    // This is a HUD approximation. A track can be usable well before active handoff.
    private static final double HALF_ANGLE=Math.atan(1120*Math.tan(Math.toRadians(35))/720);
    private void radarSeeker(Aircraft craft,Status state,Vec3 nose) {
        if((Math.floorMod(state.tick()-state.armedAt(),10)+FlightView.age(state))%10>=5) return;
        if(MissileCamera.active()) {
            double x=w*.5/scale,y=h*.5/scale;
            occupied.add(new Area(x-146,y-62,x+146,y+62));
        }
        Vec3 target=designated==null ? null : FlightView.marker(craft,FlightView.opticalFix(state,designated),FlightView.age(state));
        boolean captured=target!=null && !designated.memory() && !designated.friendly() &&
            state.progress()==100 && target.subtract(FlightView.sensor(craft)).normalize().dot(nose)>=Math.cos(HALF_ANGLE);
        int color=captured ? 0xffed2617 : 0xffeeeeee;
        var cam=mc.gameRenderer.getMainCamera();
        double x=-nose.dot(new Vec3(cam.getLeftVector())),y=-nose.dot(new Vec3(cam.getUpVector()));
        double z=nose.dot(new Vec3(cam.getLookVector()));
        double radial=Math.hypot(x,y),angle=Math.atan2(radial,z);
        double f=720/FlightView.tangent();
        // Project a constant angular circle, keeping it round while looking sideways.
        double radius=f*Math.tan(HALF_ANGLE)/Math.max(.34,Math.cos(angle*.5));
        double d=radius*angle/(HALF_ANGLE*Math.max(1e-8,radial));
        if(angle<Math.PI-.01 && Math.abs(d*radial-radius)<Math.hypot(w/scale/2,720)+4)
            drawRing(w*.5,h*.5,x*d,y*d,radius,384,color,false);
        if(target==null)return;
        var p=FlightView.project(target,w,h);
        if(p!=null) {
            drawRing(p.x(),p.y(),0,0,23,96,color,false);
            if(captured) drawRing(p.x(),p.y(),0,0,30,96,color,true);
        }
    }

    private void drawRing(double x,double y,double dx,double dy,double radius,int n,int color,boolean gaps) {
        push(x,y,scale);
        stroke(dx,dy,radius,n,color,gaps,3);
        pop();
    }

    // Sample the 128-texel coverage profile along the normal of a segmented ring.
    private void stroke(double x,double y,double radius,int count,int color,boolean gaps,double half) {
        var out=g.bufferSource().getBuffer(FlightMessages.TEXT);
        var pose=g.pose().last().pose();
        // Both ring sizes (96 and 384) are exact subdivisions of the same table.
        int stride=STEPS/count;
        double inner=radius-half,outer=radius+half;
        for(int i=0;i<count;i++) {
            if(gaps && (i%24<2 || i%24>=22))continue;
            int a=i*stride,b=a+stride;
            edge(out,pose,x+COS[a]*inner,y+SIN[a]*inner,color,false);
            edge(out,pose,x+COS[b]*inner,y+SIN[b]*inner,color,false);
            edge(out,pose,x+COS[b]*outer,y+SIN[b]*outer,color,true);
            edge(out,pose,x+COS[a]*outer,y+SIN[a]*outer,color,true);
        }
    }
}
