package net.block_thunder.client.hud;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.client.replay.MissileCamera;
import net.block_thunder.client.view.FlightView;
import net.block_thunder.config.RadarStyle;
import net.block_thunder.radar.ScanFrame;

import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import static net.block_thunder.network.FlightNetwork.*;

final class RadarDisplay extends DisplayInk {
    private final RadarStyle style=RadarStyle.current();
    private final boolean green=style==RadarStyle.GREEN;
    private final int ink=style.ink(255), gridInk=style.ink(133), edge=style.ink(173),
        ruler=style.ink(115), beamInk=style.ink(102), mark=style.ink(107);
    private final int link=green?ink:0xffa5e6d9;
    private static final ResourceLocation FONT=texture("radar_modes");
    private static final String SYMBOLS="0123456789.-°x*TWSkmACDHKMPREFI";
    private final Status state;
    private final Aircraft craft;
    private final boolean metric;
    private final int limit,verticalLimit;
    private final double time;
    private final ScanFrame frame;
    private final RadarMotion motion;
    private final Vec3 origin;
    private record Echo(Vec3 delta,float az,float el,double distance) {}
    private final Echo selectedEcho;
    private final double age;

    private Echo echo(Blip blip) {
        return blip==target?selectedEcho:project(FlightView.contact(craft,blip,age));
    }

    private Echo project(Vec3 position) {
        Vec3 delta=position.subtract(origin);
        var angle=frame.angles(delta,(float)motion.az(),(float)motion.el(),state.width(),state.height());
        return new Echo(delta,angle.az(),angle.el(),delta.length());
    }
    private final double sweepAz, sweepEl;
    private final boolean search, track, multiTrack;
    private final Blip target;

    RadarDisplay(GuiGraphics gui, Aircraft craft, Status status, double time,Blip target) {
        super(gui);
        this.craft=craft;
        metric=craft.airframe().metricRadar();
        limit=craft.airframe().radarLimit();
        verticalLimit=craft.airframe().elevationLimit();
        this.time=time;
        state=status;
        origin=FlightView.sensor(craft);
        frame=ScanFrame.of(craft.attitude((float)(time%1)).forward(),new Vec3(0,1,0));
        search=state.mode()==SEARCH;
        track=state.mode()==TRACK;
        multiTrack=track && (state.sensors()&ESA)!=0;
        this.target=target;
        motion=RadarMotion.sample(craft.airframe(),state,craft.tickCount+time%1,target!=null);
        age=FlightView.age(state);
        selectedEcho=target==null?null:project(FlightView.contact(craft,target,age));
        // Entity age advances monotonically even when world time is corrected.
        var sweep=motion.sweep();
        sweepAz=motion.az()+sweep.azimuth();
        sweepEl=motion.el()+sweep.elevation();
    }

    private double x(double az) { return 343.5 + az * 415 / (2*limit); }
    private double elevation(double el) { return 254.5 - el * 405 / (4*verticalLimit); }
    private double y(double distance) { return 457 - distance*405/motion.range(); }

