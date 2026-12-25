"""Build transparent store sprites from the two supplied loadout strips."""
from PIL import Image, ImageFilter
from pathlib import Path
import numpy as np
import sys
source=Path(sys.argv[1]) if len(sys.argv)>1 else Path.home()/'AppData/Local/Temp'
def sheet(prefix):
    return Image.open(next(source.glob('codex-clipboard-'+prefix+'*.png'))).convert('RGB')
ef,rf=sheet('3b7d59eb'),sheet('46e9de6d')
out=Image.new('RGBA',(448,128))
for i,(src,x,y) in enumerate(((rf,431,167),(rf,431,234),(ef,1147,357),(ef,812,491),
                              (ef,1147,424),(ef,812,557),(rf,431,301))):
    tile=src.crop((x-32,y-32,x+32,y+32))
    a=np.array(tile,dtype=np.int16)
    bg=np.median(a[:5],axis=(0,1))
    mask=np.max(abs(a-bg),axis=2)
    tile.putalpha(Image.fromarray(np.clip((mask-2)*35,0,255).astype('uint8')))
    out.paste(tile,(i*64,0))
    tile.putalpha(tile.getchannel('A').point(lambda n:n*.26))
    out.paste(tile,(i*64,64))
out.save(Path(__file__).resolve().parents[2]/'local-assets/assets/block_thunder/textures/gui/euro_rails.png')
