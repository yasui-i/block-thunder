"""Build the warning and hold-to-abandon HUD atlas from the user-supplied takeoff reference."""
from pathlib import Path
import sys, subprocess
import imageio_ffmpeg
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageFilter

def sample(t):
    cmd=[imageio_ffmpeg.get_ffmpeg_exe(),"-loglevel","error","-ss",str(t),"-i",sys.argv[1],
         "-vf","crop=464:64:1044:158","-frames:v","1","-pix_fmt","rgb24","-f","rawvideo","pipe:1"]
    return np.frombuffer(subprocess.check_output(cmd),np.uint8).reshape(64,464,3).astype(float)

def mask(value):
    return Image.fromarray(np.clip(value*255+.5,0,255).astype(np.uint8))

def ink(coverage,rgb,outline):
    base=Image.new("RGBA",coverage.size,(20,16,20,0))
    if outline:
        shade=coverage.filter(ImageFilter.MaxFilter(3)).filter(ImageFilter.GaussianBlur(.45))
        base.putalpha(shade.point(lambda a:a*.86))
    front=Image.new("RGBA",coverage.size,rgb)
    front.putalpha(coverage)
    return Image.alpha_composite(base,front)

def lettering(text,size,face,px):
    m=Image.new("L",tuple(n*3 for n in size))
    font=ImageFont.truetype("C:/Windows/Fonts/"+face,px*3)
    a,b,c,d=font.getbbox(text)
    ImageDraw.Draw(m).text(((m.width-a-c)/2,(m.height-b-d)/2),text,font=font,fill=255)
    return ink(m.resize(size,Image.Resampling.LANCZOS),(255,255,255),True)

# Separate the chroma from the changing sky. The key has its own position
# and contents so a custom binding cannot leave a baked G on the display.
ref=np.median([sample(t) for t in (76.38,76.50,76.64,76.8,77.0)],axis=0)
r,g,b=ref[:,76:460].transpose(2,0,1)
coverage=np.clip((r-g-17)/121,0,1)*np.clip((r-57)/112,0,1)
coverage[:9]=coverage[54:]=0
atlas=Image.new("RGBA",(1024,128))
atlas.paste(ink(mask(coverage),(218,29,22),True),(0,0))
cap=Image.new("RGBA",(192,192))
p=ImageDraw.Draw(cap)
p.rounded_rectangle((9,9,182,182),radius=19,fill=(15,19,21,248))
p.rounded_rectangle((21,20,170,170),radius=15,outline=(56,59,60,252),width=6)
atlas.paste(cap.resize((64,64),Image.Resampling.LANCZOS),(384,0))
glyph=mask((ref[21:53,30:54,1]-34)/145)
glyph.paste(0,(0,0,24,2))
glyph.paste(0,(0,30,24,32))
glyph.paste(0,(22,0,24,32))
# Match FlightMessages.KEY_GLYPHS. Keep key labels independent of the warning.
for i,ch in enumerate("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789+lt "):
    x,y=480+(i%17)*32,(i//17)*40
    if ch=="G":
        atlas.paste(ink(glyph,(190,194,195),False),(x+4,y+4))
        continue
    if ch==" ":continue
    # Draw without the outline used for the countdown.
    face=ImageFont.truetype("C:/Windows/Fonts/segoeuil.ttf",105)
    m=Image.new("L",(132,120))
    a,b,c,d=face.getbbox(ch)
    ImageDraw.Draw(m).text(((132-a-c)/2,(120-b-d)/2),ch,font=face,fill=255)
    m=m.crop(m.getbbox())
    w=min(28,round(m.width*.27))
    h=min(33,round(m.height/3))
    shape=m.resize((w,h),Image.Resampling.LANCZOS)
    atlas.paste(ink(shape,(190,194,195),False),(x+(32-w)//2,y+(40-h)//2+(2 if ch=="t" else 0)))
atlas.paste(lettering("弃机倒计时：",(256,56),"msyh.ttc",37),(0,66))
for i in range(4):
    atlas.paste(lettering(str(i),(36,50),"segoeui.ttf",38),(256+i*36,66))
atlas.save(Path(__file__).resolve().parents[2]/"local-assets/assets/block_thunder/textures/gui/flight_prompts.png")
