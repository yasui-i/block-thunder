package net.block_thunder.client.screen;

import net.block_thunder.BlockThunder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen.ItemPickerMenu;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Only the screen's view has header rows. Search and the tab registry keep real items only. */
public final class AircraftCatalog {
    private static final ResourceLocation BACKGROUND=BlockThunder.id("textures/gui/catalog.png");
    private static final ResourceLocation FLAGS=BlockThunder.id("textures/gui/catalog_flags.png");
    private static final int COLUMNS=9, VISIBLE=5, X=8, Y=17, CELL=18;
    private static final int FLAG_WIDTH=CELL*COLUMNS, FLAG_ATLAS_WIDTH=FLAG_WIDTH*5;
    private enum Section {
        CHINA("cn",0), RUSSIA("ru",1), USA("us",2), FRANCE("fr",3), GERMANY("de",4),
        GROUND("ground",-1), OTHER("other",-1);
        final Component title;
        final int flagIndex;
        Section(String id,int flagIndex) {
            title=Component.translatable("catalog.block_thunder."+id);
            this.flagIndex=flagIndex;
        }
    }
    private final Map<Section,List<ItemStack>> contents=new EnumMap<>(Section.class);
    private final EnumSet<Section> folded=EnumSet.noneOf(Section.class);
    private final Map<Integer,Section> headers=new HashMap<>();

    private static Section group(ItemStack stack) {
        var data=stack.get(DataComponents.BLOCK_ENTITY_DATA);
        var key=data==null?BuiltInRegistries.ITEM.getKey(stack.getItem()):
            ResourceLocation.tryParse(data.copyTag().getString("EntityType"));
        if(key==null || !key.getNamespace().equals(BlockThunder.ID))return Section.OTHER;
        return switch(key.getPath()) {
            case "j10c","j15t","j16" -> Section.CHINA;
            case "su30sm2" -> Section.RUSSIA;
            case "f15ex","f16c" -> Section.USA;
            case "rafale" -> Section.FRANCE;
            case "typhoon" -> Section.GERMANY;
            case "ground_radar" -> Section.GROUND;
            default -> Section.OTHER;
        };
    }

    public float load(ItemPickerMenu menu,int firstRow) {
        contents.clear();
        for(var stack:menu.items)if(!stack.isEmpty())
            contents.computeIfAbsent(group(stack),k->new ArrayList<>()).add(stack);
        return arrange(menu,firstRow);
    }

    private float arrange(ItemPickerMenu menu,int row) {
        headers.clear();
        var items=menu.items;
        items.clear();
        contents.forEach((group,stacks)->{
            headers.put(items.size()/COLUMNS,group);
            for(int i=0;i<COLUMNS;i++)items.add(ItemStack.EMPTY);
            if(!folded.contains(group))items.addAll(stacks);
            while(items.size()%COLUMNS!=0)items.add(ItemStack.EMPTY);
        });
        int range=items.size()/COLUMNS-VISIBLE;
        float offset=range>0?Math.min(1,row/(float)range):0;
        menu.scrollTo(offset);
        return offset;
    }

    public static int top(ItemPickerMenu menu,float scroll) {
        return Math.max(0,Math.round(scroll*(menu.items.size()/COLUMNS-VISIBLE)));
    }

    public Component flagTooltip(ItemPickerMenu menu,float scroll,int x,int y) {
        if(x<X || x>=X+FLAG_WIDTH || y<Y || y>=Y+CELL*VISIBLE || !menu.getCarried().isEmpty())return null;
        Section group=headers.get(top(menu,scroll)+(y-Y)/CELL);
        return group!=null && group.flagIndex>=0?group.title:null;
    }

    public float click(ItemPickerMenu menu,float scroll,double x,double y) {
        if(x<X || x>=X+CELL*COLUMNS || y<Y || y>=Y+CELL*VISIBLE)return -1;
        int first=top(menu,scroll);
        Section group=headers.get(first+(int)((y-Y)/CELL));
        if(group==null)return -1;
        if(!menu.getCarried().isEmpty())return scroll;
        if(!folded.add(group))folded.remove(group);
        return arrange(menu,first);
    }

    public void draw(GuiGraphics g,ItemPickerMenu menu,float scroll) {
        var font=Minecraft.getInstance().font;
        int first=top(menu,scroll);
        for(int i=0;i<VISIBLE;i++) {
            var group=headers.get(first+i);
            if(group==null)continue;
            int y=Y+i*CELL;
            if(group.flagIndex>=0) {
                g.blit(FLAGS,X,y,group.flagIndex*FLAG_WIDTH,0,FLAG_WIDTH,CELL,FLAG_ATLAS_WIDTH,CELL);
                g.fill(X+146,y+3,X+160,y+15,0xb31b2028);
            } else {
                g.blit(BACKGROUND,X,y,0,0,FLAG_WIDTH,CELL,FLAG_WIDTH,CELL);
                g.drawCenteredString(font,group.title,X+81,y+5,0xffffffff);
            }
            g.fill(X+149,y+8,X+157,y+10,0xffffffff);
            if(folded.contains(group))g.fill(X+152,y+5,X+154,y+13,0xffffffff);
        }
    }
}
