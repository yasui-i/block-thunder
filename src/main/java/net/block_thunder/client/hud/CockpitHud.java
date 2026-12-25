package net.block_thunder.client.hud;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Attitude;
import net.block_thunder.client.audio.FlightEffects;
import net.block_thunder.client.render.HudCombiner;
import net.block_thunder.client.view.FlightView;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector4f;

import static net.block_thunder.network.FlightNetwork.*;

/** Collimated symbology. The clear window is measured from the source cockpit
 * cubes in model pixels. Project each stroke with the actual world camera so
 * that free look, inverted flight and optical zoom all move with the glass. */
final class CockpitHud extends DisplayInk {
    private static final int GREEN=0xff8aff95, GLOW=0x7030a65b;
    private static final int BOUND=500;
    // The pitch scale is independent of the glass depth and camera zoom.
    // The recording puts two 5-degree intervals across the central 62% of the glass.
    private static final int PITCH_STEP=5;
    private static final double PITCH_SPACING=310;
    private static final String[] HEADINGS=new String[36];
    private static final double[] ARC_X=new double[25],ARC_Y=new double[25];
    static {
        for(int i=0;i<36;i++)HEADINGS[i]=i<10?"0"+i:Integer.toString(i);
        for(int i=0;i<=24;i++) {
            ARC_X[i]=16*Math.cos(i*Math.PI/12);
            ARC_Y[i]=16*Math.sin(i*Math.PI/12);
        }
    }
    private final com.mojang.blaze3d.vertex.VertexConsumer strokes;
    private final org.joml.Matrix4f matrix;
    private final Vector4f center,u,v;
    private final double focal, pixel;
    private final int w,h;
    private boolean russian;
    private final double[] xy=new double[8];

    static void draw(GuiGraphics g,Aircraft plane,Status state,float partial) {
        var pose=plane.attitude(partial);
        var glass=HudCombiner.of(plane.airframe());
        double focal=BOUND/glass.tangent;
        Vec3 nose=pose.forward();
        if(nose.dot(new Vec3(Minecraft.getInstance().gameRenderer.getMainCamera().getLookVector()))<.25)return;
        new CockpitHud(g,pose,focal,glass.drop).instruments(plane,state,pose,partial);
    }

    private CockpitHud(GuiGraphics g,Attitude pose,double f,double drop) {
        super(g);
        // Draw only the collimated strokes over the physical combiner.
        strokes=g.bufferSource().getBuffer(net.minecraft.client.renderer.RenderType.gui());
        matrix=g.pose().last().pose();
        w=g.guiWidth();
        h=g.guiHeight();
        focal=f;
        pixel=2*f*FlightView.tangent()/Minecraft.getInstance().getWindow().getHeight();
        Vec3 up=pose.up(), front=pose.forward();
        // The HUD frame sits below the model’s pilot eye reference.
        center=FlightView.direction(front.subtract(up.scale(drop)));
        u=FlightView.direction(front.cross(up).scale(1/f));
        v=FlightView.direction(up.scale(-1/f));
    }

    private void vertex(int i,double x,double y) {
        double z=center.w+x*u.w+y*v.w;
        xy[i]=w*.5*(1+(center.x+x*u.x+y*v.x)/z);
        xy[i+1]=h*.5*(1-(center.y+x*u.y+y*v.y)/z);
    }

    private void stroke(double x,double y,double x2,double y2,double nx,double ny,double width,int ink) {
        double a=nx*width, b=ny*width;
        vertex(0,x+a,y+b);
        vertex(2,x2+a,y2+b);
        vertex(4,x2-a,y2-b);
        vertex(6,x-a,y-b);
        quad(strokes,matrix,xy[0],xy[1],xy[2],xy[3],xy[4],xy[5],xy[6],xy[7],ink);
    }

