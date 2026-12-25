"""Compare the release build against the local user-supplied input archives."""

from zipfile import ZipFile
from pathlib import Path
import argparse
import hashlib
import tomllib
import io
from PIL import Image
import json
import sys
sys.path.insert(0, str(Path(__file__).resolve().parent / "audio"))
from models import gear
from banks import AIRBRAKE, RWR, VWS
from receiver_audio import samples
from ui.aircraft_icons import HEADER_COUNTRIES, HEADER_FLAG_SIZE, header_flag


def verify():
    args = argparse.ArgumentParser(description=__doc__)
    for name in ("build", "superbwarfare", "dragonrise", "fire_control", "mianbao"):
        args.add_argument(name, type=Path)
    paths = args.parse_args()
    base = "assets/block_thunder/"
    with ZipFile(paths.build) as output:
        if output.testzip() is not None:
            raise ValueError("Broken JAR")
        for name in output.namelist():
            assert "airspace" not in name.lower(), "Old path in build: " + name
            if name.endswith((".json", ".toml", ".fsh", ".vsh", ".mcmeta")):
                assert b"airspace" not in output.read(name).lower(), "Old ID in " + name
            if name.endswith(".class") and not name.startswith("net/block_thunder/"):
                raise ValueError("Unexpected class " + name)
            if name.endswith(".json"):
                json.loads(output.read(name))

        root=Path(__file__).resolve().parents[1]
        java=root/"src/main/java"
        classes=set()
        for source in java.rglob("*.java"):
            relative=source.relative_to(java)
            package=".".join(relative.parent.parts)
            assert source.read_text("utf8").startswith("package "+package+";"),relative
            classes.add(relative.with_suffix(".class").as_posix())
        top={p for p in output.namelist() if p.endswith(".class") and "$" not in p}
        assert classes==top,("Check source paths and stale classes",classes^top)
        print("Verified source paths and JAR classes:",len(classes))
        metadata=tomllib.loads(output.read("META-INF/neoforge.mods.toml").decode())
        mod,=metadata["mods"]
        deps=metadata["dependencies"]["block_thunder"]
        sbw=[d for d in deps if d["modId"]=="superbwarfare"]
        assert len(sbw)==1 and sbw[0]["type"]=="required" and sbw[0]["versionRange"]=="[0.8.9,)" and sbw[0]["side"]=="BOTH"
        assert not any("/AlertScreen" in name for name in output.namelist())
        for lang in ("en_us","zh_cn"):
            labels=json.loads(output.read(base+"lang/"+lang+".json"))
            assert not any(key.startswith("block_thunder.alerts.") for key in labels)
            assert labels["block_thunder.audio.propagation_on"]!=labels["block_thunder.audio.propagation_off"]
            assert labels["block_thunder.audio.propagation_hint"]
            assert labels["block_thunder.audio.rwr_default"]!=labels["block_thunder.audio.rwr_aircraft"]
        print("Verified required Superb Warfare >=0.8.9 on both sides and global RWR toggle")
        def compare(path, namespace, pairs):
            with ZipFile(path) as source:
                for original, built in pairs:
                    content = source.read("assets/" + namespace + "/" + original)
                    if content != output.read(base + built):
                        raise ValueError("Mismatch: " + built)
                    print(hashlib.sha256(content).hexdigest()[:16], built)

        ui = [
            "rwr_dial.png",
            "rwr_dial.png.mcmeta",
            "aircraft_radar_labels.png",
            "target_lock/aircraft_radar.png",
            "target_lock/heading_black.png",
            "target_lock/numerals.png",
            "target_lock/cap_black.png",
            "target_lock/ground_radar.png",
            "target_lock/heading_green.png",
            "target_lock/cap_green.png",
        ]
        compare(
            paths.fire_control,
            "create_fire_control",
            [("textures/gui/" + name,) * 2 for name in ui]
            + [("sounds/rwr_scan.ogg",) * 2],
        )
        compare(
            paths.mianbao,
            "mianbaos_modernwarfare",
            [("sounds/apsguan_bi_.ogg", "sounds/incoming.ogg")],
        )
        compare(
            paths.superbwarfare,
            "superbwarfare",
            [
                ("models/bedrock/vehicle/j_16.geo.json", "models/jet/j16.json"),
                ("textures/bedrock/vehicle/j_16.png", "textures/jet/j16.png"),
                *[
                    (f"sounds/vehicle/a_10a/{n}.ogg", f"sounds/{n}.ogg")
                    for n in ("a_10a_engine", "a_10a_engine_start")
                ],
            ],
        )
        flags, silhouettes = {}, set()
        for frame,country in dict(j10c="cn",j16="cn",j15t="cn",f15ex="us",f16c="us",
                                  su30sm2="ru",rafale="fr",typhoon="de").items():
            icon=output.read(f"assets/superbwarfare/textures/vehicle_icon/container/{frame}.png")
            assert output.read(base+"textures/item/"+frame+".png")==icon,frame
            sprite=Image.open(io.BytesIO(icon))
            assert sprite.size==(128,128) and sprite.mode=="RGBA"
            flag=sprite.crop((2,1,46,31))
            assert flag.getpixel((16,14))[3]==255 and sprite.getpixel((110,14))[3]==0
            assert flags.setdefault(country,flag.tobytes())==flag.tobytes()
            alpha=sprite.getchannel("A").crop((0,32,128,128))
            l,t,r,d=alpha.getbbox()
            assert r-l>=110 and d-t>=55,frame
            silhouettes.add(alpha.point(lambda a:255 if a>128 else 0).tobytes())
        assert len(set(flags.values()))==5 and len(silhouettes)==8
        assert Image.open(io.BytesIO(output.read(base+"textures/gui/catalog.png"))).size==(162,18)
        catalog_flags=Image.open(io.BytesIO(output.read(base+"textures/gui/catalog_flags.png")))
        w,h=HEADER_FLAG_SIZE
        assert catalog_flags.mode=="RGBA" and catalog_flags.size==(w*len(HEADER_COUNTRIES),h)
        for i,country in enumerate(HEADER_COUNTRIES):
            assert catalog_flags.crop((w*i,0,w*(i+1),h)).tobytes()==header_flag(country).tobytes(),country
        for lang in ("en_us","zh_cn"):
            locale=json.loads(output.read(base+"lang/"+lang+".json"))
            assert not any(k.endswith(".ir_link") for k in locale)
            for country in flags:assert locale["catalog.block_thunder."+country]
        print("Verified eight different aircraft sprites, five flags, container icons and catalog")
        for suffix in ("","_inside"):
            def skin45(name):
                return Image.open(io.BytesIO(output.read(base+"textures/jet/"+name+suffix+".png")))
            eagle=skin45("f15ex")
            for box in ((528,0,666,72),(634,194,740,216)):
                assert not any(r==g==b==255 and a for _,(r,g,b,a) in eagle.crop(box).getcolors(16384))
            carrier=skin45("j15t_paint")
            assert carrier.crop((38,116,56,126)).getextrema()[0][0]<100
            assert carrier.crop((88,160,106,170)).getextrema()[0][0]>100
        print("Verified Eagle glazing and carrier gun ports on both skins")
        metadata = output.read("META-INF/neoforge.mods.toml").decode()
        assert 'displayName="Block Thunder"' in metadata and 'modId="block_thunder"' in metadata
        version = metadata.split('version="',1)[1].split('"',1)[0]
        assert paths.build.name == f"Block Thunder-{version}.jar"
        assert metadata.count("[[dependencies.block_thunder]]") == 3
        manifest = output.read("META-INF/MANIFEST.MF").decode().splitlines()
        assert "Implementation-Title: Block Thunder" in manifest
        assert f"Implementation-Version: {version}" in manifest
        assert json.loads(output.read(base+"lang/en_us.json"))["itemGroup.block_thunder"] == "Block Thunder"
        print(f"Verified Block Thunder {version} metadata, English name and block_thunder ID")
        assert json.loads(output.read(base+"lang/zh_cn.json"))["itemGroup.block_thunder"] == "方块雷霆"
        dragon = [
            (f"sounds/jetengine/{n}.ogg", f"sounds/{n}.ogg")
            for n in ("jet_engine", "jet_engine_start")
        ]
        for n in ("f16c", "j10c", "j15t", "aim9", "aim120", "pl_10", "pl_12"):
            vehicle = n in ("f16c", "j10c", "j15t")
            group = "vehicle" if vehicle else "projectile"
            directory = "entity" if vehicle else "bedrock/projectile"
            dragon += [
                (f"models/bedrock/{group}/{n}.geo.json", f"models/jet/{n}.json"),
                (f"textures/{directory}/{n}.png", f"textures/jet/{n}.png"),
            ]
        compare(paths.dragonrise, "dragonrise_reforge", dragon)
        with ZipFile(paths.dragonrise) as source:
            for jet in ("j16","j10c","f16c","j15t"):
                assert base+"animations/"+jet+".json" not in output.namelist()
                assert json.loads(output.read(base+"gear_clips/"+jet+".json"))==gear.clips(source,jet)
            assert json.loads(output.read(base+"gear_clips/f15ex.json"))==gear.clips(source,"f15e")
        print("Verified ten landing gear clips from Dragonrise")
        mixins = json.loads(output.read("block_thunder.mixins.json"))
        for name in mixins["client"]+mixins["mixins"]:
            assert output.read((mixins["package"]+"."+name).replace(".","/")+".class")
        assert json.loads(output.read(base+"lang/zh_cn.json"))["hud.block_thunder.replay_pilot"]=="飞行员昏迷"
        assert {name.split(".")[-1] for name in mixins["client"]} == {"CreativeInventory","CockpitCamera","PilotKeyboard","PilotKeys","PilotMouse","PilotDispatcher","PilotLodRequests","YsmCockpit","FlightSoundGain","FlightSoundRefresh","FlightMusicGain"}
        assert all(f"net/block_thunder/client/{name}.class" in output.namelist() for name in ("render/CockpitBody","hud/RadarMotion","render/DorsalBrake","hud/ReceiverContacts","replay/MissileCamera"))
        for key in ["radar_missiles","surface_missiles","air_launched_missiles"]:
            values=json.loads(output.read(f"data/block_thunder/tags/entity_type/{key}.json"))["values"]
            assert values and all(v.startswith("#block_thunder:") if isinstance(v,str) else not v["required"] for v in values)
        for locale in ("zh_cn","en_us"):
            strings=json.loads(output.read(base+"lang/"+locale+".json"))
            assert strings["key.block_thunder.toggle_gui"]
            assert "1500" in strings["block_thunder.configuration.chunkPauseSpeedKmh.tooltip"]
            assert all(strings[k] for k in ("key.block_thunder.maneuver","key.block_thunder.configure","loadout.block_thunder.tank","hud.block_thunder.parked"))
            for frame in ("j15t","rafale","typhoon"):
                assert strings["entity.block_thunder."+frame] and strings["item.block_thunder."+frame]
            assert strings["key.block_thunder.missile_view"] and strings["hud.block_thunder.intercepted"]
            assert strings["key.block_thunder.training"] and strings["hud.block_thunder.training"]
            assert all(strings["training.block_thunder."+key] for key in (
                "title","frame","pattern","range","away","approach","weave","circle","note","expiry",
                "spawn","clear","ready","denied","removed","empty","failed","wait","full","unavailable"))
        assert "net/block_thunder/aircraft/TrainingPilot.class" in output.namelist()
        assert "net/block_thunder/client/screen/TrainingScreen.class" in output.namelist()
        assert "net/block_thunder/network/FlightNetwork$Training.class" in output.namelist()
        assert not any("flightcheck" in name.lower() for name in output.namelist())
        print("Verified AI pilot, training screen, payload, translations and exclusion of test harness")
        zh=json.loads(output.read(base+"lang/zh_cn.json"))
        assert [zh["block_thunder.voice.vws_"+key] for key in ("ahead","right","behind","left")] == [
            "十二点方向","三点方向","六点方向","九点方向"]
        print("Verified missile camera, controls, optional tags, four clock directions and interception feedback")
        assert {name.split(".")[-1] for name in mixins["mixins"]} == {"SuperbProjectile","LegacySuperbProjectile","AirframeCollision","FlightTick","FlightPosition","FlightTerrain","PilotTick","PilotTracking","PilotChunks"}
        assert "block_thunder.mixins.json" in output.read("META-INF/neoforge.mods.toml").decode()
        assert output.read(base+"textures/jet/j10c_serial.png")
        tank=Image.open(io.BytesIO(output.read(base+"textures/gui/drop_tank.png")))
        assert tank.size==(67,67) and tank.getpixel((33,33))[3]==255 and tank.getpixel((0,0))[3]==0
        su=json.loads(output.read(base+"models/jet/su30sm2.json"))["minecraft:geometry"][0]
        parts={b["name"]:b for b in su["bones"]}
        door=parts["qjljcg"]["poly_mesh"]
        well=parts["noseWell"]["poly_mesh"]
        assert not parts["qjljcg"].get("cubes") and not parts["group10"].get("cubes")
        # The belly must be empty at the strut and both wheel centres. Test the
        # projected triangles, not just the extent of the replacement door.
        def covers(mesh,x,z):
            for poly in mesh["polys"]:
                p=[mesh["positions"][i] for i,_,_ in poly]
                if min(y for _,y,_ in p)>33:continue
                for i in range(2,len(p)):
                    tri=[p[0],p[i-1],p[i]]
                    sides=[(x2-x1)*(z-z1)-(z2-z1)*(x-x1)
                           for (x1,_,z1),(x2,_,z2) in zip(tri,tri[1:]+tri[:1])]
                    if max(map(abs,sides))>1e-6 and (min(sides)>=0 or max(sides)<=0):return True
            return False
        for x in (-4,-.2,.2,4):
            for z in (-88,-82,-78,-73,-67,-57,-52):
                assert not covers(parts["body"]["poly_mesh"],x,z) and covers(door,x,z),(x,z)
        assert len(well["polys"])==32 and max(y for x,y,z in well["positions"])>=40.5
        print("Verified Su-30SM2 wheel well, open slot and moving door skin")
        roots=parts["CanardRoots"]["poly_mesh"]["positions"]
        for sign,key in ((1,"CanardL"),(-1,"CanardR")):
            wing=parts[key]
            assert wing["pivot"]==[sign*30.5,36.16,-35]
            pts=wing["poly_mesh"]["positions"]
            # The fixed chine must cover the full root chord, with only
            # a narrow overlap at the hinge. Check both handed meshes.
            edge=[z for x,y,z in roots if x==sign*30.5]
            assert min(edge)<=min(z for x,y,z in pts)
            assert max(edge)>=max(z for x,y,z in pts if abs(x)<31)
            assert 0 < 30.5-min(sign*x for x,y,z in pts) < .2
        for suffix in ("","_inside"):
            atlas=Image.open(io.BytesIO(output.read(base+"textures/jet/su30sm2"+suffix+".png")))
            for key in ("CanardL","CanardR","CanardRoots"):
                for u,v in parts[key]["poly_mesh"]["uvs"]:
                    assert atlas.getpixel((int(1024*u),int(1024*(1-v))))[3]==255
            for key,outer in (("VFL","west"),("VFL2","east")):
                tip,strip=parts[key]["cubes"][:2]
                def light_pixels(cube,side):
                    face=cube["uv"][side]
                    x,y=face["uv"]
                    w,h=face["uv_size"]
                    return atlas.crop((x,y,x+w,y+h)).getchannel("R").histogram()
                tip_colors=light_pixels(tip,outer)
                assert sum(tip_colors[:110])>100 and sum(tip_colors[155:])>100
                for side in ("east","west"):
                    x,y=strip["uv"][side]["uv"]
                    w,h=strip["uv"][side]["uv_size"]
                    panel=atlas.crop((x,y+h//2,x+w,y+h))
                    red=panel.getchannel("R")
                    if side==outer:
                        assert red.getextrema()[1]<120
                    else:
                        # The supplied paint has a longer white strip on the inboard face.
                        assert sum(red.histogram()[155:])>100
            assert sum(light_pixels(parts["VFL"]["cubes"][1],"east")[155:])>100
        print("Verified both Su-30SM2 roots, overlap, fin panels and cabin/exterior UV coverage")
        assert output.read("assets/superbwarfare/textures/vehicle_icon/container/su30sm2.png")
        assert output.read(base+"textures/item/su30sm2.png")
        assert output.read(base+"textures/jet/su30sm2.png")!=output.read(base+"textures/jet/j16.png")
        # Stagger both pairs consistently. Mesh X is reflected at bake time.
        rails=[c["pivot"] for c in parts["doubleBelly"]["cubes"] if c["size"]==[2.24,1.74,34]]
        assert len(rails)==4
        for z in (4.816,66.112):
            for side in (-1,1):
                assert any(x==side*5.28 and abs(p-z+side*3.456)<1e-5 for x,y,p in rails)
        def geometry(name):
            return json.loads(output.read(base+"models/jet/"+name+".json"))["minecraft:geometry"][0]["bones"]
        points=geometry("r77_1")[0]["poly_mesh"]["positions"]
        for front,span in ((True,3.31),(False,4.51)):
            for sx,sy in ((-1,-1),(-1,1),(1,-1),(1,1)):
                q=[(sx*x,sy*y,z) for x,y,z in points if (z < -5)==front and x*sx>0 and y*sy>0 and x*x+y*y>5]
                assert q and abs(max((x+y)/2**.5 for x,y,z in q)-span)<.001
                assert abs(max(x-y for x,y,z in q)+min(x-y for x,y,z in q))<.001
                if not front:assert max(z for x,y,z in q)-min(z for x,y,z in q)<1.101
        original_fork=None
        for frame,group,slot in (("su30sm2","Cockpit",8),("j16_paint","Cockpit",8),("j15t_paint","mainbody",33)):
            cockpit={b["name"]:b for b in geometry(frame)}
            assert not cockpit[group]["cubes"][slot]["uv"],frame
            fork=cockpit["CombinerFork"]["cubes"]
            assert len(fork)==1 and fork[0]["size"]==[3.62,.22,.24]
            assert fork[0]["origin"][1]==(45.01 if frame=="j15t_paint" else 52.26)
            if group=="Cockpit":
                assert cockpit[group]["cubes"][22]["size"][1]==2.16
                assert cockpit[group]["cubes"][23]["pivot"][1]==49.89526
            shape=[(c["size"],[round(a-b,3) for a,b in zip(c["origin"],fork[0]["origin"])]) for c in fork]
            if original_fork is None:original_fork=shape
            assert shape==original_fork,frame
        print("Verified matching Su-30SM2, J-16 and J-15T instrument feet with no protruding posts")
        wings={b["name"]:b for b in geometry("j15t_paint")}
        for key,i,side in (("LeftWing",3,1),("RightWing",2,-1)):
            face=wings[key]["cubes"][i]
            assert abs(face["size"][2]-77.1*59/216)<1e-5 and abs(face["pivot"][0]*side-63.09528)<.001
            du,dv=face["uv"]["up"]["uv_size"]
            assert du*dv<0 and face["rotation"][1]*side==-115.5
        for suffix in ("","_inside"):
            paint=Image.open(io.BytesIO(output.read(base+"textures/jet/j10c_paint"+suffix+".png"))).convert("RGB")
            counts={color:n for n,color in paint.getcolors(paint.width*paint.height)}
            for rgb in [(116,125,128),(140,147,148),(75,76,76),(151,160,161)]:assert counts.get(rgb,0)>750, rgb
        print("Verified staggered Su rails, R77 grids and fins, both J15 badges and J10 palette")
        assert len(geometry("su30sm2"))==len(parts)
        for suffix in ("","_inside"):
            panel=Image.open(io.BytesIO(output.read(base+"textures/jet/j16_paint"+suffix+".png")))
            for frame in ("j16_paint","su30sm2"):
                cabin=Image.open(io.BytesIO(output.read(base+"textures/jet/"+frame+suffix+".png")))
                scale=cabin.width//1024
                if frame=="su30sm2":
                    for box in [(239,17,248,19),(211,60,212,62),(271,60,274,61),(71,55,81,58),(161,27,171,30)]:
                        assert cabin.crop(box).getextrema()[2][1]<=105,(frame,suffix,box)
                swatches=cabin.crop((0,0,260*scale,205*scale)).getcolors(260*205*scale**2)
                assert all(rgba!=(170,214,228,255) for _,rgba in swatches), (frame,suffix)
                assert cabin.crop((46*scale,8*scale,63*scale,12*scale)).getcolors()==[(68*scale**2,(52,54,52,255))]
                for x,y,w in [(598,524,1),(591,591,4),(592,5,4),(592,526,1)]:
                    assert cabin.crop((x*scale,y*scale,(x+w)*scale,(y+1)*scale)).getcolors()==[(w*scale*scale,(52,54,52,255))]
            for x,y in [(206,8),(256,16),(258,116),(306,106)]:
                assert max(panel.getpixel((x,y))[:3])<160
        print("Verified J16 and Su30SM2 coamings, window paint and Su30SM2 sill on both atlases")
        for suffix,min_alpha,max_alpha in [("",96,188),("_inside",48,92)]:
            pane=Image.open(io.BytesIO(output.read(base+"textures/jet/canopy"+suffix+".png")))
            assert pane.mode=="RGBA" and pane.size==(256,128)
            low,high=pane.getchannel("A").getextrema()
            assert min_alpha<=low<high<=max_alpha
        for frame in ("rafale","typhoon"):
            bones=geometry(frame)
            parts={b["name"]:b for b in bones}
            assert len(parts)==len(bones) and all("parent" not in b or b["parent"] in parts for b in bones)
            assert {"tankL","tankC","tankR","railL","railR","petalL","petalR","discL0","discL1","discR0","discR1","wingLR","wingRR"}<=parts.keys()
            clips=json.loads(output.read(base+"gear_clips/"+frame+".json"))
            assert clips["up"]["bones"].keys()==clips["down"]["bones"].keys()<=parts.keys()
            assert output.read(base+"textures/item/"+frame+".png")
            assert output.read(base+"models/item/"+frame+".json")
            glass=parts["glazing"]["poly_mesh"]
            assert len(glass["polys"])==(56 if frame=="typhoon" else 18)
            skin=Image.open(io.BytesIO(output.read(base+"textures/jet/"+frame+".png")))
            assert all(0<skin.getpixel((round(u),round(2048-v)))[3]<255 for u,v in glass["uvs"])
            if frame=="typhoon":
                joint_names={"noseLeg","noseDoorL","noseDoorR","mainLegL","mainLegR","mainDoorL","mainDoorR","mainCoverL","mainCoverR","stayUpperL","stayUpperR","stayLowerL","stayLowerR"}
                assert joint_names==clips["up"]["bones"].keys()
                from checks.check_gear import check_typhoon_gear
                check_typhoon_gear(parts,clips)
                assert {"bone","bone13"}.isdisjoint(parts)
                assert len(parts["Cockpitinterior"]["cubes"])>=40
                assert parts["Cockpitinterior"]["cubes"][4]["size"]==[3.63703,5.47057,10.27986]
                assert not any(c["origin"][2]<-80 for c in parts["headrest"]["cubes"])
                print("Verified Typhoon console and removal of both stock HUD rails")
                assert {"bellyL","bellyR"}.isdisjoint(parts)
                assert {"tipRailL","tipRailR"}<=parts.keys()
                for side,adapter in (("L","leftTwin"),("R","rightTwin")):
                    assert parts["legShield"+side]["parent"]=="mainLeg"+side
                    assert "poly_mesh" in parts[adapter] and len(parts[adapter]["cubes"])==4
                    for name in ["mainCover","mainDoor","noseDoor"]:
                        key=name+side
                        assert "poly_mesh" in parts[key]
                        opened=clips["up"]["bones"][key]["rotation"]
                        assert opened["0"]!=opened["1"] and not any(opened["1"])
                        assert opened["0"]==clips["down"]["bones"][key]["rotation"]["1"]
                for axis in ("nose","mainL","mainR"):
                    tyre=parts[axis.replace("main","mainTyre").replace("nose","noseTyre")]
                    assert tyre["parent"]==axis.replace("main","mainLeg").replace("nose","noseLeg")
                    assert len(tyre["poly_mesh"]["polys"])>=100
                assert {"skinL","skinR","inFlapL","inFlapR","elevonL","elevonR","finRudder","leftTwin","rightTwin","glazing"}<=parts.keys()
                assert all(min(c["size"])>=0 for b in bones for c in b.get("cubes",[]))
                for side,sign in (("L",1),("R",-1)):
                    mesh=parts["code"+side]["poly_mesh"]
                    assert len(mesh["polys"])==1 and len(mesh["positions"])==4
                    pairs=sorted(zip(mesh["positions"],mesh["uvs"]),key=lambda p:p[0][2])
                    assert (pairs[-1][1][0]-pairs[0][1][0])*sign>100
            else:
                with ZipFile(paths.dragonrise) as dr:
                    assert clips==gear.clips(dr,"refale")
                assert {"agbomb","hanger","aa"}.isdisjoint(parts)
                assert len(parts["bone7"]["cubes"])==15
                projector=parts["hudProjector"]
                assert projector["parent"]=="hud" and projector["poly_mesh"]["polys"] and len(projector["cubes"])==3
                for side,sign in (("L",-1),("R",1)):
                    bracket=parts["hudBracket"+side]
                    assert bracket["parent"]=="hudProjector" and len(bracket["cubes"])==5
                    assert bracket["poly_mesh"]["polys"] and all(sign*x>2 for x,y,z in bracket["poly_mesh"]["positions"])
        assert output.read("net/block_thunder/client/render/HudCombiner.class")
        assert output.read("net/block_thunder/client/render/HudCombiner$Builder.class")
        plate=Image.open(io.BytesIO(output.read(base+"textures/jet/hud_frame.png")))
        assert plate.size==(128,16) and len(plate.getcolors())==8
        assert next(b for b in geometry("j10c_paint") if b["name"]=="hud")["cubes"][0]["size"][1]==5.98
        assert len(next(b for b in geometry("f15ex") if b["name"]=="eagleHUD")["cubes"])==1
        lens=Image.open(io.BytesIO(output.read(base+"textures/jet/hud_combiner.png")))
        assert lens.mode=="RGBA" and lens.size==(256,256)
        face=lens.crop((0,0,256,224))
        assert all(b>r>g and 48<=alpha<=98 for _,(r,g,b,alpha) in face.getcolors(256*224))
        assert lens.getpixel((128,232))[3]>face.getextrema()[3][1]
        assert lens.getpixel((128,247))[2]<lens.getpixel((128,232))[2]
        print("Verified combiner tint, bevel, side wall, Rafale projector and brackets")
        print("Verified both delta rigs, canopy alpha, gear tracks, twin pylons and two-sided serials")
        for name in ("rafale","typhoon","aim120c5","iris_t","aim120b","aim9m","magic2","mica_em","mica_ir","r77_1","r74m2","r74m","aim120d","aim9x","pl12a","pl8b","pl10","j16_paint","j10c_paint","j15t_paint","su30sm2","f15ex"):
            contents=json.loads(output.read(base+"models/jet/"+name+".json"))["minecraft:geometry"][0]
            assert contents["description"]["identifier"]=="geometry."+name
            assert output.read(base+"textures/jet/"+name+".png")
            for bone in contents["bones"]:
                if "poly_mesh" not in bone:continue
                m=bone["poly_mesh"]
                for poly in m["polys"]:
                    for p,n,t in poly:
                        assert p<len(m["positions"]) and n<len(m["normals"]) and t<len(m["uvs"])
                        limit=2048 if name in ("rafale","typhoon") else 1
                        assert all(0<=s<=limit for s in m["uvs"][t]), (name,bone["name"],m["uvs"][t])
        eagle_bones={b["name"] for b in contents["bones"]}
        assert {"baoxingfuel","rackR","rackL","lowerR","lowerL","tankL","tankR","tankC"}<=eagle_bones
        assert eagle_bones.isdisjoint({"cftRailL","cftRailR"}), "exposed inlet rails"
        wall=next(b for b in contents["bones"] if b["name"]=="inletSkin")
        fairing=next(b for b in contents["bones"] if b["name"]=="inletFairing")
        assert fairing["parent"]=="inlet"
        prof={tuple(p) for p in fairing["poly_mesh"]["positions"]}
        assert all((-x,y,z) in prof for x,y,z in prof)
        assert min(z for x,y,z in prof)<-40 and max(z for x,y,z in prof)>-3
        assert min(y for x,y,z in prof)<35 and max(y for x,y,z in prof)>38
        assert wall["parent"]=="inlet"
        skin=wall["poly_mesh"]
        pts=skin["positions"]
        assert len(pts)==224 and len(skin["polys"])==360
        for a,b in zip(pts[:112],pts[112:]):
            assert a[0]==-b[0] and a[1:]==b[1:]
        # Each strip must bridge the missing side panel above the conformal stations.
        for side in (-1,1):
            for z in (0,18,48,60,79,91):
                covered=False
                for tri in skin["polys"]:
                    p=[pts[i] for i,_,_ in tri]
                    if any(x*side<=0 for x,y,w in p):continue
                    cross=[(y1-y0)*(z-z0)-(z1-z0)*(25.5-y0)
                           for (_,y0,z0),(_,y1,z1) in zip(p,p[1:]+p[:1])]
                    if min(cross)>=0 or max(cross)<=0:covered=True
                assert covered,(side,z)
        for suffix in ("","_inside"):
            tex=Image.open(io.BytesIO(output.read(base+"textures/jet/f15ex"+suffix+".png"))).convert("RGBA")
            lid=tex.crop((1420,32,1620,482))
            assert lid.getextrema()[3]==(255,255) and len(lid.getcolors(90000))>100,"Eagle lid paint"
            for left,top in ((16+128,1168+57),(16+128,1330+57),(1230,868),(1376,868)):
                size=41 if left<1000 else 124
                crest=tex.crop((left,top,left+size,top+size))
                assert sum(n for n,(r,g,b,a) in crest.getcolors(size*size) if a>130 and b>r+42)>40, (left,top)
            for u,v in skin["uvs"]:
                assert tex.getpixel((int(u*2048),int((1-v)*2048)))[3]==255
            nose=Image.open(io.BytesIO(output.read(base+"textures/jet/j15t_paint"+suffix+".png"))).convert("RGB")
            original=Image.open(io.BytesIO(output.read(base+"textures/jet/j15t"+suffix+".png"))).convert("RGB")
            # Compare all ribbon texels across both rails, cheeks and canard roots.
            for u,v,w,h in [(397,212,55,6),(397,224,55,6),(578,0,60,6),
                            (416,363,44,7),(134,37,44,11),(361,354,55,8),(365,232,55,8)]:
                start,top,sx,sy={354:(1416,1732,10,12),232:(1416,1858,10,12)}.get(v,(2*u,2*v,2,2))
                found=0
                for x in range(w):
                    for y in range(h):
                        rgb=original.getpixel((u+x,v+y))
                        if max(rgb)-min(rgb)<=55:continue
                        rgb=(234,172,3) if rgb[1]>160 else (144,14,14)
                        tx,ty=start+x*sx,top+y*sy
                        assert nose.crop((tx,ty,tx+sx,ty+sy)).getcolors()==[(sx*sy,rgb)],(u+x,v+y)
                        found+=1
                assert found>0
            for i,side,y,w,h in [(40,"north",866,275,48),(42,"north",929,275,48),
                                  (57,"up",700,235,55),(59,"up",765,235,55)]:
                assert wings["mainbody"]["cubes"][i]["uv"][side]==dict(uv=[708,y],uv_size=[w,h])
            # Read the panels in view space. Both numbers face the observer.
            panels=[]
            for y,x in [(1732,550-244),(1858,244)]:
                face=nose.crop((1416,y,1966,y+96)).transpose(Image.Transpose.FLIP_LEFT_RIGHT)
                serial=face.crop((x-46,11,x+46,67))
                assert sum(n for n,rgb in serial.getcolors(9000) if max(rgb)<110)>1100
                panels.append(serial.convert("L").point(lambda v:255 if v<90 else 0))
            # The ink must be upright on both sides even where panel shading differs.
            assert sum(a!=b for a,b in zip(panels[0].tobytes(),panels[1].tobytes()))<60
            for y,x in [(1400,313),(1530,157)]:
                face=nose.crop((1416,y,1886,y+110)).transpose(Image.Transpose.FLIP_TOP_BOTTOM)
                flag=face.crop((x-34,3,x+34,53))
                assert sum(n for n,(r,g,b) in flag.getcolors(6000) if r-b>75)>1500
                assert sum(n for n,(r,g,b) in flag.getcolors(6000) if b-r>50)>420
                assert sum(n for n,(r,g,b) in flag.crop((0,0,20,22)).getcolors(500) if r>185 and g>100 and b<70)>18
        print("Verified inlet walls, original J15T ribbon registration, both naval flags and numbers")
        assert output.read(base+"gear_clips/f15ex.json")
        assert output.read("assets/superbwarfare/textures/vehicle_icon/container/f15ex.png")
        assert len(VWS)==41
        print("Verified Eagle CFTs, rails, fifteen store meshes, three liveries and 41 voice keys")
        for frame in ("f16c", "j10c", "j15t", "j16","su30sm2","f15ex","typhoon","rafale","j10c_paint","j15t_paint","j16_paint"):
            size=(2048,2048) if frame in ("f15ex","rafale","typhoon") or frame.endswith("_paint") else (1024,1024)
            assert Image.open(io.BytesIO(output.read(base+f"textures/jet/{frame}.png"))).size==size
            path = base + f"textures/jet/{frame}_inside.png"
            data = output.read(path)
            assert data == (Path(__file__).resolve().parents[1] / "local-assets" / path).read_bytes()
            assert tuple(int.from_bytes(data[k:k+4], "big") for k in (16,20)) == size
        for name, size in (
            ("rails", (335, 67)),
            ("flight_text", (1024, 784)),
            ("flight_prompts", (1024, 128)),
            ("loadout_text", (1024, 256)),
            ("receiver_labels", (96, 576)), ("radar_modes",(1178,112)), ("euro_text",(1024,320)), ("euro_rails",(448,128)),
            ("stores", (512, 128)),
        ):
            path = base + "textures/gui/" + name + ".png"
            data = output.read(path)
            if (
                data
                != (
                    Path(__file__).resolve().parents[1] / "local-assets" / path
                ).read_bytes()
            ):
                raise ValueError("GUI mismatch " + path)
            if tuple(int.from_bytes(data[k : k + 4], "big") for k in (16, 20)) != size:
                raise ValueError("Wrong GUI atlas size " + path)
        prompts=Image.open(io.BytesIO(output.read(base+"textures/gui/flight_prompts.png"))).getchannel("A")
        assert prompts.crop((0,0,384,64)).getbbox()
        for i in range(39):
            x,y=480+i%17*32,i//17*40
            assert prompts.crop((x,y,x+32,y+40)).getbbox(),i
        modes=Image.open(io.BytesIO(output.read(base+"textures/gui/radar_modes.png"))).convert("RGBA")
        original=Image.open(io.BytesIO(output.read(base+"textures/gui/aircraft_radar_labels.png"))).convert("RGBA")
        assert modes.crop((0,0,original.width,112)).tobytes()==original.tobytes()
        for y in [0,56]:
            for i in range(28,31):assert modes.crop((i*38,y,i*38+38,y+56)).getchannel("A").getbbox()
        atlas=Image.open(io.BytesIO(output.read(base+"textures/gui/receiver_labels.png"))).getchannel("A")
        glyphs=[atlas.crop((0,y,96,y+48)) for y in range(0,576,48)]
        assert len({tile.tobytes() for tile in glyphs})==12
        assert all(tile.getbbox()[1:4:2]==(5,43) for tile in glyphs)
        # F and S must have the same weight and spacing on both kinds of row.
        assert glyphs[0].crop((33,0,63,48)).tobytes()==glyphs[4].crop((3,0,33,48)).tobytes()
        assert glyphs[2].crop((33,0,63,48)).tobytes()==glyphs[8].crop((3,0,33,48)).tobytes()
        print("Verified twelve distinct regular RWR labels, 19 px cap height")
        for resource in ("airframe.json","airframe.vsh","vision.json","vision.fsh","atmosphere.vsh","instrument.json","instrument.vsh","instrument.fsh"):
            assert output.read(base+"shaders/core/"+resource)
        assert base+"textures/gui/g_vision.png" not in output.namelist()
        # Left HUD text uses white ink and alpha coverage. The dark outline belongs
        # to other elements (the central notices, optical markings and overload).
        atlas = Image.open(io.BytesIO(output.read(base+"textures/gui/flight_text.png"))).convert("RGBA")
        labels=[atlas.crop((u,464,u+112,496)).getchannel("A") for u in range(440,1020,116)]
        assert len({g.tobytes() for g in labels})==5 and all(g.getbbox() for g in labels)
        for box in ((0,588,253,618), (0,64,1024,224), (420,588,710,628), (0,230,168,452),
                    *((i%4*256,640+i//4*40,i%4*256+224,680+i//4*40) for i in range(7)),
                    (464,262,820,292), (192,374,930,456), (0,464,436,494)):
            colors = atlas.crop(box).getcolors(maxcolors=1024*640)
            ink = [rgba[:3] for _, rgba in colors if rgba[3] > 0]
            assert ink and all(rgb==(255,255,255) for rgb in ink), ("Outlined HUD text",box)
        if "loadout.block_thunder.centre" in zh:
            mode=Image.open(io.BytesIO(output.read(base+"textures/gui/loadout_text.png"))).convert("RGBA")
            def bounds(tile):
                return tile.getchannel("A").point(lambda p:255 if p>=64 else 0).getbbox()
            brake=bounds(atlas.crop((768,640,992,680)))
            for y in (0,42):
                tile=mode.crop((0,y,540,y+40))
                ink=bounds(tile)
                assert ink[:2]==brake[:2] and ink[3]==brake[3] and 365<=ink[2]-ink[0]<=385, ("Mode label",ink,brake)
                assert all(p[:3]==(255,255,255) for _,p in tile.getcolors(540*40) if p[3])
            print("Both manoeuvre messages match airbrake alignment and height")
        stall=atlas.crop((0,720,512,782))
        assert stall.getbbox() and stall.getbbox()[2]-stall.getbbox()[0]>450
        assert json.loads(output.read(base+"lang/zh_cn.json"))["hud.block_thunder.replay_destroyed"]=="飞机爆炸"
        # Signed G tiles must have a legible minus, digit and unit. The minus
        # and unit should be identical in shape on both sides of the transition.
        for x, width in ((290,156),(452,82),(542,70)):
            tile=atlas.crop((x,306,x+width,368))
            assert tile.getbbox() and tile.getbbox()[2]-tile.getbbox()[0]>width*.78, ("Missing G warning",x)
        signed = []
        for u in (850,916):
            tile=atlas.crop((u,234,u+60,296))
            strokes={(x,y) for y in range(62) for x in range(60)
                     if (p:=tile.getpixel((x,y)))[0]>150 and p[3]>150}
            assert all(sum(left<=x<right for x,y in strokes)>=minimum
                       for left,right,minimum in ((1,14,10),(15,35,65),(36,58,80)))
            assert all(14<=y<49 for x,y in strokes)
            signed.append(strokes)
        assert sum(16<=x<35 for x,y in signed[0]^signed[1])>60
        assert sum(x<15 or x>=36 for x,y in signed[0]^signed[1])<20
        shade=atlas.crop((350,550,382,582))
        edge=atlas.crop((384,550,416,582))
        assert 90<shade.getpixel((16,16))[3]<185 and edge.getpixel((16,16))[3]==0
        assert all(edge.getpixel(p)[3]>160 for p in ((10,10),(21,10),(21,21),(10,21)))
        assert shade.getpixel((0,0))[3]==edge.getpixel((0,0))[3]==0
        severe = atlas.crop((550,0,722,62))
        for i in range(4):
            tile=severe.crop((10+i*38,6,48+i*38,58))
            assert sum(n for n,(r,g,b,a) in tile.getcolors(2000) if min(r,g,b)>245 and a>205)>120, i
        for x,y,advance,count in ((744,0,38,5),(846,514,22,2)):
            for i in range(count):
                tile=atlas.crop((x+i*advance,y,x+(i+1)*advance,y+(62 if y==0 else 32)))
                assert sum(n for n,(r,g,b,a) in tile.getcolors(2500) if min(r,g,b)>245 and a>205)>advance*2, (x,i)
        print("Left HUD and message masks contain white ink only. Severe, intercept and rocket glyphs present.")
        sounds = json.loads(output.read(base + "sounds.json"))
        soundtrack = "assets/block_thunder_soundtrack/"
        entries = json.loads(output.read(soundtrack + "sounds.json"))["flight"]["sounds"]
        assert [s["name"] for s in entries] == [f"block_thunder_soundtrack:track_{n:02}" for n in range(1,11)]
        for song in entries:
            path = soundtrack + "sounds/" + song["name"].split(":",1)[1] + ".ogg"
            assert song["stream"] and output.read(path).startswith(b"OggS")
        print("Verified ten streamed soundtrack tracks")
        if mod["version"] == "1.0.0":
            logo = output.read(mod["logoFile"])
            with Image.open(io.BytesIO(logo)) as icon:
                icon.load()
                assert (icon.format, icon.mode, icon.size) == ("PNG", "RGBA", (128, 128))
            assert logo == (root / "src/main/resources" / mod["logoFile"]).read_bytes()
            print("Verified the 1.0.0 mod logo")
        assert sounds["chaff_inside"] == {"sounds": [{"name":"block_thunder:flare_inside","type":"event"}]}
        receiver={event:"wt_"+sample for event,sample,_ in samples()}
        assert len(receiver)==len(set(receiver.values()))==32
        # (number of encoded takes, attenuation distance). Zero is a stereo pilot-only mix.
        contact = {
            "aircraft_explosion":(7,6144), "aircraft_far":(3,6144), "ground_crash":(3,6144),
            "wreck_impact":(3,1200), "cockpit_explosion":(8,0), "parts_explosion":(8,1800),
            "parts_cockpit":(8,0), "parts_far":(4,1800), "water_crash":(4,6144),
            "water_cockpit":(4,0), "water_far":(6,6144), "water_entry":(3,320),
            "missile_explosion":(6,4096), "missile_mid":(6,4096), "missile_ground":(6,4096),
            "air_intercept":(10,4096), "intercept_far":(10,4096), "touchdown":(2,240),
            "touchdown_hard":(4,320), "belly_contact":(4,320), "belly_scrape":(3,180),
            "wheel_roll":(2,180), "wheel_cockpit":(2,0), "roll_grass":(1,180), "roll_snow":(1,180),
            "water_slide":(1,180), "skid_start":(1,180), "skid_end":(1,180), "skid_loop":(1,180)
        }
        contact_hashes=set()
        expected = {
            **{k:v[0] for k,v in contact.items()},
            **dict.fromkeys(receiver,1),
            **dict.fromkeys(VWS,1),
            **{"vws_rita_"+n[4:]:1 for n in VWS if n!="vws_warning"},
            **{"vws_betty_"+n[4:]:1 for n in VWS},
            **dict.fromkeys(AIRBRAKE,1),
            **dict.fromkeys(RWR,1),
            "missile_launch": 3,
            "missile_interior": 6,
            "incoming": 1,
            **{"j16_engine_"+key:1 for key in ("idle","mid","dry","burner")},
            "jet_engine_ignite_al":3, "jet_engine_ignite_cockpit":3, "jet_engine_ignite_f110":8,
            "remote_ignite_al":3, "remote_ignite_f110":8,
            **{f"remote_{engine}_{state}":1 for engine in ("al","f110") for state in ("idle","dry","burner")},
            "remote_jet_far":1, "remote_pass_close":6, "remote_pass_medium":5,
            "remote_boom_close":3, "remote_boom_far":3, "remote_overhead_close":3, "remote_overhead_far":4, "stall_warning":3,
            "seeker_search": 1,
            "seeker_track": 1,
            "overload": 1,
            "aircraft_destroyed": 1,
            "missile_pass": 2, "missile_pass_fast": 2,
            "flare_inside": 4, "flare_outside": 4, "flare_far": 3,
            "chaff_outside": 4, "chaff_far": 3, "mixed_outside": 4,
            "canopy_eject": 3, "pilot_seat_eject": 3, "parachute_open": 3,
            **{"cannon_" + stage + view: 3 if stage and view == "interior" else 1
               for stage in ("first_", "", "last_") for view in ("close", "interior")},
        }
        if sounds["aircraft_destroyed"]["sounds"] != [
            {"name": "block_thunder:wt_obj_complete"}
        ]:
            raise ValueError("Aircraft destruction must use aircraft_gui obj_complete")
        assert len(receiver)==32
        assert len({hashlib.sha256(output.read(base+"sounds/"+name+".ogg")).digest() for name in receiver.values()})==32
        print("Verified 32 distinct RWR samples and the 7 selectable aircraft plus legacy F-16C")
        files = set()
        for event, count in expected.items():
            variants = sounds[event]["sounds"]
            if len(variants) != count:
                raise ValueError(event)
            if event.startswith("jet_engine_ignite_"):
                kind=event.removeprefix("jet_engine_ignite_")
                if kind!="cockpit":
                    # Pilot and positional playback deliberately share exterior files.
                    assert variants==sounds["remote_ignite_"+kind]["sounds"]
                    continue
                assert all(v.get("preload") and not v.get("stream") for v in variants)
            for variant in variants:
                key = variant["name"].split(":")[1]
                if event=="incoming" or event.startswith("j16_engine_"):
                    assert variant.get("preload") and not variant.get("stream")
                    assert key==("wt_missile_launch" if event=="incoming" else "wt_"+event)
                if event.startswith("remote_"):
                    assert variant.get("preload") and key.startswith("wt_"+event)
                    ident=output.read(base + "sounds/" + key + ".ogg").index(b"\x01vorbis")
                    assert output.read(base + "sounds/" + key + ".ogg")[ident+11] == 1
                if event.startswith(("seeker_", "cannon_")):
                    assert variant.get("preload") and not variant.get("stream")
                    if event.startswith("seeker_"):
                        assert key == ("wt_pl8b_search" if event == "seeker_search" else "wt_pl8b_lock")
                    else:
                        assert key.startswith("wt_j16_" + event.removeprefix("cannon_") + "_")
                path = base + "sounds/" + key + ".ogg"
                raw = output.read(path)
                if event=="jet_engine_ignite_cockpit":
                    assert key.startswith("wt_remote_ignite_cockpit_") and raw[raw.index(b"vorbis")+10]==2
                if (
                    not raw.startswith(b"OggS")
                    or b"vorbis" not in raw[:50]
                    or key in files
                ):
                    raise ValueError("Invalid or duplicate audio " + key)
                if (
                    raw
                    != (
                        Path(__file__).resolve().parents[1] / "local-assets" / path
                    ).read_bytes()
                ):
                    raise ValueError("Audio mismatch " + key)
                if event in AIRBRAKE:
                    assert key=="wt_"+AIRBRAKE[event][0] and variant.get("preload")
                    assert raw[raw.index(b"vorbis")+10]==1
                if event.startswith("vws_"):
                    prefix=("wt_rita_vws_"+event[9:] if event.startswith("vws_rita_") else
                            "wt_betty_vws_"+event[10:] if event.startswith("vws_betty_") else "wt_"+event)
                    assert key==prefix and variant.get("preload") and not variant.get("stream")
                    assert raw[raw.index(b"vorbis")+10]==2
                if event in receiver:
                    assert key==receiver[event] and variant.get("preload") and not variant.get("stream")
                if event.startswith("rwr_"):
                    assert key=="wt_"+RWR[event]
                    assert variant.get("preload") and not variant.get("stream")
                if event.startswith(("flare_","chaff_","mixed_")):
                    assert key.startswith("wt_"+event+"_") and variant.get("preload")
                    assert raw[raw.index(b"vorbis")+10]==(1 if event.endswith("_far") else 2)
                    if event.endswith("_far"): assert variant["attenuation_distance"]==1024
                if event.startswith("missile_pass"):
                    assert key in ("wt_"+event+"_1","wt_"+event+"_2") and variant.get("preload")
                    assert raw[raw.index(b"vorbis")+10]==1
                if event in ("canopy_eject","pilot_seat_eject","parachute_open"):
                    assert key.startswith("wt_"+event+"_") and variant["preload"]
                    assert raw[raw.index(b"vorbis")+10]==1 and variant["attenuation_distance"]=={
                        "canopy_eject":320,"pilot_seat_eject":480,"parachute_open":160}[event]
                if event in contact:
                    radius=contact[event][1]
                    assert variant.get("attenuation_distance",0)==radius and not variant.get("stream")
                    assert raw[raw.index(b"vorbis")+10]==(1 if radius else 2)
                    assert key.startswith("wt_"+event) and (key!="wt_"+event or variant.get("preload"))
                    contact_hashes.add(hashlib.sha256(raw).digest())
                files.add(key)
        assert len(contact_hashes)==122
        print("Verified 29 impact / ground events, 122 encodes, channel layouts and rolloff")
        if "bomb_release" in sounds or set(
            k for k in output.namelist() if k.startswith(base + "sounds/wt_")
        ) != {base + "sounds/" + k + ".ogg" for k in files}:
            raise ValueError("Unexpected sound in build")
        print(
            f"Verified 32 original resources, 11 cockpit textures, client camera, 6 HUD atlases, {len(files)} converted samples and class namespaces"
        )


if __name__ == "__main__":
    verify()