    void render() {
        var mc=Minecraft.getInstance();
        if(search && !MissileCamera.active() && !mc.options.getCameraType().isFirstPerson()) scanMarks();
        double w=mc.getWindow().getWidth()/mc.getWindow().getGuiScale();
        double h=mc.getWindow().getHeight()/mc.getWindow().getGuiScale();
        float scale=(float)Math.min(h/1440, .72*Math.min((w-4)/591,(h-4)/480));
        double left=Mth.clamp(w-h*136/1440-551*scale,2,w-591*scale-2);
        double top=Mth.clamp(h*875.5/1440-254.5*scale,2,h-480*scale-2);
        push(left,top,scale);
        int coverage=craft.airframe().radarCoverage(state.range());
        double boundary=y(coverage);
        if(boundary>52) rect(136,52,551,boundary,0x80000000);
        rect(136,boundary,551,457,style.panel);
        if(state.mode()!=OFF)grid();
        else for(int i=1;i<4;i++)rect(136,51+405*i*.25,551,53+405*i*.25,ruler);
        if(search) filters();
        g.flush();
        if(search || track || !state.missiles().isEmpty() || !state.trails().isEmpty()) {
            // 1.21.1 takes scissor coordinates in screen space.
            g.enableScissor((int)Math.floor(left+136*scale),(int)Math.floor(top+52*scale),
                (int)Math.ceil(left+551*scale),(int)Math.ceil(top+457*scale));
            try {
                if(search || multiTrack)for(Blip b:state.contacts()) {
                    if (!b.radarContact() || b==target) continue;
                    Echo e=echo(b);
                    if(Math.abs(e.az)<=limit && e.distance<=coverage)aircraftReturn(b,e);
                }
                if(!track || multiTrack) for(var m:state.missiles()) {
                    if(m.friendly() || m.opticalOnly() || m.selected()) continue;
                    missileReturn(project(m.pos().add(m.motion().scale(age))),m.motion());
                }
                for(Trail trail:state.trails()) friendlyMissile(trail);
                // A coasting return can drift outside coverage before the next sweep.
                boolean visibleTarget=target!=null && (coverage==state.range() || echo(target).distance<=coverage);
                if (search && !visibleTarget) {
                    double x=x(motion.cursorAz()), y=y(motion.cursor());
                    double height=craft.airframe().radarCursorHalfHeight(motion.range());
                    for (int side=-1;side<=1;side+=2) line(x+side*CURSOR_X,Math.max(boundary,y-height),x+side*CURSOR_X,y+height,3,ink);
                }
                if(visibleTarget) {
                    boolean circle=target.missile() && FlightView.interceptCircle(state,target);
                    if(!target.missile()) aircraftReturn(target,selectedEcho);
                    else if(circle) circle(x(echo(target).az),y(echo(target).distance),17.8,2.6,ink);
                    else missileReturn(echo(target),target.velocity());
                    selection(target,circle,boundary);
                }
                g.flush();
            } finally { g.disableScissor(); }
        }
        if(search && top+510*scale<h) signalIcons();
        if(state.mode()==OFF) {
            g.drawCenteredString(mc.font,"INS",344,24,ink);
            label((state.range()==18500?"18.5":Integer.toString(state.range()/1000))+" km",550,46,true,true);
        } else labels();
        g.flush();
        pop();
    }

    private void grid() {
        double center=motion.az(), half=motion.width()*.5;
        double a=x(center-half), b=x(center+half);
        if(search || track) {
            if(metric && search) {
                for(double az=center+half-15;az>center-half;az-=15) rect(x(az)-1,52,x(az)+1,457,gridInk);
            } else {
                for(int i=0; i<half; i+=15) {
                    for(int side=-1; side<=1; side+=2) {
                        double mid=center+i*side;
                        rect(x(mid-.5),52,x(mid+.5),457,i==0 ? edge : gridInk);
                        if(i==0) break;
                    }
                }
            }
            rect(a,456,b,457,track?edge:gridInk);
        }
        double stroke=track?.5:search?1:.75;
        for(int i=1;i<4;i++) {
            double row=52+405*i*.25;
            rect(a,row-stroke,b,row+stroke,search||track?gridInk:edge);
            if(track) rect(542,row-1,551,row+1,edge);
        }
        if(track) rect(550,52,551,457,edge);
        else {
            rect(Math.max(136,a-1),52,a+1,457,gridInk);
            rect(b-1,52,Math.min(551,b+1),457,search?edge:gridInk);
        }
        for(int i=-1;i<=1;i++) {
            double e=elevation(verticalLimit*i);
            line(136,e,i==0?148:157,e,5,ruler);
        }
        if(search) {
            double beam=Mth.clamp(x(sweepAz)-4.5,a,b-9);
            rect(beam,52,beam+9,457,beamInk);
            double high=elevation(motion.el()+motion.height()*.5),low=elevation(motion.el()-motion.height()*.5);
            line(115,high,136,high,5,ruler);
            line(115,high,115,low,5,ruler);
            line(115,low,136,low,5,ruler);
            line(136,elevation(sweepEl),148,elevation(sweepEl),5,ruler);
            rect(113,435,131,443,target==null?ink:ruler);
        } else {
            double e=elevation(track&&target!=null?echo(target).el:motion.el());
            rect(125,e-1.5,136,e+1.5,mark);
            if(!track) {
                boolean auto=state.mode()==DOGFIGHT;
                if(auto) rect(a,52,b,457,style.ink(59));
                if(auto || state.sweep()>0) {
                    double phase=auto ? time%8/8 : Mth.clamp(1-(state.sweep()-FlightView.age(state))/8,0,1);
                    double width=Math.min(3,(b-a)/3);
                    double moving=a+(b-a-width)*(1-Math.abs(phase*2-1));
                    rect(moving,52,moving+width,457,beamInk);
                }
            }
        }
    }