    private void mark(double x,double y,double x2,double y2) {
        if(Math.max(Math.max(Math.abs(x),Math.abs(y)),Math.max(Math.abs(x2),Math.abs(y2)))>BOUND)return;
        double dx=x2-x,dy=y2-y, length=Math.sqrt(dx*dx+dy*dy);
        if(length<.01)return;
        double nx=dy/(2*length),ny=-dx/(2*length);
        stroke(x,y,x2,y2,nx,ny,Math.max(7,pixel*1.75),GLOW);
        stroke(x,y,x2,y2,nx,ny,Math.max(3,pixel*1.03),russian?0xff97ffc3:GREEN);
    }

    // Single-stroke characters on a 5 by 7 grid, independent of language,
    // GUI scale and Minecraft font packs. Each pair is one x,y vertex.
    private static String glyph(char c) {
        return switch(c) {
            case '0' -> "103041453616050110";
            case '1' -> "012026 0646";
            case '2' -> "01103041420646";
            case '3' -> "003041423343453606 1333";
            case '4' -> "36300444";
            case '5' -> "4000033344453606";
            case '6' -> "40100105163645443303";
            case '7' -> "004026";
            case '8' -> "103041423313020110 1304051636454433";
            case '9' -> "43130201103041453606";
            case 'A' -> "0602204246 0444";
            case 'C' -> "4130100105163645";
            case 'D' -> "06002041452606";
            case 'E' -> "40000646 0333";
            case 'F' -> "400006 0333";
            case 'G' -> "41301001051636454323";
            case 'H', 'Н' -> "0006 4046 0343";
            case 'I' -> "0040 2026 0646";
            case 'K' -> "0006 400346";
            case 'M' -> "0600244046";
            case 'N' -> "06004640";
            case 'O' -> "103041453616050110";
            case 'P' -> "06003041423303";
            case 'R' -> "06003041423303 2346";
            case 'S' -> "413010010213334445361605";
            case 'T' -> "0040 2026";
            case 'W' -> "0006234640";
            case 'Y' -> "002340 2326";
            case 'Р' -> "06003041423303";
            case 'П' -> "06004046";
            case 'З' -> "003041423343453606 1333";
            case 'С' -> "4130100105163645";
            case 'Д' -> "06054546 0511203035";
            case 'Б' -> "4000063645443303";
            case 'В' -> "0600304142330343453606";
            case 'М' -> "0600244046";
            case 'Г' -> "060040";
            case 'А' -> "0602204246 0444";
            case 'И' -> "00064046";
            case 'О' -> "103041453616050110";
            case 'α' -> "424516050313233446";
            case '-' -> "0343";
            case '.' -> "2526";
            default -> "";
        };
    }

    private void text(String str,double x,double y,double size) {
        double unit=size/6, left=x-(str.length()*6-2)*unit/2;
        for(int j=0;j<str.length();j++,left+=size) {
            String path=glyph(str.charAt(j));
            double px=0,py=0;
            boolean join=false;
            for(int i=0;i<path.length();) {
                char ch=path.charAt(i++);
                if(ch==' ') { join=false;continue; }
                double tx=left+(ch-'0')*unit,ty=y+(path.charAt(i++)-'3')*unit;
                if(join)mark(px,py,tx,ty);
                join=true;
                px=tx;py=ty;
            }
        }
    }

    private void instruments(Aircraft plane,Status s,Attitude pose,float partial) {
        russian=plane.airframe()==net.block_thunder.aircraft.Airframe.SU30SM2;
        double heading=(pose.yaw()+540)%360;
        for(int i=(int)Math.floor(heading/5)-3;i<=Math.floor(heading/5)+4;i++) {
            double x=(i*5-heading)*18;
            if(Math.abs(x)>(russian?260:320))continue;
            mark(x,-364,x,i%2==0?-390:-377);
            if(i%2==0)text(HEADINGS[Math.floorMod(i/2,36)],x,-405,25);
        }
        mark(0,-374,0,-340);
        FlightPath path=flightPath(pose,FlightView.velocity(plane,s,partial),plane.grounded());
        if(russian) {
            sukhoi(plane,s,partial);
        } else {
            standard(plane,s,path,partial);
        }
        ladderAndVelocity(pose,path);
    }

