package net.block_thunder.client.render;

import net.block_thunder.aircraft.Airframe;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.block_thunder.client.render.BedrockMesh.Face;
import net.block_thunder.client.render.BedrockMesh.Vertex;
import org.joml.Vector3f;

import java.util.ArrayList;

/** A physical combiner, in cockpit model pixels. Bake once per aircraft.
 * The front aperture, gasket and glass use the same sampled edge. */
public final class HudCombiner {
    private enum Style { FLANKER, SUKHOI, J10, EAGLE, RAFALE, TYPHOON, LEGACY }

    // Half-span, height above the foot. The control points are in bottom-to-top order.
    private static final double[][] FLANKER = profile(
        1.80,0, 2.27,.53, 2.40,1.10, 2.40,1.65,
        2.40,2.39, 2.13,2.99, 1.77,3.30);
    private static final HudCombiner J16 = flanker(Style.FLANKER,0,0,1.27,10.25,.76);
    private static final HudCombiner J15 = flanker(Style.FLANKER,-7.25,14.15,1.27,14.13,-.25);
    private static final HudCombiner SU = flanker(Style.SUKHOI,0,0,1.28,10.25,.62);
    private static final HudCombiner J10 = new HudCombiner(Style.J10,1.18,9.35,1.09,41.40,-44.61,-44.09,
        profile(1.38,0, 1.93,.72, 2.08,1.04, 2.08,1.64,
                2.08,2.23, 1.92,2.65, 1.76,3.25));
    private static final HudCombiner EX = new HudCombiner(Style.EAGLE,1.40,11.4,.08,47.94,-87.31,-87.04,
        profile(2.20,0, 2.21,1.67, 2.16,2.89, 1.99,3.19,
                1.88,3.39, 1.55,3.40, 1.29,3.40));
    // Rake the glass towards the pilot around the existing line of sight.
    private static final HudCombiner EF = new HudCombiner(Style.TYPHOON,1.62,15,.05,44.08,-86.85,-84.20,
        profile(1.56,.126, 2.27,.126, 2.52,1.02, 2.52,2.14,
                2.52,3.28, 2.15,4.18, 1.12,4.18));
    private static final HudCombiner RAFALE = new HudCombiner(Style.RAFALE,1.56,16.1,.36,38.23,-52.24,-51.46,
        profile(2.21,0, 2.23,1.38, 2.29,2.49, 2.03,3.33,
                1.96,3.62, 1.65,3.84, 1.45,3.84));
    private static final HudCombiner F16 = new HudCombiner(Style.LEGACY,1.12,13.1,.97,48.68,-79.24,-77.10,
        new double[][]{{1.61,0},{1.61,3.06}});

    private static HudCombiner flanker(Style style,double dy,double dz,double radius,double depth,double drop) {
        return new HudCombiner(style,radius,depth,drop,52.58+dy,-100.33+dz,-100.24+dz,FLANKER);
    }

    public static HudCombiner of(Airframe frame) {
        return switch(frame) {
            case J10C -> J10;
            case J16 -> J16;
            case J15T -> J15;
            case SU30SM2 -> SU;
            case F15EX -> EX;
            case TYPHOON -> EF;
            case RAFALE -> RAFALE;
            case F16C -> F16;
        };
    }

    // Two cubic arcs meet at the widest point. Preserve the exact endpoints.
    private static double[][] profile(double... p) {
        int n=10;
        double[][] rows=new double[2*n+1][2];
        for(int i=0;i<=2*n;i++) {
            int segment=i<n?0:1, b=6*segment;
            double t=i/(double)n-segment, u=1-t;
            for(int k=0;k<2;k++,b++)
                rows[i][k]=u*u*u*p[b]+3*u*u*t*p[b+2]+3*u*t*t*p[b+4]+t*t*t*p[b+6];
        }
        return rows;
    }

    public final double tangent,drop;
    private final Face[] faces,frame;

