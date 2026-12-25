package net.block_thunder.client.hud;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.client.FlightClient;

import static net.block_thunder.network.FlightNetwork.FLARE;
import static net.block_thunder.network.FlightNetwork.CHAFF;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

public final class StoresPreview extends DisplayInk {
    private static final ResourceLocation ATLAS=texture("stores");
    private static final ResourceLocation RAILS=texture("rails");
    StoresPreview(GuiGraphics gui) { super(gui); }

    private void sprite(int x,int y,int u,int v,int width,int height) {
        g.blit(ATLAS,x,y,width,height,(float)u,(float)v,width,height,512,128);
    }

    private void rail(int x,int index) {
        g.blit(RAILS,x,57,67,67,67f*index,0f,67,67,335,67);
    }

    // Both previews use the physical arrangement of the adapter.
    enum Pair {
        STAGGERED, PARALLEL, REVERSED, TANDEM;
        static Pair of(Airframe frame,int first,int second,int heat) {
            if(frame==Airframe.F15EX && first<2)return TANDEM;
            if(frame==Airframe.TYPHOON)return (heat&((1<<first)|(1<<second)))==0?STAGGERED:PARALLEL;
            if(frame==Airframe.F15EX)return (first&1)==0?PARALLEL:REVERSED;
            return STAGGERED;
        }
    }

    // A double load is selected as one preset and expended round by round.
    // Use the centre of the original sprite to omit its single-store count.
    public static void twin(GuiGraphics g,int x,int y,int size,Airframe frame,int first,int second,int planned,int loaded,int heat,int variants,int focus,int ink) {
        g.blit(RAILS,x,y,size,size,268f,0f,67,67,335,67);
        Pair layout=Pair.of(frame,first,second,heat);
        int half=frame==Airframe.TYPHOON && layout==Pair.STAGGERED?Math.round(size*.59f):size/2, gap=size-half;
        for(int i=0;i<2;i++) {
            int slot=i==0?first:second,bit=1<<slot;
            int px=x+(layout==Pair.TANDEM?gap/2:layout==Pair.REVERSED?(1-i)*gap:i*gap);
            int py=y+(layout==Pair.TANDEM?i*gap:layout==Pair.STAGGERED?(1-i)*gap:gap/2);
            if((planned&bit)!=0 && hasIcon(frame.missileModel((heat&bit)!=0,Airframe.variantAt(variants,slot)))){
                icon(g,px,py,half,frame.missileModel((heat&bit)!=0,Airframe.variantAt(variants,slot)),(loaded&bit)!=0);
            } else if((planned&bit)!=0){
                int u=((loaded&bit)!=0?0:134)+((heat&bit)!=0?0:67);
                // Trim the numeral from the lower-right corner.
                int upper=Math.round(half*39/51f),lower=Math.round(half*44/51f);
                g.blit(RAILS,px,py,half,upper,u+8f,8f,51,39,335,67);
                g.blit(RAILS,px,py+upper,lower,half-upper,u+8f,47f,44,12,335,67);
            }
            if(slot==focus)g.renderOutline(px,py,half,half,ink);
        }
    }

    private static final ResourceLocation EURO=texture("euro_rails");
    private static boolean hasIcon(int model) {return model>=10 && model<=16;}
    private static void icon(GuiGraphics g,int x,int y,int size,int model,boolean loaded) {
        g.blit(EURO,x,y,size,size,(model-10)*64f,loaded?0f:64f,64,64,448,128);
    }
    public static void single(GuiGraphics g,int x,int y,int size,Airframe frame,boolean heat,int variant,boolean loaded) {
        int model=frame.missileModel(heat,variant);
        int rail=hasIcon(model)?4:(heat?0:1)+(loaded?0:2);
        g.blit(RAILS,x,y,size,size,67f*rail,0f,67,67,335,67);
        if(hasIcon(model))icon(g,x,y,size,model,loaded);
    }

    private static final ResourceLocation TANK=texture("drop_tank");
    public static void tank(GuiGraphics g,int x,int y,int size) {
        g.blit(TANK,x,y,size,size,0f,0f,67,67,67,67);
    }

    public static void cartridge(GuiGraphics g,int x,int y,boolean flare) {
        var pose=g.pose();
        pose.pushPose();
        pose.translate(x,y,0);
        pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(-90));
        g.blit(ATLAS,0,0,34,7,flare?62f:124f,89f,58,11,512,128);
        pose.popPose();
    }

    private void counter(FlightMessages messages,int index,int mode,String count) {
        int x=index*189;
        boolean active=FlightClient.dispenserMode()==mode;
        g.fill(x,11,x+184,46,active?0xb58c8b8f:0xd943454a);
        g.renderOutline(x,11,184,35,active?0xffefefef:0xff393a3e);
        sprite(x+120,12,index*62,78,61,33);
        push(x+12,28,.82f);
        messages.value(count,0,0,active?0xff232427:-1);
        pop();
    }

    void draw(Aircraft plane,FlightMessages messages) {
        var frame=plane.airframe();
        int count=frame.columns();
        int width=Math.max(816,69*count-2);
        float scale=Math.min((g.guiWidth()-12f)/width,g.guiHeight()/1440f);
        push((g.guiWidth()-width*scale)*.5,g.guiHeight()-138*scale,scale);
        int selected=plane.nextStore(), group=plane.selectedStores();
        int start=(width-69*count+2)/2;
        for(int col=0;col<count;col++) {
            int slot=frame.slotAt(col),x=start+69*col;
            if(slot<0) {
                rail(x,4);
                continue;
            }
            int second=frame.secondSlotAt(col);
            int tank=frame.pylon(col).tank();
            if(tank>=0 && (plane.tanks()&1<<tank)!=0) {
                rail(x,4);tank(g,x,57,67);continue;
            }
            if(second>=0 && (plane.planned()&1<<second)!=0) {
                twin(g,x,57,67,frame,slot,second,plane.planned(),plane.stores(),plane.heatMask(),plane.variants(),selected,-1);
                if((group&((1<<slot)|(1<<second)))!=0)g.renderOutline(x,57,67,67,-1);
                continue;
            }
            if(slot>=frame.stores.length){rail(x,4);continue;}
            boolean loaded=(plane.stores()&(1<<slot))!=0;
            if((plane.planned()&(1<<slot))==0){ rail(x,4); continue; }
            single(g,x,57,67,frame,plane.shortRange(slot),Airframe.variantAt(plane.variants(),slot),loaded);
            if((group&1<<slot)!=0) g.renderOutline(x,57,67,67,-1);
            if(slot==selected) {
                for(int i=0;i<20;i++) g.fill(x+23+i/2,58+i,x+44-i/2,59+i,-1);
            }
        }
        String hot=Integer.toString(plane.flares()), foil=Integer.toString(plane.chaff());
        counter(messages,0,FLARE|CHAFF,hot+"/"+foil);
        counter(messages,1,FLARE,hot);
        counter(messages,2,CHAFF,foil);
        sprite(567,11,410,0,35,35);
        sprite(width-193,0,212,0,46,46);
        sprite(width-133,0,268,0,133,46);
        pop();
    }
}