    private void selection(Blip hit,boolean circle,double boundary) {
        double px=x(echo(hit).az),py=y(echo(hit).distance);
        boolean cursor=hit.missile() && !track && (circle || state.armed() && !craft.infrared());
        double r=track?13:cursor?CURSOR_X:17.75;
        int bars=track || cursor?ink:style.ink(hit.missile()?94:200);
        for(int i=-1;i<=1;i+=2) line(px+i*r,Math.max(boundary,py-10.5),px+i*r,py+10.5,3,bars);
        if(track) {
            rect(528,py-1.5,551,py+1.5,mark);
            for(double t=py+12;t<457;t+=15) rect(px-1,t,px+1,Math.min(457,t+9),ink);
            rect(px-5,455,px+5,457,ink);
        } else rect(hit.missile()?514:467,py-2.5,551,py+2.5,ruler);
    }

    private void aircraftReturn(Blip aircraft,Echo e) {
        Vec3 d=e.delta;
        Vec3 future=d.add(aircraft.velocity());
        double dx=Mth.wrapDegrees(frame.bearing(future)-frame.bearing(d))*415/(2*limit);
        double dy=y(future.length())-y(e.distance);
        int color=style.ink(alpha(aircraft.memory(),time));
        push(x(e.az),y(e.distance),1);
        if(Math.hypot(dx,dy)>.0001) {
            g.pose().mulPose(Axis.ZP.rotation((float)Math.atan2(dx,-dy)));
            line(0,-32,0,-18,2.8,color);
        }
        if (aircraft.friendly()) rect(-8,-14,8,-11,color);
        aircraftIcon(color);
        pop();
    }

    // 14.09.55.79, 1440p. The scope uses the small two-fin silhouette,
    // with a gap before its velocity stroke. The larger filter icon stays fixed.
    private void missileReturn(Echo e,Vec3 velocity) {
        push(x(e.az),y(e.distance),1);
        double right=velocity.dot(frame.right()), forward=velocity.dot(frame.forward());
        double speed=Math.hypot(right,forward);
        if(speed>.001) {
            g.pose().mulPose(Axis.ZP.rotation((float)Math.atan2(right,forward)));
            double tip=Math.clamp(speed*1.2,21,90);
            line(0,-13,0,-tip,2.2,style.ink(118));
        }
        int body=style.ink(225);
        quad(0,-10,1.2,-7,-1.2,-7,0,-10,body);
        rect(-1.2,-7,1.2,9.5,body);
        quad(-2.5,1,-1.2,-2,1.2,-2,2.5,1,body);
        quad(-3.1,9.5,-1.2,6,1.2,6,3.1,9.5,body);
        pop();
    }

