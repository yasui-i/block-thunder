package net.block_thunder.aircraft;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;

import static net.block_thunder.aircraft.AirframeDamage.*;

/** Player contact in parked model pixels. The damage zones and the taxi box
 * serve different purposes and neither is a surface that can be stood on. */
final class WalkingHull {
    private final ArrayList<AABB> boxes=new ArrayList<>();
    private final Vec3 origin,x,y,z;
    private final Attitude attitude;
    private final int damage,stores,tanks,heat;
    private final boolean wheels,conformal;
    private final double split;
    private List<VoxelShape> all;

    boolean matches(Aircraft a,Attitude pose) {
        return origin.equals(a.position()) && attitude.equals(pose) && damage==a.damageMask()
            && conformal==hasCft(a) && stores==a.stores() && tanks==a.tanks() && heat==a.heatMask() && wheels==(Math.abs(a.gearStep())<4);
    }

    private static boolean hasCft(Aircraft a) {
        return a.airframe()==Airframe.F15EX && (a.planned()&15)==0;
    }
    WalkingHull(Aircraft a,Attitude pose) {
        conformal=hasCft(a);
        origin=a.position();
        attitude=pose;
        damage=a.damageMask();
        stores=a.stores();
        tanks=a.tanks();
        heat=a.heatMask();
        wheels=Math.abs(a.gearStep())<4;
        x=axis(1,0,0);
        y=axis(0,1,0);
        z=axis(0,0,1);
        // A local box rotated 45 degrees can fill a large empty corner.
        // Reduce the subdivision at cardinal headings, where it adds nothing.
        double oblique=Math.abs(Math.sin(2*Math.toRadians(pose.yaw())));
        split=4/Math.max(.001,oblique);
        switch (a.airframe()) {
            case J10C -> delta();
            case J15T -> carrier();
            case J16, SU30SM2 -> tandem(a.airframe()==Airframe.SU30SM2);
            case F16C -> falcon();
            case F15EX -> eagle();
            case RAFALE, TYPHOON -> european(a.airframe()==Airframe.TYPHOON);
        }
        for(int i=0;i<a.airframe().stores.length;i++) if((stores&(1<<i))!=0) {
            Vec3 m=Aircraft.mount(a.airframe(),i).scale(16);
            double length=a.shortRange(i)?20:25;
            if(a.airframe()==Airframe.J15T || a.airframe()==Airframe.J10C)length*=.8;
            box(m.x-1.65,m.x+1.65,m.y-1.65,m.y+1.65,m.z-length,m.z+length);
        }
    }

    void add(AABB area,List<VoxelShape> out) {
        for(AABB b:boxes) if(b.intersects(area)) out.add(Shapes.create(b));
    }
    boolean intersects(AABB area) {
        for(AABB b:boxes) if(b.intersects(area))return true;
        return false;
    }
    List<VoxelShape> shapes() {
        if(all==null)all=boxes.stream().map(Shapes::create).toList();
        return all;
    }

    private Vec3 axis(int a,int b,int c) {
        return Aircraft.modelOffset(new Vec3(a,b,c).scale(1.0/16),attitude.yaw(),attitude.pitch(),attitude.bank());
    }

    private void box(double x0,double x1,double y0,double y1,double z0,double z1) {
        double w=Math.abs(x1-x0),l=z1-z0,h=y1-y0;
        int nx=Math.max(1,(int)Math.ceil(w/split)),nz=Math.max(1,(int)Math.ceil(l/split));
        double dx=w/nx,dz=l/nz;
        double sx=Math.abs(x.x)*dx+Math.abs(y.x)*h+Math.abs(z.x)*dz;
        double sy=Math.abs(x.y)*dx+Math.abs(y.y)*h+Math.abs(z.y)*dz;
        double sz=Math.abs(x.z)*dx+Math.abs(y.z)*h+Math.abs(z.z)*dz;
        Vec3 first=origin.add(x.scale(Math.min(x0,x1)+dx*.5)).add(y.scale(y0+h*.5)).add(z.scale(z0+dz*.5));
        for(int i=0;i<nx;i++)for(int k=0;k<nz;k++) {
            Vec3 center=first.add(x.scale(i*dx)).add(z.scale(k*dz));
            boxes.add(AABB.ofSize(center,sx,sy,sz));
        }
    }