    private HudCombiner(Style style,double radius,double depth,double offset,double bottom,
                        double z0,double z1,double[][] rows) {
        tangent=radius/depth;
        drop=offset/depth;
        var model=new Builder(bottom,z0,z1,rows[rows.length-1][1]);
        model.build(style,rows);
        faces=model.glass.toArray(Face[]::new);
        frame=model.solid.toArray(Face[]::new);
    }

    private static final class Builder {
        // Swatches in hud_frame.png, ordered as in tools/deltas.py.
        static final int HOUSING=0, LIP=1, SIDE=2, SEAL=3, RECESS=4, STEEL=6, GLINT=7;
        final ArrayList<Face> glass=new ArrayList<>(),solid=new ArrayList<>();
        final double base,z,slope,h;
        Builder(double base,double z0,double z1,double height) {
            this.base=base;
            z=z0;
            h=height;
            slope=(z1-z0)/h;
        }

        // y is measured up from the foot, d toward the pilot from the optical plane.
        Vector3f p(double x,double y,double d) {
            return new Vector3f((float)x,(float)(y+base),(float)(z+y*slope+d)).mul(1f/16);
        }

        void quad(int swatch,Vector3f a,Vector3f b,Vector3f c,Vector3f d) {
            var n=new Vector3f(b).sub(a).cross(new Vector3f(c).sub(a)).normalize();
            float u=(swatch+.5f)/8;
            solid.add(new Face(new Vertex(a,n,u,.5f),new Vertex(b,n,u,.5f),
                               new Vertex(c,n,u,.5f),new Vertex(d,n,u,.5f)));
        }

        void tint(float v,Vector3f a,Vector3f b,Vector3f c,Vector3f d) {
            var n=new Vector3f(0,(float)-slope,1).normalize();
            glass.add(new Face(new Vertex(a,n,.5f,v),new Vertex(b,n,.5f,v),
                               new Vertex(c,n,.5f,v),new Vertex(d,n,.5f,v)));
        }

        void build(Style style,double[][] rows) {
            boolean china=style==Style.FLANKER || style==Style.J10;
            boolean flanker=style==Style.FLANKER || style==Style.SUKHOI;
            boolean bare=style==Style.TYPHOON || style==Style.LEGACY;
            double rail=bare?0:flanker?.184:style==Style.J10?.155:.117;
            double top=bare?0:flanker?.19:style==Style.J10?.165:.09;
            double foot=bare?0:china?.11:.052;
            double w=0;
            for(var row:rows)w=Math.max(w,row[0]);
            int count=rows.length;
            var rim=new Vector3f[2*count][];
            var pane=new Vertex[2*count];
            var normal=new Vector3f(0,(float)-slope,1).normalize();
            for(int r=0;r<count;r++) {
                double x=rows[r][0],y=rows[r][1],t=y/h;
                for(int side=-1;side<=1;side+=2) {
                    int i=side<0?r:rim.length-1-r;
                    double inset=china?.135:flanker?.085:0;
                    // The deep return at the sides is visible at oblique angles.
                    // Ease it out near the top and bottom so the lip stays narrow.
                    double lip=inset*4*t*(1-t);
                    double ix=side*(x-rail-lip),iy=foot+t*(h-foot-top);
                    double sx=side*x;
                    if(!bare) {
                        double mx=side*(x-rail),my=y+(iy-y)*.86;
                        rim[i]=new Vector3f[]{p(sx,y,-.146),p(sx,y,.085),
                            p(sx*.992,y+(iy-y)*.12,.109),p(mx,my,.109),
                            p(mx,my,.072),p(ix,iy,.009),p(ix,iy,-.146)};
                    } else {
                        rim[i]=new Vector3f[]{p(ix,iy,0),p(ix,iy,-.052)};
                    }
                    pane[i]=new Vertex(p(ix-side*.019,iy+(.5-t)*.038,0),normal,
                        (float)(.5+.49*ix/w),(float)(.86-.85*t));
                }
                if(r>0)glass.add(new Face(pane[r-1],pane[pane.length-r],pane[pane.length-r-1],pane[r]));
            }
            int[] colors={SIDE,LIP,HOUSING,SEAL,RECESS,SEAL,SIDE};
            for(int i=0;i<rim.length;i++) {
                int j=(i+1)%rim.length;
                var a=rim[i];var b=rim[j];
                if(!bare) {
                    for(int k=0;k<colors.length;k++) {
                        int next=(k+1)%colors.length;
                        quad(colors[k],a[k],a[next],b[next],b[k]);
                    }
                } else tint(.965f,a[0],a[1],b[1],b[0]);
                int edge=bare?0:5;
                tint(.905f,a[edge],b[edge],pane[j].point(),pane[i].point());
            }
            if(style==Style.TYPHOON)typhoon(rows);
            if(bare)return;
            if(flanker || style==Style.J10) {
                visor(style==Style.J10);
                // Mount the bottom rail on the instrument tower.
                double half=style==Style.J10?1.56:1.85;
                beam(-half,-.055,0,half,-.055,0,.20,.54);
                if(style==Style.J10) {
                    for(int s:new int[]{-1,1}) {
                        screw(s*1.44,-.052,.276,.055);
                        screw(s*1.27,-.052,.276,.050);
                    }
                } else {
                    for(int k=-1;k<=1;k++)screw(k*1.535,h-.084,.112,.052);
                    for(int s:new int[]{-1,1})
                        for(int r:new int[]{1,5,13})screw(s*(rows[r][0]-.089),rows[r][1],.112,.045);
                }
            }
            if(style==Style.SUKHOI || style==Style.EAGLE)stays(style==Style.EAGLE);
            if(style==Style.RAFALE) {
                for(int s:new int[]{-1,1})screw(s*2.126,1.96,.115,.043);
            }
        }

