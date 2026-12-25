package net.block_thunder.client.screen;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.aircraft.Pylon;
import net.block_thunder.client.hud.DisplayInk;
import net.block_thunder.client.hud.StoresPreview;
import net.block_thunder.network.FlightNetwork;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;

import static net.block_thunder.aircraft.Airframe.*;

/** Local draft. The pilot and inventory are checked again by the server on commit. */
public final class LoadoutScreen extends Screen {
    private static final int W=494,H=263,WHITE=0xfff3f5f6,MUTED=0xffb9c9d3,GOLD=0xffffc479;
    private static final int TANK=3, ALT_IR=4, ALT_RADAR=5, HALF_TRACK=60, STEP=2;
    private static final String[] TANK_NAMES={"left_tank","centre","right_tank"};
    private static final net.minecraft.resources.ResourceLocation RAILS=DisplayInk.texture("rails");
    private final Aircraft craft;
    private final Airframe frame;
    private final int capacity,allowed,availableTanks;
    private int stations,heat,variants,flares,chaff,tanks,selected=-1;
    private int displaced,displacedHeat,displacedVariants;
    private Pylon current;
    private boolean tankControl;
    private boolean dragging;
    private double flareShare;
    private float scale;
    private int left,top;

    public LoadoutScreen(Aircraft craft) {
        super(tr("title"));
        this.craft=craft;
        frame=craft.airframe();
        capacity=frame.countermeasureCapacity();
        allowed=AirframeDamage.allowed(frame,craft.damageMask());
        availableTanks=frame.availableTanks(allowed,0);
        stations=craft.planned()&allowed;
        heat=craft.heatMask()&stations;
        variants=craft.variants()&variantMask(stations);
        tanks=craft.tanks()&availableTanks;
        flares=craft.flareLimit();
        chaff=craft.chaffLimit();
        flareShare=total()==0?(double)frame.defaultFlares()/capacity:(double)flares/total();
    }
    private static Component tr(String key) { return Component.translatable("loadout.block_thunder."+key); }
    @Override public boolean isPauseScreen(){return false;}
    @Override protected void init() {
        scale=Math.min(1.45f,Math.min(width*.91f/W,height*.82f/H));
        left=(int)((width-W*scale)/2);
        top=(int)((height-H*scale)/2);
        dragging=false;
    }
    @Override public void tick(){
        if(!craft.isAlive() || minecraft.player==null || minecraft.player.getVehicle()!=craft || !craft.parked()
            || AirframeDamage.allowed(frame,craft.damageMask())!=allowed) onClose();
    }
    private boolean valid(int slot){return slot>=0 && ((allowed|availableTanks)&(1<<slot))!=0;}
    private int spacing(){return 36;}
    private int start(){return (W-frame.columns()*spacing())/2;}
    private boolean hasTanks(){return frame.tankSlots()!=0;}
    private boolean supportsTank(){return current.tank()>=0 && (availableTanks&1<<current.tank())!=0;}
    private static final int C5_EAGLE=6, DOUBLE=8;
    private static final int[] ORDER={1,ALT_RADAR,C5_EAGLE,2,ALT_IR,1+DOUBLE,ALT_RADAR+DOUBLE,C5_EAGLE+DOUBLE,2+DOUBLE,ALT_IR+DOUBLE};
    private static final int[] MENU=java.util.stream.IntStream.concat(java.util.Arrays.stream(ORDER),
        java.util.stream.IntStream.of(TANK,0)).toArray();
    private static int base(int type){return type&7;}
    private static boolean ir(int type){return base(type)==2 || base(type)==ALT_IR;}
    private static int variant(int type){return base(type)==C5_EAGLE?2:base(type)>=ALT_IR?1:0;}
    private int kind(Pylon p) {
        if(p.tank()>=0 && (tanks&1<<p.tank())!=0)return TANK;
        int used=stations&p.rails();
        if(used==0)return 0;
        boolean ir=(heat&used)!=0;
        int type=switch(variantAt(variants,p.first())) {
            case 1 -> ir?ALT_IR:ALT_RADAR;
            case 2 -> C5_EAGLE;
            default -> ir?2:1;
        };
        return Integer.bitCount(used)==2?type+DOUBLE:type;
    }
    private int rails(int type) {
        return type==0 || type==TANK ? 0 : type>=DOUBLE?current.rails():1<<current.first();
    }
    private boolean accepts(int type) {
        if(current==null)return false;
        if(type==0)return true;
        if(type==TANK)return supportsTank();
        if(tankControl || (rails(type)&~allowed)!=0 || !frame.supports(ir(type),variant(type)))return false;
        return current.accepts(frame.missileModel(ir(type),variant(type)),type>=DOUBLE);
    }
    private void setKind(int type) {
        if(!accepts(type))return;
        int group=current.rails(), mask=variantMask(group);
        int tank=current.tank()<0?0:1<<current.tank();
        if(type==TANK){
            if((tanks&tank)!=0)return;
            displaced=(displaced&~group)|(stations&group);
            displacedHeat=(displacedHeat&~group)|(heat&group);
            displacedVariants=(displacedVariants&~mask)|(variants&mask);
            stations&=~group; heat&=~group; variants&=~mask;
            tanks|=tank;
            return;
        }
        boolean restore=tankControl && (tanks&tank)!=0;
        tanks&=~tank;
        if(tankControl && !restore)return;
        int fit=rails(type);
        stations=(stations&~group)|(restore?displaced&group:fit);
        heat=(heat&~group)|(restore?displacedHeat&group:ir(type)?fit:0);
        variants=(variants&~mask)|(restore?displacedVariants&mask:variant(type)==2?fit<<16:variant(type)==1?fit:0);
    }
    private static final int MENU_WIDTH=154, ROW=16, TOP=82, HEADER=13;
    private int anchor;
    private int menuX(){return Mth.clamp(anchor-MENU_WIDTH/2,3,W-3-MENU_WIDTH);}
    private void select(int slot,boolean tank){
        selected=-1;
        current=null;
        dragging=false;
        if(!valid(slot))return;
        for(int i=0;i<frame.columns();i++){
            var p=frame.pylon(i);
            if((tank?p.tank():p.first())!=slot)continue;
            current=p;
            selected=slot;
            tankControl=tank || p.rails()==0;
            anchor=start()+spacing()*i+17;
            return;
        }
    }
    private int optionY(int type){
        int y=TOP;
        if(!tankControl) {
            y+=HEADER;
            for(int option:ORDER){
                if(option==type)return y;
                if(accepts(option))y+=ROW;
            }
        }
        if(supportsTank()){
            y+=HEADER;
            if(type==TANK)return y;
            y+=ROW;
        }
        return y;
    }
    private void picker(GuiGraphics g,int mx,int my) {
        int x=menuX();
        g.pose().pushPose();
        g.pose().translate(0,0,150);
        g.fill(x,TOP,x+MENU_WIDTH,optionY(0)+ROW,0xff10141c);
        for(int i=0;i<4;i++)g.fill(anchor-1-i,TOP-4+i,anchor+1+i,TOP-3+i,0xff10141c);
        if(!tankControl)label(g,tr("air_to_air"),x+5,TOP+2,GOLD);
        if(supportsTank())label(g,tr("tanks"),x+5,optionY(TANK)-HEADER+2,GOLD);
        for(int type:ORDER)if(accepts(type))option(g,x,mx,my,type);
        if(supportsTank())option(g,x,mx,my,TANK);
        option(g,x,mx,my,0);
        g.pose().popPose();
    }
    private void option(GuiGraphics g,int x,int mx,int my,int type){
        int y=optionY(type);
        boolean hot=mx>=x && mx<x+MENU_WIDTH && my>=y && my<y+ROW;
        if(hot)g.fill(x,y,x+MENU_WIDTH,y+ROW,0xff405363);
        Component text;
        if(type==0){
            label(g,Component.literal("×"),x+6,y+4,WHITE);
            text=tr("empty");
        } else if(type==TANK){
            StoresPreview.tank(g,x+2,y+1,14);
            String volume=switch(frame){
                case J10C -> current.tank()==CENTRE_TANK?"800 L":"1,600 L";
                case F15EX -> "610 gal";
                case RAFALE -> "2,000 L";
                default -> "1,000 L";
            };
            text=tr("tank").copy().append("  "+volume);
        } else {
            StoresPreview.single(g,x+2,y+1,14,frame,ir(type),variant(type),true);
            text=Component.literal(frame.weapon(ir(type),variant(type))+"  × "+(type>=DOUBLE?2:1));
        }
        label(g,text,x+21,y+4,type==kind(current)?GOLD:hot?WHITE:MUTED);
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        if(key==org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE && selected>=0){selected=-1;return true;}
        return super.keyPressed(key,scan,modifiers);
    }