    private void sukhoi(Aircraft plane,Status state,float partial) {
        double speed=plane.indicatedSpeed(partial),altitude=FlightView.sensor(plane).y;
        text(Long.toString(Math.round(speed)),-266,-280,34);
        text(Long.toString(Math.round(altitude)),266,-280,34);
        text(hundredths(Math.round(plane.mach(partial)*100)),-269,-228,29);
        long load=Math.round(FlightEffects.seatLoad(plane)*10.0);
        text((load<0?"-":"")+tenths(Math.abs(load)),-286,-169,30);
        if(state!=null && state.mode()!=OFF) {
            text((state.sensors()&IRST)!=0?"ОП":"РП",-398,-68,39);
            if(state.mode()==TRACK)text("АС",-391,-8,34);
            else if(state.mode()==SEARCH && (state.sensors()&(IRST|ESM))==0)
                text((state.sensors()&PD)!=0?"ОБЗ":"СНП",-391,-8,34);
            text(state.mode()==SEARCH?"ДВБ":"БВБ",390,255,38);
        }
        if(plane.throttle()<.15)text("МГ",-380,292,39);
        int slot=plane.nextStore();
        if(slot>=0)text(plane.missileModel(slot)==17?"Р-74М":plane.shortRange(slot)?"Р-74М2":"Р-77-1",357,385,33);
        int n=plane.airframe().stores.length;
        for(int i=0;i<n;i++){
            int x=(2*i+1-n)*15;
            mark(x-12,488,x-12,455);
            mark(x-12,455,x+12,455);
            mark(x+12,455,x+12,488);
            if((plane.stores()&(1<<i))!=0)mark(x,464,x,485);
        }
        // Moving indicated speed and altitude tapes on the inside uprights.
        for(int side=-1;side<=1;side+=2){
            double step=side<0?speed/20:altitude/100;
            mark(235*side,-136,235*side,273);
            for(int i=(int)Math.floor(step)-4;i<=step+4;i++) {
                if(i<0)continue;
                double y=66+(step-i)*49;
                if(y>264 || y< -132)continue;
                mark(235*side,y,255*side,y);
                if(i%2==0)text(Integer.toString(side<0?i*2:i),304*side,y,26);
            }
        }
        mark(-232,273,232,273);
    }

    private void standard(Aircraft plane,Status s,FlightPath path,float partial) {
        tape(-1,plane.indicatedSpeed(partial),10);
        tape(1,FlightView.sensor(plane).y,100);
        float load=FlightEffects.seatLoad(plane);
        text((load<0?"G -":"G ")+tenths(Math.round(Math.abs(load)*10.0)),-418,-457,26);
        text("α "+Math.round(path.alpha),-423,-409,26);
        text("M "+hundredths(Math.round(plane.mach(partial)*100)),-395,120,26);
        if(plane.nextStore()>=0 || plane.rounds()>0)text("WPN RDY",-362,177,26);
        if(plane.nextStore()>=0)text("INTC",-412,233,26);
        if(s!=null && s.mode()!=OFF) {
            String mode=(s.sensors()&ESM)!=0?"ESM":(s.sensors()&IRST)!=0?"IRST":switch(s.mode()) {
                case TRACK -> "TRK";
                case HELMET -> "HMS";
                case DOGFIGHT -> "ACM";
                default -> (s.sensors()&PD)!=0?"SRC":"TWS";
            };
            text(mode,408,177,26);
        }
    }

