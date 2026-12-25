package net.block_thunder.client.effects;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.aircraft.Attitude;
import net.block_thunder.aircraft.FlightModel;
import net.block_thunder.client.render.ControlSurfaces;
import net.block_thunder.client.render.Nozzle;
import net.block_thunder.client.replay.MissileCamera;
import net.block_thunder.client.view.Cockpit;
import net.block_thunder.client.view.FlightView;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.block_thunder.network.FlightNetwork.Status;
import net.block_thunder.network.FlightNetwork.Trail;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.RenderStateShard;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Geometry for atmosphere effects and exhaust. */
public final class Plumes {
    private static ShaderInstance atmosphere;
    private static final RenderType SOFT = translucent("atmosphere","gui/atmosphere");
    public static final RenderType COMBINER = translucent("combiner","jet/hud_combiner");
    public static final RenderType WINDSCREEN = translucent("windscreen","jet/canopy_inside");

    private static RenderType translucent(String name,String atlas) {
        return RenderType.create("block_thunder_"+name,
        DefaultVertexFormat.POSITION_TEX_COLOR,VertexFormat.Mode.QUADS,65536,false,true,
        RenderType.CompositeState.builder()
            .setShaderState(new RenderStateShard.ShaderStateShard(()->atmosphere))
            .setTextureState(new RenderStateShard.TextureStateShard(BlockThunder.id("textures/"+atlas+".png"),true,false))
            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
            .setCullState(RenderStateShard.NO_CULL)
            .setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));
    }

    public static void register(RegisterShadersEvent event) throws java.io.IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),BlockThunder.id("atmosphere"),
            DefaultVertexFormat.POSITION_TEX_COLOR),shader->atmosphere=shader);
    }
    private final Vec3 left, up, camera;
    private VertexConsumer out;
    private final Matrix4f pose;
    private final double limit;

    public Plumes(Camera view,Matrix4f matrix,double limit) {
        left=new Vec3(view.getLeftVector());
        up=new Vec3(view.getUpVector());
        camera=view.getPosition();
        pose=matrix;
        this.limit=limit;
    }

    public void stores(Status status,double dt,Vec3 correction) {
        for(Trail t:status.trails()) {
            if(!t.own()) continue;
            double age=t.life()+dt;
            if(t.life()<Trail.ignition(t.model()) || !Trail.burning(t.model(),age)) continue;
            store(t.id(),t.model(),FlightView.storePosition(t,correction,dt),t.velocity(),age);
        }
    }

    void store(int id,int model,Vec3 worldPos,Vec3 motion,double age) {
        Vec3 direction=motion.normalize();
        Vec3 tailWorld=worldPos.subtract(direction.scale(FlightView.tailOffset(model)));
        TrailClouds.liveSmoke(this,camera,id,tailWorld);
        if(worldPos.distanceToSqr(camera)>900*900) return;
        Vec3 tail=tailWorld.subtract(camera);
        double flicker=1+.08*Math.sin(3*age);
        double width=MissileCamera.tracking(id)?.56:1;
        for(int i=0;i<26;i++) {
            double f=i/26.0;
            Vec3 p=tail.subtract(direction.scale(f*5.4*flicker));
            sprite(p,width*(.48+.32*f)*flicker,((int)(125*(1-f))<<24)|0xff9954);
            sprite(p,width*.31*(1-f*.62),((int)(250*(1-f))<<24)|0xffedbe);
        }
        sprite(tail,.26,0xfffffff2);
    }

    // Stable seeds, not a new random cloud per frame. A fast, dense leading
    // sheet and a looser trailing volume share the same body-relative axis.
    private void cone(Vec3 hub,Vec3 right,Vec3 vertical,Vec3 aft,double size,double density,double time) {
        boolean near=hub.lengthSqr()<55*55;
        int samples=near?1140:380;
        double swell=.81+.19*density;
        for(int i=0;i<samples;i++) {
            double seed=i*2.39996323;
            double phase=time*(.16+.032*Math.sin(seed*5))+i*.754877666;
            double age=phase-Math.floor(phase);
            double shell=Math.sqrt((i*.569840291)%1.0);
            double f=.075+.91*shell;
            double a=seed+.032*age;
            double wave=Math.sin(9*a-time*.34)+.58*Math.sin(16*a+time*.49);
            double radius=(f+.025*wave*shell+.028*age)*swell;
            double breadth=.76-.54*f*f;
            double depth=.46*radius+.13*(1-density)+breadth*age*age;
            double edge=Mth.clamp((1.02-f)*6,0,1);
            double fade=Math.min(1,age*9)*Math.min(1,(1-age)*4)*edge;
            double width=size*(.104+.145*age+.022*Math.sin(seed*7))*(near?1:1.62);
            Vec3 p=hub.add(aft.scale(depth*size))
                .add(right.scale(size*radius*Math.cos(a))).add(vertical.scale(size*radius*Math.sin(a)));
            int alpha=(int)(density*fade*(224-58*age));
            int shade=(int)(237-11*age+4*wave);
            if(alpha>1) mist(p,width,(alpha<<24)|(shade<<16)|(shade<<8)|(shade+2),seed+age*.7);
        }
    }

    public void mist(Vec3 center,double radius,int rgba,double angle) {
        double scale=Math.min(1,limit/Math.max(.1,center.length()));
        double x=radius*scale*Math.cos(angle), y=radius*scale*Math.sin(angle);
        Vec3 c=center.scale(scale), a=left.scale(x).add(up.scale(y)), b=up.scale(x).subtract(left.scale(y));
        vertex(c.add(a).add(b),1,0,rgba);
        vertex(c.add(a).subtract(b),1,1,rgba);
        vertex(c.subtract(a).subtract(b),2,1,rgba);
        vertex(c.subtract(a).add(b),2,0,rgba);
    }

    public void vapor(Aircraft craft, float partial, double time) {
        vapor(craft,partial,time,true);
    }

    public void vapor(Aircraft craft,float partial,double time,boolean sonicHere) {
        if (craft.grounded()) return;
        double sonic = sonicHere?craft.cloud(partial):0;
        double wing = FlightModel.wingCloud(craft.sensorPosition().y,craft.seatLoad(),craft.speed());
        vapor(craft.airframe(),craft.getPosition(partial),
            new Attitude(Cockpit.yaw(craft,partial),Cockpit.pitch(craft,partial),craft.bank(partial)),
            sonic,wing,craft.damageMask(),time);
    }

    void vapor(Airframe frame,Vec3 pos,Attitude pose,double sonic,double wing,int damage,double time) {
        if (sonic<=0 && wing<=0) return;
        float bank = -pose.bank()*Mth.DEG_TO_RAD;
        float pitch = -pose.pitch()*Mth.DEG_TO_RAD;
        float yaw = -pose.yaw()*Mth.DEG_TO_RAD;
        Vec3 origin = pos.subtract(camera);
        Vec3 right = new Vec3(-1,0,0).zRot(bank).xRot(pitch).yRot(yaw);
        Vec3 upAxis = new Vec3(0,1,0).zRot(bank).xRot(pitch).yRot(yaw);
        Vec3 aft = new Vec3(0,0,-1).xRot(pitch).yRot(yaw);
        right=right.scale(Aircraft.SCALE);
        upAxis=upAxis.scale(Aircraft.SCALE);
        aft=aft.scale(Aircraft.SCALE);
        boolean heavy = frame.twinEngine() && !frame.euroDelta();
        boolean delta = frame==Airframe.J10C || frame.euroDelta();
        double span = frame.euroDelta()?5.36:frame==Airframe.J15T?6.46:heavy?7.5:delta?4.4:5.35;
        double height = frame==Airframe.J15T?1.97:heavy?2.40:delta?1.86:2.28;
        if (sonic>0) {
            Vec3 hub=origin.add(upAxis.scale(height-.28)).add(aft.scale(heavy?2.45:delta?2.0:1.7));
            cone(hub,right,upAxis,aft,heavy?8.15:delta?5.85:5.95,sonic,time);
        }
        if (wing<=0) return;
        for(int side=-1;side<=1;side+=2) {
            if((damage&AirframeDamage.wing(side))!=0)continue;
            for(int i=0;i<20;i++) {
                double f=i/20.0;
                double x=span*(.16+.73*f);
                double z=frame==Airframe.TYPHOON?(-2.4+5.9*f):delta?(.9+3.1*f):heavy?(-1.6+5.2*f):(-.62+2.8*f);
                Vec3 leading = origin.add(right.scale(side*x))
                    .add(upAxis.scale(height+.39)).add(aft.scale(z));
                for(int j=0;j<7;j++) {
                    double t = j/6.0;
                    double ripple = Math.sin(7*f-4*t+time*.23+side)*.1;
                    Vec3 p = leading.add(aft.scale(t*(heavy?6.2:4.3)*(1-.68*f)))
                        .add(upAxis.scale((.45+ripple)*(1-f)*Math.sin(Math.PI*t)));
                    double r = (heavy?2.15:1.48)*(1-.62*f)*(.74+.38*t+ripple);
                    double fade = Math.sin(Math.PI*(.07+.88*t))*Math.sin(Math.PI*(.07+.89*f));
                    int opacity = (int)(wing*fade*(57+50*ripple));
                    if(opacity>0) sprite(p,r,opacity<<24|0xf2f6ff);
                }
            }
        }
    }

    public void exhaust(Aircraft craft,float partial,double time) {
        exhaust(craft.airframe(),craft.getPosition(partial),craft.attitude(partial),craft.burner(partial),
            craft.damageMask(),craft.speed(),time,ControlSurfaces.sample(craft,partial));
    }

    static Vec3 nozzle(Airframe frame,Vec3 position,Attitude pose,int jet) {
        var n=Nozzle.of(frame,jet);
        return position.add(new Vec3(-n.x(),n.y(),-n.z()).scale(Aircraft.SCALE/16)
            .zRot(-pose.bank()*Mth.DEG_TO_RAD).xRot(-pose.pitch()*Mth.DEG_TO_RAD).yRot(-pose.yaw()*Mth.DEG_TO_RAD));
    }

    public void exhaust(Airframe frame,Vec3 position,Attitude pose,float throttle,int damage,float speed,double time,ControlSurfaces.Controls controls) {
        if(throttle<=0 && (damage&(AirframeDamage.MOTOR_L|AirframeDamage.MOTOR_R))==0) return;
        Vec3 back=pose.forward().reverse();
        for(int jet=0;jet<(frame.twinEngine()?2:1);jet++) {
            var duct=Nozzle.of(frame,jet);
            int motor=duct.motor();
            Vec3 nozzle=nozzle(frame,position,pose,jet).subtract(camera);
            if((damage & motor)!=0) {
                for(int i=40;i>=0;i--) {
                    double f=i/40.,seed=i*3.73+time*.8;
                    Vec3 flame=nozzle.add(back.scale(f*(4+Math.min(12,speed))))
                        .add(f*.49*Math.sin(seed),f*f*1.6,f*.44*Math.cos(seed));
                    double opacity=Math.clamp((flame.length()-2)/6,0,1)*(1-f);
                    if(f>.36)mist(flame,1.1+f*3.2,((int)(144*opacity)<<24)|0x676261,seed);
                    mist(flame,.8+1.43*f,((int)(122*opacity)<<24)|0xff8727,seed);
                    sprite(flame,.56+.72*f,((int)(104*opacity)<<24)|0xffefb4);
                }
                continue;
            }
            if(throttle<=0)continue;
            Vec3 axis=back, up=pose.up();
            if(frame==Airframe.SU30SM2) {
                var vector=duct.vector(controls);
                var dir=vector.transform(new org.joml.Vector3f(0,0,1));
                var vertical=vector.transform(new org.joml.Vector3f(0,1,0));
                axis=rotated(dir,pose);
                up=rotated(vertical,pose);
                nozzle=nozzle.add(axis.subtract(back).scale(duct.length()*Aircraft.SCALE/16));
            }
            afterburner(nozzle,axis,up,duct.radius(throttle),throttle,time+jet*1.7,frame==Airframe.J15T || frame==Airframe.F15EX || frame.euroDelta());
        }
    }

    private static Vec3 rotated(org.joml.Vector3f v,Attitude pose) {
        return new Vec3(-v.x,v.y,-v.z).zRot(-pose.bank()*Mth.DEG_TO_RAD)
            .xRot(-pose.pitch()*Mth.DEG_TO_RAD).yRot(-pose.yaw()*Mth.DEG_TO_RAD);
    }
    private static double ramp(double x) {
        x=Mth.clamp(x,0,1);
        return x*x*(3-2*x);
    }

    private void afterburner(Vec3 mouth,Vec3 axis,Vec3 up,double radius,double burner,double time,boolean orange) {
        double distance=mouth.length();
        double glow=ramp(burner/.25);
        double jet=ramp((burner-.24)/.76);
        double pulse=1+.024*Math.sin(time*1.37)+.012*Math.sin(time*2.19);
        // The orange ignition glow is recessed. Extend the main column only
        // after the petals have begun moving, even with the aircraft stationary.
        sprite(mouth.add(axis.scale(-.34)),radius*1.32,(int)(235*glow)<<24|0xff9356);
        if(jet<=0)return;
        sprite(mouth,radius*1.54,(int)(209*glow)<<24|(orange?0xff6c27:0x878aff));
        sprite(mouth.add(axis.scale(.07)),radius*.91,(int)(196*glow)<<24|(orange?0xffd39b:0xffc5ed));
        double length=(.56+jet*8.5)*radius*pulse;
        int samples=distance<100?32:12;
        for(int i=0;i<samples;i++) {
            double f=(i+.5)/samples;
            Vec3 p=mouth.add(axis.scale(f*length));
            double gain=Math.sqrt(jet)*(1-f)*(1-.25*f)*pulse*32/samples;
            sprite(p,radius*(1.64-.42*f),(int)(30*gain)<<24|(orange?0xfa621f:0x527bff));
            sprite(p,radius*(.82-.28*f),(int)(26*gain)<<24|(orange?0xff9a4a:0xb486ef));
        }
        if(distance>200 || jet<.05)return;
        // Each compression zone has a contracting wall, a bright annular
        // waist and an expanding wall. All sections lie normal to the jet.
        Vec3 across=axis.cross(up).normalize();
        double spacing=radius*(1.34+.5*jet);
        int sides=distance<58?16:8;
        for(int i=0;i<5;i++) {
            double z=spacing*(i+.59+.022*Math.sin(time*.68+i));
            double f=z/length;
            if(f>=1)break;
            double r=radius*(.67-.17*f);
            double strength=jet*(1-f)*(.93+.07*Math.cos(time*1.61+i));
            Vec3 center=mouth.add(axis.scale(z));
            sprite(center,r*.94,(int)(144*strength)<<24|(orange?0xffe6c2:0xffdbff));
            int hot=(int)(118*strength)<<24|(orange?0xffbf82:0xd1c3ff);
            int dim=orange?0x00ff7034:0x007797ff;
            Vec3 lead=center.add(axis.scale(-spacing*.41)),tail=center.add(axis.scale(spacing*.36));
            Vec3 a=null,b=null,c=null;
            for(int side=0;side<=sides;side++){
                double theta=2*Math.PI*side/sides;
                Vec3 spoke=up.scale(Math.cos(theta)*r).add(across.scale(Math.sin(theta)*r));
                Vec3 nextA=project(lead.add(spoke.scale(1.31)));
                Vec3 nextB=project(center.add(spoke.scale(.66)));
                Vec3 nextC=project(tail.add(spoke.scale(1.19)));
                if(side!=0) {
                    ribbon(a,nextA,nextB,b,dim,dim,hot,hot);
                    ribbon(b,nextB,nextC,c,hot,hot,dim,dim);
                }
                a=nextA;b=nextB;c=nextC;
            }
        }
    }

    // The rows share edges in the current frame. Their spacing is independent
    // of the aircraft's speed and of the interval between rendered frames.
    private static final double[] JET_WIDTH={-1,-.54,-.25,-.11,0,.11,.25,.54,1};
    private static final int[] JET_COLOR={0x00ff7c27,0x5cff6014,0xeaff9b35,0xffffdc86,0xfffffff1};

    public void seatExhaust(Vec3 mouth,Vec3 down,double thrust,double age) {
        double length=(2.6+.09*Math.sin(age*2.7)+.05*Math.sin(age*5.4))*thrust;
        Vec3 axis=down.cross(mouth).normalize();
        if(axis.lengthSqr()<.5)axis=left;
        int n=JET_WIDTH.length;
        Vec3[] previous=new Vec3[n],row=new Vec3[n];
        int[] prevColor=new int[n],color=new int[n];
        for(int i=0;i<=10;i++) {
            double f=i*.1;
            double shimmer=Math.sin(13*f-3.4*age)*f;
            double radius=(.6+.22*Math.sin(f*Math.PI)-.38*f+.065*shimmer)*Math.sqrt(thrust);
            Vec3 center=mouth.add(down.scale(length*f)).add(axis.scale(.045*shimmer));
            double opacity=thrust*(1-f*f*f);
            for(int j=0;j<n;j++) {
                int paint=JET_COLOR[Math.min(j,n-1-j)];
                color[j]=((int)((paint>>>24)*opacity)<<24)|(paint&0xffffff);
                row[j]=project(center.add(axis.scale(radius*JET_WIDTH[j])));
                if(i>0 && j>0)ribbon(previous[j-1],row[j-1],row[j],previous[j],
                    prevColor[j-1],color[j-1],color[j],prevColor[j]);
            }
            var pts=previous;previous=row;row=pts;
            var colors=prevColor;prevColor=color;color=colors;
        }
        // Keep a luminous throat when looking along the nozzle axis.
        sprite(mouth,.7,(int)(180*thrust)<<24|0xff842e);
        sprite(mouth,.3,(int)(255*thrust)<<24|0xfff3c4);
        for(int i=0;i<7;i++) {
            double f=i/7.0;
            mist(mouth.add(down.scale(length*(.78+.83*f))),.5+.55*f,
                (int)(52*thrust*(1-f))<<24|0xc8c2b7,age*.19+i*2.4);
        }
    }

    public void sprite(Vec3 center,double radius,int rgba) {
        double scale=Math.min(1,limit/Math.max(.1,center.length()));
        Vec3 c=center.scale(scale),a=left.scale(radius*scale),b=up.scale(radius*scale);
        vertex(c.add(a).add(b),0,0,rgba);
        vertex(c.add(a).subtract(b),0,1,rgba);
        vertex(c.subtract(a).subtract(b),1,1,rgba);
        vertex(c.subtract(a).add(b),1,0,rgba);
    }
    // Solid panels use the opaque center texel of the same emissive batch.
    public void shard(Vec3 center, Vec3 u, Vec3 v, int color) {
        double k=Math.min(1,limit/Math.max(.1,center.length()));
        Vec3 c=center.scale(k), a=u.scale(k), b=v.scale(k);
        vertex(c.subtract(a).subtract(b),.5f,.5f,color);
        vertex(c.add(a).subtract(b.scale(.42)),.5f,.5f,color);
        vertex(c.add(a.scale(.72)).add(b),.5f,.5f,color);
        vertex(c.subtract(a.scale(.86)).add(b.scale(.76)),.5f,.5f,color);
    }
    // Adjacent strips share the projected edge. Sampling a constant white
    // texel lets the vertex colors define the entire light and smoke profile.
    Vec3 project(Vec3 p) { return p.scale(Math.min(1,limit/Math.max(.1,p.length()))); }
    void ribbon(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int ca,int cb,int cc,int cd) {
        vertex(a,.5f,.5f,ca);
        vertex(b,.5f,.5f,cb);
        vertex(c,.5f,.5f,cc);
        vertex(d,.5f,.5f,cd);
    }
    private void vertex(Vec3 p,float u,float v,int color) {
        if(out==null) out=PlumePass.buffer(SOFT);
        out.addVertex(pose,(float)p.x,(float)p.y,(float)p.z).setUv(u*.5f,v).setColor(color);
    }
}