    // One split, measured in pairs as in the supplied footage. Preserve the
    // total of a partially filled legacy plan until the pilot changes it.
    private int splitX(){return hasTanks()?136:W/2;}
    private int total(){return flares+chaff;}
    private void split(int count){
        int n=total()==0?capacity:total();
        flares=Mth.clamp(count,0,n);
        chaff=n-flares;
        flareShare=(double)flares/n;
    }
    private void slider(double x){
        double fraction=Mth.clamp((x-splitX()+HALF_TRACK)/(2*HALF_TRACK),0,1);
        int n=total()==0?capacity:total();
        split(fraction>=1?n:(int)Math.round(fraction*n/STEP)*STEP);
    }
    private void label(GuiGraphics g,Component c,int x,int y,int color){
        g.drawString(font,c,x,y,color,false);
    }
    private void middle(GuiGraphics g,Component c,int x,int y,int color){
        label(g,c,x-font.width(c)/2,y,color);
    }
    private void button(GuiGraphics g,Component c,int x,int y,int w,boolean active,int mx,int my){
        button(g,c,x,y,w,active,true,mx,my);
    }
    private void button(GuiGraphics g,Component c,int x,int y,int w,boolean active,boolean enabled,int mx,int my){
        boolean hot=enabled && mx>=x && mx<x+w && my>=y && my<y+19;
        g.fill(x,y,x+w,y+19,!enabled?0xff1d2730:active?0xff9c4825:hot?0xff53636c:0xff35434f);
        if(hot || active)g.renderOutline(x,y,w,19,active?GOLD:MUTED);
        middle(g,c,x+w/2,y+5,enabled?WHITE:0xff67747e);
    }
    private void decoys(GuiGraphics g,int mx,int my){
        int cx=splitX(),n=total(),l=cx-HALF_TRACK,r=cx+HALF_TRACK;
        int handle=l+Math.round(2f*HALF_TRACK*flares/Math.max(1,n));
        g.fill(cx-123,116,cx+123,194,0xff121a21);
        boolean hover=mx>=cx-123 && mx<cx+123 && my>=116 && my<136;
        g.fill(cx-123,116,cx+123,136,hover?0xff405363:0xff303d49);
        label(g,tr("decoys"),cx-117,122,WHITE);
        var hint=tr("total_hint");
        int offset=Math.max(0,font.width(tr("decoys"))+font.width(hint)/2-110);
        middle(g,hint,cx+offset,122,MUTED);
        String sum=n+" / "+capacity;
        label(g,Component.literal(sum),cx+117-font.width(sum),122,GOLD);
        StoresPreview.cartridge(g,cx-108,182,true);
        StoresPreview.cartridge(g,cx+101,182,false);
        middle(g,tr("flares"),cx-63,141,MUTED);
        middle(g,tr("chaff"),cx+63,141,MUTED);
        middle(g,Component.literal(flares+"/"+chaff),cx,153,WHITE);
        button(g,Component.literal("−"),l-26,168,19,false,flares>0 || n==0,mx,my);
        button(g,Component.literal("+"),r+7,168,19,false,chaff>0 || n==0,mx,my);
        g.fill(l,175,r,180,n==0?0xff43505b:0xffc1c1c1);
        if(handle>l)g.fill(l,175,handle,180,0xffecc217);
        int ink=dragging?WHITE:0xffbabdc0;
        for(int i=0;i<5;i++)g.fill(handle-5+i,168+i,handle+5-i,169+i,ink);
        g.fill(handle-1,173,handle+1,183,0xff1b1b1b);
        g.fill(handle,173,handle+1,183,ink);
    }
    private void tankPanel(GuiGraphics g,int mx,int my){
        g.fill(267,116,481,194,0xff121a21);
        g.fill(267,116,481,136,0xff303d49);
        label(g,tr("tanks"),273,122,WHITE);
        String n=Integer.bitCount(tanks)+" / "+Integer.bitCount(availableTanks);
        label(g,Component.literal(n),475-font.width(n),122,GOLD);
        for(int i=0;i<3;i++){
            int slot=frame.tankIndex(i),x=273+i*69;
            button(g,tr(frame.separateTanks() && i!=1?(i==0?"eagle_left":"eagle_right"):TANK_NAMES[i]),x,145,64,(tanks&1<<slot)!=0,valid(slot),mx,my);
        }
        middle(g,tr(frame.euroDelta()?"delta_hint":frame==F15EX?"cft_hint":"tank_hint"),374,174,MUTED);
    }
    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partial){
        int mx=(int)((mouseX-left)/scale),my=(int)((mouseY-top)/scale);
        g.fill(0,0,width,height,0x6106080c);
        var pose=g.pose();
        pose.pushPose();pose.translate(left,top,0);pose.scale(scale,scale,1);
        g.fill(0,0,W,H,0xf0152029);
        g.fill(0,0,W,25,0xff283542);
        label(g,Component.literal(frame.name+"    ").append(title),13,8,WHITE);
        Component count=tr("missiles").copy().append("  "+Integer.bitCount(stations)+" / "+frame.stores.length);
        label(g,count,W-14-font.width(count),8,MUTED);

        for(int i=0;i<frame.columns();i++){
            int slot=frame.slotAt(i),x=start()+spacing()*i;
            if(slot<0){
                g.blit(RAILS,x,44,34,34,268f,0f,67,67,335,67);
                continue;
            }
            Pylon p=frame.pylon(i);
            int type=kind(p),second=p.second();
            boolean active=selected>=0 && current==p;
            boolean hot=mx>=x && mx<x+34 && my>=31 && my<78;
            Component number=Component.literal((p.number()<10?"0":"")+p.number());
            middle(g,number,x+17,32,active?GOLD:MUTED);
            g.fill(x,44,x+34,78,0xff293641);
            if(type>=DOUBLE)StoresPreview.twin(g,x,44,34,frame,slot,second,stations,stations,heat,variants,-1,WHITE);
            else if(type==0 || type==TANK)g.blit(RAILS,x,44,34,34,268f,0f,67,67,335,67);
            else StoresPreview.single(g,x,44,34,frame,ir(type),variant(type),true);
            if(type==TANK)StoresPreview.tank(g,x,44,34);
            if(!valid(slot)) {g.fill(x,44,x+34,78,0xdd1c2226);label(g,Component.literal("×"),x+14,57,0xffff6354);}
            else if(active || hot)
                g.renderOutline(x,44,34,34,active?GOLD:WHITE);
        }
        label(g,tr(frame==J10C || frame==J15T || frame==SU30SM2 || frame==TYPHOON?"choose_twin":"choose"),13,91,MUTED);
        String summary="";
        for(int type:ORDER){
            if(type>=DOUBLE)break;
            int matching=switch(variant(type)){
                case 2 -> variants>>>16;
                case 1 -> variants;
                default -> ~(variants|variants>>>16);
            };
            int countForType=Integer.bitCount(stations&(ir(type)?heat:~heat)&matching);
            if(countForType>0)summary+=(summary.isEmpty()?"":"   ")+frame.weapon(ir(type),variant(type))+" × "+countForType;
        }
        label(g,Component.literal(summary),W-14-font.width(summary),101,MUTED);
        decoys(g,mx,my);
        if(hasTanks())tankPanel(g,mx,my);
        label(g,tr("stock"),13,205,MUTED);
        g.fill(0,224,W,H,0xff202c36);
        String[] actions={"default","clear","cancel","save"};
        for(int i=0;i<4;i++)button(g,tr(actions[i]),13+i*96+(i>=2?88:0),234,92,i==3,mx,my);
        if(selected>=0)picker(g,mx,my);
        pose.popPose();
    }
    @Override public boolean mouseClicked(double mx,double my,int button){
        if(button!=0 && button!=1)return false;
        int x=Mth.floor((mx-left)/scale),y=Mth.floor((my-top)/scale);
        if(selected>=0 && x>=menuX() && x<menuX()+MENU_WIDTH && y>=TOP && y<optionY(0)+ROW) {
            for(int type:MENU){
                if(accepts(type) && y>=optionY(type) && y<optionY(type)+ROW){
                    setKind(type);
                    selected=-1;
                    break;
                }
            }
            return true;
        }
        if(y>=31 && y<78 && x>=start() && x<start()+spacing()*frame.columns() && (x-start())%spacing()<34){
            select(frame.slotAt((x-start())/spacing()),false);
            return true;
        }
        if(hasTanks() && y>=145 && y<164 && x>=273 && x<476 && (x-273)%69<64){
            select(frame.tankIndex((x-273)/69),true);return true;
        }
        if(selected>=0){selected=-1;return true;}
        if(button!=0)return false;
        int l=splitX()-HALF_TRACK,r=splitX()+HALF_TRACK;
        if(y>=165 && y<189){
            if(x>=l-26 && x<l-7)split(flares-STEP);
            else if(x>=r+7 && x<r+26)split(total()==0?capacity:flares+STEP);
            else if(x>=l-5 && x<=r+5){dragging=true;slider((mx-left)/scale);}
            return true;
        }
        if(y>=234 && y<253){
            if(x>=13&&x<105){
                variants=tanks=displaced=displacedHeat=displacedVariants=0;
                stations=allowed;
                heat=frame.defaultInfrared()&allowed;
                flares=frame.defaultFlares();
                chaff=capacity-flares;
                flareShare=(double)flares/capacity;
            }
            else if(x>=109&&x<201){variants=tanks=stations=heat=displaced=displacedHeat=displacedVariants=flares=chaff=0;}
            else if(x>=293&&x<385)onClose();
            else if(x>=389 && x<481){
                PacketDistributor.sendToServer(new FlightNetwork.Configure(craft.getId(),stations,heat,flares,chaff,tanks,variants));
                onClose();
            }
            return true;
        }
        return false;
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy){
        double x=(mx-left)/scale,y=(my-top)/scale;
        if(selected>=0)return true;
        if(Math.abs(x-splitX())>=123 || y<116 || y>=194 || dy==0 || dragging)return false;
        int delta=dy>0?STEP:-STEP;
        if(y>=136){split(flares+delta);return true;}
        int n=Mth.clamp(total()+delta,0,capacity);
        if(n!=total()){
            // Repeated scrolling must not accumulate a rounding error in the mix.
            flares=Math.min(n,STEP*(int)Math.round(n*flareShare/STEP));
            chaff=n-flares;
        }
        return true;
    }
    @Override public boolean mouseDragged(double mx,double my,int button,double dx,double dy){
        if(!dragging || button!=0)return false;
        slider((mx-left)/scale);return true;
    }
    @Override public boolean mouseReleased(double mx,double my,int button){
        if(button!=0 || !dragging)return false;
        dragging=false;return true;
    }
}