    private void ladderAndVelocity(Attitude pose,FlightPath path) {
        double bank=Math.toRadians(pose.bank());
        double cos=Math.cos(bank),sin=Math.sin(bank);
        for(int angle=-90;angle<=90;angle+=PITCH_STEP) {
            double diff=angle+pose.pitch();
            double y=-diff*PITCH_SPACING/PITCH_STEP;
            if(y*cos< -324 || y*cos>406 || Math.abs(y*sin)>310)continue;
            for(int side=-1;side<=1;side+=2) {
                int end=side*(angle==0?146:99);
                int hook=angle<0?-17:17;
                if(angle<0) {
                    for(int i=40;i<95;i+=22) ladder(side*i,side*(i+14),y,0,cos,sin);
                } else ladder(40*side,end,y,0,cos,sin);
                ladder(end,end,y,hook,cos,sin);
                double x=end+side*34;
                if(Math.abs(x*cos+y*sin)<350 && -x*sin+y*cos > -336 && -x*sin+y*cos < 424)
                    text(Integer.toString(angle),x*cos+y*sin,-x*sin+y*cos,22);
            }
        }
        for(int i=-60;i<=60;i+=15) {
            double r=Math.toRadians(i),a=Math.sin(r),b=Math.cos(r);
            int inner=i==0?270:286;
            mark(a*inner,88+b*inner,a*302,88+b*302);
        }
        double x=Math.sin(bank)*312,y=Math.cos(bank)*312+88;
        mark(x,y,x+12*cos+14*sin,y-12*sin+14*cos);
        mark(x,y,x-12*cos+14*sin,y+12*sin+14*cos);
        mark(x+12*cos+14*sin,y-12*sin+14*cos,x-12*cos+14*sin,y+12*sin+14*cos);

        // The flight-path marker is independent of both the steering ring
        // and the gun line. Keep it visible at the edge during a large slip.
        double vx=path.side*focal, vy=path.alpha*PITCH_SPACING/PITCH_STEP;
        double clip=Math.max(1,Math.max(Math.abs(vx)/325,Math.abs(vy)/305));
        vx/=clip;
        vy/=clip;
        for(int i=0;i<24;i++) {
            mark(vx+ARC_X[i],vy+ARC_Y[i],vx+ARC_X[i+1],vy+ARC_Y[i+1]);
        }
        mark(vx-39,vy,vx-16,vy);
        mark(vx+16,vy,vx+39,vy);
        mark(vx,vy-16,vx,vy-40);
    }

    private record FlightPath(double side,double alpha) {}
    private static FlightPath flightPath(Attitude pose,Vec3 velocity,boolean ground) {
        // Ignore only the taxi solver's downward wheel contact impulse.
        Vec3 v=ground ? velocity.multiply(1,0,1) : velocity;
        if(v.lengthSqr()<1e-4) return new FlightPath(0,0);
        Vec3 front=pose.forward(), up=pose.up();
        double depth=v.dot(front);
        return new FlightPath(v.dot(front.cross(up))/Math.max(1e-5,depth),
            Math.toDegrees(Math.atan2(-v.dot(up),depth)));
    }

    private void ladder(double a,double b,double y,double hook,double c,double s) {
        mark(a*c+y*s,-a*s+y*c,b*c+(y+hook)*s,-b*s+(y+hook)*c);
    }

    private void tape(int side,double value,int interval) {
        double step=value/interval;
        int base=(int)Math.floor(step);
        for(int i=base-8;i<=base+8;i++) {
            double y=-155+(step-i)*25;
            if(Math.abs(y+155)<24 || y>48 || y< -350 || (side<0 && i<0))continue;
            mark(397*side,y,(i%5==0?418:410)*side,y);
            if(i%5==0 && Math.abs(y+155)>36)
                text(side<0?Integer.toString(i):(i<0?"-":"")+tenths(Math.abs((long)i)),452*side,y,i<0||i>=100?18:22);
        }
        mark(377*side,-176,497*side,-176);
        mark(377*side,-134,497*side,-134);
        mark(377*side,-176,377*side,-134);
        mark(497*side,-176,497*side,-134);
        text(Long.toString(Math.round(value)),437*side,-155,27);
    }
}