        // The Typhoon has a free upper edge. The feet sit on the flat coaming
        // at Y=43.99. Only the two short side shoes follow the inclined lens.
        void typhoon(double[][] rows) {
            // Projector tray, low enough to clear the existing central display.
            casting(HOUSING, new double[][]{
                {0,-.125,-.34, 1.96,1.06},
                {0,-.010,-.34, 1.96,1.06},
                {0, .052,-.34, 1.84, .98}
            });
            casting(SEAL, new double[][]{
                {0,.048,.390,1.43,.229},
                {0,.090,.390,1.38,.203}
            });
            casting(RECESS, new double[][]{
                {0,.089,.390,1.30,.146},
                {0,.102,.390,1.26,.118}
            });
            for(int s:new int[]{-1,1}) {
                // The mounting pad and its raised pivot share the old foot centre.
                casting(HOUSING,new double[][]{
                    {s*2.105,-.13,1.26,.386,.65},
                    {s*2.105,.016,1.26,.386,.65},
                    {s*2.105,.100,1.26,.306,.55}
                });
                casting(SIDE,new double[][]{
                    {s*2.105,.082,1.33,.234,.335},
                    {s*2.105,.288,1.33,.234,.335},
                    {s*2.113,.363,1.33,.161,.256}
                });
                screw(s*2.105,.208,1.672-slope*.208,.078,0);

                // A single tapered strut sweeps forward into the side clamp.
                // All adjacent sections share their eight corner positions.
                casting(SIDE,new double[][]{
                    {s*2.105,.28,1.33,.120,.17},
                    {s*2.129,.43,1.36,.113,.15},
                    {s*2.193,.60,1.43,.099,.12},
                    {s*2.356,.95,1.62,.083,.107},
                    {s*2.410,1.14,1.67,.080,.103},
                    {s*2.435,1.37,1.70,.080,.103},
                    {s*2.456,1.83,1.72,.081,.105},
                    {s*2.457,1.98,1.69,.089,.112},
                    {s*2.455,2.09,1.61,.099,.129},
                    {s*2.454,2.18,1.45,.109,.144}
                });
                // Line the shoes from the exact perimeter used for the glass.
                var shoe=new double[4][5];
                for(int i=0;i<shoe.length;i++) {
                    double[] row=rows[9+i];
                    boolean end=i==0 || i==3;
                    shoe[i]=new double[]{s*(row[0]-.018),row[1],slope*row[1],
                        end?.131:.175,end?.122:.162};
                }
                casting(HOUSING,shoe);
                screw(s*(rows[11][0]-.018),rows[11][1],.166,.067);
            }
        }

