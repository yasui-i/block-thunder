"""Generate deployment sprites for Block Thunder using Pillow."""
from pathlib import Path
import json
from PIL import Image,ImageDraw
root=Path(__file__).resolve().parents[2]/"src/main/resources/assets/block_thunder"
def save(name, data):
    path=root/name
    path.parent.mkdir(exist_ok=True,parents=True)
    if isinstance(data,Image.Image): data.save(path)
    else: path.write_text(json.dumps(data,ensure_ascii=False,indent=2)+"\n",encoding='utf8')

for name in ('j16','f16c','j10c','j15t','su30sm2','f15ex','rafale','typhoon'):
    save('models/item/'+name+'.json',{'parent':'minecraft:item/generated','textures':{'layer0':'block_thunder:item/'+name}})
save('blockstates/ground_radar.json',{'variants':{'':{'model':'block_thunder:block/ground_radar'}}})
save('models/block/ground_radar.json',{'parent':'minecraft:block/cube_all','textures':{'all':'block_thunder:block/ground_radar'}})
save('models/item/ground_radar.json',{'parent':'block_thunder:block/ground_radar'})
img=Image.new('RGB',(32,32),'#28383b')
d=ImageDraw.Draw(img)
d.rectangle((1,1,30,30),outline='#697c7d',width=2)
d.rectangle((4,5,27,26),fill='#0a2222',outline='#162225')
d.ellipse((7,7,24,24),outline='#60a793')
d.ellipse((11,11,20,20),outline='#397c6b')
d.line((15,16,21,10),fill='#96edac',width=2)
d.rectangle((10,14,11,15),fill='#96edac')
save('textures/block/ground_radar.png',img)

