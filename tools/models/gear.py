"""Extract only the supplied landing gear clips, without any game code."""
from pathlib import Path
from zipfile import ZipFile
import json
import sys

ROOT = Path(__file__).resolve().parents[2] / "local-assets/assets/block_thunder"
DIRECTORY = "assets/dragonrise_reforge/animations/bedrock/vehicle/"

def clips(archive, jet):
    source = json.loads(archive.read(DIRECTORY + jet + ".animation.json"))["animations"]
    result = {}
    for key in ("up","down"):
        bones = source["animation." + jet + ".gear_" + key]["bones"]
        length = max(float(t) for bone in bones.values() for channel in bone.values()
                     if isinstance(channel,dict) for t in channel)
        result[key] = dict(length=length, bones=bones)
    return result

if __name__ == "__main__":
    dest = ROOT / "gear_clips"
    dest.mkdir(exist_ok=True)
    with ZipFile(sys.argv[1]) as archive:
        for jet in ("j16","f16c","j10c","j15t"):
            result = clips(archive,jet)
            model = json.loads((ROOT / "models/jet" / (jet + ".json")).read_bytes())
            names = {node["name"] for node in model["minecraft:geometry"][0]["bones"]}
            assert result["up"]["bones"].keys() == result["down"]["bones"].keys() <= names
            (dest / (jet + ".json")).write_text(json.dumps(result,indent=2)+"\n",encoding="utf8")
            print(jet, len(result["up"]["bones"]), result["up"]["length"], result["down"]["length"])