    private void friendlyMissile(Trail trail) {
        if(!trail.own() && (!search || !trail.friendly()) || trail.own() && Trail.heat(trail.model()) && trail.guidance()==null)return;
        Vec3 d=trail.pos().add(trail.velocity().scale(age)).subtract(origin);
        double az=frame.bearing(d);
        double px=x(az),py=y(d.length());
        if(!trail.own()) {
            if(Math.abs(az)<=limit && d.lengthSqr()<=180*180 && Math.abs(az-motion.az())<=motion.width()*.5
                    && Math.abs(frame.angles(d,0,0,0,0).el()-motion.el())<=motion.height()*.5)
                quad(px,py-6,px+3.5,py,px,py+6,px-3.5,py,ink);
            return;
        }
        Guidance guide=trail.guidance();
        if(guide!=null) guidanceLine(trail,guide,d,px,py);
        if(inside(px,py))circle(px,py,3,3,link);
    }

    private static boolean inside(double x,double y) {
        return x>=136 && x<=551 && y>=52 && y<=457;
    }

    // Clip from both ends before generating any dashes. If both contacts
    // leave through the same edge, use an inset edge trace with open chevrons.
    record Segment(double x,double y,double ex,double ey,boolean startOut,boolean endOut) {}
    static Segment clip(double x,double y,double ex,double ey) {
        boolean a=!inside(x,y),b=!inside(ex,ey);
        double dx=ex-x,dy=ey-y,lo=0,hi=1;
        if(dx!=0) {
            double u=(141-x)/dx,v=(546-x)/dx;
            lo=Math.max(lo,Math.min(u,v));hi=Math.min(hi,Math.max(u,v));
        } else if(x<141 || x>546)hi=-1;
        if(dy!=0) {
            double u=(57-y)/dy,v=(452-y)/dy;
            lo=Math.max(lo,Math.min(u,v));hi=Math.min(hi,Math.max(u,v));
        } else if(y<57 || y>452)hi=-1;
        if(lo<=hi && (!a || !b || (hi-lo)*Math.hypot(dx,dy)>18))
            return new Segment(a?x+dx*lo:x,a?y+dy*lo:y,b?x+dx*hi:ex,b?y+dy*hi:ey,a,b);
        double sx=Math.clamp(x,141,546),sy=Math.clamp(y,57,452);
        double tx=Math.clamp(ex,141,546),ty=Math.clamp(ey,57,452);
        if(a && b && Math.hypot(sx-tx,sy-ty)<28) {
            double length=Math.max(1,Math.hypot(343.5-sx,254.5-sy));
            sx+=32*(343.5-sx)/length;
            sy+=32*(254.5-sy)/length;
        }
        return new Segment(sx,sy,tx,ty,a,b);
    }

    private void outside(double x,double y,double px,double py) {
        double d=Math.max(.01,Math.hypot(px-x,py-y)),u=(px-x)/d,v=(py-y)/d;
        for(int side=-1;side<=1;side+=2)
            line(x+u*3,y+v*3,x-u*5+v*side*5,y-v*5-u*side*5,2,link);
    }

