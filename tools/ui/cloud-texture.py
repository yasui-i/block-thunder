"""Generate the soft glow and the turbulent condensation masks, side by side."""
from pathlib import Path
from random import Random
from math import hypot
from PIL import Image

assets=Path(__file__).resolve().parents[2]/"src/main/resources/assets/block_thunder/textures/gui"
rand=Random(106)
n=256
atlas=Image.new("RGBA",(n*2,n),(255,255,255,0))
atlas.paste(Image.open(assets/"plume.png").resize((n,n),Image.Resampling.BICUBIC),(0,0))
fields=[]
for size in (5,10,20,40,80,160,256):
    noise=Image.frombytes("L",(size,size),rand.randbytes(size*size))
    fields.append(noise.resize((n,n),Image.Resampling.BICUBIC))
for y in range(n):
    for x in range(n):
        d=hypot(x+.5-n/2,y+.5-n/2)*2/n
        noise=sum((layer.getpixel((x,y))/255-.5)*.75**i for i,layer in enumerate(fields))
        alpha=max(0,1-d*d)**1.55*max(0,min(1,.60+noise*.82))
        atlas.putpixel((x+n,y),(255,255,255,round(alpha*255)))
atlas.save(assets/"atmosphere.png")
