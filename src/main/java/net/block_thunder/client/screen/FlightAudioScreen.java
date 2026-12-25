package net.block_thunder.client.screen;

import net.block_thunder.client.audio.AudioMix;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

public final class FlightAudioScreen extends Screen {
    private final Screen parent;
    private int left, right, top, bottom, start, rowHeight, visibleRows;
    private static final AudioMix.Channel[] ROWS=AudioMix.Channel.values();

    public FlightAudioScreen(Screen parent) {
        super(Component.translatable("block_thunder.audio.title"));
        this.parent=parent;
    }

    @Override protected void init() {
        int panel=Math.min(566,width-12);
        left=(width-panel)/2;
        right=left+panel;
        rowHeight=Math.max(12,Math.min(28,(height-78)/ROWS.length));
        visibleRows=Math.min(ROWS.length,Math.max(1,(height-78)/rowHeight));
        start=Math.min(start,ROWS.length-visibleRows);
        top=Math.max(6,(height-visibleRows*rowHeight-78)/2);
        bottom=top+22+visibleRows*rowHeight;
        int split=left+Math.round(panel*.55f);
        for(int i=0;i<visibleRows;i++) {
            var channel=ROWS[i+start];
            var row=new Fader(channel,split,top+22+i*rowHeight,right-31-split,rowHeight);
            addRenderableWidget(row);
        }
        int side=Math.min(217,(panel-4)/2), x=width/2;
        addRenderableWidget(Button.builder(propagationLabel(),b->{
            AudioMix.setPropagation(!AudioMix.propagation());
            b.setMessage(propagationLabel());
        }).bounds(x-side-2,bottom+5,side,20).tooltip(net.minecraft.client.gui.components.Tooltip.create(
            Component.translatable("block_thunder.audio.propagation_hint"))).build());
        addRenderableWidget(Button.builder(toneLabel(),b->{
            AudioMix.setAircraftTones(!AudioMix.aircraftTones());
            b.setMessage(toneLabel());
        }).bounds(x+2,bottom+5,side,20).build());
        addRenderableWidget(Button.builder(Component.translatable("block_thunder.audio.reset"),b->{
            for(var c:ROWS) if(c.available) AudioMix.set(c,c.initial);
            AudioMix.setAircraftTones(false);
            AudioMix.setPropagation(true);
            rebuildWidgets();
        }).bounds(x-side-2,bottom+29,side,20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE,b->onClose())
            .bounds(x+2,bottom+29,side,20).build());
    }

    private static Component propagationLabel() {
        return Component.translatable(AudioMix.propagation()
            ? "block_thunder.audio.propagation_on" : "block_thunder.audio.propagation_off");
    }

    private static Component toneLabel() {
        return Component.translatable(AudioMix.aircraftTones()
            ? "block_thunder.audio.rwr_aircraft" : "block_thunder.audio.rwr_default");
    }

    @Override public void render(GuiGraphics g,int mx,int my,float partial) {
        g.fillGradient(0,0,width,height,0xff273340,0xff222b34);
        g.fillGradient(left,top,right,bottom,0xff343a42,0xff293642);
        g.drawString(font,title,left+7,top+5,0xfff2f4f6,false);
        g.fill(left,top+17,right,top+18,0xff565e65);
        for(var child:children()) if(child instanceof Fader f) {
            int y=f.getY(), yText=y+(f.getHeight()-8)/2;
            boolean hover=mx>=left && mx<right && my>=y && my<y+f.getHeight();
            if(hover || f.isFocused()) g.fill(left,y,right,y+f.getHeight()-1,0xff454e58);
            g.enableScissor(left,y,f.getX()-3,y+f.getHeight());
            g.drawString(font,f.label,left+10,yText,f.active?0xffd7dbdf:0xff969da5,false);
            g.disableScissor();
            g.fill(f.getX()-1,y+2,f.getX(),y+f.getHeight()-2,0xff48515a);
        }
        super.render(g,mx,my,partial);
    }

    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial) {}
    @Override public boolean mouseScrolled(double x,double y,double horizontally,double vertically) {
        int next=Mth.clamp(start+(vertically>0?-1:vertically<0?1:0),0,ROWS.length-visibleRows);
        if(next==start) return super.mouseScrolled(x,y,horizontally,vertically);
        start=next;
        rebuildWidgets();
        return true;
    }

    @Override public void removed() { AudioMix.save(); }
    @Override public void onClose() { if(minecraft!=null) minecraft.setScreen(parent); }

    private final class Fader extends AbstractSliderButton {
        private final AudioMix.Channel channel;
        private final Component label;

        Fader(AudioMix.Channel channel,int x,int y,int w,int h) {
            super(x,y,w,h,Component.empty(),AudioMix.get(channel)/100.0);
            this.channel=channel;
            label=Component.translatable("block_thunder.audio."+channel.key());
            active=channel.available;
            updateMessage();
        }

        @Override protected void updateMessage() {
            setMessage(label.copy().append(" ").append(readout()));
        }

        private Component readout() {return active?Component.literal(Integer.toString((int)Math.round(value*100)))
            :Component.translatable("block_thunder.audio.unavailable");}

        @Override protected void applyValue() {AudioMix.set(channel,(int)Math.round(value*100));}

        @Override public void renderWidget(GuiGraphics g,int mx,int my,float partial) {
            int y=getY()+getHeight()/2, x=getX()+4, end=getX()+getWidth()-4;
            g.fill(x,y-2,end,y+2,active?0xff565a5d:0xff41474e);
            if (active) g.fill(x,y-2,x+(int)Math.round((end-x)*value),y+2,isFocused()?0xffb0b2b3:0xff909394);
            g.drawString(font,readout(),end+4,y-4,0xffaab1b8,false);
        }
    }
}