    // Cross sections are (aft, half beam, underside, crown).
    private void loft(double...p) {
        for(int i=0;i+7<p.length;i+=4) {
            double len=p[i+4]-p[i];
            double slope=Math.max(Math.abs(p[i+5]-p[i+1]),Math.max(Math.abs(p[i+6]-p[i+2]),Math.abs(p[i+7]-p[i+3])));
            int n=Math.max(1,(int)Math.ceil(slope/2.5));
            for(int j=0;j<n;j++) {
                double f=(j+.5)/n;
                double w=p[i+1]+f*(p[i+5]-p[i+1]);
                box(-w,w,p[i+2]+f*(p[i+6]-p[i+2]),p[i+3]+f*(p[i+7]-p[i+3]),
                    p[i]+j*len/n,p[i]+(j+1)*len/n);
            }
        }
    }

    private void foil(int side,double root,double tip,double front,double end,double back,double rear,double low,double high) {
        int n=(int)Math.ceil((tip-root)/3);
        for(int i=0;i<n;i++) {
            double t=(i+.5)/n;
            box(side*(root+(tip-root)*i/n),side*(root+(tip-root)*(i+1)/n),low,high,
                front+(end-front)*t,back+(rear-back)*t);
        }
    }
    private void fin(double cx,double low,double high,double front,double apex,double aft) {
        for(int i=0;i<12;i++)
            box(cx-1.25,cx+1.25,low+(high-low)*i/12,low+(high-low)*(i+1)/12,
                front+(apex-front)*(i+.5)/12,aft+(i+.5)*.42);
    }
    private void wheel(double cx,double cz,double r,double half,double top) {
        if(!wheels)return;
        box(cx-half,cx+half,0,2*r,cz-.65*r,cz+.65*r);
        box(cx-half,cx+half,.36*r,1.64*r,cz-r,cz+r);
        box(cx-1.4,cx+1.4,1.8*r,top,cz-1.6,cz+1.6);
    }
    private boolean tail(int s) {return (damage&(s<0?STAB_L:STAB_R))==0;}
    private void tandem(boolean canards) {
        loft(-170,1,27,32,-140,9,24,43,-110,11,27,49,-80,12,31,50,-40,14,32,47,
            0,14,28,45,60,13,28,39,116,10,28,38,145,8,29,38,172,3,29,34);
        loft(-113,4,46,48,-90,7,46,62,-62,8,45,65,-42,9,44,61,-10,9,43,55,60,8,37,42,100,7,35,37);
        loft(-103,11,34,40,-60,20,33,40,-40,23,33,40,-7,34,33,40,80,35,31,38,122,31,30,34);
        wheel(0,-52,4.62,4.5,33);
        for(int s:new int[]{-1,1}) {
            box(s*10,s*30,16,37,-12,94);
            box(s*10,s*30,19,41,94,133);
            box(s*12,s*28,21,38,133,144);
            fin(s*34.5,37,99,57,101,119);
            wheel(s*36.5,40.6,6.36,2.1,36);
            if(canards) {
                foil(s,16,30.5,-77,-48.6,-10,-10,34.2,38);
                foil(s,30.5,51.3,-48.6,-20.9,-22.7,-13.8,35.2,37.3);
            }
            if((damage&wing(s))==0) {
                foil(s,33,115,-8,65,78,96,35.8,37.9);
                box(s*114,s*118,34,38,43,97);
            }
            if(tail(s))foil(s,32,79,89,133,143,147,27,28.4);
        }
    }
    private void european(boolean ef) {
        if(ef) {
            loft(-135,1,29,32,-109,8,28,39,-90,10,26,44,-74,9,27,53,-48,10,19,49,
                 -18,15,14,46,54,18,14,40,84,17,18,39,105,14,22,39);
            fin(0,41,83,47,97,113);
            wheel(0,-50.2,4.5,2,24);
        } else {
            loft(-106,1,22,26,-85,9,18,33,-64,10,17,36,-37,10,17,46,-10,17,17,43,
                 29,22,16,40,76,21,16,35,122,19,18,36,134,16,21,35);
            fin(0,36,75,63,115,132);
            wheel(0,-25.6,2.7,3.2,18);
        }
        for(int s:new int[]{-1,1}) {
            wheel(s*(ef?31:20),ef?24.3:53.9,ef?5:3.7,2,ef?25:17);
            if(tail(s)) {
                if(ef)foil(s,10,31,-97,-79,-75,-72,30,33);
                else foil(s,13,39,-27,-6,5,5,31,34);
            }
            if((damage&wing(s))!=0)continue;
            if(ef)foil(s,16,87,-37,58,78,78,25,28);
            else foil(s,21,84,6,78,106,107,26,29);
        }
        for(int i=0;i<3;i++)if((tanks&(1<<(16+i)))!=0) {
            double cx=(i-1)*(ef?38:33),cy=i==1?8.5:15,cz=ef?20:43;
            box(cx-4,cx+4,cy-4,cy+4,cz-34,cz+34);
        }
    }
    private void eagle() {
        loft(-157,1,26,29,-126,9,22,38,-96,12,22,44,-55,14,21,47,-20,19,20,43,
             64,20,21,43,114,19,23,40,135,15,25,38);
        loft(-101,4,43,45,-76,7,41,56,-50,8,43,58,-28,7,42,51,20,6,39,45);
        wheel(0,-54,4.2,2.3,23);
        for(int s:new int[]{-1,1}) {
            box(s*11,s*24,19,40,-47,92);
            if(conformal)box(s*22,s*33,20,36,-18,79);
            box(s*3,s*20,23,39,92,135);
            fin(s*28,36,90,87,118,134);
            wheel(s*20.7,29.75,5.7,2,22);
            if((damage&wing(s))==0) {
                foil(s,30,104,-15,61,79,94,36,38.3);
                if((tanks&1<<(s<0?16:18))!=0)box(s*41,s*53,9,22,-20,61);
            }
            if(tail(s))foil(s,24,65,91,125,146,146,30,32);
        }
        if((tanks&1<<17)!=0)box(-6,6,6,19,-18,63);
    }
    private void carrier() {
        loft(-156,1,23,27,-140,5,22,32,-110,10,21,40,-85,10,23,43,-60,13,26,44,
            -30,15,28,42,0,13,27,40,55,11,27,37,115,8,25,34,144,7,26,34,171,3,28,32);
        loft(-95,4,40,42,-72,6,39,54,-55,7,39,52,-26,9,38,49,0,9,38,47,55,7,35,41,100,6,33,35);
        loft(-74,11,29,35,-30,19,28,34,0,29,28,34,80,29,27,32,112,26,25,30);
        wheel(0,-41,3.65,4,27);
        for(int s:new int[]{-1,1}) {
            box(s*6,s*26,15,34,5,78);
            box(s*7,s*26,19,36,78,137);
            fin(s*29,32,82,65,102,111);
            wheel(s*35,53,4.77,2,29);
            foil(s,19,45,-32,-8,-2,-2,28,31);
            if((damage&wing(s))==0) {
                foil(s,29,104,0,68,82,98,28.2,31.55);
                box(s*101,s*105,27,31,42,98);
            }
            if(tail(s))foil(s,27,68,87,125,134,137,25,26.3);
        }
    }
    private void delta() {
        loft(-100,1,24,28,-77,7,23,37,-30,10,22,40,-23,10,16,40,81,11,16,39,110,17,19,36,138,7,21,34);
        loft(-58,3,36,38,-38,6,36,48,-21,6,38,48,4,5,38,41);
        fin(0,38,80,80,119,142);
        wheel(0,-14.4,2.9,3,16);
        if((tanks&(1<<Airframe.CENTRE_TANK))!=0)box(-4,4,6,14,14,77);
        for(int s:new int[]{-1,1}) {
            wheel(s*16,44.6,4.43,2,23.9);
            if(tail(s))foil(s,10,34,-23,8,5,14,34,39);
            if((damage&wing(s))==0) {
                foil(s,10,71,6,87,104,99,23.9,26.5);
                if((tanks&(1<<(s>0?Airframe.RIGHT_TANK:Airframe.LEFT_TANK)))!=0)box(s*21,s*31,12,22,7,90);
            }
        }
    }
    private void falcon() {
        loft(-140,1,30,33,-112,6,29,40,-70,13,28,46,-48,13,20,47,60,13,20,46,122,9,22,41);
        loft(-90,3,42,44,-64,7,43,58,-40,7,44,55,-20,6,44,47);
        loft(-63,13,34,39,-15,22,34,39,68,22,34,39,100,15,33,38);
        fin(0,46,95,52,93,119);
        wheel(0,-49,4,3,25);
        for(int s:new int[]{-1,1}) {
            wheel(s*22,25,4.82,2.2,34);
            if((damage&wing(s))==0)foil(s,22,84,-15,33,53,53,35,37.4);
            if(tail(s))foil(s,18,52,74,104,119,119,32,35);
        }
    }
}

