"""Import the supplied local aircraft, display and audio resources."""
import argparse
import json
from PIL import Image, ImageDraw
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2] / "local-assets/assets/block_thunder"

def copy_asset(jar, source, destination):
    output = ROOT / destination
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_bytes(jar.read(source))

def aircraft(jar, namespace, source_name, target_name, texture_prefix):
    copy_asset(jar, f"assets/{namespace}/models/bedrock/vehicle/{source_name}.geo.json",
               f"models/jet/{target_name}.json")
    copy_asset(jar, f"assets/{namespace}/textures/{texture_prefix}/{source_name}.png",
               f"textures/jet/{target_name}.png")

def receiver_labels():
    # Match the supplied radar's 15 px advance at 1440p. Keep two texture
    # samples per pixel for fractional GUI scales and moving contacts.
    gui = ROOT / "textures/gui"
    font = Image.open(gui / "aircraft_radar_labels.png").convert("RGBA").getchannel("A")
    symbols = "0123456789.-°x*TWSkmACDHKMPR"
    assert font.size == (len(symbols)*38,112)
    # Extend the original two rows without altering any supplied glyph. The
    # three extra capitals use the same 38 px cap height and outline radius.
    from PIL import ImageFilter
    modes=Image.new("RGBA",(font.width+3*38,112))
    modes.paste(Image.open(gui/"aircraft_radar_labels.png").convert("RGBA"))
    for i,letter in enumerate("EFI"):
        mask=Image.new("L",(38,56))
        pen=ImageDraw.Draw(mask)
        if letter=="I":
            pen.rectangle((17,7,20,44),255)
            for y in (7,41):pen.rectangle((10,y,27,y+3),255)
        else:
            pen.rectangle((8,7,11,44),255)
            pen.rectangle((8,7,29,10),255)
            pen.rectangle((8,24,25,27),255)
            if letter=="E":pen.rectangle((8,41,29,44),255)
        x=font.width+i*38
        modes.paste("white",(x,56,x+38,112),mask)
        modes.paste("white",(x,0,x+38,56),mask.filter(ImageFilter.MaxFilter(5)))
        modes.paste("black",(x,0,x+38,56),mask)
    modes.save(gui/"radar_modes.png")
    # Aircraft rows follow the network Airframe identifiers.
    names=("RFL","AAA","MSL","ADS","F16","J10","J16","J15","S30","F15","RAF","EF2")
    labels = Image.new("L",(96,48*len(names)))
    for row, label in enumerate(names):
        for col, letter in enumerate(label):
            if letter=="J":
                mask=Image.new("L",(22,38))
                pen=ImageDraw.Draw(mask)
                pen.rectangle((6,0,21,3),fill=255)
                pen.rectangle((16,0,19,28),fill=255)
                pen.arc((0,18,19,37),0,180,fill=255,width=4)
                pen.rectangle((0,25,3,28),fill=255)
            elif letter in "FLE":
                # F and L are absent from the source. Match R's vertical
                # stem and the horizontal strokes of T at this resolution.
                mask=Image.new("L",(22,38))
                pen=ImageDraw.Draw(mask)
                pen.rectangle((0,0,3,37),fill=255)
                if letter in "FE":
                    if letter=="E":pen.rectangle((0,34,21,37),fill=255)
                    pen.rectangle((0,0,21,3),fill=255)
                    pen.rectangle((0,17,17,20),fill=255)
                else:
                    pen.rectangle((0,34,21,37),fill=255)
            else:
                x=symbols.index(letter)*38
                tile=font.crop((x,56,x+38,112))
                mask=tile.crop(tile.getbbox())
                mask=mask.resize((mask.width,38), Image.Resampling.LANCZOS)
            labels.paste(mask,(48+(col-1)*30-mask.width//2,row*48+5))
    rgba=Image.new("RGBA",labels.size,"white")
    rgba.putalpha(labels)
    rgba.save(gui/"receiver_labels.png")

def stores(stores_image):
    # Only cut the supplied weapon preview into reusable pieces. Counts are dynamic.
    image = Image.open(stores_image).convert("RGBA")
    if image.size != (991,203):
        raise ValueError("Expected the original 991 x 203 preview")
    atlas = Image.new("RGBA",(512,128))
    for i, x in enumerate((44,182,458)):
        tile = image.crop((x,125,x+67,192))
        if i==1:
            for k in range(67):
                for a,b in ((k,0),(k,66),(0,k),(66,k)):
                    tile.putpixel((a,b), image.getpixel((458+a,125+b)))
        atlas.paste(tile,(i*67,0))
    atlas.paste(image.crop((746,68,792,114)),(212,0))
    atlas.paste(image.crop((806,68,939,114)),(268,0))
    atlas.paste(image.crop((616,79,651,114)),(410,0))
    # Each icon strip includes the background of the original button.
    # Sample the empty margin row by row so the highlight can change in game.
    for index,x in enumerate((169,358,547)):
        icon=image.crop((x,80,x+61,113))
        for y in range(33):
            background=image.getpixel((x-2,y+80))
            for k in range(61):
                pixel=icon.getpixel((k,y))
                if max(abs(a-b) for a,b in zip(pixel,background))<=5:
                    icon.putpixel((k,y),(0,0,0,0))
        atlas.paste(icon,(62*index,78))
    atlas.save(ROOT/"textures/gui/stores.png")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("superbwarfare", type=Path)
    parser.add_argument("dragonrise", type=Path)
    parser.add_argument("fire_control", type=Path)
    parser.add_argument("mianbao", type=Path)
    parser.add_argument("stores_image", type=Path)
    args = parser.parse_args()
    sounds = {}

    def sound(jar, namespace, key, alias=None):
        event = json.loads(jar.read(f"assets/{namespace}/sounds.json"))[key]
        for i, variant in enumerate(event["sounds"]):
            filename = variant if isinstance(variant,str) else variant["name"]
            domain, name = filename.split(":")
            local = (alias or key) + (str(i) if i else "")
            copy_asset(jar, f"assets/{domain}/sounds/{name}.ogg", f"sounds/{local}.ogg")
            event["sounds"][i] = ({"name": f"block_thunder:{local}"} if isinstance(variant,str)
                                  else {**variant, "name": f"block_thunder:{local}"})
        sounds[alias or key] = {"sounds": event["sounds"]}

    with ZipFile(args.fire_control) as control, ZipFile(args.mianbao) as bread:
        for sprite in ("aircraft_radar_labels.png", "rwr_dial.png", "rwr_dial.png.mcmeta",
                       "target_lock/aircraft_radar.png", "target_lock/heading_black.png",
                       "target_lock/ground_radar.png", "target_lock/heading_green.png",
                       "target_lock/cap_green.png", "target_lock/cap_black.png", "target_lock/numerals.png"):
            path = f"textures/gui/{sprite}"
            copy_asset(control, "assets/create_fire_control/" + path, path)
        sound(control, "create_fire_control", "rwr_scan")
        sound(bread, "mianbaos_modernwarfare", "aps_off", "incoming")
    receiver_labels()
    stores(args.stores_image)

    with ZipFile(args.superbwarfare) as superb, ZipFile(args.dragonrise) as dragon:
        for key in ("a_10a_engine", "a_10a_engine_start"):
            sound(superb, "superbwarfare", key)
        for key in ("jet_engine", "jet_engine_start"):
            sound(dragon, "dragonrise_reforge", key)
        aircraft(superb, "superbwarfare", "j_16", "j16", "bedrock/vehicle")
        aircraft(dragon, "dragonrise_reforge", "f16c", "f16c", "entity")
        aircraft(dragon, "dragonrise_reforge", "j10c", "j10c", "entity")
        aircraft(dragon, "dragonrise_reforge", "j15t", "j15t", "entity")

        for kind in ("aim120", "pl_12", "aim9", "pl_10"):
            copy_asset(dragon, f"assets/dragonrise_reforge/models/bedrock/projectile/{kind}.geo.json",
                       f"models/jet/{kind}.json")
            copy_asset(dragon, f"assets/dragonrise_reforge/textures/bedrock/projectile/{kind}.png",
                       f"textures/jet/{kind}.png")

    (ROOT/"sounds.json").write_text(json.dumps(sounds,indent=2)+"\n",encoding="utf-8")

if __name__ == "__main__":
    main()
