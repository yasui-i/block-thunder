"""Make inside-only copies with the painted canopy glints removed, preserving the frames."""
from pathlib import Path
import json
from PIL import Image

root = Path(__file__).resolve().parents[2] / "local-assets/assets/block_thunder"
for name in ("f16c", "j10c", "j16", "j15t"):
    model = json.loads((root / f"models/jet/{name}.json").read_text("utf8"))
    bones = {b["name"]: b for b in model["minecraft:geometry"][0]["bones"]}
    texture = Image.open(root / f"textures/jet/{name}.png").convert("RGBA")
    glints = {(255, 255, 255, 255)}
    regions = []

    def faces(bone, indices):
        for i in indices:
            for face in bones[bone]["cubes"][i]["uv"].values():
                x, y = face["uv"]
                dx, dy = face["uv_size"]
                regions.append((min(x, x + dx), min(y, y + dy), max(x, x + dx), max(y, y + dy)))

    if name == "f16c":
        glints = {(150, 168, 171, 255), (186, 199, 201, 255)}
        faces("bone", range(14, 24))
    elif name == "j15t":
        glints.add((170, 214, 228, 255))
        faces("bone3", range(len(bones["bone3"]["cubes"])))
    elif name == "j10c":
        for bone in ("all9", "all10", "all11"):
            faces(bone, range(4))
        faces("all12", [15])
    else:
        canopy = bones["body"]["poly_mesh"]
        for poly in canopy["polys"][:20]:
            uv = [canopy["uvs"][v[2]] for v in poly]
            u = [round(x * texture.width) for x, _ in uv]
            v = [round((1 - y) * texture.height) for _, y in uv]
            regions.append((min(u), min(v), max(u), max(v)))

    erased = 0
    for rect in regions:
        left, top, right, bottom = map(round, rect)
        for x in range(left, right):
            for y in range(top, bottom):
                if texture.getpixel((x, y)) in glints:
                    texture.putpixel((x, y), (0, 0, 0, 0))
                    erased += 1
    assert 0 < erased < (300 if name=="j15t" else 100), (name, erased)
    print(name, erased, "canopy pixels removed")
    texture.save(root / f"textures/jet/{name}_inside.png")