    private void guidanceLine(Trail trail,Guidance guide,Vec3 missile,double px,double py) {
        Vec3 estimate=guide.estimate().add(guide.drift().scale(age)).subtract(origin);
        boolean designated=target!=null && target.entity()==trail.target() && !target.memory();
        boolean aligned=guide.linked() && designated;
        double ex=x(aligned?selectedEcho.az:frame.bearing(estimate));
        double ey=y(aligned?selectedEcho.distance:estimate.length());
        // Do not draw a spurious full-width chord across the rear azimuth seam.
        if(Math.abs(ex-px)>415*180.0/(2*limit) && !inside(px,py) && !inside(ex,ey))
            ex+=Math.copySign(415*360.0/(2*limit),px-ex);
        Segment s=clip(px,py,ex,ey);
        if(s.startOut)outside(s.x,s.y,px,py);
        if(s.endOut)outside(s.ex,s.ey,ex,ey);
        boolean intercept=designated && FlightView.interceptCircle(state,target);
        boolean active=guide.radiating() || trail.phase()==Phase.HEAT;
        if(!s.endOut && !active && !intercept)circle(ex,ey,14,2,link);
        if(!s.endOut && guide.linked() && !designated)
            for(int side=-1;side<=1;side+=2)line(ex+side*17.75,ey-10.5,ex+side*17.75,ey+10.5,3,link);
        double dx=s.ex-s.x,dy=s.ey-s.y,len=Math.hypot(dx,dy);
        double end=len-(s.endOut?5:intercept?18:active?8:14);
        if(end<=4)return;
        dx/=len;
        dy/=len;
        if(active) {
            line(s.x+4*dx,s.y+4*dy,s.x+end*dx,s.y+end*dy,1.9,link);
            return;
        }
        for(double i=4;i<end;i+=13) {
            double j=Math.min(i+8,end);
            line(s.x+dx*i,s.y+dy*i,s.x+dx*j,s.y+dy*j,1.9,link);
        }
        if(!Trail.heat(trail.model()) && end>24) {
            double fraction=guide.dashedFraction(estimate.distanceTo(missile));
            double m=4+(end-4)*fraction;
            double mx=s.x+m*dx,my=s.y+m*dy;
            line(mx-4*dy,my+4*dx,mx+4*dy,my-4*dx,2,link);
        }
    }

    private void missileIcon(int color) {
        quad(0,-15,1.6,-11,-1.6,-11,0,-15,color);
        rect(-1.6,-11,1.6,15,color);
        for(int t=3;t<=15;t+=12) quad(-4,t,-1.6,t-6,1.6,t-6,4,t,color);
    }

    private void aircraftIcon(int c) {
        quad(0,-8,1.45,-4,-1.45,-4,0,-8,c);
        rect(-1.45,-4,1.45,6.5,c);
        quad(-6.3,2,-1.45,-3.2,1.45,-3.2,6.3,2,c);
        quad(-3.9,6,-1.45,2.8,1.45,2.8,3.9,6,c);
    }

    private void filters() {
        for(int row=0;row<7;row++) {
            push(571,149+row*48,1);
            int filter=green ? row==0 ? ink : 0x68003b00 : 0x99000000;
            rect(-18,-18,18,18,green?(row<4?0x38006400:0x28006400):(row<4?0x38000000:0x28000000));
            switch(row) {
                case 0 -> {
                    for(int i=-1;i<=1;i++) {
                        int px=i==0?7:-6;
                        line(-11,8*i,px-3,8*i,1.5,filter);
                        line(px+3,8*i,11,8*i,1.5,filter);
                        circle(px,8*i,3.2,1.35,filter);
                    }
                }
                case 1 -> { g.pose().scale(1.6f,1.75f,1); aircraftIcon(filter); }
                case 2 -> {
                    line(-10,-10,10,10,1.8,filter);
                    line(10,-10,-10,10,1.8,filter);
                    rect(-1.6,-2,1.6,12,filter);
                    circle(0,-5,3.1,3.1,filter);
                }
                case 3 -> missileIcon(filter);
                default -> {
                    double r=4.5+(row-4)*2;
                    circle(0,0,r,r,filter);
                    line(-r*.58,r*.58,-11,11,2,filter);
                }
            }
            pop();
        }
    }

    private void signalIcons() {
        int color=style.marker(green?232:125);
        for (int radius=8;radius<=20;radius+=6) {
            for(int i=-6;i<6;i++) {
                double a=i*.13,b=(i+1)*.13;
                line(146+Math.sin(a)*radius,505-Math.cos(a)*radius,
                     146+Math.sin(b)*radius,505-Math.cos(b)*radius,2.4,color);
            }
        }
        circle(146,505,2,2,color);
        for(int i=0;i<2;i++) {
            double x=198-7*i,y=508-5*i;
            line(x-10,y-13,x,y,2.4,color);
            if(i==0) line(x+9,y-13,x,y,2.4,color);
            line(x-10,y-13,x,y-16,2.4,color);
            line(x,y-16,x+9,y-13,2.4,color);
        }
    }

