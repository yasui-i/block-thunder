package net.block_thunder.client.screen;

import net.block_thunder.BlockThunder;
import net.block_thunder.audio.CockpitVoice;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

public final class CockpitVoiceScreen extends Screen {
    private static final CockpitVoice[] LINES=CockpitVoice.values();
    private final Screen parent;
    private SoundInstance playing;
    private int page,pages;
    private CockpitVoice.Language language=CockpitVoice.Language.CN;

    public CockpitVoiceScreen(Screen parent) {
        super(Component.translatable("block_thunder.voice.title"));
        this.parent=parent;
    }

    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.literal(language==CockpitVoice.Language.CN?"中文":language.name()),b->{
            stop();
            var choices=CockpitVoice.Language.values();
            language=choices[(language.ordinal()+1)%choices.length];
            rebuildWidgets();
        }).bounds(6,4,42,20).build());
        int count=Math.max(1,(height-64)/22);
        pages=(LINES.length+count-1)/count;
        page=Math.min(page,pages-1);
        int widthOfList=Math.min(304,width-16);
        for (int i=page*count;i<Math.min(LINES.length,(page+1)*count);i++) {
            var voice=LINES[i];
            var label=Component.translatable("block_thunder.voice."+voice.path());
            addRenderableWidget(Button.builder(label,b->play(voice))
                .bounds((width-widthOfList)/2,28+(i-page*count)*22,widthOfList,20).build()).active=voice.duration(language)>0;
        }
        addRenderableWidget(Button.builder(Component.literal("<"),b->changePage(-1))
            .bounds(width/2-106,height-26,32,20).build()).active=page>0;
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE,b->onClose())
            .bounds(width/2-68,height-26,136,20).build());
        addRenderableWidget(Button.builder(Component.literal(">"),b->changePage(1))
            .bounds(width/2+74,height-26,32,20).build()).active=page+1<pages;
    }

    private void changePage(int step) {
        page=Math.clamp(page+step,0,pages-1);
        rebuildWidgets();
    }

    private void play(CockpitVoice voice) {
        stop();
        playing=new SimpleSoundInstance(BlockThunder.cockpitVoice(voice,language).getLocation(),SoundSource.PLAYERS,.85f,1,
            RandomSource.create(),false,0,SoundInstance.Attenuation.NONE,0,0,0,true);
        minecraft.getSoundManager().play(playing);
    }

    private void stop() {
        if (playing!=null) minecraft.getSoundManager().stop(playing);
        playing=null;
    }

    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if (dy!=0) changePage(dy<0?1:-1);
        return true;
    }

    @Override public void render(GuiGraphics g,int x,int y,float partial) {
        super.render(g,x,y,partial);
        g.drawCenteredString(font,title.copy().append("   "+(page+1)+" / "+pages),width/2,9,0xffffff);
    }

    @Override public void removed() { stop(); }
    @Override public void onClose() { minecraft.setScreen(parent); }
}