        // Horizontal octagons in model pixels. Depth here is measured from
        // the glass foot, so the pads stay level even on a steep reflector.
        void casting(int finish,double[][] sections) {
            Vector3f[] prev=null;
            for(double[] section:sections) {
                double x=section[0],y=section[1],d=section[2]-y*slope;
                double a=section[3],b=section[4],r=.43*Math.min(a,b);
                Vector3f[] ring={
                    p(x-a+r,y,d+b), p(x+a-r,y,d+b), p(x+a,y,d+b-r), p(x+a,y,d-b+r),
                    p(x+a-r,y,d-b), p(x-a+r,y,d-b), p(x-a,y,d-b+r), p(x-a,y,d+b-r)
                };
                if(prev==null) {
                    for(int i=0;i<3;i++)
                        quad(SIDE,ring[7-i],ring[6-i],ring[i+1],ring[i]);
                } else {
                    for(int i=0;i<8;i++) {
                        int j=(i+1)%8;
                        int shade=(i&1)==1?LIP:i==0?HOUSING:SIDE;
                        quad(shade,prev[i],prev[j],ring[j],ring[i]);
                    }
                }
                prev=ring;
            }
            for(int i=0;i<3;i++)
                quad(finish,prev[i],prev[i+1],prev[6-i],prev[7-i]);
        }

        // A short second reflector hanging from the top corners. Its lower
        // return is a translucent curved ribbon with an unobstructed centre.
        void visor(boolean j10) {
            double span=j10?1.35:1.44,deep=j10?1.00:.80;
            double[][] curve=profile(.64,0, .87,0, .93,.08, .96,.31,
                                    .98,.51, .99,.76, 1,1);
            double top=h-(j10?.158:.18),low=top-deep;
            // An arched eyebrow closes the gap to the upper frame.
            for(int i=-8;i<8;i++) {
                double a=i/8.,b=(i+1)/8.;
                double ya=top-.055-(j10?.018:.117)*a*a;
                double yb=top-.055-(j10?.018:.117)*b*b;
                quad(RECESS,p(span*a,ya,-.12),p(span*b,yb,-.12),
                     p(span*b,top+.05,-.10),p(span*a,top+.05,-.10));
            }
            // Full-width rows follow the curvature. No degenerate facets at the corners.
            double x0=span*curve[0][0],y0=low,d0=-.14-.49*deep;
            for(int i=2;i<curve.length;i+=2) {
                double x=span*curve[i][0],y=low+deep*curve[i][1],d=-.14-.49*(top-y);
                tint(.52f,p(-x0,y0,d0),p(x0,y0,d0),p(x,y,d),p(-x,y,d));
                x0=x;y0=y;d0=d;
            }
            for(int s:new int[]{-1,1}) {
                x0=0;y0=low;
                for(int i=0;i<curve.length;i+=2) {
                    double x=s*span*curve[i][0],y=low+deep*curve[i][1];
                    d0=-.14-.49*(top-y0);
                    double d=-.14-.49*(top-y);
                    tint(.965f,p(x0,y0,d0),p(x,y,d),p(x,y-.082,d-.02),p(x0,y0-.082,d0-.02));
                    x0=x;y0=y;
                }
                double end=-.14-.49*deep*.64;
                beam(s*(span+.016),top+.055,-.11,s*(span*.97),top-deep*.64,end,.067,.14);
                beam(s*(span+.049),top+.025,-.06,s*(span*.97+.033),top-deep*.61,end+.077,.026,.065);
                // The arched gusset blends the rail into the end of the reflector.
                // Keep its outer edge embedded in the frame on each profile.
                Vector3f[] prev=null;
                for(int i=0;i<=8;i++) {
                    double t=i/8.,q=t*(1-t),u=t*(.42+.58*t);
                    double bx=span*.97+(j10?1.80-span*.97:2.04-span*.97)*t;
                    double tx=span+(1.68-span)*t;
                    double y=top-deep*(.65+.10*t-.84*q);
                    double z=end+(-.078-end)*u;
                    Vector3f[] edge={p(s*bx,y,z),p(s*tx,top+.032,-.077),
                                     p(s*tx,top+.032,-.142),p(s*bx,y,z-.062)};
                    if(prev!=null) {
                        quad(RECESS,prev[0],edge[0],edge[1],prev[1]);
                        quad(SIDE,prev[3],prev[2],edge[2],edge[3]);
                        quad(SEAL,prev[0],prev[3],edge[3],edge[0]);
                    }
                    prev=edge;
                }
            }
        }

