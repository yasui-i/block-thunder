package net.block_thunder.client.screen;

import net.block_thunder.client.input.FlightBindings;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;

import static net.block_thunder.client.input.FlightBindings.*;
import static org.lwjgl.glfw.GLFW.*;

/** Edit a draft so cancelling a recording or leaving the screen never changes flight controls. */
public final class FlightKeysScreen extends Screen {
    private final Screen parent;
    private final EnumMap<Action,Binding> draft=FlightBindings.copy();
    private Group group=Group.COMBAT;
    private Action recording;
    private Key first;
    private int page, pages, start, span, left, column;
    private List<Action> rows;
    private Component notice;

    public FlightKeysScreen(Screen parent) {
        super(text("title"));
        this.parent=parent;
    }

    private static Component text(String id,Object... args) {
        return Component.translatable("block_thunder.keys."+id,args);
    }

    private Button button(int x,int y,int w,Component message,Runnable run) {
        return addRenderableWidget(Button.builder(message,b->run.run()).bounds(x,y,w,20).build());
    }

    @Override protected void init() {
        span=Math.min(420,width-12);
        left=(width-span)/2;
        column=left+span/2-12;
        int capacity=Math.max(1,(height-122)/23);
        var all=Arrays.stream(Action.values()).filter(a->a.group==group).toList();
        pages=(all.size()+capacity-1)/capacity;
        page=Math.min(page,pages-1);
        rows=all.subList(page*capacity,Math.min(all.size(),(page+1)*capacity));
        start=54;
        for (Group g:Group.values()) {
            button(left+g.ordinal()*span/4,24,span/4-2,text(g.name().toLowerCase(Locale.ROOT)),
                ()->{ group=g; page=0; notice=null; rebuildWidgets(); }).active=g!=group;
        }
        int y=start;
        Action problem=null;
        for (Action a:Action.values()) if (conflict(draft,a)!=null) { problem=a; break; }
        for (Action a:rows) {
            Binding b=draft.get(a);
            Component current=b.display();
            Action collision=conflict(draft,a);
            if (recording==a) current=Component.literal("> ").append(first==null ? text("listen") :
                label(first).copy().append(" + …")).append(" <").withColor(0xffff55);
            else if (collision!=null) current=current.copy().withColor(0xff6666);
            Button bind=button(column,y,left+span-column-52,current,()->{
                recording=a; first=null; notice=null; rebuildWidgets();
            });
            bind.setTooltip(Tooltip.create(collision==null ? text("original",a.original.display()) :
                text("conflict",collision.title())));
            button(left+span-48,y,48,text("reset"),()->{
                draft.put(a,a.original); notice=null; rebuildWidgets();
            }).active=!b.equals(a.original);
            y+=23;
        }
        int bottom=height-25;
        if (pages>1) {
            button(left,bottom-24,32,Component.literal("<"),()->changePage(-1)).active=page>0;
            button(left+span-32,bottom-24,32,Component.literal(">"),()->changePage(1)).active=page+1<pages;
        }
        button(left,bottom,span/3-3,text("reset_all"),()->{
            draft.replaceAll((a,b)->a.original); notice=null; rebuildWidgets();
        });
        button(left+span/3,bottom,span/3-3,CommonComponents.GUI_CANCEL,this::onClose);
        button(left+2*span/3,bottom,span/3,text("save"),()->{
            if (FlightBindings.save(draft)) onClose();
            else notice=text("failed").copy().withColor(0xff6666);
        }).active=problem==null;
        if (problem!=null && recording==null)
            notice=text("duplicates",problem.title(),conflict(draft,problem).title()).copy().withColor(0xff8888);
    }

    private void changePage(int step) {
        int next=Math.clamp(page+step,0,pages-1);
        if (next!=page) { page=next; rebuildWidgets(); }
    }

    @Override public void render(GuiGraphics g,int x,int y,float partialTick) {
        super.render(g,x,y,partialTick);
        Component heading=pages==1 ? title : title.copy().append("   "+(page+1)+" / "+pages);
        g.drawCenteredString(font,heading,width/2,9,0xffffff);
        for (int i=0;i<rows.size();i++) {
            Action a=rows.get(i);
            int top=start+i*23;
            int maxWidth=column-left-6;
            Component title=a.title();
            String name=title.getString();
            if (font.width(name)>maxWidth) {
                name=font.plainSubstrByWidth(name,maxWidth-font.width("…"))+"…";
                if (x>=left && x<column && y>=top && y<top+20) setTooltipForNextRenderPass(title);
            }
            g.drawString(font,name,left,top+6,recording==a ? 0xffff55 : 0xffffff);
        }
        Component tip=recording!=null ? text("record") : notice!=null ? notice : text("help");
        int max=span-(pages>1?70:0);
        float scale=Math.min(1f,(float)max/Math.max(1,font.width(tip)));
        g.pose().pushPose();
        g.pose().translate(width/2f,height-43,0);
        g.pose().scale(scale,scale,1);
        g.drawCenteredString(font,tip,0,0,0xdddddd);
        g.pose().popPose();
    }

    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if (recording==null && dy!=0) changePage(dy<0?1:-1);
        return true;
    }

    @Override public void onClose() { minecraft.setScreen(parent); }

    public boolean recording() { return recording!=null; }

    private void capture(Key raw,boolean down) {
        Key k=canonical(raw);
        if (down && first==null) { first=k; rebuildWidgets(); }
        else if (down && !k.equals(first)) finish(new Binding(first,k));
        else if (!down && k.equals(first)) finish(new Binding(null,k));
    }

    private void finish(Binding binding) {
        if (binding!=null) draft.put(recording,binding);
        first=null;
        recording=null;
        notice=null;
        rebuildWidgets();
    }

    @Override public boolean keyPressed(int code,int scan,int mods) {
        if (!recording()) return super.keyPressed(code,scan,mods);
        if (code==GLFW_KEY_ESCAPE) finish(null);
        else capture(InputConstants.getKey(code,scan),true);
        return true;
    }

    @Override public boolean keyReleased(int code,int scan,int mods) {
        if (!recording()) return super.keyReleased(code,scan,mods);
        capture(InputConstants.getKey(code,scan),false);
        return true;
    }

    @Override public boolean mouseClicked(double x,double y,int button) {
        if (!recording()) return super.mouseClicked(x,y,button);
        capture(mouse(button),true);
        return true;
    }

    @Override public boolean mouseReleased(double x,double y,int button) {
        if (!recording()) return super.mouseReleased(x,y,button);
        capture(mouse(button),false);
        return true;
    }
}