    private void label(String text,double x,double baseline,boolean right,boolean outline) {
        atlas(FONT,SYMBOLS,text,x-2-(right?text.length()*15:0),baseline-22,19,28,outline && !green?0:1,ink);
    }

    static String modeTitle(int mode,int sensors) {
        String title=switch(mode) {
            case TRACK -> "TRK PD";
            case HELMET -> "HMS PD";
            case DOGFIGHT -> "ACM PD";
            default -> (sensors&PD)!=0?"SRC PD":"TWS";
        };
        if((sensors&(ESM|IRST))==0)return title;
        return ((sensors&ESM)!=0?"ESM":"IRST")+" "+title.replace(" PD","");
    }

    private void labels() {
        String title=modeTitle(state.mode(),state.sensors());
        label(title,313.5-title.length()*7.5,21.5,false,true);
        if((state.sensors()&SHOW_FRIENDS)!=0)label("IFF",471.5,21.5,false,true);
        label((state.range()==18500?"18.5":Integer.toString(state.range()/1000))+" km",550,46,true,true);
        label("0 km",550,477,true,true);
        int left=search||track?133:122;
        label(verticalLimit+"°",left,elevation(verticalLimit)-2,true,true);
        label("-"+verticalLimit+"°",left,elevation(-verticalLimit)+20,true,true);
        if(!search) label("0°",122,259.5,true,true);
        if(track) label("0°",328.5,49,false,true);
        else {
            label(state.width()+"°x"+state.height()+"°"+(state.mode()==HELMET?"":"*"),search?138:140,46,false,true);
            label((2*limit)+"°",search?135:133,76,true,true);
            label("-"+limit+"°",search?141:138,search?77:76,false,!search);
            label(limit+"°",search?545:550,search?77:76,true,!search);
        }
    }

    private FlightView.Point project(double az,double el) {
        double a=Math.toRadians(az), b=Math.toRadians(el);
        Vec3 dir=frame.forward().scale(Math.cos(a)*Math.cos(b))
            .add(frame.right().scale(Math.sin(a)*Math.cos(b))).add(frame.up().scale(Math.sin(b)));
        double distance=target==null ? motion.range() : Math.max(1,echo(target).distance);
        return FlightView.project(origin.add(dir.scale(distance)),g.guiWidth(),g.guiHeight());
    }

    private void scanMarks() {
        double scale=g.guiHeight()/1440.0;
        for(int i=0;i<2;i++) {
            double lo=0,hi=1;
            boolean horizontal=i==0;
            for(int j=0;j<12;j++) {
                double k=(lo+hi)*.5;
                var p=project(horizontal?sweepAz:motion.az()+motion.width()*.5*k,
                    horizontal?motion.el()+motion.height()*.5*k:sweepEl);
                double gap=48*scale;
                if(p!=null && p.x()>=gap && p.y()>=gap && p.x()<=g.guiWidth()-gap && p.y()<=g.guiHeight()-gap) lo=k;
                else hi=k;
            }
            double a=horizontal?sweepAz:motion.az()+motion.width()*.5*lo;
            double b=horizontal?motion.el()+motion.height()*.5*lo:sweepEl;
            var first=project(horizontal?a-1.4:a,horizontal?b:b-1.45);
            var last=project(horizontal?a+1.4:a,horizontal?b:b+1.45);
            if(first==null||last==null) continue;
            double cx=(first.x()+last.x())*.5, cy=(first.y()+last.y())*.5;
            double angle=Math.atan2(last.y()-first.y(),last.x()-first.x());
            double r=(horizontal?38:47.5)*scale, dx=Math.cos(angle)*r,dy=Math.sin(angle)*r;
            line(cx-dx,cy-dy,cx+dx,cy+dy,5*scale,style.marker(green?100:77));
        }
    }
}
