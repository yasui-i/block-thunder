"""Extra flight notices at the same scale as flight-text.py."""
from pathlib import Path
from PIL import Image,ImageFont,ImageDraw
dest=Path(__file__).resolve().parents[2]/'local-assets/assets/block_thunder/textures/gui/loadout_text.png'
atlas=Image.new('RGBA',(1024,256),(255,255,255,0))
def put(label,y,w,h,size,x=0):
    font=ImageFont.truetype('C:/Windows/Fonts/msyh.ttc',size*3)
    mask=Image.new('L',(w*3,h*3))
    rect=font.getbbox(label)
    assert rect[2]-rect[0]<mask.width
    ImageDraw.Draw(mask).text((6-rect[0],(mask.height-rect[3]-rect[1])/2),label,font=font,fill=255)
    mask=mask.resize((w,h),Image.Resampling.LANCZOS)
    if h==40 and x==0:
        # Match the first visible stroke to the gear / airbrake notices.
        # The closing quotation mark occupies an entire CJK cell in YaHei.
        # Keep the recorded tight spacing before the next character.
        join=86
        mask.paste(mask.crop((98,0,w,h)),(join,0))
        offset=mask.point(lambda a: 255 if a >= 64 else 0).getbbox()[0]-15
        mask=mask.crop((offset,0,w+offset,h))
    atlas.paste((255,255,255,255),(x,y,x+mask.width,y+h),mask)
put('“机动”模式：启用；攻角限制：关闭',0,540,40,24)
put('“机动”模式：关闭；攻角限制：启用',42,540,40,24)
put('23 毫米 23-3 型',86,240,30,26)
put('机轮制动',86,128,30,26,256)
put('已选武器：R-77-1 空对空导弹',0,422,40,24,570)
put('已选武器：R-74M2 空对空导弹',42,422,40,24,570)
put('30 毫米 GSh-30-1',86,250,30,25,400)
put('R-77-1',86,113,30,26,660)
put('R-74M2',86,130,30,26,780)
put('R-74M',170,116,30,26,256)
put('已选武器：R-74M 空对空导弹',212,422,40,24,570)
put('已选武器：AIM-120D 空对空导弹',128,442,40,24,570)
put('已选武器：AIM-9X 空对空导弹',170,442,40,24,570)
put('20 毫米 M61A1',128,240,30,25,0)
put('AIM-120D',128,156,30,26,256)
put('AIM-9X',128,125,30,26,424)
atlas.save(dest)
atlas=Image.new('RGBA',(1024,320),(255,255,255,0))
for i,weapon in enumerate(('MICA-EM','MICA-IR','AIM-120C-5','IRIS-T','AIM-120B','AIM-9M','R.550 魔术 2')):
    put('已选武器：'+weapon+' 空对空导弹',44*(i//2) if i<6 else 260,498,40,24,2+512*(i%2))
    put(weapon,132 if i<4 else 216,228,30,26,(i%4)*230)
put('30 毫米 30M791',176,320,30,25,320)
put('27 毫米 BK 27',176,320,30,25,652)
for i,label in enumerate(('阵风 C F3-R','EF-2000')):
    put(label,176,128,32,21,128*i)
atlas.save(dest.with_name('euro_text.png'))
