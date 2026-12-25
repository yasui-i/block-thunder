package net.block_thunder.client.screen;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Locale;
import java.util.function.BooleanSupplier;

import static net.block_thunder.network.FlightNetwork.*;

/** All coordinates, permissions and ownership are resolved again on the server. */
public final class TrainingScreen extends Screen {
    private static final int W=306,H=214,WHITE=0xfff3f5f6,MUTED=0xffb9c9d3,GOLD=0xffffc479;
    private static Airframe lastFrame=Airframe.J10C;
    private static Pattern lastPattern=Pattern.AWAY;
    private static int lastRange=2000;

    private final Aircraft host;
    private Airframe frame=lastFrame;
    private Pattern pattern=lastPattern;
    private int range=lastRange;
    private int x,y;

    public TrainingScreen(Aircraft craft) {
        super(tr("title"));
        host=craft;
    }

    private static Component tr(String key) {return Component.translatable("training.block_thunder."+key);}
    @Override public void tick() {
        if(!host.isAlive() || minecraft.player==null || minecraft.player.getVehicle()!=host)onClose();
    }

    private void send(int distance) {
        if(distance!=0) { lastRange=distance; lastFrame=frame; lastPattern=pattern; }
        PacketDistributor.sendToServer(new Training(host.getId(),frame,pattern,distance));
        onClose();
    }

    private void option(int left,int top,int w,Component text,BooleanSupplier selected,Runnable click) {
        addRenderableWidget(new Button(x+left,y+top,w,19,text,b->click.run(),label->label.get()) {
            @Override protected void renderWidget(GuiGraphics g,int mx,int my,float partial) {
                boolean active=selected.getAsBoolean(),hover=isHoveredOrFocused();
                int l=getX(),t=getY();
                g.fill(l,t,l+w,t+19,active?0xff9c4825:hover?0xff53636c:0xff35434f);
                if(active || hover)g.renderOutline(l,t,w,19,active?GOLD:MUTED);
                g.drawString(font,text,l+(w-font.width(text))/2,t+5,WHITE,false);
            }
        });
    }

    @Override protected void init() {
        x=(width-W)/2; y=(height-H)/2;
        for(int i=0;i<Airframe.AVAILABLE.size();i++) {
            var f=Airframe.AVAILABLE.get(i);
            String label=switch(f){case TYPHOON -> "EF-2000"; case RAFALE -> "Rafale C"; default -> f.name;};
            option(11+72*(i%4),39+i/4*21,68,Component.literal(label),()->frame==f,()->frame=f);
        }
        for(var p:Pattern.values())
            option(11+72*p.ordinal(),96,68,tr(p.name().toLowerCase(Locale.ROOT)),()->pattern==p,()->pattern=p);
        for(int i=0;i<TARGET_RANGES.size();i++) {
            int d=TARGET_RANGES.get(i);
            option(11+48*i,132,44,Component.literal(d<1000?"0.5":Integer.toString(d/1000)),()->range==d,()->range=d);
        }
        option(11,185,92,tr("clear"),()->false,()->send(0));
        option(107,185,92,CommonComponents.GUI_CANCEL,()->false,this::onClose);
        option(203,185,92,tr("spawn"),()->true,()->send(range));
    }

    @Override public void render(GuiGraphics g,int mx,int my,float partial) {
        g.fill(0,0,width,height,0x6106080c);
        g.fill(x,y,x+W,y+H,0xf0152029);
        g.fill(x,y,x+W,y+22,0xff283542);
        g.drawString(font,title,x+11,y+7,WHITE,false);
        g.drawString(font,host.airframe().name,x+W-11-font.width(host.airframe().name),y+7,MUTED,false);
        g.drawString(font,tr("frame"),x+11,y+27,MUTED,false);
        g.drawString(font,tr("pattern"),x+11,y+84,MUTED,false);
        g.drawString(font,tr("range"),x+11,y+120,MUTED,false);
        g.drawString(font,tr("note"),x+11,y+157,MUTED,false);
        g.drawString(font,tr("expiry"),x+11,y+169,MUTED,false);
        for(var widget:renderables)widget.render(g,mx,my,partial);
    }
}