        // Thin triangular side supports leave a real opening through the X.
        void stays(boolean eagle) {
            for(int s:new int[]{-1,1}) {
                double x=s*(eagle?2.10:1.85);
                beam(x,.01,.018,x,.01,-1.69,.16,.22);
                beam(x,0,-1.60,s*(eagle?2.03:2.09),h*.83,-.01,.117,.14);
                beam(x,.05,.01,s*1.89,h*.89,-1.15,.115,.128);
                beam(x,.03,-1.60,s*1.89,h*.89,-1.15,.102,.123);
                beam(s*1.89,h*.89,-1.15,s*(eagle?2.03:2.09),h*.83,-.01,.090,.128);
                if(!eagle)beam(x,.01,-1.47,s*2.14,1.16,0,.35,.125);
            }
        }

        // Rectangular section in the local cockpit plane, with real end caps.
        void beam(double x,double y,double d,double x1,double y1,double d1,double width,double depth) {
            var a=p(x,y,d);var b=p(x1,y1,d1);
            var axis=new Vector3f(b).sub(a).normalize();
            var up=Math.abs(d-d1)>.55?new Vector3f(1,0,0):new Vector3f(0,0,1);
            var u=up.cross(axis,new Vector3f()).normalize();
            var v=axis.cross(u,new Vector3f()).normalize().mul((float)depth/32);
            u.mul((float)width/32);
            var ends=new Vector3f[8];
            for(int i=0;i<8;i++)
                ends[i]=new Vector3f(i<4?a:b).fma(i%4<2?-1:1,u).fma(i%4==0||i%4==3?-1:1,v);
            for(int i=0;i<4;i++) {
                int j=(i+1)%4;
                quad(i==1?HOUSING:SIDE,ends[i],ends[i+4],ends[j+4],ends[j]);
            }
            quad(SIDE,ends[0],ends[1],ends[2],ends[3]);
            quad(SIDE,ends[7],ends[6],ends[5],ends[4]);
        }

        void screw(double x,double y,double d,double r) {
            screw(x,y,d,r,slope);
        }

        void screw(double x,double y,double d,double r,double tilt) {
            double dz=tilt-slope;
            var outer=p(x+r,y,d);var inner=p(x+r*.46,y,d+.011);
            for(int i=1;i<=8;i++) {
                double t=i*Math.PI/4,dx=r*Math.cos(t),dy=r*Math.sin(t);
                var a=p(x+dx,y+dy,d+dy*dz);var b=p(x+.46*dx,y+.46*dy,d+.011+.46*dy*dz);
                quad(i==3?GLINT:i<5?STEEL:SIDE,outer,a,b,inner);
                outer=a;inner=b;
            }
            double a=.47*r;
            quad(SEAL,p(x-a,y-a,d+.008-a*dz),p(x+a,y-a,d+.008-a*dz),
                      p(x+a,y+a,d+.008+a*dz),p(x-a,y+a,d+.008+a*dz));
        }
    }

    boolean hasFrame() { return frame.length!=0; }

    void drawFrame(PoseStack.Pose pose,VertexConsumer out,int light,int color) {
        for(var f:frame)f.put(pose,out,light,color);
    }

    void drawInside(PoseStack.Pose pose,VertexConsumer out) {
        for(var f:faces)f.glass(pose,out);
    }

    void drawOutside(PoseStack.Pose pose,VertexConsumer out,int light,int color) {
        for(var f:faces)f.put(pose,out,light,color);
    }
}
